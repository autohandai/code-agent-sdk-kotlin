package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.Autoresearch
import ai.autohand.sdk.types.Goals

/**
 * Replayable autoresearch ledger and persistent goals with explicit [Goals.NullableUpdate].
 */
public suspend fun runAutoresearchAndGoals() {
    Agent {
        cwd = "."
    }.use { agent ->
        agent.createGoal(
            Goals.CreateParams(
                objective = "Reduce NDJSON parser allocations",
                budget = Goals.Budget(tokenBudget = 100_000L, timeBudgetSeconds = 600L),
            ),
        )
        agent.updateGoal(
            Goals.UpdateParams(
                status = Goals.Status.ACTIVE,
                timeBudgetSeconds = Goals.NullableUpdate.Clear,
            ),
        )

        if (agent.supportsCommand("/autoresearch")) {
            val started = agent.startAutoresearch(
                Autoresearch.StartParams(
                    objective = "Reduce test runtime",
                    metricName = "test_ms",
                    metricUnit = "ms",
                    direction = Autoresearch.OptimizationDirection.LOWER,
                    measureCommand = "./gradlew test",
                ),
            )
            started.instruction?.let { instruction ->
                agent.run(instruction)
            }
            val history = agent.getAutoresearchHistory()
            println("Logged attempts: ${history.attempts.size}")
            agent.stopAutoresearch()
        }
    }
}
