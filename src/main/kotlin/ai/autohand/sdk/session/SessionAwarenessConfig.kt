package ai.autohand.sdk.session

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.SessionAwarenessConfigException
import ai.autohand.sdk.types.AutohandEnvVars
import ai.autohand.sdk.types.SessionAwarenessTier
import ai.autohand.sdk.types.expandHomePath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Comparator

private val CONFIG_FILENAMES: List<String> = listOf(
    "config.toml",
    "config.yaml",
    "config.yml",
    "config.json",
)

public data class PreparedSessionAwarenessConfig(
    public val configPath: Path,
    public val cleanup: suspend () -> Unit,
)

/**
 * Builds a private, short-lived `0700`/`0600` CLI config directory with `sessions.awareness` overlaid.
 */
public suspend fun prepareSessionAwarenessConfig(
    awareness: SessionAwarenessTier,
    configPath: String? = null,
    environment: Map<String, String> = emptyMap(),
    envVars: AutohandEnvVars? = null,
    systemEnv: Map<String, String> = System.getenv(),
): PreparedSessionAwarenessConfig = withContext(Dispatchers.IO) {
    val originalPath = resolveBaseConfigPath(configPath, environment, envVars, systemEnv)
    val originalJson = if (originalPath == null) {
        JsonObject(emptyMap())
    } else {
        parseConfigFileAsJson(originalPath)
    }

    val existingSessions = originalJson["sessions"] as? JsonObject ?: JsonObject(emptyMap())
    val mergedSessions = buildJsonObject {
        existingSessions.forEach { (k, v) -> put(k, v) }
        put("awareness", JsonPrimitive(awareness.cliValue))
    }
    val mergedRoot = buildJsonObject {
        originalJson.forEach { (k, v) -> put(k, v) }
        put("sessions", mergedSessions)
    }

    val tempDir = Files.createTempDirectory("autohand-sdk-session-")
    setPosixSafe(tempDir, "rwx------")
    val outFile = tempDir.resolve("config.json")
    val encoded = AutohandAgentSdk.JsonCodec.encodeToString(JsonObject.serializer(), mergedRoot) + "\n"
    Files.writeString(outFile, encoded)
    setPosixSafe(outFile, "rw-------")

    PreparedSessionAwarenessConfig(
        configPath = outFile,
        cleanup = {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Files.exists(tempDir)) {
                        Files.walk(tempDir).use { walk ->
                            walk.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                        }
                    }
                }
            }
        },
    )
}

private fun resolveBaseConfigPath(
    explicitConfigPath: String?,
    environment: Map<String, String>,
    envVars: AutohandEnvVars?,
    systemEnv: Map<String, String>,
): Path? {
    val explicit = explicitConfigPath?.takeIf { it.isNotBlank() }
        ?: envVars?.autohandConfig?.takeIf { it.isNotBlank() }
        ?: environment["AUTOHAND_CONFIG"]?.takeIf { it.isNotBlank() }
        ?: systemEnv["AUTOHAND_CONFIG"]?.takeIf { it.isNotBlank() }

    if (explicit != null) {
        val resolved = expandHomePath(explicit)
        if (!Files.isRegularFile(resolved)) {
            throw SessionAwarenessConfigException(
                "Failed to prepare session awareness from config: $resolved",
                configPath = resolved.toString(),
            )
        }
        val parent = resolved.parent
        if (parent != null) {
            assertNoDuplicateConfigFiles(parent)
        }
        return resolved
    }

    val homeRaw = envVars?.autohandHome?.takeIf { it.isNotBlank() }
        ?: environment["AUTOHAND_HOME"]?.takeIf { it.isNotBlank() }
        ?: systemEnv["AUTOHAND_HOME"]?.takeIf { it.isNotBlank() }
        ?: "~/.autohand"

    val homeDir = expandHomePath(homeRaw)
    val existing = findConfigFiles(homeDir)
    if (existing.size > 1) {
        val names = existing.map { it.fileName.toString() }.sorted().joinToString(", ")
        throw SessionAwarenessConfigException(
            "Failed to prepare session awareness from config: $homeDir (multiple config files found: $names)",
            configPath = homeDir.toString(),
        )
    }
    return existing.firstOrNull()
}

private fun assertNoDuplicateConfigFiles(directory: Path) {
    val existing = findConfigFiles(directory)
    if (existing.size > 1) {
        val names = existing.map { it.fileName.toString() }.sorted().joinToString(", ")
        throw SessionAwarenessConfigException(
            "Failed to prepare session awareness from config: $directory (multiple config files found: $names)",
            configPath = directory.toString(),
        )
    }
}

private fun findConfigFiles(directory: Path): List<Path> {
    if (!Files.isDirectory(directory)) return emptyList()
    return CONFIG_FILENAMES.map { directory.resolve(it) }.filter { Files.isRegularFile(it) }
}

private fun parseConfigFileAsJson(path: Path): JsonObject {
    val ext = path.fileName.toString().substringAfterLast('.', "").lowercase()
    if (ext != "json") {
        throw SessionAwarenessConfigException(
            "Failed to prepare session awareness from config: $path (unsupported non-JSON overlay format .$ext; prefer RunSettingsEnvelope for TOML/YAML bases)",
            configPath = path.toString(),
        )
    }
    return try {
        val text = Files.readString(path)
        val parsed = AutohandAgentSdk.JsonCodec.parseToJsonElement(text)
        parsed as? JsonObject ?: throw IllegalArgumentException("config root must be an object")
    } catch (e: Exception) {
        throw SessionAwarenessConfigException(
            "Failed to prepare session awareness from config: $path",
            configPath = path.toString(),
            cause = e,
        )
    }
}

private fun setPosixSafe(path: Path, perms: String) {
    runCatching {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(perms))
    }
}
