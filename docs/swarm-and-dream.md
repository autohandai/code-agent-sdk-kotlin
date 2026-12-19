# Swarm & Dream Orchestration

## Multi-Agent Swarm RPCs (`autohand.swarm.*`)

Coordinate multiple CLI-3 worker agents over a shared message board:

```kotlin
import ai.autohand.sdk.types.Swarm

val snapshot = agent.startSwarm(Swarm.StartParams(title = "SDK Audit", goal = "Verify concurrency"))
agent.swarmAction(
    Swarm.ActionParams(
        action = Swarm.ActionName.ADD,
        name = "reviewer",
        brief = "Audit transport/LineFramer.kt and report back.",
        workspace = Swarm.WorkspaceMode.SHARE,
    )
)
agent.postSwarmMessage(Swarm.PostParams(body = "@reviewer prioritize EOF edge cases"))
val diffs = agent.getSwarmDiff()
agent.mergeSwarmWorker(Swarm.MergeParams(name = "reviewer", killAfter = true))
agent.shutdownSwarm()
```

## Dream Background Reflection RPCs (`autohand.dream.*`)

Trigger and review background repository insights:

```kotlin
import ai.autohand.sdk.types.Dream

val status = agent.getDreamStatus()
val run = agent.dreamNow()
val review = agent.reviewDreams(Dream.ReviewParams(includeStale = false))
for (entry in review.entries) {
    agent.keepDream(entry.id)
}
agent.pruneDreams()
```
