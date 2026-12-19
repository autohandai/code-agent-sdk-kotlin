# Step Control (`stopWhen`)

`stopWhen` lets host Kotlin code pause an agent run cleanly at CLI tool-step boundaries (`autohand.stepEnd`) without destroying the active conversation.

## Built-In Predicates

- `isStepCount(count)` — stops once `steps.size >= count`.
- `hasToolCall(toolName)` — stops after a step whose tool calls include `toolName`.

## Custom Coroutine Predicates

`StopCondition` is a Kotlin `suspend fun interface`, so custom predicates can perform non-blocking I/O or inspect persisted tool outputs:

```kotlin
import ai.autohand.sdk.types.StopCondition
import ai.autohand.sdk.types.promptParams

val stopAfterError = StopCondition { ctx ->
    ctx.latestStep?.toolResults?.any { !it.success } == true
}

val result = agent.run(
    promptParams("Run the test suite and fix failures") {
        stopWhen(stopAfterError)
    }
)

if (result.isStopped) {
    println("Paused after ${result.steps.size} step(s)")
}
```
