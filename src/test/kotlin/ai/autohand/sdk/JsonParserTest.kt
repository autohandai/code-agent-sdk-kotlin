package ai.autohand.sdk

import ai.autohand.sdk.sdk.JsonParser
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsonParserTest {

    @Serializable
    data class ReleaseReport(
        val summary: String,
        val ready: Boolean,
        val risks: List<String> = emptyList(),
    )

    @Test
    fun `parses direct JSON into serializable data class`() {
        val raw = """{"summary":"All checks green","ready":true,"risks":["none"]}"""
        val report = JsonParser.parseJsonText<ReleaseReport>(raw)
        assertEquals("All checks green", report.summary)
        assertTrue(report.ready)
        assertEquals(listOf("none"), report.risks)
    }

    @Test
    fun `extracts fenced markdown JSON block`() {
        val raw = """
            Here is the structured assessment:
            ```json
            {
              "summary": "Fenced payload",
              "ready": false,
              "risks": ["missing secret"]
            }
            ```
        """.trimIndent()
        val report = JsonParser.parseJsonText<ReleaseReport>(raw)
        assertEquals("Fenced payload", report.summary)
        assertEquals(listOf("missing secret"), report.risks)
    }

    @Test
    fun `extracts embedded JSON ignoring braces inside quoted strings`() {
        val raw = """Commentary before {"summary":"Contains {nested} and \"quoted }\" safely","ready":true} trailing text."""
        val report = JsonParser.parseJsonText<ReleaseReport>(raw)
        assertEquals("Contains {nested} and \"quoted }\" safely", report.summary)
        assertTrue(report.ready)
    }

    @Test
    fun `throws StructuredOutputException with rawResponse on invalid output`() {
        val raw = "I could not produce JSON."
        val err = assertThrows(StructuredOutputException::class.java) {
            JsonParser.parseJsonText<ReleaseReport>(raw)
        }
        assertEquals(raw, err.rawResponse)
    }
}
