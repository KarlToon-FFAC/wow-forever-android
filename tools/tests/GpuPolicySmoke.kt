package app.gamenative.ui.screen.wow
fun main() {
    var n = 0
    fun verify(b: Boolean) { check(b); n++ }
    fun d(r:String,s:String="")=WowGraphicsBackends.resolve(GpuIdentity(r,s))
    verify(d("Adreno (TM) 740").allowed && d("Adreno (TM) 740").preferred?.driverFamily == "a7xx")
    verify(d("Adreno (TM) 830", "SM8750").allowed && d("Adreno (TM) 830", "SM8750").preferred?.driverFamily == "a8xx")
    verify(d("Adreno 840").allowed)
    verify(!d("Adreno 650").allowed)
    verify(!d("Adreno A12").allowed)
    for (r in listOf("Mali-G615 MC6", "Mali-G720", "Immortalis-G925")) {
        val x=d(r); verify(x.family == GpuFamily.MALI && !x.allowed && x.candidates.none { it.transport == GpuTransport.ADRENOTOOLS })
    }
    verify(d("Maleoon 910", "Kirin 9010").family == GpuFamily.MALEOON && d("Maleoon 910").candidates.map { it.id } == listOf("maleoon-system"))
    verify(!d("Maleoon 910").allowed)
    for (r in listOf("", "unknown", "SwiftShader", "Adreno Mali", "PowerVR")) verify(!d(r).allowed && d(r).family==GpuFamily.UNKNOWN)
    verify(!d("Mali-G615", "SM8750").allowed)
    verify(!d("Adreno 740", "Kirin 9010").allowed)
    verify(!d("Adreno 740", "SM8750").allowed)
    val hint = GpuIdentity("Mali-G615", declaredVulkanVersion=WowGraphicsBackends.VK_1_3)
    verify(!WowGraphicsBackends.resolve(hint).allowed)
    val pass = CapabilityEvidence(WowGraphicsBackends.VK_1_3, ProbeResult.PASS, ProbeResult.PASS, ProbeResult.PASS, ProbeResult.PASS)
    verify(!WowGraphicsBackends.resolve(hint,pass).allowed)
    val api=(1 shl 22) or (2 shl 12) or 231
    verify(WowGraphicsBackends.resolve(hint,pass.copy(rawPhysicalApi=api)).reasons.any { "版本低于" in it })
    verify(WowGraphicsBackends.versionLabel(api)=="1.2.231")
    verify(!WowGraphicsBackends.resolve(GpuIdentity("Adreno 740", arm64=false)).allowed)
    verify(WowGraphicsBackends.conflictingSystemEnv(setOf("TU_DEBUG","ADRENOTOOLS_DRIVER_PATH","WINEPREFIX","DISPLAY"))==setOf("TU_DEBUG","ADRENOTOOLS_DRIVER_PATH"))
    println("WFP GPU policy smoke: $n checks passed")
}
