package app.gamenative.ui.screen.wow

import android.content.Context
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.FileUtils
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.ImageFsInstaller
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

/** Bundled Wine/Proton + DXVK asset versions used by the WoW container. */
internal const val PROTON_VERSION = "proton-11.0-90624-arm64ec"
internal const val DXVK_VERSION = "2.4.1-wow-aarch64-test"

/**
 * Extracts Proton / DXVK / Turnip once per process. Safe from [app.gamenative.PluviaApp] onCreate
 * (earliest overlap with UI), the launcher screen, and [prepareLaunch]; a second call after
 * success is a no-op.
 */
internal object BundledComponentsWarmup {
    private val lock = Any()
    private val ready = AtomicBoolean(false)

    /** Test hook: pretend the process has never warmed components. */
    internal fun resetForTests() {
        synchronized(lock) { ready.set(false) }
    }

    fun isReady(): Boolean = ready.get()

    fun ensure(context: Context, onStatus: (String) -> Unit = {}) {
        if (ready.get()) return
        synchronized(lock) {
            if (ready.get()) return
            val t0 = LaunchTiming.start("bundled-components")
            installBundledComponents(context, onStatus)
            LaunchTiming.end(t0, "bundled-components")
            ready.set(true)
        }
    }
}

private fun installBundledComponents(context: Context, onStatus: (String) -> Unit) {
    DriverCatalog.BUNDLED_ASSETS.forEach { (name, asset) ->
        installDriver(context, name, asset, onStatus)
    }

    val protonDir = File(ImageFs.getSharedProtonDir(context), PROTON_VERSION)
    if (!File(protonDir, "profile.json").exists() || !File(protonDir, "bin/wine").exists()) {
        onStatus("解压 Proton 11 ARM64EC（约 10 秒）…")
        check(extractBundledWcp(context, "$PROTON_VERSION.wcp", protonDir)) {
            "Failed to extract Proton or graphics components."
        }
        File(protonDir, "bin").listFiles()?.forEach {
            it.setExecutable(true, false)
            it.setReadable(true, false)
        }
    }

    val dxvkDir = File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_DXVK), DXVK_VERSION)
    if (!File(dxvkDir, "profile.json").exists()) {
        onStatus("解压 DXVK ARM64…")
        if (!extractBundledWcp(context, "dxvk-$DXVK_VERSION.wcp", dxvkDir)) Timber.e("Failed to extract DXVK")
    }

    ImageFsInstaller.ensureBionicLib(context, ImageFs.find(context).rootDir)
    // Throwaway scan warms page cache for later ContentsManager instances; once per process is enough.
    ContentsSyncOnce.sync(context)
}

/** Once-per-process ContentsManager.syncContents (instance state is discarded; disk warm remains). */
internal object ContentsSyncOnce {
    private val done = AtomicBoolean(false)
    fun resetForTests() { done.set(false) }
    fun sync(context: Context) {
        if (done.get()) {
            LaunchTiming.mark("contents-sync-skipped")
            return
        }
        synchronized(this) {
            if (done.get()) {
                LaunchTiming.mark("contents-sync-skipped")
                return
            }
            val t0 = LaunchTiming.start("contents-sync")
            ContentsManager(context).syncContents()
            LaunchTiming.end(t0, "contents-sync")
            done.set(true)
        }
    }
}

private fun installDriver(context: Context, driverName: String, assetZip: String, onStatus: (String) -> Unit) {
    val driverDir = File(context.filesDir, "contents/adrenotools/$driverName")
    if (File(driverDir, "meta.json").exists()) return
    onStatus("正在安装驱动 $driverName…")
    driverDir.mkdirs()
    if (!FileUtils.extractZipFromAssets(context, "bundled_components/$assetZip", driverDir)) {
        Timber.e("Error extracting driver $driverName from $assetZip")
    }
}

private fun extractBundledWcp(context: Context, assetName: String, destination: File): Boolean {
    destination.mkdirs()
    return TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "bundled_components/$assetName", destination)
}

/**
 * Process-local cache of APK asset bytes so addon installs do not re-open the same assets on every
 * launch within one process.
 */
internal object AddonAssetCache {
    private val cache = ConcurrentHashMap<String, ByteArray>()

    fun resetForTests() { cache.clear() }

    fun bytes(context: Context, path: String): ByteArray =
        cache.getOrPut(path) {
            context.assets.open(path).use { it.readBytes() }
        }

    fun map(context: Context, dir: String, names: List<String>): Map<String, ByteArray> =
        names.associateWith { bytes(context, "$dir/$it") }
}

/** Lightweight launch timing breadcrumbs (logcat). Not a phone wall-clock measurement. */
internal object LaunchTiming {
    fun start(label: String): Long {
        val t = System.nanoTime()
        Timber.i("LaunchTiming begin %s", label)
        return t
    }

    fun end(startedAt: Long, label: String = "") {
        val ms = (System.nanoTime() - startedAt) / 1_000_000L
        Timber.i("LaunchTiming end %s %dms", label, ms)
    }

    fun mark(label: String) {
        Timber.i("LaunchTiming mark %s", label)
    }
}
