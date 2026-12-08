package app.gamenative.ui.screen.wow.auth

import android.content.Context
import app.gamenative.ui.screen.wow.auth.whp.WineAcmCodecs
import app.gamenative.ui.screen.wow.auth.whp.WineFontPaths
import com.winlator.core.WineRegistryEditor
import java.io.File
import java.nio.file.Files
import org.json.JSONObject

/**
 * Applies the prefix-side setup performed by WHP's XServerDisplayActivity before Wine starts.
 * This runs only against the versioned private prefix; it never touches the normal ImageFS.
 */
internal object WhpRuntimeBootstrap {
    private const val DLL_OVERRIDES = "Software\\Wine\\DllOverrides"

    fun prepare(context: Context, guest: WhpGuestRoot.Guest, log: WhpSessionLog): String {
        val prefix = guest.prefix
        check(prefix.isDirectory && !Files.isSymbolicLink(prefix.toPath()))
        val z = File(prefix, "dosdevices/z:")
        check(Files.isSymbolicLink(z.toPath())) { "WHP private Z: drive is missing" }
        check(z.toPath().toRealPath() == guest.root.canonicalFile.toPath()) {
            "WHP Z: must map to the private guest root, never Android /"
        }

        val fontValues = WineFontPaths.repair(guest.root, guest.wine, prefix)
        val acmLines = WineAcmCodecs.apply(prefix, false)
        applySystemTweaks(context, prefix)

        val launchTarget = WineFontPaths.startupBatch(prefix, "C:\\whp-bnet-launch.exe", "")
        check(launchTarget.startsWith("C:\\", ignoreCase = true))
        check(File(prefix, "drive_c/windows/winhandler-lite.exe").isFile) {
            "WHP WinHandler Lite helper is missing from the pinned prefix"
        }
        log.event("WHP upstream prefix bootstrap fontValues=$fontValues acmLines=$acmLines zDrive=private")
        return launchTarget
    }

    private fun applySystemTweaks(context: Context, prefix: File) {
        val systemReg = File(prefix, "system.reg")
        val userReg = File(prefix, "user.reg")
        check(systemReg.isFile && userReg.isFile) { "WHP Proton prefix registry is incomplete" }

        WineRegistryEditor(systemReg).use { registry ->
            registry.setStringValue("Software\\Classes\\.reg", null, "REGfile")
            registry.setStringValue("Software\\Classes\\.reg", "Content Type", "application/reg")
            registry.setStringValue(
                "Software\\Classes\\REGfile\\Shell\\Open\\command",
                null,
                "C:\\windows\\regedit.exe /C \"%1\"",
            )
            registry.setStringValue("Software\\Classes\\dllfile\\DefaultIcon", null, "shell32.dll,-154")
            registry.setStringValue("Software\\Classes\\lnkfile\\DefaultIcon", null, "shell32.dll,-30")
            registry.setStringValue("Software\\Classes\\inifile\\DefaultIcon", null, "shell32.dll,-151")

            // WHP's default native WMDecoder component uses these 32-bit COM registrations.
            registry.setStringValue(
                "Software\\Classes\\Wow6432Node\\CLSID\\{2EEB4ADF-4578-4D10-BCA7-BB955F56320A}\\InprocServer32",
                null,
                "C:\\windows\\system32\\wmadmod.dll",
            )
            registry.setStringValue(
                "Software\\Classes\\Wow6432Node\\CLSID\\{82D353DF-90BD-4382-8BC2-3F6192B76E34}\\InprocServer32",
                null,
                "C:\\windows\\system32\\wmvdecod.dll",
            )
        }

        WineRegistryEditor(userReg).use { registry ->
            val direct3d = listOf(
                "d3d8", "d3d9", "d3d10", "d3d10_1", "d3d10core", "d3d11",
                "d3d12", "d3d12core", "ddraw", "dxgi", "wined3d",
            )
            val input = listOf(
                "dinput", "dinput8", "xinput1_1", "xinput1_2", "xinput1_3",
                "xinput1_4", "xinput9_1_0", "xinputuap",
            )
            for (name in direct3d + input) {
                registry.setStringValue(DLL_OVERRIDES, name, "native,builtin")
            }
            // Use the same selected component manifest as the pinned WHP profile.
            val components = context.assets.open("wincomponents/wincomponents.json")
                .bufferedReader().use { JSONObject(it.readText()) }
            for (component in listOf("direct3d", "vcrun2010", "wmdecoder")) {
                val names = components.getJSONArray(component)
                for (i in 0 until names.length()) {
                    registry.setStringValue(DLL_OVERRIDES, names.getString(i), "native,builtin")
                }
            }
        }
    }
}
