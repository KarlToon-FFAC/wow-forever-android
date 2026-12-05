package app.gamenative.ui.screen.wow

/** Strictly scoped to a single run of the bundled stock Vulkan probe. */
internal data class RawVulkanReport(
    val status: ProbeResult,
    val fields: Map<String, String>,
    val issue: String? = null,
    val scope: String = "android-system",
) {
    val physicalApi: Int? get() = fields["physical_api"]?.toIntOrNull()?.takeIf { it >= (1 shl 22) }
    fun sampleStatus(format: String): String = fields["sample_$format"] ?: "UNKNOWN"
    fun evidence(): CapabilityEvidence = CapabilityEvidence(
        rawPhysicalApi = physicalApi.takeIf { scope == "android-system" },
        rawDevice = if (scope == "android-system") status else ProbeResult.UNKNOWN,
    )
    fun display(): String = buildString {
        appendLine(if (scope == "android-ahb") "AHardwareBuffer 导入/回读: $status" else "真实系统 Vulkan 探针（非 Guest / 非 DXVK）: $status")
        appendLine("物理 API: ${WowGraphicsBackends.versionLabel(physicalApi)}")
        if (scope == "android-ahb") {
            appendLine("AHB import=${fields["ahb_import"] ?: "UNKNOWN"}, readback=${fields["ahb_readback"] ?: "UNKNOWN"}")
            appendLine("仅导入与 GPU 回读；跨进程共享/同步及屏幕呈现仍未验证")
        } else appendLine("实际采样: RGBA8=${sampleStatus("rgba8")}, BC1=${sampleStatus("bc1")}, BC2=${sampleStatus("bc2")}, BC3=${sampleStatus("bc3")}")
        issue?.let { appendLine(it) }
        fields.forEach { (k, v) -> appendLine("$k=$v") }
    }
}

internal object RawVulkanProtocol {
    const val MAX_BYTES = 128 * 1024
    private val keyPattern = Regex("[a-zA-Z0-9_]{1,80}")

    fun failure(reason: String, scope: String = "android-system") = RawVulkanReport(ProbeResult.FAIL, emptyMap(), reason, scope)

    fun parse(output: String, exitCode: Int, expectedScope: String = "android-system"): RawVulkanReport {
        fun invalid(reason: String) = failure(reason, expectedScope)
        if (output.length > MAX_BYTES) return invalid("探针报告过大")
        val fields = linkedMapOf<String, String>()
        for (line in output.lineSequence()) {
            if (line.isEmpty()) continue
            val split = line.indexOf('=')
            if (split <= 0) return invalid("探针报告格式错误")
            val k = line.substring(0, split)
            val v = line.substring(split + 1)
            if (!keyPattern.matches(k) || v.length > 512 || fields.put(k, v) != null)
                return invalid("探针字段重复或格式错误")
        }
        if (fields["schema"] != "1" || fields["scope"] != expectedScope || expectedScope !in setOf("android-system", "android-ahb"))
            return invalid("探针版本或作用域不匹配")
        val report = RawVulkanReport(ProbeResult.FAIL, fields.toMap(), scope = expectedScope)
        if (expectedScope == "android-ahb" && exitCode == 2 && fields["status"] == "PARTIAL" && fields["ahb_import"] == "SKIP")
            return report.copy(status = ProbeResult.UNKNOWN, issue = "AHB 不支持或先决条件不足: ${fields["ahb_reason"] ?: "unknown"}")
        if (exitCode != 0 || fields["status"] != "PASS")
            return report.copy(issue = "探针未通过 (exit=$exitCode, stage=${fields["failure_stage"] ?: "unknown"})")
        val required = listOf("device_name", "device_type", "vendor_id", "device_id", "driver_version",
            "loader_api", "graphics_queue", "extension_count", "pipeline_cache_uuid")
        if (report.physicalApi == null || fields["device_count"] != "1" ||
            fields["device_type"] == "cpu" ||
            (if (expectedScope == "android-ahb") fields["ahb_import"] != "PASS" || fields["ahb_readback"] != "PASS"
             else fields["transfer_readback"] != "PASS") ||
            required.any { fields[it].isNullOrBlank() })
            return report.copy(issue = "PASS 报告缺少真实设备或回读证据")
        val count = fields["extension_count"]?.toIntOrNull()
        if (count == null || count !in 0..512 || (0 until count).any { fields["extension_$it"].isNullOrBlank() })
            return report.copy(issue = "扩展列表不完整")
        return report.copy(status = ProbeResult.PASS)
    }
}
