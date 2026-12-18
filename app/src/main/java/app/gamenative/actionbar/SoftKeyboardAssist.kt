package app.gamenative.actionbar

import android.os.Looper
import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Watches [SoftKeyboardFocusWire] on presented frames and notifies when in-game EditBox focus
 * rises, falls, or is re-tapped (seq bump) so the launcher can show or hide the Android soft keyboard.
 */
object SoftKeyboardAssist {
    fun interface Listener {
        /** [focused] false hides; true shows (including re-show after dismiss while still focused). */
        fun onEditFocusChanged(focused: Boolean)
    }

    @Volatile var listener: Listener? = null

    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }
    @Volatile private var lastFocused: Boolean? = null

    /** True while WFP_SoftKeyboard reports an in-game EditBox currently holds keyboard focus. */
    val isEditFocused: Boolean get() = lastFocused == true
    @Volatile private var lastSeq = 0
    private val framesSeen = AtomicLong()
    private val framesDecoded = AtomicLong()
    private val eventsPosted = AtomicLong()

    @JvmStatic @JvmOverloads fun consumePixels(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swapped: Boolean? = null,
        hintRightX: Int? = null,
    ) {
        framesSeen.incrementAndGet()
        val state = SoftKeyboardFocusWire.decode(pixels, width, height, stride, hintOx, hintOy, swapped, hintRightX) ?: return
        framesDecoded.incrementAndGet()
        val wasFocused = lastFocused
        // Ignore the initial idle paint so we do not hide the keyboard at login.
        if (wasFocused == null && !state.focused) {
            lastFocused = false
            lastSeq = 0
            return
        }
        val focusChanged = state.focused != wasFocused
        val retap = state.focused && wasFocused == true && state.seq != lastSeq && state.seq != 0
        if (!focusChanged && !retap) return
        lastFocused = state.focused
        lastSeq = state.seq
        eventsPosted.incrementAndGet()
        val cb = listener
        val showOrHide = state.focused
        main.post { cb?.onEditFocusChanged(showOrHide) }
    }

    internal fun diagSummary(): String =
        "seen=${framesSeen.get()} decoded=${framesDecoded.get()} posted=${eventsPosted.get()} lastFocused=$lastFocused lastSeq=$lastSeq hasListener=${listener != null}"

    internal fun resetForTest() {
        listener = null
        lastFocused = null
        lastSeq = 0
        framesSeen.set(0)
        framesDecoded.set(0)
        eventsPosted.set(0)
    }
}
