package ai.autohand.sdk.rpc

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AgentStep
import ai.autohand.sdk.types.AgentStepToolCall
import ai.autohand.sdk.types.AgentStepToolResult
import ai.autohand.sdk.types.ComputerUseStatus
import ai.autohand.sdk.types.Dream
import ai.autohand.sdk.types.FileChangeType
import ai.autohand.sdk.types.HookSessionEndReason
import ai.autohand.sdk.types.HookSessionType
import ai.autohand.sdk.types.LearnProgressStatus
import ai.autohand.sdk.types.McpDiscovery
import ai.autohand.sdk.types.PermissionRequestContext
import ai.autohand.sdk.types.ProgramStatusKind
import ai.autohand.sdk.types.ProgramStatusState
import ai.autohand.sdk.types.Swarm
import ai.autohand.sdk.types.TokenUsageStatus
import ai.autohand.sdk.types.TurnOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * Single-pass, allocation-conscious JSON-RPC notification parser and trust-boundary validator.
 *
 * Known CLI-3 notifications whose payloads violate required schema constraints fall back cleanly
 * to [AgentEvent.UnknownNotification] while preserving the original [JsonElement] verbatim.
 */
internal object EventParser {

    fun parse(method: String, params: JsonElement, nowFallback: () -> String = { Instant.now().toString() }): AgentEvent {
        val obj = params as? JsonObject
        val fallbackTs = obj?.optString("timestamp") ?: nowFallback()

        return when (method) {
            "autohand.agentStart" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.AgentStart(
                    sessionId = obj.firstString("sessionId", "session_id"),
                    model = obj.optString("model"),
                    workspace = obj.optString("workspace"),
                    contextPercent = obj.optFiniteDouble("contextPercent"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.agentEnd" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.AgentEnd(
                    sessionId = obj.firstString("sessionId", "session_id"),
                    reason = obj.optString("reason") ?: "completed",
                    timestamp = fallbackTs,
                )
            }

            "autohand.turnStart" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.TurnStart(
                    turnId = obj.firstString("turnId", "turn_id"),
                    sessionId = obj.firstString("sessionId", "session_id"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.turnEnd" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                val rawReason = obj.optString("reason")
                val status = when {
                    rawReason == "stop_condition" -> "stopped"
                    rawReason != null -> rawReason
                    else -> obj.optString("status") ?: "completed"
                }
                AgentEvent.TurnEnd(
                    turnId = obj.firstString("turnId", "turn_id"),
                    status = status,
                    tokensUsed = obj.optLong("tokensUsed"),
                    tokensUsageStatus = obj.optString("tokensUsageStatus"),
                    durationMs = obj.optLong("durationMs"),
                    contextPercent = obj.optFiniteDouble("contextPercent"),
                    reason = rawReason,
                    timestamp = fallbackTs,
                )
            }

            "autohand.stepEnd" -> parseStepEnd(obj) ?: unknown(method, params, fallbackTs)

            "autohand.messageStart" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.MessageStart(
                    messageId = obj.firstString("messageId", "message_id"),
                    role = obj.optString("role") ?: "assistant",
                    timestamp = fallbackTs,
                )
            }

            "autohand.messageUpdate" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.MessageUpdate(
                    messageId = obj.firstString("messageId", "message_id"),
                    delta = obj.optString("delta") ?: "",
                    thought = obj.optString("thought"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.messageEnd" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.MessageEnd(
                    messageId = obj.firstString("messageId", "message_id"),
                    content = obj.optString("content") ?: "",
                    aborted = obj.optBoolean("aborted"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.toolStart" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.ToolStart(
                    toolName = obj.firstString("toolName", "tool_name", "tool"),
                    toolCallId = obj.firstString("toolCallId", "tool_call_id", "toolId", "tool_id"),
                    args = (obj["args"] as? JsonObject) ?: emptyMap(),
                    parentToolId = obj.firstString("parentToolId", "parent_tool_id"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.toolUpdate" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.ToolUpdate(
                    toolName = obj.firstString("toolName", "tool_name", "tool"),
                    toolCallId = obj.firstString("toolCallId", "tool_call_id", "toolId", "tool_id"),
                    output = obj.firstString("output", "delta") ?: "",
                    stream = obj.optString("stream"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.toolEnd" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                val hasError = obj.containsKey("error") && obj["error"] !is JsonNull
                AgentEvent.ToolEnd(
                    toolName = obj.firstString("toolName", "tool_name", "tool"),
                    toolCallId = obj.firstString("toolCallId", "tool_call_id", "toolId", "tool_id"),
                    success = obj.optBoolean("success") ?: !hasError,
                    output = obj.optString("output") ?: obj.optString("error"),
                    error = obj.optString("error"),
                    parentToolId = obj.firstString("parentToolId", "parent_tool_id"),
                    interrupted = obj.optBoolean("interrupted"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.permissionRequest" -> {
                val reqId = obj?.firstString("requestId", "request_id") ?: return unknown(method, params, fallbackTs)
                val ctxObj = obj["context"] as? JsonObject
                val context = ctxObj?.let {
                    PermissionRequestContext(
                        command = it.optString("command"),
                        path = it.optString("path"),
                        args = it.strictStringList("args"),
                    )
                }
                AgentEvent.PermissionRequest(
                    requestId = reqId,
                    tool = obj.firstString("tool", "toolName", "tool_name"),
                    description = obj.firstString("description", "message") ?: "",
                    context = context,
                    options = obj.strictStringList("options"),
                    timestamp = fallbackTs,
                )
            }

            "autohand.error" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.Error(
                    code = obj.optInt("code") ?: 0,
                    message = obj.optString("message") ?: "Unknown Autohand error",
                    recoverable = obj.optBoolean("recoverable") ?: false,
                    errorType = obj.firstString("errorType", "error_type"),
                    timestamp = fallbackTs,
                )
            }

            // Auto-mode
            "autohand.automode.iteration" -> parseAutoModeIteration(obj) ?: unknown(method, params, fallbackTs)
            "autohand.automode.complete" -> parseAutoModeComplete(obj) ?: unknown(method, params, fallbackTs)
            "autohand.automode.error" -> parseAutoModeError(obj) ?: unknown(method, params, fallbackTs)

            // Autoresearch
            "autohand.autoresearch.start" -> parseAutoresearchLifecycle("start", obj, fallbackTs) ?: unknown(method, params, fallbackTs)
            "autohand.autoresearch.status" -> parseAutoresearchLifecycle("status", obj, fallbackTs) ?: unknown(method, params, fallbackTs)
            "autohand.autoresearch.pause" -> parseAutoresearchLifecycle("pause", obj, fallbackTs) ?: unknown(method, params, fallbackTs)
            "autohand.autoresearch.event" -> {
                if (obj == null) return unknown(method, params, fallbackTs)
                AgentEvent.AutoresearchOperation(
                    operation = obj.optString("operation"),
                    phase = obj.optString("phase"),
                    attemptId = obj.firstString("attemptId", "attempt_id"),
                    success = obj.optBoolean("success") ?: false,
                    applied = obj.optBoolean("applied"),
                    error = obj.optString("error"),
                    timestamp = fallbackTs,
                )
            }

            // Hooks (original 16 + new 15 CLI-3 hooks)
            "autohand.hook.preTool" -> parseHookPreTool(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.postTool" -> parseHookPostTool(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.fileModified" -> parseHookFileModified(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.prePrompt" -> parseHookPrePrompt(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.postResponse" -> parseHookPostResponse(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.sessionError" -> parseHookSessionError(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.rateLimit" -> parseHookRateLimit(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.stop" -> parseHookStop(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.sessionStart" -> parseHookSessionStart(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.sessionEnd" -> parseHookSessionEnd(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.subagentStop" -> parseHookSubagentStop(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.subagentStart" -> parseHookSubagentActivity(obj, ::makeSubagentStart) ?: unknown(method, params, fallbackTs)
            "autohand.hook.subagentProgress" -> parseHookSubagentActivity(obj, ::makeSubagentProgress) ?: unknown(method, params, fallbackTs)
            "autohand.hook.subagentMessage" -> parseHookSubagentActivity(obj, ::makeSubagentMessage) ?: unknown(method, params, fallbackTs)
            "autohand.hook.subagentCancelRequested" -> parseHookSubagentActivity(obj, ::makeSubagentCancel) ?: unknown(method, params, fallbackTs)
            "autohand.hook.programStatus" -> parseHookProgramStatus(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.computerUseStart" -> parseHookComputerUse(obj, ::makeComputerUseStart) ?: unknown(method, params, fallbackTs)
            "autohand.hook.computerUseProgress" -> parseHookComputerUse(obj, ::makeComputerUseProgress) ?: unknown(method, params, fallbackTs)
            "autohand.hook.computerUseError" -> parseHookComputerUse(obj, ::makeComputerUseError) ?: unknown(method, params, fallbackTs)
            "autohand.hook.computerUseStop" -> parseHookComputerUse(obj, ::makeComputerUseStop) ?: unknown(method, params, fallbackTs)
            "autohand.hook.reviewStart" -> parseHookReview(obj, "review:start", AgentEvent::HookReviewStart) ?: unknown(method, params, fallbackTs)
            "autohand.hook.reviewEnd" -> parseHookReview(obj, "review:end", AgentEvent::HookReviewEnd) ?: unknown(method, params, fallbackTs)
            "autohand.hook.reviewPaused" -> parseHookReview(obj, "review:paused", AgentEvent::HookReviewPaused) ?: unknown(method, params, fallbackTs)
            "autohand.hook.reviewFailed" -> parseHookReview(obj, "review:failed", AgentEvent::HookReviewFailed) ?: unknown(method, params, fallbackTs)
            "autohand.hook.reviewCompleted" -> parseHookReview(obj, "review:completed", AgentEvent::HookReviewCompleted) ?: unknown(method, params, fallbackTs)
            "autohand.hook.permissionRequest" -> parseHookPermissionRequest(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.notification" -> parseHookNotification(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.contextCompacted" -> parseHookContextCompacted(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.contextOverflow" -> parseHookContextOverflow(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.contextWarning" -> parseHookContextWarning(obj) ?: unknown(method, params, fallbackTs)
            "autohand.hook.contextCritical" -> parseHookContextCritical(obj) ?: unknown(method, params, fallbackTs)

            // MCP & Learn
            "autohand.mcp.invokeRequest" -> parseMcpInvokeRequest(obj) ?: unknown(method, params, fallbackTs)
            "autohand.mcp.toolsChanged" -> parseMcpToolsChanged(obj) ?: unknown(method, params, fallbackTs)
            "autohand.learn.progress" -> parseLearnProgress(obj) ?: unknown(method, params, fallbackTs)

            // CLI-3 Top-Level Runtime Notifications
            "autohand.updateAvailable" -> parseUpdateAvailable(obj, fallbackTs) ?: unknown(method, params, fallbackTs)
            "autohand.swarmUpdate" -> parseSwarmUpdate(obj) ?: unknown(method, params, fallbackTs)
            "autohand.dreamUpdate" -> parseDreamUpdate(obj) ?: unknown(method, params, fallbackTs)
            "autohand.schedule.triggered" -> parseScheduleTriggered(obj) ?: unknown(method, params, fallbackTs)
            "autohand.skillAttachment" -> parseSkillAttachment(obj) ?: unknown(method, params, fallbackTs)
            "autohand.peerUpdate" -> parsePeerOrResourceUpdate(obj, isResource = false) ?: unknown(method, params, fallbackTs)
            "autohand.resourceUpdate" -> parsePeerOrResourceUpdate(obj, isResource = true) ?: unknown(method, params, fallbackTs)
            "autohand.ping" -> AgentEvent.Ping(timestamp = fallbackTs)

            else -> unknown(method, params, fallbackTs)
        }
    }

    private fun unknown(method: String, params: JsonElement, timestamp: String): AgentEvent.UnknownNotification =
        AgentEvent.UnknownNotification(method = method, params = params, timestamp = timestamp)

    private fun parseStepEnd(obj: JsonObject?): AgentEvent.StepEnd? {
        if (obj == null) return null
        val stepId = obj.strictString("stepId") ?: return null
        val timestamp = obj.strictString("timestamp") ?: return null
        val stepObj = obj["step"] as? JsonObject ?: return null
        val stepNumber = stepObj.strictInt("stepNumber")?.takeIf { it >= 1 } ?: return null
        if (!stepObj.absentOrString("thought")) return null
        val thought = stepObj.strictString("thought")

        val callsArr = stepObj["toolCalls"] as? JsonArray ?: return null
        val resultsArr = stepObj["toolResults"] as? JsonArray ?: return null

        val calls = ArrayList<AgentStepToolCall>(callsArr.size)
        for (item in callsArr) {
            val c = item as? JsonObject ?: return null
            val tool = c.strictString("tool") ?: return null
            val args = c["args"] as? JsonObject ?: return null
            if (!c.absentOrString("id")) return null
            calls.add(AgentStepToolCall(id = c.strictString("id"), tool = tool, args = args))
        }

        val results = ArrayList<AgentStepToolResult>(resultsArr.size)
        for (item in resultsArr) {
            val r = item as? JsonObject ?: return null
            val tool = r.strictString("tool") ?: return null
            val success = r.strictBoolean("success") ?: return null
            if (!r.absentOrString("output") || !r.absentOrString("error")) return null
            results.add(
                AgentStepToolResult(
                    tool = tool,
                    success = success,
                    output = r.strictString("output"),
                    error = r.strictString("error"),
                ),
            )
        }

        return AgentEvent.StepEnd(
            stepId = stepId,
            step = AgentStep(
                stepNumber = stepNumber,
                thought = thought,
                toolCalls = calls,
                toolResults = results,
            ),
            timestamp = timestamp,
        )
    }

    private fun parseAutoModeIteration(obj: JsonObject?): AgentEvent.AutoModeIteration? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val sessionId = obj.strictString("sessionId") ?: return null
        val iteration = obj.strictInt("iteration") ?: return null
        val actions = obj.strictStringList("actions") ?: return null
        if (!obj.optionalLong("tokensUsed")) return null
        return AgentEvent.AutoModeIteration(
            sessionId = sessionId,
            iteration = iteration,
            actions = actions,
            tokensUsed = obj.strictLong("tokensUsed"),
            timestamp = ts,
        )
    }

    private fun parseAutoModeComplete(obj: JsonObject?): AgentEvent.AutoModeComplete? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val sessionId = obj.strictString("sessionId") ?: return null
        val iterations = obj.strictInt("iterations") ?: return null
        val filesCreated = obj.strictInt("filesCreated") ?: return null
        val filesModified = obj.strictInt("filesModified") ?: return null
        return AgentEvent.AutoModeComplete(
            sessionId = sessionId,
            iterations = iterations,
            filesCreated = filesCreated,
            filesModified = filesModified,
            timestamp = ts,
        )
    }

    private fun parseAutoModeError(obj: JsonObject?): AgentEvent.AutoModeError? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val sessionId = obj.strictString("sessionId") ?: return null
        val error = obj.strictString("error") ?: return null
        return AgentEvent.AutoModeError(sessionId = sessionId, error = error, timestamp = ts)
    }

    private fun parseAutoresearchLifecycle(phase: String, obj: JsonObject?, fallbackTs: String): AgentEvent.AutoresearchLifecycle? {
        if (obj == null) return null
        return AgentEvent.AutoresearchLifecycle(
            phase = phase,
            active = obj.optBoolean("active") ?: false,
            goal = obj.optString("goal"),
            iteration = obj.optInt("iteration"),
            maxIterations = obj.optInt("maxIterations"),
            runsLogged = obj.optInt("runsLogged") ?: 0,
            statusText = obj.firstString("statusText", "status_text") ?: "",
            subcommand = obj.optString("subcommand"),
            message = obj.optString("message"),
            timestamp = fallbackTs,
        )
    }

    private fun parseHookPreTool(obj: JsonObject?): AgentEvent.HookPreTool? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val toolId = obj.strictString("toolId") ?: return null
        val toolName = obj.strictString("toolName") ?: return null
        val args = obj["args"] as? JsonObject ?: return null
        return AgentEvent.HookPreTool(toolId = toolId, toolName = toolName, args = args, timestamp = ts)
    }

    private fun parseHookPostTool(obj: JsonObject?): AgentEvent.HookPostTool? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val toolId = obj.strictString("toolId") ?: return null
        val toolName = obj.strictString("toolName") ?: return null
        val success = obj.strictBoolean("success") ?: return null
        val duration = obj.strictFiniteDouble("duration") ?: return null
        if (!obj.optionalString("output")) return null
        return AgentEvent.HookPostTool(
            toolId = toolId,
            toolName = toolName,
            success = success,
            duration = duration,
            output = obj.strictString("output"),
            timestamp = ts,
        )
    }

    private fun parseHookFileModified(obj: JsonObject?): AgentEvent.FileModified? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val filePath = obj.strictString("filePath") ?: return null
        val changeType = FileChangeType.fromCliValue(obj.strictString("changeType")) ?: return null
        val toolId = obj.strictString("toolId") ?: return null
        return AgentEvent.FileModified(
            filePath = filePath,
            changeType = changeType,
            toolId = toolId,
            timestamp = ts,
        )
    }

    private fun parseHookPrePrompt(obj: JsonObject?): AgentEvent.HookPrePrompt? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val instruction = obj.strictString("instruction") ?: return null
        val mentionedFiles = obj.strictStringList("mentionedFiles") ?: return null
        return AgentEvent.HookPrePrompt(instruction = instruction, mentionedFiles = mentionedFiles, timestamp = ts)
    }

    private fun parseHookPostResponse(obj: JsonObject?): AgentEvent.HookPostResponse? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val tokensUsed = obj.strictLong("tokensUsed") ?: return null
        val toolCallsCount = obj.strictInt("toolCallsCount") ?: return null
        val duration = obj.strictFiniteDouble("duration") ?: return null
        val status = parseOptionalTokenUsageStatus(obj) ?: return null
        return AgentEvent.HookPostResponse(
            tokensUsed = tokensUsed,
            tokensUsageStatus = status.value,
            toolCallsCount = toolCallsCount,
            duration = duration,
            timestamp = ts,
        )
    }

    private fun parseHookSessionError(obj: JsonObject?): AgentEvent.HookSessionError? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val error = obj.strictString("error") ?: return null
        if (!obj.optionalString("code") || !obj.optionalObject("context")) return null
        return AgentEvent.HookSessionError(
            error = error,
            code = obj.strictString("code"),
            context = obj["context"] as? JsonObject,
            timestamp = ts,
        )
    }

    private fun parseHookRateLimit(obj: JsonObject?): AgentEvent.HookRateLimit? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val error = obj.strictString("error") ?: return null
        if (!obj.optionalString("code") ||
            !obj.optionalLong("retryAfterMs") ||
            !obj.optionalInt("httpStatus") ||
            !obj.optionalString("model") ||
            !obj.optionalString("provider")
        ) {
            return null
        }
        return AgentEvent.HookRateLimit(
            error = error,
            code = obj.strictString("code"),
            retryAfterMs = obj.strictLong("retryAfterMs"),
            httpStatus = obj.strictInt("httpStatus"),
            model = obj.strictString("model"),
            provider = obj.strictString("provider"),
            timestamp = ts,
        )
    }

    private fun parseHookStop(obj: JsonObject?): AgentEvent.HookStop? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val tokensUsed = obj.strictLong("tokensUsed") ?: return null
        val toolCallsCount = obj.strictInt("toolCallsCount") ?: return null
        val duration = obj.strictFiniteDouble("duration") ?: return null
        val status = parseOptionalTokenUsageStatus(obj) ?: return null
        val outcome = if (obj.containsKey("outcome") && obj["outcome"] !is JsonNull) {
            TurnOutcome.fromCliValue(obj.strictString("outcome")) ?: return null
        } else {
            null
        }
        return AgentEvent.HookStop(
            tokensUsed = tokensUsed,
            tokensUsageStatus = status.value,
            toolCallsCount = toolCallsCount,
            duration = duration,
            outcome = outcome,
            timestamp = ts,
        )
    }

    private fun parseHookSessionStart(obj: JsonObject?): AgentEvent.HookSessionStart? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val sessionType = HookSessionType.fromCliValue(obj.strictString("sessionType")) ?: return null
        return AgentEvent.HookSessionStart(sessionType = sessionType, timestamp = ts)
    }

    private fun parseHookSessionEnd(obj: JsonObject?): AgentEvent.HookSessionEnd? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val reason = HookSessionEndReason.fromCliValue(obj.strictString("reason")) ?: return null
        val duration = obj.strictFiniteDouble("duration") ?: return null
        return AgentEvent.HookSessionEnd(reason = reason, duration = duration, timestamp = ts)
    }

    private fun parseHookSubagentStop(obj: JsonObject?): AgentEvent.HookSubagentStop? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val subagentId = obj.strictString("subagentId") ?: return null
        val subagentName = obj.strictString("subagentName") ?: return null
        val subagentType = obj.strictString("subagentType") ?: return null
        val success = obj.strictBoolean("success") ?: return null
        val duration = obj.strictFiniteDouble("duration") ?: return null
        if (!obj.optionalString("error") || !obj.optionalString("status")) return null
        val reason = if (obj.containsKey("reason") && obj["reason"] !is JsonNull) {
            obj.strictString("reason")?.takeIf { it == "iteration_limit" } ?: return null
        } else {
            null
        }
        return AgentEvent.HookSubagentStop(
            subagentId = subagentId,
            subagentName = subagentName,
            subagentType = subagentType,
            success = success,
            duration = duration,
            error = obj.strictString("error"),
            status = obj.strictString("status"),
            reason = reason,
            timestamp = ts,
        )
    }

    private fun <T : AgentEvent> parseHookSubagentActivity(
        obj: JsonObject?,
        factory: (String, String, String, String?, String?, String?, String?, String?, String?, String) -> T,
    ): T? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val subagentId = obj.strictString("subagentId") ?: return null
        val subagentName = obj.strictString("subagentName") ?: return null
        val subagentType = obj.strictString("subagentType") ?: return null
        if (!obj.optionalString("parentId") ||
            !obj.optionalString("source") ||
            !obj.optionalString("status") ||
            !obj.optionalString("workspace") ||
            !obj.optionalString("activity") ||
            !obj.optionalString("message")
        ) {
            return null
        }
        return factory(
            subagentId,
            subagentName,
            subagentType,
            obj.strictString("parentId"),
            obj.strictString("source"),
            obj.strictString("status"),
            obj.strictString("workspace"),
            obj.strictString("activity"),
            obj.strictString("message"),
            ts,
        )
    }

    private fun parseHookProgramStatus(obj: JsonObject?): AgentEvent.HookProgramStatus? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val state = ProgramStatusState.fromCliValue(obj.strictString("state")) ?: return null
        if (!obj.optionalString("id") ||
            !obj.optionalString("app") ||
            !obj.optionalString("title") ||
            !obj.optionalString("message") ||
            !obj.optionalFiniteDouble("progress")
        ) {
            return null
        }
        val kind = if (obj.containsKey("kind") && obj["kind"] !is JsonNull) {
            ProgramStatusKind.fromCliValue(obj.strictString("kind")) ?: return null
        } else {
            null
        }
        return AgentEvent.HookProgramStatus(
            state = state,
            id = obj.strictString("id"),
            app = obj.strictString("app"),
            title = obj.strictString("title"),
            message = obj.strictString("message"),
            progress = obj.strictFiniteDouble("progress"),
            kind = kind,
            timestamp = ts,
        )
    }

    private fun <T : AgentEvent> parseHookComputerUse(
        obj: JsonObject?,
        factory: (String, ComputerUseStatus?, String?, String?, String?, Boolean?, String?, Double?, Int?, String) -> T,
    ): T? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val runId = obj.strictString("runId") ?: return null
        val status = if (obj.containsKey("status") && obj["status"] !is JsonNull) {
            ComputerUseStatus.fromCliValue(obj.strictString("status")) ?: return null
        } else {
            null
        }
        if (!obj.optionalString("action") ||
            !obj.optionalString("tool") ||
            !obj.optionalString("toolCallId") ||
            !obj.optionalBoolean("success") ||
            !obj.optionalString("error") ||
            !obj.optionalFiniteDouble("duration") ||
            !obj.optionalInt("toolCallsCount")
        ) {
            return null
        }
        return factory(
            runId,
            status,
            obj.strictString("action"),
            obj.strictString("tool"),
            obj.strictString("toolCallId"),
            obj.strictBoolean("success"),
            obj.strictString("error"),
            obj.strictFiniteDouble("duration"),
            obj.strictInt("toolCallsCount"),
            ts,
        )
    }

    private fun <T : AgentEvent> parseHookReview(
        obj: JsonObject?,
        expectedEvent: String,
        factory: (String, String?, String?, String?, String?, String?, String?, String?, String?, String?, String?, Double?, Boolean?, String?, String) -> T,
    ): T? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val event = obj.strictString("event") ?: return null
        if (event != expectedEvent) return null
        if (!obj.optionalString("sessionId") ||
            !obj.optionalString("kind") ||
            !obj.optionalString("audience") ||
            !obj.optionalString("format") ||
            !obj.optionalString("surface") ||
            !obj.optionalString("status") ||
            !obj.optionalString("target") ||
            !obj.optionalString("base") ||
            !obj.optionalString("head") ||
            !obj.optionalString("focus") ||
            !obj.optionalFiniteDouble("duration") ||
            !obj.optionalBoolean("success") ||
            !obj.optionalString("error")
        ) {
            return null
        }
        return factory(
            event,
            obj.strictString("sessionId"),
            obj.strictString("kind"),
            obj.strictString("audience"),
            obj.strictString("format"),
            obj.strictString("surface"),
            obj.strictString("status"),
            obj.strictString("target"),
            obj.strictString("base"),
            obj.strictString("head"),
            obj.strictString("focus"),
            obj.strictFiniteDouble("duration"),
            obj.strictBoolean("success"),
            obj.strictString("error"),
            ts,
        )
    }

    private fun parseHookPermissionRequest(obj: JsonObject?): AgentEvent.HookPermissionRequest? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val tool = obj.strictString("tool") ?: return null
        if (!obj.optionalString("path") || !obj.optionalString("command") || !obj.optionalObject("args")) return null
        return AgentEvent.HookPermissionRequest(
            tool = tool,
            path = obj.strictString("path"),
            command = obj.strictString("command"),
            args = obj["contextArgs"] as? JsonObject ?: obj["args"] as? JsonObject,
            timestamp = ts,
        )
    }

    private fun parseHookNotification(obj: JsonObject?): AgentEvent.HookNotification? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val notificationType = obj.strictString("notificationType") ?: return null
        val message = obj.strictString("message") ?: return null
        return AgentEvent.HookNotification(notificationType = notificationType, message = message, timestamp = ts)
    }

    private fun parseHookContextCompacted(obj: JsonObject?): AgentEvent.HookContextCompacted? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val croppedCount = obj.strictNonNegativeLong("croppedCount") ?: return null
        if (!obj.optionalString("summary")) return null
        val usagePercent = obj.strictNonNegativeFiniteDouble("usagePercent") ?: return null
        val reason = obj.strictString("reason") ?: return null
        return AgentEvent.HookContextCompacted(
            croppedCount = croppedCount,
            summary = obj.strictString("summary"),
            usagePercent = usagePercent,
            reason = reason,
            timestamp = ts,
        )
    }

    private fun parseHookContextOverflow(obj: JsonObject?): AgentEvent.HookContextOverflow? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val tokensBefore = obj.strictNonNegativeLong("tokensBefore") ?: return null
        val tokensAfter = obj.strictNonNegativeLong("tokensAfter") ?: return null
        val croppedCount = obj.strictNonNegativeLong("croppedCount") ?: return null
        val usagePercent = obj.strictNonNegativeFiniteDouble("usagePercent") ?: return null
        return AgentEvent.HookContextOverflow(
            tokensBefore = tokensBefore,
            tokensAfter = tokensAfter,
            croppedCount = croppedCount,
            usagePercent = usagePercent,
            timestamp = ts,
        )
    }

    private fun parseHookContextWarning(obj: JsonObject?): AgentEvent.HookContextWarning? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val usagePercent = obj.strictNonNegativeFiniteDouble("usagePercent") ?: return null
        val remainingTokens = obj.strictNonNegativeLong("remainingTokens") ?: return null
        return AgentEvent.HookContextWarning(usagePercent = usagePercent, remainingTokens = remainingTokens, timestamp = ts)
    }

    private fun parseHookContextCritical(obj: JsonObject?): AgentEvent.HookContextCritical? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val usagePercent = obj.strictNonNegativeFiniteDouble("usagePercent") ?: return null
        val remainingTokens = obj.strictNonNegativeLong("remainingTokens") ?: return null
        return AgentEvent.HookContextCritical(usagePercent = usagePercent, remainingTokens = remainingTokens, timestamp = ts)
    }

    private fun parseMcpInvokeRequest(obj: JsonObject?): AgentEvent.McpInvokeRequest? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val requestId = obj.strictString("requestId") ?: return null
        val toolName = obj.strictString("toolName") ?: return null
        val args = obj["args"] as? JsonObject ?: return null
        return AgentEvent.McpInvokeRequest(requestId = requestId, toolName = toolName, args = args, timestamp = ts)
    }

    private fun parseMcpToolsChanged(obj: JsonObject?): AgentEvent.McpToolsChanged? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val arr = obj["tools"] as? JsonArray ?: return null
        val tools = ArrayList<McpDiscovery.ToolSummary>(arr.size)
        for (item in arr) {
            val t = item as? JsonObject ?: return null
            val name = t.strictString("name") ?: return null
            val description = t.strictString("description") ?: return null
            val serverName = t.strictString("serverName") ?: return null
            tools.add(McpDiscovery.ToolSummary(name = name, description = description, serverName = serverName))
        }
        return AgentEvent.McpToolsChanged(tools = tools, timestamp = ts)
    }

    private fun parseLearnProgress(obj: JsonObject?): AgentEvent.LearnProgress? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val status = LearnProgressStatus.fromCliValue(obj.strictString("status")) ?: return null
        return AgentEvent.LearnProgress(status = status, timestamp = ts)
    }

    private fun parseUpdateAvailable(obj: JsonObject?, fallbackTs: String): AgentEvent.UpdateAvailable? {
        if (obj == null) return null
        val currentVersion = obj.strictString("currentVersion") ?: return null
        val latestVersion = obj.strictString("latestVersion") ?: return null
        val channel = obj.strictString("channel") ?: return null
        val updateCommand = obj.strictString("updateCommand") ?: return null
        if (!obj.optionalString("releaseUrl")) return null
        return AgentEvent.UpdateAvailable(
            currentVersion = currentVersion,
            latestVersion = latestVersion,
            channel = channel,
            releaseUrl = obj.strictString("releaseUrl"),
            updateCommand = updateCommand,
            timestamp = fallbackTs,
        )
    }

    private fun parseSwarmUpdate(obj: JsonObject?): AgentEvent.SwarmUpdate? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val snapElem = obj["snapshot"] as? JsonObject ?: return null
        val snapshot = runCatching {
            AutohandAgentSdk.JsonCodec.decodeFromJsonElement(Swarm.Snapshot.serializer(), snapElem)
        }.getOrNull() ?: return null
        return AgentEvent.SwarmUpdate(snapshot = snapshot, timestamp = ts)
    }

    private fun parseDreamUpdate(obj: JsonObject?): AgentEvent.DreamUpdate? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val snapElem = obj["snapshot"] as? JsonObject ?: return null
        val snapshot = runCatching {
            AutohandAgentSdk.JsonCodec.decodeFromJsonElement(Dream.Snapshot.serializer(), snapElem)
        }.getOrNull() ?: return null
        return AgentEvent.DreamUpdate(snapshot = snapshot, timestamp = ts)
    }

    private fun parseScheduleTriggered(obj: JsonObject?): AgentEvent.ScheduleTriggered? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        if (!obj.optionalString("prompt") || !obj.optionalString("scheduleId")) return null
        return AgentEvent.ScheduleTriggered(
            prompt = obj.strictString("prompt"),
            scheduleId = obj.strictString("scheduleId"),
            timestamp = ts,
        )
    }

    private fun parseSkillAttachment(obj: JsonObject?): AgentEvent.SkillAttachment? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val receipt = obj["receipt"]?.takeIf { it !is JsonNull } ?: return null
        return AgentEvent.SkillAttachment(receipt = receipt, timestamp = ts)
    }

    private fun parsePeerOrResourceUpdate(obj: JsonObject?, isResource: Boolean): AgentEvent? {
        if (obj == null) return null
        val ts = obj.strictString("timestamp") ?: return null
        val ev = obj["event"] as? JsonObject ?: return null
        return if (isResource) {
            AgentEvent.ResourceUpdate(event = ev, timestamp = ts)
        } else {
            AgentEvent.PeerUpdate(event = ev, timestamp = ts)
        }
    }

    private data class OptionalStatus(val value: TokenUsageStatus?)

    private fun parseOptionalTokenUsageStatus(obj: JsonObject): OptionalStatus? {
        val raw = obj["tokensUsageStatus"] ?: return OptionalStatus(null)
        if (raw is JsonNull) return OptionalStatus(null)
        val prim = raw as? JsonPrimitive ?: return null
        if (!prim.isString) return null
        val parsed = TokenUsageStatus.fromCliValue(prim.content) ?: return null
        return OptionalStatus(parsed)
    }

    private fun makeSubagentStart(
        id: String, name: String, type: String, parent: String?, source: String?, status: String?, ws: String?, act: String?, msg: String?, ts: String,
    ) = AgentEvent.HookSubagentStart(id, name, type, parent, source, status, ws, act, msg, ts)

    private fun makeSubagentProgress(
        id: String, name: String, type: String, parent: String?, source: String?, status: String?, ws: String?, act: String?, msg: String?, ts: String,
    ) = AgentEvent.HookSubagentProgress(id, name, type, parent, source, status, ws, act, msg, ts)

    private fun makeSubagentMessage(
        id: String, name: String, type: String, parent: String?, source: String?, status: String?, ws: String?, act: String?, msg: String?, ts: String,
    ) = AgentEvent.HookSubagentMessage(id, name, type, parent, source, status, ws, act, msg, ts)

    private fun makeSubagentCancel(
        id: String, name: String, type: String, parent: String?, source: String?, status: String?, ws: String?, act: String?, msg: String?, ts: String,
    ) = AgentEvent.HookSubagentCancelRequested(id, name, type, parent, source, status, ws, act, msg, ts)

    private fun makeComputerUseStart(
        runId: String, status: ComputerUseStatus?, action: String?, tool: String?, callId: String?, ok: Boolean?, err: String?, dur: Double?, cnt: Int?, ts: String,
    ) = AgentEvent.HookComputerUseStart(runId, status, action, tool, callId, ok, err, dur, cnt, ts)

    private fun makeComputerUseProgress(
        runId: String, status: ComputerUseStatus?, action: String?, tool: String?, callId: String?, ok: Boolean?, err: String?, dur: Double?, cnt: Int?, ts: String,
    ) = AgentEvent.HookComputerUseProgress(runId, status, action, tool, callId, ok, err, dur, cnt, ts)

    private fun makeComputerUseError(
        runId: String, status: ComputerUseStatus?, action: String?, tool: String?, callId: String?, ok: Boolean?, err: String?, dur: Double?, cnt: Int?, ts: String,
    ) = AgentEvent.HookComputerUseError(runId, status, action, tool, callId, ok, err, dur, cnt, ts)

    private fun makeComputerUseStop(
        runId: String, status: ComputerUseStatus?, action: String?, tool: String?, callId: String?, ok: Boolean?, err: String?, dur: Double?, cnt: Int?, ts: String,
    ) = AgentEvent.HookComputerUseStop(runId, status, action, tool, callId, ok, err, dur, cnt, ts)
}

private fun JsonObject.strictString(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return if (prim.isString) prim.content else null
}

private fun JsonObject.optString(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (this[key] is JsonNull) return null
    return if (prim.isString) prim.content else prim.toString()
}

private fun JsonObject.firstString(vararg keys: String): String? {
    for (key in keys) {
        val v = this[key]
        if (v != null && v !is JsonNull && v is JsonPrimitive) {
            return if (v.isString) v.content else v.toString()
        }
    }
    return null
}

private fun JsonObject.strictBoolean(key: String): Boolean? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString) return null
    return prim.booleanOrNull
}

private fun JsonObject.optBoolean(key: String): Boolean? = strictBoolean(key)

private fun JsonObject.strictInt(key: String): Int? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    val content = prim.content
    if (content.contains('.') || content.contains('e', ignoreCase = true)) return null
    return prim.intOrNull
}

private fun JsonObject.optInt(key: String): Int? = strictInt(key)

private fun JsonObject.strictLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    val content = prim.content
    if (content.contains('.') || content.contains('e', ignoreCase = true)) return null
    return prim.longOrNull
}

private fun JsonObject.optLong(key: String): Long? = strictLong(key)

private fun JsonObject.strictNonNegativeLong(key: String): Long? =
    strictLong(key)?.takeIf { it >= 0L }

private fun JsonObject.strictFiniteDouble(key: String): Double? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    return prim.doubleOrNull?.takeIf { it.isFinite() }
}

private fun JsonObject.optFiniteDouble(key: String): Double? = strictFiniteDouble(key)

private fun JsonObject.strictNonNegativeFiniteDouble(key: String): Double? =
    strictFiniteDouble(key)?.takeIf { it >= 0.0 }

private fun JsonObject.strictStringList(key: String): List<String>? {
    val arr = this[key] as? JsonArray ?: return null
    val list = ArrayList<String>(arr.size)
    for (item in arr) {
        val prim = item as? JsonPrimitive ?: return null
        if (!prim.isString) return null
        list.add(prim.content)
    }
    return list
}

private fun JsonObject.absentOrString(key: String): Boolean =
    !containsKey(key) || strictString(key) != null

private fun JsonObject.optionalString(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || (v is JsonPrimitive && v.isString)
}

private fun JsonObject.optionalBoolean(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || strictBoolean(key) != null
}

private fun JsonObject.optionalInt(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || strictInt(key) != null
}

private fun JsonObject.optionalLong(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || strictLong(key) != null
}

private fun JsonObject.optionalFiniteDouble(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || strictFiniteDouble(key) != null
}

private fun JsonObject.optionalObject(key: String): Boolean {
    val v = this[key] ?: return true
    return v is JsonNull || v is JsonObject
}
