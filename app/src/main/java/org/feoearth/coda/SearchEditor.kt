// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** Apply each search field's existing limit to confirmed text at a UTF-16 boundary. */
internal fun String.takeSearchText(limit: Int): String =
    if (length > limit && limit > 0 && this[limit - 1].isHighSurrogate()) take(limit - 1) else take(limit)

/** Keep the IME's editable text and selection out of search requests and saved navigation state. */
internal class SearchEditor(initial: String = "") {
    var value by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set
    var committed by mutableStateOf(initial)
        private set
    var composing by mutableStateOf(false)
        private set

    fun replace(text: String) {
        value = TextFieldValue(text, TextRange(text.length))
        committed = text
        composing = false
    }

    fun edit(next: TextFieldValue) {
        val previous = value
        value = next
        val draft = next.composition
        if (draft != null) {
            // An IME may batch commitText("周") and setComposingText("jie").
            // Preserve confirmed characters when the draft advances within the same edit.
            val before = previous.composition
            if (before != null && draft.min > before.min &&
                next.text.regionMatches(0, previous.text, 0, before.min) &&
                next.text.length - draft.max == previous.text.length - before.max &&
                next.text.regionMatches(draft.max, previous.text, before.max, next.text.length - draft.max)) {
                committed = next.text.removeRange(draft.min, draft.max)
            }
            composing = true
            return
        }
        // Compose also removes an unchanged composition immediately before reporting focus loss.
        // Wait until the input event has finished to distinguish that from an explicit confirmation.
        if (composing && previous.text == next.text) return
        committed = next.text
        composing = false
    }

    fun settle(focused: Boolean) {
        if (!composing) return
        if (!focused) replace(committed)
        else if (value.composition == null) {
            committed = value.text
            composing = false
        }
    }

    fun submit(): String? {
        settle(focused = true)
        return committed.takeUnless { composing }
    }

    companion object {
        val saver = Saver<SearchEditor, String>(save = { it.committed }, restore = ::SearchEditor)
    }
}
