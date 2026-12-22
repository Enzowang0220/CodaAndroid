// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEditorTest {
    @Test fun typingAndSwitchingTabsDiscardOnlyTheUnconfirmedCandidate() {
        val editor = SearchEditor("周")
        val composing = TextFieldValue("周jie", TextRange(4), TextRange(1, 4))
        editor.edit(composing)
        editor.settle(focused = true)
        assertTrue(editor.composing)
        assertNull(editor.submit())
        assertEquals("周", editor.committed)
        assertEquals(composing, editor.value)
        editor.edit(composing.copy(composition = null))
        editor.edit(composing.copy(composition = null, selection = TextRange(1)))
        assertTrue(editor.composing)
        editor.settle(focused = false)
        assertEquals("周", editor.value.text)
        assertEquals("周", editor.committed)
        assertFalse(editor.composing)
    }

    @Test fun aConfirmedCandidateReachesSearchEvenBeforeTheNextFrame() {
        val editor = SearchEditor()
        editor.edit(TextFieldValue("zhou", composition = TextRange(0, 4)))
        editor.edit(TextFieldValue("周"))
        assertEquals("周", editor.submit())
        editor.edit(TextFieldValue("周jie", composition = TextRange(1, 4)))
        editor.edit(TextFieldValue("周杰"))
        editor.settle(focused = false)
        assertEquals("周杰", editor.committed)
        assertEquals("周杰", editor.submit())
    }

    @Test fun confirmingUnchangedLatinTextCommitsOnlyWhileFocused() {
        val editor = SearchEditor()
        editor.edit(TextFieldValue("Live", composition = TextRange(0, 4)))
        editor.edit(TextFieldValue("Live"))
        assertEquals("", editor.committed)
        editor.settle(focused = true)
        assertEquals("Live", editor.committed)
        assertFalse(editor.composing)
        editor.edit(TextFieldValue("Live band", composition = TextRange(5, 9)))
        editor.edit(TextFieldValue("Live band"))
        assertEquals("Live band", editor.submit())
    }

    @Test fun anImeBatchCanConfirmOneWordAndStartTheNextWithoutEndingComposition() {
        val editor = SearchEditor("听歌")
        editor.edit(TextFieldValue("听zhou歌", composition = TextRange(1, 5)))
        editor.edit(TextFieldValue("听周jie歌", composition = TextRange(2, 5)))
        assertNull(editor.submit())
        editor.settle(focused = false)
        assertEquals("听周歌", editor.committed)
        editor.edit(TextFieldValue("听周歌", selection = TextRange(1, 2)))
        editor.edit(TextFieldValue("听jie歌", composition = TextRange(1, 4)))
        editor.settle(focused = false)
        assertEquals("听周歌", editor.committed)
    }

    @Test fun fieldLimitsNeverSplitASurrogatePairOrTruncateTheImeCandidate() {
        val prefix = "歌".repeat(119)
        val text = prefix + "🎵abc"
        val editor = SearchEditor(prefix)
        editor.edit(TextFieldValue(text, composition = TextRange(119, text.length)))
        assertEquals(text, editor.value.text)
        editor.edit(TextFieldValue(text))
        val confirmed = requireNotNull(editor.submit())
        assertEquals(prefix, confirmed.takeSearchText(120))
        assertEquals(prefix + "🎵", confirmed.takeSearchText(121))
        assertEquals(text, confirmed.takeSearchText(128))
    }

    @Test fun replacingTextClearsTheDraftAndPreservesUtf16Selections() {
        val original = "🎵".repeat(130) + "杰"
        val editor = SearchEditor(original)
        editor.edit(TextFieldValue(original, selection = TextRange(2, 4)))
        assertEquals(TextRange(2, 4), editor.value.selection)
        editor.edit(TextFieldValue("jie", composition = TextRange(0, 3)))
        editor.replace("🎵")
        editor.settle(focused = true)
        assertEquals(TextRange(2), editor.value.selection)
        assertEquals("🎵", editor.submit())
        editor.replace("")
        assertFalse(editor.composing)
        assertEquals("", editor.value.text)
    }
}
