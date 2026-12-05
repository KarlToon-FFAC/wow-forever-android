package app.gamenative.actionbar

import android.os.Looper
import java.nio.IntBuffer

/**
 * Watches [SoftKeyboardFocusWire] on presented frames and notifies when in-game EditBox focus
 * rises or falls so the launcher can show or hide the Android soft keyboard.
 */
object SoftKeyboardAssist {
    fun interface Listener {
        fun onEditFocusChanged(focused: Boolean)
    }

    @Volatile var listener: Listener? = null

    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }
    @Volatile private var lastFocused: Boolean? = null

    @JvmStatic fun consumePixels(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swapped: Boolean? = null,
    ) {
        val state = SoftKeyboardFocusWire.decode(pixels, width, height, stride, hintOx, hintOy, swapped) ?: return
        if (state.focused == lastFocused) return
        // Ignore the initial idle paint so we do not hide the keyboard at login.
        if (lastFocused == null && !state.focused) {
            lastFocused = false
            return
        }
        lastFocused = state.focused
        val cb = listener
        main.post { cb?.onEditFocusChanged(state.focused) }
    }

    internal fun resetForTest() {
        listener = null
        lastFocused = null
    }
}
