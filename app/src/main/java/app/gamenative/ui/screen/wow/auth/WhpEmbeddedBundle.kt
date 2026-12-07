package app.gamenative.ui.screen.wow.auth

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Product imports only APK-signed build assets, never executable bytes from Downloads. */
internal object WhpEmbeddedBundle {
    @Synchronized
    fun stage(context: Context, port: File): File {
        val raw = try {
            context.assets.open("whp-guest/manifest.json").bufferedReader().use { it.readText() }
        } catch (e: java.io.IOException) {
            throw IllegalStateException("此 APK 是诊断包，未内置 WHP 运行时。请安装完整 WHP 实验 APK。", e)
        }
        val manifest = JSONObject(raw)
        check(manifest.getString("runtime") == "p10-ge34")
        val rows = manifest.getJSONArray("files")
        val expected = linkedMapOf<String, JSONObject>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val name = row.getString("path")
            check(name in setOf("guest.tzst", "prefix.tzst") && name !in expected)
            expected[name] = row
        }
        check(expected.size == 2)
        val dir = File(port, "embedded-bundle")
        check(!Files.isSymbolicLink(dir.toPath()))
        if (dir.exists()) {
            check(dir.isDirectory && File(dir, "manifest.json").readText() == raw) {
                "现有运行时版本不同；保留其数据，不自动覆盖"
            }
            return dir
        }
        val temp = Files.createTempDirectory(port.toPath(), ".embedded-").toFile()
        try {
            for ((name, row) in expected) {
                val target = File(temp, name)
                context.assets.open("whp-guest/$name").use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
                check(target.length() == row.getLong("bytes") && OfficialBnetFex.sha(target) == row.getString("sha256"))
            }
            File(temp, "manifest.json").writeText(raw)
            Files.move(temp.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return dir
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
    }
}
