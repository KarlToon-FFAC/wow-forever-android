package app.gamenative.externaldisplay

import android.content.Context
import android.util.AtomicFile
import com.winlator.container.Container
import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Unicode commits use the same Wine prefix as the current game. ASCII uses its keyboard path. */
internal class GameTextInput(
    private val context: Context,
    private val container: Container,
    private val launcher: () -> GuestProgramLauncherComponent?,
) {
    private var installed = false

    suspend fun insert(text: String): Boolean = withContext(Dispatchers.IO) {
        val runner = launcher() ?: return@withContext false
        val dir = File(container.rootDir, ".wine/drive_c/wow-ime")
        if (!dir.isDirectory && !dir.mkdirs()) return@withContext false
        try {
            if (!installed) {
                val target = AtomicFile(File(dir, "wow-ime.exe"))
                val output = target.startWrite()
                try {
                    context.assets.open("wow-ime.exe").use { it.copyTo(output) }
                    target.finishWrite(output)
                } catch (e: IOException) {
                    target.failWrite(output)
                    throw e
                }
                installed = true
            }
            val message = File.createTempFile("ime-", ".txt", dir)
            try {
                message.writeBytes(text.toByteArray(Charsets.UTF_16LE))
                // The GUI helper joins the game's named virtual desktop before enumerating windows.
                runner.execShellCommand("wine C:\\wow-ime\\wow-ime.exe C:\\wow-ime\\${message.name}", false)
                !message.exists()
            } finally { message.delete() }
        } catch (_: IOException) { false }
    }
}
