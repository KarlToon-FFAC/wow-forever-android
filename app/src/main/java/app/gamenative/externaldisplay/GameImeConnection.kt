package app.gamenative.externaldisplay

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo

/** Preedit is owned by the phone IME. Only committed text and editing keys reach the game. */
internal class GameImeConnection(
    view: View,
    private val active: () -> Boolean,
    private val submit: (String) -> Unit,
    private val key: (Int) -> Unit,
) : BaseInputConnection(view, true) {
    private var composing = false

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (!active()) return false
        composing = true
        return super.setComposingText(text, newCursorPosition)
    }

    override fun finishComposingText(): Boolean {
        val text = editable?.toString().orEmpty()
        super.finishComposingText()
        if (active() && composing && text.isNotEmpty()) submit(text)
        composing = false
        editable?.clear()
        return true
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (!active()) return false
        composing = false
        super.finishComposingText()
        editable?.clear()
        if (!text.isNullOrEmpty()) submit(text.toString())
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (!active()) return false
        if (composing && !editable.isNullOrEmpty()) return super.deleteSurroundingText(beforeLength, afterLength)
        repeat(beforeLength.coerceIn(0, 4096)) { key(KeyEvent.KEYCODE_DEL) }
        repeat(afterLength.coerceIn(0, 4096)) { key(KeyEvent.KEYCODE_FORWARD_DEL) }
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        if (composing && !editable.isNullOrEmpty()) super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
        else deleteSurroundingText(beforeLength, afterLength)

    override fun performEditorAction(editorAction: Int): Boolean {
        if (!active()) return false
        if (editorAction != EditorInfo.IME_ACTION_NONE && editorAction != EditorInfo.IME_ACTION_DONE &&
            editorAction != EditorInfo.IME_ACTION_SEND && editorAction != EditorInfo.IME_NULL) return false
        finishComposingText()
        key(KeyEvent.KEYCODE_ENTER)
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (!active()) return false
        if (event.action == KeyEvent.ACTION_MULTIPLE && !event.characters.isNullOrEmpty()) {
            submit(event.characters)
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val ch = event.unicodeChar
            if (event.keyCode == KeyEvent.KEYCODE_ENTER) finishComposingText()
            if (ch >= 32 && ch != 127 && Character.isValidCodePoint(ch)) submit(String(Character.toChars(ch)))
            else key(event.keyCode)
        }
        return true
    }

    override fun closeConnection() {
        composing = false
        super.closeConnection()
    }
}
