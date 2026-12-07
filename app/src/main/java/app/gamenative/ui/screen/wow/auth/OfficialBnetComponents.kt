package app.gamenative.ui.screen.wow.auth

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption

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
