package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.Dream
import ai.autohand.sdk.types.Swarm

/**
 * CLI-3 multi-agent Swarm orchestration and Dream background reflection RPCs.
 */
public suspend fun runSwarmAndDream() {
    Agent {
        cwd = "."
    }.use { agent ->
        val swarm = agent.startSwarm(
            Swarm.StartParams(
                title = "Audit Kotlin Modules",
                goal = "Review transport and RPC concurrency",
            ),
        )
        println("Swarm ${swarm.id} active=${swarm.active}")
        agent.postSwarmMessage(Swarm.PostParams(body = "@all report module findings"))
        val diffs = agent.getSwarmDiff()
        println("Changed worker workspaces: ${diffs.count { it.hasChanges }}")
        agent.shutdownSwarm()

        val dreamNow = agent.dreamNow()
        println("Dream saved=${dreamNow.summary?.savedCount ?: 0}, state=${dreamNow.snapshot.state}")
        val review = agent.reviewDreams(Dream.ReviewParams(includeStale = false))
        for (entry in review.entries) {
            agent.keepDream(entry.id)
        }
    }
}
