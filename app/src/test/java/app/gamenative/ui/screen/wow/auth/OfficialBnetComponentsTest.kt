package app.gamenative.ui.screen.wow.auth

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OfficialBnetComponentsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun pe(machine: Short): ByteArray {
        val b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 0x4d.toByte()); b.put(1, 0x5a.toByte())
        b.putInt(0x3c, 0x40); b.putInt(0x40, 0x4550); b.putShort(0x44, machine)
        return b.array()
    }

    @Test fun existingTrimmedPrefixGetsMissingDllsWithoutReplacingExisting() {
        val runtime = temp.newFolder("runtime")
        val prefix = temp.newFolder("syswow64")
        val names = listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll")
        names.forEach { File(runtime, it).writeBytes(pe(0x14c)) }
        val keep = pe(0x14c).apply { this[100] = 42 }
        File(prefix, "user32.dll").writeBytes(keep)
        assertFalse(OfficialBnetComponents.ready(runtime, prefix))
        assertEquals(3, OfficialBnetComponents.populateSyswow64(runtime, prefix))
        assertTrue(OfficialBnetComponents.ready(runtime, prefix))
        assertArrayEquals(keep, File(prefix, "user32.dll").readBytes())
        assertEquals(0, OfficialBnetComponents.populateSyswow64(runtime, prefix))
    }

    @Test fun wrongArchitectureIsNotAcceptedOrOverwritten() {
        val runtime = temp.newFolder("runtime2")
        val prefix = temp.newFolder("syswow642")
        val names = listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll")
        names.forEach { File(runtime, it).writeBytes(pe(0x14c)) }
        val invalid = pe(0xaa64.toShort())
        File(prefix, "kernel32.dll").writeBytes(invalid)
        assertEquals(3, OfficialBnetComponents.populateSyswow64(runtime, prefix))
        assertFalse(OfficialBnetComponents.ready(runtime, prefix))
        assertArrayEquals(invalid, File(prefix, "kernel32.dll").readBytes())
    }
}
