package app.gamenative.ui.screen.wow

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.winlator.core.GPUInformation

/** No Vulkan JNI calls here: legacy helpers can return guessed versions or crash.
 * PackageManager metadata is informational only, never a capability gate.
 */
internal object WowGpuIdentityReader {
    fun read(context: Context): GpuIdentity {
        val renderer = runCatching { GPUInformation.getRenderer(context) }.getOrNull().orEmpty()
        val declared = runCatching {
            context.packageManager.systemAvailableFeatures
                ?.filter { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                ?.maxOfOrNull { it.version }?.takeIf { it > 0 }
        }.getOrNull()
        return GpuIdentity(
            renderer = renderer,
            soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else "",
            hardware = Build.HARDWARE,
            declaredVulkanVersion = declared,
            androidApi = Build.VERSION.SDK_INT,
            arm64 = Build.SUPPORTED_ABIS.contains("arm64-v8a"),
        )
    }
}
