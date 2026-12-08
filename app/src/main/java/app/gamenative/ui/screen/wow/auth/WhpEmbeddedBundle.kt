package app.gamenative.ui.screen.wow.auth

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Product imports only APK-signed build assets, never executable bytes from Downloads. */
internal object WhpEmbeddedBundle {
    private fun sameRecipe(old: JSONObject, new: JSONObject): Boolean = runCatching {
        fun prefix(m: JSONObject): String {
            val rows = m.getJSONArray("files")
            return (0 until rows.length()).map { rows.getJSONObject(it) }
                .single { it.getString("path") == "prefix.tzst" }.getString("sha256")
        }
        old.getInt("schema") == 1 && new.getInt("schema") == 1 &&
            old.getString("runtime") == "p10-ge34" && old.getString("runtime") == new.getString("runtime") &&
            old.getString("winePath") == new.getString("winePath") && old.getInt("entries") == new.getInt("entries") &&
            old.getJSONObject("source").toString() == new.getJSONObject("source").toString() && prefix(old) == prefix(new)
    }.getOrDefault(false)

    @Synchronized
    fun stage(context: Context, port: File): File {
        val raw = try {
            context.assets.open("whp-guest/manifest.json").bufferedReader().use { it.readText() }
        } catch (e: java.io.IOException) {
            throw IllegalStateException("此 APK 是诊断包，未内置 WHP 运行时。请安装完整 WHP 实验 APK。", e)
        }
        val reuseOnly = context.assets.list("whp-guest")?.contains("reuse-only") == true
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
            check(dir.isDirectory)
            val cachedRaw = File(dir, "manifest.json").readText()
            val cached = JSONObject(cachedRaw)
            // This hotfix does not change the guest recipe. The old tar may differ in packing timestamp.
            // Only reuse the previously verified private bundle; install re-verifies its hashes.
            check(cachedRaw == raw || sameRecipe(cached, manifest)) {
                "现有运行时版本不同；保留其数据，不自动覆盖。请使用对应的完整 APK。"
            }
            return dir
        }
        check(!reuseOnly) {
            "轻量更新包需要已初始化的 WHP 完整版运行时。请覆盖安装同一版本的完整 APK 并启动一次；不要清除应用数据。"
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
