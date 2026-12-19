package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Typed contracts for Autohand's persisted, replayable autoresearch ledger (`autohand.autoresearch.*`).
 */
public object Autoresearch {
    @Serializable
    public enum class OptimizationDirection(public val cliValue: String) {
        @SerialName("lower") LOWER("lower"),
        @SerialName("higher") HIGHER("higher");
    }

    @Serializable
    public enum class ConstraintOperator(public val cliValue: String) {
        @SerialName("<") LESS_THAN("<"),
        @SerialName("<=") LESS_THAN_OR_EQUAL("<="),
        @SerialName(">") GREATER_THAN(">"),
        @SerialName(">=") GREATER_THAN_OR_EQUAL(">=");
    }

    @Serializable
    public enum class EvaluatorMode(public val cliValue: String) {
        @SerialName("original") ORIGINAL("original"),
        @SerialName("current") CURRENT("current");
    }

    @Serializable
    public enum class MaterializationState(public val cliValue: String) {
        @SerialName("baseline") BASELINE("baseline"),
        @SerialName("committed") COMMITTED("committed"),
        @SerialName("retained") RETAINED("retained"),
        @SerialName("reverted") REVERTED("reverted"),
        @SerialName("none") NONE("none");
    }

    @Serializable
    public data class SubagentOptions(
        public val ideaGeneration: Boolean? = null,
        public val measurementAnalysis: Boolean? = null,
        public val finalization: Boolean? = null,
    )

    @Serializable
    public data class SecondaryObjective(
        public val name: String,
        public val unit: String,
        public val direction: OptimizationDirection,
    )

    @Serializable
    public data class Constraint(
        public val metricName: String,
        public val operator: ConstraintOperator,
        public val threshold: Double,
    )

    @Serializable
    public data class SamplingOptions(
        public val minSamples: Int? = null,
        public val maxSamples: Int? = null,
        public val confidenceThreshold: Double? = null,
    )

    @Serializable
    public data class RetentionOptions(
        public val maxArtifactBytes: Long? = null,
        public val maxArtifactAgeDays: Int? = null,
    )

    @Serializable
    public data class StartParams(
        public val objective: String,
        public val maxIterations: Int? = null,
        public val timeoutMs: Long? = null,
        public val metricName: String? = null,
        public val metricUnit: String? = null,
        public val direction: OptimizationDirection? = null,
        public val measureCommand: String? = null,
        public val measureScript: String? = null,
        public val checksCommand: String? = null,
        public val checksScript: String? = null,
        public val filesInScope: List<String>? = null,
        public val subagents: SubagentOptions? = null,
        public val secondaryObjectives: List<SecondaryObjective>? = null,
        public val constraints: List<Constraint>? = null,
        public val sampling: SamplingOptions? = null,
        public val retention: RetentionOptions? = null,
        public val environmentAllowlist: List<String>? = null,
    ) {
        init {
            require(objective.isNotBlank()) { "Autoresearch objective cannot be blank." }
        }
    }

    @Serializable
    public data class MetricAggregate(
        public val median: Double,
        public val mad: Double,
        public val sampleCount: Int,
    )

    @Serializable
    public data class EvaluationSample(
        public val sequence: Int,
        public val metrics: Map<String, Double> = emptyMap(),
        public val outputObject: String,
        public val durationMs: Long,
        public val timestamp: String,
    )

    @Serializable
    public data class Checks(
        public val passed: Boolean,
        public val outputObject: String? = null,
    )

    @Serializable
    public data class Execution(
        public val outcome: String,
        public val error: String? = null,
        public val outputObject: String? = null,
    )

    @Serializable
    public data class EvaluationRecord(
        public val schemaVersion: Int = 1,
        public val type: String = "evaluation",
        public val id: String,
        public val attemptId: String,
        public val timestamp: String,
        public val context: Map<String, JsonElement> = emptyMap(),
        public val evaluatorMode: EvaluatorMode,
        public val samples: List<EvaluationSample> = emptyList(),
        public val aggregates: Map<String, MetricAggregate> = emptyMap(),
        public val checks: Checks,
        public val execution: Execution,
        public val driftWarnings: List<String> = emptyList(),
    )

    @Serializable
    public data class ConstraintResult(
        public val metricName: String,
        public val operator: ConstraintOperator,
        public val threshold: Double,
        public val conservativeValue: Double,
        public val passed: Boolean,
        public val conclusive: Boolean,
    )

    @Serializable
    public data class DecisionRecord(
        public val schemaVersion: Int = 1,
        public val type: String = "decision",
        public val id: String,
        public val attemptId: String,
        public val timestamp: String,
        public val context: Map<String, JsonElement> = emptyMap(),
        public val policyVersion: String,
        public val evaluationId: String,
        public val source: String,
        public val constraintResults: List<ConstraintResult> = emptyList(),
        public val primaryImprovement: Double,
        public val confidence: Double,
        public val outcome: String,
        public val materialized: Boolean,
        public val explanation: String,
    )

    @Serializable
    public data class HistoryAttempt(
        public val attemptId: String,
        public val description: String,
        public val timestamp: String,
        public val legacy: Boolean = false,
        public val replayable: Boolean = false,
        public val pinned: Boolean = false,
        public val latestEvaluation: EvaluationRecord? = null,
        public val latestDecision: DecisionRecord? = null,
        public val materialization: MaterializationState = MaterializationState.NONE,
    )

    @Serializable
    public data class State(
        public val active: Boolean,
        public val goal: String,
        public val iteration: Int,
        public val maxIterations: Int,
    )

    @Serializable
    public data class StartResult(
        public val success: Boolean,
        public val message: String? = null,
        public val instruction: String? = null,
        public val active: Boolean? = null,
        public val state: State? = null,
        public val statusText: String? = null,
        public val runsLogged: Int? = null,
        public val attempts: List<HistoryAttempt>? = null,
        public val paretoAttemptIds: List<String>? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class StatusResult(
        public val success: Boolean,
        public val active: Boolean,
        public val state: State? = null,
        public val statusText: String = "",
        public val runsLogged: Int = 0,
        public val attempts: List<HistoryAttempt>? = null,
        public val paretoAttemptIds: List<String>? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class StopResult(
        public val success: Boolean,
        public val message: String? = null,
        public val active: Boolean? = null,
        public val state: State? = null,
        public val statusText: String? = null,
        public val runsLogged: Int? = null,
        public val attempts: List<HistoryAttempt>? = null,
        public val paretoAttemptIds: List<String>? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class HistoryResult(
        public val success: Boolean,
        public val attempts: List<HistoryAttempt> = emptyList(),
        public val error: String? = null,
    )

    @Serializable
    public data class ReplayParams(
        public val attemptId: String,
        public val evaluator: EvaluatorMode? = null,
    ) {
        init {
            require(attemptId.isNotBlank()) { "Autoresearch replay attemptId cannot be blank." }
        }
    }

    @Serializable
    public data class ReplayResult(
        public val success: Boolean,
        public val attemptId: String? = null,
        public val evaluatorMode: EvaluatorMode? = null,
        public val metrics: Map<String, Double>? = null,
        public val samples: List<EvaluationSample>? = null,
        public val decision: DecisionRecord? = null,
        public val driftWarnings: List<String>? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class RescoreParams(
        public val attemptId: String? = null,
        public val all: Boolean? = null,
    ) {
        init {
            val oneAttempt = !attemptId.isNullOrBlank()
            require(oneAttempt != (all == true)) {
                "Specify either attemptId or all=true for autoresearch rescore."
            }
        }

        public companion object {
            public fun attempt(attemptId: String): RescoreParams = RescoreParams(attemptId = attemptId)
            public fun allAttempts(): RescoreParams = RescoreParams(all = true)
        }
    }

    @Serializable
    public data class RescoreResult(
        public val success: Boolean,
        public val decisions: List<DecisionRecord> = emptyList(),
        public val error: String? = null,
    )

    @Serializable
    public data class CompareParams(
        public val leftAttemptId: String,
        public val rightAttemptId: String,
    )

    @Serializable
    public data class ComparisonSide(
        public val attemptId: String,
        public val samples: List<EvaluationSample> = emptyList(),
        public val aggregates: Map<String, MetricAggregate> = emptyMap(),
        public val checks: Checks,
        public val execution: Execution,
        public val decision: DecisionRecord? = null,
    )

    @Serializable
    public data class Comparison(
        public val left: ComparisonSide,
        public val right: ComparisonSide,
    )

    @Serializable
    public data class CompareResult(
        public val success: Boolean,
        public val comparison: Comparison? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class ParetoResult(
        public val success: Boolean,
        public val attemptIds: List<String> = emptyList(),
        public val error: String? = null,
    )

    @Serializable
    public data class PinParams(
        public val attemptId: String,
        public val pinned: Boolean,
    )

    @Serializable
    public data class PinResult(
        public val success: Boolean,
        public val attemptId: String,
        public val pinned: Boolean,
        public val error: String? = null,
    )

    @Serializable
    public data class PruneParams(
        public val dryRun: Boolean? = null,
        public val yes: Boolean? = null,
    ) {
        public companion object {
            public fun preview(): PruneParams = PruneParams(dryRun = true)
            public fun apply(): PruneParams = PruneParams(dryRun = false, yes = true)
        }
    }

    @Serializable
    public data class PruneCandidate(
        public val attemptId: String,
        public val objects: List<String> = emptyList(),
        public val bytes: Long,
        @SerialName("protected")
        public val protectedArtifact: Boolean = false,
        public val reason: String,
    )

    @Serializable
    public data class PruneResult(
        public val success: Boolean,
        public val applied: Boolean = false,
        public val candidates: List<PruneCandidate> = emptyList(),
        public val bytesFreed: Long = 0L,
        public val remainingBytes: Long = 0L,
        public val error: String? = null,
    )
}
