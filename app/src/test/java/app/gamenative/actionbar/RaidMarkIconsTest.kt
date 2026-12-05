package app.gamenative.actionbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RaidMarkIconsTest {
    @Test fun eachMarkPaintsDistinctPixels() {
        val size = 64
        fun render(mark: Int): Bitmap {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            RaidMarkIcons.draw(Canvas(bmp), mark, size / 2f, size / 2f, size * 0.8f)
            return bmp
        }
        val images = (1..RadialMenu.MAX_RAID_MARK).map { render(it) }
        for (i in images.indices) for (j in i + 1 until images.size) {
            assertFalse("marks ${i + 1} and ${j + 1} should differ", images[i].sameAs(images[j]))
        }
        assertTrue(Color.alpha(images[0].getPixel(size / 2, size / 2)) > 0)
    }
}
