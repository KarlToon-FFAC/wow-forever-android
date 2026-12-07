package app.gamenative.ui.screen.wow.auth

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/** Existing prefix migration. Never replaces an existing game or system file. */
internal object OfficialBnetComponents {
    private val core = listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll")

    internal fun isI386Pe(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { f ->
            if (f.length() < 64 || f.readUnsignedByte() != 0x4d || f.readUnsignedByte() != 0x5a) return false
            f.seek(0x3c)
            val offset = Integer.reverseBytes(f.readInt()).toLong() and 0xffffffffL
            if (offset > f.length() - 6) return false
            f.seek(offset)
            f.readInt() == 0x50450000 && f.readUnsignedByte() == 0x4c && f.readUnsignedByte() == 0x01
        }
    }.getOrDefault(false)

    fun ready(runtime: File, syswow64: File): Boolean =
        core.all { isI386Pe(File(runtime, it)) && isI386Pe(File(syswow64, it)) }

    fun describe(runtime: File, syswow64: File): String =
        core.joinToString(" ") { name ->
            val r = File(runtime, name)
            val p = File(syswow64, name)
            "$name(runtime=${r.length()}/${isI386Pe(r)},prefix=${p.length()}/${isI386Pe(p)})"
        }


    /** Reconcile only core Wine builtins in the isolated upper prefix, never its shared lower. */
    fun reconcileCore(runtime: File, prefix: File, lower: File?, log: (String) -> Unit) {
        for ((arch, dir, names) in listOf(
            Triple("i386-windows", "syswow64", core),
            Triple("aarch64-windows", "system32", listOf("ntdll.dll", "wow64.dll", "wow64win.dll"))
        )) {
            val destDir = File(prefix, "drive_c/windows/$dir")
            check(destDir.canonicalPath.startsWith(prefix.canonicalPath + File.separator)) { "Unsafe Wine prefix directory" }
            check(destDir.isDirectory || destDir.mkdirs())
            for (name in names) {
                val source = File(runtime, "$arch/$name")
                check(source.isFile) { "Missing runtime core: $arch/$name" }
                val expected = OfficialBnetFex.sha(source)
                val target = File(destDir, name)
                val fallback = lower?.let { File(it, "drive_c/windows/$dir/$name") }
                val actual = if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) target else fallback
                val actualHash = actual?.takeIf { it.isFile }?.let { OfficialBnetFex.sha(it) }
                if (actualHash != expected) {
                    check(!Files.isDirectory(target.toPath(), LinkOption.NOFOLLOW_LINKS))
                    val tmp = Files.createTempFile(destDir.toPath(), ".official-core-", ".tmp").toFile()
                    try {
                        source.copyTo(tmp, overwrite = true)
                        check(OfficialBnetFex.sha(tmp) == expected)
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        target.setReadable(true, false)
                    } finally { tmp.delete() }
                    log("core $dir/$name replaced in isolated prefix; previous=" + actualHash?.take(12) + " expected=" + expected.take(12))
                } else log("core $dir/$name matches " + expected.take(12))
            }
        }
        verifyCore(runtime, prefix, lower)
    }

    fun verifyCore(runtime: File, prefix: File, lower: File?) {
        for ((arch, dir, names) in listOf(
            Triple("i386-windows", "syswow64", core),
            Triple("aarch64-windows", "system32", listOf("ntdll.dll", "wow64.dll", "wow64win.dll"))
        )) for (name in names) {
            val source = File(runtime, "$arch/$name")
            val upper = File(prefix, "drive_c/windows/$dir/$name")
            val actual = if (Files.exists(upper.toPath(), LinkOption.NOFOLLOW_LINKS)) upper
                else lower?.let { File(it, "drive_c/windows/$dir/$name") } ?: upper
            check(source.isFile && actual.isFile && OfficialBnetFex.sha(source) == OfficialBnetFex.sha(actual)) {
                "Wine core mismatch: $dir/$name"
            }
        }
    }

    fun populateSyswow64(runtime: File, syswow64: File): Int {
        check(runtime.isDirectory) { "i386-windows 运行库目录不存在" }
        check(syswow64.isDirectory || syswow64.mkdirs()) { "无法创建 syswow64" }
        var copied = 0
        // Same flat regular-file copy as ContainerManager.extractCommonDlls.
        // Do not replace an existing file or follow a dangling destination link.
        for (source in runtime.listFiles()?.sortedBy { it.name }.orEmpty()) {
            if (!source.isFile) continue
            val target = File(syswow64, source.name)
            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
            val tmp = Files.createTempFile(syswow64.toPath(), ".official-bnet-", ".tmp").toFile()
            try {
                source.copyTo(tmp, overwrite = true)
                check(tmp.length() == source.length()) { "组件复制不完整: ${source.name}" }
                Files.move(tmp.toPath(), target.toPath())
                target.setReadable(true, false)
                copied++
            } finally {
                tmp.delete()
            }
        }
        return copied
    }
}
