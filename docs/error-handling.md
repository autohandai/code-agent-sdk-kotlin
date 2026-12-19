# Error Handling

All SDK exceptions inherit from `AutohandException`:

- `RpcException` — thrown when CLI-3 returns a JSON-RPC error object (including pre-flight null-ID startup errors such as `-32010` `INITIALIZATION_FAILED` and `-32011` `AUTHENTICATION_REQUIRED`). Inspect `ex.error` (`RpcError.Protocol`, `RpcError.Server`, `RpcError.Custom`) and `ex.error.knownCode` (`JsonRpcErrorCode`).
- `TransportException` — thrown when the CLI binary cannot be spawned or closes stdio unexpectedly; includes recent CLI `stderr` lines and optional `rpcError`.
- `RequestTimeoutException` — thrown when an RPC request exceeds `timeoutMs`.
- `RpcResultValidationException` — thrown when a response violates its expected trust-boundary schema.
- `StructuredOutputException` — thrown by `runJson` / `Run.json` when valid JSON cannot be extracted or decoded; exposes `rawResponse`.
- `ProviderConfigException` / `SessionAwarenessConfigException` — thrown for invalid provider or session-awareness configuration.
