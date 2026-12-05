package app.gamenative.ui.component.dialog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadialMenuSlotBindLabelsTest {
    @Test fun slotBindLabelsUseBoardNotEditionAndStayReadable() {
        assertEquals("绑定游戏动作条", SLOT_BIND_ACTION)
        assertEquals("绑定敌方姓名板", SLOT_BIND_ENEMY)
        assertEquals("绑定队友", SLOT_BIND_PARTY)
        // 板 (nameplate), not 版 (edition) — the clipped editor copy Chelsea reported.
        assertFalse(SLOT_BIND_ENEMY.contains("姓名版"))
        assertTrue(SLOT_BIND_ENEMY.contains("姓名板"))
    }
}
