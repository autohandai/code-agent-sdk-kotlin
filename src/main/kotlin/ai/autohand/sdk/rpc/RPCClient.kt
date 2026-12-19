package ai.autohand.sdk.rpc

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.RpcResultValidationException
import ai.autohand.sdk.TransportException
import ai.autohand.sdk.session.ActiveAgentReader
import ai.autohand.sdk.session.ActiveAgentRecord
import ai.autohand.sdk.session.ActiveAgentRegistryReader
import ai.autohand.sdk.session.SessionAwarenessMonitor
import ai.autohand.sdk.transport.Transport
import ai.autohand.sdk.types.AbortResult
import ai.autohand.sdk.types.AccountInfo
import ai.autohand.sdk.types.AddHookResult
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AgentInfo
import ai.autohand.sdk.types.AgentStep
import ai.autohand.sdk.types.AutoMode
import ai.autohand.sdk.types.Autoresearch
import ai.autohand.sdk.types.BrowserCapabilities
import ai.autohand.sdk.types.BrowserHandoff
import ai.autohand.sdk.types.ChangesDecision
import ai.autohand.sdk.types.CommunitySkills
import ai.autohand.sdk.types.ContextCompaction
import ai.autohand.sdk.types.ContextUsage
import ai.autohand.sdk.types.Conversation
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
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.PermissionResponseParams
import ai.autohand.sdk.types.PlanModeSetResult
import ai.autohand.sdk.types.PromptParams
import ai.autohand.sdk.types.PromptResult
import ai.autohand.sdk.types.RemoveHookResult
import ai.autohand.sdk.types.SdkConfig
import ai.autohand.sdk.types.SessionAttachment
import ai.autohand.sdk.types.SessionDetails
import ai.autohand.sdk.types.SessionHistory
import ai.autohand.sdk.types.StopCondition
import ai.autohand.sdk.types.StopConditionContext
import ai.autohand.sdk.types.Swarm
import ai.autohand.sdk.types.TestHookResult
import ai.autohand.sdk.types.ToggleHookResult
import ai.autohand.sdk.types.ToolsRegistry
import ai.autohand.sdk.types.VscodeMcpTools
import ai.autohand.sdk.types.YoloMode
import ai.autohand.sdk.types.expandHomePath
import ai.autohand.sdk.types.validateProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Coroutine-native JSON-RPC 2.0 client for the Autohand CLI subprocess.
 */
public class RPCClient(
    public val transport: Transport,
    registryReader: ActiveAgentReader? = null,
) {
    public constructor(
        config: SdkConfig = SdkConfig(),
        registryReader: ActiveAgentReader? = null,
    ) : this(Transport(config), registryReader)

    private val config: SdkConfig get() = transport.config
    private val promptMutex = Mutex()
    private val activeTurnRef = AtomicReference<ActivePromptTurn?>(null)
    private val subscriberLock = Any()
    private val eventBacklog = ArrayDeque<AgentEvent>(MAX_EVENT_BACKLOG)
    private val globalSubscribers = ConcurrentHashMap.newKeySet<Channel<AgentEvent>>()

    @Volatile
    private var clientScope: CoroutineScope? = null

    @Volatile
    private var streamsClosed: Boolean = false

    private val sessionAwareness: SessionAwarenessMonitor

    init {
        config.resolvedProvider()?.let { provider ->
            if (config.validateProvider) {
                validateProviderConfig(provider, config)
            }
        }

        val workspaceRoot = Paths.get(config.cwd).toAbsolutePath().normalize().toString()
        val homeRaw = config.envVars?.autohandHome
            ?: config.environment["AUTOHAND_HOME"]
            ?: System.getenv("AUTOHAND_HOME")
            ?: "~/.autohand"
        val reader = registryReader ?: ActiveAgentRegistryReader(expandHomePath(homeRaw).resolve("active-agents"))

        sessionAwareness = SessionAwarenessMonitor(
            workspaceRoot = workspaceRoot,
            reader = reader,
            onEvent = ::publishGlobalEvent,
            onError = ::publishGlobalEvent,
        )

        transport.onNotification { method, params ->
            val event = EventParser.parse(method, params)
            if (event is AgentEvent.AgentStart && event.sessionId != null) {
                clientScope?.launch {
                    sessionAwareness.setOwnSessionId(event.sessionId)
                }
            }
            activeTurnRef.get()?.offerEvent(event)
            publishGlobalEvent(event)
        }

        transport.onTermination { error ->
            activeTurnRef.get()?.fail(error)
            closeGlobalSubscribers()
            clientScope?.launch {
                sessionAwareness.stop()
            }
        }
    }

    public val isConnected: Boolean
        get() = transport.isRunning

    public suspend fun checkStartupFailure(method: String = "startup") {
        transport.checkStartupFailure(method)
    }

    /**
     * Starts the underlying CLI subprocess and begins session-awareness observation.
     */
    public suspend fun start() {
        transport.start()
        streamsClosed = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        clientScope?.cancel()
        clientScope = scope
        sessionAwareness.setOwnPid(transport.pid)
        sessionAwareness.start(scope)
    }

    /**
     * Stops session-awareness observation and shuts down the CLI subprocess cleanly.
     */
    public suspend fun stop() {
        sessionAwareness.stop()
        try {
            transport.stop()
        } finally {
            closeGlobalSubscribers()
            clientScope?.cancel()
            clientScope = null
        }
    }

    /**
     * Subscribes to all SDK events (including session-peer join/update/leave events).
     */
    public fun events(includeBacklog: Boolean = true): Flow<AgentEvent> = channelFlow {
        if (streamsClosed) return@channelFlow
        val sub = Channel<AgentEvent>(capacity = MAX_EVENT_BACKLOG, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        synchronized(subscriberLock) {
            if (streamsClosed) {
                sub.close()
                return@channelFlow
            }
            if (includeBacklog && globalSubscribers.isEmpty() && eventBacklog.isNotEmpty()) {
                while (eventBacklog.isNotEmpty()) {
                    sub.trySend(eventBacklog.removeFirst())
                }
            }
            globalSubscribers.add(sub)
        }
        try {
            for (event in sub) {
                send(event)
            }
        } finally {
            synchronized(subscriberLock) {
                globalSubscribers.remove(sub)
            }
            sub.close()
        }
    }

    /**
     * Sends a prompt and streams all turn events as a cold [Flow] with host-side `stopWhen`,
     * automatic `permissionHandler` dispatch, and clean cancellation/abandonment recovery.
     */
    public fun streamPrompt(
        params: PromptParams,
        cancellation: AtomicBoolean = AtomicBoolean(false),
    ): Flow<AgentEvent> = flow {
        promptMutex.withLock {
            if (cancellation.get()) return@withLock

            val turnScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val turn = ActivePromptTurn(params.stopWhen, cancellation)
            activeTurnRef.set(turn)

            val promptDeferred = turnScope.async {
                request("autohand.prompt", params.toWireJson(), PromptResult.serializer())
            }

            var terminalEventSeen = false
            var rpcCompleted = false
            var streamFailed: Throwable? = null

            try {
                while (true) {
                    turn.failureRef.get()?.let { throw it }

                    if (cancellation.get() && !turn.abortRequested.getAndSet(true)) {
                        turn.active.set(false)
                        turnScope.launch {
                            runCatching { requestRaw("autohand.abort", EMPTY_JSON_OBJECT) }
                        }
                    }

                    // Drain any queued events immediately before awaiting RPC completion
                    while (true) {
                        val queued = turn.events.tryReceive().getOrNull() ?: break
                        handleTurnEvent(queued, turn, turnScope)
                        if (queued is AgentEvent.TurnEnd || queued is AgentEvent.AgentEnd) {
                            terminalEventSeen = true
                        }
                        emit(queued)
                        if (queued is AgentEvent.AgentEnd) {
                            break
                        }
                    }

                    turn.failureRef.get()?.let { throw it }

                    if (terminalEventSeen && rpcCompleted) {
                        break
                    }

                    if (!rpcCompleted && promptDeferred.isCompleted) {
                        promptDeferred.await() // Rethrows any RPC / startup error immediately
                        rpcCompleted = true
                        // Drain remaining events flushed right before the RPC reply
                        while (true) {
                            val queued = turn.events.tryReceive().getOrNull() ?: break
                            handleTurnEvent(queued, turn, turnScope)
                            if (queued is AgentEvent.TurnEnd || queued is AgentEvent.AgentEnd) {
                                terminalEventSeen = true
                            }
                            emit(queued)
                        }
                        if (terminalEventSeen) break
                    }

                    val nextEvent: AgentEvent? = if (rpcCompleted) {
                        turn.events.receiveCatching().getOrNull()
                    } else {
                        select {
                            turn.events.onReceiveCatching { it.getOrNull() }
                            promptDeferred.onAwait {
                                rpcCompleted = true
                                null
                            }
                        }
                    }

                    if (nextEvent == null) {
                        if (turn.isFailedOrClosed()) {
                            turn.failureRef.get()?.let { throw it }
                            if (promptDeferred.isCompleted) promptDeferred.await()
                            break
                        }
                        continue
                    }

                    handleTurnEvent(nextEvent, turn, turnScope)
                    if (nextEvent is AgentEvent.TurnEnd || nextEvent is AgentEvent.AgentEnd) {
                        terminalEventSeen = true
                    }
                    emit(nextEvent)
                    if (nextEvent is AgentEvent.AgentEnd && rpcCompleted) {
                        break
                    }
                }

                // Ensure prompt RPC completed cleanly and any in-flight step decision finished
                if (!rpcCompleted) {
                    promptDeferred.await()
                }
                turn.awaitPendingJobs()
                turn.failureRef.get()?.let { throw it }
            } catch (t: Throwable) {
                streamFailed = t
                throw t
            } finally {
                withContext(NonCancellable) {
                    turn.active.set(false)
                    val abandoned = !terminalEventSeen && (streamFailed is CancellationException || streamFailed != null)
                    if (abandoned && transport.isRunning) {
                        val drained = withTimeoutOrNull(PROMPT_CLEANUP_TIMEOUT_MS) {
                            runCatching { requestRaw("autohand.abort", EMPTY_JSON_OBJECT, PROMPT_CLEANUP_TIMEOUT_MS) }
                            while (!terminalEventSeen) {
                                val ev = turn.events.receiveCatching().getOrNull() ?: break
                                if (ev is AgentEvent.TurnEnd || ev is AgentEvent.AgentEnd) {
                                    terminalEventSeen = true
                                }
                            }
                            terminalEventSeen
                        }
                        if (drained != true && !promptDeferred.isCompleted) {
                            runCatching { transport.stop() }
                        }
                    }
                    runCatching {
                        withTimeoutOrNull(PROMPT_CLEANUP_TIMEOUT_MS) { promptDeferred.await() }
                    }
                    turnScope.cancel()
                    activeTurnRef.compareAndSet(turn, null)
                }
            }
        }
    }

    /**
     * Executes a non-streaming prompt, waiting for the terminal turn boundary and returning [PromptResult].
     */
    public suspend fun prompt(params: PromptParams): PromptResult {
        streamPrompt(params).collect { /* Wait for terminal boundary */ }
        return PromptResult(success = true)
    }

    public suspend fun abortPrompt(cancellation: AtomicBoolean) {
        cancellation.set(true)
        val turn = activeTurnRef.get()
        if (turn != null && turn.cancellation === cancellation) {
            turn.active.set(false)
            if (!turn.abortRequested.getAndSet(true) && transport.isRunning) {
                runCatching { requestRaw("autohand.abort", EMPTY_JSON_OBJECT) }
            }
        }
    }

    public suspend fun abort(): AbortResult {
        activeTurnRef.get()?.active?.set(false)
        val raw = requestRaw("autohand.abort", EMPTY_JSON_OBJECT)
        return if (raw is JsonObject && raw.isEmpty()) {
            AbortResult(true)
        } else {
            decodeResult("autohand.abort", raw, AbortResult.serializer())
        }
    }

    // =========================================================================
    // Generic Typed & Raw JSON-RPC Request Helpers
    // =========================================================================

    public suspend fun requestRaw(
        method: String,
        params: JsonElement = EMPTY_JSON_OBJECT,
        timeoutMs: Long = config.timeoutMs,
    ): JsonElement = transport.request(method, params, timeoutMs)

    public suspend fun <R> request(
        method: String,
        params: JsonElement,
        resultSerializer: KSerializer<R>,
        timeoutMs: Long = config.timeoutMs,
    ): R {
        val raw = transport.request(method, params, timeoutMs)
        return decodeResult(method, raw, resultSerializer)
    }

    public suspend fun <P, R> request(
        method: String,
        params: P,
        paramsSerializer: KSerializer<P>,
        resultSerializer: KSerializer<R>,
        timeoutMs: Long = config.timeoutMs,
    ): R {
        val encoded = AutohandAgentSdk.JsonCodec.encodeToJsonElement(paramsSerializer, params)
        val raw = transport.request(method, encoded, timeoutMs)
        return decodeResult(method, raw, resultSerializer)
    }

    // =========================================================================
    // Session State, History, Peers & Conversation Control
    // =========================================================================

    public suspend fun getState(): GetStateResult =
        request("autohand.getState", EMPTY_JSON_OBJECT, GetStateResult.serializer())

    public suspend fun getMessages(params: GetMessagesParams = GetMessagesParams()): GetMessagesResult =
        request("autohand.getMessages", params, GetMessagesParams.serializer(), GetMessagesResult.serializer())

    public suspend fun getSessionPeers(): List<ActiveAgentRecord> {
        val scope = clientScope ?: CoroutineScope(Dispatchers.Default)
        return sessionAwareness.refresh(scope)
    }

    public suspend fun reset(): Conversation.ResetResult =
        request("autohand.reset", EMPTY_JSON_OBJECT, Conversation.ResetResult.serializer())

    public suspend fun saveSession(): JsonElement =
        requestRaw("autohand.saveSession", EMPTY_JSON_OBJECT)

    public suspend fun resumeSession(sessionId: String): JsonElement =
        requestRaw("autohand.resumeSession", buildJsonObject { put("sessionId", JsonPrimitive(sessionId)) })

    public suspend fun getHistory(params: SessionHistory.Params = SessionHistory.Params.defaults()): SessionHistory.Result =
        request("autohand.getHistory", params, SessionHistory.Params.serializer(), SessionHistory.Result.serializer())

    public suspend fun getSession(sessionId: String): SessionDetails.Result {
        val raw = requestRaw("autohand.getSession", buildJsonObject { put("sessionId", JsonPrimitive(sessionId)) })
        val obj = raw as? JsonObject
            ?: throw RpcResultValidationException("autohand.getSession", "result", "object", raw::class.simpleName ?: "unknown")
        val ok = (obj["success"] as? JsonPrimitive)?.booleanOrNull ?: false
        return if (ok) {
            decodeResult("autohand.getSession", obj, SessionDetails.Success.serializer())
        } else {
            decodeResult("autohand.getSession", obj, SessionDetails.Failure.serializer())
        }
    }

    public suspend fun attachSession(sessionId: String): SessionAttachment.Result =
        request(
            "autohand.session.attach",
            SessionAttachment.Params(sessionId),
            SessionAttachment.Params.serializer(),
            SessionAttachment.Result.serializer(),
        )

    // =========================================================================
    // Permissions, Directory Access, File Change Batch & Modes
    // =========================================================================

    public suspend fun permissionResponse(params: PermissionResponseParams): JsonElement {
        val norm = params.normalized()
        val payload = buildJsonObject {
            put("requestId", JsonPrimitive(norm.requestId))
            norm.decision?.let { put("decision", JsonPrimitive(it.cliValue)) }
            norm.allowed?.let { put("allowed", JsonPrimitive(it)) }
            norm.alternative?.let { put("alternative", JsonPrimitive(it)) }
            norm.message?.let { put("message", JsonPrimitive(it)) }
        }
        return requestRaw("autohand.permissionResponse", payload)
    }

    public suspend fun acknowledgePermission(requestId: String): PermissionAcknowledgement.Result =
        request(
            "autohand.permissionAcknowledged",
            PermissionAcknowledgement.Params(requestId),
            PermissionAcknowledgement.Params.serializer(),
            PermissionAcknowledgement.Result.serializer(),
        )

    public suspend fun respondToDirectoryAccess(requestId: String, granted: Boolean): DirectoryAccessResponse.Result =
        request(
            "autohand.directoryAccessResponse",
            DirectoryAccessResponse.Params(requestId, granted),
            DirectoryAccessResponse.Params.serializer(),
            DirectoryAccessResponse.Result.serializer(),
        )

    public suspend fun acknowledgeDirectoryAccess(requestId: String): DirectoryAccessAcknowledgement.Result =
        request(
            "autohand.directoryAccessAcknowledged",
            DirectoryAccessAcknowledgement.Params(requestId),
            DirectoryAccessAcknowledgement.Params.serializer(),
            DirectoryAccessAcknowledgement.Result.serializer(),
        )

    public suspend fun decideChanges(params: ChangesDecision.Params): ChangesDecision.Result =
        request(
            "autohand.changesDecision",
            params,
            ChangesDecision.Params.serializer(),
            ChangesDecision.Result.serializer(),
        )

    public suspend fun setPermissionMode(mode: PermissionMode): JsonElement =
        requestRaw("autohand.permissionModeSet", buildJsonObject { put("mode", JsonPrimitive(mode.cliValue)) })

    public suspend fun setPlanMode(enabled: Boolean): PlanModeSetResult {
        val raw = requestRaw("autohand.planModeSet", buildJsonObject { put("enabled", JsonPrimitive(enabled)) })
        return if (raw is JsonObject && raw.containsKey("success")) {
            decodeResult("autohand.planModeSet", raw, PlanModeSetResult.serializer())
        } else {
            PlanModeSetResult(true)
        }
    }

    public suspend fun setModel(model: String?): JsonElement =
        requestRaw("autohand.modelSet", buildJsonObject { put("model", JsonPrimitive(model.orEmpty())) })

    public suspend fun setMaxThinkingTokens(tokens: Int?): JsonElement =
        requestRaw(
            "autohand.maxThinkingTokensSet",
            buildJsonObject {
                if (tokens == null) put("maxThinkingTokens", JsonNull) else put("maxThinkingTokens", JsonPrimitive(tokens))
            },
        )

    public suspend fun applyFlagSettings(settings: JsonObject): JsonElement =
        requestRaw("autohand.applyFlagSettings", buildJsonObject { put("settings", settings) })

    public suspend fun setYoloMode(params: YoloMode.Params): YoloMode.Result =
        request("autohand.yoloSet", params, YoloMode.Params.serializer(), YoloMode.Result.serializer())

    public suspend fun setYoloModeCompat(params: YoloMode.Params): YoloMode.Result =
        request("autohand.yolo.set", params, YoloMode.Params.serializer(), YoloMode.Result.serializer())

    public suspend fun setContextCompact(enabled: Boolean): ContextCompaction.Result =
        request(
            "autohand.setContextCompact",
            ContextCompaction.Params(enabled),
            ContextCompaction.Params.serializer(),
            ContextCompaction.Result.serializer(),
        )

    // =========================================================================
    // Discovery: Models, Commands, Agents, Tools, Context & Account
    // =========================================================================

    public suspend fun getSupportedModels(): List<ModelInfo> {
        val raw = requestRaw("autohand.getSupportedModels", EMPTY_JSON_OBJECT)
        val arr = when (raw) {
            is JsonArray -> raw
            is JsonObject -> raw["models"] as? JsonArray
            else -> null
        } ?: return emptyList()
        return decodeResult("autohand.getSupportedModels", arr, ListSerializer(ModelInfo.serializer()))
    }

    public suspend fun getSupportedCommands(): List<String> {
        val raw = requestRaw("autohand.getSupportedCommands", EMPTY_JSON_OBJECT)
        val arr = when (raw) {
            is JsonArray -> raw
            is JsonObject -> raw["commands"] as? JsonArray
            else -> null
        } ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .map { if (it.startsWith("/")) it else "/$it" }
    }

    public suspend fun getSupportedAgents(): List<AgentInfo> =
        request("autohand.getSupportedAgents", EMPTY_JSON_OBJECT, AgentInfo.Result.serializer()).agents

    public suspend fun getToolsRegistry(): ToolsRegistry.Result =
        request("autohand.getToolsRegistry", EMPTY_JSON_OBJECT, ToolsRegistry.Result.serializer())

    public suspend fun getContextUsage(): ContextUsage =
        request("autohand.getContextUsage", EMPTY_JSON_OBJECT, ContextUsage.serializer())

    public suspend fun reloadPlugins(): JsonElement =
        requestRaw("autohand.reloadPlugins", EMPTY_JSON_OBJECT)

    public suspend fun getAccountInfo(): AccountInfo =
        request("autohand.getAccountInfo", EMPTY_JSON_OBJECT, AccountInfo.serializer())

    // =========================================================================
    // Browser Handoff & Browser Capabilities
    // =========================================================================

    public suspend fun createBrowserHandoff(
        params: BrowserHandoff.CreateParams = BrowserHandoff.CreateParams.defaults(),
    ): BrowserHandoff.CreateResult =
        request(
            "autohand.browserHandoff.create",
            params,
            BrowserHandoff.CreateParams.serializer(),
            BrowserHandoff.CreateResult.serializer(),
        )

    public suspend fun attachBrowserHandoff(params: BrowserHandoff.AttachParams): BrowserHandoff.AttachResult =
        request(
            "autohand.browserHandoff.attach",
            params,
            BrowserHandoff.AttachParams.serializer(),
            BrowserHandoff.AttachResult.serializer(),
        )

    public suspend fun attachLatestBrowserHandoff(): BrowserHandoff.AttachResult =
        request(
            "autohand.browserHandoff.attachLatest",
            EMPTY_JSON_OBJECT,
            BrowserHandoff.AttachResult.serializer(),
        )

    public suspend fun setBrowserCapabilities(
        params: BrowserCapabilities.SetParams,
    ): BrowserCapabilities.SetResult =
        request(
            "autohand.browserCapabilities.set",
            params,
            BrowserCapabilities.SetParams.serializer(),
            BrowserCapabilities.SetResult.serializer(),
        )

    // =========================================================================
    // Auto-Mode RPCs
    // =========================================================================

    public suspend fun startAutoMode(params: AutoMode.StartParams): AutoMode.StartResult =
        request("autohand.automode.start", params, AutoMode.StartParams.serializer(), AutoMode.StartResult.serializer())

    public suspend fun getAutoModeStatus(): AutoMode.StatusResult =
        request("autohand.automode.status", EMPTY_JSON_OBJECT, AutoMode.StatusResult.serializer())

    public suspend fun pauseAutoMode(): AutoMode.OperationResult =
        request("autohand.automode.pause", EMPTY_JSON_OBJECT, AutoMode.OperationResult.serializer())

    public suspend fun resumeAutoMode(): AutoMode.OperationResult =
        request("autohand.automode.resume", EMPTY_JSON_OBJECT, AutoMode.OperationResult.serializer())

    public suspend fun cancelAutoMode(
        params: AutoMode.CancelParams = AutoMode.CancelParams.withoutReason(),
    ): AutoMode.OperationResult =
        request("autohand.automode.cancel", params, AutoMode.CancelParams.serializer(), AutoMode.OperationResult.serializer())

    public suspend fun getAutoModeLog(
        params: AutoMode.GetLogParams = AutoMode.GetLogParams.defaults(),
    ): AutoMode.LogResult =
        request("autohand.automode.getLog", params, AutoMode.GetLogParams.serializer(), AutoMode.LogResult.serializer())

    // =========================================================================
    // Persistent Goals RPCs
    // =========================================================================

    public suspend fun getGoal(): Goals.SnapshotResult {
        val raw = requestRaw("autohand.goal.get", EMPTY_JSON_OBJECT)
        if (isFeatureDisabled(raw)) {
            val msg = ((raw as JsonObject)["message"] as? JsonPrimitive)?.content ?: "Persistent goals are disabled."
            return Goals.SnapshotResult.disabled(msg)
        }
        return Goals.SnapshotResult.enabled(decodeResult("autohand.goal.get", raw, Goals.Snapshot.serializer()))
    }

    public suspend fun createGoal(params: Goals.CreateParams): Goals.MutationResult =
        request("autohand.goal.create", params.toJsonObject(), Goals.MutationResult.serializer())

    public suspend fun updateGoal(params: Goals.UpdateParams): Goals.MutationResult =
        request("autohand.goal.update", params.toJsonObject(), Goals.MutationResult.serializer())

    public suspend fun clearGoal(): Goals.MutationResult =
        request("autohand.goal.clear", EMPTY_JSON_OBJECT, Goals.MutationResult.serializer())

    public suspend fun queueGoal(params: Goals.CreateParams): Goals.MutationResult =
        request("autohand.goal.queue", params.toJsonObject(), Goals.MutationResult.serializer())

    public suspend fun startQueuedGoal(): Goals.MutationResult =
        request("autohand.goal.startQueued", EMPTY_JSON_OBJECT, Goals.MutationResult.serializer())

    public suspend fun listGoalTemplates(): Goals.TemplatesResult {
        val raw = requestRaw("autohand.goal.listTemplates", EMPTY_JSON_OBJECT)
        if (isFeatureDisabled(raw)) {
            val msg = ((raw as JsonObject)["message"] as? JsonPrimitive)?.content ?: "Persistent goals are disabled."
            return Goals.TemplatesResult.disabled(msg)
        }
        val list = decodeResult(
            "autohand.goal.listTemplates",
            raw,
            ListSerializer(Goals.TemplateMetadata.serializer()),
        )
        return Goals.TemplatesResult.enabled(list)
    }

    // =========================================================================
    // Replayable Autoresearch RPCs
    // =========================================================================

    public suspend fun startAutoresearch(params: Autoresearch.StartParams): Autoresearch.StartResult =
        request("autohand.autoresearch.start", params, Autoresearch.StartParams.serializer(), Autoresearch.StartResult.serializer())

    public suspend fun getAutoresearchStatus(): Autoresearch.StatusResult =
        request("autohand.autoresearch.status", EMPTY_JSON_OBJECT, Autoresearch.StatusResult.serializer())

    public suspend fun stopAutoresearch(): Autoresearch.StopResult =
        request("autohand.autoresearch.stop", EMPTY_JSON_OBJECT, Autoresearch.StopResult.serializer())

    public suspend fun getAutoresearchHistory(): Autoresearch.HistoryResult =
        request("autohand.autoresearch.history", EMPTY_JSON_OBJECT, Autoresearch.HistoryResult.serializer())

    public suspend fun replayAutoresearch(params: Autoresearch.ReplayParams): Autoresearch.ReplayResult =
        request("autohand.autoresearch.replay", params, Autoresearch.ReplayParams.serializer(), Autoresearch.ReplayResult.serializer())

    public suspend fun rescoreAutoresearch(params: Autoresearch.RescoreParams): Autoresearch.RescoreResult =
        request("autohand.autoresearch.rescore", params, Autoresearch.RescoreParams.serializer(), Autoresearch.RescoreResult.serializer())

    public suspend fun compareAutoresearch(params: Autoresearch.CompareParams): Autoresearch.CompareResult =
        request("autohand.autoresearch.compare", params, Autoresearch.CompareParams.serializer(), Autoresearch.CompareResult.serializer())

    public suspend fun getAutoresearchPareto(): Autoresearch.ParetoResult =
        request("autohand.autoresearch.pareto", EMPTY_JSON_OBJECT, Autoresearch.ParetoResult.serializer())

    public suspend fun pinAutoresearch(params: Autoresearch.PinParams): Autoresearch.PinResult =
        request("autohand.autoresearch.pin", params, Autoresearch.PinParams.serializer(), Autoresearch.PinResult.serializer())

    public suspend fun pruneAutoresearch(
        params: Autoresearch.PruneParams = Autoresearch.PruneParams(),
    ): Autoresearch.PruneResult =
        request("autohand.autoresearch.prune", params, Autoresearch.PruneParams.serializer(), Autoresearch.PruneResult.serializer())

    // =========================================================================
    // CLI-3 Swarm Orchestration RPCs (7 methods)
    // =========================================================================

    public suspend fun getSwarmStatus(): Swarm.Snapshot =
        request("autohand.swarm.status", EMPTY_JSON_OBJECT, Swarm.Snapshot.serializer())

    public suspend fun startSwarm(params: Swarm.StartParams = Swarm.StartParams()): Swarm.Snapshot =
        request("autohand.swarm.start", params, Swarm.StartParams.serializer(), Swarm.Snapshot.serializer())

    public suspend fun swarmAction(params: Swarm.ActionParams): Swarm.ActionResult =
        request("autohand.swarm.action", params, Swarm.ActionParams.serializer(), Swarm.ActionResult.serializer())

    public suspend fun postSwarmMessage(params: Swarm.PostParams): Swarm.BoardPost =
        request("autohand.swarm.post", params, Swarm.PostParams.serializer(), Swarm.BoardPost.serializer())

    public suspend fun getSwarmDiff(params: Swarm.DiffParams = Swarm.DiffParams()): List<Swarm.DiffResult> =
        request("autohand.swarm.diff", params, Swarm.DiffParams.serializer(), ListSerializer(Swarm.DiffResult.serializer()))

    public suspend fun mergeSwarmWorker(params: Swarm.MergeParams): Swarm.MergeResult =
        request("autohand.swarm.merge", params, Swarm.MergeParams.serializer(), Swarm.MergeResult.serializer())

    public suspend fun shutdownSwarm(): Swarm.ShutdownResult =
        request("autohand.swarm.shutdown", EMPTY_JSON_OBJECT, Swarm.ShutdownResult.serializer())

    // =========================================================================
    // CLI-3 Dream Background Reflection RPCs (7 methods)
    // =========================================================================

    public suspend fun getDreamStatus(): Dream.Snapshot =
        request("autohand.dream.status", EMPTY_JSON_OBJECT, Dream.Snapshot.serializer())

    public suspend fun dreamNow(): Dream.NowResult =
        request("autohand.dream.now", EMPTY_JSON_OBJECT, Dream.NowResult.serializer())

    public suspend fun reviewDreams(params: Dream.ReviewParams = Dream.ReviewParams()): Dream.ReviewResult =
        request("autohand.dream.review", params, Dream.ReviewParams.serializer(), Dream.ReviewResult.serializer())

    public suspend fun keepDream(id: String): Dream.MutationResult =
        request("autohand.dream.keep", Dream.EntryIdParams(id), Dream.EntryIdParams.serializer(), Dream.MutationResult.serializer())

    public suspend fun dismissDream(id: String): Dream.MutationResult =
        request("autohand.dream.dismiss", Dream.EntryIdParams(id), Dream.EntryIdParams.serializer(), Dream.MutationResult.serializer())

    public suspend fun pruneDreams(): Dream.PruneResult =
        request("autohand.dream.prune", EMPTY_JSON_OBJECT, Dream.PruneResult.serializer())

    public suspend fun configureDream(params: Dream.ConfigParams): Dream.Snapshot =
        request("autohand.dream.config", params, Dream.ConfigParams.serializer(), Dream.Snapshot.serializer())

    // =========================================================================
    // Community Skills, MCP Discovery, VS Code MCP & Learn RPCs
    // =========================================================================

    public suspend fun getSkillsRegistry(
        params: CommunitySkills.RegistryParams = CommunitySkills.RegistryParams.cached(),
    ): CommunitySkills.RegistryResult =
        request(
            "autohand.getSkillsRegistry",
            params,
            CommunitySkills.RegistryParams.serializer(),
            CommunitySkills.RegistryResult.serializer(),
        )

    public suspend fun installSkill(params: CommunitySkills.InstallParams): CommunitySkills.InstallResult =
        request(
            "autohand.installSkill",
            params,
            CommunitySkills.InstallParams.serializer(),
            CommunitySkills.InstallResult.serializer(),
        )

    public suspend fun listMcpServers(): McpDiscovery.ListServersResult =
        request("autohand.mcp.listServers", EMPTY_JSON_OBJECT, McpDiscovery.ListServersResult.serializer())

    public suspend fun listMcpTools(
        params: McpDiscovery.ListToolsParams = McpDiscovery.ListToolsParams.allServers(),
    ): McpDiscovery.ListToolsResult =
        request(
            "autohand.mcp.listTools",
            params,
            McpDiscovery.ListToolsParams.serializer(),
            McpDiscovery.ListToolsResult.serializer(),
        )

    public suspend fun getMcpServerConfigs(): McpDiscovery.GetServerConfigsResult =
        request("autohand.mcp.getServerConfigs", EMPTY_JSON_OBJECT, McpDiscovery.GetServerConfigsResult.serializer())

    public suspend fun toggleMcpServer(serverName: String, enabled: Boolean): JsonElement =
        requestRaw(
            "autohand.mcp.toggleServer",
            buildJsonObject {
                put("serverName", JsonPrimitive(serverName))
                put("enabled", JsonPrimitive(enabled))
            },
        )

    public suspend fun reconnectMcpServer(serverName: String): JsonElement =
        requestRaw("autohand.mcp.reconnectServer", buildJsonObject { put("serverName", JsonPrimitive(serverName)) })

    public suspend fun setMcpServers(servers: Map<String, McpServerConfig>): JsonElement =
        requestRaw(
            "autohand.mcp.setServers",
            buildJsonObject {
                put("servers", AutohandAgentSdk.JsonCodec.encodeToJsonElement(servers))
            },
        )

    public suspend fun setVscodeMcpTools(params: VscodeMcpTools.Params): VscodeMcpTools.Result =
        request("autohand.mcp.setVscodeTools", params, VscodeMcpTools.Params.serializer(), VscodeMcpTools.Result.serializer())

    public suspend fun respondToMcpInvocation(params: McpInvocationResponse.Params): McpInvocationResponse.Result =
        request(
            "autohand.mcp.invokeResponse",
            params,
            McpInvocationResponse.Params.serializer(),
            McpInvocationResponse.Result.serializer(),
        )

    public suspend fun recommendLearn(
        params: Learn.RecommendParams = Learn.RecommendParams.standard(),
    ): Learn.RecommendResult =
        request("autohand.learn.recommend", params, Learn.RecommendParams.serializer(), Learn.RecommendResult.serializer())

    public suspend fun updateLearn(): Learn.UpdateResult =
        request("autohand.learn.update", EMPTY_JSON_OBJECT, Learn.UpdateResult.serializer())

    public suspend fun generateLearn(scope: Learn.Scope): Learn.GenerateResult =
        request(
            "autohand.learn.generate",
            Learn.GenerateParams(scope),
            Learn.GenerateParams.serializer(),
            Learn.GenerateResult.serializer(),
        )

    // =========================================================================
    // Hooks Management RPCs
    // =========================================================================

    public suspend fun getHooks(): GetHooksResult {
        val raw = requestRaw("autohand.hooks.getHooks", EMPTY_JSON_OBJECT)
        val obj = raw as? JsonObject
            ?: throw RpcResultValidationException("autohand.hooks.getHooks", "result", "object", raw::class.simpleName ?: "unknown")
        return if (obj.containsKey("settings")) {
            decodeResult("autohand.hooks.getHooks", obj, GetHooksResult.serializer())
        } else {
            GetHooksResult(decodeResult("autohand.hooks.getHooks", obj, HooksSettings.serializer()))
        }
    }

    public suspend fun addHook(hook: HookDefinition): AddHookResult =
        request(
            "autohand.hooks.addHook",
            buildJsonObject { put("hook", AutohandAgentSdk.JsonCodec.encodeToJsonElement(hook)) },
            AddHookResult.serializer(),
        )

    public suspend fun removeHook(event: HookEvent, index: Int): RemoveHookResult =
        request(
            "autohand.hooks.removeHook",
            buildJsonObject {
                put("event", JsonPrimitive(event.cliValue))
                put("index", JsonPrimitive(index))
            },
            RemoveHookResult.serializer(),
        )

    public suspend fun toggleHook(event: HookEvent, index: Int): ToggleHookResult =
        request(
            "autohand.hooks.toggleHook",
            buildJsonObject {
                put("event", JsonPrimitive(event.cliValue))
                put("index", JsonPrimitive(index))
            },
            ToggleHookResult.serializer(),
        )

    public suspend fun testHook(hook: HookDefinition): TestHookResult =
        request(
            "autohand.hooks.testHook",
            buildJsonObject { put("hook", AutohandAgentSdk.JsonCodec.encodeToJsonElement(hook)) },
            TestHookResult.serializer(),
        )

    public suspend fun setHooksSettings(settings: HooksSettings): JsonElement =
        requestRaw(
            "autohand.hooks.setSettings",
            buildJsonObject { put("settings", AutohandAgentSdk.JsonCodec.encodeToJsonElement(settings)) },
        )

    // =========================================================================
    // Internal Turn & Event Helpers
    // =========================================================================

    private suspend fun handleTurnEvent(
        event: AgentEvent,
        turn: ActivePromptTurn,
        turnScope: CoroutineScope,
    ) {
        if (event is AgentEvent.UnknownNotification && event.method == "autohand.stepEnd") {
            throw TransportException("Malformed autohand.stepEnd notification")
        }
        if (event is AgentEvent.TurnEnd || event is AgentEvent.AgentEnd) {
            turn.active.set(false)
        }
        if (event is AgentEvent.PermissionRequest) {
            val handler = config.permissionHandler
            if (handler != null) {
                val job = turnScope.launch {
                    try {
                        val decision = handler.onPermissionRequest(event)
                        if (decision != null && transport.isRunning) {
                            permissionResponse(decision)
                        }
                    } catch (t: Throwable) {
                        if (t !is CancellationException) {
                            turn.fail(t)
                        }
                    }
                }
                turn.trackJob(job)
            }
        }
        if (event is AgentEvent.StepEnd) {
            turn.steps.add(event.step)
            if (turn.conditions.isNotEmpty() && turn.isActive()) {
                val snapshot = turn.steps.toList()
                val job = turnScope.launch {
                    evaluateStepDecision(turn, event.stepId, StopConditionContext(snapshot))
                }
                turn.trackJob(job)
            }
        }
    }

    private suspend fun evaluateStepDecision(
        turn: ActivePromptTurn,
        stepId: String,
        context: StopConditionContext,
    ) {
        if (!turn.isActive()) return
        var predicateError: Throwable? = null
        val shouldStop = try {
            coroutineScope {
                turn.conditions.map { condition ->
                    async { condition.shouldStop(context) }
                }.awaitAll().any { it }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            predicateError = t
            true
        }

        if (!turn.isActive()) return
        if (predicateError != null) {
            turn.fail(predicateError)
        }

        try {
            val raw = requestRaw(
                "autohand.stepDecision",
                buildJsonObject {
                    put("stepId", JsonPrimitive(stepId))
                    put("stop", JsonPrimitive(shouldStop))
                },
            )
            val obj = raw as? JsonObject
                ?: throw RpcResultValidationException("autohand.stepDecision", "result", "object", raw::class.simpleName ?: "unknown")
            val ok = (obj["success"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: throw RpcResultValidationException("autohand.stepDecision", "result.success", "boolean", obj["success"]?.toString() ?: "absent")
            if (!ok) {
                throw TransportException("Invalid or rejected autohand.stepDecision result")
            }
        } catch (t: Throwable) {
            if (t !is CancellationException) {
                turn.fail(t)
            }
        }
    }

    private fun publishGlobalEvent(event: AgentEvent) {
        if (streamsClosed) return
        synchronized(subscriberLock) {
            if (streamsClosed) return
            if (globalSubscribers.isEmpty()) {
                if (eventBacklog.size >= MAX_EVENT_BACKLOG) {
                    eventBacklog.removeFirst()
                }
                eventBacklog.addLast(event)
                return
            }
            for (sub in globalSubscribers) {
                sub.trySend(event)
            }
        }
    }

    private fun closeGlobalSubscribers() {
        streamsClosed = true
        synchronized(subscriberLock) {
            eventBacklog.clear()
            for (sub in globalSubscribers) {
                sub.close()
            }
            globalSubscribers.clear()
        }
    }

    private fun <R> decodeResult(method: String, raw: JsonElement, serializer: KSerializer<R>): R =
        try {
            AutohandAgentSdk.JsonCodec.decodeFromJsonElement(serializer, raw)
        } catch (e: Exception) {
            throw TransportException("Failed to map Autohand RPC result for '$method': ${e.message}", e)
        }

    private fun isFeatureDisabled(raw: JsonElement): Boolean {
        val obj = raw as? JsonObject ?: return false
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: return false
        return !ok && (obj["message"] as? JsonPrimitive)?.isString == true
    }

    private class ActivePromptTurn(
        val conditions: List<StopCondition>,
        val cancellation: AtomicBoolean,
    ) {
        val active = AtomicBoolean(true)
        val abortRequested = AtomicBoolean(false)
        val events = Channel<AgentEvent>(capacity = Channel.UNLIMITED)
        val steps = ArrayList<AgentStep>()
        val failureRef = AtomicReference<Throwable?>(null)
        private val closed = AtomicBoolean(false)
        private val pendingJobs = ConcurrentHashMap.newKeySet<Job>()

        fun isActive(): Boolean = active.get() && !cancellation.get()

        fun isFailedOrClosed(): Boolean = closed.get()

        fun offerEvent(event: AgentEvent) {
            events.trySend(event)
        }

        fun fail(error: Throwable) {
            active.set(false)
            closed.set(true)
            failureRef.compareAndSet(null, error)
            events.close()
        }

        fun trackJob(job: Job) {
            pendingJobs.add(job)
            job.invokeOnCompletion { pendingJobs.remove(job) }
        }

        suspend fun awaitPendingJobs() {
            for (job in pendingJobs.toList()) {
                job.join()
            }
        }
    }

    private companion object {
        const val MAX_EVENT_BACKLOG: Int = 1_024
        const val PROMPT_CLEANUP_TIMEOUT_MS: Long = 2_000L
        val EMPTY_JSON_OBJECT: JsonObject = JsonObject(emptyMap())
    }
}
