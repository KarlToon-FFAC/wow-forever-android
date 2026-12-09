package app.gamenative.ui.screen.wow.auth

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WhpRuntimeStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun manifest(bytes: ByteArray, path: String = "runtime.wcp"): String {
        val payload = temp.newFile().apply { writeBytes(bytes) }
        return JSONObject().put("schema", 1).put("runtime", "p10-ge34")
            .put("wineVersion", "proton-10.0-34-arm64ec").put("launchAllowed", false)
            .put("files", JSONArray().put(JSONObject().put("path", path)
                .put("bytes", bytes.size).put("sha256", OfficialBnetFex.sha(payload)))).toString()
    }

    @Test fun stagingPreservesExistingCandidateAndRejectsTampering() {
        val root = temp.newFolder("store")
        val bytes = "candidate".toByteArray()
        val raw = manifest(bytes)
        val target = WhpRuntimeStore.install(root, raw) { bytes.inputStream() }
        assertEquals(target, WhpRuntimeStore.install(root, raw) { error("must not reread asset") })
        File(target, "runtime.wcp").writeText("tampered")
        assertThrows(IllegalStateException::class.java) {
            WhpRuntimeStore.install(root, raw) { bytes.inputStream() }
        }
        assertEquals("tampered", File(target, "runtime.wcp").readText())
    }

    @Test fun failedHashDoesNotPublishCandidate() {
        val root = temp.newFolder("failed")
        assertThrows(IllegalStateException::class.java) {
            WhpRuntimeStore.install(root, manifest("abc".toByteArray())) { "xyz".byteInputStream() }
        }
        assertFalse(File(root, "p10-ge34").exists())
        assertEquals(0, root.listFiles()!!.size)
    }

    @Test fun onlyExplicitNewPrefixesCanReceiveOverlay() {
        assertThrows(IllegalStateException::class.java) {
            WhpRuntimeStore.applyFreshPrefixOverlay(temp.root, "wow_forever", temp.root)
        }
    }

    @Test fun loaderPathsAndVersionGate() {
        val paths = WhpLoaderProbe.libraryPath(temp.root).split(':')
        assertEquals(File(temp.root, "wine/lib/wine/aarch64-unix").absolutePath, paths[1])
        assertEquals("/system/lib64", paths.last())
        assertTrue(WhpLoaderProbe.validPath("wine/bin/wine"))
        assertFalse(WhpLoaderProbe.validPath("wine/../runtime"))
        assertFalse(WhpLoaderProbe.validPath("host-lib//libc.so"))
        assertFalse(WhpLoaderProbe.validPath("/wine/bin/wine"))
        assertTrue(WhpLoaderProbe.Result(0, false, "wine-10.0").passed)
        assertFalse(WhpLoaderProbe.Result(0, false, "wine-11.0").passed)
        assertFalse(WhpLoaderProbe.Result(1, false, "wine-10.0").passed)
        assertFalse(WhpLoaderProbe.Result(null, true, "wine-10.0").passed)
    }

    @Test fun whpSocketsArePrivateAndIdempotent() {
        val port = temp.newFolder("whp-runtime-port")
        val guest = File(port, "guest").apply { mkdir() }
        val host = temp.newFolder("host")
        val keep = File(host, "tmp/.X11-unix/keep").apply { parentFile!!.mkdirs(); writeText("keep") }
        val env = WhpHostSockets.connect(port, guest, host)
        assertEquals(File(host, "tmp/.sysvshm/SM0").absolutePath, env["ANDROID_SYSVSHM_SERVER"])
        assertEquals(File(host, "tmp/.sound/AS0").absolutePath, env["ANDROID_ALSA_SERVER"])
        assertEquals(File(host, "tmp/.X11-unix").absolutePath,
            java.nio.file.Files.readSymbolicLink(File(guest, "usr/tmp/.X11-unix").toPath()).toString())
        assertEquals(env, WhpHostSockets.connect(port, guest, host))
        assertEquals(File(host, "tmp/.X11-unix").absolutePath,
            java.nio.file.Files.readSymbolicLink(File(guest, "tmp/.X11-unix").toPath()).toString())
        assertEquals("keep", keep.readText())
        assertFalse(File(host, "usr/tmp").exists())
    }

    @Test fun whpSocketsAcceptArchiveEmptyDirectoriesAndInTreeTmpAlias() {
        val port = temp.newFolder("whp-runtime-port")
        val guest = File(port, "guest").apply { mkdir() }
        val host = temp.newFolder("host")
        val tmp = File(guest, "tmp").apply { mkdir() }
        val usr = File(guest, "usr").apply { mkdir() }
        java.nio.file.Files.createSymbolicLink(File(usr, "tmp").toPath(), java.nio.file.Paths.get("../tmp"))
        for (name in listOf(".X11-unix", ".sysvshm", ".sound")) File(tmp, name).mkdir()
        val trace = mutableListOf<String>()
        val env = WhpHostSockets.connect(port, guest, host) { trace.add(it) }
        assertTrue(trace.contains("socket empty directory .X11-unix"))
        assertTrue(java.nio.file.Files.isSymbolicLink(File(tmp, ".sound").toPath()))
        assertEquals(File(host, "tmp/.sound/AS0").absolutePath, env["ANDROID_ALSA_SERVER"])
        assertEquals(env, WhpHostSockets.connect(port, guest, host))
    }

    @Test fun whpSocketsReuseDanglingEndpointViaAlternateParentPath() {
        val port = temp.newFolder("whp-runtime-port")
        val guest = File(port, "guest").apply { mkdir() }
        val host = temp.newFolder("host")
        val env = WhpHostSockets.connect(port, guest, host)
        val alias = File(temp.root, "alias-host")
        java.nio.file.Files.createSymbolicLink(alias.toPath(), host.toPath())
        val link = File(guest, "usr/tmp/.X11-unix")
        java.nio.file.Files.delete(link.toPath())
        java.nio.file.Files.createSymbolicLink(link.toPath(), File(alias, "tmp/.X11-unix").toPath())
        assertFalse(link.exists())
        assertEquals(env, WhpHostSockets.connect(port, guest, host))
        assertTrue(java.nio.file.Files.isSymbolicLink(link.toPath()))
    }

    @Test fun whpRendererSelectionIsScopedToOfficialSession() {
        assertEquals("gl", WhpProductSession.rendererMode(true, true))
        assertEquals("vulkan", WhpProductSession.rendererMode(true, false))
        assertEquals("vulkan", WhpProductSession.rendererMode(false, true))
        val data = org.json.JSONObject()
        WhpProductSession.applyRendererConfig(data, official = true, gl = true)
        assertEquals("gl", data.getString("displayRendererMode"))
        assertFalse(data.has("displayRenderer"))
        WhpProductSession.applyRendererConfig(data, official = true, gl = false)
        assertEquals("vulkan", data.getString("displayRendererMode"))
        WhpProductSession.applyRendererConfig(data, official = false, gl = true)
        assertEquals("vulkan", data.getString("displayRendererMode"))
    }

    @Test fun officialDesktopCommandUsesUpstreamExplorerDirectoryAndBasenameContract() {
        val args = WhpSessionLauncher.officialDesktopArgs("2146x966")
        assertEquals("C:\\windows\\explorer.exe", args[0])
        assertEquals("/desktop=shell,2146x966", args[1])
        assertEquals("winhandler.exe", args[2])
        assertEquals("/dir", args[3])
        assertEquals("C:\\", args[4])
        assertEquals("whp-bnet-launch.exe", args[5])
        val fontRepair = WhpSessionLauncher.officialDesktopArgs(
            "2146x966", "C:\\windows\\temp\\wehavephones-font-startup.bat",
        )
        assertEquals("C:\\windows\\temp", fontRepair[4])
        assertEquals("wehavephones-font-startup.bat", fontRepair[5])
        assertFalse(args.any { it.endsWith("cmd.exe", true) })
        assertThrows(IllegalArgumentException::class.java) { WhpSessionLauncher.officialDesktopArgs("bad") }
    }

    @Test fun full2ShortUsrDoesNotConflictWithPreviousRuntime() {
        val files = temp.newFolder("files")
        val previous = File(files, "whp-runtime-port/guest-p10-ge34")
        val current = File(files, "whp-runtime-port/guest-p10-ge34-full-2")
        val oldUsr = File(previous, "usr").apply { mkdirs() }
        val newUsr = File(current, "usr").apply { mkdirs() }
        val old = File(files, "u")
        java.nio.file.Files.createSymbolicLink(old.toPath(), oldUsr.toPath())
        val alias = WhpX11Probe.shortUsr(files, current)
        assertEquals("u2", alias.name)
        assertEquals(newUsr.canonicalFile, alias.canonicalFile)
        assertEquals(oldUsr.canonicalFile, old.canonicalFile)
        assertEquals(alias, WhpX11Probe.shortUsr(files, current))
    }

    @Test fun full2ShortUsrRefusesUnrelatedExistingDirectory() {
        val files = temp.newFolder("files")
        val current = File(files, "whp-runtime-port/guest-p10-ge34-full-2")
        File(current, "usr").mkdirs()
        val existing = File(files, "u2").apply { mkdir() }
        val keep = File(existing, "keep").apply { writeText("keep") }
        assertThrows(IllegalStateException::class.java) { WhpX11Probe.shortUsr(files, current) }
        assertEquals("keep", keep.readText())
    }

    @Test fun whpSocketsRejectUnexpectedExternalAlias() {
        val port = temp.newFolder("whp-runtime-port")
        val guest = File(port, "guest").apply { mkdir() }
        val host = temp.newFolder("host")
        val tmp = File(guest, "usr/tmp").apply { mkdirs() }
        val link = File(tmp, ".X11-unix")
        val unrelated = File(temp.newFolder("other"), ".X11-unix")
        java.nio.file.Files.createSymbolicLink(link.toPath(), unrelated.toPath())
        assertThrows(IllegalStateException::class.java) { WhpHostSockets.connect(port, guest, host) }
        assertEquals(unrelated.toPath(), java.nio.file.Files.readSymbolicLink(link.toPath()))
    }

    @Test fun whpSocketConflictsDoNotOverwriteDirectories() {
        val port = temp.newFolder("whp-runtime-port")
        val guest = File(port, "guest").apply { mkdir() }
        val host = temp.newFolder("host")
        val keep = File(guest, "usr/tmp/.sound/keep").apply { parentFile!!.mkdirs(); writeText("keep") }
        assertThrows(IllegalStateException::class.java) { WhpHostSockets.connect(port, guest, host) }
        assertEquals("keep", keep.readText())
        assertFalse(java.nio.file.Files.isSymbolicLink(File(guest, "usr/tmp/.X11-unix").toPath()))
        assertThrows(IllegalStateException::class.java) { WhpHostSockets.connect(port, host, guest) }
    }
}
