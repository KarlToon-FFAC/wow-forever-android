package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadialMenuOverlayIconTest {
    @Test
    fun allMenuStylesRenderTheSelectedIconAndRestoreTextWhenCleared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = RadialMenuOverlayView(context)
        val size = (overlay.radiusPx * 3).toInt()
        overlay.layout(0, 0, size, size)
        val grid = GridMenuLayout.create(2, context.resources.displayMetrics.density, size.toFloat(), size.toFloat())
        val menu = RadialMenu()
        val slot = RadialMenu.Slot("Stun", Binding.KEY_1)
        menu.addSlot(slot)
        menu.addSlot(RadialMenu.Slot("Map", Binding.KEY_M))

        fun render(iconKey: String): Bitmap {
            slot.wowIconKey = iconKey
            overlay.show(menu, size / 2f, size / 2f, grid)
            val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            overlay.draw(Canvas(result))
            overlay.hide()
            return result
        }

        for (style in RadialMenu.Style.values()) {
            menu.style = style
            val text = render("")
            val iconOnly = render("spell_holy_sealofmight")
            assertFalse(style.name, text.sameAs(iconOnly))
            menu.showIconLabels = true
            assertFalse(style.name, iconOnly.sameAs(render("spell_holy_sealofmight")))
            menu.showIconLabels = false
            assertTrue(style.name, text.sameAs(render("missing_icon")))
            assertTrue(style.name, text.sameAs(render("")))
        }
    }
}
