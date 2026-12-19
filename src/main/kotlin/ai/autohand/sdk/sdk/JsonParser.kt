package ai.autohand.sdk.sdk

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.StructuredOutputException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer

private val FENCED_JSON_REGEX: Regex = Regex("```(?:json)?\\s*([\\s\\S]*?)\\s*```", RegexOption.IGNORE_CASE)

/**
 * Structured JSON extraction, instruction formatting, and decoding helpers for `Agent.runJson` / `Run.json`.
 */
public object JsonParser {

    /**
     * Builds deterministic JSON-only output instructions appended by `runJson`.
     */
    public fun buildJsonInstruction(
        schemaName: String? = null,
        schema: JsonElement? = null,
        outputInstructions: String? = null,
    ): String = buildList {
        add("Return only valid JSON.")
        add("Do not wrap the response in Markdown.")
        add("Do not include commentary outside the JSON value.")
        if (!schemaName.isNullOrBlank()) {
            add("The JSON value should satisfy: $schemaName.")
        }
        if (schema != null) {
            add("Use this JSON schema or example shape:\n$schema")
        }
        if (!outputInstructions.isNullOrBlank()) {
            add(outputInstructions)
        }
    }.joinToString("\n")

    /**
     * Parses [text] into a [JsonElement], extracting from direct JSON, Markdown code fences,
     * or balanced embedded `{...}` / `[...]` substrings.
     *
     * @throws StructuredOutputException if no valid JSON value can be extracted.
     */
    public fun parseJsonElement(text: String): JsonElement {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            throw StructuredOutputException("Expected JSON output, received an empty response.", text)
        }

        tryParseElement(trimmed)?.let { return it }

        for (match in FENCED_JSON_REGEX.findAll(trimmed)) {
            val candidate = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (candidate.isNotEmpty()) {
                tryParseElement(candidate)?.let { return it }
            }
        }

        for (candidate in findBalancedJsonSubstrings(trimmed)) {
            tryParseElement(candidate)?.let { return it }
        }

        throw StructuredOutputException("Expected valid JSON output from the agent.", text)
    }

    /**
     * Extracts and decodes [text] using [deserializer] and an optional post-decode [validate] transform.
     */
    public fun <T> parseJsonText(
        text: String,
        deserializer: KSerializer<T>,
        validate: ((T) -> T)? = null,
    ): T {
        val element = parseJsonElement(text)
        val decoded = try {
            AutohandAgentSdk.JsonCodec.decodeFromJsonElement(deserializer, element)
        } catch (e: Exception) {
            throw StructuredOutputException(
                "Parsed JSON did not match expected target schema: ${e.message}",
                text,
                e,
            )
        }
        return try {
            if (validate != null) validate(decoded) else decoded
        } catch (e: StructuredOutputException) {
            throw e
        } catch (e: Exception) {
            throw StructuredOutputException("Structured output validation failed: ${e.message}", text, e)
        }
    }

    /**
     * Reified convenience overload decoding [text] into `@Serializable` type [T].
     */
    public inline fun <reified T> parseJsonText(
        text: String,
        noinline validate: ((T) -> T)? = null,
    ): T = parseJsonText(text, serializer<T>(), validate)

    private fun tryParseElement(candidate: String): JsonElement? =
        try {
            AutohandAgentSdk.JsonCodec.parseToJsonElement(candidate)
        } catch (_: Exception) {
            null
        }

    private fun findBalancedJsonSubstrings(text: String): List<String> {
        val candidates = ArrayList<String>()
        val stack = ArrayDeque<Char>()
        var startIndex = -1
        var inString = false
        var escaped = false

        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    if (stack.isEmpty()) startIndex = i
                    stack.addLast(ch)
                }
                '}', ']' -> {
                    if (stack.isNotEmpty()) {
                        val opener = stack.last()
                        val matches = (opener == '{' && ch == '}') || (opener == '[' && ch == ']')
                        if (!matches) {
                            stack.clear()
                            startIndex = -1
                        } else {
                            stack.removeLast()
                            if (stack.isEmpty() && startIndex >= 0) {
                                candidates.add(text.substring(startIndex, i + 1))
                                startIndex = -1
                            }
                        }
                    }
                }
            }
        }
        return candidates
    }
}
