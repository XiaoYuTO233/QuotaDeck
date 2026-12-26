package io.github.xiaoyuto233.quotadeck.ui.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AkSkClipboardParserTest {

    @Test
    fun `parses JSON AccessKey pair`() {
        val raw = """{"AccessKeyId":"LTAI5tAbCdEfGhIj1234","AccessKeySecret":"SecretValue1234567890abcd"}"""
        val parsed = AkSkClipboardParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("LTAI5tAbCdEfGhIj1234", parsed!!.accessKeyId)
        assertEquals("SecretValue1234567890abcd", parsed.accessKeySecret)
    }

    @Test
    fun `parses CSV export from cloud console`() {
        val raw = """
            AccessKey ID,AccessKey Secret
            AKLT1234567890abcdef,SuperSecretKeyValue9876543210
        """.trimIndent()
        val parsed = AkSkClipboardParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("AKLT1234567890abcdef", parsed!!.accessKeyId)
        assertEquals("SuperSecretKeyValue9876543210", parsed.accessKeySecret)
    }

    @Test
    fun `parses plain two-line copy`() {
        val raw = "LTAI5tTwoLineKey123\nTwoLineSecretValue987654321"
        val parsed = AkSkClipboardParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("LTAI5tTwoLineKey123", parsed!!.accessKeyId)
        assertEquals("TwoLineSecretValue987654321", parsed.accessKeySecret)
    }

    @Test
    fun `returns null for unrelated clipboard text`() {
        assertNull(AkSkClipboardParser.parse("hello world"))
    }
}
