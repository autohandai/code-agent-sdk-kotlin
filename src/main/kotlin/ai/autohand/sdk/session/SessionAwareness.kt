package ai.autohand.sdk.session

import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.SessionAwarenessOperation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

public const val SESSION_AWARENESS_POLL_INTERVAL_MS: Long = 5_000L

/**
 * Diffs the shared CLI-3 active-agent registry into ordered peer lifecycle events (`joined`, `updated`, `left`).
 */
public class SessionAwarenessMonitor(
    private val workspaceRoot: String,
    private val reader: ActiveAgentReader,
    private val onEvent: (AgentEvent.SessionPeerEvent) -> Unit,
    private val onError: (AgentEvent.SessionAwarenessError) -> Unit,
    private val now: () -> Instant = Instant::now,
    private val pollIntervalMs: Long = SESSION_AWARENESS_POLL_INTERVAL_MS,
    ownSessionId: String? = null,
    ownPid: Long? = null,
) {
    @Volatile
    private var ownSessionId: String? = ownSessionId

    @Volatile
    private var ownPid: Long? = ownPid

    private val stateMutex = Mutex()
    private val peers = LinkedHashMap<String, ActiveAgentRecord>()
    private val lifecycleVersion = AtomicLong(0L)
    private var pollJob: Job? = null
    private var activeRefresh: Deferred<List<ActiveAgentRecord>>? = null

    public suspend fun start(scope: CoroutineScope) {
        stateMutex.withLock {
            if (pollJob?.isActive == true) return
        }
        val versionAtStart = lifecycleVersion.get()
        try {
            refresh(scope)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            onError(
                AgentEvent.SessionAwarenessError(
                    operation = SessionAwarenessOperation.INITIAL_READ,
                    message = error.message ?: error.toString(),
                    recoverable = true,
                    timestamp = now().toString(),
                ),
            )
        }
        if (lifecycleVersion.get() != versionAtStart) return

        stateMutex.withLock {
            if (lifecycleVersion.get() != versionAtStart || pollJob?.isActive == true) return
            pollJob = scope.launch {
                while (isActive && lifecycleVersion.get() == versionAtStart) {
                    delay(pollIntervalMs)
                    if (!isActive || lifecycleVersion.get() != versionAtStart) break
                    try {
                        refresh(scope)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (error: Throwable) {
                        onError(
                            AgentEvent.SessionAwarenessError(
                                operation = SessionAwarenessOperation.POLL,
                                message = error.message ?: error.toString(),
                                recoverable = true,
                                timestamp = now().toString(),
                            ),
                        )
                    }
                }
            }
        }
    }

    public suspend fun stop() {
        lifecycleVersion.incrementAndGet()
        val jobToCancel = stateMutex.withLock {
            val job = pollJob
            pollJob = null
            activeRefresh = null
            peers.clear()
            job
        }
        jobToCancel?.cancel()
    }

    public suspend fun setOwnSessionId(sessionId: String?) {
        ownSessionId = sessionId
        if (sessionId != null) {
            stateMutex.withLock {
                peers.remove(sessionId)
            }
        }
    }

    public suspend fun setOwnPid(pid: Long?) {
        ownPid = pid
        if (pid != null) {
            stateMutex.withLock {
                val iterator = peers.entries.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().value.pid == pid) {
                        iterator.remove()
                    }
                }
            }
        }
    }

    public suspend fun refresh(scope: CoroutineScope): List<ActiveAgentRecord> {
        val deferred = stateMutex.withLock {
            activeRefresh?.takeIf { it.isActive } ?: scope.async {
                refreshOnce(lifecycleVersion.get())
            }.also { activeRefresh = it }
        }
        return try {
            deferred.await()
        } finally {
            stateMutex.withLock {
                if (activeRefresh === deferred) {
                    activeRefresh = null
                }
            }
        }
    }

    public suspend fun getPeers(): List<ActiveAgentRecord> = stateMutex.withLock {
        peers.values.sortedWith(ActiveAgentRegistryReader.ACTIVE_AGENT_COMPARATOR)
    }

    private suspend fun refreshOnce(expectedVersion: Long): List<ActiveAgentRecord> {
        val currentOwnSession = ownSessionId
        val records = reader.listActive(workspaceRoot, currentOwnSession)
        if (lifecycleVersion.get() != expectedVersion) return getPeers()

        val eventsToEmit = ArrayList<AgentEvent.SessionPeerEvent>()
        val sortedSnapshot = stateMutex.withLock {
            if (lifecycleVersion.get() != expectedVersion) {
                return@withLock peers.values.sortedWith(ActiveAgentRegistryReader.ACTIVE_AGENT_COMPARATOR)
            }
            val currentSession = ownSessionId
            val currentPid = ownPid
            val currentMap = LinkedHashMap<String, ActiveAgentRecord>()
            for (peer in records) {
                if (peer.sessionId != currentSession && peer.pid != currentPid) {
                    currentMap[peer.sessionId] = peer
                }
            }
            val ts = now().toString()
            for ((sessionId, peer) in currentMap) {
                val previous = peers[sessionId]
                if (previous == null) {
                    eventsToEmit.add(AgentEvent.SessionPeerJoined(peer = peer, timestamp = ts))
                } else if (!samePeerFingerprint(peer, previous)) {
                    eventsToEmit.add(AgentEvent.SessionPeerUpdated(peer = peer, previous = previous, timestamp = ts))
                }
            }
            for ((sessionId, peer) in peers) {
                if (!currentMap.containsKey(sessionId)) {
                    eventsToEmit.add(AgentEvent.SessionPeerLeft(peer = peer, timestamp = ts))
                }
            }
            peers.clear()
            peers.putAll(currentMap)
            peers.values.sortedWith(ActiveAgentRegistryReader.ACTIVE_AGENT_COMPARATOR)
        }

        for (event in eventsToEmit) {
            onEvent(event)
        }
        return sortedSnapshot
    }

    private fun samePeerFingerprint(left: ActiveAgentRecord, right: ActiveAgentRecord): Boolean =
        left.status == right.status &&
            left.model == right.model &&
            left.messageCount == right.messageCount &&
            left.contextPercent == right.contextPercent &&
            left.tokensUsed == right.tokensUsed &&
            left.tokensUsageStatus == right.tokensUsageStatus &&
            left.sessionTokensUsed == right.sessionTokensUsed &&
            left.activity == right.activity &&
            left.communication == right.communication
}
