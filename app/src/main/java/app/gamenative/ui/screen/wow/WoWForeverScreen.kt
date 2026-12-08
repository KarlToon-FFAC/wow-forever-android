package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import android.os.Environment
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.screen.wow.auth.BattleNetBrowserLogin
import app.gamenative.ui.screen.wow.auth.OfficialBattleNetLogin
import app.gamenative.ui.screen.wow.auth.OfficialGpuEngine
import app.gamenative.ui.screen.wow.auth.WowLoginProfiles
import app.gamenative.ui.screen.wow.auth.WhpProductSession
import app.gamenative.ui.screen.wow.auth.WhpSessionLog
import app.gamenative.ui.screen.wow.WowClientDownloader.BUILD_INFO
import app.gamenative.ui.screen.wow.WowClientDownloader.EXE_NAME
import app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_PRODUCT
import app.gamenative.ui.screen.wow.WowClientDownloader.TARGET_PRODUCT
import app.gamenative.ui.theme.WowBackgroundGradient
import app.gamenative.ui.theme.WowBronze
import app.gamenative.ui.theme.WowError
import app.gamenative.ui.theme.WowGold
import app.gamenative.ui.theme.WowMuted
import app.gamenative.ui.theme.WowSubtle
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.utils.AppUpdater
import app.gamenative.utils.StorageUtils
import app.gamenative.utils.renderReleaseNotes
import app.gamenative.data.ShooterModeConfig
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.FileUtils
import com.winlator.core.GPUInformation
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.ImageFsInstaller
import app.gamenative.utils.BrightnessManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val CONTAINER_ID = "wow_forever"
// Internal experimental Windows prefix only; never a second WoW installation.
internal const val OFFICIAL_CONTAINER_ID = "wow_forever_bnet_clean"
internal const val SHARED_ENGINE_BROWSER_ID = "wow_forever_browser_shared_engine"
internal fun isWowContainer(id: String) = id == CONTAINER_ID || id == OFFICIAL_CONTAINER_ID || id == SHARED_ENGINE_BROWSER_ID || WhpProductSession.isId(id)
private const val READY_STATUS = "就绪，可启动"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WoWForeverScreen(
    onLaunch: (appId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gpu = remember { GpuProfile.detect(context) }
    val whpCandidate = WhpProductSession.available(context)

    var gamePath by remember { mutableStateOf(GamePath.load(context)) }
    var files by remember { mutableStateOf(GamePath.Status()) }
    var isLaunching by remember { mutableStateOf(false) }
    var launchJob by remember { mutableStateOf<Job?>(null) }
    var browserLogin by remember { mutableStateOf(BattleNetBrowserLogin.enabled(context)) }
    var officialLogin by remember { mutableStateOf(OfficialBattleNetLogin.enabled(context)) }
    var officialUiProfile by remember { mutableStateOf(OfficialBattleNetLogin.uiProfile(context)) }
    var whpHostGl by remember { mutableStateOf(WhpProductSession.officialGl(context)) }
    var sharedBrowserEngine by remember { mutableStateOf(OfficialBattleNetLogin.sharedBrowserEngine(context)) }
    var perfMode by remember { mutableStateOf(PerfMode.load(context)) }
    var identity by remember { mutableStateOf(WowMachineIdentity.load(context)) }
    var showIdentityDialog by remember { mutableStateOf(false) }
    var showIdentityResetConfirm by remember { mutableStateOf(false) }
    var driverChoice by remember { mutableStateOf(DriverCatalog.current(context, gpu.family)) }
    var loginSlot by remember { mutableIntStateOf(WowLoginProfiles.current(context)) }
    var showAccounts by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var showFrameGeneration by remember { mutableStateOf(false) }
    var showDriverDialog by remember { mutableStateOf(false) }
    var showAddonManager by remember { mutableStateOf(false) }
    var addonRefreshKey by remember { mutableStateOf(0) }
    var region by remember(gamePath, files) { mutableStateOf(GameRegion.current(context, gamePath)) }
    var mouseButton by remember { mutableStateOf(showWowMouseButton(context)) }
    var portrait by remember { mutableStateOf(prefs(context).getBoolean("portrait_controls", true)) }
    var resolution by remember { mutableStateOf(RenderResolution.current(context, gpu.screenSize)) }
    var statusText by remember { mutableStateOf(READY_STATUS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var versionStatus by remember { mutableStateOf<WowClientDownloader.VersionCheckResult?>(null) }
    var pinnedVersion by remember { mutableStateOf(BuildPin.load(context)) }
    var showVersionPicker by remember { mutableStateOf(false) }
    var isUpdating by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf("") }
    var appUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var upstream by remember { mutableStateOf<AppUpdater.Upstream?>(null) }
    var isDownloadingAppUpdate by remember { mutableStateOf(false) }
    var appUpdateProgress by remember { mutableFloatStateOf(0f) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    var showAppUpdatePermissionDialog by remember { mutableStateOf(false) }
    var pendingInstallPermission by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var showUpgradeDialog by remember { mutableStateOf(false) }

    fun checkAppUpdate(refresh: Boolean = false) {
        scope.launch {
            val updates = AppUpdater.repositoryUpdates(refresh)
            upstream = updates.upstream
            appUpdate = updates.release
            if (updates.release != null) showAppUpdateDialog = true
        }
    }

    fun installOrRequestPermission(apk: File) {
        if (AppUpdater.canInstall(context)) {
            AppUpdater.install(context, apk)
        } else {
            pendingInstallPermission = true
            showAppUpdatePermissionDialog = true
        }
    }

    fun performAppUpdate() {
        val target = appUpdate ?: return
        if (isDownloadingAppUpdate) return
        downloadedApk?.takeIf { it.exists() && it.length() == target.sizeBytes }?.let { apk ->
            installOrRequestPermission(apk)
            return
        }
        isDownloadingAppUpdate = true
        appUpdateProgress = 0f
        errorMessage = null
        scope.launch {
            try {
                val apk = AppUpdater.download(context, target) { progress ->
                    appUpdateProgress = progress
                }
                downloadedApk = apk
                isDownloadingAppUpdate = false
                installOrRequestPermission(apk)
            } catch (e: Exception) {
                Timber.e(e, "Error downloading app update")
                errorMessage = "App update download failed: ${e.message}"
                isDownloadingAppUpdate = false
            }
        }
    }

    fun checkVersionStatus() {
        val root = File(gamePath)
        if (!File(root, BUILD_INFO).exists()) return
        val checked = region
        scope.launch {
            val status = withContext(Dispatchers.IO) { WowClientDownloader.checkVersion(root, checked.cdnRegion) }
            if (root == File(gamePath) && checked == region) {
                versionStatus = status?.let { result ->
                    if (pinnedVersion != null && result.localVersion == pinnedVersion) result.copy(isOutdated = false) else result
                }
            }
        }
    }

    /** The version installed on disk, which is what the client that launches is. */
    fun installedVersion(): String? = versionStatus?.localVersion
        ?: WowClientDownloader.readBuildInfo(File(gamePath, BUILD_INFO))?.get("Version")

    fun checkFiles(): Boolean {
        files = GamePath.status(context, gamePath)
        if (files.isWrongGame) {
            errorMessage = "Incompatible game (${files.products.joinToString()}). WoW Forever requires World of Warcraft Forever ($TARGET_PRODUCT)."
        }
        return files.isReady
    }

    fun denyStorageAccess() {
        files = files.copy(hasStorageAccess = false)
        showStoragePermissionDialog = true
    }

    fun resetLaunch() {
        launchJob?.cancel()
        launchJob = null
        isLaunching = false
        statusText = READY_STATUS
    }

    fun launchGame() {
        if (isLaunching || signingOut || showAccounts || showFrameGeneration || files.isWrongGame) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isLaunching = true
        errorMessage = null
        statusText = "准备组件中…"

        launchJob = scope.launch {
            try {
                val screenSize = checkNotNull(fitScreenSizeToWindow(context, resolution.size, portrait)) {
                    "暂时无法读取游戏窗口尺寸，请稍后再试。"
                }
                if (whpCandidate) {
                    WhpSessionLog.begin(context).event("launcher clicked official=$officialLogin portrait=$portrait size=$screenSize")
                    val containerId = withContext(Dispatchers.IO) {
                        val root = File(gamePath)
                        if (officialLogin) check(BuildPin.load(context) == null) { "请先解除版本锁定" }
                        val config = containerConfig(root, gpu, screenSize, WowMachineIdentity.load(context), PerfMode.load(context), driverChoice, "proton-10.0-34-arm64ec")
                        config.put("portraitMode", portrait)
                        val id = WhpProductSession.prepare(context, root, officialLogin, config)
                        prepareGameForWhp(context, root, screenSize, portrait)
                        WhpSessionLog.current()?.event("game configuration prepared")
                        id
                    }
                    statusText = "正在启动 WHP 实验引擎…"
                    WhpSessionLog.current()?.event("navigate to XServer")
                    onLaunch(containerId)
                    return@launch
                }
                val effective = withContext(Dispatchers.IO) {
                    DriverCatalog.resolveForLaunch(context, gpu.family)
                }
                if (effective.name != driverChoice.name) {
                    driverChoice = effective
                    statusText = "所选驱动不可用，已切换为 ${effective.name}"
                }
                val containerId = withContext(Dispatchers.IO) {
                    prepareLaunch(context, File(gamePath), gpu, screenSize, effective, portrait) { msg ->
                        scope.launch(Dispatchers.Main) { statusText = msg }
                    }
                }
                statusText = "正在启动魔兽世界…"
                onLaunch(containerId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: StorageAccessDeniedException) {
                isLaunching = false
                statusText = READY_STATUS
                denyStorageAccess()
            } catch (e: Exception) {
                if (whpCandidate) WhpSessionLog.current()?.failure("launcher", e)
                Timber.e(e, "Error launching WoW Forever")
                errorMessage = e.message ?: "启动失败"
                statusText = "启动失败"
                isLaunching = false
            }
        }
    }

    LifecycleResumeEffect(gamePath) {
        mouseButton = showWowMouseButton(context)
        if (officialLogin) scope.launch(Dispatchers.IO) {
            ContainerManager(context).getContainerById(OFFICIAL_CONTAINER_ID)?.let {
                OfficialBattleNetLogin.export(context, it)
            }
        }
        // Storage access may have just been granted, which can reveal an install that was invisible before.
        if (!isUpdating && !isLaunching) gamePath = GamePath.load(context)
        val ready = checkFiles()
        if (!files.hasStorageAccess) showStoragePermissionDialog = true
        if (files.isLegacyBeta) showUpgradeDialog = true
        isLaunching = false
        statusText = READY_STATUS
        if (ready && !whpCandidate) {
            // Overlap Proton/DXVK/driver extract with the time the player spends on this screen.
            scope.launch(Dispatchers.IO) {
                BundledComponentsWarmup.ensure(context.applicationContext, officialLogin || sharedBrowserEngine)
            }
        }
        if (ready && versionStatus == null) {
            checkVersionStatus()
        }
        if (appUpdate == null) {
            checkAppUpdate()
        }
        if (pendingInstallPermission && AppUpdater.canInstall(context)) {
            pendingInstallPermission = false
            downloadedApk?.takeIf { it.exists() }?.let { AppUpdater.install(context, it) }
        }
        onPauseOrDispose {
            launchJob?.cancel()
            launchJob = null
        }
    }

    DisposableEffect(Unit) {
        val reset: (Any) -> Unit = {
            resetLaunch()
        }
        PluviaApp.events.on<AndroidEvent.ForceCloseApp, Unit>(reset)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        onDispose {
            PluviaApp.events.off<AndroidEvent.ForceCloseApp, Unit>(reset)
            PluviaApp.events.off<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = StorageUtils.getPathFromTreeUri(context, uri) ?: return@rememberLauncherForActivityResult
        val root = GamePath.findGameRoot(File(path)) ?: GamePath.installDirFor(File(path)).also { it.mkdirs() }
        errorMessage = null
        gamePath = root.absolutePath
        GamePath.save(context, gamePath)
        versionStatus = null
        val ok = checkFiles()
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
        } else if (ok) {
            checkVersionStatus()
        }
    }

    val addonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        errorMessage = null
        scope.launch {
            try {
                val installed = withContext(Dispatchers.IO) {
                    val zip = File.createTempFile("addon-import-", ".zip", context.cacheDir)
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input -> zip.outputStream().use { input.copyTo(it) } }
                            ?: throw IOException("Couldn't open the selected file")
                        AddonImporter.install(zip, File(gamePath, "$FLAVOR_DIR/Interface/AddOns"))
                    } finally {
                        zip.delete()
                    }
                }
                addonRefreshKey++
                SnackbarManager.show("已装入 $FLAVOR_DIR/Interface/AddOns：${installed.joinToString()}。请重新启动游戏。")
            } catch (e: Exception) {
                Timber.e(e, "Add-on import failed")
                if (e.isPermissionDenied()) denyStorageAccess()
                errorMessage = "插件导入失败：${e.message}"
            }
        }
    }

    val canPlay = !signingOut && !isLaunching && !isUpdating && !files.needsInstall && !files.isWrongGame

    val view = LocalView.current
    DisposableEffect(isUpdating) {
        view.keepScreenOn = isUpdating
        onDispose { view.keepScreenOn = false }
    }

    // Progress shows under the cards, which is below the fold on a landscape handheld.
    val scrollState = rememberScrollState()
    LaunchedEffect(isUpdating, isLaunching) {
        if (isUpdating || isLaunching) scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun downloadGameFiles(failure: String, work: (File, (String) -> Unit) -> Unit, onSuccess: () -> Unit) {
        if (isUpdating || isLaunching) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isUpdating = true
        updateStatusText = "Connecting to Blizzard CDN..."
        errorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work(File(gamePath)) { msg -> scope.launch(Dispatchers.Main) { updateStatusText = msg } }
                }
                isUpdating = false
                onSuccess()
            } catch (e: Exception) {
                Timber.e(e, failure)
                if (e.isPermissionDenied()) denyStorageAccess()
                errorMessage = "$failure: ${e.message}"
                isUpdating = false
            }
        }
    }

    /** Reinstalls the pinned build's client, for an install that has moved past it. */
    fun performRollback(version: String) {
        if (isUpdating || isLaunching) return
        isUpdating = true
        errorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    WowClientDownloader.installKnownBuild(File(gamePath), version) { msg ->
                        scope.launch(Dispatchers.Main) { updateStatusText = msg }
                    }
                }
                isUpdating = false
                // Keep the chosen build so the launcher stops advertising the newer one.
                pinnedVersion = version
                BuildPin.save(context, version)
                SnackbarManager.show("已回退到 $version")
                checkFiles()
                checkVersionStatus()
            } catch (e: Exception) {
                Timber.e(e, "Rollback to $version failed")
                if (e.isPermissionDenied()) denyStorageAccess()
                errorMessage = "回退失败: ${e.message}"
                isUpdating = false
            }
        }
    }

    fun performInstall() {
        showUpgradeDialog = false
        downloadGameFiles("安装失败", { root, onStatus -> WowClientDownloader.install(root, region.cdnRegion, onStatus) }) {
            versionStatus = null
            if (checkFiles()) checkVersionStatus()
        }
    }

    fun performUpdate() {
        val target = versionStatus ?: return
        downloadGameFiles("更新失败", { root, onStatus -> WowClientDownloader.updateGame(root, target, onStatus) }) {
            checkFiles()
            versionStatus = target.copy(isOutdated = false, localVersion = target.remoteVersion)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(WowBackgroundGradient))
            .padding(24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "WORLD OF WARCRAFT",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Serif,
                    letterSpacing = 3.sp,
                    color = Color(0xFFF0E6D2)
                )
                Text(
                    text = "FOREVER (ARM64 NATIVE)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = WowGold
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            Spacer(modifier = Modifier.height(20.dp))

            Card(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .border(1.dp, Color(0xFF2A3C54), RoundedCornerShape(16.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF131D2E).copy(alpha = 0.85f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    SectionTitle("环境就绪检查", WowGold)
                    Spacer(modifier = Modifier.height(14.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CheckItem(label = if (files.exeExists) "ARM64 程序（$EXE_NAME）" else "ARM64 程序（Play 时下载）", ready = files.exeExists)
                        CheckItem(label = "游戏资源（Data/）", ready = files.dataExists)
                        CheckItem(
                            label = when {
                                files.isWrongGame -> "安装信息（$BUILD_INFO - 需要 $TARGET_PRODUCT）"
                                files.isLegacyBeta -> "安装信息（$BUILD_INFO - beta，需要升级）"
                                else -> "安装信息（$BUILD_INFO）"
                            },
                            ready = files.hasForever,
                        )
                        CheckItem(label = "所有文件访问权限", ready = files.hasStorageAccess)
                        CheckItem(
                            label = if (officialLogin) "战网登录（官方国服战网）" else if (browserLogin) "战网登录（浏览器登录已开启）" else "战网登录（请在下方开启浏览器登录）",
                            ready = officialLogin || browserLogin,
                        )
                        appUpdate?.let {
                            CheckItem(
                                label = "竖屏版版本：v${BuildConfig.VERSION_NAME}（有新版 v${it.version}）",
                                ready = false,
                            )
                        } ?: CheckItem(
                            label = "竖屏版版本：v${BuildConfig.VERSION_NAME}",
                            ready = true,
                        )
                        upstream?.notice?.let { CheckItem(label = it, ready = false) }
                        versionStatus?.let { version ->
                            CheckItem(
                                label = when {
                                    pinnedVersion != null && version.localVersion == pinnedVersion ->
                                        "客户端版本：${version.localVersion}（已锁定，跳过 ${version.remoteVersion}）"
                                    version.isOutdated ->
                                        "客户端版本：${version.localVersion}（可更新到 ${version.remoteVersion}）"
                                    else -> "客户端版本：${version.localVersion}（已是最新）"
                                },
                                ready = !version.isOutdated,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = Color(0xFF1E2D44))
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(text = "Target Path: $gamePath", fontSize = 11.sp, color = WowSubtle, maxLines = 2)

                    FlowRow(verticalArrangement = Arrangement.Center) {
                        OptionMenu("Region: ${region.label}", Icons.Default.Public, GameRegion.entries, region, { it.label }, !isLaunching && !isUpdating) {
                            GameRegion.save(context, it)
                            region = it
                            // Regions can be on different builds, so the install may now need an update.
                            versionStatus = null
                            checkVersionStatus()
                        }
                        if (portrait) {
                            val configuration = LocalConfiguration.current
                            val size = remember(context, configuration) {
                                fitScreenSizeToWindow(context, resolution.size, true)?.replace('x', '×')
                            }
                            Text(
                                text = size?.let { "上半屏 ${it}（自动）" } ?: "上半屏（自动）",
                                color = WowMuted, fontSize = 12.sp,
                                modifier = Modifier.align(Alignment.CenterVertically).padding(horizontal = 8.dp),
                            )
                        } else {
                            OptionMenu("Resolution: ${resolution.label}", Icons.Default.AspectRatio, RenderResolution.entries, resolution, { it.label }, !isLaunching) {
                                RenderResolution.save(context, it)
                                resolution = it
                            }
                        }
                    }

                    OptionMenu(
                        if (portrait) "布局：竖屏掌机" else "布局：横屏",
                        Icons.Default.AspectRatio, listOf(true, false), portrait,
                        { if (it) "竖屏掌机" else "横屏" }, !isLaunching,
                    ) {
                        portrait = it
                        prefs(context).edit().putBoolean("portrait_controls", it).apply()
                    }

                    OptionMenu(
                        "启用鼠标按钮：" + if (mouseButton) "显示" else "隐藏",
                        Icons.Default.Settings, listOf(false, true), mouseButton,
                        { if (it) "显示" else "隐藏" }, !isLaunching,
                    ) {
                        mouseButton = it
                        saveWowMouseButton(context, it)
                    }

                    errorMessage?.let {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(text = "Error: $it", fontSize = 12.sp, color = WowError, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (files.needsInstall && files.hasStorageAccess) {
                Spacer(modifier = Modifier.height(16.dp))
                InstallCard(
                    isUpgrade = files.isLegacyBeta,
                    gamePath = gamePath,
                    freeSpaceBytes = remember(gamePath, isUpdating) { GamePath.freeSpaceBytes(gamePath) },
                    enabled = !isUpdating && !isLaunching,
                    onChangeLocation = { folderPicker.launch(null) },
                )
            }

            versionStatus?.takeIf { it.isOutdated && !files.needsInstall }?.let { version ->
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .border(1.dp, Color(0xFFE53E3E).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2D1515).copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = WowError, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            SectionTitle("游戏需要更新", WowError)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "正式服需要 ${version.remoteVersion} 版本，本地是 ${version.localVersion}。直接登录可能失败或断线。",
                            fontSize = 12.sp,
                            color = Color(0xFFFED7D7),
                            lineHeight = 16.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "点下方“更新”，通过 Wi-Fi 从暴雪 CDN 下载最新文件。",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }

            appUpdate?.let { update ->
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .border(1.dp, WowGold.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2838).copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = WowGold, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            SectionTitle("本仓库有新版本，可以更新竖屏版（${update.version}）", WowGold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "GitHub 上发布了新版本，点下方查看说明并更新。",
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 16.sp,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        PrimaryButton(
                            text = when {
                                isDownloadingAppUpdate -> "正在下载更新…"
                                downloadedApk?.exists() == true -> "立即安装更新（v${update.version}）"
                                else -> "更新应用（v${update.version}）"
                            },
                            icon = Icons.Default.Refresh,
                            enabled = !isDownloadingAppUpdate && !isLaunching && !isUpdating,
                            onClick = {
                                if (downloadedApk?.exists() == true) {
                                    performAppUpdate()
                                } else {
                                    showAppUpdateDialog = true
                                }
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isLaunching || isUpdating) {
                    CircularProgressIndicator(color = WowGold, modifier = Modifier.size(36.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (isUpdating) updateStatusText else statusText,
                        fontSize = 13.sp,
                        color = Color(0xFFE2E8F0),
                        textAlign = TextAlign.Center
                    )
                } else {
                    when {
                        !files.hasStorageAccess -> PrimaryButton(
                            text = "GRANT STORAGE PERMISSION",
                            icon = Icons.Default.FolderOpen,
                            enabled = !isLaunching && !isUpdating,
                            onClick = { StorageUtils.requestManageExternalStoragePermission(context) },
                        )
                        files.needsInstall -> {
                            PrimaryButton(
                                text = if (files.isLegacyBeta) "UPGRADE TO FULL RELEASE" else "DOWNLOAD & INSTALL",
                                icon = Icons.Default.Download,
                                enabled = !isLaunching && !isUpdating,
                                onClick = ::performInstall,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { folderPicker.launch(null) },
                                modifier = Modifier.fillMaxWidth(0.85f).height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp), tint = WowGold)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("选择已有魔兽目录", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = WowGold)
                            }
                        }
                        versionStatus?.isOutdated == true -> {
                            PrimaryButton(
                                text = "UPDATE TO ${versionStatus?.remoteVersion}",
                                icon = Icons.Default.Refresh,
                                enabled = canPlay,
                                onClick = ::performUpdate,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = ::launchGame,
                                enabled = canPlay,
                                modifier = Modifier.fillMaxWidth(0.85f).height(48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(text = "仍然启动（版本过旧）", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = WowError)
                            }
                        }
                        else -> PrimaryButton(
                            text = if (files.isWrongGame) "需要 WoW Forever" else if (officialLogin) "官方战网登录" else "开始游戏",
                            icon = Icons.Default.PlayArrow,
                            enabled = canPlay,
                            onClick = ::launchGame,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Wraps onto a second line on narrow portrait phones, where a Row squeezed the last button's text
                    // into one letter per line and hid the login option (#44).
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    ) {
                        LinkButton("刷新", Icons.Default.Refresh) {
                            checkFiles()
                            checkVersionStatus()
                            checkAppUpdate(refresh = true)
                        }
                        if (!files.needsInstall) {
                            LinkButton("游戏目录", Icons.Default.FolderOpen) { folderPicker.launch(null) }
                            LinkButton("插件", Icons.Default.Extension, enabled = !isLaunching && !isUpdating) {
                                showAddonManager = true
                            }
                        }
                        LinkButton(
                            text = if (officialLogin) "登录方式：官方国服战网" else "登录方式：现有登录",
                            icon = Icons.Default.Key,
                            enabled = !isLaunching && !isUpdating && !signingOut,
                        ) {
                            if (!officialLogin && region != GameRegion.CN) {
                                SnackbarManager.show("官方战网实验模式仅支持中国大陆 CN。请先选择国服区域。")
                            } else {
                                officialLogin = !officialLogin
                                OfficialBattleNetLogin.setEnabled(context, officialLogin)
                                SnackbarManager.show(if (officialLogin) "下次开始游戏时自动准备并打开官方战网。首次请完成安装/登录，勿重新安装魔兽。" else "已恢复现有登录方式")
                            }
                        }
                        if (officialLogin) {
                            Text("本版使用独立 Windows 测试环境，首次需安装一次战网（复用缓存安装器）。原游戏、插件与配置共用，不重新下载魔兽。请勿点击游戏安装、更新或卸载。")
                            LinkButton("战网兼容模式：${officialUiProfile.label}", Icons.Default.Refresh,
                                enabled = !isLaunching && !isUpdating && !signingOut) {
                                officialUiProfile = officialUiProfile.next()
                                OfficialBattleNetLogin.setUiProfile(context, officialUiProfile)
                                SnackbarManager.show("下次启动使用：${officialUiProfile.label}；无需重装战网")
                            }
                            if (whpCandidate) {
                                LinkButton("WHP 窗口呈现：${if (whpHostGl) "OpenGL（上游）" else "Vulkan（对照）"}",
                                    Icons.Default.Refresh, enabled = !isLaunching && !isUpdating && !signingOut) {
                                    whpHostGl = !whpHostGl
                                    WhpProductSession.setOfficialGl(context, whpHostGl)
                                }
                            }
                        }
                        if (whpCandidate) {
                            LinkButton("游戏引擎：WHP 实验版（独立安装）", Icons.Default.Refresh, enabled = false) {}
                        } else if (!officialLogin) {
                            LinkButton("游戏引擎：${if (sharedBrowserEngine) "统一引擎实验" else "原引擎（稳定回退）"}",
                                Icons.Default.Refresh, enabled = !isLaunching && !isUpdating && !signingOut) {
                                sharedBrowserEngine = !sharedBrowserEngine
                                OfficialBattleNetLogin.setSharedBrowserEngine(context, sharedBrowserEngine)
                                SnackbarManager.show(if (sharedBrowserEngine) "复用官方战网 GPU 引擎，独立浏览器 Prefix；不复制游戏" else "已恢复原游戏引擎")
                            }
                        }
                        LinkButton(
                            text = if (browserLogin) "浏览器登录：开" else "浏览器登录：关",
                            icon = Icons.Default.Key,
                            enabled = !officialLogin && !isLaunching && !isUpdating,
                        ) {
                            if (WowLoginProfiles.hasTwoAccounts(context)) {
                                SnackbarManager.show("双账号切换需要浏览器登录。可在「切换账号」中恢复单账号启动。")
                            } else {
                                browserLogin = !browserLogin
                                BattleNetBrowserLogin.setEnabled(context, browserLogin)
                            }
                        }
                        LinkButton("切换账号 · 账号 $loginSlot", Icons.Default.Key, enabled = !isLaunching && !isUpdating && !signingOut) {
                            showAccounts = true
                        }
                        LinkButton("重新登录", Icons.Default.Delete, enabled = !officialLogin && !isLaunching && !isUpdating && !signingOut) {
                            if (loginSlot == 2 && !WowLoginProfiles.supportsSecond()) {
                                showAccounts = true
                            } else {
                                signingOut = true
                                WowLoginProfiles.signOut(loginSlot) {
                                    signingOut = false
                                    browserLogin = true
                                    BattleNetBrowserLogin.setEnabled(context, true)
                                    SnackbarManager.show("账号 $loginSlot 已退出战网登录，下次启动时可重新登录。")
                                }
                            }
                        }
                        // A client build can reach Battle.net but still be refused at the login screen (1.60.1.71037
                        // was). Pinning a build suppresses offers to update it.
                        LinkButton(
                            text = pinnedVersion?.let { "锁定版本：$it" } ?: "锁定版本：关",
                            icon = Icons.Default.Lock,
                            enabled = !isLaunching && !isUpdating,
                        ) {
                            if (pinnedVersion != null) {
                                pinnedVersion = null
                                BuildPin.save(context, null)
                                SnackbarManager.show("已解除版本锁定，会重新提示更新")
                            } else {
                                val version = installedVersion()
                                if (version == null) {
                                    SnackbarManager.show("还没读到已安装的客户端版本")
                                } else {
                                    pinnedVersion = version
                                    BuildPin.save(context, version)
                                    SnackbarManager.show("已锁定客户端版本 $version，不再提示更新")
                                }
                            }
                            checkVersionStatus()
                        }
                        if (WowClientDownloader.KNOWN_BUILDS.any { it.version != installedVersion() }) {
                            LinkButton("版本回退", Icons.Default.Restore, enabled = !isLaunching && !isUpdating) {
                                showVersionPicker = true
                            }
                        }
                        LinkButton(
                            text = if (perfMode == PerfMode.MAX) "性能：满血（散热器）" else "性能：标准",
                            icon = Icons.Default.Speed,
                        ) {
                            perfMode = if (perfMode == PerfMode.MAX) PerfMode.STANDARD else PerfMode.MAX
                            PerfMode.save(context, perfMode)
                        }
                        LinkButton("设备身份", Icons.Default.Info) { showIdentityDialog = true }
                        LinkButton("LSFG 插帧", Icons.Default.Speed, enabled = !isLaunching && !isUpdating) { showFrameGeneration = true }
                        LinkButton("驱动", Icons.Default.Build) { showDriverDialog = true }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showAccounts) {
        val supportsSecond = remember { WowLoginProfiles.supportsSecond() }
        AlertDialog(
            onDismissRequest = { showAccounts = false },
            title = { Text("切换战网账号") },
            text = {
                Column {
                    if (officialLogin) Text("官方战网账号由战网管理；这里仍选用同一套本地账号槽、配置和角色布局。请选与实际账号对应的槽。")
                    Text(if (supportsSecond) "两个账号共用游戏文件，各自保留浏览器登录状态。首次使用账号 2 时，请登录另一个战网账号。"
                         else "当前 WebView 只支持一个登录档案。请更新 Android System WebView，或用「重新登录」更换战网账号。")
                    for (slot in 1..2) {
                        TextButton(enabled = slot == 1 || supportsSecond, onClick = {
                            WowLoginProfiles.select(context, slot)
                            loginSlot = slot
                            browserLogin = true
                            showAccounts = false
                        }) { Text(if (slot == loginSlot) "账号 $slot（当前）" else "账号 $slot") }
                    }
                    if (WowLoginProfiles.hasTwoAccounts(context)) {
                        TextButton(onClick = {
                            WowLoginProfiles.singleAccount(context)
                            loginSlot = 1
                            browserLogin = true
                            showAccounts = false
                        }) { Text("恢复账号 1 单账号启动") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAccounts = false }) { Text("关闭") } },
        )
    }
    if (showFrameGeneration) WowFrameGenerationDialog { showFrameGeneration = false }
    if (showDriverDialog) {
        DriverManagerDialog(
            family = gpu.family,
            active = driverChoice,
            onSelect = { entry ->
                driverChoice = entry
                DriverCatalog.save(context, entry)
            },
            onDismiss = { showDriverDialog = false },
        )
    }

    val foreverGameVersion = remember(gamePath) {
        WowClientDownloader.readBuildInfo(File(gamePath, BUILD_INFO))
            ?.get("Version")
            ?.split('.')?.take(3)?.joinToString(".").orEmpty()
    }

    if (showAddonManager) {
        AddonManagerDialog(
            addonsDir = File(gamePath, "$FLAVOR_DIR/Interface/AddOns"),
            gameRoot = File(gamePath),
            gameVersion = foreverGameVersion,
            refreshKey = addonRefreshKey,
            onDismiss = { showAddonManager = false },
            onImportZip = {
                // Some file managers label zips as generic binary files, so both types are offered.
                addonPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            },
        )
    }

    if (showIdentityDialog) {
        AlertDialog(
            onDismissRequest = { showIdentityDialog = false },
            title = { Text(text = "设备身份", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = "战网将本机识别为电脑 \"${identity.computerName}\"。身份在每个安装中只生成一次，加密存储在本机；" +
                        "如果把应用数据恢复到另一台手机，会自动重新生成，确保两台设备不会共用同一身份。" +
                        "重置后战网会将本机视为新电脑，需要重新登录。"
                )
            },
            confirmButton = {
                TextButton(onClick = { showIdentityDialog = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = { showIdentityResetConfirm = true }) { Text("重置", color = WowError) }
            },
        )
    }

    if (showIdentityResetConfirm) {
        AlertDialog(
            onDismissRequest = { showIdentityResetConfirm = false },
            title = { Text(text = "重置设备身份？", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowError) },
            text = { Text("战网会将本机视为新电脑，需要重新登录。") },
            confirmButton = {
                TextButton(onClick = {
                    identity = WowMachineIdentity.reset(context)
                    showIdentityResetConfirm = false
                    showIdentityDialog = false
                }) { Text("重置", color = WowError) }
            },
            dismissButton = {
                TextButton(onClick = { showIdentityResetConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showVersionPicker) {
        val installed = installedVersion()
        AlertDialog(
            onDismissRequest = { showVersionPicker = false },
            title = { Text(text = "选择要回退到的版本", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Column {
                    Text(
                        text = "会重新下载该版本的 ARM64 客户端并切回它的构建配置；游戏数据不会删除，缺的部分由客户端流式补。" +
                            "回退后自动锁定该版本，想回新版本就解除锁定再点更新。",
                        fontSize = 13.sp, color = Color(0xFFE2E8F0), lineHeight = 18.sp,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    WowClientDownloader.KNOWN_BUILDS.forEach { build ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (build.version == installed) "${build.version}（当前）" else build.version,
                                modifier = Modifier.weight(1f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (build.version == installed) WowMuted else Color(0xFFE2E8F0),
                            )
                            TextButton(
                                onClick = {
                                    showVersionPicker = false
                                    performRollback(build.version)
                                },
                                enabled = build.version != installed && !isUpdating && !isLaunching,
                            ) { Text("回退", color = if (build.version == installed) WowMuted else WowGold) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showVersionPicker = false }) { Text("关闭", color = WowGold) } },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }

    if (showUpgradeDialog) {
        AlertDialog(
            onDismissRequest = { showUpgradeDialog = false },
            title = { Text(text = "WoW Forever Has Launched", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = "Blizzard has moved WoW Forever from beta to its full release, and the beta client in this folder " +
                        "is being retired.\n\nThe full release lives in a new $FLAVOR_DIR folder next to Data/. Upgrading reuses " +
                        "the game data you already have, so only the new ARM64 client downloads (about 100 MB).\n\n" +
                        "Already copied the full release from a PC? Choose that folder instead.",
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = ::performInstall,
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("UPGRADE NOW", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showUpgradeDialog = false
                        folderPicker.launch(null)
                    }) {
                        Text("CHOOSE FOLDER", color = WowMuted)
                    }
                    TextButton(onClick = { showUpgradeDialog = false }) {
                        Text("LATER", color = WowMuted)
                    }
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }

    if (showStoragePermissionDialog) {
        AlertDialog(
            onDismissRequest = { showStoragePermissionDialog = false },
            title = { Text(text = "需要存储权限", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = "Android 需要「所有文件访问」权限，WoW Forever 才能读取和更新游戏文件。\n\n请在下一个界面开启「允许管理所有文件」。",
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStoragePermissionDialog = false
                        StorageUtils.requestManageExternalStoragePermission(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("打开设置", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStoragePermissionDialog = false }) {
                    Text("取消", color = WowMuted)
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }

    if (showAppUpdateDialog) {
        appUpdate?.let { update ->
            AlertDialog(
                onDismissRequest = {
                    if (!isDownloadingAppUpdate) showAppUpdateDialog = false
                },
                title = {
                    Text(
                        text = "可以更新竖屏版（${update.version}）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = WowGold,
                    )
                },
                text = {
                    Column {
                        if (update.notes.isNotBlank()) {
                            Text(
                                text = renderReleaseNotes(update.notes),
                                fontSize = 12.sp,
                                color = Color(0xFFCBD5E1),
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState()),
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                        if (isDownloadingAppUpdate) {
                            Text(
                                text = "下载中：${(appUpdateProgress * 100).toInt()}%",
                                fontSize = 12.sp,
                                color = WowGold,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { appUpdateProgress },
                                modifier = Modifier.fillMaxWidth(),
                                color = WowGold,
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = ::performAppUpdate,
                        enabled = !isDownloadingAppUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = when {
                                isDownloadingAppUpdate -> "下载中…"
                                downloadedApk?.exists() == true -> "立即安装"
                                else -> "立即更新"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                dismissButton = {
                    if (!isDownloadingAppUpdate) {
                        TextButton(onClick = { showAppUpdateDialog = false }) {
                            Text("LATER", color = WowMuted)
                        }
                    }
                },
                containerColor = Color(0xFF1B2838),
                shape = RoundedCornerShape(16.dp),
            )
        }
    }

    if (showAppUpdatePermissionDialog) {
        AlertDialog(
            onDismissRequest = { showAppUpdatePermissionDialog = false },
            title = {
                Text(
                    text = "Install Permission Required",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = WowGold,
                )
            },
            text = {
                Text(
                    text = "Android requires permission to install apps from WoW Forever.\n\nPlease enable 'Allow from this source' on the next screen.",
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAppUpdatePermissionDialog = false
                        pendingInstallPermission = true
                        AppUpdater.openInstallPermissionSettings(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("OPEN SETTINGS", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAppUpdatePermissionDialog = false }) {
                    Text("CANCEL", color = WowMuted)
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }
}

internal fun showHudLayoutButton(context: Context) = prefs(context).getBoolean("hud_layout_button", true)

// Keep the experimental renderer and addon together behind the same release switch.
internal const val SPLIT_HUD_ENABLED = false

internal fun showWowMouseButton(context: Context) = prefs(context).getBoolean("wow_mouse_toggle_visible", false)

internal fun saveWowMouseButton(context: Context, visible: Boolean) {
    prefs(context).edit().putBoolean("wow_mouse_toggle_visible", visible).apply()
}

internal fun effectiveShooterConfig(context: Context, container: Container): ShooterModeConfig {
    val config = ShooterModeConfig.fromJson(container.shooterConfig)
    return if (isWowContainer(container.id)) config.copy(showRuntimeToggle = showWowMouseButton(context)) else config
}

private fun prefs(context: Context) = context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)

/** The build the player chose to keep. While it is the installed one, newer builds are not advertised. */
private object BuildPin {
    private const val KEY = "pinned_client_version"

    fun load(context: Context): String? = prefs(context).getString(KEY, null)

    fun save(context: Context, version: String?) {
        prefs(context).edit().apply { if (version == null) remove(KEY) else putString(KEY, version) }.apply()
    }
}

/**
 * The Battle.net region WoW logs into. Without the Battle.net app to pick one, WoW stops at a region picker before
 * login, so the launcher writes it to Config.wtf as the portal.
 */
enum class GameRegion(val label: String) {
    US("Americas"), EU("Europe"), KR("Korea"), TW("Taiwan"), CN("China");

    /** The region's name in Blizzard's patch server tables. */
    val cdnRegion get() = name.lowercase()

    /**
     * The Battle.net portal the game and browser login connect to. Taiwan has its own patch region but no login
     * gateway of its own: Battle.net serves Taiwanese accounts from the Asia (KR) gateway, and tw.actual.battle.net
     * doesn't resolve (jaredgei #110 / v2.4.8). China keeps its NetEase portal.
     */
    val portal get() = when (this) {
        TW -> KR.name
        else -> name
    }

    companion object {
        private const val KEY_REGION = "region"

        /** The region picked in the launcher, or null to keep the install's current portal. */
        fun saved(context: Context): GameRegion? = prefs(context).getString(KEY_REGION, null)?.let(::of)

        fun save(context: Context, region: GameRegion) {
            prefs(context).edit().putString(KEY_REGION, region.name).apply()
        }

        fun current(context: Context, gamePath: String): GameRegion = saved(context) ?: of(portalOf(File(gamePath))) ?: US

        internal fun of(portal: String) = entries.firstOrNull { it.name.equals(portal, ignoreCase = true) }
    }
}

/** The 16:9 render budget, before it's reshaped to the window's aspect ratio. Defaults to the GPU profile's size. */
enum class RenderResolution(val size: String, val label: String) {
    HD("1280x720", "720p"), HD_PLUS("1600x900", "900p"), FULL_HD("1920x1080", "1080p");

    companion object {
        private const val KEY_RESOLUTION = "resolution"

        fun current(context: Context, default: String): RenderResolution =
            prefs(context).getString(KEY_RESOLUTION, null)?.let { saved -> entries.firstOrNull { it.name == saved } }
                ?: entries.first { it.size == default }

        fun save(context: Context, resolution: RenderResolution) {
            prefs(context).edit().putString(KEY_RESOLUTION, resolution.name).apply()
        }
    }
}

object GamePath {
    private const val KEY_GAME_PATH = "game_path"

    private val defaultPath = File(Environment.getExternalStorageDirectory(), "WoW Forever")

    data class Status(
        val exeExists: Boolean = false,
        val dataExists: Boolean = false,
        val buildInfoExists: Boolean = false,
        val products: Set<String> = emptySet(),
        val hasStorageAccess: Boolean = true,
    ) {
        val hasForever get() = TARGET_PRODUCT in products
        val isLegacyBeta get() = !hasForever && LEGACY_PRODUCT in products
        val isWrongGame get() = buildInfoExists && products.isNotEmpty() && !hasForever && !isLegacyBeta
        val needsInstall get() = !isWrongGame && !(hasForever && dataExists)
        val isReady get() = exeExists && dataExists && hasForever && hasStorageAccess
    }

    fun status(context: Context, path: String): Status {
        val root = File(path)
        return Status(
            exeExists = File(root, "$FLAVOR_DIR/$EXE_NAME").exists(),
            dataExists = File(root, "Data").listFiles()?.isNotEmpty() == true,
            buildInfoExists = File(root, BUILD_INFO).isFile,
            products = productsOf(root),
            hasStorageAccess = StorageUtils.hasStoragePermission(context, path),
        )
    }

    /**
     * The folder the user picked, as long as it still exists. Otherwise the first default location (internal storage, then
     * each SD card) that holds an install, preferring the full release over the beta.
     */
    fun load(context: Context): String {
        val saved = prefs(context).getString(KEY_GAME_PATH, null)?.let(::File)
        if (saved != null && saved.isDirectory) return saved.absolutePath
        val defaults = listOf(defaultPath) + context.getExternalFilesDirs(null).drop(1).filterNotNull()
            .map { File(it.path.substringBefore("/Android/"), defaultPath.name) }
        val usable = defaults.firstOrNull { TARGET_PRODUCT in productsOf(it) } ?: defaults.firstOrNull { LEGACY_PRODUCT in productsOf(it) }
        return (usable ?: saved ?: defaultPath).absolutePath
    }

    /** Installs into [picked] if it's empty, or into a new "WoW Forever" folder inside it (e.g. an SD card's root). */
    fun installDirFor(picked: File): File =
        if (picked.listFiles().isNullOrEmpty()) picked else File(picked, defaultPath.name)

    fun save(context: Context, path: String) {
        prefs(context).edit().putString(KEY_GAME_PATH, path).apply()
    }

    fun findGameRoot(picked: File): File? =
        sequenceOf(picked, picked.parentFile, File(picked, "WoW Forever"), File(picked, "World of Warcraft"))
            .filterNotNull()
            .firstOrNull { File(it, BUILD_INFO).isFile }

    fun freeSpaceBytes(path: String): Long =
        generateSequence(File(path)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

    private fun productsOf(root: File) = WowClientDownloader.installedProducts(File(root, BUILD_INFO))
}

@Composable
private fun InstallCard(isUpgrade: Boolean, gamePath: String, freeSpaceBytes: Long, enabled: Boolean, onChangeLocation: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .border(1.dp, WowGold.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2838).copy(alpha = 0.85f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Download, contentDescription = null, tint = WowGold, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                SectionTitle(if (isUpgrade) "WoW Forever 已上线" else "安装魔兽世界", WowGold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isUpgrade) {
                    "This folder has the Forever beta, which Blizzard is retiring. Upgrade to install the full release into " +
                        "$FLAVOR_DIR/. Your existing game data is reused, so only the new client downloads (about 100 MB)."
                } else {
                    "Downloads the ARM64 game client and archive indexes (about 250 MB) from Blizzard's CDN. The rest of the " +
                        "game streams in as you play and can grow past 50 GB, so pick a location with room to spare."
                },
                fontSize = 12.sp,
                color = Color(0xFFCBD5E1),
                lineHeight = 16.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Install location: $gamePath (${"%.1f".format(freeSpaceBytes / 1e9)} GB free)",
                fontSize = 11.sp,
                color = WowSubtle,
            )
            if (!isUpgrade) {
                LinkButton("Change Install Location", Icons.Default.FolderOpen, enabled = enabled, onClick = onChangeLocation)
                Text(
                    text = "Already copied the game from a PC? Use Locate Existing Files below.",
                    fontSize = 11.sp,
                    color = WowSubtle,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, color: Color) {
    Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = color)
}

@Composable
private fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(0.85f).height(56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = text, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun LinkButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = WowMuted)
        Spacer(modifier = Modifier.width(6.dp))
        Text(text, fontSize = 12.sp, color = WowMuted, maxLines = 1)
    }
}

@Composable
private fun <T> OptionMenu(
    text: String,
    icon: ImageVector,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        LinkButton(text, icon, enabled) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    trailingIcon = { if (option == selected) Icon(Icons.Default.Check, contentDescription = null, tint = WowGold) },
                    onClick = {
                        expanded = false
                        if (option != selected) onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun CheckItem(label: String, ready: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (ready) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ready) Color(0xFF48BB78) else Color(0xFFED8936),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = label, fontSize = 13.sp, color = if (ready) Color(0xFFCBD5E1) else Color(0xFFED8936))
    }
}

private class StorageAccessDeniedException(cause: Throwable) : Exception(cause)

private fun Throwable.isPermissionDenied() =
    message?.let { "EPERM" in it || "Operation not permitted" in it } == true

private const val PROTON_VERSION = "proton-11.0-90624-arm64ec"
// Battle.net's separate-process CEF windows need GameNative's Android Vulkan readback/X11 patches.
private const val OFFICIAL_PROTON_VERSION = "proton-11.0-3-arm64ec"
private const val DXVK_VERSION = "2.4.1-wow-aarch64-test"

private data class GpuProfile(val screenSize: String, val label: String, val family: String) {
    companion object {
        fun detect(context: Context) = if (isAdreno8xxDevice(context)) {
            // nolrz 对齐 WoWBox（同设备跑通）；去掉 noconform,sysmem —— sysmem 在 Adreno 8xx 上是闪屏常见源。
            GpuProfile("1280x720", "Adreno 8xx", "a8xx")
        } else {
            GpuProfile("1920x1080", "Adreno 740", "a7xx")
        }

        private fun isAdreno8xxDevice(context: Context): Boolean {
            if (GPUInformation.isAdreno8Elite(context)) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val soc = Build.SOC_MODEL
                if (listOf("SM8735", "SM8750", "SM8845", "SM8850").any { soc.contains(it, ignoreCase = true) }) return true
            }
            return Build.HARDWARE.contains("sun", ignoreCase = true)
        }
    }
}

private fun fitScreenSizeToWindow(context: Context, baseSize: String, portrait: Boolean): String? {
    val activity = BrightnessManager.findActivity(context)
    val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
    } else null
    val (width, height) = when {
        bounds != null && !bounds.isEmpty -> bounds.width() to bounds.height()
        activity != null && activity.window.decorView.width > 0 && activity.window.decorView.height > 0 ->
            activity.window.decorView.let { it.width to it.height }
        else -> context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    }
    return if (portrait) portraitScreenSize(width, height, rotateToPortrait = activity?.isInMultiWindowMode != true)
    else fitScreenSize(baseSize, width, height)
}

private fun prepareGameForWhp(context: Context, gameRoot: File, screenSize: String, portrait: Boolean) {
    ConfigProfileStore.recover(gameRoot, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
    app.gamenative.actionbar.ActionBarAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
    app.gamenative.actionbar.GamepadCursorFixAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
    app.gamenative.actionbar.NavigationAssistAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
    app.gamenative.actionbar.SoftKeyboardAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
    prepareHudAddon(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"), portrait && SPLIT_HUD_ENABLED)
    ensureGameConfig(gameRoot, screenSize, GameRegion.saved(context))
    ConfigProfileStore.applyLaunchPolicy(gameRoot)
    File(gameRoot, "$FLAVOR_DIR/login.txt").delete()
}

private fun prepareLaunch(context: Context, gameRoot: File, gpu: GpuProfile, screenSize: String, driver: DriverEntry, portrait: Boolean, onStatus: (String) -> Unit): String {
    // Proton/DXVK/drivers are independent of Config.wtf / addon installs. Overlap them so a cold
    // extract does not sit in front of file prep (and so a screen prewarm can finish in parallel).
    val appContext = context.applicationContext
    val official = OfficialBattleNetLogin.enabled(context)
    val sharedBrowser = !official && OfficialBattleNetLogin.sharedBrowserEngine(context)
    val experimental = official || sharedBrowser
    val gpuEngine = sharedBrowser || (official && OfficialBattleNetLogin.uiProfile(context).gpu)
    val protonVersion = if (experimental) OFFICIAL_PROTON_VERSION else PROTON_VERSION
    val launchContainerId = when {
        official -> OFFICIAL_CONTAINER_ID
        sharedBrowser -> SHARED_ENGINE_BROWSER_ID
        else -> CONTAINER_ID
    }
    if (official) {
        check(GameRegion.current(context, gameRoot.path) == GameRegion.CN) { "官方战网登录仅支持国服 CN" }
        check(BuildPin.load(context) == null) { "官方战网可能更新游戏。请先解除版本锁定，或使用原有登录方式。" }
    }
    val pool = Executors.newSingleThreadExecutor()
    val components = pool.submit<Unit> {
        BundledComponentsWarmup.ensure(appContext, experimental, onStatus)
    }

    try {
        check(File(gameRoot, BUILD_INFO).exists()) { "Missing $BUILD_INFO in $gameRoot. Copy it from your WoW install." }
        try {
            // A switch interrupted by a crash is finished here, before anything reads Config.wtf. The order matters:
            // the profile's Config.wtf is moved in first, then the resolution/region overrides land in that file, and
            // only then are the sync cvars forced so the local bindings/macros win at login.
            ConfigProfileStore.recover(gameRoot, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
            app.gamenative.actionbar.ActionBarAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
            app.gamenative.actionbar.GamepadCursorFixAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
            app.gamenative.actionbar.NavigationAssistAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
            app.gamenative.actionbar.SoftKeyboardAddon.install(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"))
            prepareHudAddon(context, File(gameRoot, "$FLAVOR_DIR/Interface/AddOns"), portrait && SPLIT_HUD_ENABLED)
            ensureGameConfig(gameRoot, screenSize, GameRegion.saved(context))
            ConfigProfileStore.applyLaunchPolicy(gameRoot)
        } catch (e: Exception) {
            if (e.isPermissionDenied()) throw StorageAccessDeniedException(e)
            throw e
        }

        val arm64Exe = File(gameRoot, "$FLAVOR_DIR/$EXE_NAME")
        if (!arm64Exe.exists()) {
            try {
                WowClientDownloader.download(gameRoot, GameRegion.current(context, gameRoot.path).cdnRegion, onStatus)
            } catch (e: Exception) {
                if (!arm64Exe.exists()) throw IllegalStateException("Couldn't download $EXE_NAME: ${e.message}", e)
                Timber.w(e, "Client update check failed, launching the existing $EXE_NAME")
            }
        }
    } finally {
        try {
            components.get(10, TimeUnit.MINUTES)
        } catch (e: Exception) {
            val cause = (e as? java.util.concurrent.ExecutionException)?.cause ?: e
            if (cause is Exception && cause.isPermissionDenied()) throw StorageAccessDeniedException(cause)
            throw (cause as? Exception) ?: e
        } finally {
            pool.shutdownNow()
        }
    }

    onStatus("正在配置容器（${gpu.label}）…")
    val containerManager = ContainerManager(context)
    val config = containerConfig(gameRoot, gpu, screenSize, WowMachineIdentity.load(context), PerfMode.load(context), driver, protonVersion)
    if (gpuEngine) {
        OfficialGpuEngine.ensure(context)
        config.put("dxwrapper", OfficialGpuEngine.ENTRY)
        config.put("dxwrapperConfig", "version=${OfficialGpuEngine.VERSION}-1")
        config.put("envVars", config.getString("envVars") + " WINE_DISABLE_VULKAN_OPWR=0")
    }
    config.put("portraitMode", portrait)
    config.put("id", launchContainerId)
    val container = containerManager.getContainerById(launchContainerId)?.apply { loadData(config) } ?: run {
        onStatus(if (official) "创建独立战网测试环境（复用原游戏文件）…" else "首次创建运行环境…")
        checkNotNull(containerManager.createContainer(launchContainerId, config)) { "Container creation failed. Check system storage and logs." }
    }
    WowFrameGeneration.prepare(context, container)
    container.saveData()
    if (experimental) {
        OfficialBattleNetLogin.prepare(context, container, gameRoot,
            File(ImageFs.getSharedProtonDir(context), protonVersion), onStatus)
    }
    if (official || BattleNetBrowserLogin.enabled(context)) {
        // Even an empty login.txt can select the password path instead of the launcher session.
        File(gameRoot, "${FLAVOR_DIR}/login.txt").delete()
    }
    return launchContainerId
}

/** Two container profiles: Standard for passive cooling, Max for playing on a cooler. */
private enum class PerfMode(val pref: String) {
    STANDARD("standard"),
    MAX("max");

    companion object {
        private const val PREFS = "wow_perf_mode"
        fun load(context: Context): PerfMode = if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("mode", STANDARD.pref) == MAX.pref) MAX else STANDARD
        fun save(context: Context, mode: PerfMode) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", mode.pref).apply()
        }
    }
}

private fun containerConfig(gameRoot: File, gpu: GpuProfile, screenSize: String, identity: WowMachineIdentity, perfMode: PerfMode, driver: DriverEntry, protonVersion: String): JSONObject {
    val samsungEnv = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) " FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1" else ""
    // Max (cooler): DXVK caches dynamic resources and shortens the frame queue. Esync stays off in both
    // profiles: this Proton build hangs prefix initialization with WINEESYNC=1 (observed on-device).
    // PROTON_NO_NTSYNC stays in both: the ntsync driver hung sockets here.
    val dxvkEnv = if (perfMode == PerfMode.MAX)
        "DXVK_CONFIG=dxvk.cachedDynamicResources=c,dxvk.maxFrameLatency=1"
    else
        ""
    val envVars = "PROTON_NO_NTSYNC=1 WINEESYNC=0 WINEDEBUG=+winsock WRAPPER_MAX_IMAGE_COUNT=0 ZINK_DESCRIPTORS=lazy ZINK_DEBUG=compact,deck_emu MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB mesa_glthread=true $dxvkEnv MESA_VK_WSI_PRESENT_MODE=mailbox TU_DEBUG=${driver.tuDebug} VKD3D_SHADER_MODEL=6_0 PULSE_LATENCY_MSEC=144 ${WowMachineIdentity.HOSTNAME_ENV}=${identity.computerName}$samsungEnv"
    return JSONObject().apply {
        put("id", CONTAINER_ID)
        put("name", "WoW Forever")
        put("screenSize", screenSize)
        put("envVars", envVars)
        put("graphicsDriver", "Wrapper")
        put("graphicsDriverVersion", driver.name)
        put("graphicsDriverConfig", "version=${driver.name},adrenotoolsTurnip=${if (driver.turnip) 1 else 0},resourceType=buffer,bcnEmulation=auto,quality=high")
        put("displayRenderer", "vulkan")
        put("dxwrapper", "dxvk-$DXVK_VERSION-1")
        put("dxwrapperConfig", "version=$DXVK_VERSION-1")
        put("wineVersion", "$protonVersion-1")
        put("containerVariant", "bionic")
        put("fexcoreVersion", "2609-0")
        put("drives", "D:/storage/emulated/0/DownloadE:/data/data/${BuildConfig.APPLICATION_ID}/storageG:${gameRoot.path}")
        put("executablePath", "G:\\$FLAVOR_DIR\\$EXE_NAME")
        put("execArgs", "-d3d11")
        put("showFPS", true)
        // Keep running in the background: a suspended client drops its Battle.net connection, e.g. while the
        // player fetches an authenticator code from another app.
        put("suspendPolicy", Container.SUSPEND_POLICY_NEVER)
        put("startupSelection", Container.STARTUP_SELECTION_AGGRESSIVE.toInt())
        put("wow64Mode", true)
        put("wincomponents", "direct3d=0,directsound=0,directinput8=0,directinput=0,directmusic=0,directshow=0,directplay=0,vcrun2010=0,wmdecoder=0,opengl=0")
    }
}

private val CONFIG_DEFAULTS = linkedMapOf(
    "agentUID" to "\"$TARGET_PRODUCT\"",
    "gxApi" to "\"D3D11\"",
    "textLocale" to "\"enUS\"",
    "audioLocale" to "\"enUS\"",
    "gxMaximize" to "\"1\"",
    "graphicsQuality" to "\"0\"",
    "ResampleQuality" to "\"0\"",
    "RenderScale" to "\"1\"",
    "farclip" to "\"1200\"",
    "horizonClip" to "\"1200\"",
    "RAIDfarclip" to "\"1200\"",
    "RAIDhorizonClip" to "\"1200\"",
    "shadowMode" to "\"0\"",
    "graphicsShadowQuality" to "\"0\"",
    "raidGraphicsShadowQuality" to "\"0\"",
    "worldBaseMip" to "\"0\"",
    "RAIDworldBaseMip" to "\"0\"",
    "graphicsTextureResolution" to "\"2\"",
    "raidGraphicsTextureResolution" to "\"2\"",
    "componentTextureLevel" to "\"0\"",
    "RAIDcomponentTextureLevel" to "\"0\"",
    "entityShadowFadeScale" to "\"0\"",
    "refraction" to "\"0\"",
    "groundEffectDensity" to "\"16\"",
    "GamePadEnable" to "\"1\"",
    "InputDeviceInterfaceStyle" to "\"1\"",
    // Answers the first-run Screen Narrator prompt, which otherwise blocks login.txt auto-login.
    "showScreenNarrationDialog" to "\"0\"",
    "accessibilityScreenNarrationEnabled" to "\"0\"",
)

internal fun ensureGameConfig(root: File, screenSize: String, region: GameRegion?) {
    val flavorDir = File(root, FLAVOR_DIR)
    flavorDir.mkdirs()
    val flavorInfo = File(flavorDir, ".flavor.info")
    if (!flavorInfo.exists()) {
        flavorInfo.writeText("Product Flavor!STRING:0\n$TARGET_PRODUCT\n")
    }
    // The CN client ships Chinese text and audio only; an enUS config asks for data the CN build doesn't carry.
    // Taiwan's Config.wtf portal is KR (no TW login gateway); cdnRegion stays tw for patches (#110).
    val portal = portalFor(region, root)
    val china = region == GameRegion.CN || (region == null && portal.equals("cn", ignoreCase = true))
    val defaults = if (china) {
        CONFIG_DEFAULTS + mapOf("textLocale" to "\"zhCN\"", "audioLocale" to "\"zhCN\"")
    } else {
        CONFIG_DEFAULTS
    }
    // Handheld defaults are only written on first boot so in-game changes stick, with the region's language and a
    // few exceptions that are forced on every launch. gxApi: DXVK only works with D3D11, and a config copied from a
    // Mac would otherwise select Metal. Resolutions match the container, which the launcher sizes: WoW's "auto" picks
    // a 720p size because it sees a low-end Intel GPU via Wine, and saves that size on exit as if the player chose it.
    // The portal is the region picked in the launcher, or kept as is (filled from the install's region when
    // missing); without the Battle.net app to supply it, WoW otherwise stops at a region picker before login.
    val configWtf = File(root, CONFIG_WTF)
    val betaConfigWtf = File(root, "$LEGACY_FLAVOR_DIR/WTF/Config.wtf")
    if (!configWtf.exists() && betaConfigWtf.isFile) {
        // Carry the player's settings over from the beta, minus the lines that pointed it at the beta servers.
        configWtf.parentFile?.mkdirs()
        val betaOnly = listOf("SET portal ", "SET agentUID ", "SET CACHE-")
        val carried = betaConfigWtf.readLines().filterNot { line -> betaOnly.any { line.startsWith(it, ignoreCase = true) } }
        configWtf.writeText((carried + "SET agentUID ${defaults.getValue("agentUID")}").joinToString("\n") + "\n")
    }
    if (!configWtf.exists()) {
        configWtf.parentFile?.mkdirs()
        configWtf.writeText(defaults.entries.joinToString("\n") { "SET ${it.key} ${it.value}" } + "\n")
    }

    val forced = mapOf(
        "gxApi" to defaults.getValue("gxApi"),
        // agentUID must be re-written every launch: the game drops it when it saves Config.wtf,
        // and without it the SSO login can't tell which product's realm list to fetch.
        "agentUID" to defaults.getValue("agentUID"),
        "portal" to "\"$portal\"",
    ) + (if (china) {
        // The CN build has no other locale's data, so the two language keys are forced with the portal. Switching
        // back to an international region leaves them alone; in-game changes stick there.
        mapOf("textLocale" to defaults.getValue("textLocale"), "audioLocale" to defaults.getValue("audioLocale"))
    } else {
        emptyMap()
    }) + RESOLUTION_KEYS.associateWith { "\"$screenSize\"" }
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = configWtf.readLines()
    val overrides = original.filter { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
    if (overrides.size != forcedLines.size || !overrides.containsAll(forcedLines)) {
        val kept = original - overrides.toSet()
        configWtf.writeText((kept + forcedLines).joinToString("\n") + "\n")
    }
}

private val RESOLUTION_KEYS = listOf("gxFullscreenResolution", "gxWindowedResolution")

private const val CONFIG_WTF = "$FLAVOR_DIR/WTF/Config.wtf"

/** An install that still says "TW" (set by older versions) is moved to Taiwan's real login portal too (#110). */
internal fun portalFor(region: GameRegion?, root: File): String {
    val current = portalOf(root)
    return (region ?: current?.let(GameRegion::of))?.portal ?: current ?: GameRegion.US.portal
}

// The portal Config.wtf already points at, else the install's region from .build.info. Runs while the launcher is
// composed, before storage access may be granted: after a reinstall, files the old install left can't be read yet.
private fun portalOf(root: File) =
    runCatching { File(root, CONFIG_WTF).takeIf { it.isFile }?.readLines() }.getOrNull()
        ?.firstOrNull { it.startsWith("SET portal ", ignoreCase = true) }
        ?.substringAfter(" ")?.substringAfter(" ")?.trim('"')?.takeIf { it.isNotBlank() }
        ?: WowClientDownloader.readBuildInfo(File(root, BUILD_INFO))?.get("Branch")?.takeIf { it.isNotBlank() }?.uppercase()
        ?: WowClientDownloader.defaultBranch().uppercase()

/**
 * Extracts Proton / DXVK / Turnip once per process. [ensure] is safe to call from the launcher
 * screen (prewarm) and again from [prepareLaunch]; a second call after success is a no-op.
 */
private object BundledComponentsWarmup {
    private val lock = Any()
    private var baseReady = false
    private var officialReady = false

    fun ensure(context: Context, official: Boolean = false, onStatus: (String) -> Unit = {}) {
        synchronized(lock) {
            if (!baseReady) {
                installBundledComponents(context, onStatus)
                baseReady = true
            }
            if (official && !officialReady) {
                installProton(
                    context,
                    OFFICIAL_PROTON_VERSION,
                    "official-proton-11.0-3-arm64ec.wcp",
                    "安装官方战网专用 Proton 11.0-3（约 10 秒）…",
                    onStatus,
                )
                ContentsManager(context).syncContents()
                officialReady = true
            }
        }
    }
}

private fun installBundledComponents(context: Context, onStatus: (String) -> Unit) {
    DriverCatalog.BUNDLED_ASSETS.forEach { (name, asset) ->
        installDriver(context, name, asset, onStatus)
    }

    installProton(context, PROTON_VERSION, "$PROTON_VERSION.wcp", "解压原版 Proton 11 ARM64EC（约 10 秒）…", onStatus)

    val dxvkDir = File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_DXVK), DXVK_VERSION)
    if (!File(dxvkDir, "profile.json").exists()) {
        onStatus("解压 DXVK ARM64…")
        if (!extractBundledWcp(context, "dxvk-$DXVK_VERSION.wcp", dxvkDir)) Timber.e("Failed to extract DXVK")
    }

    ImageFsInstaller.ensureBionicLib(context, ImageFs.find(context).rootDir)
    ContentsManager(context).syncContents()
}

private fun installProton(context: Context, version: String, assetName: String, status: String, onStatus: (String) -> Unit) {
    val protonDir = File(ImageFs.getSharedProtonDir(context), version)
    if (!File(protonDir, "profile.json").exists() || !File(protonDir, "bin/wine").exists()) {
        onStatus(status)
        check(extractBundledWcp(context, assetName, protonDir)) { "Failed to extract $version." }
        File(protonDir, "bin").listFiles()?.forEach {
            it.setExecutable(true, false)
            it.setReadable(true, false)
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
