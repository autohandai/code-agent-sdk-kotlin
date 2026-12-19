package ai.autohand.sdk.sdk

import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AgentStep
import ai.autohand.sdk.types.PromptParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

public enum class RunStatus(public val cliValue: String) {
    COMPLETED("completed"),
    STOPPED("stopped"),
    ABORTED("aborted"),
    FAILED("failed");

    public companion object {
        public fun fromCliString(value: String?): RunStatus = when (value) {
            "stopped", "stop_condition" -> STOPPED
            "aborted" -> ABORTED
            "error", "failed" -> FAILED
            else -> COMPLETED
        }
    }
}

/**
 * Final outcome of a high-level [Run], including accumulated response text, full event trace, and persisted steps.
 */
public data class RunResult(
    public val id: String,
    public val status: String,
    public val text: String,
    public val events: List<AgentEvent>,
    public val steps: List<AgentStep> = emptyList(),
) {
    public val runStatus: RunStatus get() = RunStatus.fromCliString(status)
    public val isStopped: Boolean get() = runStatus == RunStatus.STOPPED
    public val isAborted: Boolean get() = runStatus == RunStatus.ABORTED
    public val isCompleted: Boolean get() = runStatus == RunStatus.COMPLETED
}

/**
 * Handle to a single agent prompt execution with replayable multi-subscriber [stream],
 * repeatable [await], structured [json] decoding, and scoped [abort] cancellation.
 */
public class Run internal constructor(
    private val sdk: AutohandSDK,
    public val promptParams: PromptParams,
    parentScope: CoroutineScope,
    public val id: String = "run-${UUID.randomUUID()}",
) {
    private enum class LifecycleState { NEW, RUNNING, COMPLETED, FAILED }

    private val runJob: Job = SupervisorJob(parentScope.coroutineContext[Job])
    private val runScope: CoroutineScope = CoroutineScope(parentScope.coroutineContext + Dispatchers.Default + runJob)

    private val stateMutex = Mutex()
    private val cancellation = AtomicBoolean(false)
    private val eventsHistory = ArrayList<AgentEvent>()
    private val stepsHistory = ArrayList<AgentStep>()
    private val textBuilder = StringBuilder()
    private val resultDeferred = CompletableDeferred<RunResult>()
    private val waiters = ArrayList<Channel<Unit>>()

    private var state: LifecycleState = LifecycleState.NEW
    private var status: String = "completed"
    private var failure: Throwable? = null

    /**
     * Cold [Flow] that starts the run on first subscription (if not already started) and
     * replays all buffered events followed by live streaming events in exact order.
     */
    public fun stream(): Flow<AgentEvent> = flow {
        ensureStarted()
        var cursor = 0
        val signal = Channel<Unit>(Channel.CONFLATED)
        stateMutex.withLock {
            waiters.add(signal)
        }
        try {
            while (true) {
                val batch = ArrayList<AgentEvent>()
                var done = false
                var err: Throwable? = null
                stateMutex.withLock {
                    while (cursor < eventsHistory.size) {
                        batch.add(eventsHistory[cursor++])
                    }
                    if (state == LifecycleState.COMPLETED || state == LifecycleState.FAILED) {
                        done = true
                        err = failure
                    }
                }
                for (event in batch) {
                    emit(event)
                }
                if (done) {
                    err?.let { throw it }
                    return@flow
                }
                signal.receiveCatching()
            }
        } finally {
            stateMutex.withLock {
                waiters.remove(signal)
            }
            signal.close()
        }
    }

    /**
     * Suspends until the run finishes and returns its [RunResult]. Safe to call multiple times.
     */
    public suspend fun await(): RunResult {
        ensureStarted()
        return resultDeferred.await()
    }

    /** Alias matching Java's `Run.waitForResult()`. */
    public suspend fun waitForResult(): RunResult = await()

    /**
     * Awaits completion and decodes the final assistant text as `@Serializable` type [T].
     */
    public suspend fun <T> json(
        deserializer: KSerializer<T>,
        validate: ((T) -> T)? = null,
    ): T {
        val result = await()
        return JsonParser.parseJsonText(result.text, deserializer, validate)
    }

    /**
     * Reified overload decoding the final assistant text into `@Serializable` type [T].
     */
    public suspend inline fun <reified T> json(
        noinline validate: ((T) -> T)? = null,
    ): T {
        val result = await()
        if (T::class == String::class) {
            @Suppress("UNCHECKED_CAST")
            return result.text as T
        }
        return JsonParser.parseJsonText(result.text, serializer<T>(), validate)
    }

    /**
     * Aborts this run cleanly.
     *
     * If the run has not yet started or is queued waiting for the turn lock, it completes
     * immediately with `status = "aborted"` without interrupting another active run!
     */
    public suspend fun abort() {
        var shouldAbortActive = false
        stateMutex.withLock {
            when (state) {
                LifecycleState.NEW -> {
                    cancellation.set(true)
                    status = "aborted"
                    state = LifecycleState.COMPLETED
                    val snapshot = buildResultLocked()
                    resultDeferred.complete(snapshot)
                    notifyWaitersLocked()
                    runJob.cancel()
                }
                LifecycleState.RUNNING -> {
                    status = "aborted"
                    shouldAbortActive = true
                }
                LifecycleState.COMPLETED, LifecycleState.FAILED -> Unit
            }
        }
        if (shouldAbortActive) {
            sdk.abortPrompt(cancellation)
        }
    }

    private suspend fun ensureStarted() {
        val shouldLaunch = stateMutex.withLock {
            if (state == LifecycleState.NEW) {
                state = LifecycleState.RUNNING
                true
            } else {
                false
            }
        }
        if (shouldLaunch) {
            runScope.launch {
                pumpEvents()
            }
        }
    }

    private suspend fun pumpEvents() {
        try {
            sdk.streamPromptInternal(promptParams, cancellation).collect { event ->
                stateMutex.withLock {
                    recordLocked(event)
                    notifyWaitersLocked()
                }
            }
            stateMutex.withLock {
                if (cancellation.get() && status == "completed") {
                    status = "aborted"
                }
                state = LifecycleState.COMPLETED
                val result = buildResultLocked()
                resultDeferred.complete(result)
                notifyWaitersLocked()
            }
        } catch (t: Throwable) {
            stateMutex.withLock {
                failure = t
                state = LifecycleState.FAILED
                resultDeferred.completeExceptionally(t)
                notifyWaitersLocked()
            }
        } finally {
            runJob.cancel()
        }
    }

    private fun recordLocked(event: AgentEvent) {
        eventsHistory.add(event)
        when (event) {
            is AgentEvent.StepEnd -> stepsHistory.add(event.step)
            is AgentEvent.TurnEnd -> {
                if (status != "aborted") {
                    status = event.status
                }
            }
            is AgentEvent.AgentEnd -> {
                if (status != "aborted") {
                    status = event.reason
                }
            }
            is AgentEvent.MessageUpdate -> {
                textBuilder.append(event.delta)
            }
            is AgentEvent.MessageEnd -> {
                if (textBuilder.isEmpty() && event.content.isNotEmpty()) {
                    textBuilder.append(event.content)
                }
            }
            else -> Unit
        }
    }

    private fun buildResultLocked(): RunResult =
        RunResult(
            id = id,
            status = status,
            text = textBuilder.toString(),
            events = eventsHistory.toList(),
            steps = stepsHistory.toList(),
        )

    private fun notifyWaitersLocked() {
        for (waiter in waiters) {
            waiter.trySend(Unit)
        }
    }
}
