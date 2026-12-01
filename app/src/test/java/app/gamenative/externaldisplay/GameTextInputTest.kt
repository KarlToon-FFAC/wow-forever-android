package app.gamenative.externaldisplay

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GameTextInputTest {
    @Test fun pinyinIsCommittedOnceAndEditingKeysKeepTheirOrder() {
        val events = mutableListOf<String>()
        var active = true
        val view = View(ApplicationProvider.getApplicationContext<Context>())
        val ime = GameImeConnection(view, { active }, { events.add(it) }, { events.add("key:$it") })
        ime.setComposingText("n", 1)
        ime.setComposingText("ni", 1)
        assertEquals(emptyList<String>(), events)
        ime.commitText("你", 1)
        ime.finishComposingText()
        ime.setComposingText("好", 1)
        ime.finishComposingText()
        ime.deleteSurroundingText(1, 0)
        ime.commitText("A", 1)
        ime.performEditorAction(EditorInfo.IME_ACTION_SEND)
        assertEquals(listOf("你", "好", "key:${KeyEvent.KEYCODE_DEL}", "A", "key:${KeyEvent.KEYCODE_ENTER}"), events)
        active = false
        assertFalse(ime.commitText("过期候选", 1))
    }
}
