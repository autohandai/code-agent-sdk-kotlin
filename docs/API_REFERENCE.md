# API Reference

## Entry Points (`ai.autohand.sdk`)

- `suspend fun Agent(block: AgentConfigBuilder.() -> Unit): Agent` — starts a high-level `Agent`.
- `fun AutohandSDK(block: SdkConfigBuilder.() -> Unit): AutohandSDK` — constructs a low-level `AutohandSDK`.
- `fun sdkConfig(block: SdkConfigBuilder.() -> Unit): SdkConfig` — builds an immutable `SdkConfig`.
- `fun promptParams(message: String, block: PromptParamsBuilder.() -> Unit): PromptParams` — builds `PromptParams`.
- `fun formatSlashCommand(command: String, args: List<String>): String` — validates and formats `/command` invocations.

## `Agent` (`ai.autohand.sdk.sdk.Agent`)

- `send(prompt, *stopWhen): Run` / `send(params: PromptParams): Run`
- `suspend fun run(prompt, *stopWhen): RunResult` / `suspend fun run(params: PromptParams): RunResult`
- `stream(prompt, *stopWhen): Flow<AgentEvent>` / `stream(params: PromptParams): Flow<AgentEvent>`
- `suspend inline fun <reified T> runJson(prompt: String, options: JsonRunOptions<T> = JsonRunOptions()): T`
- `events(includeBacklog: Boolean = true): Flow<AgentEvent>`
- `suspend fun getSessionPeers(): List<ActiveAgentRecord>`
- `command(command: String, arguments: String? = null): Run`
- `deepResearch(topic: String): Run`, `autoresearch(objective: String): Run`
- Delegated RPCs for **Goals**, **Autoresearch**, **AutoMode**, **Swarm** (7 RPCs), **Dream** (7 RPCs), **BrowserHandoff & Capabilities**, **CommunitySkills**, **MCP**, and **Permissions**.

## `Run` (`ai.autohand.sdk.sdk.Run`)

- `stream(): Flow<AgentEvent>` — cold multi-subscriber replayable stream.
- `suspend fun await(): RunResult` (`waitForResult()` alias).
- `suspend inline fun <reified T> json(noinline validate: ((T) -> T)? = null): T`
- `suspend fun abort()` — scoped to this `Run`; cancelling an unstarted `Run` never aborts another active `Run`.

## `AutohandSDK` (`ai.autohand.sdk.sdk.AutohandSDK`)

- Lifecycle: `start()`, `stop()`, `closeAsync()`, `close()`, `isRunning`, `isConnected`.
- Prompts: `prompt(params)`, `streamPrompt(params): Flow<AgentEvent>`, `streamCommand(...)`, `streamInput(prompts: Flow<PromptParams>)`, `abort()`, `interrupt()`.
- Runtime Controls: `setPermissionMode`, `setPlanMode`, `enablePlanMode`, `disablePlanMode`, `setModel`, `setMaxThinkingTokens`, `clearMaxThinkingTokens`, `applyFlagSettings`, `setYoloMode`, `setContextCompact`.
- Discovery: `initializationResult`, `supportedModels`, `supportedCommands`, `supportsCommand`, `supportedAgents`, `getToolsRegistry`, `getContextUsage`, `reloadPlugins`, `accountInfo`.
- Sessions: `getState`, `getMessages`, `getSessionPeers`, `reset`, `saveSession`, `resumeSession`, `getHistory`, `getSession`, `attachSession`, `getSessionMetadata`, `getStats`.
- Swarm: `getSwarmStatus`, `startSwarm`, `swarmAction`, `postSwarmMessage`, `getSwarmDiff`, `mergeSwarmWorker`, `shutdownSwarm`.
- Dream: `getDreamStatus`, `dreamNow`, `reviewDreams`, `keepDream`, `dismissDream`, `pruneDreams`, `configureDream`.
- Browser: `createBrowserHandoff`, `attachBrowserHandoff`, `attachLatestBrowserHandoff`, `setBrowserCapabilities`.
- Goals & Autoresearch & AutoMode: full parity with CLI-3 RPC methods.
- Skills, MCP, Learn & Hooks: `getSkillsRegistry`, `installSkill`, `listMcpServers`, `listMcpTools`, `getMcpServerConfigs`, `toggleMcpServer`, `reconnectMcpServer`, `setMcpServers`, `setVscodeMcpTools`, `respondMcpInvocation`, `recommendLearn`, `updateLearn`, `generateLearn`, `getHooks`, `addHook`, `removeHook`, `toggleHook`, `testHook`, `setHooksSettings`.
