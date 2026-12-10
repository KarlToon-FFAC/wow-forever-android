package app.gamenative.utils

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Streaming, zero-dependency applier for WFDP v1 incremental APK patches produced by
 * `tools/make_apk_delta.py`. Reconstructs the exact signed target APK byte-for-byte
 * from the currently installed base APK (`context.applicationInfo.sourceDir`) and
 * verifies both base and target SHA-256 hashes.
 */
object AppDeltaPatcher {
    private val MAGIC = byteArrayOf('W'.code.toByte(), 'F'.code.toByte(), 'D'.code.toByte(), 'P'.code.toByte())
    private const val VERSION = 1
    private const val OP_EOF = 0
    private const val OP_COPY = 1
    private const val OP_DATA = 2
    private const val BUFFER_SIZE = 256 * 1024

    fun sha256(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest()
    }

    @Throws(IOException::class)
    fun apply(
        baseApk: File,
        patchFile: File,
        outputApk: File,
        onProgress: (Float) -> Unit = {},
    ) {
        if (!baseApk.isFile) throw IOException("Base APK not readable: ${baseApk.path}")
        if (!patchFile.isFile) throw IOException("Patch file not readable: ${patchFile.path}")

        val actualBaseSha = sha256(baseApk)
        val tmp = File(outputApk.parentFile, ".${outputApk.name}.patch.tmp")
        if (tmp.exists()) tmp.delete()

        try {
            BufferedInputStream(FileInputStream(patchFile), BUFFER_SIZE).use { rawIn ->
                val hdr = DataInputStream(rawIn)
                val magic = ByteArray(4)
                hdr.readFully(magic)
                if (!magic.contentEquals(MAGIC)) throw IOException("Invalid WFDP magic")
                val version = hdr.readUnsignedByte()
                if (version != VERSION) throw IOException("Unsupported WFDP version: $version")
                val expectedBaseSha = ByteArray(32).also { hdr.readFully(it) }
                val expectedTargetSha = ByteArray(32).also { hdr.readFully(it) }
                val expectedTargetSize = hdr.readLong()
                if (expectedTargetSize <= 0L) throw IOException("Invalid target size: $expectedTargetSize")
                if (!actualBaseSha.contentEquals(expectedBaseSha)) {
                    throw IOException("Base APK SHA-256 mismatch")
                }

                val outDigest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(BUFFER_SIZE)
                var written = 0L

                RandomAccessFile(baseApk, "r").use { baseRaf ->
                    BufferedOutputStream(FileOutputStream(tmp), BUFFER_SIZE).use { out ->
                        DataInputStream(BufferedInputStream(GZIPInputStream(rawIn, BUFFER_SIZE), BUFFER_SIZE)).use { gz ->
                            while (true) {
                                val op = gz.read()
                                if (op < 0) throw EOFException("Truncated WFDP stream")
                                when (op) {
                                    OP_EOF -> break
                                    OP_COPY -> {
                                        val oldOff = gz.readLong()
                                        var remaining = gz.readLong()
                                        if (oldOff < 0L || remaining < 0L || oldOff + remaining > baseRaf.length()) {
                                            throw IOException("Invalid COPY range: $oldOff+$remaining")
                                        }
                                        baseRaf.seek(oldOff)
                                        while (remaining > 0L) {
                                            val want = minOf(buf.size.toLong(), remaining).toInt()
                                            val n = baseRaf.read(buf, 0, want)
                                            if (n <= 0) throw EOFException("Unexpected EOF in base APK")
                                            out.write(buf, 0, n)
                                            outDigest.update(buf, 0, n)
                                            written += n
                                            remaining -= n
                                            onProgress((written.toFloat() / expectedTargetSize).coerceIn(0f, 1f))
                                        }
                                    }
                                    OP_DATA -> {
                                        var remaining = gz.readLong()
                                        if (remaining < 0L) throw IOException("Invalid DATA length: $remaining")
                                        while (remaining > 0L) {
                                            val want = minOf(buf.size.toLong(), remaining).toInt()
                                            val n = gz.read(buf, 0, want)
                                            if (n <= 0) throw EOFException("Unexpected EOF in literal data")
                                            out.write(buf, 0, n)
                                            outDigest.update(buf, 0, n)
                                            written += n
                                            remaining -= n
                                            onProgress((written.toFloat() / expectedTargetSize).coerceIn(0f, 1f))
                                        }
                                    }
                                    else -> throw IOException("Unknown WFDP opcode: $op")
                                }
                            }
                        }
                    }
                }

                if (written != expectedTargetSize) {
                    throw IOException("Reconstructed APK size mismatch: $written != $expectedTargetSize")
                }
                if (!outDigest.digest().contentEquals(expectedTargetSha)) {
                    throw IOException("Reconstructed APK SHA-256 mismatch")
                }
            }

            if (outputApk.exists() && !outputApk.delete()) {
                throw IOException("Could not replace ${outputApk.path}")
            }
            if (!tmp.renameTo(outputApk)) {
                throw IOException("Could not move patched APK to ${outputApk.path}")
            }
            onProgress(1f)
        } catch (t: Throwable) {
            tmp.delete()
            if (t is IOException) throw t
            throw IOException("Delta patch failed", t)
        }
    }
}
