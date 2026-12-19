package ai.autohand.sdk.sdk

import ai.autohand.sdk.AutohandDsl
import ai.autohand.sdk.formatSlashCommand
import ai.autohand.sdk.session.ActiveAgentRecord
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AutoMode
import ai.autohand.sdk.types.Autoresearch
import ai.autohand.sdk.types.BrowserCapabilities
import ai.autohand.sdk.types.BrowserHandoff
import ai.autohand.sdk.types.ChangesDecision
import ai.autohand.sdk.types.CommunitySkills
import ai.autohand.sdk.types.Conversation
import ai.autohand.sdk.types.DecisionScope
import ai.autohand.sdk.types.DirectoryAccessAcknowledgement
import ai.autohand.sdk.types.DirectoryAccessResponse
import ai.autohand.sdk.types.Dream
import ai.autohand.sdk.types.Goals
import ai.autohand.sdk.types.McpDiscovery
import ai.autohand.sdk.types.PermissionAcknowledgement
import ai.autohand.sdk.types.PermissionDecision
import ai.autohand.sdk.types.PermissionHandler
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.PermissionResponseParams
import ai.autohand.sdk.types.PromptParams
import ai.autohand.sdk.types.ProviderId
import ai.autohand.sdk.types.SdkConfig
import ai.autohand.sdk.types.SdkConfigBuilder
import ai.autohand.sdk.types.SessionAwarenessTier
import ai.autohand.sdk.types.SkillReference
import ai.autohand.sdk.types.StopCondition
import ai.autohand.sdk.types.Swarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import java.io.Closeable

/**
 * High-level configuration options for [Agent].
 */
public data class AgentOptions(
    public val cwd: String = ".",
    public val cliPath: String? = null,
    public val instructions: String? = null,
    public val systemPrompt: String? = null,
    public val permissionMode: PermissionMode? = PermissionMode.Interactive,
    public val permissionHandler: PermissionHandler? = null,
    public val model: String? = null,
    public val provider: ProviderId? = null,
    public val apiKey: String? = null,
    public val baseUrl: String? = null,
    public val skills: List<SkillReference> = emptyList(),
    public val planMode: Boolean = false,
    public val sessionAwareness: SessionAwarenessTier? = null,
    public val environment: Map<String, String> = emptyMap(),
) {
    internal fun toSdkConfig(): SdkConfig {
        val builder = SdkConfigBuilder()
        builder.cwd = cwd
        builder.cliPath = cliPath
        builder.model = model
        builder.provider = provider
        builder.apiKey = apiKey
        builder.baseUrl = baseUrl
        builder.systemPrompt = systemPrompt
        builder.appendSystemPrompt = instructions
        builder.permissionMode = permissionMode
        builder.permissionHandler = permissionHandler
        builder.skills = skills
        builder.planMode = if (planMode) true else null
        if (permissionMode == PermissionMode.Unrestricted) {
            builder.unrestricted = true
        }
        if (sessionAwareness != null) {
            builder.sessionAwareness(sessionAwareness)
        }
        builder.environment = environment
        return builder.build()
    }
}

@AutohandDsl
public class AgentConfigBuilder {
    private val sdkBuilder = SdkConfigBuilder()

    /** Instructions appended to the default Autohand system prompt. */
    public var instructions: String? = null

    public var cwd: String
        get() = sdkBuilder.cwd
        set(value) { sdkBuilder.cwd = value }

    public var cliPath: String?
        get() = sdkBuilder.cliPath
        set(value) { sdkBuilder.cliPath = value }

    public var debug: Boolean
        get() = sdkBuilder.debug
        set(value) { sdkBuilder.debug = value }

    public var timeoutMs: Long
        get() = sdkBuilder.timeoutMs
        set(value) { sdkBuilder.timeoutMs = value }

    public var model: String?
        get() = sdkBuilder.model
        set(value) { sdkBuilder.model = value }

    public var provider: ProviderId?
        get() = sdkBuilder.provider
        set(value) { sdkBuilder.provider = value }

    public var apiKey: String?
        get() = sdkBuilder.apiKey
        set(value) { sdkBuilder.apiKey = value }

    public var baseUrl: String?
        get() = sdkBuilder.baseUrl
        set(value) { sdkBuilder.baseUrl = value }

    public var systemPrompt: String?
        get() = sdkBuilder.systemPrompt
        set(value) { sdkBuilder.systemPrompt = value }

    public var permissionMode: PermissionMode?
        get() = sdkBuilder.permissionMode
        set(value) { sdkBuilder.permissionMode = value }

    public var planMode: Boolean?
        get() = sdkBuilder.planMode
        set(value) { sdkBuilder.planMode = value }

    public var skills: List<SkillReference>
        get() = sdkBuilder.skills
        set(value) { sdkBuilder.skills = value }

    public fun onPermission(handler: PermissionHandler) {
        sdkBuilder.onPermission(handler)
    }

    public fun sessionAwareness(tier: SessionAwarenessTier) {
        sdkBuilder.sessionAwareness(tier)
    }

    public fun skill(nameOrPath: String) {
        sdkBuilder.skill(nameOrPath)
    }

    public fun env(key: String, value: String) {
        sdkBuilder.env(key, value)
    }

    public fun sdkConfig(block: SdkConfigBuilder.() -> Unit) {
        sdkBuilder.apply(block)
    }

    public fun buildSdkConfig(): SdkConfig {
        val appended = joinPrompts(sdkBuilder.appendSystemPrompt, instructions)
        sdkBuilder.appendSystemPrompt = appended
        if (sdkBuilder.permissionMode == PermissionMode.Unrestricted && sdkBuilder.unrestricted == null) {
            sdkBuilder.unrestricted = true
        }
        return sdkBuilder.build()
    }

    private fun joinPrompts(first: String?, second: String?): String? = when {
        first.isNullOrBlank() && second.isNullOrBlank() -> null
        first.isNullOrBlank() -> second
        second.isNullOrBlank() -> first
        else -> "$first\n\n$second"
    }
}

public data class JsonRunOptions<T>(
    public val schemaName: String? = null,
    public val schema: JsonElement? = null,
    public val outputInstructions: String? = null,
    public val stopWhen: List<StopCondition> = emptyList(),
    public val validate: ((T) -> T)? = null,
)

/**
 * High-level, coroutine-idiomatic Agent interface for orchestrating Autohand Code runs.
 */
public class Agent private constructor(
    public val sdk: AutohandSDK,
) : Closeable, AutoCloseable {

    private val agentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    public fun send(prompt: String, vararg stopWhen: StopCondition): Run =
        Run(sdk, PromptParams(message = prompt, stopWhen = stopWhen.toList()), agentScope)

    public fun send(params: PromptParams): Run =
        Run(sdk, params, agentScope)

    public suspend fun run(prompt: String, vararg stopWhen: StopCondition): RunResult =
        send(prompt, *stopWhen).await()

    public suspend fun run(params: PromptParams): RunResult =
        send(params).await()

    public fun stream(prompt: String, vararg stopWhen: StopCondition): Flow<AgentEvent> = flow {
        emitAll(send(prompt, *stopWhen).stream())
    }

    public fun stream(params: PromptParams): Flow<AgentEvent> = flow {
        emitAll(send(params).stream())
    }

    public fun events(includeBacklog: Boolean = true): Flow<AgentEvent> =
        sdk.events(includeBacklog)

    public suspend fun getSessionPeers(): List<ActiveAgentRecord> =
        sdk.getSessionPeers()

    public fun command(command: String, arguments: String? = null): Run =
        send(formatSlashCommand(command, arguments))

    public fun deepResearch(topic: String): Run =
        command("/deep-research", topic)

    public fun autoresearch(objective: String): Run =
        command("/autoresearch", objective)

    /**
     * Runs [prompt] with JSON-only instructions and decodes the output using [deserializer].
     */
    public suspend fun <T> runJson(
        prompt: String,
        deserializer: KSerializer<T>,
        options: JsonRunOptions<T> = JsonRunOptions(),
    ): T {
        val instruction = JsonParser.buildJsonInstruction(
            schemaName = options.schemaName,
            schema = options.schema,
            outputInstructions = options.outputInstructions,
        )
        val params = PromptParams(
            message = "$prompt\n\n$instruction",
            stopWhen = options.stopWhen,
        )
        return send(params).json(deserializer, options.validate)
    }

    /**
     * Reified Kotlin overload decoding [prompt] into `@Serializable` type [T].
     */
    public suspend inline fun <reified T> runJson(
        prompt: String,
        options: JsonRunOptions<T> = JsonRunOptions(),
    ): T = runJson(prompt, serializer<T>(), options)

    // =========================================================================
    // Delegated Session, Mode, Goal, Autoresearch, Swarm, Dream & MCP Helpers
    // =========================================================================

    public suspend fun supportsCommand(command: String): Boolean = sdk.supportsCommand(command)
    public suspend fun supportedCommands(): List<String> = sdk.supportedCommands()
    public suspend fun reset(): Conversation.ResetResult = sdk.reset()

    public suspend fun setPlanMode(enabled: Boolean): Unit = sdk.setPlanMode(enabled)
    public suspend fun enablePlanMode(): Unit = sdk.enablePlanMode()
    public suspend fun disablePlanMode(): Unit = sdk.disablePlanMode()

    public suspend fun getGoal(): Goals.SnapshotResult = sdk.getGoal()
    public suspend fun createGoal(params: Goals.CreateParams): Goals.MutationResult = sdk.createGoal(params)
    public suspend fun updateGoal(params: Goals.UpdateParams): Goals.MutationResult = sdk.updateGoal(params)
    public suspend fun clearGoal(): Goals.MutationResult = sdk.clearGoal()
    public suspend fun queueGoal(params: Goals.CreateParams): Goals.MutationResult = sdk.queueGoal(params)
    public suspend fun startQueuedGoal(): Goals.MutationResult = sdk.startQueuedGoal()
    public suspend fun listGoalTemplates(): Goals.TemplatesResult = sdk.listGoalTemplates()

    public suspend fun startAutoresearch(params: Autoresearch.StartParams): Autoresearch.StartResult = sdk.startAutoresearch(params)
    public suspend fun getAutoresearchStatus(): Autoresearch.StatusResult = sdk.getAutoresearchStatus()
    public suspend fun stopAutoresearch(): Autoresearch.StopResult = sdk.stopAutoresearch()
    public suspend fun getAutoresearchHistory(): Autoresearch.HistoryResult = sdk.getAutoresearchHistory()
    public suspend fun replayAutoresearch(params: Autoresearch.ReplayParams): Autoresearch.ReplayResult = sdk.replayAutoresearch(params)
    public suspend fun rescoreAutoresearch(params: Autoresearch.RescoreParams): Autoresearch.RescoreResult = sdk.rescoreAutoresearch(params)
    public suspend fun compareAutoresearch(params: Autoresearch.CompareParams): Autoresearch.CompareResult = sdk.compareAutoresearch(params)
    public suspend fun getAutoresearchPareto(): Autoresearch.ParetoResult = sdk.getAutoresearchPareto()
    public suspend fun pinAutoresearch(params: Autoresearch.PinParams): Autoresearch.PinResult = sdk.pinAutoresearch(params)
    public suspend fun pruneAutoresearch(params: Autoresearch.PruneParams = Autoresearch.PruneParams()): Autoresearch.PruneResult = sdk.pruneAutoresearch(params)

    public suspend fun startAutoMode(params: AutoMode.StartParams): AutoMode.StartResult = sdk.startAutoMode(params)
    public suspend fun getAutoModeStatus(): AutoMode.StatusResult = sdk.getAutoModeStatus()
    public suspend fun pauseAutoMode(): AutoMode.OperationResult = sdk.pauseAutoMode()
    public suspend fun resumeAutoMode(): AutoMode.OperationResult = sdk.resumeAutoMode()
    public suspend fun cancelAutoMode(params: AutoMode.CancelParams = AutoMode.CancelParams.withoutReason()): AutoMode.OperationResult = sdk.cancelAutoMode(params)
    public suspend fun getAutoModeLog(params: AutoMode.GetLogParams = AutoMode.GetLogParams.defaults()): AutoMode.LogResult = sdk.getAutoModeLog(params)

    public suspend fun getSwarmStatus(): Swarm.Snapshot = sdk.getSwarmStatus()
    public suspend fun startSwarm(params: Swarm.StartParams = Swarm.StartParams()): Swarm.Snapshot = sdk.startSwarm(params)
    public suspend fun swarmAction(params: Swarm.ActionParams): Swarm.ActionResult = sdk.swarmAction(params)
    public suspend fun postSwarmMessage(params: Swarm.PostParams): Swarm.BoardPost = sdk.postSwarmMessage(params)
    public suspend fun getSwarmDiff(params: Swarm.DiffParams = Swarm.DiffParams()): List<Swarm.DiffResult> = sdk.getSwarmDiff(params)
    public suspend fun mergeSwarmWorker(params: Swarm.MergeParams): Swarm.MergeResult = sdk.mergeSwarmWorker(params)
    public suspend fun shutdownSwarm(): Swarm.ShutdownResult = sdk.shutdownSwarm()

    public suspend fun getDreamStatus(): Dream.Snapshot = sdk.getDreamStatus()
    public suspend fun dreamNow(): Dream.NowResult = sdk.dreamNow()
    public suspend fun reviewDreams(params: Dream.ReviewParams = Dream.ReviewParams()): Dream.ReviewResult = sdk.reviewDreams(params)
    public suspend fun keepDream(id: String): Dream.MutationResult = sdk.keepDream(id)
    public suspend fun dismissDream(id: String): Dream.MutationResult = sdk.dismissDream(id)
    public suspend fun pruneDreams(): Dream.PruneResult = sdk.pruneDreams()
    public suspend fun configureDream(params: Dream.ConfigParams): Dream.Snapshot = sdk.configureDream(params)

    public suspend fun createBrowserHandoff(params: BrowserHandoff.CreateParams = BrowserHandoff.CreateParams.defaults()): BrowserHandoff.CreateResult = sdk.createBrowserHandoff(params)
    public suspend fun attachBrowserHandoff(params: BrowserHandoff.AttachParams): BrowserHandoff.AttachResult = sdk.attachBrowserHandoff(params)
    public suspend fun attachLatestBrowserHandoff(): BrowserHandoff.AttachResult = sdk.attachLatestBrowserHandoff()
    public suspend fun setBrowserCapabilities(params: BrowserCapabilities.SetParams): BrowserCapabilities.SetResult = sdk.setBrowserCapabilities(params)

    public suspend fun getSkillsRegistry(params: CommunitySkills.RegistryParams = CommunitySkills.RegistryParams.cached()): CommunitySkills.RegistryResult = sdk.getSkillsRegistry(params)
    public suspend fun installSkill(params: CommunitySkills.InstallParams): CommunitySkills.InstallResult = sdk.installSkill(params)

    public suspend fun listMcpServers(): McpDiscovery.ListServersResult = sdk.listMcpServers()
    public suspend fun listMcpTools(params: McpDiscovery.ListToolsParams = McpDiscovery.ListToolsParams.allServers()): McpDiscovery.ListToolsResult = sdk.listMcpTools(params)
    public suspend fun getMcpServerConfigs(): McpDiscovery.GetServerConfigsResult = sdk.getMcpServerConfigs()

    public suspend fun allowPermission(requestId: String, scope: DecisionScope = DecisionScope.ONCE): Unit = sdk.allowPermission(requestId, scope)
    public suspend fun denyPermission(requestId: String, scope: DecisionScope = DecisionScope.ONCE, message: String? = null): Unit = sdk.denyPermission(requestId, scope, message)
    public suspend fun suggestPermissionAlternative(requestId: String, alternative: String): Unit = sdk.suggestPermissionAlternative(requestId, alternative)
    public suspend fun permissionResponse(params: PermissionResponseParams): Unit = sdk.permissionResponse(params)
    public suspend fun permissionResponse(requestId: String, decision: PermissionDecision): Unit = sdk.permissionResponse(requestId, decision)
    public suspend fun acknowledgePermission(requestId: String): PermissionAcknowledgement.Result = sdk.acknowledgePermission(requestId)
    public suspend fun respondDirectoryAccess(requestId: String, granted: Boolean): DirectoryAccessResponse.Result = sdk.respondDirectoryAccess(requestId, granted)
    public suspend fun acknowledgeDirectoryAccess(requestId: String): DirectoryAccessAcknowledgement.Result = sdk.acknowledgeDirectoryAccess(requestId)
    public suspend fun decideChanges(params: ChangesDecision.Params): ChangesDecision.Result = sdk.decideChanges(params)

    public suspend fun closeAsync() {
        agentScope.cancel()
        sdk.stop()
    }

    override fun close() {
        agentScope.cancel()
        sdk.close()
    }

    public companion object {
        public suspend fun create(options: AgentOptions = AgentOptions()): Agent =
            create(options.toSdkConfig())

        public suspend fun create(config: SdkConfig): Agent {
            val sdk = AutohandSDK(config)
            sdk.start()
            return Agent(sdk)
        }

        public fun fromSdk(sdk: AutohandSDK): Agent = Agent(sdk)
    }
}
