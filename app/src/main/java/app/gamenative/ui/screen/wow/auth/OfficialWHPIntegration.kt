package app.gamenative.ui.screen.wow.auth

import android.content.Context
import android.os.SystemClock
import app.gamenative.ui.screen.wow.auth.whp.BattleNetAgentApi
import app.gamenative.ui.screen.wow.auth.whp.BattleNetAgentClient
import app.gamenative.ui.screen.wow.auth.whp.BattleNetProductDb
import app.gamenative.ui.screen.wow.auth.whp.WeHavePhonesBnetConfig
import app.gamenative.ui.screen.wow.auth.whp.WeHavePhonesLaunchPlan
import app.gamenative.ui.screen.wow.auth.whp.WowInstallLocation
import com.winlator.container.Container
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** WHP source-based adapter. Only registers an existing game. No install/update/repair/delete requests. */
internal object OfficialWHPIntegration {
    private const val ROOT = "G:\\"
    private const val PRODUCT = "wowf"
    private const val NAMED_ROOT = "C:\\wow-official\\existing-game"
    private val generation = AtomicLong()

    fun cancel() { generation.incrementAndGet() }

    internal fun matchesRoot(value: String): Boolean {
        val normalized = WowInstallLocation.normalize(value)
        return normalized.equals(ROOT, true) || normalized.equals("G:", true) ||
            normalized.equals("G:\\_forever_", true)
    }

    internal fun matchesNamedRoot(value: String): Boolean {
        val normalized = WowInstallLocation.normalize(value)
        return normalized.equals(NAMED_ROOT, true) || normalized.equals("$NAMED_ROOT\\_forever_", true)
    }

    private fun root(container: Container): File? =
        Container.drivesIterator(container.drives).asSequence()
            .firstOrNull { it[0].equals("G", ignoreCase = true) }?.let { File(it[1]) }

    private fun alias(container: Container) = File(container.rootDir, ".wine/drive_c/wow-official/existing-game")

    private fun sameExistingGame(container: Container): Boolean = runCatching {
        val source = root(container) ?: return false
        val path = alias(container)
        Files.isSymbolicLink(path.toPath()) && Files.isSameFile(path.toPath(), source.toPath())
    }.getOrDefault(false)

    internal fun acceptsPath(container: Container, value: String) =
        matchesRoot(value) || (matchesNamedRoot(value) && sameExistingGame(container))

    private fun records(container: Container) =
        BattleNetProductDb.read(File(container.rootDir, ".wine/drive_c/ProgramData/Battle.net/Agent/product.db"))
            ?.gameInstalls()?.filter { it.productCode.equals(PRODUCT, true) }.orEmpty()

    fun registered(container: Container): Boolean =
        records(container).let { it.isNotEmpty() && it.all { row -> acceptsPath(container, row.installPath) } }

    /** A named Windows path, not a second installation. Never replace or recursively remove it. */
    private fun prepareAlias(container: Container, log: (String) -> Unit) {
        val source = checkNotNull(root(container)).canonicalFile
        val path = alias(container)
        if (!Files.exists(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            Files.createSymbolicLink(path.toPath(), source.toPath())
        }
        check(sameExistingGame(container)) { "C: existing-game alias conflicts with current game root; preserved" }
        log("WHP named game alias verified; zero game copies")
    }

    private fun metadata(container: Container, log: (String) -> Unit) {
        val source = root(container) ?: return
        for (relative in listOf(".build.info", ".product.db", ".patch.result", "_forever_/.flavor.info",
            "_forever_/Wow-ARM64.exe", "_forever_/Wow.exe", "World of Warcraft Launcher.exe")) {
            val f = File(source, relative)
            log("WHP game metadata $relative present=${f.isFile} bytes=${if (f.isFile) f.length() else 0}")
        }
    }

    private fun agentDiagnostics(agentDir: File, log: (String) -> Unit) {
        // Export counts only, never log raw Agent lines containing tokens or user paths.
        runCatching {
            val folders = listOf(agentDir) + agentDir.listFiles().orEmpty()
                .filter { it.isDirectory && it.name.startsWith("Agent.") }
            val latest = folders.flatMap { dir ->
                File(dir, "Logs").listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".log", true) }
            }.maxByOrNull { it.lastModified() }
            if (latest == null) { log("WHP Agent detail log not found"); return }
            val text = java.io.RandomAccessFile(latest, "r").use { f ->
                val n = minOf(f.length(), 262144L).toInt()
                f.seek(f.length() - n)
                ByteArray(n).also { f.readFully(it) }.toString(Charsets.UTF_8)
            }
            val markers = listOf("2800", "2113", "permission", "signature", "invalid", "not found", ".build.info", ".product.db", "register")
            log("WHP Agent log summary: " + markers.joinToString(" ") { marker ->
                "$marker=" + Regex(Regex.escape(marker), RegexOption.IGNORE_CASE).findAll(text).count()
            })
        }.onFailure { log("WHP Agent detail summary unavailable") }
    }

    private fun atomicText(file: File, value: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(value)
        check(tmp.renameTo(file)) { "Cannot publish WHP session result" }
    }

    fun prepare(context: Context, container: Container, directory: File, setup: Boolean, log: (String) -> Unit) {
        val current = generation.incrementAndGet()
        val prefix = File(container.rootDir, ".wine")
        val profile = OfficialBattleNetLogin.uiProfile(context)
        val flags = profile.flags
        atomicText(File(directory, "bnet-client-graphics.txt"), if (profile.clientSideGraphics) "Y\n" else "N\n")
        log("Battle.net UI profile=${profile.id}; flags=$flags; setup=$setup; launch=direct; clientSideGraphics=${profile.clientSideGraphics}")

        File(directory, "setup.bat").writeText(WeHavePhonesLaunchPlan.installerBat(
            "C:\\wow-official\\Battle.net-Setup-CN.exe", true, flags))
        val hasRegistration = !setup && registered(container)
        val openFlags = if (hasRegistration) WeHavePhonesLaunchPlan.openFlags(PRODUCT) else ""
        // Native launcher uses CreateProcessW on the actual installed executable; no cmd.exe
        // or shell quoting on subsequent starts. Setup still forwards the same profile.
        atomicText(File(directory, "bnet-args.txt"), (flags + " " + openFlags).trim() + "\n")
        // Apply acceleration to both existing and fresh installations.
        run {
            val users = File(prefix, "drive_c/users")
            val candidate = File(users, "xuser")
            val wineUser = if (candidate.isDirectory) candidate else users.listFiles()
                ?.firstOrNull { it.isDirectory && it.name !in setOf("Public","Default","All Users","Default User") }
            if (wineUser != null) {
                val roaming = File(wineUser, "AppData/Roaming/Battle.net")
                WeHavePhonesBnetConfig.prepareFirstLogin(roaming)
                OfficialBnetHardwarePreference.apply(File(roaming, "Battle.net.config"), profile.gpu)
                log("Battle.net HardwareAcceleration=${profile.gpu}; account state preserved")
            } else if (profile.gpu) error("Wine 用户目录不存在，无法设置战网 GPU 加速")
        }
        if (setup) {
            // WHP's own first-login preference seeding, preserve existing Battle.net.config.
            val users = File(prefix, "drive_c/users")
            val candidate = File(users, "xuser")
            val profile = if (candidate.isDirectory) candidate else users.listFiles()
                ?.firstOrNull { it.isDirectory && it.name !in setOf("Public","Default","All Users","Default User") }
            if (profile != null) {
                WeHavePhonesBnetConfig.prepareFirstLogin(File(profile, "AppData/Roaming/Battle.net"))
                log("WHP first-login config prepared")
            } else log("WHP first-login config deferred: no Wine user profile")
            return
        }
        metadata(container, log)
        // Both verified G: and named C: registrations returned 2800 on device.
        // Isolate UI readiness from registration; do not send another failing POST.
        if (!hasRegistration) {
            log("WHP registration deferred: prior 2800 on both paths; open Battle.net UI only")
            agentDiagnostics(File(prefix, "drive_c/ProgramData/Battle.net/Agent"), log)
            return
        }
        context.assets.open("agentpipe-arm64.exe").use { input ->
            File(directory, "agentpipe-arm64.exe").outputStream().use { input.copyTo(it) }
        }
        val random = SecureRandom()
        val port = 47000 + random.nextInt(900)
        val secret = ByteArray(32).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
        val ready = File(directory, "agent-$secret.ready")
        val result = File(directory, "agent-$secret.result")
        val request = File(directory, "agent-session.txt")
        atomicText(request, "$port $secret\n")
        val agentDir = File(prefix, "drive_c/ProgramData/Battle.net/Agent")
        thread(name = "WHP-Agent-register", isDaemon = true) {
            var ok = false
            fun active() = generation.get() == current
            try {
                val begin = SystemClock.elapsedRealtime()
                while (active() && !ready.isFile && SystemClock.elapsedRealtime() - begin < 180_000) Thread.sleep(500)
                if (!active() || !ready.isFile) return@thread
                // Never log the pipe secret, token or response bodies.
                log("WHP AgentPipe started; waiting for Agent")
                val client = BattleNetAgentClient(port, secret, File(agentDir, BattleNetAgentApi.AGENT_DAT))
                val deadline = SystemClock.elapsedRealtime() + 75_000
                var hello: JSONObject? = null
                while (active() && SystemClock.elapsedRealtime() < deadline) {
                    hello = client.hello()
                    if (hello != null) break
                    Thread.sleep(1000)
                }
                check(active() && hello != null) { "WHP Agent did not respond" }
                log("WHP Agent hello OK")
                fun confirmed() = registered(container)
                val existing = records(container)
                check(existing.none { !acceptsPath(container, it.installPath) }) { "Existing wowf registration conflicts with current game root" }
                if (confirmed()) {
                    ok = true
                    log("WHP product.db confirms existing G: registration")
                } else {
                    val state = client.get("/game/$PRODUCT")
                    check(active() && state != null) { "WHP Agent game query failed" }
                    if (state.ok()) {
                        val json = checkNotNull(state.json()) { "WHP Agent returned invalid JSON" }
                        val game = BattleNetAgentApi.parseGame(PRODUCT, json)
                        check(game.installDir.isBlank() || acceptsPath(container, game.installDir)) { "Agent path conflicts with G:" }
                        check(!game.installed || acceptsPath(container, game.installDir)) { "Agent installed state is ambiguous" }
                        // Existing registered path: wait for DB; do not submit a second registration.
                        if (acceptsPath(container, game.installDir)) {
                            repeat(15) { if (active() && !confirmed()) Thread.sleep(1000) }
                            ok = confirmed()
                            check(ok) { "Existing Agent path not yet confirmed in product.db" }
                        }
                    } else check(state.status == 404) { "WHP Agent game query HTTP ${state.status}" }
                    if (!ok) {
                        check(active() && ready.isFile)
                        // Registration-only extension from our WHP fork; upstream /install is intentionally not used.
                        check(sameExistingGame(container) && ready.readText().trim() == "named") {
                            "Named existing-game path is not visible in Wine; no register submitted"
                        }
                        log("WHP register using verified named C: path")
                        val response = client.registerExisting(JSONObject().put("install_dir",NAMED_ROOT)
                            .put("instructions_product",PRODUCT).put("patch_region_hint","CN"))
                        check(response != null) { "WHP Agent registration no response" }
                        val error = response.json()?.optInt("error",0) ?: 0
                        log("WHP register HTTP=${response.status} error=$error")
                        check(response.ok() && error == 0) { "Agent rejected registration" }
                        repeat(30) { if (active() && !confirmed()) Thread.sleep(1000) }
                        ok = active() && confirmed()
                    }
                }
                log("WHP product.db path confirmed=$ok")
            } catch (e: Exception) {
                log("WHP Agent failed: " + e.javaClass.simpleName + ": " + e.message)
                agentDiagnostics(agentDir, log)
            } finally {
                if (active() && ready.isFile) runCatching { atomicText(result, if (ok) "OK\n" else "FAIL\n") }
                if (active()) request.delete()
            }
        }
    }
}
