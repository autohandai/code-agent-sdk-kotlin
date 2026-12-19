package ai.autohand.sdk

import ai.autohand.sdk.annotations.AnnotatedAgentFactory
import ai.autohand.sdk.annotations.AutohandAgent
import ai.autohand.sdk.annotations.EnableTools
import ai.autohand.sdk.annotations.Permission
import ai.autohand.sdk.annotations.PlanMode
import ai.autohand.sdk.annotations.Skills
import ai.autohand.sdk.annotations.SystemPrompt
import ai.autohand.sdk.sdk.RunStatus
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.AutoMode
import ai.autohand.sdk.types.Autoresearch
import ai.autohand.sdk.types.BrowserCapabilities
import ai.autohand.sdk.types.BrowserHandoff
import ai.autohand.sdk.types.BuiltInProvider
import ai.autohand.sdk.types.CommunitySkills
import ai.autohand.sdk.types.DecisionScope
import ai.autohand.sdk.types.Dream
import ai.autohand.sdk.types.Goals
import ai.autohand.sdk.types.HookDefinition
import ai.autohand.sdk.types.HookEvent
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.PermissionResponseParams
import ai.autohand.sdk.types.SessionDetails
import ai.autohand.sdk.types.Swarm
import ai.autohand.sdk.types.Tool
import ai.autohand.sdk.types.TurnOutcome
import ai.autohand.sdk.types.hasToolCall
import ai.autohand.sdk.types.isStepCount
import ai.autohand.sdk.types.promptParams
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class AutohandSdkIntegrationTest {

    @TempDir
    lateinit var tempDir: Path

    @Serializable
    data class RiskItem(val title: String, val severity: String)

    @Serializable
    data class ReleaseAssessment(val summary: String, val risks: List<RiskItem>)

    @AutohandAgent(model = "fantail", instructions = "Review Kotlin concurrency.")
    @SystemPrompt("Enforce explicitApi().", mode = SystemPrompt.Mode.APPEND)
    @Permission("interactive")
    @PlanMode(enabled = true)
    @Skills("kotlin", "coroutines")
    @EnableTools(Tool.READ_FILE, Tool.SEARCH)
    class SampleAnnotatedReviewer

    @Test
    fun `streams full CLI-3 notifications, hooks, swarm and dream updates, and preserves malformed unknown payloads`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        AutohandSDK {
            cwd = tempDir.toString()
            cliPath = cli.toString()
            provider = BuiltInProvider.AUTOHANDAI
        }.use { sdk ->
            sdk.start()
            val events = sdk.streamPrompt("Hello Kotlin").toList()

            val messageText = events.filterIsInstance<AgentEvent.MessageUpdate>().joinToString("") { it.delta }
            assertEquals("hello from kotlin", messageText)

            val agentStart = events.filterIsInstance<AgentEvent.AgentStart>().single()
            assertEquals(8.5, agentStart.contextPercent)

            assertTrue(events.any { it is AgentEvent.Ping })
            assertTrue(events.any { it is AgentEvent.UpdateAvailable })
            assertTrue(events.any { it is AgentEvent.SwarmUpdate })
            assertTrue(events.any { it is AgentEvent.DreamUpdate })
            assertTrue(events.any { it is AgentEvent.ScheduleTriggered })
            assertTrue(events.any { it is AgentEvent.SkillAttachment })
            assertTrue(events.any { it is AgentEvent.PeerUpdate })
            assertTrue(events.any { it is AgentEvent.ResourceUpdate })

            val rateLimit = events.filterIsInstance<AgentEvent.HookRateLimit>().single()
            assertEquals(429, rateLimit.httpStatus)
            assertEquals(1500L, rateLimit.retryAfterMs)

            val progStatus = events.filterIsInstance<AgentEvent.HookProgramStatus>().single()
            assertEquals("Compiling Kotlin", progStatus.title)

            assertTrue(events.any { it is AgentEvent.HookSubagentStart })
            val subStop = events.filterIsInstance<AgentEvent.HookSubagentStop>().single()
            assertEquals("iteration_limit", subStop.reason)

            assertTrue(events.any { it is AgentEvent.HookComputerUseStart })
            assertTrue(events.any { it is AgentEvent.HookReviewCompleted })

            val hookStop = events.filterIsInstance<AgentEvent.HookStop>().single()
            assertEquals(TurnOutcome.COMPLETED, hookStop.outcome)

            val toolStart = events.filterIsInstance<AgentEvent.ToolStart>().single()
            assertEquals("script-1", toolStart.parentToolId)
            val toolEnd = events.filterIsInstance<AgentEvent.ToolEnd>().single()
            assertEquals("script-1", toolEnd.parentToolId)
            assertEquals(false, toolEnd.interrupted)

            // Malformed hook.preTool degraded safely to UnknownNotification
            val unknowns = events.filterIsInstance<AgentEvent.UnknownNotification>()
            assertTrue(unknowns.any { it.method == "autohand.hook.preTool" })
            val arrayUnknown = unknowns.first { it.method == "autohand.futureArrayEvent" }
            assertInstanceOf(JsonArray::class.java, arrayUnknown.params)
        }
    }

    @Test
    fun `high-level Agent DSL supports run, runJson, multi-subscriber replayable Run stream, and large payloads`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        Agent {
            cwd = tempDir.toString()
            cliPath = cli.toString()
            instructions = "Be concise and Kotlin-idiomatic."
            permissionMode = PermissionMode.Interactive
        }.use { agent ->
            val run = agent.send("echo-large")
            val result = run.await()
            assertEquals(150_000, result.text.length)
            assertEquals(RunStatus.COMPLETED, result.runStatus)

            // Second subscriber replays completed run history deterministically
            val replayedEvents = run.stream().toList()
            assertEquals(result.events.size, replayedEvents.size)

            val assessment: ReleaseAssessment = agent.runJson("Assess publish readiness")
            assertEquals("Ready for release", assessment.summary)
            assertEquals("None", assessment.risks.single().title)
        }
    }

    @Test
    fun `step control pauses turn via host stopWhen predicate and persists AgentStep evidence`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        Agent {
            cwd = tempDir.toString()
            cliPath = cli.toString()
        }.use { agent ->
            val result = agent.run(
                promptParams("step-control-flow") {
                    stopWhen(isStepCount(2), hasToolCall("read_file"))
                },
            )

            assertTrue(result.isStopped)
            assertEquals("stopped", result.status)
            assertEquals(1, result.steps.size)
            assertEquals("read_file", result.steps.single().toolCalls.single().tool)
            assertEquals("# Autohand Kotlin SDK", result.steps.single().toolResults.single().output)

            // Agent remains usable for immediate continuation on next turn
            val next = agent.run("Continue after step pause")
            assertTrue(next.isCompleted)
            assertEquals("hello from kotlin", next.text)
        }
    }

    @Test
    fun `automatic PermissionHandler callback resolves permission requests without blocking stream`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)
        val observedRequests = ArrayList<String>()

        Agent {
            cwd = tempDir.toString()
            cliPath = cli.toString()
            onPermission { req ->
                observedRequests.add("${req.requestId}:${req.tool}")
                PermissionResponseParams.allow(req.requestId, DecisionScope.SESSION)
            }
        }.use { agent ->
            val result = agent.run("permission-callback-flow")
            assertEquals(listOf("perm-cb-1:run_command"), observedRequests)
            assertEquals("permission-granted", result.text)
        }
    }

    @Test
    fun `control RPCs execute concurrently while a streaming prompt is active and unstarted Run abort is scoped`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        Agent {
            cwd = tempDir.toString()
            cliPath = cli.toString()
        }.use { agent ->
            val unstartedRun = agent.send("never-sent")
            unstartedRun.abort()
            val abortedResult = unstartedRun.await()
            assertTrue(abortedResult.isAborted)
            assertTrue(abortedResult.events.isEmpty())

            val activePromptDeferred = async {
                agent.run("control-concurrency")
            }
            val state = agent.sdk.getState()
            assertEquals("session-kt-1", state.sessionId)
            assertEquals("dev@autohand.ai", state.authenticatedUser?.email)

            val promptResult = activePromptDeferred.await()
            assertEquals("concurrent-ok", promptResult.text)
        }
    }

    @Test
    fun `exercises all CLI-3 Swarm, Dream, BrowserCapabilities, Goals, Autoresearch, AutoMode, Skills, MCP, and Hooks RPCs`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        AutohandSDK {
            cwd = tempDir.toString()
            cliPath = cli.toString()
        }.use { sdk ->
            sdk.start()

            // Swarm (7 RPCs)
            val swarmStarted = sdk.startSwarm(Swarm.StartParams(title = "Ship Kotlin", goal = "100% parity"))
            assertTrue(swarmStarted.active)
            assertEquals("Ship Kotlin", swarmStarted.title)
            assertEquals("swarm-1", sdk.getSwarmStatus().id)
            assertTrue(sdk.swarmAction(Swarm.ActionParams(action = Swarm.ActionName.STATUS)).ok)
            val post = sdk.postSwarmMessage(Swarm.PostParams(body = "@worker-1 go"))
            assertEquals(1L, post.seq)
            assertEquals(1, sdk.getSwarmDiff().size)
            assertTrue(sdk.mergeSwarmWorker(Swarm.MergeParams(name = "worker-1")).merged)
            assertTrue(sdk.shutdownSwarm().success)

            // Dream (7 RPCs)
            assertEquals(Dream.State.ARMED, sdk.getDreamStatus().state)
            assertEquals(1, sdk.dreamNow().summary?.savedCount)
            val review = sdk.reviewDreams()
            assertEquals("dream-1", review.entries.single().id)
            assertTrue(sdk.keepDream("dream-1").success)
            assertTrue(sdk.dismissDream("dream-1").success)
            assertEquals(1, sdk.pruneDreams().expiredCount)
            assertTrue(sdk.configureDream(Dream.ConfigParams(enabled = true, idleTimeoutMinutes = 10)).enabled)

            // Browser Capabilities & Handoff
            val caps = sdk.setBrowserCapabilities(
                BrowserCapabilities.SetParams(protocolVersion = 2, extensionVersion = "1.2.0", tools = listOf("tab_read")),
            )
            assertTrue(caps.enabled)
            assertEquals(2, caps.protocolVersion)
            assertEquals("bh-token-1", sdk.createBrowserHandoff(BrowserHandoff.CreateParams("ext-1", null)).token)
            assertTrue(sdk.attachLatestBrowserHandoff().success)

            // Goals (including NullableUpdate.Clear -> explicit JSON null)
            assertTrue(sdk.getGoal().enabled)
            val updatedGoal = sdk.updateGoal(
                Goals.UpdateParams(
                    status = Goals.Status.PAUSED,
                    tokenBudget = Goals.NullableUpdate.Clear,
                ),
            )
            assertEquals("tokenCleared=true", updatedGoal.message)
            assertEquals(1, sdk.listGoalTemplates().templates.size)

            // Autoresearch & AutoMode
            assertTrue(sdk.startAutoresearch(Autoresearch.StartParams("Optimize LineFramer")).success)
            assertEquals(2, sdk.getAutoresearchStatus().runsLogged)
            assertEquals(listOf("att-1"), sdk.getAutoresearchPareto().attemptIds)
            assertTrue(sdk.pinAutoresearch(Autoresearch.PinParams("att-1", true)).pinned)
            assertFalse(sdk.pruneAutoresearch(Autoresearch.PruneParams.preview()).applied)
            assertTrue(sdk.stopAutoresearch().success)

            assertTrue(sdk.startAutoMode(AutoMode.StartParams("Ship")).success)
            assertTrue(sdk.getAutoModeStatus().active)
            assertTrue(sdk.pauseAutoMode().success)
            assertTrue(sdk.resumeAutoMode().success)
            assertTrue(sdk.cancelAutoMode().success)
            assertTrue(sdk.getAutoModeLog().success)

            // Discovery, Context Usage, Skills, MCP, Hooks, Session Details
            val ctx = sdk.getContextUsage()
            assertEquals(675L, ctx.total)
            assertEquals(200_000L, ctx.contextWindow)
            assertTrue(sdk.supportsCommand("/swarm"))
            assertEquals("fantail", sdk.supportedModels().single().id)
            assertEquals("reviewer", sdk.supportedAgents().single().name)
            assertEquals("read_file", sdk.getToolsRegistry().tools.single().name)
            assertEquals("dev@autohand.ai", sdk.accountInfo().email)

            val skills = sdk.getSkillsRegistry()
            assertEquals("kotlin-coroutines", skills.skills.single().id)
            assertTrue(sdk.installSkill(CommunitySkills.InstallParams("kotlin-coroutines", CommunitySkills.Scope.PROJECT)).success)

            assertEquals(1, sdk.listMcpServers().servers.size)
            assertEquals("list_prs", sdk.listMcpTools().tools.single().name)
            assertTrue(sdk.getMcpServerConfigs().configs.isEmpty())

            assertEquals("hk-1", sdk.addHook(HookDefinition(HookEvent.POST_TOOL, "echo ok")).hookId)
            assertEquals("hook ok", sdk.testHook(HookDefinition(HookEvent.POST_TOOL, "echo ok")).stdout)
            assertTrue(sdk.getHooks().settings.enabled == true)

            assertInstanceOf(SessionDetails.Success::class.java, sdk.getSession("sess-1"))
            assertInstanceOf(SessionDetails.Failure::class.java, sdk.getSession("missing"))
            assertEquals("reset-session-kt", sdk.reset().sessionId)
        }
    }

    @Test
    fun `surfaces CLI-3 pre-flight null-ID JSON-RPC startup error (-32011 AUTHENTICATION_REQUIRED) across 5 fast-exit iterations`() {
        val fastExitCli = tempDir.resolve("fast-exit-cli.sh")
        java.nio.file.Files.writeString(
            fastExitCli,
            """
            #!/bin/sh
            printf '{"jsonrpc":"2.0","error":{"code":-32011,"message":"Authentication required. Run autohand login.","data":{"hint":"login"}},"id":null}\n'
            exit 1
            """.trimIndent() + "\n",
        )
        runCatching {
            java.nio.file.Files.setPosixFilePermissions(
                fastExitCli,
                java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"),
            )
        }

        repeat(5) {
            val ex = assertThrows(RpcException::class.java) {
                runBlocking {
                    AutohandSDK {
                        cwd = tempDir.toString()
                        cliPath = fastExitCli.toString()
                    }.use { sdk ->
                        sdk.start()
                        sdk.getState()
                    }
                }
            }
            assertEquals(-32011, ex.code)
            assertEquals(JsonRpcErrorCode.AUTHENTICATION_REQUIRED, ex.error.knownCode)
            assertTrue(ex.rpcMessage.contains("Authentication required"))
            assertTrue(ex.data != null)
        }
    }

    @Test
    fun `AnnotatedAgentFactory builds config from Kotlin class annotations`() {
        val config = AnnotatedAgentFactory.buildConfig(SampleAnnotatedReviewer::class.java)
        assertEquals("fantail", config.model)
        assertEquals("Review Kotlin concurrency.\n\nEnforce explicitApi().", config.appendSystemPrompt)
        assertEquals(PermissionMode.Interactive, config.permissionMode)
        assertEquals(true, config.planMode)
        assertEquals(listOf("kotlin", "coroutines"), config.skills.map { it.name })
        assertEquals(listOf("read_file", "search"), config.allowedTools)
    }
}
