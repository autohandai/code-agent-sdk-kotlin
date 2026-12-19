package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.sdk.JsonRunOptions
import kotlinx.serialization.Serializable

@Serializable
public data class Risk(val title: String, val severity: String)

@Serializable
public data class ReleaseRisk(val summary: String, val risks: List<Risk>)

/**
 * Structured JSON mode using reified Kotlin `runJson<T>()` and `@Serializable` data classes.
 */
public suspend fun runStructuredJson() {
    Agent {
        cwd = "."
    }.use { agent ->
        val assessment: ReleaseRisk = agent.runJson(
            prompt = "Assess publish readiness for Maven Central",
            options = JsonRunOptions(
                schemaName = "ReleaseRisk",
                outputInstructions = "Severity must be low, medium, or high.",
            ),
        )
        println("Summary: ${assessment.summary}")
        for (risk in assessment.risks) {
            println("- [${risk.severity}] ${risk.title}")
        }
    }
}
