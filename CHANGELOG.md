# Changelog

## Unreleased

### Added

- Initial coroutine-native Autohand Code Agent SDK for Kotlin (`ai.autohand:code-agent-sdk-kotlin`).
- Idiomatic Kotlin DSL builders (`AutohandSDK { ... }`, `Agent { ... }`, `sdkConfig { ... }`, `promptParams { ... }`) with strict `explicitApi()`.
- Cold `Flow<AgentEvent>` prompt streaming (`streamPrompt`, `Agent.stream`, replayable `Run.stream`) and session-wide `events()` stream.
- Exhaustive sealed `AgentEvent`, `ProviderId` (all 17 built-in providers including `anthropic`, plus `custom:<id>`, `extension:<id>`, and `blueprint-local`), `PermissionMode`, `RpcError`, and `Goals.NullableUpdate`.
- High-performance cursor-compacted `LineFramer` over `Dispatchers.IO` with `CompletableDeferred` JSON-RPC correlation, zero polling sleeps, and pre-flight null-ID startup RPC error capture (`-32010` / `-32011`).
- Host-side `stopWhen` step control (`StopCondition` suspend SAM, `isStepCount`, `hasToolCall`) and automatic suspend `PermissionHandler` callbacks.
- Concurrent session awareness (`ActiveAgentRegistryReader`, `SessionAwarenessMonitor`, `prepareSessionAwarenessConfig`, `RunSettingsEnvelope`).
- Full CLI-3 RPC parity: Swarm orchestration (`autohand.swarm.*`), Dream background reflection (`autohand.dream.*`), Browser capabilities & handoff, Persistent Goals, Replayable Autoresearch ledger, Auto-mode, Community Skills, MCP discovery, Learn, and Hooks.
