package ai.autohand.sdk.types

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Sealed hierarchy representing CLI-3 permission modes and legacy SDK aliases.
 */
@Serializable(with = PermissionModeSerializer::class)
public sealed interface PermissionMode {
    public val cliValue: String

    /** Prompt before risky tool actions. */
    public data object Interactive : PermissionMode {
        override val cliValue: String = "interactive"
    }

    /** Allow all tool actions without prompting. */
    public data object Unrestricted : PermissionMode {
        override val cliValue: String = "unrestricted"
    }

    /** Deny dangerous tool actions automatically. */
    public data object Restricted : PermissionMode {
        override val cliValue: String = "restricted"
    }

    /** Delegate permission prompts to an external callback handler. */
    public data object External : PermissionMode {
        override val cliValue: String = "external"
    }

    // Legacy compatibility aliases preserved for parity with TypeScript SDK call sites
    public data object Default : PermissionMode {
        override val cliValue: String = "default"
    }

    public data object AcceptEdits : PermissionMode {
        override val cliValue: String = "acceptEdits"
    }

    public data object BypassPermissions : PermissionMode {
        override val cliValue: String = "bypassPermissions"
    }

    public data object Plan : PermissionMode {
        override val cliValue: String = "plan"
    }

    public data object DontAsk : PermissionMode {
        override val cliValue: String = "dontAsk"
    }

    public data object Auto : PermissionMode {
        override val cliValue: String = "auto"
    }

    public data object Ask : PermissionMode {
        override val cliValue: String = "ask"
    }

    public data object Yolo : PermissionMode {
        override val cliValue: String = "yolo"
    }

    public companion object {
        // Java-style uppercase aliases for seamless cross-JVM familiarity
        public val INTERACTIVE: PermissionMode = Interactive
        public val UNRESTRICTED: PermissionMode = Unrestricted
        public val RESTRICTED: PermissionMode = Restricted
        public val EXTERNAL: PermissionMode = External

        public fun fromCliValue(value: String): PermissionMode = when (value.trim()) {
            "interactive" -> Interactive
            "unrestricted" -> Unrestricted
            "restricted" -> Restricted
            "external" -> External
            "default" -> Default
            "acceptEdits" -> AcceptEdits
            "bypassPermissions" -> BypassPermissions
            "plan" -> Plan
            "dontAsk" -> DontAsk
            "auto" -> Auto
            "ask" -> Ask
            "yolo" -> Yolo
            else -> throw IllegalArgumentException("Unsupported permission mode: $value")
        }

        internal fun requiresStartupRpc(mode: PermissionMode?): Boolean =
            mode != null &&
                mode != Plan &&
                mode != Default &&
                mode != Interactive &&
                mode != Ask &&
                mode != Yolo
    }
}

public object PermissionModeSerializer : KSerializer<PermissionMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ai.autohand.sdk.types.PermissionMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: PermissionMode) {
        encoder.encodeString(value.cliValue)
    }

    override fun deserialize(decoder: Decoder): PermissionMode =
        PermissionMode.fromCliValue(decoder.decodeString())
}

/**
 * CLI-3 permission prompt decisions, including compatibility aliases (`ALLOW`, `DENY`).
 */
@Serializable
public enum class PermissionDecision(public val cliValue: String) {
    @SerialName("allow_once") ALLOW_ONCE("allow_once"),
    @SerialName("deny_once") DENY_ONCE("deny_once"),
    @SerialName("allow_session") ALLOW_SESSION("allow_session"),
    @SerialName("deny_session") DENY_SESSION("deny_session"),
    @SerialName("allow_always_project") ALLOW_ALWAYS_PROJECT("allow_always_project"),
    @SerialName("allow_always_user") ALLOW_ALWAYS_USER("allow_always_user"),
    @SerialName("deny_always_project") DENY_ALWAYS_PROJECT("deny_always_project"),
    @SerialName("deny_always_user") DENY_ALWAYS_USER("deny_always_user"),
    @SerialName("alternative") ALTERNATIVE("alternative"),
    @SerialName("allow") ALLOW("allow"),
    @SerialName("deny") DENY("deny");

    public fun normalized(remember: Boolean? = null): PermissionDecision = when (this) {
        ALLOW -> if (remember == true) ALLOW_SESSION else ALLOW_ONCE
        DENY -> if (remember == true) DENY_SESSION else DENY_ONCE
        else -> this
    }
}

/**
 * Persistence scope for `allowPermission` and `denyPermission` helpers.
 */
@Serializable
public enum class DecisionScope(public val cliValue: String) {
    @SerialName("once") ONCE("once"),
    @SerialName("session") SESSION("session"),
    @SerialName("project") PROJECT("project"),
    @SerialName("user") USER("user");

    public fun toAllowDecision(): PermissionDecision = when (this) {
        ONCE -> PermissionDecision.ALLOW_ONCE
        SESSION -> PermissionDecision.ALLOW_SESSION
        PROJECT -> PermissionDecision.ALLOW_ALWAYS_PROJECT
        USER -> PermissionDecision.ALLOW_ALWAYS_USER
    }

    public fun toDenyDecision(): PermissionDecision = when (this) {
        ONCE -> PermissionDecision.DENY_ONCE
        SESSION -> PermissionDecision.DENY_SESSION
        PROJECT -> PermissionDecision.DENY_ALWAYS_PROJECT
        USER -> PermissionDecision.DENY_ALWAYS_USER
    }
}

@Serializable
public enum class PermissionRuleAction {
    @SerialName("allow") ALLOW,
    @SerialName("deny") DENY,
    @SerialName("prompt") PROMPT,
}

@Serializable
public data class PermissionRule(
    public val tool: String,
    public val pattern: String? = null,
    public val action: PermissionRuleAction,
)

@Serializable
public data class PermissionSettings(
    public val mode: PermissionMode? = null,
    public val allowList: List<String>? = null,
    public val denyList: List<String>? = null,
    public val rules: List<PermissionRule>? = null,
    public val rememberSession: Boolean? = null,
    public val denyPatterns: List<String>? = null,
    public val allowPatterns: List<String>? = null,
    public val availableTools: List<String>? = null,
    public val excludedTools: List<String>? = null,
    public val allPathsAllowed: Boolean? = null,
    public val allUrlsAllowed: Boolean? = null,
)

/**
 * Context metadata attached to a `permission_request` notification.
 */
@Serializable
public data class PermissionRequestContext(
    public val command: String? = null,
    public val path: String? = null,
    public val args: List<String>? = null,
)

/**
 * Parameters sent to `autohand.permissionResponse`.
 */
@Serializable
public data class PermissionResponseParams(
    public val requestId: String,
    public val decision: PermissionDecision? = null,
    public val allowed: Boolean? = null,
    public val alternative: String? = null,
    public val message: String? = null,
    public val remember: Boolean? = null,
) {
    public fun normalized(): PermissionResponseParams {
        val normalizedDecision = when {
            decision != null -> decision.normalized(remember)
            allowed != null && remember == true -> {
                if (allowed) PermissionDecision.ALLOW_SESSION else PermissionDecision.DENY_SESSION
            }
            else -> null
        }
        return copy(decision = normalizedDecision)
    }

    public companion object {
        public fun allow(requestId: String, scope: DecisionScope = DecisionScope.ONCE): PermissionResponseParams =
            PermissionResponseParams(requestId = requestId, decision = scope.toAllowDecision())

        public fun deny(
            requestId: String,
            scope: DecisionScope = DecisionScope.ONCE,
            message: String? = null,
        ): PermissionResponseParams =
            PermissionResponseParams(requestId = requestId, decision = scope.toDenyDecision(), message = message)

        public fun alternative(requestId: String, alternative: String): PermissionResponseParams =
            PermissionResponseParams(
                requestId = requestId,
                decision = PermissionDecision.ALTERNATIVE,
                allowed = false,
                alternative = alternative,
            )
    }
}

/**
 * Suspend callback invoked automatically when the CLI emits `autohand.permissionRequest`.
 *
 * Returning a non-null [PermissionResponseParams] automatically sends `autohand.permissionResponse`
 * on the active session; returning `null` leaves resolution to manual caller control.
 */
public fun interface PermissionHandler {
    public suspend fun onPermissionRequest(event: AgentEvent.PermissionRequest): PermissionResponseParams?
}
