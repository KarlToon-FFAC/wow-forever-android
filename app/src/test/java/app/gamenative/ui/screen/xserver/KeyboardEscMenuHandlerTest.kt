package app.gamenative.ui.screen.xserver

import android.view.KeyEvent
import com.winlator.xserver.Keyboard
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeyboardEscMenuHandlerTest {
    @Test fun repeatsAndFocusLossLeaveExactlyOneEscapePair() {
        val actions = mutableListOf<Int>()
        val keyboard = mockk<Keyboard>()
        every { keyboard.onKeyEvent(any()) } answers { actions.add(firstArg<KeyEvent>().action); true }
        every { keyboard.onVirtualKeyEvent(any()) } answers { actions.add(firstArg<KeyEvent>().action); true }
        val handler = KeyboardEscMenuHandler(CoroutineScope(Dispatchers.Main))
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)
        val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE)
        fun send(event: KeyEvent) = handler.handleGameEsc(event, keyboard, { true }, {})
        assertTrue(send(down))
        assertTrue(send(KeyEvent.changeTimeRepeat(down, down.eventTime + 1, 1)))
        handler.cancel()
        handler.handleOverlayEsc(up)
        assertTrue(send(down))
        assertTrue(send(up))
        assertEquals(listOf(0, 1, 0, 1), actions)
    }
}
