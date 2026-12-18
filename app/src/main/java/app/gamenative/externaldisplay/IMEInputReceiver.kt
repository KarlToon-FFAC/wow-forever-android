package app.gamenative.externaldisplay

import android.content.Context
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Invisible view that receives IME (soft keyboard) input from Android system keyboard
 * and forwards it to XServer as keyboard events for the game.
 * 
 * This is needed when the system keyboard is pinned to the external display
 */
class IMEInputReceiver internal constructor(
    context: Context,
    private val xServer: XServer,
    private val displayContext: Context = context,
    private val unicodeInput: (suspend (String) -> Boolean)? = null,
    private val inputScope: CoroutineScope,
) : EditText(context) {

    val screenWidth: Int get() = xServer.screenInfo.width.toInt()
    val screenHeight: Int get() = xServer.screenInfo.height.toInt()

    suspend fun clickAt(x: Int, y: Int) {
        xServer.injectPointerMove(x, y)
        delay(60)
        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        delay(80)
        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
        delay(60)
    }

    fun movePointerTo(x: Int, y: Int) {
        xServer.injectPointerMove(x, y)
    }

    companion object {
        private val SHIFTED_SYMBOLS = setOf(
            ')', '!', '@', '#', '$', '%', '^', '&', '*', '(',
            '_', '+', '{', '}', '|', ':', '"', '<', '>', '?', '~',
        )
    }

    private var imeSessionActive = false
    private var connectionGeneration = 0
    private var showGeneration = 0
    private var incompleteText = false
    private val edits = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var inputWorker: kotlinx.coroutines.Job? = null

    private fun enqueue(edit: suspend () -> Unit) {
        if (!isAttachedToWindow) return
        if (inputWorker == null) inputWorker = inputScope.launch {
            for (action in edits) action()
        }
        edits.trySend(edit)
    }

    private fun submitText(text: String) = enqueue {
        if (text.all { charToKeyDispatch(it) != null } || unicodeInput == null) {
            typeText(text)
        } else if (unicodeInput.invoke(text)) {
            incompleteText = false
        } else {
            incompleteText = true
            app.gamenative.ui.util.SnackbarManager.show(context.getString(app.gamenative.R.string.game_ime_failed))
        }
    }

    private fun sendEditingKey(code: Int) = enqueue {
        // A failed commit must not turn the next Enter into a partially sent chat message.
        if (code == KeyEvent.KEYCODE_ENTER && incompleteText) {
            incompleteText = false
        } else {
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                xServer.keyboard.onKeyEvent(KeyEvent(action, code))
            }
        }
    }

    override fun onDetachedFromWindow() {
        imeSessionActive = false
        showGeneration++
        connectionGeneration++
        edits.close()
        inputWorker?.cancel()
        super.onDetachedFromWindow()
    }

    init {
        setSingleLine()
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
        isCursorVisible = false
        isLongClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
    }

    override fun onCheckIsTextEditor(): Boolean {
        val isEditor = imeSessionActive && hasFocus()
        Timber.d("IMEInputReceiver: onCheckIsTextEditor called - returning $isEditor")
        return isEditor
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        if (!imeSessionActive || !hasFocus()) {
            Timber.d(
                "IMEInputReceiver: onCreateInputConnection ignored (active=$imeSessionActive, hasFocus=${hasFocus()})",
            )
            return BaseInputConnection(this, false)
        }

        outAttrs.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_SEND
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        val generation = ++connectionGeneration
        return GameImeConnection(this, { imeSessionActive && generation == connectionGeneration }, ::submitText, ::sendEditingKey)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        Timber.d("IMEInputReceiver: onWindowFocusChanged: $hasWindowFocus")
        if (hasWindowFocus && imeSessionActive && !hasFocus()) {
            post { requestFocus() }
        }
    }

    private data class KeyDispatch(
        val keyCode: Int,
        val requiresShift: Boolean,
    )

    fun typeText(text: CharSequence) {
        text.forEach(::sendCharacterToGame)
    }

    private fun sendCharacterToGame(char: Char) {
        val keyDispatch = charToKeyDispatch(char)
        if (keyDispatch != null) {
            val metaState = if (keyDispatch.requiresShift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
            val downEvent = KeyEvent(
                0L,
                0L,
                KeyEvent.ACTION_DOWN,
                keyDispatch.keyCode,
                0,
                metaState,
            )
            xServer.keyboard.onKeyEvent(downEvent)

            val upEvent = KeyEvent(
                0L,
                0L,
                KeyEvent.ACTION_UP,
                keyDispatch.keyCode,
                0,
                metaState,
            )
            xServer.keyboard.onKeyEvent(upEvent)

        }
    }

    private fun charToKeyDispatch(char: Char): KeyDispatch? {
        val isUppercaseLetter = char in 'A'..'Z'
        val normalizedChar = if (isUppercaseLetter) char.lowercaseChar() else char

        val keyCode = when (normalizedChar) {
            'a' -> KeyEvent.KEYCODE_A
            'b' -> KeyEvent.KEYCODE_B
            'c' -> KeyEvent.KEYCODE_C
            'd' -> KeyEvent.KEYCODE_D
            'e' -> KeyEvent.KEYCODE_E
            'f' -> KeyEvent.KEYCODE_F
            'g' -> KeyEvent.KEYCODE_G
            'h' -> KeyEvent.KEYCODE_H
            'i' -> KeyEvent.KEYCODE_I
            'j' -> KeyEvent.KEYCODE_J
            'k' -> KeyEvent.KEYCODE_K
            'l' -> KeyEvent.KEYCODE_L
            'm' -> KeyEvent.KEYCODE_M
            'n' -> KeyEvent.KEYCODE_N
            'o' -> KeyEvent.KEYCODE_O
            'p' -> KeyEvent.KEYCODE_P
            'q' -> KeyEvent.KEYCODE_Q
            'r' -> KeyEvent.KEYCODE_R
            's' -> KeyEvent.KEYCODE_S
            't' -> KeyEvent.KEYCODE_T
            'u' -> KeyEvent.KEYCODE_U
            'v' -> KeyEvent.KEYCODE_V
            'w' -> KeyEvent.KEYCODE_W
            'x' -> KeyEvent.KEYCODE_X
            'y' -> KeyEvent.KEYCODE_Y
            'z' -> KeyEvent.KEYCODE_Z
            '0', ')' -> KeyEvent.KEYCODE_0
            '1', '!' -> KeyEvent.KEYCODE_1
            '2', '@' -> KeyEvent.KEYCODE_2
            '3', '#' -> KeyEvent.KEYCODE_3
            '4', '$' -> KeyEvent.KEYCODE_4
            '5', '%' -> KeyEvent.KEYCODE_5
            '6', '^' -> KeyEvent.KEYCODE_6
            '7', '&' -> KeyEvent.KEYCODE_7
            '8', '*' -> KeyEvent.KEYCODE_8
            '9', '(' -> KeyEvent.KEYCODE_9
            ' ' -> KeyEvent.KEYCODE_SPACE
            '\n' -> KeyEvent.KEYCODE_ENTER
            '\t' -> KeyEvent.KEYCODE_TAB
            '-', '_' -> KeyEvent.KEYCODE_MINUS
            '=', '+' -> KeyEvent.KEYCODE_EQUALS
            '[', '{' -> KeyEvent.KEYCODE_LEFT_BRACKET
            ']', '}' -> KeyEvent.KEYCODE_RIGHT_BRACKET
            '\\', '|' -> KeyEvent.KEYCODE_BACKSLASH
            ';', ':' -> KeyEvent.KEYCODE_SEMICOLON
            '\'', '"' -> KeyEvent.KEYCODE_APOSTROPHE
            ',', '<' -> KeyEvent.KEYCODE_COMMA
            '.', '>' -> KeyEvent.KEYCODE_PERIOD
            '/', '?' -> KeyEvent.KEYCODE_SLASH
            '`', '~' -> KeyEvent.KEYCODE_GRAVE
            else -> null
        } ?: return null

        val requiresShift = isUppercaseLetter || char in SHIFTED_SYMBOLS

        return KeyDispatch(keyCode = keyCode, requiresShift = requiresShift)
    }

    fun showKeyboard() {
        val generation = ++showGeneration
        post {
            if (generation != showGeneration || !isAttachedToWindow) return@post
            imeSessionActive = true
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
            val imm = displayContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.restartInput(this)
            imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            Timber.d("IMEInputReceiver: Requested to show keyboard")
        }
    }

    /**
     * Switches WoW's in-game chat channel (e.g. `/s `, `/p `, `/g `, `/w 玩家名 `, `/r `) and
     * opens the Android soft keyboard in one step so the player can immediately type and send.
     */
    fun openChatChannel(command: String, clearExistingFocus: Boolean = false) {
        if (command.isEmpty()) return
        showKeyboard()
        enqueue {
            if (clearExistingFocus) {
                for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    xServer.keyboard.onKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE))
                }
                delay(45)
            }
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                xServer.keyboard.onKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER))
            }
            delay(50)
            if (command.all { charToKeyDispatch(it) != null } || unicodeInput == null) {
                typeText(command)
            } else if (unicodeInput.invoke(command)) {
                incompleteText = false
            } else {
                incompleteText = true
                app.gamenative.ui.util.SnackbarManager.show(context.getString(app.gamenative.R.string.game_ime_failed))
            }
            if (clearExistingFocus) {
                showKeyboard()
            }
        }
    }

    fun hideKeyboard() {
        val generation = ++showGeneration
        post {
            if (generation != showGeneration) return@post
            connectionGeneration++
            imeSessionActive = false

            val imm = displayContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            // Hide while we still own focus / a window token, then drop focus so Gboard cannot linger.
            val token = windowToken ?: rootView?.windowToken
            if (imm != null && token != null) {
                imm.hideSoftInputFromWindow(token, 0)
                imm.hideSoftInputFromWindow(token, InputMethodManager.HIDE_NOT_ALWAYS)
            }
            clearFocus()
            isFocusable = false
            isFocusableInTouchMode = false
            Timber.d("IMEInputReceiver: Requested to hide keyboard")
        }
    }
}
