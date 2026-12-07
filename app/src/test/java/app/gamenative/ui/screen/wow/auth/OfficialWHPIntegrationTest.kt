package app.gamenative.ui.screen.wow.auth

import app.gamenative.ui.screen.wow.auth.whp.BattleNetAgentApi
import app.gamenative.ui.screen.wow.auth.whp.BattleNetProductDb
import app.gamenative.ui.screen.wow.auth.whp.WeHavePhonesLaunchPlan
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets

class OfficialWHPIntegrationTest {
    @Test fun registrationPaths() {
        assertTrue(OfficialWHPIntegration.matchesRoot("G:\\"))
        assertTrue(OfficialWHPIntegration.matchesRoot("g:/_forever_/"))
        assertFalse(OfficialWHPIntegration.matchesRoot("C:\\Games\\WoW"))
        assertFalse(OfficialWHPIntegration.matchesRoot("G:\\Other"))
        assertFalse(OfficialWHPIntegration.matchesRoot("G:\\_forever_\\.."))
        assertTrue(OfficialWHPIntegration.matchesNamedRoot("C:\\wow-official\\existing-game"))
        assertTrue(OfficialWHPIntegration.matchesNamedRoot("c:/wow-official/existing-game/_forever_/"))
        assertFalse(OfficialWHPIntegration.matchesNamedRoot("C:\\wow-official\\existing-game\\.."))
    }

    @Test fun upstreamRequestFramingAndOpenFlags() {
        val request = String(BattleNetAgentApi.httpRequest(
            "POST", "/register", 41385, "test-token", "{}"), StandardCharsets.UTF_8)
        assertTrue(request.startsWith("POST /register HTTP/1.1\r\n"))
        assertTrue(request.contains("Host: 127.0.0.1:41385\r\n"))
        assertTrue(request.contains("Authorization: test-token\r\n"))
        assertEquals("--game=wowf", WeHavePhonesLaunchPlan.openFlags("wowf"))
        val setup = WeHavePhonesLaunchPlan.installerBat("C:\\wow-official\\Battle.net-Setup-CN.exe", true, "--disable-gpu")
        assertTrue(setup.contains("ClientSideGraphics"))
        assertTrue(setup.contains("Battle.net-Setup-CN.exe\" --disable-gpu"))
    }

    @Test fun uiProfilesAreExplicitAndKeepGpuDisabled() {
        val old = OfficialBnetUiProfile.LEGACY
        val selected = OfficialBnetUiProfile.fromId(null)
        assertEquals(OfficialBnetUiProfile.JITLESS, selected)
        assertEquals(selected, OfficialBnetUiProfile.fromId("unknown"))
        assertTrue(old.flags.endsWith("--js-flags=--no-opt"))
        assertTrue(selected.flags.endsWith("--js-flags=--jitless"))
        assertFalse(OfficialBnetUiProfile.DEFAULT_JS.flags.contains("--js-flags"))
        for (p in OfficialBnetUiProfile.values()) {
            assertEquals(p, OfficialBnetUiProfile.fromId(p.id))
            assertTrue(p.flags.contains("--disable-gpu"))
            assertTrue(p.flags.contains("NetworkServiceInProcess2"))
            val setup = WeHavePhonesLaunchPlan.installerBat("C:\\wow-official\\Battle.net-Setup-CN.exe", true, p.flags)
            assertTrue(setup.contains(p.flags))
        }
        assertEquals(selected, selected.next().next().next())
    }

    @Test fun upstreamProductDatabaseParser() {
        fun field(id: Int, value: ByteArray): ByteArray {
            require(value.size < 128)
            return byteArrayOf(((id shl 3) or 2).toByte(), value.size.toByte()) + value
        }
        val settings = field(1, "G:\\".toByteArray()) + field(10, "cn".toByteArray())
        val record = field(1,"wowf".toByteArray()) + field(2,"wowf".toByteArray()) + field(3,settings)
        val installs = BattleNetProductDb.parse(field(1,record)).gameInstalls()
        assertEquals(1, installs.size)
        assertEquals("wowf", installs[0].productCode)
        assertTrue(OfficialWHPIntegration.matchesRoot(installs[0].installPath))
    }
}
