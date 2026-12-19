package ai.autohand.sdk

import ai.autohand.sdk.sdk.Agent
import ai.autohand.sdk.sdk.AgentConfigBuilder
import ai.autohand.sdk.sdk.AutohandSDK
import ai.autohand.sdk.types.SdkConfigBuilder

/**
 * Idiomatic Kotlin DSL constructor for [AutohandSDK]:
 *
 * ```kotlin
 * val sdk = AutohandSDK {
 *     cwd = "."
 *     provider = BuiltInProvider.AUTOHANDAI
 *     model = "fantail"
 * }
 * ```
 */
public fun AutohandSDK(block: SdkConfigBuilder.() -> Unit): AutohandSDK =
    AutohandSDK(SdkConfigBuilder().apply(block).build())

/**
 * Idiomatic Kotlin suspend DSL factory for starting a high-level [Agent]:
 *
 * ```kotlin
 * Agent {
 *     cwd = "."
 *     instructions = "Review code with Staff-level Kotlin judgement."
 *     permissionMode = PermissionMode.Interactive
 * }.use { agent ->
 *     val result = agent.run("Summarize the public API")
 *     println(result.text)
 * }
 * ```
 */
public suspend fun Agent(block: AgentConfigBuilder.() -> Unit = {}): Agent =
    Agent.create(AgentConfigBuilder().apply(block).buildSdkConfig())
