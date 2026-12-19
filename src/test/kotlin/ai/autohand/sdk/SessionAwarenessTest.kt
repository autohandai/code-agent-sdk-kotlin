package ai.autohand.sdk

import ai.autohand.sdk.session.ActiveAgentMode
import ai.autohand.sdk.session.ActiveAgentRegistryReader
import ai.autohand.sdk.session.SessionAwarenessMonitor
import ai.autohand.sdk.session.prepareSessionAwarenessConfig
import ai.autohand.sdk.session.sanitizeActivityText
import ai.autohand.sdk.types.AgentEvent
import ai.autohand.sdk.types.SessionAwarenessTier
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class SessionAwarenessTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `reads valid CLI-3 active-agent records including teammate mode, claims, headRef, and communication`() = runTest {
        val registryDir = tempDir.resolve("active-agents")
        Files.createDirectories(registryDir)
        val fixedNow = Instant.parse("2026-12-20T04:00:05Z")
        val workspace = tempDir.resolve("repo").toAbsolutePath().normalize().toString()

        // Valid teammate record with ANSI escape codes in instruction
        Files.writeString(
            registryDir.resolve("sess-peer.inst1.json"),
            """
            {
              "version": 1,
              "pid": 4242,
              "sessionId": "sess-peer",
              "workspaceRoot": "$workspace",
              "projectName": "repo",
              "provider": "anthropic",
              "model": "claude-sonnet-4-5",
              "mode": "teammate",
              "status": "working",
              "startedAt": "2026-12-20T04:00:00Z",
              "updatedAt": "2026-12-20T04:00:03Z",
              "messageCount": 4,
              "contextPercent": 18.5,
              "tokensUsed": 2048,
              "tokensUsageStatus": "actual",
              "sessionTokensUsed": 4096,
              "activity": {
                "phase": "editing",
                "instruction": "\u001b[31mFix bug\u001b[0m",
                "pathsWritten": ["src/Main.kt"],
                "claims": ["src/Main.kt"],
                "headRef": { "branch": "main", "sha": "abc1234" }
              },
              "communication": { "transport": "unix", "socket": "/tmp/peer.sock" }
            }
            """.trimIndent(),
        )

        // Stale record (> 15s old) -> ignored
        Files.writeString(
            registryDir.resolve("sess-stale.json"),
            """
            {
              "version": 1,
              "pid": 4243,
              "sessionId": "sess-stale",
              "workspaceRoot": "$workspace",
              "projectName": "repo",
              "provider": "autohandai",
              "model": "fantail",
              "mode": "acp",
              "status": "idle",
              "startedAt": "2026-12-20T03:59:00Z",
              "updatedAt": "2026-12-20T03:59:40Z",
              "messageCount": 1,
              "contextPercent": 5.0,
              "tokensUsed": 100
            }
            """.trimIndent(),
        )

        val reader = ActiveAgentRegistryReader(
            directory = registryDir,
            now = { fixedNow },
            isPidAlive = { it == 4242L || it == 4243L },
        )

        val active = reader.listActive(workspaceRoot = workspace, ownSessionId = "sess-self")
        assertEquals(1, active.size)
        val peer = active.single()
        assertEquals("sess-peer", peer.sessionId)
        assertEquals(ActiveAgentMode.TEAMMATE, peer.mode)
        assertEquals("Fix bug", peer.activity?.instruction)
        assertEquals(listOf("src/Main.kt"), peer.activity?.claims)
        assertEquals("abc1234", peer.activity?.headRef?.sha)
        assertTrue(peer.communication != null)
    }

    @Test
    fun `monitor diffs joined, updated, and left peer lifecycle events while excluding own session and pid`() = runTest {
        val workspace = tempDir.resolve("ws").toString()
        var records = listOf(
            sampleRecord("peer-1", pid = 1001L, workspace = workspace, status = "idle", messageCount = 1),
            sampleRecord("self-sess", pid = 9999L, workspace = workspace, status = "working", messageCount = 2),
        )

        val emitted = ArrayList<AgentEvent>()
        val monitor = SessionAwarenessMonitor(
            workspaceRoot = workspace,
            reader = { _, _ -> records },
            onEvent = { emitted.add(it) },
            onError = { emitted.add(it) },
            ownSessionId = "self-sess",
            ownPid = 9999L,
        )

        val initial = monitor.refresh(this)
        assertEquals(1, initial.size)
        assertEquals(1, emitted.size)
        assertTrue(emitted[0] is AgentEvent.SessionPeerJoined)

        // Update peer-1
        records = listOf(sampleRecord("peer-1", pid = 1001L, workspace = workspace, status = "working", messageCount = 3))
        monitor.refresh(this)
        assertEquals(2, emitted.size)
        assertTrue(emitted[1] is AgentEvent.SessionPeerUpdated)

        // Peer leaves
        records = emptyList()
        monitor.refresh(this)
        assertEquals(3, emitted.size)
        assertTrue(emitted[2] is AgentEvent.SessionPeerLeft)
        monitor.stop()
    }

    @Test
    fun `prepareSessionAwarenessConfig overlays tier cleanly and detects duplicate configs`() = runTest {
        val homeDir = tempDir.resolve("home")
        Files.createDirectories(homeDir)
        Files.writeString(homeDir.resolve("config.json"), """{"provider":"autohandai","sessions":{"awareness":"passive"}}""")

        val prepared = prepareSessionAwarenessConfig(
            awareness = SessionAwarenessTier.COORDINATE,
            environment = mapOf("AUTOHAND_HOME" to homeDir.toString()),
            systemEnv = emptyMap(),
        )
        val text = Files.readString(prepared.configPath)
        assertTrue(text.contains("\"provider\":\"autohandai\""))
        assertTrue(text.contains("\"awareness\":\"coordinate\""))

        prepared.cleanup()
        assertFalse(Files.exists(prepared.configPath))

        // Duplicate config files in same directory must fail cleanly
        Files.writeString(homeDir.resolve("config.toml"), "provider = 'autohandai'")
        assertThrows(SessionAwarenessConfigException::class.java) {
            kotlinx.coroutines.runBlocking {
                prepareSessionAwarenessConfig(
                    awareness = SessionAwarenessTier.WARN,
                    environment = mapOf("AUTOHAND_HOME" to homeDir.toString()),
                    systemEnv = emptyMap(),
                )
            }
        }
    }

    @Test
    fun `sanitizeActivityText strips ANSI sequences and terminal control characters`() {
        val dirty = "\u001B[32mRunning\u001B[0m\u0007\u200B test suite"
        assertEquals("Running test suite", sanitizeActivityText(dirty))
    }

    private fun sampleRecord(
        sessionId: String,
        pid: Long,
        workspace: String,
        status: String,
        messageCount: Int,
    ) = ai.autohand.sdk.session.parseActiveAgentRecord(
        AutohandAgentSdk.JsonCodec.parseToJsonElement(
            """
            {
              "version": 1,
              "pid": $pid,
              "sessionId": "$sessionId",
              "workspaceRoot": "$workspace",
              "projectName": "ws",
              "provider": "autohandai",
              "model": "fantail",
              "mode": "rpc",
              "status": "$status",
              "startedAt": "2026-12-20T04:00:00Z",
              "updatedAt": "2026-12-20T04:00:02Z",
              "messageCount": $messageCount,
              "contextPercent": 12.0,
              "tokensUsed": 512
            }
            """.trimIndent(),
        ),
    )!!
}
