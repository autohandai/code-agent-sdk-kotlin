package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.PermissionMode

/**
 * Quickstart high-level Agent example using Kotlin DSL and AutoCloseable `.use {}`.
 */
public suspend fun runHelloAgent() {
    Agent {
        cwd = "."
        instructions = "Review code with Staff-level Kotlin judgement."
        permissionMode = PermissionMode.Interactive
    }.use { agent ->
        val result = agent.run("Summarize the public API surface of this repository")
        println("Run ${result.id} (${result.status}):")
        println(result.text)
    }
}
