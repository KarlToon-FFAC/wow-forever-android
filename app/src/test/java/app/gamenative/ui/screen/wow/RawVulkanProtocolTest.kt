package app.gamenative.ui.screen.wow

import org.junit.Assert.*
import org.junit.Test

class RawVulkanProtocolTest {
    private val sample = """
        schema=1
        scope=android-system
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
        extension_count=1
        extension_0=VK_KHR_swapchain
        transfer_readback=PASS
        status=PASS
    """.trimIndent()

    @Test fun rawOnlyNeverEnablesGuest() {
        val report=RawVulkanProtocol.parse(sample,0)
        assertEquals(ProbeResult.PASS,report.status)
        assertEquals("1.2.231", WowGraphicsBackends.versionLabel(report.physicalApi))
        assertEquals(ProbeResult.PASS,report.evidence().rawDevice)
        assertEquals(ProbeResult.UNKNOWN,report.evidence().guestD3d11)
        assertEquals(ProbeResult.UNKNOWN,report.evidence().present)
        assertFalse(WowGraphicsBackends.resolve(GpuIdentity("Maleoon 910"),report.evidence()).allowed)
    }

    @Test fun invalidOrIncompleteReportsFail() {
        listOf(
            sample.replace("scope=android-system","scope=guest"),
            sample.replace("device_count=1","device_count=2"),
            sample.replace("device_type=integrated","device_type=cpu"),
            sample.replace("transfer_readback=PASS","transfer_readback=FAIL"),
            sample.replace("physical_api=4202727","physical_api=invalid"),
            sample.replace("extension_0=VK_KHR_swapchain",""),
            sample+"\nstatus=PASS",
            sample.substringBefore("status=PASS"),
        ).forEach { assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(it,0).status) }
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse(sample,139).status)
        assertEquals(ProbeResult.FAIL,RawVulkanProtocol.parse("x".repeat(RawVulkanProtocol.MAX_BYTES+1),0).status)
    }

    @Test fun nativeFailurePreservesKnownPropertiesWithoutPassing() {
        val r=RawVulkanProtocol.parse(sample.substringBefore("transfer_readback=")+
            "failure_stage=wait_fence\nvk_result=2\nstatus=FAIL",1)
        assertEquals(ProbeResult.FAIL,r.status)
        assertNotNull(r.physicalApi)
        assertEquals("wait_fence",r.fields["failure_stage"])
    }
}
