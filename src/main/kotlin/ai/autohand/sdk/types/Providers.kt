package ai.autohand.sdk.types

import ai.autohand.sdk.ProviderConfigException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Strongly typed identifier for an Autohand CLI inference provider.
 *
 * Covers all 17 built-in CLI-3 providers, user-defined `custom:<id>` providers,
 * runtime `extension:<id>` providers, and the restricted `blueprint-local` profile.
 */
@Serializable(with = ProviderIdSerializer::class)
public sealed interface ProviderId {
    public val cliValue: String

    /** Custom OpenAI-compatible provider (`custom:<id>`). */
    public data class Custom(public val id: String) : ProviderId {
        init {
            require(id.isNotBlank()) { "Custom provider id cannot be blank." }
        }

        override val cliValue: String = "custom:$id"
    }

    /** Runtime extension provider (`extension:<id>`). */
    public data class Extension(public val id: String) : ProviderId {
        init {
            require(id.isNotBlank()) { "Extension provider id cannot be blank." }
        }

        override val cliValue: String = "extension:$id"
    }

    /** Restricted Blueprint local GGUF answer-only provider (`blueprint-local`). */
    public data object BlueprintLocal : ProviderId {
        override val cliValue: String = "blueprint-local"
    }

    public companion object {
        public fun parse(raw: String): ProviderId {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Provider identifier cannot be blank." }
            BuiltInProvider.fromCliValue(trimmed)?.let { return it }
            if (trimmed.equals(BlueprintLocal.cliValue, ignoreCase = true)) {
                return BlueprintLocal
            }
            if (trimmed.startsWith("custom:", ignoreCase = true)) {
                return Custom(trimmed.substringAfter(':'))
            }
            if (trimmed.startsWith("extension:", ignoreCase = true)) {
                return Extension(trimmed.substringAfter(':'))
            }
            throw ProviderConfigException("Unsupported provider identifier: $raw")
        }
    }
}

/**
 * All 17 built-in LLM providers supported by CLI-3.
 */
@Serializable(with = BuiltInProviderSerializer::class)
public enum class BuiltInProvider(override val cliValue: String) : ProviderId {
    AUTOHANDAI("autohandai"),
    OPENROUTER("openrouter"),
    ANTHROPIC("anthropic"),
    OLLAMA("ollama"),
    LLAMACPP("llamacpp"),
    OPENAI("openai"),
    MLX("mlx"),
    LLMGATEWAY("llmgateway"),
    AZURE("azure"),
    ZAI("zai"),
    SAKANA("sakana"),
    VERTEXAI("vertexai"),
    XAI("xai"),
    CEREBRAS("cerebras"),
    NVIDIA("nvidia"),
    DEEPSEEK("deepseek"),
    BEDROCK("bedrock");

    public companion object {
        private val BY_CLI_VALUE: Map<String, BuiltInProvider> =
            entries.associateBy { it.cliValue }

        public fun fromCliValue(value: String): BuiltInProvider? =
            BY_CLI_VALUE[value.lowercase()]
    }
}

/** Alias matching Java's `ProviderName` enum for ergonomic migration. */
public typealias ProviderName = BuiltInProvider

public object ProviderIdSerializer : KSerializer<ProviderId> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ai.autohand.sdk.types.ProviderId", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ProviderId) {
        encoder.encodeString(value.cliValue)
    }

    override fun deserialize(decoder: Decoder): ProviderId =
        ProviderId.parse(decoder.decodeString())
}

public object BuiltInProviderSerializer : KSerializer<BuiltInProvider> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ai.autohand.sdk.types.BuiltInProvider", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: BuiltInProvider) {
        encoder.encodeString(value.cliValue)
    }

    override fun deserialize(decoder: Decoder): BuiltInProvider {
        val raw = decoder.decodeString()
        return BuiltInProvider.fromCliValue(raw)
            ?: throw ProviderConfigException("Unknown built-in provider: $raw")
    }
}

/**
 * Reasoning effort levels supported by CLI-3 (`none | low | medium | high | xhigh | max`).
 */
@Serializable
public enum class ReasoningEffort(public val cliValue: String) {
    @kotlinx.serialization.SerialName("none") NONE("none"),
    @kotlinx.serialization.SerialName("low") LOW("low"),
    @kotlinx.serialization.SerialName("medium") MEDIUM("medium"),
    @kotlinx.serialization.SerialName("high") HIGH("high"),
    @kotlinx.serialization.SerialName("xhigh") XHIGH("xhigh"),
    @kotlinx.serialization.SerialName("max") MAX("max");
}

@Serializable
public enum class AutohandAiPlan(public val cliValue: String) {
    @kotlinx.serialization.SerialName("cloud") CLOUD("cloud"),
    @kotlinx.serialization.SerialName("local") LOCAL("local");
}

@Serializable
public enum class OpenAiAuthMode(public val cliValue: String) {
    @kotlinx.serialization.SerialName("api-key") API_KEY("api-key"),
    @kotlinx.serialization.SerialName("chatgpt") CHATGPT("chatgpt");
}

@Serializable
public enum class AzureAuthMethod(public val cliValue: String) {
    @kotlinx.serialization.SerialName("api-key") API_KEY("api-key"),
    @kotlinx.serialization.SerialName("entra-id") ENTRA_ID("entra-id"),
    @kotlinx.serialization.SerialName("managed-identity") MANAGED_IDENTITY("managed-identity");
}

@Serializable
public enum class XaiAuthMode(public val cliValue: String) {
    @kotlinx.serialization.SerialName("api-key") API_KEY("api-key"),
    @kotlinx.serialization.SerialName("oauth") OAUTH("oauth");
}

@Serializable
public enum class BedrockApiMode(public val cliValue: String) {
    @kotlinx.serialization.SerialName("converse") CONVERSE("converse"),
    @kotlinx.serialization.SerialName("openai-chat") OPENAI_CHAT("openai-chat"),
    @kotlinx.serialization.SerialName("openai-responses") OPENAI_RESPONSES("openai-responses");
}

@Serializable
public enum class BedrockAuthMode(public val cliValue: String) {
    @kotlinx.serialization.SerialName("aws-credentials") AWS_CREDENTIALS("aws-credentials"),
    @kotlinx.serialization.SerialName("bedrock-api-key") BEDROCK_API_KEY("bedrock-api-key");
}

/**
 * Infers the default [ProviderId] from a model identifier when no explicit provider is configured.
 */
public fun detectProviderFromModel(model: String): ProviderId {
    if (model.isBlank()) return BuiltInProvider.OPENROUTER
    val lower = model.lowercase()
    return when {
        lower == "fantail" || lower == "moa" || lower.startsWith("autohandai/") -> BuiltInProvider.AUTOHANDAI
        lower.startsWith("anthropic/") -> BuiltInProvider.OPENROUTER
        lower.startsWith("claude-") || lower == "claude" -> BuiltInProvider.ANTHROPIC
        lower.contains("glm") || lower.contains("z-ai") -> BuiltInProvider.ZAI
        lower.contains("/") && !lower.contains("gpt") && !lower.contains("claude") -> BuiltInProvider.OPENROUTER
        lower.contains("azure") -> BuiltInProvider.AZURE
        lower.contains("gpt") || lower.contains("o1") || lower.contains("o3") || lower.contains("chatgpt") -> BuiltInProvider.OPENAI
        lower.contains("claude") -> BuiltInProvider.OPENROUTER
        lower.contains("grok") -> BuiltInProvider.XAI
        lower.contains("deepseek") -> BuiltInProvider.DEEPSEEK
        lower.contains("gemini") || lower.contains("vertex") -> BuiltInProvider.VERTEXAI
        lower.contains("nvidia") -> BuiltInProvider.NVIDIA
        lower.contains("cerebras") -> BuiltInProvider.CEREBRAS
        lower.contains("llama") || lower.contains("mistral") || lower.contains("codellama") -> BuiltInProvider.OLLAMA
        else -> BuiltInProvider.OPENROUTER
    }
}

/**
 * Validates provider-specific credentials and ports when explicit validation is requested.
 *
 * @throws ProviderConfigException if required credentials or port ranges are invalid.
 */
public fun validateProviderConfig(provider: ProviderId, config: SdkConfig) {
    when (provider) {
        is ProviderId.Custom, is ProviderId.Extension, ProviderId.BlueprintLocal -> return
        BuiltInProvider.OPENAI -> {
            if (config.openaiAuthMode == OpenAiAuthMode.CHATGPT) {
                if (config.chatgptAccessToken.isNullOrBlank()) {
                    throw ProviderConfigException("chatgptAccessToken is required when openaiAuthMode is CHATGPT")
                }
                if (config.chatgptAccountId.isNullOrBlank()) {
                    throw ProviderConfigException("chatgptAccountId is required when openaiAuthMode is CHATGPT")
                }
            } else if (config.apiKey.isNullOrBlank()) {
                throw ProviderConfigException("apiKey is required for provider 'openai'")
            }
        }
        BuiltInProvider.AZURE -> {
            when (config.azureAuthMethod ?: AzureAuthMethod.API_KEY) {
                AzureAuthMethod.ENTRA_ID -> {
                    if (config.azureTenantId.isNullOrBlank()) {
                        throw ProviderConfigException("azureTenantId is required when azureAuthMethod is ENTRA_ID")
                    }
                    if (config.azureClientId.isNullOrBlank()) {
                        throw ProviderConfigException("azureClientId is required when azureAuthMethod is ENTRA_ID")
                    }
                    if (config.azureClientSecret.isNullOrBlank()) {
                        throw ProviderConfigException("azureClientSecret is required when azureAuthMethod is ENTRA_ID")
                    }
                }
                AzureAuthMethod.API_KEY -> {
                    if (config.apiKey.isNullOrBlank()) {
                        throw ProviderConfigException("apiKey is required when azureAuthMethod is API_KEY")
                    }
                }
                AzureAuthMethod.MANAGED_IDENTITY -> Unit
            }
        }
        BuiltInProvider.XAI -> {
            if (config.xaiAuthMode != XaiAuthMode.OAUTH && config.apiKey.isNullOrBlank()) {
                throw ProviderConfigException("apiKey is required for provider 'xai' unless xaiAuthMode is OAUTH")
            }
        }
        BuiltInProvider.BEDROCK -> {
            if (config.bedrockAuthMode == BedrockAuthMode.BEDROCK_API_KEY && config.apiKey.isNullOrBlank()) {
                throw ProviderConfigException("apiKey is required when bedrockAuthMode is BEDROCK_API_KEY")
            }
        }
        BuiltInProvider.AUTOHANDAI -> {
            if (config.autohandAiPlan != AutohandAiPlan.LOCAL && config.apiKey.isNullOrBlank()) {
                throw ProviderConfigException("apiKey is required for provider 'autohandai' in cloud plan")
            }
        }
        BuiltInProvider.ANTHROPIC,
        BuiltInProvider.OPENROUTER,
        BuiltInProvider.LLMGATEWAY,
        BuiltInProvider.ZAI,
        BuiltInProvider.SAKANA,
        BuiltInProvider.CEREBRAS,
        BuiltInProvider.DEEPSEEK,
        BuiltInProvider.VERTEXAI,
        BuiltInProvider.NVIDIA -> {
            if (config.apiKey.isNullOrBlank()) {
                throw ProviderConfigException("apiKey is required for provider '${provider.cliValue}'")
            }
        }
        BuiltInProvider.OLLAMA,
        BuiltInProvider.LLAMACPP,
        BuiltInProvider.MLX -> {
            val port = config.port
            if (port != null && port !in 1..65535) {
                throw ProviderConfigException("Invalid port: $port. Must be between 1 and 65535")
            }
        }
    }
}
