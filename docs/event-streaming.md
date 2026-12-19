# Event Streaming & Hook Notifications

All streaming notifications from CLI-3 are modeled in the exhaustive sealed `AgentEvent` hierarchy (`ai.autohand.sdk.types.AgentEvent`).

## Core Lifecycle Events

- `AgentEvent.AgentStart` (`sessionId`, `model`, `workspace`, `contextPercent`)
- `AgentEvent.TurnStart` / `AgentEvent.TurnEnd` (`tokensUsed`, `tokensUsageStatus`, `durationMs`, `contextPercent`, `reason`)
- `AgentEvent.StepEnd` (`stepId`, `step: AgentStep`)
- `AgentEvent.MessageStart` / `AgentEvent.MessageUpdate` (`delta`, `thought`) / `AgentEvent.MessageEnd` (`content`, `aborted`)
- `AgentEvent.ToolStart` (`parentToolId`) / `AgentEvent.ToolUpdate` / `AgentEvent.ToolEnd` (`parentToolId`, `interrupted`)
- `AgentEvent.PermissionRequest`
- `AgentEvent.FileModified`
- `AgentEvent.Error` (`code`, `message`, `recoverable`, `errorType`)

## CLI-3 Top-Level Notifications

- `AgentEvent.UpdateAvailable`
- `AgentEvent.SwarmUpdate`
- `AgentEvent.DreamUpdate`
- `AgentEvent.ScheduleTriggered`
- `AgentEvent.SkillAttachment`
- `AgentEvent.PeerUpdate`
- `AgentEvent.ResourceUpdate`
- `AgentEvent.Ping`

## Typed Hook Notifications (31 Variants)

All `autohand.hook.*` notifications are validated at the transport trust boundary:
- Tool & Prompt: `HookPreTool`, `HookPostTool`, `FileModified`, `HookPrePrompt`, `HookPostResponse`, `HookStop` (`outcome: TurnOutcome?`)
- Session & Rate Limits: `HookSessionStart`, `HookSessionEnd`, `HookSessionError`, `HookRateLimit`, `HookNotification`, `HookPermissionRequest`, `HookProgramStatus`
- Context Pressure: `HookContextCompacted`, `HookContextOverflow`, `HookContextWarning`, `HookContextCritical`
- Subagents: `HookSubagentStart`, `HookSubagentProgress`, `HookSubagentMessage`, `HookSubagentCancelRequested`, `HookSubagentStop` (`status`, `reason`)
- Computer Use: `HookComputerUseStart`, `HookComputerUseProgress`, `HookComputerUseError`, `HookComputerUseStop`
- Code Review: `HookReviewStart`, `HookReviewEnd`, `HookReviewPaused`, `HookReviewFailed`, `HookReviewCompleted`

Unknown future notifications and malformed hook payloads degrade safely to `AgentEvent.UnknownNotification(method, params, timestamp)` without interrupting the reader coroutine.
