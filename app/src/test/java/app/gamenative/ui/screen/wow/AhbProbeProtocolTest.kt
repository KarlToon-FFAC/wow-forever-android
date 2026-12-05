package app.gamenative.ui.screen.wow

import org.junit.Assert.*
import org.junit.Test

class AhbProbeProtocolTest {
    private val sample = """
        schema=1
        scope=android-ahb
        loader_api=4206592
        device_count=1
        physical_api=4202727
        device_name=Maleoon 910
        device_type=integrated
        vendor_id=6629
        device_id=268439552
        driver_version=386416813
        pipeline_cache_uuid=00000000000000000000000000000000
        graphics_queue=0
        extension_count=0
        ahb_import=PASS
        ahb_readback=PASS
        status=PASS
    """.trimIndent()

    @Test fun importIsNotPresentOrRawEvidence() {
        val r=RawVulkanProtocol.parse(sample,0,"android-ahb")
        assertEquals(ProbeResult.PASS,r.status)
        assertEquals(ProbeResult.UNKNOWN,r.evidence().present)
        assertEquals(ProbeResult.UNKNOWN,r.evidence().rawDevice)
        assertNull(r.evidence().rawPhysicalApi)
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(sample,0).status)
    }

    @Test fun failuresAndMissingReadback() {
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(sample,139,"android-ahb").status)
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(sample.replace("ahb_readback=PASS",""),0,"android-ahb").status)
        val skipped="schema=1\nscope=android-ahb\nahb_reason=missing_ahb_or_foreign_queue_extension\nahb_import=SKIP\nstatus=PARTIAL"
        assertEquals(ProbeResult.UNKNOWN,RawVulkanProtocol.parse(skipped,2,"android-ahb").status)
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(skipped,0,"android-ahb").status)
    }
}
