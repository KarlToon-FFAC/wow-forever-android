package app.gamenative.ui.screen.wow.auth

import android.content.Context
import com.winlator.container.Container
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Restore the already selected GameNative FEXCore 2609-0, without changing the emulator. */
internal object OfficialBnetFex {
    private const val ASSETS = "bundled_components/official-fex-2609"
    private val dllNames = setOf("libwow64fex.dll", "libarm64ecfex.dll")
    private val unixNames = setOf("libwow64fex.so", "libarm64ecfex.so")

    internal fun sha(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    internal fun peMachine(file: File): Int = runCatching {
        RandomAccessFile(file, "r").use { f ->
            if (f.length() < 64 || f.readUnsignedShort() != 0x4d5a) return 0
            f.seek(0x3c)
            val offset = Integer.reverseBytes(f.readInt()).toLong() and 0xffffffffL
            if (offset > f.length() - 6) return 0
            f.seek(offset)
            if (f.readInt() != 0x50450000) return 0
            f.readUnsignedByte() or (f.readUnsignedByte() shl 8)
        }
    }.getOrDefault(0)

    internal fun installMissing(target: File, expected: String, input: () -> java.io.InputStream): Boolean {
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            check(target.isFile && sha(target) == expected) {
                "已有 FEXCore 文件与 2609 包不一致，保留原文件：${target.name}"
            }
            return false
        }
        val parent = checkNotNull(target.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val tmp = Files.createTempFile(parent.toPath(), ".official-fex-", ".tmp").toFile()
        try {
            input().use { stream -> tmp.outputStream().use { stream.copyTo(it) } }
            check(sha(tmp) == expected) { "FEXCore 校验失败：${target.name}" }
            Files.move(tmp.toPath(), target.toPath())
            target.setReadable(true, false)
            return true
        } finally { tmp.delete() }
    }

    fun ensure(context: Context, container: Container, proton: File, log: (String) -> Unit) {
        log("FEX selected=${container.emulator} version=${container.getFEXCoreVersion()}")
        check(container.emulator.equals("FEXCore", ignoreCase = true) && container.getFEXCoreVersion() == "2609-0") {
            "官方战网实验目前仅支持原配置 FEXCore 2609-0，不自动切换兼容层"
        }
        val manifest = context.assets.open("$ASSETS/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        check(manifest.getString("version") == "2609-0")
        val system32 = File(container.rootDir, ".wine/drive_c/windows/system32")
        val baseSystem32 = container.basePrefix.takeIf { it.isNotBlank() }?.let { File(it, "drive_c/windows/system32") }
        val unix = File(proton, "lib/wine/aarch64-unix")
        val files = manifest.getJSONObject("files")
        check(manifest.getInt("layoutVersion") == 2) { "FEXCore 补充包布局错误" }
        val expectedPaths = dllNames.map { "system32/$it" }.toSet() +
            unixNames.flatMap { listOf("system32/$it", "aarch64-unix/$it") }
        val paths = files.keys().asSequence().toSet()
        check(paths == expectedPaths) { "FEXCore 补充包文件不完整" }
        for (path in paths.sorted()) {
            val name = path.substringAfterLast('/')
            val expected = files.getString(path)
            check(expected.matches(Regex("[0-9a-f]{64}")))
            val inSystem32 = path.startsWith("system32/")
            val parent = if (inSystem32) system32 else unix
            val target = File(parent, name)
            val lower = if (inSystem32) baseSystem32?.let { File(it, name) } else null
            val actual = if (!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS) && lower?.isFile == true) lower else target
            if (actual != target) {
                check(sha(actual) == expected) { "共享 prefix FEXCore 版本不一致：$path" }
                log("FEX $path reused from base, bytes=${actual.length()}")
            } else {
                val copied = installMissing(target, expected) { context.assets.open("$ASSETS/$path") }
                log("FEX $path copied=$copied bytes=${target.length()}")
            }
            if (name in dllNames) {
                val machine = peMachine(actual)
                log("FEX $path PE=0x${machine.toString(16)}")
                check(machine in setOf(0xaa64, 0xa641, 0xa64e, 0x8664)) { "FEXCore PE 架构不符：$path" }
            }
        }
        log("FEX original component restored; package sha256=" + manifest.getString("sourceSha256"))
    }
}
