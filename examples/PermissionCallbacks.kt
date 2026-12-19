package examples

import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.DecisionScope
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.PermissionResponseParams

/**
 * Automatic coroutine-based permission handling using `onPermission`.
 */
public suspend fun runPermissionCallbacks() {
    Agent {
        cwd = "."
        permissionMode = PermissionMode.External
        onPermission { request ->
            if (request.tool == "read_file") {
                PermissionResponseParams.allow(request.requestId, DecisionScope.SESSION)
            } else {
                PermissionResponseParams.deny(
                    requestId = request.requestId,
                    scope = DecisionScope.ONCE,
                    message = "Only read-only inspection is permitted in this run.",
                )
            }
        }
    }.use { agent ->
        val result = agent.run("Check project structure")
        println(result.text)
    }
}
