package app.gamenative.ui.screen.wow

import org.junit.Assert.*
import org.junit.Test

class GuestSmokeResultTest {
    private val pass = """
        schema=1
        scope=guest-d3d11
        candidate_d3d11=PASS
        candidate_dxgi=PASS
        feature_level=0xb000
        clear_readback=PASS
        shader_compile=PASS
        sample_rgba8=PASS
        sample_bc1=PASS
        sample_bc2=PASS
        sample_bc3=PASS
        status=PASS
    """.trimIndent()

    @Test fun completeEvidenceOnly() {
        assertTrue(GuestSmokeResult.classify(pass).startsWith("Guest D3D11"))
        assertTrue(GuestSmokeResult.classify(pass.replace("candidate_dxgi=PASS","candidate_dxgi=FAIL")).startsWith("PARTIAL"))
        assertTrue(GuestSmokeResult.classify(pass.replace("sample_bc2=PASS","sample_bc2=SKIP_FORMAT")).startsWith("PARTIAL"))
        assertTrue(GuestSmokeResult.classify(pass.substringBefore("status=PASS")).startsWith("FAIL"))
        assertEquals("INVALID",GuestSmokeResult.classify(pass+"\nstatus=PASS"))
        assertEquals("INVALID",GuestSmokeResult.classify(pass.replace("scope=guest-d3d11","scope=android-system")))
    }
}
