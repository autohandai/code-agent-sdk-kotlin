package ai.autohand.sdk.transport

import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * High-performance, zero-quadratic-copy UTF-8 NDJSON line framer.
 *
 * Uses a reusable `ByteArray` buffer with `readOffset` and `writeOffset` cursors, compacting
 * via `System.arraycopy` only when `readOffset >= COMPACT_THRESHOLD && readOffset * 2 >= writeOffset`.
 * Arbitrarily multi-megabyte JSON-RPC lines (`getMessages`, `swarm.diff`, large tool outputs) are
 * framed in O(N) time without per-byte allocations.
 */
public class LineFramer(
    initialCapacity: Int = DEFAULT_INITIAL_CAPACITY,
) {
    private var buffer: ByteArray = ByteArray(initialCapacity.coerceAtLeast(1024))
    private var readOffset: Int = 0
    private var writeOffset: Int = 0
    private var scanOffset: Int = 0

    /**
     * Reads chunks from [input] and invokes [onLine] for every complete UTF-8 line until EOF.
     */
    public fun forEachLine(input: InputStream, onLine: (String) -> Unit) {
        val chunk = ByteArray(READ_CHUNK_SIZE)
        while (true) {
            val bytesRead = input.read(chunk)
            if (bytesRead < 0) {
                flushTrailingLine(onLine)
                return
            }
            if (bytesRead == 0) continue
            feed(chunk, 0, bytesRead, onLine)
        }
    }

    /**
     * Feeds [length] bytes starting at [offset] in [src] and emits any complete lines to [onLine].
     */
    public fun feed(src: ByteArray, offset: Int, length: Int, onLine: (String) -> Unit) {
        if (length <= 0) return
        ensureWritable(length)
        System.arraycopy(src, offset, buffer, writeOffset, length)
        writeOffset += length

        while (scanOffset < writeOffset) {
            val newlineIdx = findNewline(buffer, scanOffset, writeOffset)
            if (newlineIdx < 0) {
                scanOffset = writeOffset
                break
            }
            var lineEnd = newlineIdx
            if (lineEnd > readOffset && buffer[lineEnd - 1] == '\r'.code.toByte()) {
                lineEnd--
            }
            val lineLen = lineEnd - readOffset
            val line = if (lineLen == 0) {
                ""
            } else {
                String(buffer, readOffset, lineLen, StandardCharsets.UTF_8)
            }
            readOffset = newlineIdx + 1
            scanOffset = readOffset
            onLine(line)
        }

        maybeCompact()
    }

    /**
     * Flushes any trailing non-empty unterminated bytes at EOF.
     */
    public fun flushTrailingLine(onLine: (String) -> Unit) {
        var end = writeOffset
        if (end > readOffset && buffer[end - 1] == '\r'.code.toByte()) {
            end--
        }
        val len = end - readOffset
        val start = readOffset
        readOffset = 0
        writeOffset = 0
        scanOffset = 0
        if (len > 0) {
            onLine(String(buffer, start, len, StandardCharsets.UTF_8))
        }
    }

    public fun reset() {
        readOffset = 0
        writeOffset = 0
        scanOffset = 0
    }

    private fun findNewline(bytes: ByteArray, from: Int, to: Int): Int {
        for (i in from until to) {
            if (bytes[i] == '\n'.code.toByte()) return i
        }
        return -1
    }

    private fun ensureWritable(needed: Int) {
        val availableAtTail = buffer.size - writeOffset
        if (availableAtTail >= needed) return

        val unread = writeOffset - readOffset
        if (unread + needed <= buffer.size) {
            compactNow()
            return
        }

        var newCapacity = buffer.size
        val required = unread + needed
        while (newCapacity < required) {
            newCapacity = (newCapacity * 2).coerceAtLeast(required)
        }
        val next = ByteArray(newCapacity)
        if (unread > 0) {
            System.arraycopy(buffer, readOffset, next, 0, unread)
        }
        scanOffset -= readOffset
        readOffset = 0
        writeOffset = unread
        buffer = next
    }

    private fun maybeCompact() {
        if (readOffset == writeOffset) {
            readOffset = 0
            writeOffset = 0
            scanOffset = 0
            return
        }
        if (readOffset >= COMPACT_THRESHOLD && readOffset * 2 >= writeOffset) {
            compactNow()
        }
    }

    private fun compactNow() {
        val unread = writeOffset - readOffset
        if (unread > 0 && readOffset > 0) {
            System.arraycopy(buffer, readOffset, buffer, 0, unread)
        }
        scanOffset -= readOffset
        readOffset = 0
        writeOffset = unread
    }

    public companion object {
        public const val DEFAULT_INITIAL_CAPACITY: Int = 64 * 1024
        private const val READ_CHUNK_SIZE: Int = 32 * 1024
        private const val COMPACT_THRESHOLD: Int = 8 * 1024
    }
}
