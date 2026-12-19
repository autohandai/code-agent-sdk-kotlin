# Configuration & Providers

## Providers (`ProviderId`)

All 17 built-in CLI-3 providers are modeled in `BuiltInProvider`:
`AUTOHANDAI`, `OPENROUTER`, `ANTHROPIC`, `OLLAMA`, `LLAMACPP`, `OPENAI`, `MLX`, `LLMGATEWAY`, `AZURE`, `ZAI`, `SAKANA`, `VERTEXAI`, `XAI`, `CEREBRAS`, `NVIDIA`, `DEEPSEEK`, `BEDROCK`.

Dynamic providers are modeled as sealed subtypes of `ProviderId`:
- `ProviderId.Custom("my-gateway")` (`custom:my-gateway`)
- `ProviderId.Extension("org.plugin")` (`extension:org.plugin`)
- `ProviderId.BlueprintLocal` (`blueprint-local`)

When `provider` is configured explicitly, `AUTOHAND_PROVIDER` is forwarded after any custom `environment` / `envVars` overrides so your explicit selection always wins.

## CLI-3 Startup Flags

`SdkConfig` supports every CLI-3 startup flag:
- `autoCommit = true` -> `--auto-commit`
- `noDaemon = true` -> `--no-daemon`
- `offline = true` -> `--offline` + `AUTOHAND_OFFLINE=1`
- `ephemeral = true` -> `--ephemeral`
- `worktree = WorktreeMode.Enabled | WorktreeMode.Named("branch") | WorktreeMode.Disabled` -> `--worktree` / `--no-worktree`
- `clientContext = "vscode"` -> `--client-context vscode` (`"chrome"` normalizes to `"browser"`)
- `restricted = true` -> `--restricted`
- `plan = true` -> `--plan`
- `allowedTools` / `disallowedTools` -> `--allowed-tools` / `--disallowed-tools`
- `maxRequests` / `maxDuration` / `maxIterations` / `maxRuntime` -> `--max-requests` / `--max-duration` / `--max-iterations` / `--max-runtime`
- `searchEngine` / `profile` / `configOverrides` (`--set`)
- `dream = true | false` -> `--dream on` / `--no-dream`
- `browser = true | false` -> `--browser` / `--no-browser`
- `sdkSessionReference` / `sdkResumeLast` -> `--sdk-session-reference` / `--sdk-resume-last`
- `runSettings = RunSettingsEnvelope(...)` -> `--sdk-settings-version 1` + `AUTOHAND_RUN_SETTINGS`
