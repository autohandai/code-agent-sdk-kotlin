package examples

import ai.autohand.sdk.AutohandSDK
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.BuiltInProvider

/**
 * Streams real-time NDJSON notifications as a cold Kotlin [kotlinx.coroutines.flow.Flow]
 * with exhaustive `when` matching over [AgentEvent].
 */
public suspend fun runStreamingFlow() {
    AutohandSDK {
        cwd = "."
        provider = BuiltInProvider.AUTOHANDAI
        model = "fantail"
        noDaemon = true
    }.use { sdk ->
        sdk.start()
        sdk.streamPrompt("Analyze build.gradle.kts for improvements").collect { event ->
            when (event) {
                is AgentEvent.MessageUpdate -> print(event.delta)
                is AgentEvent.ToolStart -> println("\n[tool] ${event.toolName} (${event.toolCallId})")
                is AgentEvent.HookRateLimit -> println("\n[rate-limit] retry in ${event.retryAfterMs}ms")
                is AgentEvent.TurnEnd -> println("\n[turn-end] status=${event.status} tokens=${event.tokensUsed}")
                else -> Unit
            }
        }
    }
}
