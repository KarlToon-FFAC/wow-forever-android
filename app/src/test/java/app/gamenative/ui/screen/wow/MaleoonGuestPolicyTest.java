package app.gamenative.ui.screen.wow;

import com.winlator.core.envvars.EnvVars;
import org.junit.Test;
import static org.junit.Assert.*;

public class MaleoonGuestPolicyTest {
    @Test public void versionsAndSeparatePackage() {
        int raw=(1<<22)|(2<<12)|231;
        assertEquals("1.2.231",WowSystemGuestEnvironment.safeVersionForProfile(raw,true));
        try { WowSystemGuestEnvironment.safeVersionForProfile(raw,false); fail("Mali should reject 1.2"); }
        catch(IllegalStateException expected) {}
        assertTrue(WowSystemGuestEnvironment.isDiagnosticPackage("app.wowforever.portrait.gpudiag.maleoon"));
        assertFalse(WowSystemGuestEnvironment.isDiagnosticPackage("app.wowforever.portrait"));
        EnvVars e=new EnvVars("WRAPPER_NO_PATCH_OPCONSTCOMP=1 TU_DEBUG=old");
        WowSystemGuestEnvironment.sanitizeForProfile(e,raw,"/icd.json",true);
        assertEquals("1.2.231",e.get("WRAPPER_VK_VERSION"));
        assertFalse(e.has("WRAPPER_NO_PATCH_OPCONSTCOMP"));
        assertFalse(e.has("TU_DEBUG"));
    }
}
