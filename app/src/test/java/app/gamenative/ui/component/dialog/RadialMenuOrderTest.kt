package app.gamenative.ui.component.dialog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadialMenuOrderTest {
    @Test fun actionRangeIncludesBothEndsAndPersistsForAllMenuStyles() {
        assertEquals(1..12, actionBarRange(1, 1, 12))
        assertEquals(96..96, actionBarRange(8, 12, 12))
        assertEquals(97..106, actionBarRange(9, 1, 10))
        for (style in RadialMenu.Style.values()) {
            val menu = RadialMenu().apply { this.style = style }
            actionBarRange(3, 4, 8).forEach { menu.addSlot(RadialSlotDraft(null).copy(actionSlot = it).toSlot()) }
            val saved = RadialMenu.fromJSONObject(menu.toJSONObject())
            assertEquals((28..32).toList(), saved.selectionSlots.map { it.actionBarSlot })
        }
    }

    @Test fun enemyPresetFillsNumbersInWheelOrderAndClearsOtherBindings() {
        val drafts = MutableList(RadialMenu.MAX_SLOTS) { RadialSlotDraft("x", BindingCombo.of(Binding.KEY_1), "", actionSlot = 5) }
        fillEnemySlots(drafts, 6)
        assertEquals((1..6).toList() + List(6) { 0 }, drafts.map { it.enemyIndex })
        assertTrue(drafts.all { it.actionSlot == 0 && it.binding.isEmpty && it.label.isEmpty() })
        val menu = RadialMenu().apply { drafts.take(6).forEach { addSlot(it.toSlot()) } }
        val saved = RadialMenu.fromJSONObject(menu.toJSONObject())
        assertEquals((1..6).toList(), saved.selectionSlots.map { it.enemyIndex })
        assertEquals(3, RadialSlotDraft(saved.slots[2]).enemyIndex)
    }

    @Test fun partyPresetFillsPlayerAndFourMembersAndClearsOtherBindings() {
        val drafts = MutableList(RadialMenu.MAX_SLOTS) { RadialSlotDraft("x", BindingCombo.of(Binding.KEY_1), "", actionSlot = 5, enemyIndex = 2) }
        fillPartySlots(drafts)
        assertEquals((1..5).toList() + List(7) { 0 }, drafts.map { it.partyIndex })
        assertTrue(drafts.all { it.actionSlot == 0 && it.enemyIndex == 0 && it.binding.isEmpty && it.label.isEmpty() })
        val menu = RadialMenu().apply { drafts.take(5).forEach { addSlot(it.toSlot()) } }
        val saved = RadialMenu.fromJSONObject(menu.toJSONObject())
        assertEquals((1..5).toList(), saved.selectionSlots.map { it.partyIndex })
        assertEquals(4, RadialSlotDraft(saved.slots[3]).partyIndex)
    }

    @Test fun reorderingMenusAndSlotsPreservesBindingsEmptySlotsAndDefaultOnReopen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = ControlsProfile(context, 1725).apply { name = "Order test" }
        val originalDefault = RadialMenu.createDefault()
        val spells = RadialMenu().apply { id = "spells"; style = RadialMenu.Style.GRID }
        val slots = mutableListOf(
            RadialSlotDraft("感知", BindingCombo.of(Binding.KEY_1), "forever.20600"),
            RadialSlotDraft(null),
            RadialSlotDraft("跳跃", BindingCombo.of(Binding.KEY_SPACE), ""),
        )
        slots.moveRadialItem(2, 0)
        slots.forEach { spells.addSlot(it.toSlot()) }
        val menus = mutableListOf(originalDefault, spells)
        menus.moveRadialItem(1, 0)
        profile.setRadialMenus(menus, originalDefault.id)
        assertTrue(profile.commitLayout())
        val reopened = ControlsProfile(context, 1725)
        assertEquals(listOf("spells", originalDefault.id), reopened.radialMenus.map { it.id })
        assertEquals(originalDefault.id, reopened.defaultRadialMenu.id)
        assertSame(reopened.defaultRadialMenu, reopened.getRadialMenu(RadialMenu.DEFAULT_ID))
        val loaded = reopened.getRadialMenu("spells").slots
        assertEquals(listOf("跳跃", "感知", ""), loaded.map { it.label })
        assertEquals(listOf(Binding.KEY_SPACE, Binding.KEY_1, Binding.NONE), loaded.map { it.binding })
        assertEquals("forever.20600", loaded[1].wowIconKey)
    }
}
