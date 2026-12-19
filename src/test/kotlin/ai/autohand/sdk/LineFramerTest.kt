package ai.autohand.sdk

import ai.autohand.sdk.transport.LineFramer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class LineFramerTest {

    @Test
    fun `frames lines split across arbitrary single-byte and multi-byte UTF-8 boundaries`() {
        val original = listOf(
            """{"id":1,"text":"Hello 🚀 Autohand — привет — こんにちは"}""",
            """{"id":2,"text":"Line with CRLF"}""",
            """{"id":3,"text":"Third line"}""",
        )
        val wire = "${original[0]}\n${original[1]}\r\n${original[2]}\n".toByteArray(StandardCharsets.UTF_8)

        val framer = LineFramer(initialCapacity = 16)
        val actual = ArrayList<String>()
        // Feed 3 bytes at a time to split 4-byte UTF-8 emojis and force repeated compactions
        var offset = 0
        while (offset < wire.size) {
            val len = minOf(3, wire.size - offset)
            framer.feed(wire, offset, len) { actual.add(it) }
            offset += len
        }
        framer.flushTrailingLine { actual.add(it) }

        assertEquals(original, actual)
    }

    @Test
    fun `frames multi-megabyte JSON-RPC payloads without truncation`() {
        val largePayload = "x".repeat(512 * 1024)
        val line1 = """{"jsonrpc":"2.0","id":1,"result":{"diff":"$largePayload"}}"""
        val line2 = """{"jsonrpc":"2.0","id":2,"result":{"ok":true}}"""
        val bytes = "$line1\n$line2\n".toByteArray(StandardCharsets.UTF_8)

        val framer = LineFramer(initialCapacity = 1024)
        val lines = ArrayList<String>()
        framer.forEachLine(ByteArrayInputStream(bytes)) { lines.add(it) }

        assertEquals(2, lines.size)
        assertEquals(line1, lines[0])
        assertEquals(line2, lines[1])
    }

    @Test
    fun `flushes trailing unterminated line at EOF`() {
        val raw = """{"jsonrpc":"2.0","error":{"code":-32011,"message":"Auth required"},"id":null}"""
        val lines = ArrayList<String>()
        LineFramer().forEachLine(ByteArrayInputStream(raw.toByteArray(StandardCharsets.UTF_8))) {
            lines.add(it)
        }
        assertEquals(listOf(raw), lines)
    }
}
