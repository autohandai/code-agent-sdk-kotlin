package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Typed contracts for persistent CLI-3 goals (`autohand.goal.*`).
 */
public object Goals {
    @Serializable
    public enum class Status(public val cliValue: String) {
        @SerialName("active") ACTIVE("active"),
        @SerialName("paused") PAUSED("paused"),
        @SerialName("budgetLimited") BUDGET_LIMITED("budgetLimited"),
        @SerialName("complete") COMPLETE("complete");
    }

    /**
     * Sealed nullable update that distinguishes leaving a field untouched ([Unchanged]),
     * explicitly setting a value ([Set]), and explicitly clearing a field to JSON `null` ([Clear]).
     */
    public sealed interface NullableUpdate<out T : Any> {
        public data object Unchanged : NullableUpdate<Nothing>
        public data object Clear : NullableUpdate<Nothing>
        public data class Set<out T : Any>(public val value: T) : NullableUpdate<T>

        public companion object {
            public fun <T : Any> unchanged(): NullableUpdate<T> = Unchanged
            public fun <T : Any> clear(): NullableUpdate<T> = Clear
            public fun <T : Any> set(value: T): NullableUpdate<T> = Set(value)
        }
    }

    @Serializable
    public data class Budget(
        public val tokenBudget: Long? = null,
        public val timeBudgetSeconds: Long? = null,
        public val minTokensBeforeWrapUp: Long? = null,
        public val minTimeSecondsBeforeWrapUp: Long? = null,
    ) {
        public companion object {
            public fun none(): Budget = Budget()
        }
    }

    public data class CreateParams(
        public val objective: String,
        public val budget: Budget = Budget.none(),
    ) {
        init {
            require(objective.isNotBlank()) { "A non-empty goal objective is required." }
        }

        internal fun toJsonObject(): JsonObject = buildJsonObject {
            put("objective", JsonPrimitive(objective))
            budget.tokenBudget?.let { put("token_budget", JsonPrimitive(it)) }
            budget.timeBudgetSeconds?.let { put("time_budget_seconds", JsonPrimitive(it)) }
            budget.minTokensBeforeWrapUp?.let { put("min_tokens_before_wrap_up", JsonPrimitive(it)) }
            budget.minTimeSecondsBeforeWrapUp?.let { put("min_time_seconds_before_wrap_up", JsonPrimitive(it)) }
        }
    }

    public data class UpdateParams(
        public val objective: String? = null,
        public val status: Status? = null,
        public val tokenBudget: NullableUpdate<Long> = NullableUpdate.Unchanged,
        public val timeBudgetSeconds: NullableUpdate<Long> = NullableUpdate.Unchanged,
        public val minTokensBeforeWrapUp: NullableUpdate<Long> = NullableUpdate.Unchanged,
        public val minTimeSecondsBeforeWrapUp: NullableUpdate<Long> = NullableUpdate.Unchanged,
    ) {
        internal fun toJsonObject(): JsonObject = buildJsonObject {
            objective?.let { put("objective", JsonPrimitive(it)) }
            status?.let { put("status", JsonPrimitive(it.cliValue)) }
            putNullableLong("token_budget", tokenBudget)
            putNullableLong("time_budget_seconds", timeBudgetSeconds)
            putNullableLong("min_tokens_before_wrap_up", minTokensBeforeWrapUp)
            putNullableLong("min_time_seconds_before_wrap_up", minTimeSecondsBeforeWrapUp)
        }

        public companion object {
            public fun status(status: Status): UpdateParams = UpdateParams(status = status)
        }
    }

    @Serializable
    public data class GoalState(
        public val goalId: String,
        public val objective: String,
        public val status: Status,
        public val tokenBudget: Long? = null,
        public val timeBudgetSeconds: Long? = null,
        public val minTokensBeforeWrapUp: Long? = null,
        public val minTimeSecondsBeforeWrapUp: Long? = null,
        public val tokensUsed: Long = 0L,
        public val timeUsedSeconds: Long = 0L,
        public val createdAt: Long = 0L,
        public val updatedAt: Long = 0L,
    )

    @Serializable
    public data class QueuedGoal(
        public val queueId: String,
        public val objective: String,
        public val tokenBudget: Long? = null,
        public val timeBudgetSeconds: Long? = null,
        public val minTokensBeforeWrapUp: Long? = null,
        public val minTimeSecondsBeforeWrapUp: Long? = null,
        public val source: String = "rpc",
        public val template: String? = null,
        public val templateFlags: Map<String, String>? = null,
        public val templateArgs: String? = null,
        public val createdAt: Long = 0L,
    )

    @Serializable
    public data class CompletedGoal(
        public val goalId: String,
        public val objective: String,
        public val status: Status,
        public val tokensUsed: Long = 0L,
        public val timeUsedSeconds: Long = 0L,
        public val createdAt: Long = 0L,
        public val completedAt: Long = 0L,
    )

    @Serializable
    public data class Snapshot(
        public val version: Int = 1,
        public val goal: GoalState? = null,
        public val queue: List<QueuedGoal> = emptyList(),
        public val completed: List<CompletedGoal> = emptyList(),
        public val updatedAt: Long = 0L,
    )

    public data class SnapshotResult(
        public val enabled: Boolean,
        public val snapshot: Snapshot? = null,
        public val message: String? = null,
    ) {
        public companion object {
            public fun enabled(snapshot: Snapshot): SnapshotResult = SnapshotResult(true, snapshot, null)
            public fun disabled(message: String): SnapshotResult = SnapshotResult(false, null, message)
        }
    }

    @Serializable
    public data class Telemetry(
        public val timeRemainingSeconds: Long? = null,
        public val tokensRemaining: Long? = null,
        public val completionFloorMet: Boolean? = null,
    )

    @Serializable
    public data class MutationResult(
        public val ok: Boolean,
        public val goal: GoalState? = null,
        public val queue: List<QueuedGoal> = emptyList(),
        public val telemetry: Telemetry? = null,
        public val message: String? = null,
        public val queued: List<QueuedGoal>? = null,
        public val started: QueuedGoal? = null,
        public val completed: CompletedGoal? = null,
        public val completedRun: List<CompletedGoal>? = null,
        public val dequeued: QueuedGoal? = null,
        public val removed: QueuedGoal? = null,
    )

    @Serializable
    public data class TemplateMetadata(
        public val name: String,
        public val path: String,
        public val description: String? = null,
        public val aliases: List<String> = emptyList(),
        public val allowCommands: Boolean = false,
        public val requiredPlaceholders: List<String> = emptyList(),
        public val requiredFlags: List<String> = emptyList(),
        public val requiresArgs: Boolean = false,
    )

    public data class TemplatesResult(
        public val enabled: Boolean,
        public val templates: List<TemplateMetadata> = emptyList(),
        public val message: String? = null,
    ) {
        public companion object {
            public fun enabled(templates: List<TemplateMetadata>): TemplatesResult =
                TemplatesResult(true, templates.toList(), null)

            public fun disabled(message: String): TemplatesResult =
                TemplatesResult(false, emptyList(), message)
        }
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableLong(
    name: String,
    update: Goals.NullableUpdate<Long>,
) {
    when (update) {
        Goals.NullableUpdate.Unchanged -> Unit
        Goals.NullableUpdate.Clear -> put(name, JsonNull)
        is Goals.NullableUpdate.Set -> put(name, JsonPrimitive(update.value))
    }
}
