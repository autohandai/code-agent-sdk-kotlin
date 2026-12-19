package ai.autohand.sdk.types

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.AutohandDsl
import ai.autohand.sdk.AutohandException
import ai.autohand.sdk.SessionAwarenessConfigException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Concurrent-session awareness tiers supported by CLI-3.
 */
@Serializable
public enum class SessionAwarenessTier(public val cliValue: String) {
    @SerialName("passive") PASSIVE("passive"),
    @SerialName("warn") WARN("warn"),
    @SerialName("coordinate") COORDINATE("coordinate");

    public companion object {
        public fun fromCliValue(raw: String): SessionAwarenessTier =
            entries.firstOrNull { it.cliValue == raw }
                ?: throw SessionAwarenessConfigException("Unsupported session awareness tier: $raw")
    }
}

/**
 * Concurrent-session configuration applied before CLI startup.
 */
@Serializable
public data class SessionsSettings(
    public val awareness: SessionAwarenessTier? = null,
)

/**
 * Git worktree startup configuration (`--worktree`, `--worktree <name>`, `--no-worktree`).
 */
public sealed interface WorktreeMode {
    public data object Enabled : WorktreeMode
    public data class Named(public val name: String) : WorktreeMode {
        init {
            require(name.isNotBlank()) { "Worktree name cannot be blank." }
        }
    }
    public data object Disabled : WorktreeMode
}

/**
 * CLI-3 calling client context (`--client-context`).
 */
@Serializable
public enum class ClientContext(public val cliValue: String) {
    @SerialName("cli") CLI("cli"),
    @SerialName("vscode") VSCODE("vscode"),
    @SerialName("browser") BROWSER("browser"),
    @SerialName("slack") SLACK("slack"),
    @SerialName("api") API("api"),
    @SerialName("restricted") RESTRICTED("restricted"),
    @SerialName("blueprint") BLUEPRINT("blueprint");

    public companion object {
        public fun normalize(raw: String): String {
            val trimmed = raw.trim().lowercase()
            return if (trimmed == "chrome") "browser" else trimmed
        }
    }
}

/**
 * Search engine provider override (`--search-engine`).
 */
@Serializable
public enum class SearchEngine(public val cliValue: String) {
    @SerialName("autohand") AUTOHAND("autohand"),
    @SerialName("browser-profile") BROWSER_PROFILE("browser-profile"),
    @SerialName("exa") EXA("exa"),
    @SerialName("google") GOOGLE("google"),
    @SerialName("brave") BRAVE("brave"),
    @SerialName("duckduckgo") DUCKDUCKGO("duckduckgo"),
    @SerialName("parallel") PARALLEL("parallel");
}

/**
 * Locations searched for `SKILL.md` definitions.
 */
@Serializable
public enum class SkillSource(public val cliValue: String) {
    @SerialName("codex-user") CODEX_USER("codex-user"),
    @SerialName("codex-project") CODEX_PROJECT("codex-project"),
    @SerialName("claude-user") CLAUDE_USER("claude-user"),
    @SerialName("claude-project") CLAUDE_PROJECT("claude-project"),
    @SerialName("autohand-user") AUTOHAND_USER("autohand-user"),
    @SerialName("autohand-project") AUTOHAND_PROJECT("autohand-project"),
    @SerialName("community") COMMUNITY("community");
}

@Serializable
public enum class SkillScope(public val cliValue: String) {
    @SerialName("user") USER("user"),
    @SerialName("project") PROJECT("project");
}

/**
 * Reference to a built-in skill name or a local `SKILL.md` file path.
 */
@Serializable
public data class SkillReference(
    public val name: String,
    public val path: String? = null,
    public val scope: SkillScope? = null,
) {
    public companion object {
        public fun named(name: String): SkillReference = SkillReference(name = name)

        public fun fromPath(path: String, name: String? = null, scope: SkillScope? = null): SkillReference {
            val resolvedName = name ?: extractSkillNameFromPath(path)
            return SkillReference(name = resolvedName, path = path, scope = scope)
        }

        public fun parse(raw: String): SkillReference =
            if (isSkillFilePath(raw)) fromPath(raw) else named(raw)
    }
}

public fun isSkillFilePath(reference: String): Boolean =
    reference.contains('/') || reference.contains('\\') || reference.endsWith(".md", ignoreCase = true)

public fun getSkillName(reference: SkillReference): String =
    if (reference.name.isNotBlank()) {
        if (reference.path == null && isSkillFilePath(reference.name)) {
            extractSkillNameFromPath(reference.name)
        } else {
            reference.name
        }
    } else {
        reference.path?.let(::extractSkillNameFromPath) ?: "custom-skill"
    }

public fun getSkillPath(reference: SkillReference): String? =
    reference.path?.takeIf { it.isNotBlank() }
        ?: reference.name.takeIf { isSkillFilePath(it) }

private fun extractSkillNameFromPath(path: String): String {
    val parts = path.split('/', '\\').filter { it.isNotBlank() }
    val last = parts.lastOrNull() ?: return "custom-skill"
    if (last.equals("skill.md", ignoreCase = true) && parts.size > 1) {
        return parts[parts.size - 2]
    }
    return last.removeSuffix(".md").removeSuffix(".MD").ifBlank { "custom-skill" }
}

@Serializable
public data class SkillSettings(
    public val autoSkill: Boolean? = null,
    public val skills: List<SkillReference> = emptyList(),
    public val sources: List<SkillSource> = emptyList(),
    public val installMissing: Boolean? = null,
)

@Serializable
public data class SessionSettings(
    public val persistSession: Boolean? = null,
    public val sessionId: String? = null,
    public val resume: Boolean? = null,
    @SerialName("continue")
    public val continueSession: Boolean? = null,
    public val sessionPath: String? = null,
    public val autoSaveInterval: Int? = null,
)

@Serializable
public data class ContextSettings(
    public val contextCompact: Boolean? = null,
    public val maxTokens: Int? = null,
    public val compressionThreshold: Double? = null,
    public val summarizationThreshold: Double? = null,
)

@Serializable
public data class AgentsMdSettings(
    public val enabled: Boolean? = null,
    public val create: Boolean? = null,
    public val path: String? = null,
    public val autoUpdate: Boolean? = null,
    public val includeTechStack: Boolean? = null,
    public val includeCommands: Boolean? = null,
    public val includeSkills: Boolean? = null,
    public val includeConventions: Boolean? = null,
)

/**
 * Runtime feature settings applied via `autohand.applyFlagSettings` or run-settings overlay.
 */
@Serializable
public data class FeatureFlagSettings(
    public val environment: String? = null,
    public val remoteOverrides: Map<String, String>? = null,
    public val usageV2: Boolean? = null,
    public val awsBedrockProvider: Boolean? = null,
    public val slashGoal: Boolean? = null,
    public val tokenUsageStatus: Boolean? = null,
    public val experimentalFork: Boolean? = null,
    public val experimentalClone: Boolean? = null,
    public val experimentalHandoff: Boolean? = null,
)

/**
 * Private run-only JSON settings envelope paired with `--sdk-settings-version 1` and `AUTOHAND_RUN_SETTINGS`.
 */
@Serializable
public data class RunSettingsEnvelope(
    public val features: FeatureFlagSettings? = null,
    public val sessions: SessionsSettings? = null,
    public val providerSettings: Map<String, JsonElement>? = null,
) {
    public fun toJsonObject(): JsonObject = buildJsonObject {
        if (features != null) {
            put("features", AutohandAgentSdk.JsonCodec.encodeToJsonElement(features))
        }
        if (sessions != null) {
            put("sessions", AutohandAgentSdk.JsonCodec.encodeToJsonElement(sessions))
        }
        providerSettings?.forEach { (key, value) ->
            put(key, value)
        }
    }
}

/**
 * Typed `AUTOHAND_*` environment variables forwarded to the CLI subprocess.
 */
public data class AutohandEnvVars(
    public val autohandProvider: ProviderId? = null,
    public val autohandRunSettings: String? = null,
    public val autohandHome: String? = null,
    public val autohandApiUrl: String? = null,
    public val autohandAuthUrl: String? = null,
    public val autohandAuthApiUrl: String? = null,
    public val autohandAccountId: String? = null,
    public val autohandConfig: String? = null,
    public val autohandAiApiKey: String? = null,
    public val autohandAiBaseUrl: String? = null,
    public val autohandAiPlan: String? = null,
    public val autohandModel: String? = null,
    public val autohandOffline: String? = null,
    public val autohandDebug: String? = null,
    public val autohandCodeSimple: String? = null,
    public val autohandClientName: String? = null,
    public val autohandClientVersion: String? = null,
    public val autohandCode: String? = null,
    public val autohandLocale: String? = null,
    public val autohandNoBanner: String? = null,
    public val autohandNoIdleLogout: String? = null,
    public val autohandNonInteractive: String? = null,
    public val autohandPermissionCallbackTimeout: String? = null,
    public val autohandPermissionCallbackUrl: String? = null,
    public val autohandSecret: String? = null,
    public val autohandShareUrl: String? = null,
    public val autohandSkipPing: String? = null,
    public val autohandSkipUpdateCheck: String? = null,
    public val autohandSkipUpdatePrompt: String? = null,
    public val autohandDisableAutoReport: String? = null,
    public val autohandFeatureAutohandInference: String? = null,
    public val autohandInferenceEnabled: String? = null,
    public val autohandStreamToolOutput: String? = null,
    public val autohandTerminalRegions: String? = null,
    public val autohandThinkingLevel: String? = null,
    public val autohandTmuxLaunched: String? = null,
    public val autohandYes: String? = null,
) {
    public fun toEnvironmentMap(): Map<String, String> = buildMap {
        autohandProvider?.let { put("AUTOHAND_PROVIDER", it.cliValue) }
        autohandRunSettings?.let { put("AUTOHAND_RUN_SETTINGS", it) }
        autohandHome?.let { put("AUTOHAND_HOME", it) }
        autohandApiUrl?.let { put("AUTOHAND_API_URL", it) }
        autohandAuthUrl?.let { put("AUTOHAND_AUTH_URL", it) }
        autohandAuthApiUrl?.let { put("AUTOHAND_AUTH_API_URL", it) }
        autohandAccountId?.let { put("AUTOHAND_ACCOUNT_ID", it) }
        autohandConfig?.let { put("AUTOHAND_CONFIG", it) }
        autohandAiApiKey?.let { put("AUTOHAND_AI_API_KEY", it) }
        autohandAiBaseUrl?.let { put("AUTOHAND_AI_BASE_URL", it) }
        autohandAiPlan?.let { put("AUTOHAND_AI_PLAN", it) }
        autohandModel?.let { put("AUTOHAND_MODEL", it) }
        autohandOffline?.let { put("AUTOHAND_OFFLINE", it) }
        autohandDebug?.let { put("AUTOHAND_DEBUG", it) }
        autohandCodeSimple?.let { put("AUTOHAND_CODE_SIMPLE", it) }
        autohandClientName?.let { put("AUTOHAND_CLIENT_NAME", it) }
        autohandClientVersion?.let { put("AUTOHAND_CLIENT_VERSION", it) }
        autohandCode?.let { put("AUTOHAND_CODE", it) }
        autohandLocale?.let { put("AUTOHAND_LOCALE", it) }
        autohandNoBanner?.let { put("AUTOHAND_NO_BANNER", it) }
        autohandNoIdleLogout?.let { put("AUTOHAND_NO_IDLE_LOGOUT", it) }
        autohandNonInteractive?.let { put("AUTOHAND_NON_INTERACTIVE", it) }
        autohandPermissionCallbackTimeout?.let { put("AUTOHAND_PERMISSION_CALLBACK_TIMEOUT", it) }
        autohandPermissionCallbackUrl?.let { put("AUTOHAND_PERMISSION_CALLBACK_URL", it) }
        autohandSecret?.let { put("AUTOHAND_SECRET", it) }
        autohandShareUrl?.let { put("AUTOHAND_SHARE_URL", it) }
        autohandSkipPing?.let { put("AUTOHAND_SKIP_PING", it) }
        autohandSkipUpdateCheck?.let { put("AUTOHAND_SKIP_UPDATE_CHECK", it) }
        autohandSkipUpdatePrompt?.let { put("AUTOHAND_SKIP_UPDATE_PROMPT", it) }
        autohandDisableAutoReport?.let { put("AUTOHAND_DISABLE_AUTO_REPORT", it) }
        autohandFeatureAutohandInference?.let { put("AUTOHAND_FEATURE_AUTOHAND_INFERENCE", it) }
        autohandInferenceEnabled?.let { put("AUTOHAND_INFERENCE_ENABLED", it) }
        autohandStreamToolOutput?.let { put("AUTOHAND_STREAM_TOOL_OUTPUT", it) }
        autohandTerminalRegions?.let { put("AUTOHAND_TERMINAL_REGIONS", it) }
        autohandThinkingLevel?.let { put("AUTOHAND_THINKING_LEVEL", it) }
        autohandTmuxLaunched?.let { put("AUTOHAND_TMUX_LAUNCHED", it) }
        autohandYes?.let { put("AUTOHAND_YES", it) }
    }
}

/**
 * Immutable configuration for [ai.autohand.sdk.sdk.AutohandSDK].
 */
public data class SdkConfig(
    public val cwd: String = ".",
    public val cliPath: String? = null,
    public val debug: Boolean = false,
    public val timeoutMs: Long = 300_000L,
    public val configPath: String? = null,

    // Provider & Auth
    public val model: String? = null,
    public val provider: ProviderId? = null,
    public val validateProvider: Boolean = false,
    public val apiKey: String? = null,
    public val baseUrl: String? = null,
    public val autohandAiPlan: AutohandAiPlan? = null,
    public val openaiAuthMode: OpenAiAuthMode? = null,
    public val reasoningEffort: ReasoningEffort? = null,
    public val chatgptAccessToken: String? = null,
    public val chatgptAccountId: String? = null,
    public val azureAuthMethod: AzureAuthMethod? = null,
    public val azureTenantId: String? = null,
    public val azureClientId: String? = null,
    public val azureClientSecret: String? = null,
    public val azureResourceName: String? = null,
    public val azureDeploymentName: String? = null,
    public val azureApiVersion: String? = null,
    public val xaiAuthMode: XaiAuthMode? = null,
    public val bedrockApiMode: BedrockApiMode? = null,
    public val bedrockAuthMode: BedrockAuthMode? = null,
    public val bedrockRegion: String? = null,
    public val port: Int? = null,
    public val temperature: Double? = null,

    // Permissions & Execution Guards
    public val permissionMode: PermissionMode? = null,
    public val permissions: PermissionSettings? = null,
    public val permissionHandler: PermissionHandler? = null,
    public val unrestricted: Boolean? = null,
    public val restricted: Boolean? = null,
    public val planMode: Boolean? = null,
    public val plan: Boolean? = null,
    public val yolo: String? = null,
    public val yoloTimeout: Int? = null,
    public val allowedTools: List<String> = emptyList(),
    public val disallowedTools: List<String> = emptyList(),

    // Execution & Limits
    public val autoMode: Boolean? = null,
    public val autoSkill: Boolean? = null,
    public val autoCommit: Boolean? = null,
    public val bare: Boolean? = null,
    public val daemon: Boolean? = null,
    public val noDaemon: Boolean? = null,
    public val offline: Boolean? = null,
    public val ephemeral: Boolean? = null,
    public val worktree: WorktreeMode? = null,
    public val clientContext: String? = null,
    public val searchEngine: String? = null,
    public val profile: String? = null,
    public val configOverrides: List<String> = emptyList(),
    public val dream: Boolean? = null,
    public val browser: Boolean? = null,
    public val idleLogout: Boolean? = null,
    public val maxIterations: Int? = null,
    public val maxRuntime: Int? = null,
    public val maxRequests: Int? = null,
    public val maxDuration: Int? = null,
    @Deprecated("CLI-3 prefers maxIterations, maxRuntime, maxTokens, or maxDuration over maxCost.")
    public val maxCost: Double? = null,

    // System Prompts & AGENTS.md
    public val systemPrompt: String? = null,
    public val systemPromptFile: String? = null,
    public val appendSystemPrompt: String? = null,
    public val appendSystemPromptFile: String? = null,
    public val agentsMd: AgentsMdSettings? = null,

    // Context
    public val contextCompact: Boolean? = null,
    public val context: ContextSettings? = null,

    // Session & Session Awareness
    public val sessionId: String? = null,
    public val persistSession: Boolean? = null,
    public val resume: Boolean? = null,
    public val continueSession: Boolean? = null,
    public val fork: String? = null,
    public val sessionPath: String? = null,
    public val autoSaveInterval: Int? = null,
    public val sdkSessionReference: String? = null,
    public val sdkResumeLast: Boolean? = null,
    public val session: SessionSettings? = null,
    public val sessions: SessionsSettings? = null,

    // Skills, MCP, Agents, Plugins
    public val skills: List<SkillReference> = emptyList(),
    public val skillSources: List<SkillSource> = emptyList(),
    public val installMissingSkills: Boolean? = null,
    public val skillSettings: SkillSettings? = null,
    public val mcpConfig: String? = null,
    public val mcpServers: Map<String, McpServerConfig> = emptyMap(),
    public val agents: String? = null,
    public val pluginDir: String? = null,
    public val displayLanguage: String? = null,
    public val additionalDirectories: List<String> = emptyList(),

    // Hooks, Features, Run Overlay, Environment, Extra CLI Args
    public val hooks: HooksSettings? = null,
    public val features: FeatureFlagSettings? = null,
    public val runSettings: RunSettingsEnvelope? = null,
    public val environment: Map<String, String> = emptyMap(),
    public val envVars: AutohandEnvVars? = null,
    public val extraArgs: List<String> = emptyList(),
) {
    /**
     * Resolves the effective [ProviderId], checking explicit [provider] first and optionally
     * detecting from [model] when [validateProvider] is enabled.
     */
    public fun resolvedProvider(): ProviderId? =
        provider ?: if (validateProvider && !model.isNullOrBlank()) detectProviderFromModel(model) else null

    /**
     * Builds the exact CLI-3 argument vector for `--mode rpc`.
     */
    public fun buildCliArgs(overrideConfigPath: String? = null, includeRunSettingsFlag: Boolean = false): List<String> {
        val args = ArrayList<String>(32)
        args.add("--mode")
        args.add("rpc")

        val effectiveConfigPath = overrideConfigPath ?: configPath?.takeIf { it.isNotBlank() }
        if (effectiveConfigPath != null) {
            args.add("--config")
            args.add(effectiveConfigPath)
        }
        val runtimeSettings = buildEffectiveRunSettings()
        if (includeRunSettingsFlag || runtimeSettings.isNotEmpty()) {
            args.add("--sdk-settings-version")
            args.add("1")
        }

        if (bare == true) args.add("--bare")
        if (noDaemon == true || daemon == false) args.add("--no-daemon")
        if (offline == true) args.add("--offline")
        if (ephemeral == true) args.add("--ephemeral")
        when (val wt = worktree) {
            WorktreeMode.Enabled -> args.add("--worktree")
            is WorktreeMode.Named -> {
                args.add("--worktree")
                args.add(wt.name)
            }
            WorktreeMode.Disabled -> args.add("--no-worktree")
            null -> Unit
        }
        clientContext?.takeIf { it.isNotBlank() }?.let {
            args.add("--client-context")
            args.add(ClientContext.normalize(it))
        }
        if (unrestricted == true) args.add("--unrestricted")
        if (restricted == true) args.add("--restricted")
        if (plan == true) args.add("--plan")
        if (autoMode == true) args.add("--auto-mode")
        val effectiveAutoSkill = skillSettings?.autoSkill ?: autoSkill
        if (effectiveAutoSkill == true) args.add("--auto-skill")
        // CLI-3 fix: -c is now --continue; autoCommit MUST emit --auto-commit
        if (autoCommit == true) args.add("--auto-commit")
        if (idleLogout == false) args.add("--no-idle-logout")

        val effectiveCompact = context?.contextCompact ?: contextCompact
        if (effectiveCompact == false) args.add("--no-context-compact")
        if (effectiveCompact == true) args.add("--context-compact")

        if (dream == true) {
            args.add("--dream")
            args.add("on")
        } else if (dream == false) {
            args.add("--no-dream")
        }

        if (browser == true) args.add("--browser")
        if (browser == false) args.add("--no-browser")

        val effectivePersist = session?.persistSession ?: persistSession
        if (effectivePersist == true) args.add("--persist-session")
        val effectiveSessionId = session?.sessionId ?: sessionId
        addOption(args, "--session-id", effectiveSessionId)
        val effectiveResume = session?.resume ?: resume
        if (effectiveResume == true) args.add("--resume")
        val effectiveContinue = session?.continueSession ?: continueSession
        if (effectiveContinue == true) args.add("--continue")
        addOption(args, "--fork", fork)
        addOption(args, "--session-path", session?.sessionPath ?: sessionPath)
        addOption(args, "--auto-save-interval", session?.autoSaveInterval ?: autoSaveInterval)
        addOption(args, "--sdk-session-reference", sdkSessionReference)
        if (sdkResumeLast == true) args.add("--sdk-resume-last")

        if (agentsMd?.enabled == false) args.add("--no-agents-md")
        if (agentsMd?.enabled == true) args.add("--agents-md")
        if (agentsMd?.create == true) args.add("--agents-md-create")
        addOption(args, "--agents-md-path", agentsMd?.path)
        if (agentsMd?.autoUpdate == true) args.add("--agents-md-auto-update")

        addOption(args, "--max-tokens", context?.maxTokens)
        addOption(args, "--compression-threshold", context?.compressionThreshold)
        addOption(args, "--summarization-threshold", context?.summarizationThreshold)

        val allSkills = buildList {
            addAll(skills)
            skillSettings?.skills?.let(::addAll)
        }
        val skillNames = allSkills.map(::getSkillName).filter { it.isNotBlank() }.distinct()
        if (skillNames.isNotEmpty()) {
            args.add("--skills")
            args.add(skillNames.joinToString(","))
        }

        val effectiveSources = (skillSources + (skillSettings?.sources ?: emptyList())).distinct()
        if (effectiveSources.isNotEmpty()) {
            args.add("--skill-sources")
            args.add(effectiveSources.joinToString(",") { it.cliValue })
        }
        if ((skillSettings?.installMissing ?: installMissingSkills) == true) {
            args.add("--install-missing-skills")
        }

        if (allowedTools.isNotEmpty()) {
            args.add("--allowed-tools")
            args.add(allowedTools.joinToString(","))
        }
        if (disallowedTools.isNotEmpty()) {
            args.add("--disallowed-tools")
            args.add(disallowedTools.joinToString(","))
        }

        addOption(args, "--max-iterations", maxIterations)
        addOption(args, "--max-runtime", maxRuntime)
        addOption(args, "--max-requests", maxRequests)
        addOption(args, "--max-duration", maxDuration)
        @Suppress("DEPRECATION")
        addOption(args, "--max-cost", maxCost)
        addOption(args, "--search-engine", searchEngine)
        addOption(args, "--profile", profile)
        for (override in configOverrides) {
            if (override.isNotBlank()) {
                args.add("--set")
                args.add(override)
            }
        }

        addOption(args, "--display-language", displayLanguage)
        addOption(args, "--sys-prompt", systemPrompt)
        addOption(args, "--system-prompt-file", systemPromptFile)
        addOption(args, "--append-sys-prompt", appendSystemPrompt)
        addOption(args, "--append-system-prompt-file", appendSystemPromptFile)
        addOption(args, "--mcp-config", mcpConfig)
        addOption(args, "--agents", agents)
        addOption(args, "--plugin-dir", pluginDir)
        addOption(args, "--model", model)
        addOption(args, "--temperature", temperature)
        addOption(args, "--yolo", yolo)
        addOption(args, "--yolo-timeout", yoloTimeout)

        for (dir in additionalDirectories) {
            addOption(args, "--add-dir", dir)
        }
        args.addAll(extraArgs)
        return args
    }

    /**
     * Computes the process environment variables forwarded to the CLI subprocess.
     *
     * Explicit [provider] always wins over inherited/custom environment variables via `AUTOHAND_PROVIDER`.
     */
    public fun buildProcessEnvironment(): Map<String, String> {
        val env = LinkedHashMap<String, String>()
        env["AUTOHAND_STREAM_TOOL_OUTPUT"] = "1"
        env.putAll(environment)
        envVars?.toEnvironmentMap()?.let(env::putAll)

        val effectiveProvider = provider
        if (effectiveProvider == BuiltInProvider.AUTOHANDAI) {
            env.putIfAbsent("AUTOHAND_AI_PLAN", (autohandAiPlan ?: AutohandAiPlan.CLOUD).cliValue)
            if (!apiKey.isNullOrBlank()) {
                env.putIfAbsent("AUTOHAND_AI_API_KEY", apiKey)
            }
            if (!baseUrl.isNullOrBlank()) {
                env.putIfAbsent("AUTOHAND_AI_BASE_URL", baseUrl)
            }
        }
        if (offline == true) {
            env.putIfAbsent("AUTOHAND_OFFLINE", "1")
        }
        val runtimeSettings = buildEffectiveRunSettings()
        if (runtimeSettings.isNotEmpty()) {
            env["AUTOHAND_RUN_SETTINGS"] = AutohandAgentSdk.JsonCodec.encodeToString(
                JsonObject.serializer(),
                runtimeSettings,
            )
        }
        if (effectiveProvider != null) {
            env["AUTOHAND_PROVIDER"] = effectiveProvider.cliValue
        }
        return env
    }

    /**
     * Synthesizes the private CLI-3 `AUTOHAND_RUN_SETTINGS` JSON envelope from [runSettings],
     * [features], [sessions], and provider-specific auth/endpoint options.
     */
    public fun buildEffectiveRunSettings(): JsonObject {
        var merged = runSettings?.toJsonObject() ?: JsonObject(emptyMap())
        if (features != null) {
            merged = deepMergeJsonObjects(
                merged,
                buildJsonObject { put("features", AutohandAgentSdk.JsonCodec.encodeToJsonElement(features)) },
            )
        }
        val awarenessTier = sessions?.awareness
        if (awarenessTier != null) {
            merged = deepMergeJsonObjects(
                merged,
                buildJsonObject {
                    put("sessions", buildJsonObject { put("awareness", JsonPrimitive(awarenessTier.cliValue)) })
                },
            )
        }

        val targetProvider = provider ?: if (!model.isNullOrBlank() && hasProviderSpecificSettings()) {
            detectProviderFromModel(model)
        } else {
            null
        } ?: return merged

        val sectionFields = LinkedHashMap<String, JsonElement>()
        model?.let { sectionFields["model"] = JsonPrimitive(it) }
        reasoningEffort?.let { sectionFields["reasoningEffort"] = JsonPrimitive(it.cliValue) }

        if (!apiKey.isNullOrBlank()) {
            val keyField = if (targetProvider == BuiltInProvider.VERTEXAI) "authToken" else "apiKey"
            sectionFields[keyField] = JsonPrimitive(apiKey)
            when (targetProvider) {
                BuiltInProvider.AUTOHANDAI, BuiltInProvider.OPENAI, BuiltInProvider.XAI ->
                    sectionFields["authMode"] = JsonPrimitive("api-key")
                BuiltInProvider.AZURE ->
                    sectionFields["authMethod"] = JsonPrimitive("api-key")
                BuiltInProvider.BEDROCK ->
                    sectionFields["authMode"] = JsonPrimitive("bedrock-api-key")
                else -> Unit
            }
        }

        if (!baseUrl.isNullOrBlank()) {
            val urlKey = if (targetProvider == BuiltInProvider.VERTEXAI || targetProvider == BuiltInProvider.BEDROCK) {
                "endpoint"
            } else {
                "baseUrl"
            }
            val urlVal = if (targetProvider == BuiltInProvider.VERTEXAI) extractVertexHost(baseUrl) else baseUrl
            sectionFields[urlKey] = JsonPrimitive(urlVal)
        } else if (port != null &&
            (targetProvider == BuiltInProvider.OLLAMA ||
                targetProvider == BuiltInProvider.LLAMACPP ||
                targetProvider == BuiltInProvider.MLX)
        ) {
            sectionFields["baseUrl"] = JsonPrimitive("http://localhost:$port")
        }

        when (targetProvider) {
            BuiltInProvider.AUTOHANDAI -> {
                if (autohandAiPlan != null) {
                    sectionFields["plan"] = JsonPrimitive(autohandAiPlan.cliValue)
                } else if (!apiKey.isNullOrBlank() || !baseUrl.isNullOrBlank()) {
                    val existingPlan = (merged["autohandai"] as? JsonObject)?.get("plan")
                    if (existingPlan == null) {
                        sectionFields["plan"] = JsonPrimitive("cloud")
                    }
                }
            }
            BuiltInProvider.OPENAI -> {
                openaiAuthMode?.let { sectionFields["authMode"] = JsonPrimitive(it.cliValue) }
                chatgptAccessToken?.let { sectionFields["chatgptAccessToken"] = JsonPrimitive(it) }
                chatgptAccountId?.let { sectionFields["chatgptAccountId"] = JsonPrimitive(it) }
            }
            BuiltInProvider.XAI -> {
                xaiAuthMode?.let { sectionFields["authMode"] = JsonPrimitive(it.cliValue) }
            }
            BuiltInProvider.BEDROCK -> {
                bedrockApiMode?.let { sectionFields["apiMode"] = JsonPrimitive(it.cliValue) }
                bedrockAuthMode?.let { sectionFields["authMode"] = JsonPrimitive(it.cliValue) }
                bedrockRegion?.let { sectionFields["region"] = JsonPrimitive(it) }
            }
            BuiltInProvider.AZURE -> {
                azureAuthMethod?.let { sectionFields["authMethod"] = JsonPrimitive(it.cliValue) }
                azureTenantId?.let { sectionFields["tenantId"] = JsonPrimitive(it) }
                azureClientId?.let { sectionFields["clientId"] = JsonPrimitive(it) }
                azureClientSecret?.let { sectionFields["clientSecret"] = JsonPrimitive(it) }
                azureResourceName?.let { sectionFields["resourceName"] = JsonPrimitive(it) }
                azureDeploymentName?.let { sectionFields["deploymentName"] = JsonPrimitive(it) }
                azureApiVersion?.let { sectionFields["apiVersion"] = JsonPrimitive(it) }
            }
            else -> Unit
        }

        if (sectionFields.isEmpty()) return merged
        val sectionObj = JsonObject(sectionFields)
        val providerOverlay = when (targetProvider) {
            is ProviderId.Custom -> buildJsonObject {
                put("customProviders", buildJsonObject { put(targetProvider.id, sectionObj) })
            }
            is ProviderId.Extension -> buildJsonObject {
                put("extensionProviders", buildJsonObject { put(targetProvider.cliValue, sectionObj) })
            }
            else -> buildJsonObject {
                put(targetProvider.cliValue, sectionObj)
            }
        }
        return deepMergeJsonObjects(merged, providerOverlay)
    }

    private fun hasProviderSpecificSettings(): Boolean =
        !apiKey.isNullOrBlank() ||
            !baseUrl.isNullOrBlank() ||
            port != null ||
            autohandAiPlan != null ||
            openaiAuthMode != null ||
            reasoningEffort != null ||
            !chatgptAccessToken.isNullOrBlank() ||
            !chatgptAccountId.isNullOrBlank() ||
            xaiAuthMode != null ||
            bedrockApiMode != null ||
            bedrockAuthMode != null ||
            !bedrockRegion.isNullOrBlank() ||
            azureAuthMethod != null ||
            !azureTenantId.isNullOrBlank() ||
            !azureClientId.isNullOrBlank() ||
            !azureClientSecret.isNullOrBlank() ||
            !azureResourceName.isNullOrBlank() ||
            !azureDeploymentName.isNullOrBlank() ||
            !azureApiVersion.isNullOrBlank()

    internal fun skillFilesToCopy(): List<SkillReference> =
        buildList {
            addAll(skills)
            skillSettings?.skills?.let(::addAll)
        }.filter { getSkillPath(it) != null }

    private fun addOption(args: MutableList<String>, flag: String, value: Any?) {
        val str = value?.toString()?.takeIf { it.isNotBlank() } ?: return
        args.add(flag)
        args.add(str)
    }
}

/** Alias matching Java and TypeScript casing (`SDKConfig`). */
public typealias SDKConfig = SdkConfig

/**
 * Idiomatic Kotlin DSL builder for [SdkConfig].
 */
@AutohandDsl
public class SdkConfigBuilder(base: SdkConfig = SdkConfig()) {
    public var cwd: String = base.cwd
    public var cliPath: String? = base.cliPath
    public var debug: Boolean = base.debug
    public var timeoutMs: Long = base.timeoutMs
    public var configPath: String? = base.configPath

    public var model: String? = base.model
    public var provider: ProviderId? = base.provider
    public var validateProvider: Boolean = base.validateProvider
    public var apiKey: String? = base.apiKey
    public var baseUrl: String? = base.baseUrl
    public var autohandAiPlan: AutohandAiPlan? = base.autohandAiPlan
    public var openaiAuthMode: OpenAiAuthMode? = base.openaiAuthMode
    public var reasoningEffort: ReasoningEffort? = base.reasoningEffort
    public var chatgptAccessToken: String? = base.chatgptAccessToken
    public var chatgptAccountId: String? = base.chatgptAccountId
    public var azureAuthMethod: AzureAuthMethod? = base.azureAuthMethod
    public var azureTenantId: String? = base.azureTenantId
    public var azureClientId: String? = base.azureClientId
    public var azureClientSecret: String? = base.azureClientSecret
    public var azureResourceName: String? = base.azureResourceName
    public var azureDeploymentName: String? = base.azureDeploymentName
    public var azureApiVersion: String? = base.azureApiVersion
    public var xaiAuthMode: XaiAuthMode? = base.xaiAuthMode
    public var bedrockApiMode: BedrockApiMode? = base.bedrockApiMode
    public var bedrockAuthMode: BedrockAuthMode? = base.bedrockAuthMode
    public var bedrockRegion: String? = base.bedrockRegion
    public var port: Int? = base.port
    public var temperature: Double? = base.temperature

    public var permissionMode: PermissionMode? = base.permissionMode
    public var permissions: PermissionSettings? = base.permissions
    public var permissionHandler: PermissionHandler? = base.permissionHandler
    public var unrestricted: Boolean? = base.unrestricted
    public var restricted: Boolean? = base.restricted
    public var planMode: Boolean? = base.planMode
    public var plan: Boolean? = base.plan
    public var yolo: String? = base.yolo
    public var yoloTimeout: Int? = base.yoloTimeout
    public var allowedTools: List<String> = base.allowedTools
    public var disallowedTools: List<String> = base.disallowedTools

    public var autoMode: Boolean? = base.autoMode
    public var autoSkill: Boolean? = base.autoSkill
    public var autoCommit: Boolean? = base.autoCommit
    public var bare: Boolean? = base.bare
    public var daemon: Boolean? = base.daemon
    public var noDaemon: Boolean? = base.noDaemon
    public var offline: Boolean? = base.offline
    public var ephemeral: Boolean? = base.ephemeral
    public var worktree: WorktreeMode? = base.worktree
    public var clientContext: String? = base.clientContext
    public var searchEngine: String? = base.searchEngine
    public var profile: String? = base.profile
    public var configOverrides: List<String> = base.configOverrides

    /** Alias for [configOverrides] matching `cli3-sdk-spec.md` (`--set <key=value>`). */
    public var set: List<String>
        get() = configOverrides
        set(value) {
            configOverrides = value
        }
    public var dream: Boolean? = base.dream
    public var browser: Boolean? = base.browser
    public var idleLogout: Boolean? = base.idleLogout
    public var maxIterations: Int? = base.maxIterations
    public var maxRuntime: Int? = base.maxRuntime
    public var maxRequests: Int? = base.maxRequests
    public var maxDuration: Int? = base.maxDuration

    @Deprecated("CLI-3 prefers maxIterations, maxRuntime, maxTokens, or maxDuration over maxCost.")
    @Suppress("DEPRECATION")
    public var maxCost: Double? = base.maxCost

    public var systemPrompt: String? = base.systemPrompt
    public var systemPromptFile: String? = base.systemPromptFile
    public var appendSystemPrompt: String? = base.appendSystemPrompt
    public var appendSystemPromptFile: String? = base.appendSystemPromptFile
    public var agentsMd: AgentsMdSettings? = base.agentsMd

    public var contextCompact: Boolean? = base.contextCompact
    public var context: ContextSettings? = base.context

    public var sessionId: String? = base.sessionId
    public var persistSession: Boolean? = base.persistSession
    public var resume: Boolean? = base.resume
    public var continueSession: Boolean? = base.continueSession
    public var fork: String? = base.fork
    public var sessionPath: String? = base.sessionPath
    public var autoSaveInterval: Int? = base.autoSaveInterval
    public var sdkSessionReference: String? = base.sdkSessionReference
    public var sdkResumeLast: Boolean? = base.sdkResumeLast
    public var session: SessionSettings? = base.session
    public var sessions: SessionsSettings? = base.sessions

    public var skills: List<SkillReference> = base.skills
    public var skillSources: List<SkillSource> = base.skillSources
    public var installMissingSkills: Boolean? = base.installMissingSkills
    public var skillSettings: SkillSettings? = base.skillSettings
    public var mcpConfig: String? = base.mcpConfig
    public var mcpServers: Map<String, McpServerConfig> = base.mcpServers
    public var agents: String? = base.agents
    public var pluginDir: String? = base.pluginDir
    public var displayLanguage: String? = base.displayLanguage
    public var additionalDirectories: List<String> = base.additionalDirectories

    public var hooks: HooksSettings? = base.hooks
    public var features: FeatureFlagSettings? = base.features
    public var runSettings: RunSettingsEnvelope? = base.runSettings
    public var environment: Map<String, String> = base.environment
    public var envVars: AutohandEnvVars? = base.envVars
    public var extraArgs: List<String> = base.extraArgs

    public fun provider(id: String) {
        provider = ProviderId.parse(id)
    }

    public fun skill(nameOrPath: String) {
        skills = skills + SkillReference.parse(nameOrPath)
    }

    public fun env(key: String, value: String) {
        environment = environment + (key to value)
    }

    public fun sessionAwareness(tier: SessionAwarenessTier) {
        sessions = SessionsSettings(awareness = tier)
    }

    public fun onPermission(handler: PermissionHandler) {
        permissionHandler = handler
    }

    public fun build(): SdkConfig {
        @Suppress("DEPRECATION")
        return SdkConfig(
            cwd = cwd.ifBlank { "." },
            cliPath = cliPath?.takeIf { it.isNotBlank() },
            debug = debug,
            timeoutMs = if (timeoutMs <= 0) 300_000L else timeoutMs,
            configPath = configPath?.takeIf { it.isNotBlank() },
            model = model?.takeIf { it.isNotBlank() },
            provider = provider,
            validateProvider = validateProvider,
            apiKey = apiKey?.takeIf { it.isNotBlank() },
            baseUrl = baseUrl?.takeIf { it.isNotBlank() },
            autohandAiPlan = autohandAiPlan,
            openaiAuthMode = openaiAuthMode,
            reasoningEffort = reasoningEffort,
            chatgptAccessToken = chatgptAccessToken?.takeIf { it.isNotBlank() },
            chatgptAccountId = chatgptAccountId?.takeIf { it.isNotBlank() },
            azureAuthMethod = azureAuthMethod,
            azureTenantId = azureTenantId?.takeIf { it.isNotBlank() },
            azureClientId = azureClientId?.takeIf { it.isNotBlank() },
            azureClientSecret = azureClientSecret?.takeIf { it.isNotBlank() },
            azureResourceName = azureResourceName?.takeIf { it.isNotBlank() },
            azureDeploymentName = azureDeploymentName?.takeIf { it.isNotBlank() },
            azureApiVersion = azureApiVersion?.takeIf { it.isNotBlank() },
            xaiAuthMode = xaiAuthMode,
            bedrockApiMode = bedrockApiMode,
            bedrockAuthMode = bedrockAuthMode,
            bedrockRegion = bedrockRegion?.takeIf { it.isNotBlank() },
            port = port,
            temperature = temperature,
            permissionMode = permissionMode,
            permissions = permissions,
            permissionHandler = permissionHandler,
            unrestricted = unrestricted,
            restricted = restricted,
            planMode = planMode,
            plan = plan,
            yolo = yolo?.takeIf { it.isNotBlank() },
            yoloTimeout = yoloTimeout,
            allowedTools = allowedTools.toList(),
            disallowedTools = disallowedTools.toList(),
            autoMode = autoMode,
            autoSkill = autoSkill,
            autoCommit = autoCommit,
            bare = bare,
            daemon = daemon,
            noDaemon = noDaemon,
            offline = offline,
            ephemeral = ephemeral,
            worktree = worktree,
            clientContext = clientContext?.takeIf { it.isNotBlank() },
            searchEngine = searchEngine?.takeIf { it.isNotBlank() },
            profile = profile?.takeIf { it.isNotBlank() },
            configOverrides = configOverrides.toList(),
            dream = dream,
            browser = browser,
            idleLogout = idleLogout,
            maxIterations = maxIterations,
            maxRuntime = maxRuntime,
            maxRequests = maxRequests,
            maxDuration = maxDuration,
            maxCost = maxCost,
            systemPrompt = systemPrompt?.takeIf { it.isNotBlank() },
            systemPromptFile = systemPromptFile?.takeIf { it.isNotBlank() },
            appendSystemPrompt = appendSystemPrompt?.takeIf { it.isNotBlank() },
            appendSystemPromptFile = appendSystemPromptFile?.takeIf { it.isNotBlank() },
            agentsMd = agentsMd,
            contextCompact = contextCompact,
            context = context,
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            persistSession = persistSession,
            resume = resume,
            continueSession = continueSession,
            fork = fork?.takeIf { it.isNotBlank() },
            sessionPath = sessionPath?.takeIf { it.isNotBlank() },
            autoSaveInterval = autoSaveInterval,
            sdkSessionReference = sdkSessionReference?.takeIf { it.isNotBlank() },
            sdkResumeLast = sdkResumeLast,
            session = session,
            sessions = sessions,
            skills = skills.toList(),
            skillSources = skillSources.toList(),
            installMissingSkills = installMissingSkills,
            skillSettings = skillSettings,
            mcpConfig = mcpConfig?.takeIf { it.isNotBlank() },
            mcpServers = mcpServers.toMap(),
            agents = agents?.takeIf { it.isNotBlank() },
            pluginDir = pluginDir?.takeIf { it.isNotBlank() },
            displayLanguage = displayLanguage?.takeIf { it.isNotBlank() },
            additionalDirectories = additionalDirectories.toList(),
            hooks = hooks,
            features = features,
            runSettings = runSettings,
            environment = environment.toMap(),
            envVars = envVars,
            extraArgs = extraArgs.toList(),
        )
    }
}

/**
 * Builds an [SdkConfig] using Kotlin DSL syntax.
 */
public fun sdkConfig(block: SdkConfigBuilder.() -> Unit): SdkConfig =
    SdkConfigBuilder().apply(block).build()

/**
 * Loads an [SdkConfig] from a JSON configuration file and overlays standard environment credentials.
 */
public suspend fun loadConfigFrom(
    configPath: String,
    env: Map<String, String> = System.getenv(),
): SdkConfig = withContext(Dispatchers.IO) {
    val expanded = expandHomePath(configPath)
    val content = try {
        Files.readString(expanded)
    } catch (e: Exception) {
        throw AutohandException("Failed to load config from $expanded: ${e.message}", e)
    }
    val json = try {
        AutohandAgentSdk.JsonCodec.parseToJsonElement(content).jsonObject
    } catch (e: Exception) {
        throw AutohandException("Failed to parse JSON config from $expanded: ${e.message}", e)
    }
    mergeEnvVariables(parseJsonToSdkConfig(json), env)
}

/**
 * Loads and merges `~/.autohand/config.json` and `<workspaceRoot>/.autohand/config.json`.
 */
public suspend fun loadWorkspaceConfig(
    workspaceRoot: String = ".",
    env: Map<String, String> = System.getenv(),
): SdkConfig = withContext(Dispatchers.IO) {
    val globalPath = expandHomePath("~/.autohand/config.json")
    val workspacePath = Paths.get(workspaceRoot).toAbsolutePath().normalize().resolve(".autohand/config.json")

    var baseObj = JsonObject(emptyMap())
    if (Files.isRegularFile(globalPath)) {
        runCatching {
            baseObj = AutohandAgentSdk.JsonCodec.parseToJsonElement(Files.readString(globalPath)).jsonObject
        }
    }
    if (Files.isRegularFile(workspacePath)) {
        runCatching {
            val wsObj = AutohandAgentSdk.JsonCodec.parseToJsonElement(Files.readString(workspacePath)).jsonObject
            baseObj = JsonObject(baseObj + wsObj)
        }
    }
    mergeEnvVariables(parseJsonToSdkConfig(baseObj, cwd = workspaceRoot), env)
}

/**
 * Loads `AGENTS.md` content from a local path, `file:///` URI, or `https://` URL.
 */
public suspend fun loadAgentsMd(source: String, cwd: String = "."): String = withContext(Dispatchers.IO) {
    when {
        source.startsWith("file:///") -> {
            val path = Paths.get(URI.create(source))
            if (!Files.isRegularFile(path)) {
                throw AutohandException("AGENTS.md not found at $path")
            }
            Files.readString(path)
        }
        source.startsWith("https://") || source.startsWith("http://") -> {
            val client = HttpClient.newHttpClient()
            val request = HttpRequest.newBuilder(URI.create(source)).GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                throw AutohandException("Failed to fetch AGENTS.md from $source: HTTP ${response.statusCode()}")
            }
            response.body()
        }
        else -> {
            val path = if (source.startsWith("~")) {
                expandHomePath(source)
            } else {
                val p = Paths.get(source)
                if (p.isAbsolute) p else Paths.get(cwd).resolve(p).normalize()
            }
            if (!Files.isRegularFile(path)) {
                throw AutohandException("AGENTS.md not found at $path")
            }
            Files.readString(path)
        }
    }
}

/**
 * Creates a standard `AGENTS.md` template for [projectName].
 */
public fun createDefaultAgentsMd(projectName: String? = null): String {
    val suffix = projectName?.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty()
    return buildString {
        appendLine("# Project Autopilot$suffix")
        appendLine()
        appendLine("This file helps AI assistants understand your project structure, conventions, and workflows.")
        appendLine()
        appendLine("## Tech Stack")
        appendLine()
        appendLine("<!-- Add your project's tech stack here -->")
        appendLine()
        appendLine("## Commands")
        appendLine()
        appendLine("<!-- Add commonly used commands here -->")
        appendLine()
        appendLine("## Conventions")
        appendLine()
        appendLine("<!-- Add project-specific conventions here -->")
        appendLine()
        appendLine("## Skills")
        appendLine()
        appendLine("<!-- Add skills that are useful for this project -->")
    }
}

internal fun expandHomePath(raw: String): Path {
    val home = System.getProperty("user.home") ?: "."
    return when {
        raw == "~" -> Paths.get(home)
        raw.startsWith("~/") -> Paths.get(home).resolve(raw.removePrefix("~/"))
        else -> Paths.get(raw)
    }.toAbsolutePath().normalize()
}

private fun parseJsonToSdkConfig(obj: JsonObject, cwd: String = "."): SdkConfig {
    val builder = SdkConfigBuilder()
    builder.cwd = (obj["cwd"] as? JsonPrimitive)?.contentOrNull ?: cwd
    (obj["model"] as? JsonPrimitive)?.contentOrNull?.let { builder.model = it }
    (obj["provider"] as? JsonPrimitive)?.contentOrNull?.let { builder.provider = ProviderId.parse(it) }
    (obj["apiKey"] as? JsonPrimitive)?.contentOrNull?.let { builder.apiKey = it }
    (obj["baseUrl"] as? JsonPrimitive)?.contentOrNull?.let { builder.baseUrl = it }
    (obj["sessions"] as? JsonObject)?.let { sessionsObj ->
        (sessionsObj["awareness"] as? JsonPrimitive)?.contentOrNull?.let { tier ->
            builder.sessions = SessionsSettings(SessionAwarenessTier.fromCliValue(tier))
        }
    }
    return builder.build()
}

private fun mergeEnvVariables(config: SdkConfig, env: Map<String, String>): SdkConfig {
    val builder = SdkConfigBuilder(config)
    val autohandKey = env["AUTOHAND_AI_API_KEY"]?.takeIf { it.isNotBlank() }
    if (autohandKey != null && builder.apiKey == null) {
        builder.apiKey = autohandKey
        if (builder.provider == null) builder.provider = BuiltInProvider.AUTOHANDAI
    }
    env["AUTOHAND_AI_BASE_URL"]?.takeIf { it.isNotBlank() }?.let {
        if (builder.baseUrl == null) builder.baseUrl = it
    }
    when (env["AUTOHAND_AI_PLAN"]) {
        "cloud" -> if (builder.autohandAiPlan == null) builder.autohandAiPlan = AutohandAiPlan.CLOUD
        "local" -> if (builder.autohandAiPlan == null) builder.autohandAiPlan = AutohandAiPlan.LOCAL
    }
    if (builder.apiKey == null) {
        builder.apiKey = sequenceOf(
            env["ANTHROPIC_API_KEY"],
            env["OPENROUTER_API_KEY"],
            env["OPENAI_API_KEY"],
            env["AZURE_API_KEY"],
            env["ZAI_API_KEY"],
        ).firstOrNull { !it.isNullOrBlank() }
    }
    env["AZURE_TENANT_ID"]?.takeIf { it.isNotBlank() }?.let { if (builder.azureTenantId == null) builder.azureTenantId = it }
    env["AZURE_CLIENT_ID"]?.takeIf { it.isNotBlank() }?.let { if (builder.azureClientId == null) builder.azureClientId = it }
    env["AZURE_CLIENT_SECRET"]?.takeIf { it.isNotBlank() }?.let { if (builder.azureClientSecret == null) builder.azureClientSecret = it }
    env["AUTOHAND_MODEL"]?.takeIf { it.isNotBlank() }?.let { if (builder.model == null) builder.model = it }
    env["AUTOHAND_PROVIDER"]?.takeIf { it.isNotBlank() }?.let { if (builder.provider == null) builder.provider = ProviderId.parse(it) }
    return builder.build()
}

private fun extractVertexHost(raw: String): String {
    val withScheme = if (raw.contains("://")) raw else "https://$raw"
    val uri = runCatching { URI.create(withScheme) }.getOrNull()
        ?: throw ai.autohand.sdk.ProviderConfigException("Vertex endpoint must be an HTTPS origin or hostname")
    if (uri.scheme != "https" ||
        !uri.userInfo.isNullOrEmpty() ||
        (!uri.path.isNullOrEmpty() && uri.path != "/") ||
        uri.query != null ||
        uri.fragment != null ||
        uri.port != -1 ||
        uri.host.isNullOrBlank()
    ) {
        throw ai.autohand.sdk.ProviderConfigException("Vertex endpoint must be an HTTPS origin or hostname")
    }
    return uri.host
}

private fun deepMergeJsonObjects(base: JsonObject, overlay: JsonObject): JsonObject {
    if (base.isEmpty()) return overlay
    if (overlay.isEmpty()) return base
    val combined = LinkedHashMap<String, JsonElement>(base.size + overlay.size)
    combined.putAll(base)
    for ((key, value) in overlay) {
        val existing = combined[key]
        if (existing is JsonObject && value is JsonObject) {
            combined[key] = deepMergeJsonObjects(existing, value)
        } else {
            combined[key] = value
        }
    }
    return JsonObject(combined)
}
