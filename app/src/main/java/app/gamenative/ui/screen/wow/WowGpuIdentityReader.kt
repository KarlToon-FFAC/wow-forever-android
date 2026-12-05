package app.gamenative.ui.screen.wow

import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Fresh EGL identity only; no Vulkan JNI calls, no guessed capability.
 * The caller runs on Dispatchers.IO. A bounded wait avoids the legacy renderer
 * helper's unbounded wait on unsupported hardware. A native hang is not killable
 * by interrupt; a separate process is required for the later Vulkan probe.
 */
internal object WowGpuIdentityReader {
    private val executor = Executors.newSingleThreadExecutor { work ->
        Thread(work, "wfp-gpu-identity").apply { isDaemon = true }
    }

    fun read(context: Context): GpuIdentity {
        val future = executor.submit<String> { readEglRenderer() }
        val renderer = try {
            future.get(3, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            ""
        } catch (_: Exception) {
            future.cancel(true)
            ""
        }
        val declared = runCatching {
            context.packageManager.systemAvailableFeatures
                ?.filter { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                ?.maxOfOrNull { it.version }?.takeIf { it > 0 }
        }.getOrNull()
        return GpuIdentity(
            renderer = renderer,
            soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else "",
            hardware = Build.HARDWARE.orEmpty(),
            declaredVulkanVersion = declared,
            androidApi = Build.VERSION.SDK_INT,
            arm64 = Build.SUPPORTED_ABIS.contains("arm64-v8a"),
        )
    }

    private fun readEglRenderer(): String {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return ""
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        var initialized = false
        try {
            val version = IntArray(2)
            initialized = EGL14.eglInitialize(display, version, 0, version, 1)
            if (!initialized) return ""
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attrs = intArrayOf(EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE)
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) || count[0] == 0)
                return ""
            val config = configs[0] ?: return ""
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) return ""
            surface = EGL14.eglCreatePbufferSurface(display, config,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE) return ""
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return ""
            return GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
        } finally {
            if (initialized) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            EGL14.eglReleaseThread()
        }
    }
}
