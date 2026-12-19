package ai.autohand.sdk.sdk

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.formatSlashCommand
import ai.autohand.sdk.rpc.RPCClient
import ai.autohand.sdk.session.ActiveAgentReader
import ai.autohand.sdk.session.ActiveAgentRecord
import ai.autohand.sdk.types.AbortResult
import ai.autohand.sdk.types.AccountInfo
import ai.autohand.sdk.types.AddHookResult
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AgentInfo
import ai.autohand.sdk.types.AutoMode
import ai.autohand.sdk.types.Autoresearch
import ai.autohand.sdk.types.BrowserCapabilities
import ai.autohand.sdk.types.BrowserHandoff
import ai.autohand.sdk.types.ChangesDecision
import ai.autohand.sdk.types.CommunitySkills
import ai.autohand.sdk.types.ContextCompaction
import ai.autohand.sdk.types.ContextUsage
import ai.autohand.sdk.types.Conversation
import ai.autohand.sdk.types.DecisionScope
import ai.autohand.sdk.types.DirectoryAccessAcknowledgement
import ai.autohand.sdk.types.DirectoryAccessResponse
import ai.autohand.sdk.types.Dream
import ai.autohand.sdk.types.GetHooksResult
import ai.autohand.sdk.types.GetMessagesParams
import ai.autohand.sdk.types.GetMessagesResult
import ai.autohand.sdk.types.GetStateResult
import ai.autohand.sdk.types.Goals
import ai.autohand.sdk.types.HookDefinition
import ai.autohand.sdk.types.HookEvent
import ai.autohand.sdk.types.HooksSettings
import ai.autohand.sdk.types.Learn
import ai.autohand.sdk.types.McpDiscovery
import ai.autohand.sdk.types.McpInvocationResponse
import ai.autohand.sdk.types.McpServerConfig
import ai.autohand.sdk.types.ModelInfo
import ai.autohand.sdk.types.PermissionAcknowledgement
import ai.autohand.sdk.types.PermissionDecision
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.PermissionResponseParams
import ai.autohand.sdk.types.PromptAgentsMd
import ai.autohand.sdk.types.PromptContext
import ai.autohand.sdk.types.PromptParams
import ai.autohand.sdk.types.PromptResult
import ai.autohand.sdk.types.RemoveHookResult
import ai.autohand.sdk.types.SdkConfig
import ai.autohand.sdk.types.SdkConfigBuilder
import ai.autohand.sdk.types.SessionAttachment
import ai.autohand.sdk.types.SessionDetails
import ai.autohand.sdk.types.SessionHistory
import ai.autohand.sdk.types.SessionMetadata
import ai.autohand.sdk.types.SessionStats
import ai.autohand.sdk.types.SkillReference
import ai.autohand.sdk.types.Swarm
import ai.autohand.sdk.types.TestHookResult
import ai.autohand.sdk.types.ToggleHookResult
import ai.autohand.sdk.types.Tool
import ai.autohand.sdk.types.ToolsRegistry
import ai.autohand.sdk.types.VscodeMcpTools
import ai.autohand.sdk.types.YoloMode
import ai.autohand.sdk.types.createDefaultAgentsMd
import ai.autohand.sdk.types.loadAgentsMd
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import java.io.Closeable
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

public data class InitializationResult(
    public val sessionId: String?,
    public val model: String?,
    public val workspace: String?,
)

public data class RewindFilesResult(
    public val canRewind: Boolean,
    public val error: String? = null,
)

/**
 * Low-level coroutine-native SDK client for controlling the Autohand CLI over JSON-RPC 2.0.
 *
 * Prefer [Agent] for high-level application workflows, and [AutohandSDK] when direct control over
 * lifecycle, runtime flags, hooks, or raw JSON-RPC requests is needed.
 */
public class AutohandSDK(
    baseConfig: SdkConfig = SdkConfig(),
    private val registryReader: ActiveAgentReader? = null,
) : Closeable, AutoCloseable {

    private val lifecycleMutex = Mutex()
    private var currentConfig: SdkConfig = baseConfig

    @Volatile
    private var rpcClient: RPCClient = RPCClient(currentConfig, registryReader)

    @Volatile
    private var started: Boolean = false

    private var pendingPermissionMode: PermissionMode? = baseConfig.permissionMode
    private var pendingPlanMode: Boolean? = baseConfig.planMode
    private var configuredTools: List<Tool> = emptyList()

    public val client: RPCClient
        get() = rpcClient

    public val isRunning: Boolean
        get() = started && rpcClient.isConnected

    public val isStarted: Boolean
        get() = isRunning

    public val isConnected: Boolean
        get() = rpcClient.isConnected

    public var tools: List<Tool>
        get() = configuredTools
        set(value) {
            configuredTools = value.toList()
        }

    public var skills: List<SkillReference>
        get() = currentConfig.skills
        set(value) {
            ensureNotRunning("skills")
            currentConfig = currentConfig.copy(skills = value.toList())
            rebuildClient()
        }

    public fun getConfig(): SdkConfig = currentConfig

    public fun updateConfig(block: SdkConfigBuilder.() -> Unit) {
        val updated = SdkConfigBuilder(currentConfig).apply(block).build()
        currentConfig = updated
        if (!isRunning) {
            rebuildClient()
        }
    }

    public fun setSystemPrompt(systemPrompt: String): AutohandSDK {
        ensureNotRunning("setSystemPrompt")
        currentConfig = currentConfig.copy(systemPrompt = systemPrompt)
        rebuildClient()
        return this
    }

    public fun appendSystemPrompt(appendSystemPrompt: String): AutohandSDK {
        ensureNotRunning("appendSystemPrompt")
        currentConfig = currentConfig.copy(appendSystemPrompt = appendSystemPrompt)
        rebuildClient()
        return this
    }

    public fun setSkills(skills: List<SkillReference>): AutohandSDK {
        this.skills = skills
        return this
    }

    /**
     * Spawns the CLI subprocess and applies startup feature flags, permission mode, and plan mode.
     *
     * Rolls back and terminates the subprocess if any startup RPC fails.
     */
    public suspend fun start() {
        lifecycleMutex.withLock {
            if (isRunning) return
            rebuildClient()
            val activeClient = rpcClient
            try {
                activeClient.start()
                currentConfig.features?.let { features ->
                    activeClient.applyFlagSettings(
                        buildJsonObject {
                            put("features", AutohandAgentSdk.JsonCodec.encodeToJsonElement(features))
                        },
                    )
                }
                val modeToApply = pendingPermissionMode
                if (PermissionMode.requiresStartupRpc(modeToApply) && modeToApply != null) {
                    activeClient.setPermissionMode(modeToApply)
                }
                val enablePlan = pendingPlanMode ?: (modeToApply == PermissionMode.Plan)
                if (enablePlan) {
                    activeClient.setPlanMode(true)
                }
                if (!activeClient.isConnected) {
                    activeClient.checkStartupFailure("startup")
                    throw ai.autohand.sdk.TransportException("CLI process terminated during SDK startup.")
                }
                started = true
            } catch (t: Throwable) {
                started = false
                if (t !is ai.autohand.sdk.RpcException) {
                    val startupFailure = runCatching { activeClient.checkStartupFailure("startup") }.exceptionOrNull()
                    if (startupFailure is ai.autohand.sdk.RpcException) {
                        runCatching { activeClient.stop() }
                        throw startupFailure
                    }
                }
                runCatching { activeClient.stop() }
                throw t
            }
        }
    }

    /**
     * Gracefully terminates the CLI subprocess and releases all coroutine resources.
     */
    public suspend fun stop() {
        lifecycleMutex.withLock {
            try {
                rpcClient.stop()
            } finally {
                started = false
            }
        }
    }

    public suspend fun closeAsync() {
        stop()
    }

    override fun close() {
        runBlocking {
            stop()
        }
    }

    // =========================================================================
    // Prompt & Event Streaming APIs
    // =========================================================================

    /**
     * Sends a prompt and suspends until the turn completes.
     */
    public suspend fun prompt(params: PromptParams): PromptResult {
        ensureStarted()
        val resolved = resolvePromptAgentsMd(params)
        return rpcClient.prompt(resolved)
    }

    public suspend fun prompt(message: String): PromptResult =
        prompt(PromptParams(message = message))

    /**
     * Streams all events for a prompt turn as a cold [Flow].
     */
    public fun streamPrompt(params: PromptParams): Flow<AgentEvent> =
        streamPromptInternal(params, AtomicBoolean(false))

    public fun streamPrompt(message: String): Flow<AgentEvent> =
        streamPrompt(PromptParams(message = message))

    internal fun streamPromptInternal(
        params: PromptParams,
        cancellation: AtomicBoolean,
    ): Flow<AgentEvent> = flow {
        ensureStarted()
        val resolved = resolvePromptAgentsMd(params)
        emitAll(rpcClient.streamPrompt(resolved, cancellation))
    }

    internal suspend fun abortPrompt(cancellation: AtomicBoolean) {
        rpcClient.abortPrompt(cancellation)
    }

    public fun streamCommand(command: String, args: List<String> = emptyList()): Flow<AgentEvent> =
        streamPrompt(PromptParams(message = formatSlashCommand(command, args)))

    public fun streamInput(prompts: Flow<PromptParams>): Flow<AgentEvent> = flow {
        ensureStarted()
        prompts.collect { p ->
            emitAll(streamPrompt(p))
        }
    }

    /**
     * Subscribes to the session-wide event stream (including peer-awareness events).
     */
    public fun events(includeBacklog: Boolean = true): Flow<AgentEvent> = flow {
        ensureStarted()
        emitAll(rpcClient.events(includeBacklog))
    }

    public suspend fun abort(): AbortResult {
        if (!isRunning) return AbortResult(true)
        return rpcClient.abort()
    }

    public suspend fun interrupt(): AbortResult {
        ensureStarted()
        return rpcClient.abort()
    }

    // =========================================================================
    // Dynamic Runtime Controls
    // =========================================================================

    public suspend fun setPermissionMode(mode: PermissionMode) {
        pendingPermissionMode = mode
        currentConfig = currentConfig.copy(permissionMode = mode)
        if (isRunning) {
            if (mode == PermissionMode.Plan) {
                rpcClient.setPlanMode(true)
            } else {
                rpcClient.setPermissionMode(mode)
            }
        }
    }

    public suspend fun setPlanMode(enabled: Boolean) {
        pendingPlanMode = enabled
        currentConfig = currentConfig.copy(planMode = enabled)
        if (isRunning) {
            rpcClient.setPlanMode(enabled)
        }
    }

    public suspend fun enablePlanMode() {
        setPlanMode(true)
    }

    public suspend fun disablePlanMode() {
        setPlanMode(false)
    }

    public suspend fun setModel(model: String?) {
        currentConfig = currentConfig.copy(model = model)
        if (isRunning) {
            rpcClient.setModel(model)
        }
    }

    public suspend fun setMaxThinkingTokens(tokens: Int?) {
        ensureStarted()
        rpcClient.setMaxThinkingTokens(tokens)
    }

    public suspend fun clearMaxThinkingTokens() {
        setMaxThinkingTokens(null)
    }

    public suspend fun applyFlagSettings(settings: JsonObject) {
        ensureStarted()
        rpcClient.applyFlagSettings(settings)
    }

    // =========================================================================
    // Discovery & Introspection
    // =========================================================================

    public suspend fun initializationResult(): InitializationResult {
        ensureStarted()
        val state = rpcClient.getState()
        return InitializationResult(
            sessionId = state.sessionId,
            model = state.model,
            workspace = state.workspace,
        )
    }

    public suspend fun supportedModels(): List<ModelInfo> {
        ensureStarted()
        return rpcClient.getSupportedModels()
    }

    public suspend fun supportedCommands(): List<String> {
        ensureStarted()
        return rpcClient.getSupportedCommands()
    }

    public suspend fun supportsCommand(command: String): Boolean {
        val normalized = if (command.startsWith("/")) command else "/$command"
        return supportedCommands().contains(normalized)
    }

    public suspend fun supportedAgents(): List<AgentInfo> {
        ensureStarted()
        return rpcClient.getSupportedAgents()
    }

    public suspend fun getToolsRegistry(): ToolsRegistry.Result {
        ensureStarted()
        return rpcClient.getToolsRegistry()
    }

    public suspend fun getContextUsage(): ContextUsage {
        ensureStarted()
        return rpcClient.getContextUsage()
    }

    public suspend fun reloadPlugins(): JsonElement {
        ensureStarted()
        return rpcClient.reloadPlugins()
    }

    public suspend fun accountInfo(): AccountInfo {
        ensureStarted()
        return rpcClient.getAccountInfo()
    }

    public suspend fun getAccountInfo(): AccountInfo = accountInfo()

    // =========================================================================
    // Session State, History, Peers & Conversation Control
    // =========================================================================

    public suspend fun getState(): GetStateResult {
        ensureStarted()
        return rpcClient.getState()
    }

    public suspend fun getMessages(params: GetMessagesParams = GetMessagesParams()): GetMessagesResult {
        ensureStarted()
        return rpcClient.getMessages(params)
    }

    public suspend fun getSessionPeers(): List<ActiveAgentRecord> =
        rpcClient.getSessionPeers()

    public suspend fun reset(): Conversation.ResetResult {
        ensureStarted()
        return rpcClient.reset()
    }

    public suspend fun saveSession() {
        ensureStarted()
        rpcClient.saveSession()
    }

    public suspend fun resumeSession(sessionId: String) {
        if (isRunning) {
            rpcClient.resumeSession(sessionId)
        } else {
            currentConfig = currentConfig.copy(sessionId = sessionId, resume = true)
            rebuildClient()
            start()
        }
    }

    public suspend fun getHistory(
        params: SessionHistory.Params = SessionHistory.Params.defaults(),
    ): SessionHistory.Result {
        ensureStarted()
        return rpcClient.getHistory(params)
    }

    public suspend fun getSession(sessionId: String): SessionDetails.Result {
        ensureStarted()
        return rpcClient.getSession(sessionId)
    }

    public suspend fun attachSession(sessionId: String): SessionAttachment.Result {
        ensureStarted()
        return rpcClient.attachSession(sessionId)
    }

    public suspend fun getSessionMetadata(): SessionMetadata {
        val state = getState()
        val now = Instant.now().toString()
        return SessionMetadata(
            sessionId = state.sessionId,
            projectPath = state.workspace ?: currentConfig.cwd,
            model = state.model ?: currentConfig.model,
            messageCount = state.messageCount,
            status = if (state.status == "idle") "completed" else "active",
            createdAt = now,
            lastActiveAt = now,
        )
    }

    public suspend fun getStats(): SessionStats {
        val state = getState()
        val now = Instant.now().toString()
        return SessionStats(
            requestCount = state.messageCount,
            startedAt = now,
        )
    }

    public fun rewindFiles(userMessageId: String, dryRun: Boolean = false): RewindFilesResult {
        val _unused = userMessageId to dryRun
        return RewindFilesResult(canRewind = false, error = "Not implemented yet")
    }

    public fun seedReadState(path: String, mtimeMs: Long) {
        val _unused = path to mtimeMs
    }

    // =========================================================================
    // Browser Handoff & Browser Capabilities
    // =========================================================================

    public suspend fun createBrowserHandoff(
        params: BrowserHandoff.CreateParams = BrowserHandoff.CreateParams.defaults(),
    ): BrowserHandoff.CreateResult {
        ensureStarted()
        return rpcClient.createBrowserHandoff(params)
    }

    public suspend fun attachBrowserHandoff(params: BrowserHandoff.AttachParams): BrowserHandoff.AttachResult {
        ensureStarted()
        return rpcClient.attachBrowserHandoff(params)
    }

    public suspend fun attachLatestBrowserHandoff(): BrowserHandoff.AttachResult {
        ensureStarted()
        return rpcClient.attachLatestBrowserHandoff()
    }

    public suspend fun setBrowserCapabilities(
        params: BrowserCapabilities.SetParams,
    ): BrowserCapabilities.SetResult {
        ensureStarted()
        return rpcClient.setBrowserCapabilities(params)
    }

    // =========================================================================
    // Auto-Mode RPCs
    // =========================================================================

    public suspend fun startAutoMode(params: AutoMode.StartParams): AutoMode.StartResult {
        ensureStarted()
        return rpcClient.startAutoMode(params)
    }

    public suspend fun getAutoModeStatus(): AutoMode.StatusResult {
        ensureStarted()
        return rpcClient.getAutoModeStatus()
    }

    public suspend fun pauseAutoMode(): AutoMode.OperationResult {
        ensureStarted()
        return rpcClient.pauseAutoMode()
    }

    public suspend fun resumeAutoMode(): AutoMode.OperationResult {
        ensureStarted()
        return rpcClient.resumeAutoMode()
    }

    public suspend fun cancelAutoMode(
        params: AutoMode.CancelParams = AutoMode.CancelParams.withoutReason(),
    ): AutoMode.OperationResult {
        ensureStarted()
        return rpcClient.cancelAutoMode(params)
    }

    public suspend fun getAutoModeLog(
        params: AutoMode.GetLogParams = AutoMode.GetLogParams.defaults(),
    ): AutoMode.LogResult {
        ensureStarted()
        return rpcClient.getAutoModeLog(params)
    }

    // =========================================================================
    // Persistent Goals RPCs
    // =========================================================================

    public suspend fun getGoal(): Goals.SnapshotResult {
        ensureStarted()
        return rpcClient.getGoal()
    }

    public suspend fun createGoal(params: Goals.CreateParams): Goals.MutationResult {
        ensureStarted()
        return rpcClient.createGoal(params)
    }

    public suspend fun updateGoal(params: Goals.UpdateParams): Goals.MutationResult {
        ensureStarted()
        return rpcClient.updateGoal(params)
    }

    public suspend fun clearGoal(): Goals.MutationResult {
        ensureStarted()
        return rpcClient.clearGoal()
    }

    public suspend fun queueGoal(params: Goals.CreateParams): Goals.MutationResult {
        ensureStarted()
        return rpcClient.queueGoal(params)
    }

    public suspend fun startQueuedGoal(): Goals.MutationResult {
        ensureStarted()
        return rpcClient.startQueuedGoal()
    }

    public suspend fun listGoalTemplates(): Goals.TemplatesResult {
        ensureStarted()
        return rpcClient.listGoalTemplates()
    }

    // =========================================================================
    // Replayable Autoresearch RPCs
    // =========================================================================

    public suspend fun startAutoresearch(params: Autoresearch.StartParams): Autoresearch.StartResult {
        ensureStarted()
        return rpcClient.startAutoresearch(params)
    }

    public suspend fun getAutoresearchStatus(): Autoresearch.StatusResult {
        ensureStarted()
        return rpcClient.getAutoresearchStatus()
    }

    public suspend fun stopAutoresearch(): Autoresearch.StopResult {
        ensureStarted()
        return rpcClient.stopAutoresearch()
    }

    public suspend fun getAutoresearchHistory(): Autoresearch.HistoryResult {
        ensureStarted()
        return rpcClient.getAutoresearchHistory()
    }

    public suspend fun replayAutoresearch(params: Autoresearch.ReplayParams): Autoresearch.ReplayResult {
        ensureStarted()
        return rpcClient.replayAutoresearch(params)
    }

    public suspend fun rescoreAutoresearch(params: Autoresearch.RescoreParams): Autoresearch.RescoreResult {
        ensureStarted()
        return rpcClient.rescoreAutoresearch(params)
    }

    public suspend fun compareAutoresearch(params: Autoresearch.CompareParams): Autoresearch.CompareResult {
        ensureStarted()
        return rpcClient.compareAutoresearch(params)
    }

    public suspend fun getAutoresearchPareto(): Autoresearch.ParetoResult {
        ensureStarted()
        return rpcClient.getAutoresearchPareto()
    }

    public suspend fun pinAutoresearch(params: Autoresearch.PinParams): Autoresearch.PinResult {
        ensureStarted()
        return rpcClient.pinAutoresearch(params)
    }

    public suspend fun pruneAutoresearch(
        params: Autoresearch.PruneParams = Autoresearch.PruneParams(),
    ): Autoresearch.PruneResult {
        ensureStarted()
        return rpcClient.pruneAutoresearch(params)
    }

    // =========================================================================
    // CLI-3 Swarm Orchestration RPCs
    // =========================================================================

    public suspend fun getSwarmStatus(): Swarm.Snapshot {
        ensureStarted()
        return rpcClient.getSwarmStatus()
    }

    public suspend fun startSwarm(params: Swarm.StartParams = Swarm.StartParams()): Swarm.Snapshot {
        ensureStarted()
        return rpcClient.startSwarm(params)
    }

    public suspend fun swarmAction(params: Swarm.ActionParams): Swarm.ActionResult {
        ensureStarted()
        return rpcClient.swarmAction(params)
    }

    public suspend fun postSwarmMessage(params: Swarm.PostParams): Swarm.BoardPost {
        ensureStarted()
        return rpcClient.postSwarmMessage(params)
    }

    public suspend fun getSwarmDiff(params: Swarm.DiffParams = Swarm.DiffParams()): List<Swarm.DiffResult> {
        ensureStarted()
        return rpcClient.getSwarmDiff(params)
    }

    public suspend fun mergeSwarmWorker(params: Swarm.MergeParams): Swarm.MergeResult {
        ensureStarted()
        return rpcClient.mergeSwarmWorker(params)
    }

    public suspend fun shutdownSwarm(): Swarm.ShutdownResult {
        ensureStarted()
        return rpcClient.shutdownSwarm()
    }

    // =========================================================================
    // CLI-3 Dream Background Reflection RPCs
    // =========================================================================

    public suspend fun getDreamStatus(): Dream.Snapshot {
        ensureStarted()
        return rpcClient.getDreamStatus()
    }

    public suspend fun dreamNow(): Dream.NowResult {
        ensureStarted()
        return rpcClient.dreamNow()
    }

    public suspend fun reviewDreams(params: Dream.ReviewParams = Dream.ReviewParams()): Dream.ReviewResult {
        ensureStarted()
        return rpcClient.reviewDreams(params)
    }

    public suspend fun keepDream(id: String): Dream.MutationResult {
        ensureStarted()
        return rpcClient.keepDream(id)
    }

    public suspend fun dismissDream(id: String): Dream.MutationResult {
        ensureStarted()
        return rpcClient.dismissDream(id)
    }

    public suspend fun pruneDreams(): Dream.PruneResult {
        ensureStarted()
        return rpcClient.pruneDreams()
    }

    public suspend fun configureDream(params: Dream.ConfigParams): Dream.Snapshot {
        ensureStarted()
        return rpcClient.configureDream(params)
    }

    // =========================================================================
    // Community Skills, MCP & Learn RPCs
    // =========================================================================

    public suspend fun getSkillsRegistry(
        params: CommunitySkills.RegistryParams = CommunitySkills.RegistryParams.cached(),
    ): CommunitySkills.RegistryResult {
        ensureStarted()
        return rpcClient.getSkillsRegistry(params)
    }

    public suspend fun installSkill(params: CommunitySkills.InstallParams): CommunitySkills.InstallResult {
        ensureStarted()
        return rpcClient.installSkill(params)
    }

    public suspend fun listMcpServers(): McpDiscovery.ListServersResult {
        ensureStarted()
        return rpcClient.listMcpServers()
    }

    public suspend fun mcpServerStatus(): List<McpDiscovery.Server> =
        listMcpServers().servers

    public suspend fun listMcpTools(
        params: McpDiscovery.ListToolsParams = McpDiscovery.ListToolsParams.allServers(),
    ): McpDiscovery.ListToolsResult {
        ensureStarted()
        return rpcClient.listMcpTools(params)
    }

    public suspend fun getMcpServerConfigs(): McpDiscovery.GetServerConfigsResult {
        ensureStarted()
        return rpcClient.getMcpServerConfigs()
    }

    public suspend fun toggleMcpServer(serverName: String, enabled: Boolean) {
        ensureStarted()
        rpcClient.toggleMcpServer(serverName, enabled)
    }

    public suspend fun reconnectMcpServer(serverName: String) {
        ensureStarted()
        rpcClient.reconnectMcpServer(serverName)
    }

    public suspend fun setMcpServers(servers: Map<String, McpServerConfig>): JsonElement {
        ensureStarted()
        return rpcClient.setMcpServers(servers)
    }

    public suspend fun setVscodeMcpTools(params: VscodeMcpTools.Params): VscodeMcpTools.Result {
        ensureStarted()
        return rpcClient.setVscodeMcpTools(params)
    }

    public suspend fun respondMcpInvocation(params: McpInvocationResponse.Params): McpInvocationResponse.Result {
        ensureStarted()
        return rpcClient.respondToMcpInvocation(params)
    }

    public suspend fun recommendLearn(
        params: Learn.RecommendParams = Learn.RecommendParams.standard(),
    ): Learn.RecommendResult {
        ensureStarted()
        return rpcClient.recommendLearn(params)
    }

    public suspend fun updateLearn(): Learn.UpdateResult {
        ensureStarted()
        return rpcClient.updateLearn()
    }

    public suspend fun generateLearn(scope: Learn.Scope): Learn.GenerateResult {
        ensureStarted()
        return rpcClient.generateLearn(scope)
    }

    // =========================================================================
    // Permissions, Directory Access, Changes, Yolo & Context Compaction
    // =========================================================================

    public suspend fun allowPermission(requestId: String, scope: DecisionScope = DecisionScope.ONCE) {
        permissionResponse(PermissionResponseParams.allow(requestId, scope))
    }

    public suspend fun denyPermission(
        requestId: String,
        scope: DecisionScope = DecisionScope.ONCE,
        message: String? = null,
    ) {
        permissionResponse(PermissionResponseParams.deny(requestId, scope, message))
    }

    public suspend fun suggestPermissionAlternative(requestId: String, alternative: String) {
        permissionResponse(PermissionResponseParams.alternative(requestId, alternative))
    }

    public suspend fun permissionResponse(params: PermissionResponseParams) {
        ensureStarted()
        rpcClient.permissionResponse(params)
    }

    public suspend fun permissionResponse(requestId: String, decision: PermissionDecision) {
        permissionResponse(PermissionResponseParams(requestId = requestId, decision = decision))
    }

    public suspend fun acknowledgePermission(requestId: String): PermissionAcknowledgement.Result {
        ensureStarted()
        return rpcClient.acknowledgePermission(requestId)
    }

    public suspend fun respondDirectoryAccess(requestId: String, granted: Boolean): DirectoryAccessResponse.Result {
        ensureStarted()
        return rpcClient.respondToDirectoryAccess(requestId, granted)
    }

    public suspend fun acknowledgeDirectoryAccess(requestId: String): DirectoryAccessAcknowledgement.Result {
        ensureStarted()
        return rpcClient.acknowledgeDirectoryAccess(requestId)
    }

    public suspend fun decideChanges(params: ChangesDecision.Params): ChangesDecision.Result {
        ensureStarted()
        return rpcClient.decideChanges(params)
    }

    public suspend fun setYoloMode(params: YoloMode.Params): YoloMode.Result {
        ensureStarted()
        return rpcClient.setYoloMode(params)
    }

    public suspend fun setYoloModeAlias(params: YoloMode.Params): YoloMode.Result {
        ensureStarted()
        return rpcClient.setYoloModeCompat(params)
    }

    public suspend fun setContextCompact(enabled: Boolean): ContextCompaction.Result {
        ensureStarted()
        return rpcClient.setContextCompact(enabled)
    }

    // =========================================================================
    // Hooks Management
    // =========================================================================

    public suspend fun getHooks(): GetHooksResult {
        ensureStarted()
        return rpcClient.getHooks()
    }

    public suspend fun addHook(hook: HookDefinition): AddHookResult {
        ensureStarted()
        return rpcClient.addHook(hook)
    }

    public suspend fun removeHook(event: HookEvent, index: Int): RemoveHookResult {
        ensureStarted()
        return rpcClient.removeHook(event, index)
    }

    public suspend fun toggleHook(event: HookEvent, index: Int): ToggleHookResult {
        ensureStarted()
        return rpcClient.toggleHook(event, index)
    }

    public suspend fun testHook(hook: HookDefinition): TestHookResult {
        ensureStarted()
        return rpcClient.testHook(hook)
    }

    public suspend fun setHooksSettings(settings: HooksSettings) {
        ensureStarted()
        rpcClient.setHooksSettings(settings)
        currentConfig = currentConfig.copy(hooks = settings)
    }

    // =========================================================================
    // AGENTS.md Helpers
    // =========================================================================

    public suspend fun loadAgentsMdContent(source: String): String =
        loadAgentsMd(source, currentConfig.cwd)

    public suspend fun setAgentsMdAsPrompt(source: String) {
        val content = loadAgentsMdContent(source)
        setSystemPrompt(content)
    }

    private suspend fun ensureStarted() {
        if (!isRunning) {
            start()
        }
    }

    private fun ensureNotRunning(operation: String) {
        check(!isRunning) { "$operation must be configured before start()." }
    }

    private fun rebuildClient() {
        rpcClient = RPCClient(currentConfig, registryReader)
    }

    private suspend fun resolvePromptAgentsMd(params: PromptParams): PromptParams {
        val src = params.agentsMdSource ?: return params
        val resolvedAgentsMd = when {
            src == "auto" -> PromptAgentsMd(auto = true)
            src.startsWith("http://") || src.startsWith("https://") -> {
                PromptAgentsMd(content = loadAgentsMd(src, currentConfig.cwd))
            }
            src.startsWith("file://") || src.endsWith(".md", ignoreCase = true) || src.contains('/') -> {
                PromptAgentsMd(content = loadAgentsMd(src, currentConfig.cwd), path = src)
            }
            else -> PromptAgentsMd(content = src)
        }
        val mergedContext = (params.context ?: PromptContext()).copy(agentsMd = resolvedAgentsMd)
        return params.copy(context = mergedContext, agentsMdSource = null)
    }

    public companion object {
        public fun createDefaultAgentsMd(projectName: String? = null): String =
            ai.autohand.sdk.types.createDefaultAgentsMd(projectName)
    }
}
