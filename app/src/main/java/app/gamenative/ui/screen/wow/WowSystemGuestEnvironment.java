package app.gamenative.ui.screen.wow;

import com.winlator.container.Container;
import com.winlator.core.envvars.EnvVars;
import com.winlator.xenvironment.ImageFs;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Final exec boundary policy for the future isolated Mali guest smoke container.
 * Ordinary WoW containers are untouched. A diagnostic container is not yet
 * created by the UI: this hook fails closed until checked components are staged.
 */
public final class WowSystemGuestEnvironment {
    public static final String DIAGNOSTIC_ID = "wow_gpu_diag_mali";
    public static final String DIAGNOSTIC_PACKAGE = "app.wowforever.portrait.gpudiag";
    public static final String MALEOON_PACKAGE = "app.wowforever.portrait.gpudiag.maleoon";
    public static final String MALEOON_ID = "wow_gpu_diag_maleoon";
    private static final int API_1_1 = (1 << 22) | (1 << 12);
    public static final String RUN_ID = "wfpGuestRunId";
    public static final String RAW_API = "wfpRawPhysicalApi";
    public static final String WRAPPER_SHA = "wfpWrapperSha256";
    public static final String ICD_SHA = "wfpWrapperIcdSha256";
    private static final int API_1_3 = (1 << 22) | (3 << 12);
    private static final int WRAPPER_MAX = API_1_3 | 289;
    private static final Set<String> EXACT = new HashSet<>(Arrays.asList(
        "VK_ICD_FILENAMES", "VK_DRIVER_FILES", "VK_ADD_DRIVER_FILES",
        "VK_INSTANCE_LAYERS", "VK_LAYER_PATH", "VK_ADD_LAYER_PATH",
        "DXVK_FILTER_DEVICE_NAME", "DXVK_CONFIG", "DXVK_CONFIG_FILE",
        "ENABLE_UTIL_LAYER", "ENABLE_VKBASALT", "VKBASALT_CONFIG",
        "ENABLE_BCN_COMPUTE", "BCN_COMPUTE_AUTO",
        "GALLIUM_DRIVER", "LIBGL_KOPPER_DISABLE", "mesa_glthread"
    ));

    private WowSystemGuestEnvironment() {}

    public static boolean isDiagnostic(Container container) {
        return container != null && (DIAGNOSTIC_ID.equals(container.id) || MALEOON_ID.equals(container.id));
    }

    public static boolean isDiagnosticPackage(String name) {
        return DIAGNOSTIC_PACKAGE.equals(name) || MALEOON_PACKAGE.equals(name);
    }

    public static boolean matchesDiagnosticPackage(Container container, String name) {
        return container != null && ((DIAGNOSTIC_ID.equals(container.id) && DIAGNOSTIC_PACKAGE.equals(name)) ||
            (MALEOON_ID.equals(container.id) && MALEOON_PACKAGE.equals(name)));
    }

    static String safeVersion(int rawApi) {
        return safeVersionForProfile(rawApi, false);
    }

    public static String safeVersionForProfile(int rawApi, boolean maleoon) {
        if (rawApi < (maleoon ? API_1_1 : API_1_3) || (rawApi >>> 29) != 0)
            throw new IllegalStateException(maleoon ? "Maleoon Sarek candidate requires real Vulkan 1.1+" : "Mali candidate requires real Vulkan 1.3+");
        int api = Math.min(rawApi, WRAPPER_MAX);
        return ((api >>> 22) & 0x7f) + "." + ((api >>> 12) & 0x3ff) + "." + (api & 0xfff);
    }

    static boolean isConflictingKey(String key) {
        return EXACT.contains(key) || key.startsWith("ADRENOTOOLS_") ||
            key.startsWith("TU_") || key.startsWith("FD_") ||
            key.startsWith("WRAPPER_") || key.startsWith("ZINK_") ||
            key.startsWith("MESA_") || key.startsWith("VK_LOADER_LAYERS_") ||
            key.startsWith("LSFG_") || key.startsWith("LSFGVK_");
    }

    static String cleanPreload(String original) {
        StringBuilder out = new StringBuilder();
        for (String part : original.split("[:\\s]+")) {
            if (part.isEmpty()) continue;
            String name = new File(part).getName().toLowerCase(Locale.ROOT);
            if (name.contains("adrenotools") || name.contains("kgslshim") ||
                name.contains("turnip") || name.contains("freedreno") ||
                name.contains("vulkan_adreno") || name.contains("lsfg")) continue;
            if (out.length() != 0) out.append(':');
            out.append(part);
        }
        return out.toString();
    }

    static void sanitize(EnvVars env, int rawApi, String icd) {
        // Validate all prerequisites before mutating the merged environment.
        sanitizeForProfile(env, rawApi, icd, false);
    }

    static void sanitizeForProfile(EnvVars env, int rawApi, String icd, boolean maleoon) {
        String version = safeVersionForProfile(rawApi, maleoon);
        if (!new File(icd).isAbsolute()) throw new IllegalStateException("Expected absolute guest ICD path");
        ArrayList<String> keys = new ArrayList<>();
        for (String key : env) if (isConflictingKey(key)) keys.add(key);
        for (String key : keys) env.remove(key);
        if (env.has("LD_PRELOAD")) {
            String preloads = cleanPreload(env.get("LD_PRELOAD"));
            if (preloads.isEmpty()) env.remove("LD_PRELOAD");
            else env.put("LD_PRELOAD", preloads);
        }
        env.put("VK_ICD_FILENAMES", icd);
        env.put("VK_DRIVER_FILES", icd);
        env.put("WRAPPER_VK_VERSION", version);
        // Pinned Mali CPU BCn candidate only. Do not apply to Maleoon or Adreno.
        env.put("WRAPPER_RESOURCE_TYPE", "buffer");
        env.put("WRAPPER_EMULATE_BCN", "3");
        env.put("WRAPPER_BCN_GPU", "0");
        if (!maleoon) env.put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1");
        env.put("DXVK_LOG_LEVEL", "info");
    }

    public static boolean validRunId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    /** A stale termination callback must not publish a result for a newer run. */
    public static synchronized void recordExit(android.content.Context context, String runId, int status) {
        if (!isDiagnosticPackage(context.getPackageName()) || !validRunId(runId)) return;
        File folder = new File(context.getFilesDir(), "mali_guest");
        try {
            File current = new File(folder, "run-id.txt");
            if (!current.isFile() || current.length() > 128) return;
            String id = new String(java.nio.file.Files.readAllBytes(current.toPath()),
                java.nio.charset.StandardCharsets.UTF_8).trim();
            if (!runId.equals(id)) return;
            File destination = new File(folder, "exit-" + runId + ".txt");
            // First terminal result wins, including an explicit watchdog timeout.
            if (destination.exists()) return;
            File tmp = new File(folder, "exit-" + runId + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), (runId + ":" + status).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!tmp.renameTo(destination)) tmp.delete();
        } catch (IOException e) {
            android.util.Log.w("WowSystemGuestEnvironment", "Could not record guest exit", e);
        }
    }

    static boolean matchesSha256(File file, String expected) {
        if (expected == null || !expected.matches("[0-9a-fA-F]{64}") || !file.isFile()) return false;
        try (FileInputStream input = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = new byte[65536];
            int n;
            while ((n = input.read(bytes)) != -1) digest.update(bytes, 0, n);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            return hex.toString().equalsIgnoreCase(expected);
        } catch (IOException | NoSuchAlgorithmException e) {
            return false;
        }
    }

    /**
     * Call after all environment merges. The future installer must supply hashes
     * from the verified component manifest, not from a guessed/current driver.
     */
    public static void applyIfDiagnostic(Container container, EnvVars env, ImageFs fs) {
        if (!isDiagnostic(container)) return;
        if (!"Wrapper-gamenative".equalsIgnoreCase(container.getGraphicsDriver()) ||
            !"System".equals(container.getGraphicsDriverVersion()))
            throw new IllegalStateException("Diagnostic requires stock Vulkan Wrapper-gamenative/System");
        final int api;
        try {
            api = Integer.parseInt(container.getExtra(RAW_API));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Missing real physical Vulkan API evidence", e);
        }
        boolean maleoon = MALEOON_ID.equals(container.id);
        safeVersionForProfile(api, maleoon);
        File icd = new File(fs.getShareDir(), "vulkan/icd.d/wrapper_icd.aarch64.json");
        File library = new File(fs.getLibDir(), "libvulkan_wrapper.so");
        if (!matchesSha256(icd, container.getExtra(ICD_SHA)) ||
            !matchesSha256(library, container.getExtra(WRAPPER_SHA)))
            throw new IllegalStateException("Missing or mismatched pinned wrapper/ICD component hashes");
        sanitizeForProfile(env, api, icd.getAbsolutePath(), maleoon);
        env.put("WINEDLLOVERRIDES", "d3d11,dxgi=n;d3dcompiler_47=n,b");
        String runId = container.getExtra(RUN_ID);
        if (!validRunId(runId)) throw new IllegalStateException("Missing guest run identity");
        env.put("WFP_GUEST_SMOKE", "1");
        env.put("WFP_GUEST_RUN_ID", runId);
        env.put("DXVK_LOG_PATH", "G:\\");
        env.remove("GUEST_PROGRAM_LAUNCHER_COMMAND");
    }
}
