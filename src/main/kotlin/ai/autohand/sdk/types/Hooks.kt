package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Canonical hook event names accepted by CLI-3 `HookManager`.
 */
@Serializable
public enum class HookEvent(public val cliValue: String) {
    @SerialName("session-start") SESSION_START("session-start"),
    @SerialName("session-end") SESSION_END("session-end"),
    @SerialName("pre-clear") PRE_CLEAR("pre-clear"),
    @SerialName("pre-prompt") PRE_PROMPT("pre-prompt"),
    @SerialName("pre-tool") PRE_TOOL("pre-tool"),
    @SerialName("post-tool") POST_TOOL("post-tool"),
    @SerialName("file-modified") FILE_MODIFIED("file-modified"),
    @SerialName("stop") STOP("stop"),
    @SerialName("post-response") POST_RESPONSE("post-response"),
    @SerialName("subagent-stop") SUBAGENT_STOP("subagent-stop"),
    @SerialName("permission-request") PERMISSION_REQUEST("permission-request"),
    @SerialName("notification") NOTIFICATION("notification"),
    @SerialName("session-error") SESSION_ERROR("session-error"),
    @SerialName("rate-limit") RATE_LIMIT("rate-limit"),
    @SerialName("program-status") PROGRAM_STATUS("program-status"),

    // Auto-mode events
    @SerialName("automode:start") AUTOMODE_START("automode:start"),
    @SerialName("automode:iteration") AUTOMODE_ITERATION("automode:iteration"),
    @SerialName("automode:checkpoint") AUTOMODE_CHECKPOINT("automode:checkpoint"),
    @SerialName("automode:pause") AUTOMODE_PAUSE("automode:pause"),
    @SerialName("automode:resume") AUTOMODE_RESUME("automode:resume"),
    @SerialName("automode:cancel") AUTOMODE_CANCEL("automode:cancel"),
    @SerialName("automode:complete") AUTOMODE_COMPLETE("automode:complete"),
    @SerialName("automode:error") AUTOMODE_ERROR("automode:error"),

    // Autoresearch events
    @SerialName("autoresearch:start") AUTORESEARCH_START("autoresearch:start"),
    @SerialName("autoresearch:pause") AUTORESEARCH_PAUSE("autoresearch:pause"),
    @SerialName("autoresearch:init") AUTORESEARCH_INIT("autoresearch:init"),
    @SerialName("autoresearch:before") AUTORESEARCH_BEFORE("autoresearch:before"),
    @SerialName("autoresearch:run") AUTORESEARCH_RUN("autoresearch:run"),
    @SerialName("autoresearch:after") AUTORESEARCH_AFTER("autoresearch:after"),
    @SerialName("autoresearch:log") AUTORESEARCH_LOG("autoresearch:log"),
    @SerialName("autoresearch:decision") AUTORESEARCH_DECISION("autoresearch:decision"),
    @SerialName("autoresearch:replay") AUTORESEARCH_REPLAY("autoresearch:replay"),
    @SerialName("autoresearch:rescore") AUTORESEARCH_RESCORE("autoresearch:rescore"),
    @SerialName("autoresearch:prune") AUTORESEARCH_PRUNE("autoresearch:prune"),
    @SerialName("autoresearch:complete") AUTORESEARCH_COMPLETE("autoresearch:complete"),
    @SerialName("autoresearch:error") AUTORESEARCH_ERROR("autoresearch:error"),

    // Learn & Goal events
    @SerialName("pre-learn") PRE_LEARN("pre-learn"),
    @SerialName("post-learn") POST_LEARN("post-learn"),
    @SerialName("goal-written:completed") GOAL_WRITTEN_COMPLETED("goal-written:completed"),

    // Team events
    @SerialName("team-created") TEAM_CREATED("team-created"),
    @SerialName("teammate-spawned") TEAMMATE_SPAWNED("teammate-spawned"),
    @SerialName("teammate-idle") TEAMMATE_IDLE("teammate-idle"),
    @SerialName("task-assigned") TASK_ASSIGNED("task-assigned"),
    @SerialName("task-completed") TASK_COMPLETED("task-completed"),
    @SerialName("team-shutdown") TEAM_SHUTDOWN("team-shutdown"),

    // Review events
    @SerialName("review:start") REVIEW_START("review:start"),
    @SerialName("review:end") REVIEW_END("review:end"),
    @SerialName("review:paused") REVIEW_PAUSED("review:paused"),
    @SerialName("review:failed") REVIEW_FAILED("review:failed"),
    @SerialName("review:completed") REVIEW_COMPLETED("review:completed"),

    // Mode & Context lifecycle events
    @SerialName("mode-change") MODE_CHANGE("mode-change"),
    @SerialName("context:compact") CONTEXT_COMPACT("context:compact"),
    @SerialName("context:overflow") CONTEXT_OVERFLOW("context:overflow"),
    @SerialName("context:warning") CONTEXT_WARNING("context:warning"),
    @SerialName("context:critical") CONTEXT_CRITICAL("context:critical");

    public fun toCliString(): String = cliValue

    public companion object {
        public val ALL_CLI_NAMES: List<String> = entries.map { it.cliValue }
    }
}

@Serializable
public data class HookFilter(
    public val tool: List<String>? = null,
    public val path: List<String>? = null,
)

@Serializable
public data class HookDefinition(
    public val event: HookEvent,
    public val command: String,
    public val description: String? = null,
    public val enabled: Boolean? = true,
    public val timeout: Int? = null,
    public val timeoutSeconds: Int? = null,
    @SerialName("async")
    public val runAsync: Boolean? = null,
    public val matcher: String? = null,
    public val filter: HookFilter? = null,
)

@Serializable
public data class HooksSettings(
    public val enabled: Boolean? = null,
    public val hooks: List<HookDefinition>? = null,
)

@Serializable
public data class HookResponse(
    public val decision: String? = null,
    public val reason: String? = null,
    @SerialName("continue")
    public val shouldContinue: Boolean? = null,
    public val stopReason: String? = null,
    public val updatedInput: Map<String, JsonElement>? = null,
    public val additionalContext: String? = null,
)

@Serializable
public data class GetHooksResult(
    public val settings: HooksSettings,
) {
    public val hooks: List<HookDefinition> get() = settings.hooks.orEmpty()
}

@Serializable
public data class AddHookResult(
    public val success: Boolean,
    public val hookId: String? = null,
    public val message: String? = null,
)

@Serializable
public data class RemoveHookResult(
    public val success: Boolean,
)

@Serializable
public data class ToggleHookResult(
    public val success: Boolean,
    public val enabled: Boolean = false,
)

@Serializable
public data class TestHookResult(
    public val hook: HookDefinition? = null,
    public val success: Boolean,
    public val stdout: String? = null,
    public val stderr: String? = null,
    public val error: String? = null,
    public val duration: Double = 0.0,
    public val exitCode: Int? = null,
    public val blockingError: Boolean? = null,
    public val response: HookResponse? = null,
    public val testMode: Boolean = true,
)
