package app.gamenative.externaldisplay

import android.content.Context
import android.util.AtomicFile
import com.winlator.container.Container
import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Unicode commits for Forever. ASCII still uses the X key path in [IMEInputReceiver].
 *
 * Each cold `wine wow-ime.exe` start was ~1s before WM_CHAR reached the game. A long-running
 * `--watch` helper stays attached to the game desktop and only needs a file drop per commit.
 */
internal class GameTextInput(
    private val context: Context,
    private val container: Container,
    private val launcher: () -> GuestProgramLauncherComponent?,
) {
    private var installed = false
    private val daemonReady = AtomicBoolean(false)

    /** Starts the wow-ime watcher if needed so the first Chinese commit is not a cold start. */
    suspend fun prepare(): Unit = withContext(Dispatchers.IO) {
        ensureInstalled()
        ensureDaemon()
    }

    suspend fun insert(text: String): Boolean = withContext(Dispatchers.IO) {
        if (text.isEmpty()) return@withContext true
        val runner = launcher() ?: return@withContext false
        if (!ensureInstalled()) return@withContext false
        if (!ensureDaemon()) {
            // Fall back to a one-shot process so typing still works if the daemon cannot start.
            return@withContext oneshot(runner, text)
        }
        val inbox = inboxDir() ?: return@withContext false
        val message = File.createTempFile("ime-", ".req", inbox)
        try {
            message.writeBytes(text.toByteArray(Charsets.UTF_16LE))
            val deadline = System.nanoTime() + ACK_TIMEOUT_NS
            while (message.exists()) {
                if (System.nanoTime() > deadline) {
                    Timber.w("GameTextInput: daemon did not ack %s", message.name)
                    message.delete()
                    daemonReady.set(false)
                    return@withContext oneshot(runner, text)
                }
                delay(POLL_MS)
            }
            true
        } catch (_: IOException) {
            message.delete()
            false
        }
    }

    private fun inboxDir(): File? {
        val dir = File(container.rootDir, ".wine/drive_c/wow-ime/inbox")
        return if (dir.isDirectory || dir.mkdirs()) dir else null
    }

    private fun ensureInstalled(): Boolean {
        val dir = File(container.rootDir, ".wine/drive_c/wow-ime")
        if (!dir.isDirectory && !dir.mkdirs()) return false
        if (installed && File(dir, "wow-ime.exe").isFile) return true
        return try {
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
            true
        } catch (e: IOException) {
            Timber.w(e, "GameTextInput: install wow-ime.exe failed")
            false
        }
    }

    private suspend fun ensureDaemon(): Boolean {
        val inbox = inboxDir() ?: return false
        val ready = File(inbox, "ready")
        if (daemonReady.get() && ready.isFile) return true
        // Clear a stale ready from a previous session before wineserver came up.
        if (ready.isFile && !daemonReady.get()) ready.delete()
        File(inbox, "quit").delete()
        val runner = launcher() ?: return false
        if (!runner.execShellCommandDetached("wine C:\\wow-ime\\wow-ime.exe --watch C:\\wow-ime\\inbox")) {
            Timber.w("GameTextInput: could not start wow-ime --watch")
            return false
        }
        val deadline = System.nanoTime() + DAEMON_START_NS
        while (!ready.isFile) {
            if (System.nanoTime() > deadline) {
                Timber.w("GameTextInput: wow-ime daemon ready timed out")
                return false
            }
            delay(POLL_MS)
        }
        daemonReady.set(true)
        return true
    }

    private fun oneshot(runner: GuestProgramLauncherComponent, text: String): Boolean {
        val dir = File(container.rootDir, ".wine/drive_c/wow-ime")
        val message = File.createTempFile("ime-", ".txt", dir)
        return try {
            message.writeBytes(text.toByteArray(Charsets.UTF_16LE))
            runner.execShellCommand("wine C:\\wow-ime\\wow-ime.exe C:\\wow-ime\\${message.name}", false)
            !message.exists()
        } catch (_: IOException) {
            false
        } finally {
            message.delete()
        }
    }

    private companion object {
        const val POLL_MS = 8L
        const val ACK_TIMEOUT_NS = 2_000_000_000L
        const val DAEMON_START_NS = 8_000_000_000L
    }
}
