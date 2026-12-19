package examples

import ai.autohand.sdk.annotations.AnnotatedAgentFactory
import ai.autohand.sdk.annotations.AutohandAgent
import ai.autohand.sdk.annotations.EnableTools
import ai.autohand.sdk.annotations.Permission
import ai.autohand.sdk.annotations.PlanMode
import ai.autohand.sdk.annotations.Skills
import ai.autohand.sdk.types.Tool

@AutohandAgent(
    model = "fantail",
    instructions = "Audit Kotlin coroutines for structured concurrency and cancellation safety.",
)
@Permission("interactive")
@PlanMode(enabled = true)
@Skills("kotlin")
@EnableTools(Tool.READ_FILE, Tool.SEARCH, Tool.GIT_DIFF)
public class KotlinConcurrencyAuditor

/**
 * Instantiates a declarative annotated agent via [AnnotatedAgentFactory].
 */
public suspend fun runAnnotatedReviewer() {
    AnnotatedAgentFactory.create<KotlinConcurrencyAuditor>().use { agent ->
        val plan = agent.run("Produce a concurrency audit plan for src/main/kotlin")
        println(plan.text)
    }
}
