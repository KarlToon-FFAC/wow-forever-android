package app.gamenative.ui.screen.xserver

import android.os.SystemClock
import android.view.KeyEvent
import com.winlator.xserver.Keyboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val KEYBOARD_ESC_MENU_HOLD_MS = 2_000L

internal class KeyboardEscMenuHandler(
    private val scope: CoroutineScope,
) {
    private var menuJob: Job? = null
    private var menuTriggered = false
    private var releasePending: (() -> Unit)? = null

    fun isEsc(event: KeyEvent): Boolean =
        event.keyCode == KeyEvent.KEYCODE_ESCAPE

    fun cancel() {
        menuJob?.cancel()
        menuJob = null
        releasePending?.invoke()
        releasePending = null
        menuTriggered = false
    }

    fun handleOverlayEsc(event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_UP) cancel()
    }

    fun handleGameEsc(
        event: KeyEvent,
        keyboard: Keyboard?,
        canOpenMenu: () -> Boolean,
        openMenu: () -> Unit,
    ): Boolean {
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount != 0) return releasePending != null || menuTriggered
                cancel()
                if (!dispatchEscToGame(event, keyboard)) return false
                releasePending = { dispatchEscToGame(event.asEscEvent(KeyEvent.ACTION_UP), keyboard) }
                menuJob = scope.launch {
                    delay(KEYBOARD_ESC_MENU_HOLD_MS)
                    if (canOpenMenu()) {
                        releasePending?.invoke()
                        releasePending = null
                        menuTriggered = true
                        openMenu()
                    }
                }
                true
            }
            KeyEvent.ACTION_UP -> {
                val handled = releasePending != null || menuTriggered
                cancel()
                handled
            }
            else -> false
        }
    }

    private fun dispatchEscToGame(event: KeyEvent, keyboard: Keyboard?): Boolean {
        val gameEscEvent = event.asEscEvent()
        val targetKeyboard = keyboard ?: return false
        return if (gameEscEvent.device?.isVirtual == true) {
            targetKeyboard.onVirtualKeyEvent(gameEscEvent)
        } else {
            targetKeyboard.onKeyEvent(gameEscEvent)
        }
    }

    private fun KeyEvent.asEscEvent(
        action: Int = this.action,
        repeatCount: Int = this.repeatCount,
    ): KeyEvent {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && action == this.action && repeatCount == this.repeatCount) {
            return this
        }

        val eventTime = if (action == this.action) eventTime else SystemClock.uptimeMillis()
        return KeyEvent(
            downTime,
            eventTime,
            action,
            KeyEvent.KEYCODE_ESCAPE,
            repeatCount,
            metaState,
            deviceId,
            scanCode,
            flags,
            source,
        )
    }
}
