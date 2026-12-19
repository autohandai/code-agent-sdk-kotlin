# Persistent Goals

Persistent goals (`autohand.goal.*`) track token and wall-time budgets across turns. Use `Goals.NullableUpdate` to distinguish leaving a budget unchanged (`Unchanged`), setting a new limit (`Set(value)`), or clearing it (`Clear`):

```kotlin
import ai.autohand.sdk.types.Goals

agent.createGoal(
    Goals.CreateParams(
        objective = "Ship 100% CLI-3 parity",
        budget = Goals.Budget(tokenBudget = 250_000L, timeBudgetSeconds = 1800L),
    )
)

agent.updateGoal(
    Goals.UpdateParams(
        status = Goals.Status.ACTIVE,
        timeBudgetSeconds = Goals.NullableUpdate.Clear,
    )
)

val snapshot = agent.getGoal()
val templates = agent.listGoalTemplates()
```
