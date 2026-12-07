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

    @Test fun isolatedCoreReconciliationDoesNotWriteLowerPrefixOrOtherFiles() {
        val runtime = temp.newFolder("wine-runtime")
        val prefix = temp.newFolder("isolated")
        val lower = temp.newFolder("lower")
        val x86 = listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll")
        val arm = listOf("ntdll.dll", "wow64.dll", "wow64win.dll")
        for ((arch, dir, names) in listOf(Triple("i386-windows", "syswow64", x86), Triple("aarch64-windows", "system32", arm))) {
            for (name in names) {
                File(runtime, "$arch/$name").apply { parentFile!!.mkdirs(); writeText("new $name") }
                File(lower, "drive_c/windows/$dir/$name").apply { parentFile!!.mkdirs(); writeText("old $name") }
            }
        }
        val unrelated = File(prefix, "drive_c/windows/syswow64/custom.dll").apply { parentFile!!.mkdirs(); writeText("preserve") }
        OfficialBnetComponents.reconcileCore(runtime, prefix, lower) {}
        OfficialBnetComponents.verifyCore(runtime, prefix, lower)
        assertEquals("old ntdll.dll", File(lower, "drive_c/windows/syswow64/ntdll.dll").readText())
        assertEquals("new ntdll.dll", File(prefix, "drive_c/windows/syswow64/ntdll.dll").readText())
        assertEquals("preserve", unrelated.readText())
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
