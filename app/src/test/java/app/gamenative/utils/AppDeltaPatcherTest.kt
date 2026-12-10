package app.gamenative.utils

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppDeltaPatcherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun writeWfdp(
        out: File,
        baseSha: ByteArray,
        targetSha: ByteArray,
        targetSize: Long,
        writeOps: (DataOutputStream) -> Unit,
    ) {
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { hdr ->
            hdr.writeBytes("WFDP")
            hdr.writeByte(1)
            hdr.write(baseSha)
            hdr.write(targetSha)
            hdr.writeLong(targetSize)
            GZIPOutputStream(hdr).use { gz ->
                DataOutputStream(gz).use { ops ->
                    writeOps(ops)
                    ops.writeByte(0) // OP_EOF
                }
            }
        }
        out.writeBytes(raw.toByteArray())
    }

    @Test
    fun apply_reconstructsTargetByteForByte() {
        val baseBytes = ByteArray(1024) { (it * 31 + 7).toByte() }
        val newMiddle = "HELLO-INCREMENTAL-APK-PATCH".toByteArray()
        // Target = base[500..800) + newMiddle + base[0..256)
        val targetBytes = baseBytes.copyOfRange(500, 800) + newMiddle + baseBytes.copyOfRange(0, 256)

        val baseFile = tempFolder.newFile("base.apk").apply { writeBytes(baseBytes) }
        val patchFile = tempFolder.newFile("delta.wfdp")
        val outputFile = File(tempFolder.root, "target.apk")

        writeWfdp(
            out = patchFile,
            baseSha = sha256(baseBytes),
            targetSha = sha256(targetBytes),
            targetSize = targetBytes.size.toLong(),
        ) { ops ->
            ops.writeByte(1) // OP_COPY
            ops.writeLong(500L)
            ops.writeLong(300L)

            ops.writeByte(2) // OP_DATA
            ops.writeLong(newMiddle.size.toLong())
            ops.write(newMiddle)

            ops.writeByte(1) // OP_COPY
            ops.writeLong(0L)
            ops.writeLong(256L)
        }

        var lastProgress = 0f
        AppDeltaPatcher.apply(baseFile, patchFile, outputFile) { p -> lastProgress = p }

        assertArrayEquals(targetBytes, outputFile.readBytes())
        assertEquals(1f, lastProgress, 0.0001f)
    }

    @Test
    fun apply_rejectsBaseShaMismatch() {
        val baseBytes = "base-v1".toByteArray()
        val wrongBaseBytes = "base-v2".toByteArray()
        val targetBytes = "target-v3".toByteArray()

        val baseFile = tempFolder.newFile("base.apk").apply { writeBytes(wrongBaseBytes) }
        val patchFile = tempFolder.newFile("delta.wfdp")
        val outputFile = File(tempFolder.root, "target.apk")

        writeWfdp(
            out = patchFile,
            baseSha = sha256(baseBytes),
            targetSha = sha256(targetBytes),
            targetSize = targetBytes.size.toLong(),
        ) { ops ->
            ops.writeByte(2)
            ops.writeLong(targetBytes.size.toLong())
            ops.write(targetBytes)
        }

        try {
            AppDeltaPatcher.apply(baseFile, patchFile, outputFile)
            fail("Expected IOException on base SHA mismatch")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(outputFile.exists())
    }

    @Test
    fun apply_rejectsTargetShaMismatch() {
        val baseBytes = "base-v1".toByteArray()
        val targetBytes = "target-v2".toByteArray()
        val wrongTargetSha = sha256("something-else".toByteArray())

        val baseFile = tempFolder.newFile("base.apk").apply { writeBytes(baseBytes) }
        val patchFile = tempFolder.newFile("delta.wfdp")
        val outputFile = File(tempFolder.root, "target.apk")

        writeWfdp(
            out = patchFile,
            baseSha = sha256(baseBytes),
            targetSha = wrongTargetSha,
            targetSize = targetBytes.size.toLong(),
        ) { ops ->
            ops.writeByte(2)
            ops.writeLong(targetBytes.size.toLong())
            ops.write(targetBytes)
        }

        try {
            AppDeltaPatcher.apply(baseFile, patchFile, outputFile)
            fail("Expected IOException on target SHA mismatch")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(outputFile.exists())
    }
}
