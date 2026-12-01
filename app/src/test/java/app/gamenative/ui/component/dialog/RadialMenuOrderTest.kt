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
