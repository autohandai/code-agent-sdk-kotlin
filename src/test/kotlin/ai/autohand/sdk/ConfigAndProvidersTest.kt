package ai.autohand.sdk

import ai.autohand.sdk.types.AutohandAiPlan
import ai.autohand.sdk.types.AutohandEnvVars
import ai.autohand.sdk.types.BedrockApiMode
import ai.autohand.sdk.types.BedrockAuthMode
import ai.autohand.sdk.types.BuiltInProvider
import ai.autohand.sdk.types.FeatureFlagSettings
import ai.autohand.sdk.types.ProviderId
import ai.autohand.sdk.types.ReasoningEffort
import ai.autohand.sdk.types.RunSettingsEnvelope
import ai.autohand.sdk.types.SessionAwarenessTier
import ai.autohand.sdk.types.SessionsSettings
import ai.autohand.sdk.types.SkillReference
import ai.autohand.sdk.types.SkillSource
import ai.autohand.sdk.types.WorktreeMode
import ai.autohand.sdk.types.XaiAuthMode
import ai.autohand.sdk.types.detectProviderFromModel
import ai.autohand.sdk.types.loadAgentsMd
import ai.autohand.sdk.types.loadConfigFrom
import ai.autohand.sdk.types.sdkConfig
import ai.autohand.sdk.types.validateProviderConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ConfigAndProvidersTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `supports all 17 built-in providers plus custom, extension, and blueprint-local`() {
        assertEquals(17, BuiltInProvider.entries.size)
        assertEquals(BuiltInProvider.ANTHROPIC, ProviderId.parse("anthropic"))
        assertEquals(BuiltInProvider.AUTOHANDAI, ProviderId.parse("autohandai"))
        assertEquals(ProviderId.Custom("acme"), ProviderId.parse("custom:acme"))
        assertEquals(ProviderId.Extension("corp.llm"), ProviderId.parse("extension:corp.llm"))
        assertEquals(ProviderId.BlueprintLocal, ProviderId.parse("blueprint-local"))

        assertEquals(BuiltInProvider.AUTOHANDAI, detectProviderFromModel("fantail"))
        assertEquals(BuiltInProvider.ANTHROPIC, detectProviderFromModel("claude-sonnet-4-5"))
        assertEquals(BuiltInProvider.OPENROUTER, detectProviderFromModel("anthropic/claude-3.7-sonnet"))
        assertEquals(BuiltInProvider.XAI, detectProviderFromModel("grok-3"))
    }

    @Test
    fun `validates expanded reasoning effort, xai oauth, and bedrock modes`() {
        assertEquals(
            listOf("none", "low", "medium", "high", "xhigh", "max"),
            ReasoningEffort.entries.map { it.cliValue },
        )

        val xaiOauthConfig = sdkConfig {
            provider = BuiltInProvider.XAI
            xaiAuthMode = XaiAuthMode.OAUTH
            reasoningEffort = ReasoningEffort.XHIGH
        }
        validateProviderConfig(BuiltInProvider.XAI, xaiOauthConfig)

        val xaiMissingKey = sdkConfig {
            provider = BuiltInProvider.XAI
            xaiAuthMode = XaiAuthMode.API_KEY
        }
        assertThrows(ProviderConfigException::class.java) {
            validateProviderConfig(BuiltInProvider.XAI, xaiMissingKey)
        }

        val bedrockKeyMissing = sdkConfig {
            provider = BuiltInProvider.BEDROCK
            bedrockApiMode = BedrockApiMode.OPENAI_RESPONSES
            bedrockAuthMode = BedrockAuthMode.BEDROCK_API_KEY
        }
        assertThrows(ProviderConfigException::class.java) {
            validateProviderConfig(BuiltInProvider.BEDROCK, bedrockKeyMissing)
        }

        // Dynamic custom & extension providers never fail static credential checks
        validateProviderConfig(ProviderId.Custom("local-gw"), sdkConfig {})
        validateProviderConfig(ProviderId.Extension("ext.router"), sdkConfig {})
    }

    @Test
    fun `emits CLI-3 flags including --auto-commit, worktree, dream, browser, tools, and run settings`() {
        val cfg = sdkConfig {
            autoCommit = true
            noDaemon = true
            offline = true
            ephemeral = true
            worktree = WorktreeMode.Named("feature-kt")
            clientContext = "chrome" // Normalized to "browser"
            restricted = true
            plan = true
            dream = false
            browser = true
            allowedTools = listOf("read_file", "run_command(git:*)")
            disallowedTools = listOf("delete_path")
            maxRequests = 25
            maxDuration = 120
            searchEngine = "exa"
            profile = "ci"
            configOverrides = listOf("telemetry.enabled=false", "ui.theme=dark")
            sdkSessionReference = "ref-123"
            sdkResumeLast = true
            skills = listOf(SkillReference.named("kotlin"), SkillReference.fromPath("./skills/review/SKILL.md"))
            skillSources = listOf(SkillSource.AUTOHAND_PROJECT)
            runSettings = RunSettingsEnvelope(
                features = FeatureFlagSettings(slashGoal = true, tokenUsageStatus = true),
                sessions = SessionsSettings(awareness = SessionAwarenessTier.COORDINATE),
            )
            provider = BuiltInProvider.AUTOHANDAI
            apiKey = "ah_test_key"
            autohandAiPlan = AutohandAiPlan.CLOUD
            env("AUTOHAND_PROVIDER", "openai") // Explicit provider must win over custom env!
            envVars = AutohandEnvVars(
                autohandAccountId = "acct-42",
                autohandDisableAutoReport = "1",
            )
        }

        val args = cfg.buildCliArgs()
        assertTrue(args.contains("--auto-commit"))
        assertFalse(args.contains("-c"), "autoCommit must emit --auto-commit, never -c")
        assertTrue(args.contains("--no-daemon"))
        assertTrue(args.contains("--offline"))
        assertTrue(args.contains("--ephemeral"))
        assertTrue(args.containsAll(listOf("--worktree", "feature-kt")))
        val ctxIdx = args.indexOf("--client-context")
        assertEquals("browser", args[ctxIdx + 1])
        assertTrue(args.contains("--restricted"))
        assertTrue(args.contains("--plan"))
        assertTrue(args.contains("--no-dream"))
        assertTrue(args.contains("--browser"))
        assertEquals("read_file,run_command(git:*)", args[args.indexOf("--allowed-tools") + 1])
        assertEquals("delete_path", args[args.indexOf("--disallowed-tools") + 1])
        assertEquals("25", args[args.indexOf("--max-requests") + 1])
        assertEquals("120", args[args.indexOf("--max-duration") + 1])
        assertEquals("exa", args[args.indexOf("--search-engine") + 1])
        assertEquals("ci", args[args.indexOf("--profile") + 1])
        assertEquals("ref-123", args[args.indexOf("--sdk-session-reference") + 1])
        assertTrue(args.contains("--sdk-resume-last"))
        assertEquals("1", args[args.indexOf("--sdk-settings-version") + 1])
        assertEquals("kotlin,review", args[args.indexOf("--skills") + 1])

        val env = cfg.buildProcessEnvironment()
        assertEquals("autohandai", env["AUTOHAND_PROVIDER"])
        assertEquals("ah_test_key", env["AUTOHAND_AI_API_KEY"])
        assertEquals("cloud", env["AUTOHAND_AI_PLAN"])
        assertEquals("acct-42", env["AUTOHAND_ACCOUNT_ID"])
        assertEquals("1", env["AUTOHAND_DISABLE_AUTO_REPORT"])
        assertEquals("1", env["AUTOHAND_OFFLINE"])
        assertTrue(env["AUTOHAND_RUN_SETTINGS"]!!.contains("\"slashGoal\":true"))
    }

    @Test
    fun `loads config JSON and AGENTS md from disk`() = runTest {
        val configFile = tempDir.resolve("config.json")
        Files.writeString(
            configFile,
            """{"model":"claude-sonnet-4-5","sessions":{"awareness":"warn"}}""",
        )
        val loaded = loadConfigFrom(
            configFile.toString(),
            env = mapOf("ANTHROPIC_API_KEY" to "sk-ant-test", "AUTOHAND_PROVIDER" to "anthropic"),
        )
        assertEquals("claude-sonnet-4-5", loaded.model)
        assertEquals(BuiltInProvider.ANTHROPIC, loaded.provider)
        assertEquals("sk-ant-test", loaded.apiKey)
        assertEquals(SessionAwarenessTier.WARN, loaded.sessions?.awareness)

        val agentsFile = tempDir.resolve("AGENTS.md")
        Files.writeString(agentsFile, "# Custom Kotlin Rules\nUse coroutines.")
        val md = loadAgentsMd("AGENTS.md", cwd = tempDir.toString())
        assertTrue(md.contains("Custom Kotlin Rules"))
    }

    @Test
    fun `synthesizes AUTOHAND_RUN_SETTINGS and --sdk-settings-version 1 for xai, bedrock, anthropic, custom, and extension providers`() {
        val xaiCfg = sdkConfig {
            provider = BuiltInProvider.XAI
            xaiAuthMode = XaiAuthMode.OAUTH
            reasoningEffort = ReasoningEffort.XHIGH
        }
        assertTrue(xaiCfg.buildCliArgs().containsAll(listOf("--sdk-settings-version", "1")))
        val xaiEnv = xaiCfg.buildProcessEnvironment()["AUTOHAND_RUN_SETTINGS"]!!
        assertTrue(xaiEnv.contains("\"xai\""))
        assertTrue(xaiEnv.contains("\"authMode\":\"oauth\""))
        assertTrue(xaiEnv.contains("\"reasoningEffort\":\"xhigh\""))

        val bedrockCfg = sdkConfig {
            provider = BuiltInProvider.BEDROCK
            bedrockApiMode = BedrockApiMode.OPENAI_RESPONSES
            bedrockAuthMode = BedrockAuthMode.AWS_CREDENTIALS
            bedrockRegion = "us-west-2"
        }
        val bedrockEnv = bedrockCfg.buildProcessEnvironment()["AUTOHAND_RUN_SETTINGS"]!!
        assertTrue(bedrockEnv.contains("\"bedrock\""))
        assertTrue(bedrockEnv.contains("\"apiMode\":\"openai-responses\""))
        assertTrue(bedrockEnv.contains("\"authMode\":\"aws-credentials\""))
        assertTrue(bedrockEnv.contains("\"region\":\"us-west-2\""))

        val customCfg = sdkConfig {
            provider = ProviderId.Custom("vllm")
            apiKey = "sk-local"
            baseUrl = "http://localhost:8000/v1"
        }
        val customEnv = customCfg.buildProcessEnvironment()["AUTOHAND_RUN_SETTINGS"]!!
        assertTrue(customEnv.contains("\"customProviders\":{\"vllm\":"))

        val extCfg = sdkConfig {
            provider = ProviderId.Extension("acme.llm")
            apiKey = "ext-secret"
        }
        val extEnv = extCfg.buildProcessEnvironment()["AUTOHAND_RUN_SETTINGS"]!!
        assertTrue(extEnv.contains("\"extensionProviders\":{\"extension:acme.llm\":"))

        val aliasCfg = sdkConfig {
            daemon = false
            set = listOf("dream.enabled=false")
        }
        val aliasArgs = aliasCfg.buildCliArgs()
        assertTrue(aliasArgs.contains("--no-daemon"))
        assertTrue(aliasArgs.containsAll(listOf("--set", "dream.enabled=false")))
    }

    @Test
    fun `EventParser enforces strict schema validation on review hooks, subagentStop reason, skillAttachment receipt, and peerUpdate`() {
        val ts = "2026-12-20T05:00:00Z"

        // Missing or mismatched review event must degrade to UnknownNotification
        val missingReviewEvent = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.hook.reviewStart",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"timestamp":"$ts"}"""),
        )
        assertTrue(missingReviewEvent is ai.autohand.sdk.types.AgentEvent.UnknownNotification)

        val mismatchedReviewEvent = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.hook.reviewStart",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"event":"review:end","timestamp":"$ts"}"""),
        )
        assertTrue(mismatchedReviewEvent is ai.autohand.sdk.types.AgentEvent.UnknownNotification)

        val validReviewEvent = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.hook.reviewStart",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"event":"review:start","timestamp":"$ts"}"""),
        )
        assertTrue(validReviewEvent is ai.autohand.sdk.types.AgentEvent.HookReviewStart)

        // Invalid subagentStop reason must degrade to UnknownNotification
        val invalidSubagentStop = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.hook.subagentStop",
            AutohandAgentSdk.JsonCodec.parseToJsonElement(
                """{"subagentId":"s1","subagentName":"rev","subagentType":"code","success":true,"duration":10.0,"reason":"other","timestamp":"$ts"}""",
            ),
        )
        assertTrue(invalidSubagentStop is ai.autohand.sdk.types.AgentEvent.UnknownNotification)

        // Null receipt in skillAttachment must degrade to UnknownNotification
        val nullReceipt = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.skillAttachment",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"receipt":null,"timestamp":"$ts"}"""),
        )
        assertTrue(nullReceipt is ai.autohand.sdk.types.AgentEvent.UnknownNotification)

        // Non-object event in peerUpdate / resourceUpdate must degrade to UnknownNotification
        val scalarPeer = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.peerUpdate",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"event":"not-an-object","timestamp":"$ts"}"""),
        )
        assertTrue(scalarPeer is ai.autohand.sdk.types.AgentEvent.UnknownNotification)

        val nullResource = ai.autohand.sdk.rpc.EventParser.parse(
            "autohand.resourceUpdate",
            AutohandAgentSdk.JsonCodec.parseToJsonElement("""{"event":null,"timestamp":"$ts"}"""),
        )
        assertTrue(nullResource is ai.autohand.sdk.types.AgentEvent.UnknownNotification)
    }
}
