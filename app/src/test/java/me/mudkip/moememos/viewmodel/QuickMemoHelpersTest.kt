package me.mudkip.moememos.viewmodel

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickMemoHelpersTest {

    @Test
    fun appendQuickMemoTag_emptyText_insertsHashAndTrailingSpace() {
        val result = appendQuickMemoTag(TextFieldValue(""), "work")
        assertEquals("#work ", result.text)
        assertEquals(TextRange(result.text.length), result.selection)
    }

    @Test
    fun appendQuickMemoTag_textWithoutTrailingSpace_insertsSeparatingSpace() {
        val result = appendQuickMemoTag(TextFieldValue("Hello"), "work")
        assertEquals("Hello #work ", result.text)
        assertEquals(TextRange(result.text.length), result.selection)
    }

    @Test
    fun appendQuickMemoTag_textWithTrailingWhitespace_doesNotDoubleSpace() {
        val spaceResult = appendQuickMemoTag(TextFieldValue("Hello "), "work")
        assertEquals("Hello #work ", spaceResult.text)
        assertEquals(TextRange(spaceResult.text.length), spaceResult.selection)

        val newlineResult = appendQuickMemoTag(TextFieldValue("Hello\n"), "work")
        assertEquals("Hello\n#work ", newlineResult.text)
        assertEquals(TextRange(newlineResult.text.length), newlineResult.selection)
    }

    @Test
    fun appendQuickMemoTag_normalizesLeadingHashAndIgnoresBlankTag() {
        val hashPrefixed = appendQuickMemoTag(TextFieldValue("Note"), "#ideas/app")
        assertEquals("Note #ideas/app ", hashPrefixed.text)
        assertEquals(TextRange(hashPrefixed.text.length), hashPrefixed.selection)

        val original = TextFieldValue("Keep", TextRange(2))
        assertEquals(original, appendQuickMemoTag(original, "  #  "))
    }
}
