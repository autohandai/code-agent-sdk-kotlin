package ai.autohand.sdk.types

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Recorded tool call within a completed [AgentStep].
 */
@Serializable
public data class AgentStepToolCall(
    public val id: String? = null,
    public val tool: String,
    public val args: Map<String, JsonElement> = emptyMap(),
)

/**
 * Recorded tool execution outcome within a completed [AgentStep].
 */
@Serializable
public data class AgentStepToolResult(
    public val tool: String,
    public val success: Boolean,
    public val output: String? = null,
    public val error: String? = null,
)

/**
 * Immutable snapshot of one completed CLI tool-execution step.
 */
@Serializable
public data class AgentStep(
    public val stepNumber: Int,
    public val thought: String? = null,
    public val toolCalls: List<AgentStepToolCall> = emptyList(),
    public val toolResults: List<AgentStepToolResult> = emptyList(),
) {
    init {
        require(stepNumber >= 1) { "stepNumber must be >= 1, got $stepNumber" }
    }
}

/**
 * Immutable context supplied to host [StopCondition] predicates after each completed step.
 */
public data class StopConditionContext(
    public val steps: List<AgentStep>,
) {
    public val latestStep: AgentStep? get() = steps.lastOrNull()
    public val stepCount: Int get() = steps.size
}

/**
 * Coroutine-friendly host predicate evaluated at each CLI tool-step boundary (`autohand.stepEnd`).
 *
 * Multiple conditions configured on a prompt are evaluated concurrently with logical OR semantics:
 * if any condition returns `true`, the SDK instructs the CLI to pause cleanly after the step.
 */
public fun interface StopCondition {
    public suspend fun shouldStop(context: StopConditionContext): Boolean
}

/**
 * Stops after [count] completed tool steps.
 */
public fun isStepCount(count: Int): StopCondition {
    require(count >= 1) { "isStepCount count must be a positive integer, got $count." }
    return StopCondition { context -> context.steps.size >= count }
}

/**
 * Stops after a completed step whose tool calls include [toolName].
 */
public fun hasToolCall(toolName: String): StopCondition {
    val normalized = toolName.trim()
    require(normalized.isNotEmpty()) { "hasToolCall toolName must be a non-empty string." }
    return StopCondition { context ->
        context.steps.lastOrNull()?.toolCalls?.any { it.tool == normalized } == true
    }
}

/**
 * Static factory holder matching Java's `StopConditions` utility class.
 */
public object StopConditions {
    public fun stepCount(count: Int): StopCondition = isStepCount(count)
    public fun toolCall(toolName: String): StopCondition = hasToolCall(toolName)
}
