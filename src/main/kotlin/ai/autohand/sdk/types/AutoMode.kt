package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Typed contracts for autonomous CLI runs (`autohand.automode.*`).
 */
public object AutoMode {
    @Serializable
    public data class StartParams(
        public val prompt: String,
        public val maxIterations: Int? = null,
        public val completionPromise: String? = null,
        public val useWorktree: Boolean? = null,
        public val checkpointInterval: Int? = null,
        public val maxRuntime: Int? = null,
        public val maxCost: Double? = null,
    )

    @Serializable
    public data class StartResult(
        public val success: Boolean,
        public val sessionId: String? = null,
        public val error: String? = null,
    )

    @Serializable
    public enum class Status(public val cliValue: String) {
        @SerialName("running") RUNNING("running"),
        @SerialName("paused") PAUSED("paused"),
        @SerialName("completed") COMPLETED("completed"),
        @SerialName("cancelled") CANCELLED("cancelled"),
        @SerialName("failed") FAILED("failed");
    }

    @Serializable
    public data class Checkpoint(
        public val commit: String,
        public val message: String,
        public val timestamp: String,
    )

    @Serializable
    public data class State(
        public val sessionId: String,
        public val status: Status,
        public val currentIteration: Int,
        public val maxIterations: Int,
        public val filesCreated: Int = 0,
        public val filesModified: Int = 0,
        public val branch: String? = null,
        public val lastCheckpoint: Checkpoint? = null,
    )

    @Serializable
    public data class StatusResult(
        public val active: Boolean,
        public val paused: Boolean,
        public val state: State? = null,
    )

    @Serializable
    public data class OperationResult(
        public val success: Boolean,
        public val error: String? = null,
    )

    @Serializable
    public data class CancelParams(
        public val reason: String? = null,
    ) {
        public companion object {
            public fun withoutReason(): CancelParams = CancelParams(null)
        }
    }

    @Serializable
    public data class GetLogParams(
        public val limit: Int? = null,
    ) {
        public companion object {
            public fun defaults(): GetLogParams = GetLogParams(null)
        }
    }

    @Serializable
    public data class LogCheckpoint(
        public val commit: String,
        public val message: String,
    )

    @Serializable
    public data class Iteration(
        public val iteration: Int,
        public val timestamp: String,
        public val actions: List<String> = emptyList(),
        public val tokensUsed: Long? = null,
        public val cost: Double? = null,
        public val checkpoint: LogCheckpoint? = null,
    )

    @Serializable
    public data class LogResult(
        public val success: Boolean,
        public val iterations: List<Iteration> = emptyList(),
        public val error: String? = null,
    )
}
