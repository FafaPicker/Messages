package org.fossify.messages.extensions

import com.google.android.mms.pdu_alt.CharacterSets
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class SnippetDecodingTest {
    @Test
    fun decodesUtf8BytesStoredAsLatin1() {
        val original = "年终大促优惠活动通知"
        val mojibake = String(original.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)

        assertEquals(original, decodeThreadSnippet(mojibake, CharacterSets.UTF_8))
    }

    @Test
    fun preservesAlreadyDecodedUnicodeText() {
        val original = "年终大促优惠活动通知"

        assertEquals(original, decodeThreadSnippet(original, CharacterSets.UTF_8))
    }

    @Test
    fun skipsDecodingForAnyAsciiAndLatin1Charsets() {
        val latin1Text = "Café ¥100"

        assertEquals(latin1Text, decodeThreadSnippet(latin1Text, CharacterSets.ANY_CHARSET))
        assertEquals(latin1Text, decodeThreadSnippet(latin1Text, CharacterSets.US_ASCII))
        assertEquals(latin1Text, decodeThreadSnippet(latin1Text, CharacterSets.ISO_8859_1))
    }

    @Test
    fun fallsBackOnInvalidUtf8ByteSequence() {
        val invalidUtf8AsLatin1 = "Caf\u00E9 \u00A5100"

        assertEquals(invalidUtf8AsLatin1, decodeThreadSnippet(invalidUtf8AsLatin1, CharacterSets.UTF_8))
    }

    @Test
    fun decodesGbkBytesAndHandlesUnknownCharset() {
        val original = "彩信测试标题"
        val gbkMojibake = String(original.toByteArray(Charset.forName("GBK")), Charsets.ISO_8859_1)
        val gbkMibEnum = 113
        val unknownMibEnum = 99999

        assertEquals(original, decodeThreadSnippet(gbkMojibake, gbkMibEnum))
        assertEquals(gbkMojibake, decodeThreadSnippet(gbkMojibake, unknownMibEnum))
    }
}
