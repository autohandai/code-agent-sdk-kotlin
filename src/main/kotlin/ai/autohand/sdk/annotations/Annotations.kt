package ai.autohand.sdk.annotations

import ai.autohand.sdk.sdk.Agent
import ai.autohand.sdk.types.AgentsMdSettings
import ai.autohand.sdk.types.PermissionMode
import ai.autohand.sdk.types.SdkConfig
import ai.autohand.sdk.types.SdkConfigBuilder
import ai.autohand.sdk.types.SkillReference
import ai.autohand.sdk.types.Tool
import kotlin.reflect.KClass

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class AutohandAgent(
    public val model: String = "",
    public val instructions: String = "",
    public val cwd: String = ".",
)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class SystemPrompt(
    public val value: String,
    public val mode: Mode = Mode.APPEND,
) {
    public enum class Mode { REPLACE, APPEND }
}

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Permission(
    public val mode: String = "interactive",
)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class PlanMode(
    public val enabled: Boolean = true,
)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Skills(
    public vararg val value: String,
)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class AgentsMd(
    public val enabled: Boolean = true,
    public val path: String = "",
)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class EnableTools(
    public vararg val value: Tool,
)

/**
 * Builds and starts a high-level [Agent] from declarative Kotlin/JVM class annotations.
 */
public object AnnotatedAgentFactory {

    public fun buildConfig(type: Class<*>, overrides: SdkConfigBuilder.() -> Unit = {}): SdkConfig {
        val builder = SdkConfigBuilder()
        val agentAnn = type.getAnnotation(AutohandAgent::class.java)
        var baseInstructions = ""
        if (agentAnn != null) {
            builder.cwd = agentAnn.cwd.ifBlank { "." }
            if (agentAnn.model.isNotBlank()) builder.model = agentAnn.model
            baseInstructions = agentAnn.instructions
            if (baseInstructions.isNotBlank()) builder.appendSystemPrompt = baseInstructions
        }

        val sysPromptAnn = type.getAnnotation(SystemPrompt::class.java)
        if (sysPromptAnn != null) {
            if (sysPromptAnn.mode == SystemPrompt.Mode.REPLACE) {
                builder.systemPrompt = sysPromptAnn.value
            } else {
                builder.appendSystemPrompt = listOf(baseInstructions, sysPromptAnn.value)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
            }
        }

        val permAnn = type.getAnnotation(Permission::class.java)
        if (permAnn != null) {
            builder.permissionMode = PermissionMode.fromCliValue(permAnn.mode)
        }

        val planAnn = type.getAnnotation(PlanMode::class.java)
        if (planAnn != null) {
            builder.planMode = planAnn.enabled
        }

        val skillsAnn = type.getAnnotation(Skills::class.java)
        if (skillsAnn != null) {
            builder.skills = skillsAnn.value.map(SkillReference::parse)
        }

        val agentsMdAnn = type.getAnnotation(AgentsMd::class.java)
        if (agentsMdAnn != null) {
            builder.agentsMd = AgentsMdSettings(
                enabled = agentsMdAnn.enabled,
                path = agentsMdAnn.path.takeIf { it.isNotBlank() },
            )
        }

        val toolsAnn = type.getAnnotation(EnableTools::class.java)
        if (toolsAnn != null && toolsAnn.value.isNotEmpty()) {
            builder.allowedTools = toolsAnn.value.map { it.cliValue }
        }

        builder.apply(overrides)
        return builder.build()
    }

    public suspend fun create(type: Class<*>, overrides: SdkConfigBuilder.() -> Unit = {}): Agent =
        Agent.create(buildConfig(type, overrides))

    public suspend fun create(type: KClass<*>, overrides: SdkConfigBuilder.() -> Unit = {}): Agent =
        create(type.java, overrides)

    public suspend inline fun <reified T : Any> create(noinline overrides: SdkConfigBuilder.() -> Unit = {}): Agent =
        create(T::class.java, overrides)
}
