package app.gamenative.ui.screen.wow

import java.util.Locale

/** Pure policy. A renderer name identifies a family, not Vulkan capabilities. */
internal enum class GpuFamily { ADRENO_7XX, ADRENO_8XX, ADRENO_OTHER, MALI, MALEOON, UNKNOWN }
internal enum class GpuTransport { ADRENOTOOLS, ANDROID_SYSTEM, PANVK_KBASE, BRIDGE }
internal enum class BackendReadiness { LEGACY, CANDIDATE, RESEARCH }
internal enum class ProbeResult { UNKNOWN, PASS, FAIL }

internal data class GpuIdentity(
    val renderer: String,
    val soc: String = "",
    val hardware: String = "",
    val declaredVulkanVersion: Int? = null,
    val androidApi: Int? = null,
    val arm64: Boolean? = null,
)

internal data class BackendSpec(
    val id: String,
    val family: GpuFamily,
    val transport: GpuTransport,
    val readiness: BackendReadiness,
    val driverFamily: String?,
    val dxvkCandidate: String?,
    val minRawApi: Int?,
    val screenSize: String,
)

internal data class CapabilityEvidence(
    val rawPhysicalApi: Int? = null,
    val rawDevice: ProbeResult = ProbeResult.UNKNOWN,
    val guestD3d11: ProbeResult = ProbeResult.UNKNOWN,
    val present: ProbeResult = ProbeResult.UNKNOWN,
    val components: ProbeResult = ProbeResult.UNKNOWN,
)

internal data class BackendDecision(
    val family: GpuFamily,
    val candidates: List<BackendSpec>,
    val allowed: Boolean,
    val reasons: List<String>,
) {
    val preferred: BackendSpec? get() = candidates.firstOrNull()
}

internal object WowGraphicsBackends {
    const val DXVK_LEGACY = "2.4.1-wow-aarch64-test"
    const val VK_1_3 = (1 shl 22) or (3 shl 12)
    private val known8Soc = setOf("SM8735", "SM8750", "SM8845", "SM8850")
    private val adrenoModel = Regex("""\b([678][0-9]{2})\b""")
    private val adrenoToken = Regex("""\badreno\b""")
    private val maliToken = Regex("""\b(?:mali|immortalis)\b""")
    private val maleoonToken = Regex("""\bmaleoon\b""")
    private val legacy7 = BackendSpec("adreno-turnip-7xx", GpuFamily.ADRENO_7XX,
        GpuTransport.ADRENOTOOLS, BackendReadiness.LEGACY, "a7xx", DXVK_LEGACY, null, "1920x1080")
    private val legacy8 = BackendSpec("adreno-turnip-8xx", GpuFamily.ADRENO_8XX,
        GpuTransport.ADRENOTOOLS, BackendReadiness.LEGACY, "a8xx", DXVK_LEGACY, null, "1280x720")
    private val maliStock = BackendSpec("mali-system", GpuFamily.MALI,
        GpuTransport.ANDROID_SYSTEM, BackendReadiness.CANDIDATE, null,
        "2.4.1-wow-aarch64-mali", VK_1_3, "1280x720")
    private val maliPanVk = BackendSpec("mali-panvk", GpuFamily.MALI,
        GpuTransport.PANVK_KBASE, BackendReadiness.CANDIDATE, null, null, null, "1280x720")
    private val maliBridge = BackendSpec("mali-bridge", GpuFamily.MALI,
        GpuTransport.BRIDGE, BackendReadiness.RESEARCH, null, null, null, "1280x720")
    private val maleoonStock = BackendSpec("maleoon-system", GpuFamily.MALEOON,
        GpuTransport.ANDROID_SYSTEM, BackendReadiness.CANDIDATE, null, null, null, "1280x720")

    fun classify(identity: GpuIdentity): GpuFamily {
        val renderer = identity.renderer.lowercase(Locale.ROOT)
        val soc = identity.soc.trim().uppercase(Locale.ROOT)
        if (listOf("swiftshader", "llvmpipe", "software renderer").any { it in renderer })
            return GpuFamily.UNKNOWN
        val adreno = adrenoToken.containsMatchIn(renderer)
        val mali = maliToken.containsMatchIn(renderer)
        val maleoon = maleoonToken.containsMatchIn(renderer)
        if (listOf(adreno, mali, maleoon).count { it } != 1) return GpuFamily.UNKNOWN
        if (soc in known8Soc && !adreno) return GpuFamily.UNKNOWN
        if (soc.contains("KIRIN") && soc.contains("9010") && !maleoon) return GpuFamily.UNKNOWN
        if (maleoon) return GpuFamily.MALEOON
        if (mali) return GpuFamily.MALI
        val model = adrenoModel.find(renderer)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            model in 700..799 && soc !in known8Soc -> GpuFamily.ADRENO_7XX
            model in 800..899 -> GpuFamily.ADRENO_8XX
            model == null && soc in known8Soc -> GpuFamily.ADRENO_8XX
            model in 700..799 -> GpuFamily.UNKNOWN
            else -> GpuFamily.ADRENO_OTHER
        }
    }

    fun candidates(family: GpuFamily): List<BackendSpec> = when (family) {
        GpuFamily.ADRENO_7XX -> listOf(legacy7)
        GpuFamily.ADRENO_8XX -> listOf(legacy8)
        GpuFamily.MALI -> listOf(maliStock, maliPanVk, maliBridge)
        GpuFamily.MALEOON -> listOf(maleoonStock)
        else -> emptyList()
    }

    fun resolve(identity: GpuIdentity, evidence: CapabilityEvidence = CapabilityEvidence()): BackendDecision {
        val family = classify(identity)
        val options = candidates(family)
        val first = options.firstOrNull()
        val reasons = mutableListOf<String>()
        if (identity.arm64 == false) reasons.add("需要 ARM64 Android 运行环境")
        if (first == null) reasons.add("未识别或未验证的 GPU，不允许回退 Turnip")
        else if (first.readiness != BackendReadiness.LEGACY) {
            if (evidence.rawPhysicalApi == null) reasons.add("缺少真实物理设备 Vulkan API 探测")
            else if (first.minRawApi != null && evidence.rawPhysicalApi < first.minRawApi)
                reasons.add("物理设备 Vulkan 版本低于候选 DXVK 路线门槛")
            if (first.dxvkCandidate == null) reasons.add("尚未锁定兼容的 Windows ARM64 DXVK")
            if (evidence.rawDevice != ProbeResult.PASS) reasons.add("系统 Vulkan device/submit 未验证")
            if (evidence.guestD3d11 != ProbeResult.PASS) reasons.add("Guest D3D11 FL11_0 未验证")
            if (evidence.present != ProbeResult.PASS) reasons.add("画面呈现/AHB 未验证")
            if (evidence.components != ProbeResult.PASS) reasons.add("驱动与组件完整性/ABI 未验证")
            reasons.add("P0 候选后端尚未接入运行时，禁止启动")
        }
        return BackendDecision(family, options, reasons.isEmpty(), reasons.toList())
    }

    /** Audit only in P0. Future system backends must sanitize after the final env merge. */
    fun conflictingSystemEnv(keys: Set<String>): Set<String> = keys.filterTo(mutableSetOf()) {
        it.startsWith("ADRENOTOOLS_") || it.startsWith("TU_") || it.startsWith("FD_") ||
            it in setOf("WRAPPER_DEVICE_NAME", "WRAPPER_DEVICE_ID", "WRAPPER_VENDOR_ID",
                "WRAPPER_VK_VERSION", "VK_ICD_FILENAMES", "VK_DRIVER_FILES",
                "VK_ADD_DRIVER_FILES", "DXVK_FILTER_DEVICE_NAME", "MESA_VK_DEVICE_SELECT")
    }

    fun versionLabel(version: Int?): String = if (version == null) "未知" else
        "${(version ushr 22) and 0x7f}.${(version ushr 12) and 0x3ff}.${version and 0xfff}"

    fun describe(identity: GpuIdentity, decision: BackendDecision): String = buildString {
        appendLine("GPU: ${identity.renderer.ifBlank { "未知" }}")
        appendLine("SoC: ${identity.soc.ifBlank { "未知" }}")
        appendLine("Android API: ${identity.androidApi ?: "未知"}")
        appendLine("ARM64: ${identity.arm64 ?: "未知"}")
        appendLine("分类: ${decision.family}")
        appendLine("系统声明 Vulkan（非物理设备探测）: ${versionLabel(identity.declaredVulkanVersion)}")
        appendLine("候选: ${decision.candidates.joinToString { it.id }.ifBlank { "无" }}")
        if (decision.allowed) append("沿用原 Adreno 启动路径")
        else append(decision.reasons.joinToString("\n"))
    }
}
