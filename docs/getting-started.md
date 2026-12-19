# Getting Started

## Prerequisites

1. **JDK 21+** (`java -version`)
2. **Autohand Code CLI** installed and authenticated (`autohand login`), or an API key for your chosen provider (`AUTOHAND_AI_API_KEY`, `ANTHROPIC_API_KEY`, `OPENROUTER_API_KEY`, etc.).

## Gradle Setup

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("ai.autohand:code-agent-sdk-kotlin:1.0.0-SNAPSHOT")
}
```

## First Agent Run

```kotlin
import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.BuiltInProvider
import ai.autohand.sdk.types.PermissionMode

suspend fun main() {
    Agent {
        cwd = "."
        provider = BuiltInProvider.AUTOHANDAI
        model = "fantail"
        permissionMode = PermissionMode.Interactive
        instructions = "Prefer concise, idiomatic Kotlin."
    }.use { agent ->
        val result = agent.run("Explain how LineFramer avoids quadratic buffer copies")
        println(result.text)
    }
}
```

## Streaming Events with `Flow`

```kotlin
import ai.autohand.sdk.types.AgentEvent

agent.stream("Refactor the transport module").collect { event ->
    when (event) {
        is AgentEvent.MessageUpdate -> print(event.delta)
        is AgentEvent.ToolStart -> println("\nRunning tool: ${event.toolName}")
        is AgentEvent.TurnEnd -> println("\nDone (${event.tokensUsed} tokens)")
        else -> Unit
    }
}
```
