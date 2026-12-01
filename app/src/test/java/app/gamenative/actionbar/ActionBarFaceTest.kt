package app.gamenative.actionbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionBarFaceTest {
    @Test fun hammerOfJusticeResolvesFromPackagedTexturesOffline() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val (name, tile) = ActionTextures.resolve(context, 135963)
        assertEquals("spell_holy_sealofmight", name)
        assertNotNull(tile)
        assertNotNull(app.gamenative.input.WowButtonIcons.bitmap(context, tile!!))
    }

    @Test fun cooldownRevealsClockwiseKeepsSecondsCenteredAndClearsOnReady() {
        fun face(seconds: Float, fraction: Float): Bitmap {
            val b = Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.GREEN)
            ActionBarFace.drawCooldown(Canvas(b), RectF(0f,0f,100f,100f), SlotReading(1,1,seconds,fraction),255)
            return b
        }
        val start = face(10f,1f); val half = face(5f,.5f); val ready = face(0f,0f)
        assertTrue(Color.green(start.getPixel(90,25)) < 120)
        assertEquals(Color.GREEN, half.getPixel(90,25)); assertTrue(Color.green(half.getPixel(10,25)) < 120)
        assertTrue((30..70).any { y -> (35..65).any { x -> Color.red(half.getPixel(x,y)) > 230 } })
        assertEquals(Color.GREEN,ready.getPixel(50,50)); assertEquals(Color.GREEN,ready.getPixel(10,25))
    }
}
