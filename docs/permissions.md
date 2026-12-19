# Permissions & Callbacks

## Permission Modes

- `PermissionMode.Interactive` — prompt before risky tool executions.
- `PermissionMode.Unrestricted` — allow tool executions without prompting.
- `PermissionMode.Restricted` — automatically deny risky operations.
- `PermissionMode.External` — delegate decisions to an external callback handler.

## Automatic Coroutine `PermissionHandler`

Configure `onPermission` on `Agent { ... }` or `AutohandSDK { ... }` to resolve `AgentEvent.PermissionRequest` notifications automatically:

```kotlin
import ai.autohand.sdk.types.DecisionScope
import ai.autohand.sdk.types.PermissionResponseParams

Agent {
    onPermission { event ->
        if (event.tool == "read_file") {
            PermissionResponseParams.allow(event.requestId, DecisionScope.SESSION)
        } else {
            PermissionResponseParams.alternative(event.requestId, "Inspect files in read-only mode first")
        }
    }
}
```
