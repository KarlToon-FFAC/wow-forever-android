package app.gamenative.externaldisplay

import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import app.gamenative.R
import com.winlator.container.Container
import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An ordinary Android editor keeps composition, suggestions and corrections inside the selected IME. */
internal class GameTextInput(
    private val context: Context,
    private val container: Container,
    private val scope: CoroutineScope,
    private val launcher: () -> GuestProgramLauncherComponent?,
) {
    private var dialog: AlertDialog? = null

    fun hide() { dialog?.dismiss() }

    fun show() {
        if (dialog?.isShowing == true) return
        val editor = EditText(context).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(InputFilter.LengthFilter(4096))
            setHint(R.string.game_ime_hint)
        }
        val window = AlertDialog.Builder(context)
            .setView(editor)
            .setPositiveButton(R.string.game_ime_insert, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        var sending = false
        fun insert() {
            val message = editor.text.toString()
            if (sending || message.isEmpty()) return
            val runner = launcher()
            if (runner == null) { editor.setError(context.getString(R.string.game_ime_failed)); return }
            sending = true
            window.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            window.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
            window.setCancelable(false)
            editor.isEnabled = false
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) { insertText(context, container, runner, message) }
                } catch (e: CancellationException) { throw e }
                  catch (e: java.io.IOException) { false }
                if (!window.isShowing) return@launch
                if (ok) window.dismiss() else {
                    sending = false
                    window.setCancelable(true)
                    editor.isEnabled = true
                    window.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    window.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                    editor.requestFocus()
                    editor.error = context.getString(R.string.game_ime_failed)
                }
            }
        }
        window.setOnShowListener {
            editor.requestFocus()
            window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { insert() }
            editor.setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_DONE ||
                    (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN)) {
                    insert(); true
                } else false
            }
            editor.post { context.getSystemService(InputMethodManager::class.java)?.showSoftInput(editor, 0) }
        }
        window.setOnDismissListener { if (dialog === window) dialog = null }
        dialog = window
        window.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        window.show()
    }

    private fun insertText(context: Context, container: Container, runner: GuestProgramLauncherComponent, text: String): Boolean {
        val directory = File(container.rootDir, ".wine/drive_c/wow-ime")
        if (!directory.isDirectory && !directory.mkdirs()) return false
        val helper = File(directory, "wow-ime.exe")
        // Install the packaged helper atomically, including upgrades of an existing prefix.
        val staging = File.createTempFile("helper-", ".tmp", directory)
        try {
            context.assets.open("wow-ime.exe").use { source -> staging.outputStream().use { source.copyTo(it) } }
            if (!staging.renameTo(helper)) return false
        } finally { staging.delete() }
        val message = File.createTempFile("input-", ".txt", directory)
        try {
            message.writeBytes(text.toByteArray(Charsets.UTF_16LE))
            // Only generated filenames appear on the guest command line.
            runner.execShellCommand("wine C:\\wow-ime\\wow-ime.exe C:\\wow-ime\\${message.name}", false)
            return !message.exists()
        } finally { message.delete() }
    }
}
