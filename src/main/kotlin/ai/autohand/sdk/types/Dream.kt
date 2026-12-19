package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Typed contracts for CLI-3 Dream background reflection (`autohand.dream.*`).
 */
public object Dream {
    @Serializable
    public enum class State(public val cliValue: String) {
        @SerialName("disabled") DISABLED("disabled"),
        @SerialName("armed") ARMED("armed"),
        @SerialName("gathering") GATHERING("gathering"),
        @SerialName("reflecting") REFLECTING("reflecting"),
        @SerialName("saving") SAVING("saving"),
        @SerialName("cooldown") COOLDOWN("cooldown");
    }

    @Serializable
    public enum class Focus(public val cliValue: String) {
        @SerialName("last-change") LAST_CHANGE("last-change"),
        @SerialName("repository") REPOSITORY("repository");
    }

    @Serializable
    public enum class LensId(public val cliValue: String) {
        @SerialName("change") CHANGE("change"),
        @SerialName("user-learning") USER_LEARNING("user-learning"),
        @SerialName("health") HEALTH("health"),
        @SerialName("instructions") INSTRUCTIONS("instructions");
    }

    @Serializable
    public enum class Confidence(public val cliValue: String) {
        @SerialName("high") HIGH("high"),
        @SerialName("medium") MEDIUM("medium");
    }

    @Serializable
    public data class EvidenceAnchor(
        public val file: String,
        public val line: Int? = null,
        public val commitSha: String? = null,
    )

    @Serializable
    public data class CycleSummary(
        public val startedAt: String,
        public val finishedAt: String,
        public val interrupted: Boolean = false,
        public val savedCount: Int = 0,
        public val savedIds: List<String> = emptyList(),
        public val focus: Focus = Focus.LAST_CHANGE,
        public val error: String? = null,
    )

    @Serializable
    public data class LiveInsight(
        public val content: String,
        public val confidence: Confidence? = null,
        public val anchors: List<EvidenceAnchor>? = null,
    )

    @Serializable
    public data class Snapshot(
        public val state: State,
        public val enabled: Boolean,
        public val idleTimeoutMs: Long = 0L,
        public val isDreaming: Boolean = false,
        public val lastActivityAt: Long = 0L,
        public val lastDream: CycleSummary? = null,
        public val totalSavedInSession: Int = 0,
        public val dreamsToday: Int = 0,
        public val maxDreamsPerDay: Int = 0,
        public val unreviewedCount: Int = 0,
        public val activeLenses: List<LensId> = emptyList(),
        public val activityLog: List<String>? = null,
        public val liveInsights: List<LiveInsight>? = null,
    )

    @Serializable
    public data class NowResult(
        public val summary: CycleSummary? = null,
        public val snapshot: Snapshot,
    )

    @Serializable
    public data class ReviewParams(
        public val includeStale: Boolean? = null,
        public val autoExpire: Boolean? = null,
    )

    @Serializable
    public data class ReviewEntry(
        public val id: String,
        public val content: String,
        public val tags: List<String> = emptyList(),
        public val anchors: List<EvidenceAnchor> = emptyList(),
        public val commitSha: String? = null,
        public val confidence: Confidence? = null,
        public val stale: Boolean = false,
        public val staleReason: String? = null,
        public val createdAt: String,
        public val updatedAt: String,
    )

    @Serializable
    public data class ReviewResult(
        public val entries: List<ReviewEntry> = emptyList(),
        public val snapshot: Snapshot,
    )

    @Serializable
    public data class EntryIdParams(
        public val id: String,
    ) {
        init {
            require(id.isNotBlank()) { "Dream entry id cannot be blank." }
        }
    }

    @Serializable
    public data class MutationResult(
        public val success: Boolean,
        public val id: String,
        public val snapshot: Snapshot,
    )

    @Serializable
    public data class PruneResult(
        public val expiredCount: Int = 0,
        public val expiredIds: List<String> = emptyList(),
        public val snapshot: Snapshot,
    )

    @Serializable
    public data class ConfigParams(
        public val enabled: Boolean? = null,
        public val idleTimeoutMinutes: Int? = null,
    )
}
