package app.gamenative.ui.screen.wow

/** Strictly scoped to a single run of the bundled stock Vulkan probe. */
internal data class RawVulkanReport(
    val status: ProbeResult,
    val fields: Map<String, String>,
    val issue: String? = null,
) {
    val physicalApi: Int? get() = fields["physical_api"]?.toIntOrNull()?.takeIf { it >= (1 shl 22) }
    fun sampleStatus(format: String): String = fields["sample_$format"] ?: "UNKNOWN"
    fun evidence(): CapabilityEvidence = CapabilityEvidence(
        rawPhysicalApi = physicalApi,
        rawDevice = status,
    )
    fun display(): String = buildString {
        appendLine("真实系统 Vulkan 探针（非 Guest / 非 DXVK）: $status")
        appendLine("物理 API: ${WowGraphicsBackends.versionLabel(physicalApi)}")
        appendLine("实际采样: RGBA8=${sampleStatus("rgba8")}, BC1=${sampleStatus("bc1")}, BC2=${sampleStatus("bc2")}, BC3=${sampleStatus("bc3")}")
        issue?.let { appendLine(it) }
        fields.forEach { (k, v) -> appendLine("$k=$v") }
    }
}

internal object RawVulkanProtocol {
    const val MAX_BYTES = 128 * 1024
    private val keyPattern = Regex("[a-zA-Z0-9_]{1,80}")

    fun failure(reason: String) = RawVulkanReport(ProbeResult.FAIL, emptyMap(), reason)

    fun parse(output: String, exitCode: Int): RawVulkanReport {
        if (output.length > MAX_BYTES) return failure("探针报告过大")
        val fields = linkedMapOf<String, String>()
        for (line in output.lineSequence()) {
            if (line.isEmpty()) continue
            val split = line.indexOf('=')
            if (split <= 0) return failure("探针报告格式错误")
            val k = line.substring(0, split)
            val v = line.substring(split + 1)
            if (!keyPattern.matches(k) || v.length > 512 || fields.put(k, v) != null)
                return failure("探针字段重复或格式错误")
        }
        if (fields["schema"] != "1" || fields["scope"] != "android-system")
            return failure("探针版本或作用域不匹配")
        val report = RawVulkanReport(ProbeResult.FAIL, fields.toMap())
        if (exitCode != 0 || fields["status"] != "PASS")
            return report.copy(issue = "探针未通过 (exit=$exitCode, stage=${fields["failure_stage"] ?: "unknown"})")
        val required = listOf("device_name", "device_type", "vendor_id", "device_id", "driver_version",
            "loader_api", "graphics_queue", "extension_count", "pipeline_cache_uuid")
        if (report.physicalApi == null || fields["device_count"] != "1" ||
            fields["device_type"] == "cpu" || fields["transfer_readback"] != "PASS" ||
            required.any { fields[it].isNullOrBlank() })
            return report.copy(issue = "PASS 报告缺少真实设备或回读证据")
        val count = fields["extension_count"]?.toIntOrNull()
        if (count == null || count !in 0..512 || (0 until count).any { fields["extension_$it"].isNullOrBlank() })
            return report.copy(issue = "扩展列表不完整")
        return report.copy(status = ProbeResult.PASS)
    }
}
