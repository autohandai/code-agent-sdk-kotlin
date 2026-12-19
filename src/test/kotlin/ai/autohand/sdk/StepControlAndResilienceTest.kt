package ai.autohand.sdk

import ai.autohand.sdk.types.PromptParams
import ai.autohand.sdk.types.SkillReference
import ai.autohand.sdk.types.SkillScope
import ai.autohand.sdk.types.StopCondition
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class StepControlAndResilienceTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `cancelling streamPrompt Flow mid-turn aborts cleanly and allows subsequent prompts`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        AutohandSDK {
            cwd = tempDir.toString()
            cliPath = cli.toString()
        }.use { sdk ->
            sdk.start()

            // Collect only 2 events then cancel the Flow collector!
            val partial = sdk.streamPrompt("slow-stream-for-cancel").take(2).toList()
            assertEquals(2, partial.size)

            // Subsequent prompt on the same SDK instance must succeed cleanly
            val nextEvents = sdk.streamPrompt("Follow-up after cancellation").toList()
            assertTrue(nextEvents.any { it is ai.autohand.sdk.types.AgentEvent.TurnEnd })
        }
    }

    @Test
    fun `failing StopCondition predicate surfaces exception and cleans up turn`() {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        val err = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                AutohandSDK {
                    cwd = tempDir.toString()
                    cliPath = cli.toString()
                }.use { sdk ->
                    sdk.start()
                    sdk.prompt(
                        PromptParams(
                            message = "step-control-flow",
                            stopWhen = listOf(StopCondition { throw IllegalStateException("Predicate boom") }),
                        ),
                    )
                }
            }
        }
        assertEquals("Predicate boom", err.message)
    }

    @Test
    fun `malformed stepEnd and rejected stepDecision fail fast with TransportException`() {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        val malformedEx = assertThrows(TransportException::class.java) {
            runBlocking {
                AutohandSDK {
                    cwd = tempDir.toString()
                    cliPath = cli.toString()
                }.use { sdk ->
                    sdk.start()
                    sdk.prompt("malformed-step-end")
                }
            }
        }
        assertTrue(malformedEx.message!!.contains("Malformed autohand.stepEnd"))

        val rejectedEx = assertThrows(TransportException::class.java) {
            runBlocking {
                AutohandSDK {
                    cwd = tempDir.toString()
                    cliPath = cli.toString()
                }.use { sdk ->
                    sdk.start()
                    sdk.prompt(
                        PromptParams(
                            message = "rejected-step-decision",
                            stopWhen = listOf(StopCondition { false }),
                        ),
                    )
                }
            }
        }
        assertTrue(rejectedEx.message!!.contains("autohand.stepDecision"))
    }

    @Test
    fun `request timeout throws RequestTimeoutException without poisoning subsequent requests and supports restart`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)

        AutohandSDK {
            cwd = tempDir.toString()
            cliPath = cli.toString()
            timeoutMs = 5_000L
        }.use { sdk ->
            sdk.start()

            assertThrows(RequestTimeoutException::class.java) {
                runBlocking {
                    sdk.client.requestRaw("autohand.test.hang", JsonObject(emptyMap()), timeoutMs = 150L)
                }
            }

            // Connection remains healthy immediately after timeout
            assertEquals("session-kt-1", sdk.getState().sessionId)

            // Restart lifecycle (stop -> start -> getState) works cleanly with generation isolation
            sdk.stop()
            sdk.start()
            assertEquals("session-kt-1", sdk.getState().sessionId)
        }
    }

    @Test
    fun `copies local SKILL md file to project skills directory before spawning CLI and injects agentsMdSource`() = runBlocking {
        val cli = FakeAutohandCli.createLauncherScript(tempDir)
        val skillSrc = tempDir.resolve("custom-skills/kotlin-idioms/SKILL.md")
        Files.createDirectories(skillSrc.parent)
        Files.writeString(skillSrc, "---\nname: kotlin-idioms\ndescription: Idioms\n---\nPrefer sealed interfaces.")

        val agentsMd = tempDir.resolve("AGENTS.md")
        Files.writeString(agentsMd, "# Project Rules\nUse Flow.")

        AutohandSDK {
            cwd = tempDir.toString()
            cliPath = cli.toString()
            skills = listOf(SkillReference.fromPath(skillSrc.toString(), scope = SkillScope.PROJECT))
        }.use { sdk ->
            sdk.start()
            val copied = tempDir.resolve(".autohand/skills/kotlin-idioms/SKILL.md")
            assertTrue(Files.isRegularFile(copied))
            assertTrue(Files.readString(copied).contains("Prefer sealed interfaces."))

            val res = sdk.prompt(PromptParams(message = "Check rules", agentsMdSource = "AGENTS.md"))
            assertTrue(res.success)
        }
    }
}
