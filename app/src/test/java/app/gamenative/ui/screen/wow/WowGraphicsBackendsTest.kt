package app.gamenative.ui.screen.wow

import org.junit.Assert.*
import org.junit.Test

class WowGraphicsBackendsTest {
    private fun decision(renderer: String, soc: String = "", evidence: CapabilityEvidence = CapabilityEvidence()) =
        WowGraphicsBackends.resolve(GpuIdentity(renderer, soc), evidence)

    @Test fun legacyProfiles() {
        val a = decision("Adreno (TM) 740")
        assertTrue(a.allowed)
        assertEquals("a7xx", a.preferred!!.driverFamily)
        assertEquals("1920x1080", a.preferred!!.screenSize)
        val b = decision("Adreno (TM) 830", "SM8750")
        assertTrue(b.allowed)
        assertEquals("a8xx", b.preferred!!.driverFamily)
        assertEquals("1280x720", b.preferred!!.screenSize)
        assertTrue(decision("Adreno (TM) 840").allowed)
        assertFalse(decision("Adreno (TM) 650").allowed)
        assertFalse(decision("Adreno (TM) A12").allowed)
    }

    @Test fun nonAdrenoNeverUsesTurnip() {
        for (renderer in listOf("Mali-G615 MC6", "Mali-G720", "Immortalis-G925")) {
            val d = decision(renderer)
            assertEquals(GpuFamily.MALI, d.family)
            assertFalse(d.allowed)
            assertEquals(GpuTransport.ANDROID_SYSTEM, d.preferred!!.transport)
            assertTrue(d.candidates.none { it.transport == GpuTransport.ADRENOTOOLS })
        }
        val k = decision("Maleoon 910", "Kirin 9010")
        assertEquals(GpuFamily.MALEOON, k.family)
        assertFalse(k.allowed)
        assertEquals(listOf("maleoon-system"), k.candidates.map { it.id })
        assertNull(k.preferred!!.dxvkCandidate)
    }

    @Test fun unknownAndConflictingIdentityFailClosed() {
        for (name in listOf("", "unknown", "ANGLE SwiftShader", "Adreno Mali", "PowerVR")) {
            assertEquals(GpuFamily.UNKNOWN, decision(name).family)
            assertFalse(decision(name).allowed)
        }
        assertFalse(decision("", "MT6897").allowed)
        assertFalse(decision("Mali-G615", "SM8750").allowed)
        assertFalse(decision("Adreno 740", "Kirin 9010").allowed)
        assertFalse(decision("Adreno 740", "SM8750").allowed)
    }

    @Test fun hintsAndPassEvidenceCannotEnableUnimplementedBackend() {
        val hint = GpuIdentity("Mali-G615", declaredVulkanVersion = WowGraphicsBackends.VK_1_3)
        assertFalse(WowGraphicsBackends.resolve(hint).allowed)
        val pass = CapabilityEvidence(WowGraphicsBackends.VK_1_3,
            ProbeResult.PASS, ProbeResult.PASS, ProbeResult.PASS, ProbeResult.PASS)
        assertFalse(WowGraphicsBackends.resolve(hint, pass).allowed)
        val old = pass.copy(rawPhysicalApi = (1 shl 22) or (2 shl 12) or 231)
        assertTrue(WowGraphicsBackends.resolve(hint, old).reasons.any { "版本低于" in it })
        assertFalse(decision("Maleoon 910", evidence = old).allowed)
        assertFalse(WowGraphicsBackends.resolve(GpuIdentity("Adreno 740", arm64 = false)).allowed)
        assertEquals("1.2.231", WowGraphicsBackends.versionLabel(old.rawPhysicalApi))
    }

    @Test fun auditOnlyIdentifiesConflictingEnv() {
        val keys = setOf("TU_DEBUG", "FD_DEV_FEATURES", "ADRENOTOOLS_DRIVER_PATH", "WRAPPER_VENDOR_ID",
            "WRAPPER_VK_VERSION", "VK_ICD_FILENAMES", "WINEPREFIX", "DISPLAY", "PULSE_LATENCY_MSEC")
        assertEquals(keys - setOf("WINEPREFIX", "DISPLAY", "PULSE_LATENCY_MSEC"),
            WowGraphicsBackends.conflictingSystemEnv(keys))
    }
}
