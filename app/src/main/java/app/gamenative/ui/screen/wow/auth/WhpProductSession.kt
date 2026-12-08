package app.gamenative.ui.screen.wow.auth

import android.content.Context
import app.gamenative.ui.screen.wow.WowClientDownloader
import app.gamenative.ui.screen.wow.auth.whp.WeHavePhonesBnetConfig
import com.winlator.container.Container
import com.winlator.core.GPUInformation
import com.winlator.alsaserver.ALSAClient
import com.winlator.xconnector.UnixSocketConfig
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.XEnvironment
import com.winlator.xenvironment.components.ALSAServerComponent
import com.winlator.xenvironment.components.NetworkInfoUpdateComponent
import com.winlator.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.xenvironment.components.XServerComponent
import com.winlator.xserver.XServer
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Opt-in experimental application only. The normal app cannot start WHP. */
internal object WhpProductSession {
    const val APK_ID = "app.wowforever.portrait.whpprobe"
    private data class Prepared(val guest: WhpGuestRoot.Guest, val container: Container,
                                val mode: WhpGuestRoot.Mode, val launchTarget: String)
    @Volatile private var prepared: Prepared? = null

    fun available(context: Context) = context.packageName == APK_ID
    fun officialGl(context: Context) = context.getSharedPreferences("whp_engine", Context.MODE_PRIVATE)
        .getBoolean("official_host_gl", true)
    fun setOfficialGl(context: Context, enabled: Boolean) {
        check(available(context))
        context.getSharedPreferences("whp_engine", Context.MODE_PRIVATE).edit()
            .putBoolean("official_host_gl", enabled).apply()
    }
    internal fun rendererMode(official: Boolean, gl: Boolean): String =
        if (official && gl) "gl" else "vulkan"
    internal fun applyRendererConfig(config: JSONObject, official: Boolean, gl: Boolean) {
        config.put("displayRendererMode", rendererMode(official, gl))
    }
    fun isId(id: String) = WhpGuestRoot.Mode.entries.any { it.id == id }
    fun isOfficial(id: String) = id == WhpGuestRoot.Mode.OFFICIAL.id
    fun has(context: Context, id: String) = available(context) && prepared?.container?.id == id
    fun container(context: Context, id: String): Container {
        check(available(context))
        return checkNotNull(prepared?.container?.takeIf { it.id == id }) {
            "WHP session is not prepared. Return to launcher."
        }
    }

    @Synchronized
    fun prepare(context: Context, root: File, official: Boolean, config: JSONObject): String {
        check(available(context))
        check(GPUInformation.isAdrenoGPU(context)) { "WHP 实验版仅支持 Adreno GPU" }
        check(File(root, "_forever_/Wow-ARM64.exe").isFile && File(root, "Data").isDirectory) {
            "WHP 需要完整现有游戏，不自动下载或安装"
        }
        if (official) OfficialBattleNetLogin.validate(context, root)
        val mode = if (official) WhpGuestRoot.Mode.OFFICIAL else WhpGuestRoot.Mode.BROWSER
        val port = File(context.filesDir, "whp-runtime-port").apply { mkdirs() }
        val log = WhpSessionLog.current()
        log?.event("embedded bundle verify begin")
        val bundle = WhpEmbeddedBundle.stage(context, port)
        log?.event("embedded bundle verified; guest install begin")
        val guest = WhpGuestRoot.install(port, bundle, mode)
        log?.event("guest installed mode=${mode.id}")
        check(File(guest.root, "usr/share/vulkan/icd.d/wrapper_icd.aarch64.json").isFile) {
            "WHP 运行时缺少 Vulkan wrapper，请使用新版运行时包"
        }
        WhpGuestRoot.mapGame(guest, root.canonicalFile)
        // Apply WHP's prefix initialization to both official and browser sessions.
        val preparedLaunchTarget = WhpRuntimeBootstrap.prepare(context, guest, checkNotNull(log))
        val container = Container(mode.id).apply {
            rootDir = guest.home
            loadData(config.apply {
                put("id", mode.id)
                put("name", "WoW Forever WHP")
                put("wineVersion", "proton-10.0-34-arm64ec-1")
                put("fexcoreVersion", "2508-0")
                put("drives", "G:" + root.canonicalPath)
                put("audioDriver", "alsa")
                // Container.loadData consumes displayRendererMode.
                WhpProductSession.applyRendererConfig(this, official, officialGl(context))
            })
            // Container.loadData recognizes displayRendererMode, not displayRenderer.
            // Also set through the typed setter so stale JSON cannot override this selection.
            displayRenderer = rendererMode(official, officialGl(context))
            saveData()
        }
        log?.event("host renderer requested=" + rendererMode(official, officialGl(context)) +
            " container=" + container.displayRenderer)
        val launchTarget = if (official) {
            log?.event("official installer/client prepare begin")
            prepareOfficial(context, guest, preparedLaunchTarget)
                .also { log?.event("official installer/client prepared target=$it") }
        } else ""
        prepared = Prepared(guest, container, mode, launchTarget)
        return mode.id
    }

    private fun prepareOfficial(context: Context, guest: WhpGuestRoot.Guest, launchTarget: String): String {
        val profile = OfficialBattleNetLogin.uiProfile(context)
        val flags = profile.flags
        val c = File(guest.prefix, "drive_c")
        val users = File(c, "users")
        val user = File(users, "xuser").takeIf { it.isDirectory }
            ?: users.listFiles()?.firstOrNull {
                it.isDirectory && it.name !in setOf("Public", "Default", "All Users", "Default User")
            }
        if (user != null) {
            val roaming = File(user, "AppData/Roaming/Battle.net")
            WeHavePhonesBnetConfig.prepareFirstLogin(roaming)
            OfficialBnetHardwarePreference.apply(File(roaming, "Battle.net.config"), profile.gpu)
        } else if (profile.gpu) {
            error("WHP Wine 用户目录不存在，无法设置战网 GPU 加速")
        }
        val existing = listOf("Program Files (x86)", "Program Files").firstOrNull {
            File(c, "$it/Battle.net/Battle.net.exe").isFile
        }
        if (existing == null) {
            val installer = OfficialBattleNetLogin.downloadInstaller(context)
            val dest = File(c, "whp-bnet-setup.exe")
            check(!Files.isSymbolicLink(dest.toPath()))
            Files.copy(installer.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        WhpSessionLog.current()?.event("official launch route=" + if (existing != null) "installed-client" else "installer")
        // Signed APK helper; native CreateProcessW with actual installed-client cwd.
        val helper = File(c, "whp-bnet-launch.exe")
        val stage = Files.createTempFile(c.toPath(), ".whp-launch-", ".tmp").toFile()
        try {
            check(!Files.isSymbolicLink(helper.toPath()))
            context.assets.open("whp-bnet-launch.exe").use { input ->
                stage.outputStream().use { input.copyTo(it) }
            }
            check(stage.length() > 0)
            Files.move(stage.toPath(), helper.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { stage.delete() }
        for ((name, value) in listOf("whp-bnet-flags.txt" to flags,
                "whp-bnet-graphics.txt" to if (profile.clientSideGraphics) "Y" else "N")) {
            val file = File(c, name)
            check(!Files.isSymbolicLink(file.toPath()))
            file.writeText(value + "\n")
        }
        val report = File(c, "whp-bnet-census.log")
        check(!Files.isSymbolicLink(report.toPath()))
        report.writeText("")
        WhpSessionLog.current()?.event("Battle.net profile=${profile.id} gpu=${profile.gpu} clientSideGraphics=${profile.clientSideGraphics}")
        return launchTarget
    }

    fun start(context: Context, container: Container, xServer: XServer, onExit: (Int) -> Unit): XEnvironment {
        check(available(context))
        val session = checkNotNull(prepared?.takeIf { it.container === container })
        val guest = session.guest
        val log = checkNotNull(WhpSessionLog.current())
        log.event("XServer session begin")
        check(container.rootDir.canonicalFile == guest.home.canonicalFile) { "WHP container was redirected to legacy ImageFS" }
        log.event("private container root verified")
        val host = File(context.filesDir, "w").apply { mkdirs() }
        check(host.isDirectory && !Files.isSymbolicLink(host.toPath()))
        val socketEnv = WhpHostSockets.connect(File(context.filesDir, "whp-runtime-port"), guest.root, host, log::event)
        log.event("socket aliases ready tmpBytes=${socketEnv.getValue("TMPDIR").toByteArray().size}")
        val env = WhpGuestProcess.environment(guest, socketEnv).toMutableMap().apply {
            put("WINEDEBUG", "-all,err+all,warn+x11drv,warn+module")
            // Same DNS environment contract as WHP's native ARM64EC launcher.
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val dns = cm?.activeNetwork?.let { cm.getLinkProperties(it) }?.dnsServers?.firstOrNull()?.hostAddress
            put("ANDROID_RESOLV_DNS", dns ?: "8.8.4.4")
            put("VK_ICD_FILENAMES", File(guest.root, "usr/share/vulkan/icd.d/wrapper_icd.aarch64.json").absolutePath)
            put("GALLIUM_DRIVER", "zink")
            put("WRAPPER_VK_VERSION", "1.3")
            put("WRAPPER_RESOURCE_TYPE", "auto")
            put("WRAPPER_DISABLE_PRESENT_WAIT", "0")
            put("ENABLE_BCN_COMPUTE", "1")
            put("BCN_COMPUTE_AUTO", "1")
            put("WRAPPER_EMULATE_BCN", "3")
            put("WRAPPER_MAX_IMAGE_COUNT", "0")
            put("MESA_VK_WSI_PRESENT_MODE", "mailbox")
            put("MESA_SHADER_CACHE_DISABLE", "false")
            put("FEX_MULTIBLOCK", "1")
            put("WINEESYNC", "1")
            val shim = File(guest.root, "usr/lib/libwehavephones_fdsan.so")
            if (shim.isFile) {
                put("LD_PRELOAD", listOfNotNull(get("LD_PRELOAD"), shim.absolutePath).filter { it.isNotBlank() }.joinToString(":"))
                put("WINE_FDSAN_LEVEL", "off")
            }
            val driver = File(guest.root, "opt/whp-drivers/turnip26.3.0-devel-1b51639c20")
            // Match the upstream profile on Adreno. System driver remains explicit fallback.
            val meta = File(driver, "meta.json")
            if (meta.isFile && context.getSharedPreferences("whp_engine", Context.MODE_PRIVATE).getBoolean("turnip", true)) {
                val name = JSONObject(meta.readText()).getString("libraryName")
                check(name.endsWith(".so") && name.matches(Regex("[A-Za-z0-9_.-]+")) && File(driver, name).isFile)
                put("ADRENOTOOLS_DRIVER_PATH", driver.absolutePath + "/")
                put("ADRENOTOOLS_DRIVER_NAME", name)
                put("ADRENOTOOLS_HOOKS_PATH", File(guest.root, "usr/lib").absolutePath)
            }
            put("WINE_ESYNC_RECYCLE", "wow-arm64.exe,wowt-arm64.exe,wowb-arm64.exe,wowclassic-arm64.exe,wowclassict-arm64.exe,wowclassicb-arm64.exe")
            put("WINEDLLOVERRIDES", "dxgi,d3d11=n,b")
            put("ANDROID_ASERVER_USE_SHM", "true")
        }
        log.event("guest environment ready turnip=${env.containsKey("ADRENOTOOLS_DRIVER_PATH")} esync=${env["WINEESYNC"]}")
        val args = if (session.mode == WhpGuestRoot.Mode.OFFICIAL) {
            val explorer = File(guest.prefix, "drive_c/windows/explorer.exe")
            val winhandler = listOf("drive_c/windows/winhandler.exe", "drive_c/windows/system32/winhandler.exe")
                .any { File(guest.prefix, it).isFile }
            log.event("desktop helper explorer=" + explorer.isFile + " winhandler=" + winhandler)
            if (explorer.isFile && winhandler) {
                WhpSessionLauncher.officialDesktopArgs(xServer.screenInfo.toString(), session.launchTarget)
            } else {
                log.event("desktop helper unavailable; direct native official launcher")
                listOf("C:\\whp-bnet-launch.exe")
            }
        } else {
            check(BattleNetBrowserLogin.enabled(context)) { "请启用浏览器登录" }
            BattleNetBrowserLogin.start(context, container).trim().split(Regex("\\s+"))
        }
        val image = ImageFs.find(guest.root).apply {
            createVariantFile("bionic")
            winePath = guest.wine.absolutePath
            home_path = guest.home.absolutePath
            wineprefix = guest.prefix.absolutePath
            cache_path = File(guest.home, ".cache").absolutePath
            config_path = File(guest.home, ".config").absolutePath
        }
        val environment = WhpSessionEnvironment(context, image, log)
        try {
            environment.addComponent(SysVSharedMemoryComponent(xServer,
                UnixSocketConfig.createSocket(host.path, UnixSocketConfig.SYSVSHM_SERVER_PATH)))
            environment.addComponent(XServerComponent(xServer,
                UnixSocketConfig.createSocket(host.path, UnixSocketConfig.XSERVER_PATH)))
            environment.addComponent(NetworkInfoUpdateComponent())
            environment.addComponent(ALSAServerComponent(
                UnixSocketConfig.createSocket(host.path, UnixSocketConfig.ALSA_SERVER_PATH),
                ALSAClient.Options.fromKeyValueSet(null)))
            environment.addComponent(WhpSessionLauncher(context, guest, env, args, log, onExit))
            // WHP queues WinHandler Lite for every desktop session before Wine starts.
            // The host queue dispatches it only after the guest WinHandler sends INIT.
            xServer.winHandler.exec("C:\\windows\\winhandler-lite.exe")
            log.event("WinHandler Lite start queued")
            environment.startEnvironmentComponents()
            log.event("host and guest launch returned")
            return environment
        } catch (e: Exception) {
            log.failure("environment", e)
            environment.stopEnvironmentComponents()
            BattleNetBrowserLogin.cancel()
            throw e
        }
    }
}
