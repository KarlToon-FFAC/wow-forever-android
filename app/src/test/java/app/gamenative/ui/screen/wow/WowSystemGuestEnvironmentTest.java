package app.gamenative.ui.screen.wow;

import com.winlator.core.envvars.EnvVars;
import org.junit.Test;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class WowSystemGuestEnvironmentTest {
    private static final int VK_1_3=(1<<22)|(3<<12);

    @Test public void finalEnvIsolatesVendorStateAndPreservesWine() {
        EnvVars e=new EnvVars();
        for(String key:new String[]{"ADRENOTOOLS_DRIVER_PATH","TU_DEBUG","FD_DEV_FEATURES","WRAPPER_DEVICE_NAME",
            "WRAPPER_VENDOR_ID","WRAPPER_VK_VERSION","WRAPPER_EXTENSION_BLACKLIST","VK_ICD_FILENAMES",
            "VK_DRIVER_FILES","VK_ADD_DRIVER_FILES","VK_INSTANCE_LAYERS","VK_LAYER_PATH","ENABLE_UTIL_LAYER",
            "DXVK_CONFIG","DXVK_FILTER_DEVICE_NAME","ZINK_DEBUG","MESA_VK_WSI_DEBUG","ENABLE_BCN_COMPUTE","LSFG_MULTIPLIER"})
            e.put(key,"stale");
        e.put("LD_PRELOAD","/lib/libandroid-sysvshm.so:/lib/libadrenotools.so:/lib/libredirect.so:/lib/libkgslshim.so");
        e.put("LD_LIBRARY_PATH","/wine/lib:/system/lib64");
        e.put("WINEPREFIX","/private/prefix"); e.put("DISPLAY",":0"); e.put("WINEESYNC","0");
        WowSystemGuestEnvironment.sanitize(e,VK_1_3|231,"/image/usr/share/vulkan/icd.d/wrapper_icd.aarch64.json");
        assertEquals("1.3.231",e.get("WRAPPER_VK_VERSION"));
        assertEquals("/image/usr/share/vulkan/icd.d/wrapper_icd.aarch64.json",e.get("VK_DRIVER_FILES"));
        assertEquals(e.get("VK_DRIVER_FILES"),e.get("VK_ICD_FILENAMES"));
        assertEquals("3",e.get("WRAPPER_EMULATE_BCN"));
        assertEquals("0",e.get("WRAPPER_BCN_GPU"));
        assertEquals("/lib/libandroid-sysvshm.so:/lib/libredirect.so",e.get("LD_PRELOAD"));
        assertEquals("/wine/lib:/system/lib64",e.get("LD_LIBRARY_PATH"));
        assertEquals("/private/prefix",e.get("WINEPREFIX"));
        assertEquals(":0",e.get("DISPLAY"));
        for(String key:new String[]{"ADRENOTOOLS_DRIVER_PATH","TU_DEBUG","FD_DEV_FEATURES","WRAPPER_DEVICE_NAME",
            "WRAPPER_VENDOR_ID","WRAPPER_EXTENSION_BLACKLIST","VK_ADD_DRIVER_FILES","VK_INSTANCE_LAYERS",
            "VK_LAYER_PATH","ENABLE_UTIL_LAYER","DXVK_CONFIG","DXVK_FILTER_DEVICE_NAME","ZINK_DEBUG","MESA_VK_WSI_DEBUG",
            "ENABLE_BCN_COMPUTE","LSFG_MULTIPLIER"}) assertFalse(key,e.has(key));
    }

    @Test public void apiCannotBeRaisedAndInvalidInputDoesNotMutate() {
        assertEquals("1.3.289",WowSystemGuestEnvironment.safeVersion(VK_1_3|999));
        assertEquals("1.3.289",WowSystemGuestEnvironment.safeVersion((1<<22)|(4<<12)));
        EnvVars e=new EnvVars("TU_DEBUG=old");
        try {
            WowSystemGuestEnvironment.sanitize(e,(1<<22)|(2<<12)|231,"/wrapper.json");
            fail("Vulkan 1.2 must not be promoted to 1.3");
        } catch(IllegalStateException expected) {assertEquals("old",e.get("TU_DEBUG"));}
        try {
            WowSystemGuestEnvironment.sanitize(e,VK_1_3,"relative.json");
            fail("relative ICD");
        } catch(IllegalStateException expected) {assertEquals("old",e.get("TU_DEBUG"));}
    }

    @Test public void shaIsCheckedBeforeUse() throws Exception {
        File f=File.createTempFile("wrapper","test");
        try {
            Files.write(f.toPath(),"abc".getBytes(StandardCharsets.UTF_8));
            assertTrue(WowSystemGuestEnvironment.matchesSha256(f,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
            assertFalse(WowSystemGuestEnvironment.matchesSha256(f,""));
            Files.write(f.toPath(),"bad".getBytes(StandardCharsets.UTF_8));
            assertFalse(WowSystemGuestEnvironment.matchesSha256(f,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        } finally {f.delete();}
    }

    @Test public void unrelatedContainerIsNotModified() {
        EnvVars e=new EnvVars("TU_DEBUG=old");
        WowSystemGuestEnvironment.applyIfDiagnostic(null,e,null);
        assertEquals("old",e.get("TU_DEBUG"));
    }
}
