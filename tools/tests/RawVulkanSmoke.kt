package app.gamenative.ui.screen.wow
fun main() {
    var n=0
    fun verify(b:Boolean, label:String) { check(b){label}; n++; println("PASS $label") }
    val sample="""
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
    val r=RawVulkanProtocol.parse(sample,0)
    verify(r.status==ProbeResult.PASS,"valid raw report")
    verify(WowGraphicsBackends.versionLabel(r.physicalApi)=="1.2.231","exact physical Vulkan version")
    verify(r.evidence().rawDevice==ProbeResult.PASS,"raw evidence only")
    verify(r.evidence().guestD3d11==ProbeResult.UNKNOWN,"guest untested")
    verify(r.evidence().present==ProbeResult.UNKNOWN,"present untested")
    verify(!WowGraphicsBackends.resolve(GpuIdentity("Maleoon 910"),r.evidence()).allowed,"Maleoon gate remains closed")
    verify(!WowGraphicsBackends.resolve(GpuIdentity("Mali-G615"),r.evidence()).allowed,"Mali gate remains closed")
    verify(WowGraphicsBackends.resolve(GpuIdentity("Mali-G615"),r.evidence()).reasons.any { "版本低于" in it },"Vulkan 1.2 rejected for 1.3 candidate")
    listOf(
        "scope mismatch" to sample.replace("scope=android-system","scope=guest"),
        "ambiguous device" to sample.replace("device_count=1","device_count=2"),
        "software CPU" to sample.replace("device_type=integrated","device_type=cpu"),
        "readback failed" to sample.replace("transfer_readback=PASS","transfer_readback=FAIL"),
        "invalid api" to sample.replace("physical_api=4202727","physical_api=invalid"),
        "missing extension" to sample.replace("extension_0=VK_KHR_swapchain",""),
        "duplicate status" to sample+"\nstatus=PASS",
        "truncated report" to sample.substringBefore("status=PASS"),
        "oversized report" to "x".repeat(RawVulkanProtocol.MAX_BYTES+1),
        "malformed line" to sample+"\ninvalid"
    ).forEach { (label, value) -> verify(RawVulkanProtocol.parse(value,0).status==ProbeResult.FAIL,label) }
    verify(RawVulkanProtocol.parse(sample,139).status==ProbeResult.FAIL,"native crash")
    val f=RawVulkanProtocol.parse(sample.substringBefore("transfer_readback=")+"failure_stage=wait_fence\nvk_result=2\nstatus=FAIL",1)
    verify(f.status==ProbeResult.FAIL,"native timeout failure")
    verify(f.physicalApi==r.physicalApi,"preserve partial physical identity")
    verify(f.fields["failure_stage"]=="wait_fence","preserve failing stage")
    verify(WowGraphicsBackends.resolve(GpuIdentity("Adreno (TM) 740")).allowed,"legacy Adreno path")
    println("P1 protocol smoke: $n checks passed")
}
