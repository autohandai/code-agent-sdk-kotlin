package ai.autohand.sdk.types

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.AutohandDsl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement

@Serializable
public enum class ThinkingLevel(public val cliValue: String) {
    @SerialName("none") NONE("none"),
    @SerialName("normal") NORMAL("normal"),
    @SerialName("extended") EXTENDED("extended");
}

@Serializable
public data class PromptSelection(
    public val file: String,
    public val startLine: Int,
    public val endLine: Int,
    public val text: String,
)

@Serializable
public data class PromptAgentsMd(
    public val content: String? = null,
    public val path: String? = null,
    public val auto: Boolean? = null,
)

@Serializable
public data class PromptContext(
    public val files: List<String>? = null,
    public val selection: PromptSelection? = null,
    public val agentsMd: PromptAgentsMd? = null,
)

@Serializable
public data class ImageAttachment(
    public val data: String,
    public val mimeType: String = "image/png",
    public val filename: String? = null,
)

/**
 * Parameters for `autohand.prompt`, supporting context files, editor selections, images,
 * `AGENTS.md` injection, thinking depth, and host-side [stopWhen] conditions.
 */
@Serializable
public data class PromptParams(
    public val message: String,
    public val context: PromptContext? = null,
    public val images: List<ImageAttachment>? = null,
    public val thinkingLevel: ThinkingLevel? = null,
    @Transient
    public val agentsMdSource: String? = null,
    @Transient
    public val stopWhen: List<StopCondition> = emptyList(),
) {
    public fun withStopWhen(vararg conditions: StopCondition): PromptParams =
        copy(stopWhen = conditions.toList())

    internal fun toWireJson(): JsonObject = buildJsonObject {
        put("message", JsonPrimitive(message))
        context?.let { put("context", AutohandAgentSdk.JsonCodec.encodeToJsonElement(it)) }
        images?.takeIf { it.isNotEmpty() }?.let {
            put("images", AutohandAgentSdk.JsonCodec.encodeToJsonElement(it))
        }
        thinkingLevel?.let { put("thinkingLevel", JsonPrimitive(it.cliValue)) }
        if (stopWhen.isNotEmpty()) {
            put("stopWhen", buildJsonObject { put("mode", JsonPrimitive("host")) })
        }
    }
}

@AutohandDsl
public class PromptParamsBuilder(public var message: String) {
    public var files: List<String>? = null
    public var selection: PromptSelection? = null
    public var agentsMd: PromptAgentsMd? = null
    public var agentsMdSource: String? = null
    public var images: List<ImageAttachment>? = null
    public var thinkingLevel: ThinkingLevel? = null
    public var stopWhen: List<StopCondition> = emptyList()

    public fun stopWhen(vararg conditions: StopCondition) {
        stopWhen = stopWhen + conditions
    }

    public fun build(): PromptParams {
        val ctx = if (files != null || selection != null || agentsMd != null) {
            PromptContext(files = files, selection = selection, agentsMd = agentsMd)
        } else {
            null
        }
        return PromptParams(
            message = message,
            context = ctx,
            images = images,
            thinkingLevel = thinkingLevel,
            agentsMdSource = agentsMdSource,
            stopWhen = stopWhen,
        )
    }
}

public fun promptParams(message: String, block: PromptParamsBuilder.() -> Unit = {}): PromptParams =
    PromptParamsBuilder(message).apply(block).build()

@Serializable
public data class PromptResult(
    public val success: Boolean = true,
)

@Serializable
public data class AbortResult(
    public val success: Boolean = true,
)

@Serializable
public data class PlanModeSetResult(
    public val success: Boolean = true,
)

@Serializable
public data class AuthenticatedUser(
    public val id: String,
    public val email: String,
    public val name: String? = null,
    public val avatarUrl: String? = null,
)

/**
 * Current runtime session state returned by `autohand.getState`.
 */
@Serializable
public data class GetStateResult(
    public val status: String = "idle",
    public val sessionId: String? = null,
    public val model: String? = null,
    public val workspace: String? = null,
    public val contextPercent: Double = 0.0,
    public val messageCount: Int = 0,
    public val authenticatedUser: AuthenticatedUser? = null,
)

@Serializable
public data class GetMessagesParams(
    public val limit: Int? = null,
)

@Serializable
public data class RpcToolCall(
    public val id: String,
    public val name: String,
    public val args: Map<String, JsonElement> = emptyMap(),
)

@Serializable
public data class RpcMessage(
    public val id: String,
    public val role: String,
    public val content: String = "",
    public val timestamp: String = "",
    public val toolCalls: List<RpcToolCall>? = null,
)

@Serializable
public data class GetMessagesResult(
    public val messages: List<RpcMessage> = emptyList(),
)

/**
 * Real CLI-3 orchestrator context window breakdown returned by `autohand.getContextUsage`.
 */
@Serializable
public data class ContextUsage(
    public val systemPrompt: Long = 0L,
    public val tools: Long = 0L,
    public val messages: Long = 0L,
    public val mcpTools: Long = 0L,
    public val memoryFiles: Long = 0L,
    public val total: Long = 0L,
    public val contextWindow: Long? = null,
    public val usagePercent: Double? = null,
    public val isWarning: Boolean? = null,
    public val isCritical: Boolean? = null,
)

@Serializable
public data class AccountInfo(
    public val email: String,
    public val organization: String? = null,
    public val subscriptionType: String? = null,
)

@Serializable
public data class ModelInfo(
    public val id: String,
    public val displayName: String = "",
    public val description: String? = null,
    public val provider: String? = null,
)

@Serializable
public data class AgentInfo(
    public val id: String,
    public val name: String,
    public val description: String = "",
    public val tools: List<String>? = null,
    public val model: String? = null,
    public val source: String? = null,
    public val extensionId: String? = null,
    public val extensionVersion: String? = null,
    public val extensionScope: String? = null,
) {
    @Serializable
    internal data class Result(
        public val agents: List<AgentInfo> = emptyList(),
    )
}

public object Conversation {
    @Serializable
    public data class ResetResult(
        public val sessionId: String,
    )
}

public object BrowserHandoff {
    @Serializable
    public data class CreateParams(
        public val extensionId: String? = null,
        public val installUrl: String? = null,
    ) {
        public companion object {
            public fun defaults(): CreateParams = CreateParams()
        }
    }

    @Serializable
    public data class CreateResult(
        public val token: String,
        public val sessionId: String,
        public val workspaceRoot: String,
        public val createdAt: String,
        public val expiresAt: String,
        public val url: String,
    )

    @Serializable
    public data class AttachParams(
        public val token: String,
    )

    @Serializable
    public data class AttachResult(
        public val success: Boolean,
        public val sessionId: String? = null,
        public val workspaceRoot: String? = null,
        public val messageCount: Int? = null,
    )
}

/**
 * Browser extension capability negotiation (`autohand.browserCapabilities.set`).
 */
public object BrowserCapabilities {
    @Serializable
    public data class SetParams(
        public val protocolVersion: Int,
        public val extensionVersion: String,
        public val tools: List<String> = emptyList(),
    )

    @Serializable
    public data class SetResult(
        public val enabled: Boolean,
        public val protocolVersion: Int,
        public val tools: List<String> = emptyList(),
    )
}

public object PermissionAcknowledgement {
    @Serializable
    public data class Params(public val requestId: String)

    @Serializable
    public data class Result(public val success: Boolean)
}

public object DirectoryAccessResponse {
    @Serializable
    public data class Params(
        public val requestId: String,
        public val granted: Boolean,
    )

    @Serializable
    public data class Result(public val success: Boolean)
}

public object DirectoryAccessAcknowledgement {
    @Serializable
    public data class Params(public val requestId: String)

    @Serializable
    public data class Result(public val success: Boolean)
}

public object ChangesDecision {
    @Serializable
    public enum class Action(public val cliValue: String) {
        @SerialName("accept_all") ACCEPT_ALL("accept_all"),
        @SerialName("reject_all") REJECT_ALL("reject_all"),
        @SerialName("accept_selected") ACCEPT_SELECTED("accept_selected");
    }

    @Serializable
    public data class Params(
        public val batchId: String,
        public val action: Action,
        public val selectedChangeIds: List<String>? = null,
    )

    @Serializable
    public data class ChangeError(
        public val changeId: String,
        public val error: String,
    )

    @Serializable
    public data class Result(
        public val success: Boolean,
        public val appliedCount: Int = 0,
        public val skippedCount: Int = 0,
        public val errors: List<ChangeError>? = null,
    )
}

public object SessionHistory {
    @Serializable
    public data class Params(
        public val page: Int? = null,
        public val pageSize: Int? = null,
    ) {
        public companion object {
            public fun defaults(): Params = Params()
        }
    }

    @Serializable
    public data class Entry(
        public val sessionId: String,
        public val createdAt: String,
        public val lastActiveAt: String,
        public val projectName: String,
        public val model: String,
        public val messageCount: Int,
        public val status: String,
    )

    @Serializable
    public data class Result(
        public val sessions: List<Entry> = emptyList(),
        public val currentPage: Int = 1,
        public val totalPages: Int = 1,
        public val totalItems: Int = 0,
    )
}

public object SessionDetails {
    @Serializable
    public data class Params(public val sessionId: String)

    public sealed interface Result {
        public val success: Boolean
    }

    @Serializable
    public data class Success(
        override val success: Boolean = true,
        public val sessionId: String,
        public val projectName: String,
        public val model: String,
        public val messageCount: Int,
        public val status: String,
        public val createdAt: String,
        public val lastActiveAt: String,
        public val summary: String? = null,
        public val messages: List<RpcMessage> = emptyList(),
        public val workspaceRoot: String,
    ) : Result

    @Serializable
    public data class Failure(
        override val success: Boolean = false,
        public val error: String? = null,
    ) : Result
}

public object SessionAttachment {
    @Serializable
    public data class Params(public val sessionId: String)

    @Serializable
    public data class Result(
        public val success: Boolean,
        public val sessionId: String? = null,
        public val workspaceRoot: String? = null,
        public val messageCount: Int? = null,
        public val error: String? = null,
    )
}

public object YoloMode {
    @Serializable
    public data class Params(
        public val pattern: String,
        public val timeoutSeconds: Int? = null,
    )

    @Serializable
    public data class Result(
        public val success: Boolean,
        public val expiresIn: Int? = null,
    )
}

public object ContextCompaction {
    @Serializable
    public data class Params(public val enabled: Boolean)

    @Serializable
    public data class Result(public val enabled: Boolean)
}

@Serializable
public data class SessionStats(
    public val totalCost: Double = 0.0,
    public val totalTokens: Long = 0L,
    public val inputTokens: Long = 0L,
    public val outputTokens: Long = 0L,
    public val requestCount: Int = 0,
    public val durationSeconds: Double = 0.0,
    public val toolCallCount: Int = 0,
    public val startedAt: String = "",
    public val endedAt: String? = null,
)

@Serializable
public data class SessionMetadata(
    public val sessionId: String?,
    public val projectPath: String,
    public val model: String?,
    public val projectName: String = "Unknown",
    public val messageCount: Int = 0,
    public val status: String = "active",
    public val createdAt: String = "",
    public val lastActiveAt: String = "",
)
