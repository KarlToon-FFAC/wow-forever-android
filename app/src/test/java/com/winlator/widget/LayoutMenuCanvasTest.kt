package com.winlator.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlsProfile
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LayoutMenuCanvasTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val view = InputControlsView(context).apply {
        layout(0, 0, 1000, 1000)
        setTouchpadView(mockk(relaxed = true))
    }
    private val profile = ControlsProfile(context, 7843).apply { name = "Canvas test" }
    private val canvas = Canvas(Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888))

    private fun tap(e: ControlElement) = tap(e.x.toFloat(), e.y.toFloat())
    private fun tap(x: Float, y: Float) {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 20, action, x, y, 0)
            try { view.onTouchEvent(event) } finally { event.recycle() }
        }
        view.draw(canvas)
    }

    @Test fun touchingTheSameVisibleOpenerClosesOnlyItsBranchAndNeverNeedsGameFocus() {
        view.setProfile(profile)
        view.setEditMode(true)
        assertTrue(view.addLayoutMenu())
        val first = view.selectedElement
        assertTrue(view.enterSelectedMenu())
        assertTrue(view.addLayoutMenu())
        val second = view.selectedElement
        assertTrue(view.enterSelectedMenu())
        assertFalse(view.addLayoutMenu())
        assertTrue(view.addElement())
        val leaf = view.selectedElement
        // A real toggle lets us observe an action without a running game.
        leaf.setToggleSwitch(true)
        leaf.setBinding(Binding.NONE)
        view.setEditMode(false)
        view.draw(canvas)
        tap(first)
        assertEquals(1, view.layoutMenuDepth)
        tap(second)
        assertEquals(2, view.layoutMenuDepth)
        tap(leaf)
        assertTrue(leaf.isSelected)
        assertEquals(2, view.layoutMenuDepth)
        tap(8f, 8f)
        assertEquals(2, view.layoutMenuDepth)
        tap(second)
        assertEquals(1, view.layoutMenuDepth)
        tap(second)
        assertEquals(2, view.layoutMenuDepth)
        tap(first)
        assertEquals(0, view.layoutMenuDepth)
        assertFalse(view.hasFocus())
    }

    @Test fun draggingInTheEditorExtendsOnlyTheVisibleRowsEdgeSpacing() {
        view.setProfile(profile)
        view.setEditMode(true)
        view.draw(canvas)
        fun button(x: Int): ControlElement {
            assertTrue(view.addElement())
            return view.selectedElement.apply {
                type = ControlElement.Type.BUTTON
                shape = ControlElement.Shape.CIRCLE
                setScale(1f)
                setX(x)
                setY(200)
            }
        }
        val first = button(110)
        val second = button(207)
        button(260).setControlLayer(com.winlator.inputcontrols.ControlLayer.B)
        val moving = button(400)
        for ((action, x) in listOf(MotionEvent.ACTION_DOWN to 400f, MotionEvent.ACTION_MOVE to 307f,
                MotionEvent.ACTION_UP to 307f)) {
            val event = MotionEvent.obtain(0, 20, action, x, 200f, 0)
            try { view.onTouchEvent(event) } finally { event.recycle() }
        }
        assertEquals(304, moving.x.toInt())
        assertEquals(second.boundingBox.left - first.boundingBox.right, moving.boundingBox.left - second.boundingBox.right)
    }

    @Test fun copyingDeletingAndReloadingAMenuKeepsIndependentChildrenAndSize() {
        view.setEditMode(true)
        view.setProfile(profile)
        assertTrue(view.addLayoutMenu())
        val first = view.selectedElement
        first.setMenuSize(60, 85)
        assertTrue(view.enterSelectedMenu())
        assertTrue(view.addElement())
        val leaf = view.selectedElement
        leaf.type = ControlElement.Type.NOTEBOOK_TOUCHPAD
        leaf.setTouchpadSensitivity(1.8f)
        view.leaveLayoutMenu()
        view.draw(canvas)
        tap(first)
        assertTrue(view.duplicateSelectedElement())
        val copy = view.selectedElement
        assertNotEquals(first.layoutMenuId, copy.layoutMenuId)
        assertEquals(1, profile.canvasElements(copy.layoutMenuId).size)
        assertEquals(60, copy.menuWidthPercent)
        profile.removeElement(first)
        profile.save()
        profile.loadElements(view)
        val copyOnDisk = profile.canvasElements("").single()
        val leafOnDisk = profile.canvasElements(copyOnDisk.layoutMenuId).single()
        assertEquals(85, copyOnDisk.menuHeightPercent)
        assertEquals(ControlElement.Type.NOTEBOOK_TOUCHPAD, leafOnDisk.type)
        assertEquals(1.8f, leafOnDisk.touchpadSensitivity, .001f)
        assertTrue(profile.canvasElements(first.layoutMenuId).isEmpty())
    }
}
