package ai.autohand.sdk

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * DSL marker for configuring Autohand SDK, Agent, and Prompt builders without scope leakage.
 */
@DslMarker
@Target(AnnotationTarget.CLASS, AnnotationTarget.TYPE)
public annotation class AutohandDsl

/**
 * Metadata, shared codec, and slash-command helpers for the Autohand Code Agent SDK for Kotlin.
 */
public object AutohandAgentSdk {
    public const val VERSION: String = "1.0.0-SNAPSHOT"

    /**
     * Reusable, thread-safe JSON codec configured for the Autohand CLI JSON-RPC 2.0 wire contract.
     *
     * Unknown properties from newer CLI versions are ignored for forward compatibility, and null
     * optional fields are omitted unless explicitly constructed in JSON trees.
     */
    @OptIn(ExperimentalSerializationApi::class)
    public val JsonCodec: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = false
    }
}

/**
 * Normalizes and formats a CLI slash command and optional arguments.
 *
 * @throws IllegalArgumentException if [command] is blank or contains internal whitespace.
 */
public fun formatSlashCommand(command: String, args: List<String> = emptyList()): String {
    val trimmed = command.trim()
    require(trimmed.isNotEmpty()) { "Invalid slash command: command cannot be blank." }
    val normalizedCommand = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    require(normalizedCommand.length > 1 && normalizedCommand.none { it.isWhitespace() }) {
        "Invalid slash command: $command"
    }
    val normalizedArgs = args.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
    return if (normalizedArgs.isEmpty()) normalizedCommand else "$normalizedCommand $normalizedArgs"
}

/**
 * Normalizes and formats a CLI slash command and optional raw argument string.
 */
public fun formatSlashCommand(command: String, arguments: String?): String {
    val trimmedArgs = arguments?.trim().orEmpty()
    return if (trimmedArgs.isEmpty()) {
        formatSlashCommand(command, emptyList())
    } else {
        "${formatSlashCommand(command, emptyList())} $trimmedArgs"
    }
}
