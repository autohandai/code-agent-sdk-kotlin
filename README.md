# Code Agent SDK for Kotlin

Coroutine-native Kotlin SDK for controlling Autohand code agents through the CLI JSON-RPC 2.0 mode, featuring `Flow<AgentEvent>` streaming, `@DslMarker` builders, `kotlinx.serialization` models, and exhaustive sealed event hierarchies.

**Beta:** this SDK is actively evolving while the Agent SDK APIs stabilize. Pin versions in production and review release notes before upgrading.

Official documentation: [https://autohand.ai/docs/agent-sdk/](https://autohand.ai/docs/agent-sdk/)

## Other Programming Languages (Beta)

The Agent SDK is available in multiple beta language packages. Use the same CLI-backed SDK model from another programming language:

- [TypeScript](https://github.com/autohandai/code-agent-sdk-typescript) - `Agent`, `Run`, streaming, and JSON helpers for Node and Bun hosts.
- [Python](https://github.com/autohandai/code-agent-sdk-python) - async Python package with `async for` event streams and typed Pydantic models.
- [Java](https://github.com/autohandai/code-agent-sdk-java) - Java 21 records, sealed events, and virtual-thread-ready APIs.
- [Kotlin](https://github.com/autohandai/code-agent-sdk-kotlin) - this package, with coroutine-native `Flow` event streams, DSL builders, and sealed events.
- [Go](https://github.com/autohandai/code-agent-sdk-go) - idiomatic Go package with `context.Context`, typed events, and channel-based streaming.
- [Swift](https://github.com/autohandai/code-agent-sdk-swift) - SwiftPM package with `Agent`, `Runner`, async streams, tools, hooks, and permissions.
- [Rust](https://github.com/autohandai/code-agent-sdk-rust) - async Rust crate with Tokio, typed events, and stream-based runs.
- [Zig](https://github.com/autohandai/code-agent-sdk-zig) - zero-dependency Zig package with explicit allocators, tagged union events, and streaming runs.
- [C++](https://github.com/autohandai/code-agent-sdk-cpp) - modern C++20 package with CMake targets and typed event callbacks.
- [C#](https://github.com/autohandai/code-agent-sdk-csharp) - .NET package with `IAsyncEnumerable`, `CancellationToken`, and `System.Text.Json`.
- [Ruby](https://github.com/autohandai/code-agent-sdk-ruby) - Ruby gem with enumerators, block APIs, Rails-friendly configuration, and JSON helpers.

## Requirements

- JDK 21+
- Kotlin 2.0+ (`kotlinx-coroutines-core` & `kotlinx-serialization-json`)
- Autohand CLI binary (`autohand` in `PATH` or `AUTOHAND_CLI_PATH`)

## Installation

Add to your `build.gradle.kts`:

```kotlin
dependencies {
    implementation("ai.autohand:code-agent-sdk-kotlin:1.0.0-SNAPSHOT")
}
```

Or build and test locally:

```bash
./gradlew check
```

## Quick Start

### High-Level `Agent` DSL (Recommended)

Use `Agent { ... }` for application code. It manages subprocess lifecycle with `Closeable` / `.use {}` and provides cold `Flow<AgentEvent>` streaming, repeatable `Run.await()`, scoped cancellation, and reified JSON decoding:

```kotlin
import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.PermissionMode

suspend fun main() {
    Agent {
        cwd = "."
        instructions = "Review code with Staff-level Kotlin judgement."
        permissionMode = PermissionMode.Interactive
    }.use { agent ->
        val run = agent.send("Review this repository for release readiness")

        run.stream().collect { event ->
            if (event is AgentEvent.MessageUpdate) {
                print(event.delta)
            }
        }

        val result = run.await()
        println("\nFinal status: ${result.status}")
    }
}
```

For simple one-shot tasks:

```kotlin
val result = agent.run("Summarize the API surface")
```

### Structured JSON Output (`runJson<T>`)

Decode structured responses directly into `@Serializable` Kotlin `data class` types using reified type inference:

```kotlin
import kotlinx.serialization.Serializable

@Serializable
data class Risk(val title: String, val severity: String)

@Serializable
data class ReleaseRisk(val summary: String, val risks: List<Risk>)

val risk: ReleaseRisk = agent.runJson("Assess publish readiness")
```

### Step Control (`stopWhen`)

Pause a turn cleanly at tool boundaries using coroutine `StopCondition` predicates, inspect persisted `AgentStep` outputs, and resume on the same session:

```kotlin
import ai.autohand.sdk.types.hasToolCall
import ai.autohand.sdk.types.isStepCount
import ai.autohand.sdk.types.promptParams

val paused = agent.run(
    promptParams("Inspect README.md and prepare edits") {
        stopWhen(isStepCount(2), hasToolCall("read_file"))
    }
)
if (paused.isStopped) {
    val continued = agent.run("Proceed with the edits based on the README")
}
```

### CLI-3 Swarm, Dream, Autoresearch & Persistent Goals

Full typed support for CLI-3's multi-agent Swarm orchestration (`autohand.swarm.*`), Dream background reflection (`autohand.dream.*`), replayable Autoresearch ledger (`autohand.autoresearch.*`), Persistent Goals (`autohand.goal.*`), Browser Handoff & Capabilities, Community Skills, MCP discovery, and Concurrent Session Awareness (`~/.autohand/active-agents`):

```kotlin
val swarm = agent.startSwarm(Swarm.StartParams(title = "Audit Modules", goal = "Check concurrency"))
val dream = agent.dreamNow()
val peers = agent.getSessionPeers()
```

### Low-Level `AutohandSDK`

Use `AutohandSDK` when you need direct lifecycle control, dynamic runtime flags, hook management, or raw JSON-RPC requests:

```kotlin
import ai.autohand.sdk.AutohandSDK
import ai.autohand.sdk.types.BuiltInProvider

AutohandSDK {
    cwd = "."
    provider = BuiltInProvider.AUTOHANDAI
    model = "fantail"
    noDaemon = true
}.use { sdk ->
    sdk.start()
    sdk.streamPrompt("Analyze the codebase").collect { event ->
        println("${event.type} @ ${event.timestamp}")
    }
}
```

## Architecture

```text
Application -> Kotlin SDK (Coroutines + Flow) -> CLI Subprocess (--mode rpc) -> Provider -> HTTP
```

Key engineering highlights:
- **Zero O(N²) NDJSON Framing**: `LineFramer` uses a cursor-compacted `ByteArray` buffer on `Dispatchers.IO`, handling multi-megabyte JSON-RPC payloads (`swarm.diff`, `getMessages`) in O(N) time without per-byte allocations.
- **Zero Sleep-Polling**: `ConcurrentHashMap<String, CompletableDeferred<JsonElement>>` for O(1) JSON-RPC correlation and `Process.onExit()` bridged into `suspendCancellableCoroutine` for non-blocking process shutdown.
- **Structured Concurrency & Cancellation Safety**: Cancelling a `streamPrompt` `Flow` mid-turn automatically sends `autohand.abort` and drains the turn under `NonCancellable` before releasing the turn `Mutex`.
- **Strict Trust-Boundary Validation**: All 31 `autohand.hook.*` notifications, top-level CLI-3 events, and `ActiveAgentRecord` entries are validated before construction; unknown or malformed payloads remain observable via `AgentEvent.UnknownNotification`.

## Project Structure

```text
src/main/kotlin/ai/autohand/sdk/
  AutohandAgentSdk.kt           # Shared JsonCodec, @AutohandDsl, slash-command helpers
  Dsl.kt                        # Top-level AutohandSDK { } and Agent { } builders
  Errors.kt                     # Sealed RpcError, JsonRpcErrorCode, typed exceptions
  annotations/
    Annotations.kt              # @AutohandAgent, @Skills, @PlanMode, AnnotatedAgentFactory
  types/
    Providers.kt                # Sealed ProviderId (17 built-in + custom/extension/blueprint-local)
    Permissions.kt              # Sealed PermissionMode, PermissionDecision, PermissionHandler
    Config.kt                   # SdkConfig, SdkConfigBuilder, AutohandEnvVars, CLI-3 flags
    StepControl.kt              # AgentStep, StopCondition suspend SAM, isStepCount, hasToolCall
    Events.kt                   # Exhaustive sealed AgentEvent hierarchy (50+ typed variants)
    Goals.kt                    # Persistent Goals + sealed NullableUpdate
    Autoresearch.kt             # Replayable Autoresearch ledger contracts
    AutoMode.kt                 # Autonomous Auto-Mode contracts
    Swarm.kt                    # CLI-3 Swarm orchestration contracts
    Dream.kt                    # CLI-3 Dream background reflection contracts
    Hooks.kt                    # HookEvent enum and HookManager RPC contracts
    McpAndSkills.kt             # Community skills, MCP discovery, Learn, ToolsRegistry
    RpcTypes.kt                 # PromptParams, GetStateResult, BrowserCapabilities, Session types
  session/
    ActiveAgentRegistry.kt      # ActiveAgentRegistryReader + ANSI sanitization
    SessionAwareness.kt         # Coroutine SessionAwarenessMonitor
    SessionAwarenessConfig.kt   # 0700/0600 private session-awareness config overlay
  transport/
    LineFramer.kt               # Cursor-compacted UTF-8 NDJSON framer
    Transport.kt                # Subprocess lifecycle, null-ID startup error capture, stdio pipes
  rpc/
    EventParser.kt              # Single-pass notification router & schema validator
    RPCClient.kt                # Coroutine JSON-RPC 2.0 client & turn state machine
  sdk/
    AutohandSDK.kt              # Low-level SDK client
    Agent.kt                    # High-level Agent API
    Run.kt                      # Replayable Run handle & scoped abort
    JsonParser.kt               # Fenced/embedded JSON extraction & kotlinx.serialization decoding
```

## Documentation

- [Official Agent SDK Docs](https://autohand.ai/docs/agent-sdk/)
- [Documentation Index](./docs/README.md)
- [Getting Started](./docs/getting-started.md)
- [API Reference](./docs/API_REFERENCE.md)
- [Configuration & CLI-3 Flags](./docs/configuration.md)
- [Event Streaming & Hooks](./docs/event-streaming.md)
- [Step Control (`stopWhen`)](./docs/step-control.md)
- [Concurrent Session Awareness](./docs/session-awareness.md)
- [Swarm & Dream Orchestration](./docs/swarm-and-dream.md)
- [Replayable Autoresearch](./docs/autoresearch.md)
- [Persistent Goals](./docs/persistent-goals.md)
- [Permissions & Callbacks](./docs/permissions.md)
- [Error Handling](./docs/error-handling.md)
- [Publishing](./docs/publishing.md)
- [Contributing](./CONTRIBUTING.md)

## License

[Apache License 2.0](./LICENSE)
