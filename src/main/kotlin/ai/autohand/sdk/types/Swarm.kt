package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Typed contracts for CLI-3 multi-agent Swarm orchestration (`autohand.swarm.*`).
 */
public object Swarm {
    @Serializable
    public enum class MemberState(public val cliValue: String) {
        @SerialName("waiting") WAITING("waiting"),
        @SerialName("working") WORKING("working"),
        @SerialName("stopped") STOPPED("stopped"),
        @SerialName("killed") KILLED("killed");
    }

    @Serializable
    public enum class WorkspaceMode(public val cliValue: String) {
        @SerialName("inherit") INHERIT("inherit"),
        @SerialName("share") SHARE("share"),
        @SerialName("branch") BRANCH("branch"),
        @SerialName("zit") ZIT("zit");
    }

    @Serializable
    public enum class WorkerEventKind(public val cliValue: String) {
        @SerialName("tool") TOOL("tool"),
        @SerialName("edit") EDIT("edit"),
        @SerialName("thinking") THINKING("thinking"),
        @SerialName("status") STATUS("status");
    }

    @Serializable
    public enum class BoardPostKind(public val cliValue: String) {
        @SerialName("brief") BRIEF("brief"),
        @SerialName("post") POST("post"),
        @SerialName("system") SYSTEM("system"),
        @SerialName("status") STATUS("status");
    }

    @Serializable
    public enum class ActionName(public val cliValue: String) {
        @SerialName("status") STATUS("status"),
        @SerialName("models") MODELS("models"),
        @SerialName("add") ADD("add"),
        @SerialName("model") MODEL("model"),
        @SerialName("kill") KILL("kill"),
        @SerialName("title") TITLE("title"),
        @SerialName("plan") PLAN("plan"),
        @SerialName("shutdown") SHUTDOWN("shutdown");
    }

    @Serializable
    public enum class MergeBackend(public val cliValue: String) {
        @SerialName("worktree") WORKTREE("worktree"),
        @SerialName("zit") ZIT("zit");
    }

    @Serializable
    public data class WorkerEvent(
        public val id: String,
        public val timestamp: String,
        public val kind: WorkerEventKind,
        public val text: String,
    )

    @Serializable
    public data class MemberSnapshot(
        public val name: String,
        public val addedBy: String,
        public val provider: String,
        public val model: String,
        public val state: MemberState,
        public val workspaceMode: WorkspaceMode,
        public val workspacePath: String,
        public val runId: String,
        public val turnsCompleted: Int = 0,
        public val tokensUsed: Long = 0L,
        public val costUsd: Double = 0.0,
        public val pendingMentions: Int = 0,
        public val liveEvents: List<WorkerEvent> = emptyList(),
        public val budgetExceeded: Boolean? = null,
        public val zitWorkspaceId: String? = null,
        public val lastActivity: String? = null,
        public val lastError: String? = null,
        public val createdAt: String,
        public val updatedAt: String,
    )

    @Serializable
    public data class BoardPost(
        public val id: String,
        public val seq: Long,
        public val author: String,
        public val mentions: List<String> = emptyList(),
        public val body: String,
        public val timestamp: String,
        public val kind: BoardPostKind = BoardPostKind.POST,
    )

    @Serializable
    public data class PlanGoal(
        public val title: String,
        public val line: String,
    )

    @Serializable
    public data class PlanThread(
        public val id: String,
        public val title: String,
        public val goal: String,
        public val tasks: List<String> = emptyList(),
    )

    @Serializable
    public data class Plan(
        public val goal: PlanGoal,
        public val tasks: Map<String, String> = emptyMap(),
        public val threads: List<PlanThread> = emptyList(),
    )

    @Serializable
    public data class BudgetConfig(
        public val maxTokens: Long? = null,
        public val maxCostUsd: Double? = null,
        public val perWorkerMaxTokens: Long? = null,
        public val perWorkerMaxCostUsd: Double? = null,
    )

    @Serializable
    public data class Snapshot(
        public val active: Boolean,
        public val id: String = "",
        public val title: String = "",
        public val coordinatorProvider: String = "",
        public val coordinatorModel: String = "",
        public val members: List<MemberSnapshot> = emptyList(),
        public val board: List<BoardPost> = emptyList(),
        public val plan: Plan? = null,
        public val totalTokensUsed: Long = 0L,
        public val totalCostUsd: Double = 0.0,
        public val budget: BudgetConfig? = null,
        public val budgetExceeded: Boolean? = null,
        public val defaultZit: Boolean? = null,
        public val updatedAt: Long = 0L,
    )

    @Serializable
    public data class StartParams(
        public val title: String? = null,
        public val goal: String? = null,
    )

    @Serializable
    public data class ActionParams(
        public val action: ActionName,
        public val name: String? = null,
        public val brief: String? = null,
        public val model: String? = null,
        public val n: Int? = null,
        public val tasks: List<String>? = null,
        public val fork: String? = null,
        public val workspace: WorkspaceMode? = null,
        public val all: Boolean? = null,
        public val title: String? = null,
        public val plan: Plan? = null,
        public val caller: String? = null,
    )

    @Serializable
    public data class ActionResult(
        public val ok: Boolean,
        public val action: ActionName,
        public val summary: String,
        public val data: Map<String, JsonElement>? = null,
    )

    @Serializable
    public data class PostParams(
        public val body: String,
        public val author: String? = null,
        public val kind: BoardPostKind? = null,
    ) {
        init {
            require(body.isNotBlank()) { "Swarm board post body cannot be blank." }
        }
    }

    @Serializable
    public data class DiffParams(
        public val name: String? = null,
    )

    @Serializable
    public data class DiffResult(
        public val worker: String,
        public val workspaceMode: WorkspaceMode,
        public val workspacePath: String,
        public val stat: String,
        public val diff: String,
        public val hasChanges: Boolean,
    )

    @Serializable
    public data class MergeParams(
        public val name: String,
        public val testCommand: String? = null,
        public val killAfter: Boolean? = null,
        public val summary: String? = null,
    ) {
        init {
            require(name.isNotBlank()) { "Swarm worker name cannot be blank for merge." }
        }
    }

    @Serializable
    public data class MergeResult(
        public val ok: Boolean,
        public val worker: String,
        public val merged: Boolean,
        public val backend: MergeBackend,
        public val changeId: String? = null,
        public val conflicts: List<String>? = null,
        public val testOutput: String? = null,
        public val summary: String,
    )

    @Serializable
    public data class ShutdownResult(
        public val success: Boolean,
    )
}
