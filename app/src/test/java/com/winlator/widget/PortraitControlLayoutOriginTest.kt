package com.winlator.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.ControlElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortraitControlLayoutOriginTest {
    private val view = InputControlsView(ApplicationProvider.getApplicationContext<Context>()).apply {
        layout(0, 0, 1080, 2000)
        setLayoutOriginFraction(0.45f)
    }

    @Test fun savedDockCoordinatesStayInTheLowerPaneAndTheGamePaneUsesNegativeY() {
        val origin = view.layoutOriginY
        val dock = view.layoutHeight
        assertEquals((2000 * 0.45f).toInt(), origin)
        assertEquals(view.maxHeight - origin, dock)
        assertEquals(origin, view.fromLayoutY(0.0))
        assertEquals(origin + dock, view.fromLayoutY(1.0))
        assertEquals(0f, view.toLayoutY(origin), 0.0001f)
        assertEquals(1f, view.toLayoutY(origin + dock), 0.0001f)

        val onGame = view.fromLayoutY(-0.2)
        assertTrue("upper-half Y $onGame should sit above the dock at $origin", onGame < origin)
        assertEquals(-0.2f, view.toLayoutY(onGame), 0.001f)

        val element = ControlElement(view).apply {
            setX(view.maxWidth / 2)
            setY(onGame)
        }
        assertTrue(element.toJSONObject().getDouble("y") < 0.0)
        element.setY(view.fromLayoutY(0.5))
        assertEquals(0.5, element.toJSONObject().getDouble("y"), 0.001)
    }

    @Test fun landscapeFractionZeroKeepsTheFullViewAsTheLayout() {
        val landscape = InputControlsView(ApplicationProvider.getApplicationContext<Context>()).apply {
            layout(0, 0, 2000, 1080)
        }
        assertEquals(0, landscape.layoutOriginY)
        assertEquals(landscape.maxHeight, landscape.layoutHeight)
        assertEquals(0f, landscape.toLayoutY(0), 0.0001f)
        assertEquals(540, landscape.fromLayoutY(0.5))
    }
}
