package ai.autohand.sdk.session

import ai.autohand.sdk.ActiveAgentRegistryReadException
import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.types.TokenUsageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import kotlin.io.path.extension
import kotlin.streams.toList

public const val ACTIVE_AGENT_STALE_MS: Long = 15_000L
private const val MAX_ACTIVITY_TEXT_LENGTH: Int = 200
private const val MAX_ACTIVITY_PATHS: Int = 20

private val ANSI_ESCAPE_REGEX: Regex = Regex(
    "\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007]*(?:\u0007|\u001B\\\\))",
)

@Serializable
public enum class ActiveAgentMode(public val cliValue: String) {
    @SerialName("interactive") INTERACTIVE("interactive"),
    @SerialName("command") COMMAND("command"),
    @SerialName("rpc") RPC("rpc"),
    @SerialName("acp") ACP("acp"),
    @SerialName("teammate") TEAMMATE("teammate");

    public companion object {
        private val BY_VALUE: Map<String, ActiveAgentMode> = entries.associateBy { it.cliValue }
        public fun fromCliValue(value: String?): ActiveAgentMode? = value?.let(BY_VALUE::get)
    }
}

@Serializable
public enum class ActiveAgentStatus(public val cliValue: String) {
    @SerialName("idle") IDLE("idle"),
    @SerialName("working") WORKING("working");

    public companion object {
        private val BY_VALUE: Map<String, ActiveAgentStatus> = entries.associateBy { it.cliValue }
        public fun fromCliValue(value: String?): ActiveAgentStatus? = value?.let(BY_VALUE::get)
    }
}

@Serializable
public enum class ActiveAgentPhase(public val cliValue: String) {
    @SerialName("idle") IDLE("idle"),
    @SerialName("thinking") THINKING("thinking"),
    @SerialName("editing") EDITING("editing"),
    @SerialName("running_command") RUNNING_COMMAND("running_command"),
    @SerialName("waiting_input") WAITING_INPUT("waiting_input");

    public companion object {
        private val BY_VALUE: Map<String, ActiveAgentPhase> = entries.associateBy { it.cliValue }
        public fun fromCliValue(value: String?): ActiveAgentPhase? = value?.let(BY_VALUE::get)
    }
}

@Serializable
public data class ActiveAgentHeadRef(
    public val branch: String? = null,
    public val sha: String,
)

@Serializable
public data class ActiveAgentActivity(
    public val phase: ActiveAgentPhase,
    public val instruction: String? = null,
    public val command: String? = null,
    public val pathsWritten: List<String> = emptyList(),
    public val claims: List<String>? = null,
    public val headRef: ActiveAgentHeadRef? = null,
)

/**
 * Versioned peer record published by CLI-3 under `~/.autohand/active-agents`.
 */
@Serializable
public data class ActiveAgentRecord(
    public val version: Int = 1,
    public val pid: Long,
    public val sessionId: String,
    public val workspaceRoot: String,
    public val projectName: String,
    public val provider: String,
    public val model: String,
    public val mode: ActiveAgentMode,
    public val status: ActiveAgentStatus,
    public val startedAt: String,
    public val updatedAt: String,
    public val messageCount: Int,
    public val contextPercent: Double,
    public val tokensUsed: Long,
    public val tokensUsageStatus: TokenUsageStatus? = null,
    public val sessionTokensUsed: Long? = null,
    public val activity: ActiveAgentActivity? = null,
    public val communication: JsonElement? = null,
)

/**
 * Sanitizes terminal control and ANSI escape sequences from untrusted local peer strings.
 */
public fun sanitizeActivityText(value: String): String {
    val stripped = ANSI_ESCAPE_REGEX.replace(value, "")
    val sb = StringBuilder(minOf(stripped.length, MAX_ACTIVITY_TEXT_LENGTH))
    var count = 0
    var index = 0
    while (index < stripped.length && count < MAX_ACTIVITY_TEXT_LENGTH) {
        val cp = stripped.codePointAt(index)
        index += Character.charCount(cp)
        if (!isUnsafeTerminalCodePoint(cp)) {
            sb.appendCodePoint(cp)
            count++
        }
    }
    return sb.toString()
}

private fun isUnsafeTerminalCodePoint(cp: Int): Boolean =
    cp in 0x00..0x08 ||
        cp == 0x0B ||
        cp == 0x0C ||
        cp in 0x0E..0x1F ||
        cp in 0x7F..0x9F ||
        cp in 0x200B..0x200F ||
        cp in 0x202A..0x202E ||
        cp in 0x2060..0x206F ||
        cp == 0xFEFF

/**
 * Validates and normalizes a raw JSON element into an [ActiveAgentRecord] at the filesystem trust boundary.
 */
public fun parseActiveAgentRecord(element: JsonElement): ActiveAgentRecord? {
    val obj = element as? JsonObject ?: return null
    val version = obj.strictInt("version") ?: return null
    if (version != 1) return null

    val pid = obj.strictLong("pid")?.takeIf { it > 0L } ?: return null
    val sessionId = obj.strictString("sessionId") ?: return null
    val workspaceRoot = obj.strictString("workspaceRoot") ?: return null
    val projectName = obj.strictString("projectName") ?: return null
    val provider = obj.strictString("provider") ?: return null
    val model = obj.strictString("model") ?: return null
    val mode = ActiveAgentMode.fromCliValue(obj.strictString("mode")) ?: return null
    val status = ActiveAgentStatus.fromCliValue(obj.strictString("status")) ?: return null
    val startedAt = obj.strictIsoTimestamp("startedAt") ?: return null
    val updatedAt = obj.strictIsoTimestamp("updatedAt") ?: return null
    val messageCount = obj.strictInt("messageCount")?.takeIf { it >= 0 } ?: return null
    val contextPercent = obj.strictDouble("contextPercent")?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return null
    val tokensUsed = obj.strictLong("tokensUsed")?.takeIf { it >= 0L } ?: return null

    val tokensUsageStatus = if (obj.containsKey("tokensUsageStatus") && obj["tokensUsageStatus"] !is JsonNull) {
        TokenUsageStatus.fromCliValue(obj.strictString("tokensUsageStatus")) ?: return null
    } else {
        null
    }

    val sessionTokensUsed = if (obj.containsKey("sessionTokensUsed") && obj["sessionTokensUsed"] !is JsonNull) {
        obj.strictLong("sessionTokensUsed")?.takeIf { it >= 0L } ?: return null
    } else {
        null
    }

    val activity = if (obj.containsKey("activity") && obj["activity"] !is JsonNull) {
        parseActivity(obj["activity"]!!) ?: return null
    } else {
        null
    }

    val communication = obj["communication"]?.takeIf { it !is JsonNull }

    return ActiveAgentRecord(
        version = 1,
        pid = pid,
        sessionId = sessionId,
        workspaceRoot = workspaceRoot,
        projectName = projectName,
        provider = provider,
        model = model,
        mode = mode,
        status = status,
        startedAt = startedAt,
        updatedAt = updatedAt,
        messageCount = messageCount,
        contextPercent = contextPercent,
        tokensUsed = tokensUsed,
        tokensUsageStatus = tokensUsageStatus,
        sessionTokensUsed = sessionTokensUsed,
        activity = activity,
        communication = communication,
    )
}

private fun parseActivity(element: JsonElement): ActiveAgentActivity? {
    val obj = element as? JsonObject ?: return null
    val phase = ActiveAgentPhase.fromCliValue(obj.strictString("phase")) ?: return null
    val pathsWritten = obj.strictStringList("pathsWritten")?.take(MAX_ACTIVITY_PATHS) ?: return null

    val claims = if (obj.containsKey("claims") && obj["claims"] !is JsonNull) {
        obj.strictStringList("claims")?.take(MAX_ACTIVITY_PATHS) ?: return null
    } else {
        null
    }
    val instruction = if (obj.containsKey("instruction") && obj["instruction"] !is JsonNull) {
        obj.strictString("instruction")?.let(::sanitizeActivityText) ?: return null
    } else {
        null
    }
    val command = if (obj.containsKey("command") && obj["command"] !is JsonNull) {
        obj.strictString("command")?.let(::sanitizeActivityText) ?: return null
    } else {
        null
    }
    val headRef = if (obj.containsKey("headRef") && obj["headRef"] !is JsonNull) {
        val hr = obj["headRef"] as? JsonObject ?: return null
        val branchElem = hr["branch"] ?: return null
        val branch = when (branchElem) {
            is JsonNull -> null
            is JsonPrimitive -> if (branchElem.isString) branchElem.content else return null
            else -> return null
        }
        val sha = hr.strictString("sha") ?: return null
        ActiveAgentHeadRef(branch = branch, sha = sha)
    } else {
        null
    }

    return ActiveAgentActivity(
        phase = phase,
        instruction = instruction,
        command = command,
        pathsWritten = pathsWritten,
        claims = claims,
        headRef = headRef,
    )
}

public fun interface ActiveAgentReader {
    public suspend fun listActive(
        workspaceRoot: String?,
        ownSessionId: String?,
    ): List<ActiveAgentRecord>
}

/**
 * Read-only view of CLI-3's active-agent registry (`~/.autohand/active-agents`).
 */
public class ActiveAgentRegistryReader(
    private val directory: Path,
    private val now: () -> Instant = Instant::now,
    private val isPidAlive: (Long) -> Boolean = ::defaultIsProcessAlive,
) : ActiveAgentReader {

    public constructor(
        directory: String,
        now: () -> Instant = Instant::now,
        isPidAlive: (Long) -> Boolean = ::defaultIsProcessAlive,
    ) : this(Paths.get(directory), now, isPidAlive)

    override suspend fun listActive(
        workspaceRoot: String?,
        ownSessionId: String?,
    ): List<ActiveAgentRecord> = withContext(Dispatchers.IO) {
        if (!Files.exists(directory)) return@withContext emptyList()
        val files = try {
            Files.list(directory).use { stream ->
                stream.filter { it.extension.equals("json", ignoreCase = true) }.toList()
            }
        } catch (_: NoSuchFileException) {
            return@withContext emptyList()
        } catch (e: Exception) {
            throw ActiveAgentRegistryReadException(directory.toString(), e)
        }

        val normalizedWorkspace = workspaceRoot?.let { Paths.get(it).toAbsolutePath().normalize() }
        val records = coroutineScope {
            files.map { file -> async { readRecord(file) } }.awaitAll()
        }

        records
            .filterNotNull()
            .filter { ownSessionId == null || it.sessionId != ownSessionId }
            .filter {
                normalizedWorkspace == null ||
                    Paths.get(it.workspaceRoot).toAbsolutePath().normalize() == normalizedWorkspace
            }
            .sortedWith(ACTIVE_AGENT_COMPARATOR)
    }

    private fun readRecord(filePath: Path): ActiveAgentRecord? {
        val content = try {
            Files.readString(filePath)
        } catch (_: NoSuchFileException) {
            return null
        } catch (e: Exception) {
            throw ActiveAgentRegistryReadException(filePath.toString(), e)
        }
        val element = try {
            AutohandAgentSdk.JsonCodec.parseToJsonElement(content)
        } catch (_: Exception) {
            return null
        }
        val record = parseActiveAgentRecord(element) ?: return null
        if (isStale(record)) return null
        return record
    }

    private fun isStale(record: ActiveAgentRecord): Boolean {
        if (!isPidAlive(record.pid)) return true
        val updated = runCatching { Instant.parse(record.updatedAt) }.getOrNull() ?: return true
        return now().toEpochMilli() - updated.toEpochMilli() > ACTIVE_AGENT_STALE_MS
    }

    internal companion object {
        val ACTIVE_AGENT_COMPARATOR: Comparator<ActiveAgentRecord> = Comparator { left, right ->
            val leftMillis = runCatching { Instant.parse(left.updatedAt).toEpochMilli() }.getOrDefault(0L)
            val rightMillis = runCatching { Instant.parse(right.updatedAt).toEpochMilli() }.getOrDefault(0L)
            val diff = rightMillis.compareTo(leftMillis)
            if (diff != 0) diff else left.sessionId.compareTo(right.sessionId)
        }
    }
}

private fun defaultIsProcessAlive(pid: Long): Boolean =
    runCatching { ProcessHandle.of(pid).map { it.isAlive }.orElse(false) }.getOrDefault(false)

private fun JsonObject.strictString(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return if (prim.isString) prim.content else null
}

private fun JsonObject.strictInt(key: String): Int? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    return prim.intOrNull
}

private fun JsonObject.strictLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    return prim.longOrNull
}

private fun JsonObject.strictDouble(key: String): Double? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString || prim.booleanOrNull != null) return null
    return prim.doubleOrNull
}

private fun JsonObject.strictIsoTimestamp(key: String): String? {
    val str = strictString(key) ?: return null
    return if (runCatching { Instant.parse(str) }.isSuccess) str else null
}

private fun JsonObject.strictStringList(key: String): List<String>? {
    val arr = this[key] as? JsonArray ?: return null
    val result = ArrayList<String>(arr.size)
    for (item in arr) {
        val prim = item as? JsonPrimitive ?: return null
        if (!prim.isString) return null
        result.add(prim.content)
    }
    return result
}
