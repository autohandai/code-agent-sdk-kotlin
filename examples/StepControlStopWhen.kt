package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.hasToolCall
import ai.autohand.sdk.types.isStepCount
import ai.autohand.sdk.types.promptParams

/**
 * Host-side asynchronous step control (`stopWhen`) with persisted tool outputs and continuation.
 */
public suspend fun runStepControl() {
    Agent {
        cwd = "."
    }.use { agent ->
        val firstHalf = agent.run(
            promptParams("Inspect README.md and propose changes") {
                stopWhen(isStepCount(2), hasToolCall("read_file"))
            },
        )
        println("Stopped=${firstHalf.isStopped} after ${firstHalf.steps.size} step(s)")

        if (firstHalf.isStopped) {
            val continued = agent.run("Proceed with writing the summary based on what you read")
            println(continued.text)
        }
    }
}
