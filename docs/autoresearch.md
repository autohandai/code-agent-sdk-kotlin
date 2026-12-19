# Replayable Autoresearch

CLI-3 exposes a persisted, replayable experiment ledger (`autohand.autoresearch.*`) with statistical confidence, constraints, Pareto frontiers, pinning, and retention pruning:

```kotlin
import ai.autohand.sdk.types.Autoresearch

val start = agent.startAutoresearch(
    Autoresearch.StartParams(
        objective = "Minimize NDJSON framing latency",
        metricName = "p95_ms",
        metricUnit = "ms",
        direction = Autoresearch.OptimizationDirection.LOWER,
        measureCommand = "./gradlew test",
    )
)
val history = agent.getAutoresearchHistory()
val pareto = agent.getAutoresearchPareto()
agent.pinAutoresearch(Autoresearch.PinParams(attemptId = "attempt-1", pinned = true))
agent.pruneAutoresearch(Autoresearch.PruneParams.preview())
agent.stopAutoresearch()
```
