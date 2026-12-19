package ai.autohand.sdk

import kotlinx.serialization.json.JsonElement

/**
 * Canonical JSON-RPC 2.0 and CLI-3 server error codes.
 */
public enum class JsonRpcErrorCode(public val code: Int) {
    PARSE_ERROR(-32700),
    INVALID_REQUEST(-32600),
    METHOD_NOT_FOUND(-32601),
    INVALID_PARAMS(-32602),
    INTERNAL_ERROR(-32603),
    EXECUTION_ERROR(-32000),
    PERMISSION_DENIED(-32001),
    TIMEOUT(-32002),
    AGENT_BUSY(-32003),
    ABORTED(-32004),
    INITIALIZATION_FAILED(-32010),
    AUTHENTICATION_REQUIRED(-32011),
    ANSWER_CONTRACT_INVALID(-32012),
    OUTPUT_LIMIT_EXCEEDED(-32013),
    PROFILE_VIOLATION(-32014),
    INFERENCE_DESTINATION_BLOCKED(-32015),
    OUTPUT_INVALID(-32016);

    public companion object {
        private val BY_CODE: Map<Int, JsonRpcErrorCode> = entries.associateBy { it.code }

        public fun fromCode(code: Int): JsonRpcErrorCode? = BY_CODE[code]
    }
}

/**
 * Sealed representation of a JSON-RPC 2.0 error returned by the Autohand CLI.
 */
public sealed interface RpcError {
    public val code: Int
    public val message: String
    public val data: JsonElement?
    public val knownCode: JsonRpcErrorCode?

    /** Standard JSON-RPC 2.0 protocol error (-32700 .. -32600). */
    public data class Protocol(
        override val code: Int,
        override val message: String,
        override val data: JsonElement? = null,
        override val knownCode: JsonRpcErrorCode? = JsonRpcErrorCode.fromCode(code),
    ) : RpcError

    /** Autohand CLI server/runtime error (-32099 .. -32000). */
    public data class Server(
        override val code: Int,
        override val message: String,
        override val data: JsonElement? = null,
        override val knownCode: JsonRpcErrorCode? = JsonRpcErrorCode.fromCode(code),
    ) : RpcError

    /** Application or future custom error code outside standard ranges. */
    public data class Custom(
        override val code: Int,
        override val message: String,
        override val data: JsonElement? = null,
    ) : RpcError {
        override val knownCode: JsonRpcErrorCode? = JsonRpcErrorCode.fromCode(code)
    }

    public companion object {
        public fun from(code: Int, message: String, data: JsonElement? = null): RpcError = when {
            code in -32700..-32600 -> Protocol(code, message, data)
            code in -32099..-32000 -> Server(code, message, data)
            else -> Custom(code, message, data)
        }
    }
}

/**
 * Base runtime exception for all Autohand Kotlin SDK failures.
 */
public open class AutohandException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Raised when the CLI subprocess cannot be spawned, crashes during startup, or closes stdio unexpectedly.
 *
 * When CLI-3 emits a pre-flight null-ID JSON-RPC error (e.g., `-32010` initialization failed or
 * `-32011` authentication required) before exiting, [rpcError] preserves the structured error payload.
 */
public class TransportException(
    message: String,
    cause: Throwable? = null,
    public val rpcError: RpcError? = null,
) : AutohandException(message, cause)

/**
 * Raised when an RPC request or turn boundary exceeds the configured timeout.
 */
public class RequestTimeoutException(
    public val method: String,
    public val timeoutMs: Long,
) : AutohandException("Request timeout after ${timeoutMs}ms waiting for $method")

/**
 * Raised when the Autohand CLI replies with a JSON-RPC error object.
 */
public class RpcException(
    public val method: String,
    public val error: RpcError,
) : AutohandException("RPC error in $method (${error.code}): ${error.message}") {
    public constructor(
        method: String,
        code: Int,
        message: String,
        data: JsonElement? = null,
    ) : this(method, RpcError.from(code, message, data))

    public val code: Int get() = error.code
    public val rpcMessage: String get() = error.message
    public val data: JsonElement? get() = error.data
}

/**
 * Raised when a CLI JSON-RPC response payload violates its expected schema at the trust boundary.
 */
public class RpcResultValidationException(
    public val method: String,
    public val field: String,
    public val expected: String,
    public val actual: String,
) : AutohandException("Invalid RPC result for $method at $field: expected $expected, got $actual")

/**
 * Raised when provider-specific SDK configuration is invalid.
 */
public class ProviderConfigException(message: String) : AutohandException(message)

/**
 * Raised when concurrent session-awareness configuration or overlay files are invalid.
 */
public class SessionAwarenessConfigException(
    message: String,
    public val configPath: String? = null,
    cause: Throwable? = null,
) : AutohandException(message, cause)

/**
 * Raised when reading the active-agent registry directory fails due to I/O permissions or corruption.
 */
public class ActiveAgentRegistryReadException(
    public val path: String,
    cause: Throwable? = null,
) : AutohandException("Failed to read active-agent registry path: $path", cause)

/**
 * Raised when `runJson` / `Run.json` cannot extract or decode valid structured JSON from an agent response.
 */
public class StructuredOutputException(
    message: String,
    public val rawResponse: String,
    cause: Throwable? = null,
) : AutohandException("$message\n\nRaw response preview:\n${previewResponse(rawResponse)}", cause)

private fun previewResponse(text: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return "<empty>"
    return if (trimmed.length <= 1200) trimmed else "${trimmed.take(1200)}\n..."
}
