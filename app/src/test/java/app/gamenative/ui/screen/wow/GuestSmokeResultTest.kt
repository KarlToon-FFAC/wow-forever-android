package app.gamenative.ui.screen.wow

import org.junit.Assert.*
import org.junit.Test

class GuestSmokeResultTest {
    private val id = "12345678-1234-1234-1234-123456789abc"
    private val exit = "$id:0"
    private fun classify(raw: String) = GuestSmokeResult.classify(raw,id,exit)
    private val pass = """
        schema=1
        scope=guest-d3d11
        run_id=$id
        candidate_d3d11=PASS
        candidate_dxgi=PASS
        feature_level=0xb000
        adapter_name=Mali-G615
        adapter_vendor_id=5045
        adapter_device_id=1
        adapter_flags=0
        adapter_hardware=PASS
        clear_readback=PASS
        shader_compile=PASS
        sample_rgba8=PASS
        sample_bc1=PASS
        sample_bc2=PASS
        sample_bc3=PASS
        status=PASS
    """.trimIndent()

    @Test fun runAndExitMustMatch() {
        assertTrue(GuestSmokeResult.classify(pass,id,null).startsWith("未完成"))
        assertTrue(GuestSmokeResult.classify(pass,id,"$id:137").startsWith("FAIL"))
        assertTrue(GuestSmokeResult.classify(pass,id,"other:0").startsWith("INVALID"))
        assertTrue(classify(pass.replace("run_id=$id","run_id=old")).startsWith("INVALID"))
        assertTrue(classify("").startsWith("FAIL"))
    }

    @Test fun completeEvidenceOnly() {
        assertTrue(classify(pass).startsWith("Guest D3D11"))
        assertTrue(classify(pass.replace("adapter_flags=0","adapter_flags=2")).startsWith("FAIL"))
        assertTrue(classify(pass.replace("adapter_hardware=PASS","adapter_hardware=FAIL")).startsWith("FAIL"))
        assertTrue(classify(pass.replace("adapter_name=Mali-G615","adapter_name=")).startsWith("PARTIAL"))
        assertTrue(classify(pass.replace("candidate_dxgi=PASS","candidate_dxgi=FAIL")).startsWith("PARTIAL"))
        assertTrue(classify(pass.replace("sample_bc2=PASS","sample_bc2=SKIP_FORMAT")).startsWith("PARTIAL"))
        assertTrue(classify(pass.substringBefore("status=PASS")).startsWith("FAIL"))
        assertEquals("INVALID",classify(pass+"\nstatus=PASS"))
        assertEquals("INVALID",classify(pass.replace("scope=guest-d3d11","scope=android-system")))
    }
}
