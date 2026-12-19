package ai.autohand.sdk.transport

import ai.autohand.sdk.AutohandAgentSdk
import ai.autohand.sdk.RequestTimeoutException
import ai.autohand.sdk.RpcError
import ai.autohand.sdk.RpcException
import ai.autohand.sdk.TransportException
import ai.autohand.sdk.session.PreparedSessionAwarenessConfig
import ai.autohand.sdk.session.prepareSessionAwarenessConfig
import ai.autohand.sdk.types.SdkConfig
import ai.autohand.sdk.types.SkillScope
import ai.autohand.sdk.types.expandHomePath
import ai.autohand.sdk.types.getSkillName
import ai.autohand.sdk.types.getSkillPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Coroutine-native NDJSON / JSON-RPC 2.0 subprocess transport for the Autohand CLI.
 *
 * Features:
 * - Zero polling sleeps: `CompletableDeferred` request map + `Process.onExit()` non-blocking await.
 * - O(N) cursor-compacted UTF-8 line framing ([LineFramer]).
 * - Captures pre-flight null-ID JSON-RPC error objects (`-32010` / `-32011`) emitted before CLI exit.
 * - Generation-isolated reader coroutines so restart cycles cannot leak stale EOF events.
 */
public class Transport(
    public val config: SdkConfig = SdkConfig(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Closeable, AutoCloseable {

    private data class PendingRequest(
        val method: String,
        val deferred: CompletableDeferred<JsonElement>,
    )

    private val lifecycleMutex = Mutex()
    private val writeMutex = Mutex()
    private val requestIdSeq = AtomicLong(0L)
    private val generationSeq = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<String, PendingRequest>()
    private val stderrLock = Any()
    private val stderrRing = ArrayDeque<String>(STDERR_RING_LIMIT)

    @Volatile
    private var transportScope: CoroutineScope? = null

    @Volatile
    private var process: Process? = null

    @Volatile
    private var stdinWriter: BufferedWriter? = null

    @Volatile
    private var activeGeneration: Long = 0L

    @Volatile
    private var startupRpcError: RpcError? = null

    @Volatile
    private var lastTerminationError: TransportException? = null

    @Volatile
    private var stdoutClosedDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var preparedSessionConfig: PreparedSessionAwarenessConfig? = null

    @Volatile
    private var notificationHandler: ((method: String, params: JsonElement) -> Unit)? = null

    @Volatile
    private var terminationHandler: ((TransportException) -> Unit)? = null

    public val isRunning: Boolean
        get() {
            val current = process
            return current != null && current.isAlive
        }

    public val pid: Long?
        get() = process?.takeIf { it.isAlive }?.pid()

    public val generation: Long
        get() = activeGeneration

    public fun onNotification(handler: (method: String, params: JsonElement) -> Unit) {
        notificationHandler = handler
    }

    public fun onTermination(handler: (TransportException) -> Unit) {
        terminationHandler = handler
    }

    /**
     * Spawns the Autohand CLI in `--mode rpc` and begins reading stdout/stderr on [ioDispatcher].
     */
    public suspend fun start() {
        lifecycleMutex.withLock {
            if (isRunning) return

            cleanupSessionConfigLocked()
            val cwdPath = Paths.get(config.cwd).toAbsolutePath().normalize()
            copySkillFilesIfNeeded(cwdPath)

            val sessionOverlay = config.sessions?.awareness?.let { tier ->
                if (config.runSettings?.sessions?.awareness != null) {
                    null
                } else {
                    prepareSessionAwarenessConfig(
                        awareness = tier,
                        configPath = config.configPath,
                        environment = config.environment,
                        envVars = config.envVars,
                    )
                }
            }
            preparedSessionConfig = sessionOverlay

            val resolvedCli = resolveCliPath()
            val cliArgs = config.buildCliArgs(
                overrideConfigPath = sessionOverlay?.configPath?.toString(),
            )
            val command = ArrayList<String>(1 + cliArgs.size)
            command.add(resolvedCli)
            command.addAll(cliArgs)

            if (config.debug) {
                System.err.println("[autohand-kotlin-sdk] starting: ${command.joinToString(" ")}")
                System.err.println("[autohand-kotlin-sdk] cwd: $cwdPath")
            }

            synchronized(stderrLock) {
                stderrRing.clear()
            }
            startupRpcError = null
            lastTerminationError = null

            val spawned = withContext(ioDispatcher) {
                val pb = ProcessBuilder(command)
                pb.directory(cwdPath.toFile())
                pb.environment().putAll(config.buildProcessEnvironment())
                try {
                    pb.start()
                } catch (e: IOException) {
                    sessionOverlay?.cleanup?.invoke()
                    preparedSessionConfig = null
                    throw TransportException("Failed to start Autohand CLI ('$resolvedCli'): ${e.message}", e)
                }
            }

            val gen = generationSeq.incrementAndGet()
            activeGeneration = gen
            process = spawned
            val stdoutDone = CompletableDeferred<Unit>()
            stdoutClosedDeferred = stdoutDone
            stdinWriter = BufferedWriter(OutputStreamWriter(spawned.outputStream, StandardCharsets.UTF_8))

            val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
            transportScope = scope
            scope.launch { readStdoutLoop(spawned, gen, stdoutDone) }
            scope.launch { readStderrLoop(spawned, gen) }
        }
    }

    /**
     * Sends a JSON-RPC 2.0 request and suspends until the matching response arrives or [timeoutMs] elapses.
     */
    public suspend fun request(
        method: String,
        params: JsonElement = EMPTY_JSON_OBJECT,
        timeoutMs: Long = config.timeoutMs,
    ): JsonElement {
        startupRpcError?.let { err ->
            throw RpcException(method, err)
        }
        if (!isRunning) {
            awaitStartupStdoutDrain()
            startupRpcError?.let { err ->
                throw RpcException(method, err)
            }
            lastTerminationError?.let { term ->
                term.rpcError?.let { throw RpcException(method, it) }
                throw term
            }
            throw TransportException("Autohand CLI process is not running. Call start() before sending RPC requests.")
        }

        val id = requestIdSeq.incrementAndGet()
        val idKey = id.toString()
        val deferred = CompletableDeferred<JsonElement>()
        val pending = PendingRequest(method, deferred)
        pendingRequests[idKey] = pending

        // Double-check after registration so we never race with sudden process exit
        startupRpcError?.let { err ->
            pendingRequests.remove(idKey, pending)
            throw RpcException(method, err)
        }
        if (!isRunning && !deferred.isCompleted) {
            pendingRequests.remove(idKey, pending)
            awaitStartupStdoutDrain()
            startupRpcError?.let { throw RpcException(method, it) }
            val term = lastTerminationError
            if (term?.rpcError != null) throw RpcException(method, term.rpcError)
            throw term ?: TransportException("Autohand CLI exited before sending $method.${stderrSuffix()}")
        }

        val payload = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("method", JsonPrimitive(method))
            put("params", params)
            put("id", JsonPrimitive(id))
        }
        val serialized = AutohandAgentSdk.JsonCodec.encodeToString(JsonObject.serializer(), payload)

        try {
            writeLine(serialized)
        } catch (writeErr: Throwable) {
            pendingRequests.remove(idKey, pending)
            awaitStartupStdoutDrain()
            startupRpcError?.let { throw RpcException(method, it) }
            lastTerminationError?.rpcError?.let { throw RpcException(method, it) }
            throw if (writeErr is TransportException) writeErr else TransportException(
                "Failed to write JSON-RPC request '$method': ${writeErr.message}",
                writeErr,
            )
        }

        return try {
            withTimeout(timeoutMs) {
                deferred.await()
            }
        } catch (_: TimeoutCancellationException) {
            throw RequestTimeoutException(method, timeoutMs)
        } finally {
            pendingRequests.remove(idKey, pending)
        }
    }

    /**
     * Writes a single NDJSON line atomically to the CLI's stdin.
     */
    public suspend fun writeLine(line: String) {
        writeMutex.withLock {
            val writer = stdinWriter
            if (!isRunning || writer == null) {
                val term = lastTerminationError
                if (term?.rpcError != null) {
                    throw TransportException(term.message ?: "Autohand CLI exited.", term, term.rpcError)
                }
                throw TransportException("Autohand CLI process is not running.${stderrSuffix()}")
            }
            withContext(ioDispatcher) {
                try {
                    writer.write(line)
                    writer.newLine()
                    writer.flush()
                } catch (e: IOException) {
                    throw TransportException("Failed to write to Autohand CLI stdin.${stderrSuffix()}", e, startupRpcError)
                }
            }
        }
    }

    /**
     * Returns the bounded tail of recent non-empty stderr lines emitted by the CLI.
     */
    public fun getStderrTail(): String = synchronized(stderrLock) {
        stderrRing.joinToString("\n")
    }

    /**
     * Awaits stdout EOF drain if the CLI process has already exited and throws [RpcException]
     * if CLI-3 emitted a pre-flight null-ID JSON-RPC startup error.
     */
    public suspend fun checkStartupFailure(method: String = "startup") {
        startupRpcError?.let { throw RpcException(method, it) }
        if (!isRunning) {
            awaitStartupStdoutDrain()
            startupRpcError?.let { throw RpcException(method, it) }
            lastTerminationError?.rpcError?.let { throw RpcException(method, it) }
        }
    }

    /**
     * Gracefully stops the CLI subprocess (`SIGTERM`, escalating to `SIGKILL` after 2s) and releases resources.
     */
    public suspend fun stop() {
        lifecycleMutex.withLock {
            val scope = transportScope
            transportScope = null
            val currentProcess = process
            process = null

            val stoppedErr = TransportException("Autohand CLI process stopped.")
            failAllPendingRequests(stoppedErr)

            writeMutex.withLock {
                val writer = stdinWriter
                stdinWriter = null
                if (writer != null) {
                    withContext(ioDispatcher) {
                        runCatching { writer.close() }
                    }
                }
            }

            if (currentProcess != null && currentProcess.isAlive) {
                currentProcess.destroy()
                val exitedGracefully = awaitProcessExit(currentProcess, PROCESS_STOP_GRACE_MS)
                if (!exitedGracefully && currentProcess.isAlive) {
                    currentProcess.destroyForcibly()
                    awaitProcessExit(currentProcess, PROCESS_STOP_GRACE_MS)
                }
            }

            scope?.cancel()
            stdoutClosedDeferred?.complete(Unit)
            stdoutClosedDeferred = null
            cleanupSessionConfigLocked()
        }
    }

    override fun close() {
        runBlocking {
            stop()
        }
    }

    private suspend fun cleanupSessionConfigLocked() {
        val prepared = preparedSessionConfig
        preparedSessionConfig = null
        prepared?.cleanup?.invoke()
    }

    private fun readStdoutLoop(cliProcess: Process, expectedGen: Long, stdoutDone: CompletableDeferred<Unit>) {
        var loopError: Throwable? = null
        try {
            val framer = LineFramer()
            cliProcess.inputStream.use { input ->
                framer.forEachLine(input) { line ->
                    if (activeGeneration != expectedGen) return@forEachLine
                    handleStdoutLine(line)
                }
            }
        } catch (e: Throwable) {
            loopError = e
        } finally {
            try {
                if (activeGeneration == expectedGen && process === cliProcess) {
                    val rpcErr = startupRpcError
                    val message = buildString {
                        if (rpcErr != null) {
                            append("Autohand CLI startup RPC error (${rpcErr.code}): ${rpcErr.message}")
                        } else if (loopError != null) {
                            append("Autohand CLI stdout closed: ${loopError.message}")
                        } else {
                            append("Autohand CLI transport closed before returning a JSON-RPC response.")
                        }
                        append(stderrSuffix())
                    }
                    val termException = TransportException(message, loopError, rpcErr)
                    lastTerminationError = termException
                    failAllPendingRequests(termException)
                    terminationHandler?.invoke(termException)
                }
            } finally {
                stdoutDone.complete(Unit)
            }
        }
    }

    private suspend fun awaitStartupStdoutDrain() {
        val done = stdoutClosedDeferred ?: return
        kotlinx.coroutines.withTimeoutOrNull(STARTUP_DRAIN_MS) {
            done.await()
        }
    }

    private fun readStderrLoop(cliProcess: Process, expectedGen: Long) {
        try {
            val framer = LineFramer(initialCapacity = 8 * 1024)
            cliProcess.errorStream.use { errorStream ->
                framer.forEachLine(errorStream) { line ->
                    if (activeGeneration != expectedGen) return@forEachLine
                    if (line.isNotBlank()) {
                        rememberStderr(line)
                        if (config.debug) {
                            System.err.println("[autohand-cli] $line")
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Ignored on process shutdown
        }
    }

    private fun handleStdoutLine(line: String) {
        if (line.isBlank()) return
        val element = try {
            AutohandAgentSdk.JsonCodec.parseToJsonElement(line)
        } catch (_: Exception) {
            if (config.debug) {
                System.err.println("[autohand-kotlin-sdk] ignoring non-JSON stdout line: $line")
            }
            return
        }
        val obj = element as? JsonObject ?: return

        val hasId = obj.containsKey("id")
        val idElem = obj["id"]

        // Handle CLI-3 pre-flight null-ID JSON-RPC error (`{"jsonrpc":"2.0","error":{...},"id":null}`)
        if (hasId && idElem is JsonNull) {
            val errElem = obj["error"]
            if (errElem != null && errElem !is JsonNull) {
                val rpcErr = parseRpcError(errElem)
                startupRpcError = rpcErr
                val term = TransportException(
                    "Autohand CLI startup error (${rpcErr.code}): ${rpcErr.message}${stderrSuffix()}",
                    rpcError = rpcErr,
                )
                lastTerminationError = term
                failAllPendingRequests(term)
            }
            return
        }

        if (hasId && idElem != null) {
            val idKey = (idElem as? JsonPrimitive)?.contentOrNull ?: return
            val pending = pendingRequests.remove(idKey) ?: return
            if (obj.containsKey("error") && obj["error"] !is JsonNull) {
                val rpcErr = parseRpcError(obj["error"]!!)
                pending.deferred.completeExceptionally(RpcException(pending.method, rpcErr))
            } else if (obj.containsKey("result")) {
                pending.deferred.complete(obj["result"] ?: JsonNull)
            } else {
                pending.deferred.completeExceptionally(
                    TransportException("Malformed JSON-RPC response for ${pending.method}: missing 'result' and 'error'."),
                )
            }
            return
        }

        val method = (obj["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return
        val params = obj["params"] ?: EMPTY_JSON_OBJECT
        notificationHandler?.invoke(method, params)
    }

    private fun parseRpcError(errElem: JsonElement): RpcError {
        val errObj = errElem as? JsonObject
            ?: return RpcError.from(0, "Malformed JSON-RPC error payload: $errElem")
        val code = (errObj["code"] as? JsonPrimitive)?.intOrNull ?: 0
        val message = (errObj["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: "Unknown RPC error"
        val data = errObj["data"]?.takeIf { it !is JsonNull }
        return RpcError.from(code, message, data)
    }

    private fun failAllPendingRequests(failure: TransportException) {
        val entries = pendingRequests.entries.toList()
        for ((id, pending) in entries) {
            if (pendingRequests.remove(id, pending)) {
                val ex = failure.rpcError?.let { RpcException(pending.method, it) }
                    ?: TransportException("${failure.message} (pending RPC: ${pending.method})", failure.cause, failure.rpcError)
                pending.deferred.completeExceptionally(ex)
            }
        }
    }

    private fun rememberStderr(line: String) {
        synchronized(stderrLock) {
            if (stderrRing.size >= STDERR_RING_LIMIT) {
                stderrRing.removeFirst()
            }
            stderrRing.addLast(line)
        }
    }

    private fun stderrSuffix(): String {
        val tail = getStderrTail()
        return if (tail.isEmpty()) "" else "\nRecent CLI stderr:\n$tail"
    }

    private fun resolveCliPath(): String {
        config.cliPath?.takeIf { it.isNotBlank() }?.let { return it }
        System.getenv("AUTOHAND_CLI_PATH")?.takeIf { it.isNotBlank() }?.let { return it }
        return "autohand"
    }

    private suspend fun copySkillFilesIfNeeded(cwdPath: Path) = withContext(ioDispatcher) {
        val refs = config.skillFilesToCopy()
        if (refs.isEmpty()) return@withContext

        val homeRaw = config.envVars?.autohandHome
            ?: config.environment["AUTOHAND_HOME"]
            ?: System.getenv("AUTOHAND_HOME")
            ?: "~/.autohand"
        val userSkillsRoot = expandHomePath(homeRaw).resolve("skills")
        val projectSkillsRoot = cwdPath.resolve(".autohand").resolve("skills")

        for (ref in refs) {
            val rawPath = getSkillPath(ref) ?: continue
            val srcFile = Paths.get(rawPath).let { if (it.isAbsolute) it else cwdPath.resolve(it).normalize() }
            if (!Files.isRegularFile(srcFile)) continue
            val skillName = getSkillName(ref)
            val targetRoot = if (ref.scope == SkillScope.PROJECT) projectSkillsRoot else userSkillsRoot
            val targetDir = targetRoot.resolve(skillName)
            Files.createDirectories(targetDir)
            Files.copy(srcFile, targetDir.resolve("SKILL.md"), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private suspend fun awaitProcessExit(proc: Process, timeoutMs: Long): Boolean {
        if (!proc.isAlive) return true
        return try {
            withTimeout(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val future = proc.onExit()
                    future.whenComplete { _, _ ->
                        if (cont.isActive) cont.resume(true)
                    }
                    cont.invokeOnCancellation {
                        future.cancel(false)
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            !proc.isAlive
        }
    }

    private companion object {
        const val STDERR_RING_LIMIT: Int = 50
        const val PROCESS_STOP_GRACE_MS: Long = 2_000L
        const val STARTUP_DRAIN_MS: Long = 500L
        val EMPTY_JSON_OBJECT: JsonObject = JsonObject(emptyMap())
    }
}
