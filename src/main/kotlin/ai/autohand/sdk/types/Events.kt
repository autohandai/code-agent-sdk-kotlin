package ai.autohand.sdk.types

import ai.autohand.sdk.session.ActiveAgentRecord
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
public enum class TokenUsageStatus(public val cliValue: String) {
    @SerialName("actual") ACTUAL("actual"),
    @SerialName("unavailable") UNAVAILABLE("unavailable");

    public companion object {
        public fun fromCliValue(value: String?): TokenUsageStatus? = when (value) {
            "actual" -> ACTUAL
            "unavailable" -> UNAVAILABLE
            else -> null
        }
    }
}

@Serializable
public enum class FileChangeType(public val cliValue: String) {
    @SerialName("create") CREATE("create"),
    @SerialName("modify") MODIFY("modify"),
    @SerialName("delete") DELETE("delete");

    public companion object {
        public fun fromCliValue(value: String?): FileChangeType? = when (value) {
            "create" -> CREATE
            "modify" -> MODIFY
            "delete" -> DELETE
            else -> null
        }
    }
}

@Serializable
public enum class HookSessionType(public val cliValue: String) {
    @SerialName("startup") STARTUP("startup"),
    @SerialName("resume") RESUME("resume"),
    @SerialName("clear") CLEAR("clear");

    public companion object {
        public fun fromCliValue(value: String?): HookSessionType? = when (value) {
            "startup" -> STARTUP
            "resume" -> RESUME
            "clear" -> CLEAR
            else -> null
        }
    }
}

@Serializable
public enum class HookSessionEndReason(public val cliValue: String) {
    @SerialName("quit") QUIT("quit"),
    @SerialName("clear") CLEAR("clear"),
    @SerialName("exit") EXIT("exit"),
    @SerialName("error") ERROR("error");

    public companion object {
        public fun fromCliValue(value: String?): HookSessionEndReason? = when (value) {
            "quit" -> QUIT
            "clear" -> CLEAR
            "exit" -> EXIT
            "error" -> ERROR
            else -> null
        }
    }
}

@Serializable
public enum class TurnOutcome(public val cliValue: String) {
    @SerialName("completed") COMPLETED("completed"),
    @SerialName("failed") FAILED("failed"),
    @SerialName("interrupted") INTERRUPTED("interrupted"),
    @SerialName("needs_review") NEEDS_REVIEW("needs_review");

    public companion object {
        public fun fromCliValue(value: String?): TurnOutcome? = when (value) {
            "completed" -> COMPLETED
            "failed" -> FAILED
            "interrupted" -> INTERRUPTED
            "needs_review" -> NEEDS_REVIEW
            else -> null
        }
    }
}

@Serializable
public enum class LearnProgressStatus(public val cliValue: String) {
    @SerialName("analyzing") ANALYZING("analyzing"),
    @SerialName("loading-registry") LOADING_REGISTRY("loading-registry"),
    @SerialName("evaluating") EVALUATING("evaluating"),
    @SerialName("generating") GENERATING("generating"),
    @SerialName("updating") UPDATING("updating");

    public companion object {
        public fun fromCliValue(value: String?): LearnProgressStatus? = when (value) {
            "analyzing" -> ANALYZING
            "loading-registry" -> LOADING_REGISTRY
            "evaluating" -> EVALUATING
            "generating" -> GENERATING
            "updating" -> UPDATING
            else -> null
        }
    }
}

@Serializable
public enum class ProgramStatusState(public val cliValue: String) {
    @SerialName("idle") IDLE("idle"),
    @SerialName("done") DONE("done"),
    @SerialName("error") ERROR("error"),
    @SerialName("clear") CLEAR("clear"),
    @SerialName("working") WORKING("working"),
    @SerialName("blocked") BLOCKED("blocked");

    public companion object {
        public fun fromCliValue(value: String?): ProgramStatusState? =
            entries.firstOrNull { it.cliValue == value }
    }
}

@Serializable
public enum class ProgramStatusKind(public val cliValue: String) {
    @SerialName("permission") PERMISSION("permission"),
    @SerialName("question") QUESTION("question"),
    @SerialName("auth") AUTH("auth");

    public companion object {
        public fun fromCliValue(value: String?): ProgramStatusKind? =
            entries.firstOrNull { it.cliValue == value }
    }
}

@Serializable
public enum class ComputerUseStatus(public val cliValue: String) {
    @SerialName("running") RUNNING("running"),
    @SerialName("done") DONE("done"),
    @SerialName("unverified") UNVERIFIED("unverified"),
    @SerialName("failed") FAILED("failed"),
    @SerialName("cancelled") CANCELLED("cancelled"),
    @SerialName("finished") FINISHED("finished");

    public companion object {
        public fun fromCliValue(value: String?): ComputerUseStatus? =
            entries.firstOrNull { it.cliValue == value }
    }
}

@Serializable
public enum class SessionAwarenessOperation(public val cliValue: String) {
    @SerialName("initial_read") INITIAL_READ("initial_read"),
    @SerialName("poll") POLL("poll");
}

/**
 * Exhaustive sealed hierarchy of streaming notifications and session-awareness events
 * emitted by the Autohand CLI and SDK runtime.
 */
public sealed interface AgentEvent {
    public val type: String
    public val timestamp: String

    // =========================================================================
    // Core Agent, Turn, Step, Message & Tool Lifecycle Events
    // =========================================================================

    public data class AgentStart(
        public val sessionId: String?,
        public val model: String?,
        public val workspace: String?,
        public val contextPercent: Double? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "agent_start"
    }

    public data class AgentEnd(
        public val sessionId: String?,
        public val reason: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "agent_end"
    }

    public data class TurnStart(
        public val turnId: String?,
        public val sessionId: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "turn_start"
    }

    public data class TurnEnd(
        public val turnId: String?,
        public val status: String,
        public val tokensUsed: Long? = null,
        public val tokensUsageStatus: String? = null,
        public val durationMs: Long? = null,
        public val contextPercent: Double? = null,
        public val reason: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "turn_end"
    }

    public data class StepEnd(
        public val stepId: String,
        public val step: AgentStep,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "step_end"
    }

    public data class MessageStart(
        public val messageId: String?,
        public val role: String = "assistant",
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "message_start"
    }

    public data class MessageUpdate(
        public val messageId: String?,
        public val delta: String,
        public val thought: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "message_update"
    }

    public data class MessageEnd(
        public val messageId: String?,
        public val content: String,
        public val aborted: Boolean? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "message_end"
    }

    public data class ToolStart(
        public val toolName: String?,
        public val toolCallId: String?,
        public val args: Map<String, JsonElement> = emptyMap(),
        public val parentToolId: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "tool_start"
        public val toolId: String? get() = toolCallId
    }

    public data class ToolUpdate(
        public val toolName: String?,
        public val toolCallId: String?,
        public val output: String,
        public val stream: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "tool_update"
        public val toolId: String? get() = toolCallId
    }

    public data class ToolEnd(
        public val toolName: String?,
        public val toolCallId: String?,
        public val success: Boolean,
        public val output: String? = null,
        public val error: String? = null,
        public val parentToolId: String? = null,
        public val interrupted: Boolean? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "tool_end"
        public val toolId: String? get() = toolCallId
    }

    public data class PermissionRequest(
        public val requestId: String,
        public val tool: String?,
        public val description: String,
        public val context: PermissionRequestContext? = null,
        public val options: List<String>? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "permission_request"
    }

    public data class FileModified(
        public val filePath: String,
        public val changeType: FileChangeType,
        public val toolId: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "file_modified"
    }

    public data class Error(
        public val code: Int,
        public val message: String,
        public val recoverable: Boolean = false,
        public val errorType: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "error"
    }

    // =========================================================================
    // Auto-Mode & Autoresearch Notifications
    // =========================================================================

    public data class AutoModeIteration(
        public val sessionId: String,
        public val iteration: Int,
        public val actions: List<String>,
        public val tokensUsed: Long? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "automode_iteration"
    }

    public data class AutoModeComplete(
        public val sessionId: String,
        public val iterations: Int,
        public val filesCreated: Int,
        public val filesModified: Int,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "automode_complete"
    }

    public data class AutoModeError(
        public val sessionId: String,
        public val error: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "automode_error"
    }

    public data class AutoresearchLifecycle(
        public val phase: String,
        public val active: Boolean,
        public val goal: String? = null,
        public val iteration: Int? = null,
        public val maxIterations: Int? = null,
        public val runsLogged: Int = 0,
        public val statusText: String = "",
        public val subcommand: String? = null,
        public val message: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "autoresearch"
    }

    public data class AutoresearchOperation(
        public val operation: String?,
        public val phase: String?,
        public val attemptId: String? = null,
        public val success: Boolean,
        public val applied: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "autoresearch"
    }

    // =========================================================================
    // Hook Lifecycle Notifications (`autohand.hook.*`)
    // =========================================================================

    public data class HookPreTool(
        public val toolId: String,
        public val toolName: String,
        public val args: Map<String, JsonElement>,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_pre_tool"
    }

    public data class HookPostTool(
        public val toolId: String,
        public val toolName: String,
        public val success: Boolean,
        public val duration: Double,
        public val output: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_post_tool"
    }

    public data class HookPrePrompt(
        public val instruction: String,
        public val mentionedFiles: List<String>,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_pre_prompt"
    }

    public data class HookPostResponse(
        public val tokensUsed: Long,
        public val tokensUsageStatus: TokenUsageStatus? = null,
        public val toolCallsCount: Int,
        public val duration: Double,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_post_response"
    }

    public data class HookSessionError(
        public val error: String,
        public val code: String? = null,
        public val context: Map<String, JsonElement>? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_session_error"
    }

    public data class HookRateLimit(
        public val error: String,
        public val code: String? = null,
        public val retryAfterMs: Long? = null,
        public val httpStatus: Int? = null,
        public val model: String? = null,
        public val provider: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_rate_limit"
    }

    public data class HookStop(
        public val tokensUsed: Long,
        public val tokensUsageStatus: TokenUsageStatus? = null,
        public val toolCallsCount: Int,
        public val duration: Double,
        public val outcome: TurnOutcome? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_stop"
    }

    public data class HookSessionStart(
        public val sessionType: HookSessionType,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_session_start"
    }

    public data class HookSessionEnd(
        public val reason: HookSessionEndReason,
        public val duration: Double,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_session_end"
    }

    public data class HookSubagentStop(
        public val subagentId: String,
        public val subagentName: String,
        public val subagentType: String,
        public val success: Boolean,
        public val duration: Double,
        public val error: String? = null,
        public val status: String? = null,
        public val reason: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_subagent_stop"
    }

    public data class HookSubagentStart(
        public val subagentId: String,
        public val subagentName: String,
        public val subagentType: String,
        public val parentId: String? = null,
        public val source: String? = null,
        public val status: String? = null,
        public val workspace: String? = null,
        public val activity: String? = null,
        public val message: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_subagent_start"
    }

    public data class HookSubagentProgress(
        public val subagentId: String,
        public val subagentName: String,
        public val subagentType: String,
        public val parentId: String? = null,
        public val source: String? = null,
        public val status: String? = null,
        public val workspace: String? = null,
        public val activity: String? = null,
        public val message: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_subagent_progress"
    }

    public data class HookSubagentMessage(
        public val subagentId: String,
        public val subagentName: String,
        public val subagentType: String,
        public val parentId: String? = null,
        public val source: String? = null,
        public val status: String? = null,
        public val workspace: String? = null,
        public val activity: String? = null,
        public val message: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_subagent_message"
    }

    public data class HookSubagentCancelRequested(
        public val subagentId: String,
        public val subagentName: String,
        public val subagentType: String,
        public val parentId: String? = null,
        public val source: String? = null,
        public val status: String? = null,
        public val workspace: String? = null,
        public val activity: String? = null,
        public val message: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_subagent_cancel_requested"
    }

    public data class HookProgramStatus(
        public val state: ProgramStatusState,
        public val id: String? = null,
        public val app: String? = null,
        public val title: String? = null,
        public val message: String? = null,
        public val progress: Double? = null,
        public val kind: ProgramStatusKind? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_program_status"
    }

    public data class HookComputerUseStart(
        public val runId: String,
        public val status: ComputerUseStatus? = null,
        public val action: String? = null,
        public val tool: String? = null,
        public val toolCallId: String? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        public val duration: Double? = null,
        public val toolCallsCount: Int? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_computer_use_start"
    }

    public data class HookComputerUseProgress(
        public val runId: String,
        public val status: ComputerUseStatus? = null,
        public val action: String? = null,
        public val tool: String? = null,
        public val toolCallId: String? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        public val duration: Double? = null,
        public val toolCallsCount: Int? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_computer_use_progress"
    }

    public data class HookComputerUseError(
        public val runId: String,
        public val status: ComputerUseStatus? = null,
        public val action: String? = null,
        public val tool: String? = null,
        public val toolCallId: String? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        public val duration: Double? = null,
        public val toolCallsCount: Int? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_computer_use_error"
    }

    public data class HookComputerUseStop(
        public val runId: String,
        public val status: ComputerUseStatus? = null,
        public val action: String? = null,
        public val tool: String? = null,
        public val toolCallId: String? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        public val duration: Double? = null,
        public val toolCallsCount: Int? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_computer_use_stop"
    }

    public data class HookReviewStart(
        public val event: String,
        public val sessionId: String? = null,
        public val kind: String? = null,
        public val audience: String? = null,
        public val format: String? = null,
        public val surface: String? = null,
        public val status: String? = null,
        public val target: String? = null,
        public val base: String? = null,
        public val head: String? = null,
        public val focus: String? = null,
        public val duration: Double? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_review_start"
    }

    public data class HookReviewEnd(
        public val event: String,
        public val sessionId: String? = null,
        public val kind: String? = null,
        public val audience: String? = null,
        public val format: String? = null,
        public val surface: String? = null,
        public val status: String? = null,
        public val target: String? = null,
        public val base: String? = null,
        public val head: String? = null,
        public val focus: String? = null,
        public val duration: Double? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_review_end"
    }

    public data class HookReviewPaused(
        public val event: String,
        public val sessionId: String? = null,
        public val kind: String? = null,
        public val audience: String? = null,
        public val format: String? = null,
        public val surface: String? = null,
        public val status: String? = null,
        public val target: String? = null,
        public val base: String? = null,
        public val head: String? = null,
        public val focus: String? = null,
        public val duration: Double? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_review_paused"
    }

    public data class HookReviewFailed(
        public val event: String,
        public val sessionId: String? = null,
        public val kind: String? = null,
        public val audience: String? = null,
        public val format: String? = null,
        public val surface: String? = null,
        public val status: String? = null,
        public val target: String? = null,
        public val base: String? = null,
        public val head: String? = null,
        public val focus: String? = null,
        public val duration: Double? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_review_failed"
    }

    public data class HookReviewCompleted(
        public val event: String,
        public val sessionId: String? = null,
        public val kind: String? = null,
        public val audience: String? = null,
        public val format: String? = null,
        public val surface: String? = null,
        public val status: String? = null,
        public val target: String? = null,
        public val base: String? = null,
        public val head: String? = null,
        public val focus: String? = null,
        public val duration: Double? = null,
        public val success: Boolean? = null,
        public val error: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_review_completed"
    }

    public data class HookPermissionRequest(
        public val tool: String,
        public val path: String? = null,
        public val command: String? = null,
        public val args: Map<String, JsonElement>? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_permission_request"
    }

    public data class HookNotification(
        public val notificationType: String,
        public val message: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_notification"
    }

    public data class HookContextCompacted(
        public val croppedCount: Long,
        public val summary: String? = null,
        public val usagePercent: Double,
        public val reason: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_context_compacted"
    }

    public data class HookContextOverflow(
        public val tokensBefore: Long,
        public val tokensAfter: Long,
        public val croppedCount: Long,
        public val usagePercent: Double,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_context_overflow"
    }

    public data class HookContextWarning(
        public val usagePercent: Double,
        public val remainingTokens: Long,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_context_warning"
    }

    public data class HookContextCritical(
        public val usagePercent: Double,
        public val remainingTokens: Long,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "hook_context_critical"
    }

    // =========================================================================
    // MCP, Learn & CLI-3 Top-Level Runtime Notifications
    // =========================================================================

    public data class McpInvokeRequest(
        public val requestId: String,
        public val toolName: String,
        public val args: Map<String, JsonElement>,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "mcp_invoke_request"
    }

    public data class McpToolsChanged(
        public val tools: List<McpDiscovery.ToolSummary>,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "mcp_tools_changed"
    }

    public data class LearnProgress(
        public val status: LearnProgressStatus,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "learn_progress"
    }

    public data class UpdateAvailable(
        public val currentVersion: String,
        public val latestVersion: String,
        public val channel: String,
        public val releaseUrl: String? = null,
        public val updateCommand: String,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "update_available"
    }

    public data class SwarmUpdate(
        public val snapshot: Swarm.Snapshot,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "swarm_update"
    }

    public data class DreamUpdate(
        public val snapshot: Dream.Snapshot,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "dream_update"
    }

    public data class ScheduleTriggered(
        public val prompt: String? = null,
        public val scheduleId: String? = null,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "schedule_triggered"
    }

    public data class SkillAttachment(
        public val receipt: JsonElement,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "skill_attachment"
    }

    public data class PeerUpdate(
        public val event: JsonElement,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "peer_update"
    }

    public data class ResourceUpdate(
        public val event: JsonElement,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "resource_update"
    }

    public data class Ping(
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "ping"
    }

    // =========================================================================
    // Session Awareness Peer Lifecycle Events
    // =========================================================================

    public sealed interface SessionPeerEvent : AgentEvent

    public data class SessionPeerJoined(
        public val peer: ActiveAgentRecord,
        override val timestamp: String,
    ) : SessionPeerEvent {
        override val type: String = "session_peer_joined"
    }

    public data class SessionPeerUpdated(
        public val peer: ActiveAgentRecord,
        public val previous: ActiveAgentRecord,
        override val timestamp: String,
    ) : SessionPeerEvent {
        override val type: String = "session_peer_updated"
    }

    public data class SessionPeerLeft(
        public val peer: ActiveAgentRecord,
        override val timestamp: String,
    ) : SessionPeerEvent {
        override val type: String = "session_peer_left"
    }

    public data class SessionAwarenessError(
        public val operation: SessionAwarenessOperation,
        public val message: String,
        public val recoverable: Boolean = true,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "session_awareness_error"
    }

    // =========================================================================
    // Forward-Compatible Raw Fallback
    // =========================================================================

    public data class UnknownNotification(
        public val method: String,
        public val params: JsonElement,
        override val timestamp: String,
    ) : AgentEvent {
        override val type: String = "unknown_notification"
    }
}

/** Alias matching TypeScript (`SDKEvent`) and Java (`Event`) naming. */
public typealias SDKEvent = AgentEvent
public typealias Event = AgentEvent
