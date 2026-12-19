package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.SessionAwarenessTier
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

/**
 * Observes concurrent Autohand CLI peers in the same workspace via `~/.autohand/active-agents`.
 */
public suspend fun runSessionAwarenessPeers() = coroutineScope {
    Agent {
        cwd = "."
        sessionAwareness(SessionAwarenessTier.COORDINATE)
    }.use { agent ->
        val peers = agent.getSessionPeers()
        println("Active workspace peers: ${peers.size}")

        val watcher = launch {
            agent.events().take(5).collect { event ->
                when (event) {
                    is AgentEvent.SessionPeerJoined -> println("Peer joined: ${event.peer.sessionId}")
                    is AgentEvent.SessionPeerUpdated -> println("Peer updated: ${event.peer.sessionId} (${event.peer.status})")
                    is AgentEvent.SessionPeerLeft -> println("Peer left: ${event.peer.sessionId}")
                    else -> Unit
                }
            }
        }
        agent.run("Check concurrent file claims before editing")
        watcher.cancel()
    }
}
