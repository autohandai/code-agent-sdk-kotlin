# Contributing

Thanks for helping improve the Autohand Code Agent SDK for Kotlin. This repository
is open source, and we want it to feel great for both Kotlin application developers
and people maintaining the SDK.

## Useful Links

- Agent SDK docs: [https://autohand.ai/docs/agent-sdk/](https://autohand.ai/docs/agent-sdk/)
- Autohand Code CLI: [https://github.com/autohandai/code-cli](https://github.com/autohandai/code-cli)
- TypeScript baseline SDK: [https://github.com/autohandai/code-agent-sdk-typescript](https://github.com/autohandai/code-agent-sdk-typescript)

## Development Setup

Requirements:

- JDK 21 or later
- Gradle 9+ (included via `./gradlew`)
- Autohand CLI installed for live examples

```bash
./gradlew check
```

`./gradlew check` compiles the SDK with `explicitApi()` and `-Werror`, runs all unit
and mock-CLI subprocess integration tests, and verifies example compilation.

## API Design Expectations

- Keep the high-level `Agent` / `Run` API idiomatic for Kotlin Coroutines and `Flow`.
- Keep low-level `AutohandSDK` methods aligned with the TypeScript SDK and CLI
  JSON-RPC names so behavior is easy to compare across all 11 SDK languages.
- Prefer Kotlin `data class`, `sealed interface`, `@Serializable` models, `suspend`
  functions, and `@DslMarker` builders where they improve type safety and ergonomics.
- Preserve forward compatibility for unknown CLI notifications with
  `AgentEvent.UnknownNotification`.

## Commit Messages

Use Conventional Commits:

```text
<type>[optional scope]: <description>
```

Common types: `feat`, `fix`, `docs`, `test`, `refactor`, `chore`.

## Pull Request Checklist

- Tests and strict compiler checks pass with `./gradlew check`.
- README and docs are updated for user-facing API changes.
- New public methods have focused unit or subprocess tests.
- No API keys, personal data, or local machine paths are committed.
