package com.winlator.widget

import android.content.Context
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.ExternalController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class InputControlsViewLayerRoutingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val autorunKeys = mutableListOf<Boolean>()
    private val view = object : InputControlsView(context) {
        override fun handleInputEvent(binding: Binding, down: Boolean) {
            if (binding == Binding.KEY_NUM_LOCK) autorunKeys += down else super.handleInputEvent(binding, down)
        }
        override fun getSnappingSize() = 10
        override fun isShown() = true
        override fun hasWindowFocus() = true
    }.apply { touchpadView = mockk(relaxed = true) }
    private val profile = ControlsProfile(context, 1)
    private val fingers = mutableListOf<Pair<Int, Float>>()
    private var eventTime = 1L

    @Test
    fun batchEditsOnlySelectedButtonsAndRestoresThemFromDisk() {
        view.layout(0, 0, 1000, 800)
        val one = element(120, ControlLayer.BASE)
        val two = element(340, ControlLayer.BASE)
        val other = element(550, ControlLayer.BASE)
        profile.name = "Layout"
        view.setProfile(profile)
        view.setEditMode(true)
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1000, 800, android.graphics.Bitmap.Config.ARGB_8888)))
        view.setMultiSelecting(true)
        listOf(120f, 340f, 550f, 550f).forEach { down(0, it); up(0) }
        assertEquals(listOf(one, two), view.selectedButtons)
        assertTrue(view.applyButtonAppearance(1.2f, .8f, ControlElement.Shape.SQUARE))
        assertTrue(view.applyButtonProperties(null, null, null, true))
        assertTrue(view.applyButtonAppearance(null, .75f, null))
        assertFalse(other.isActivateOnRelease)
        assertEquals(ControlElement.Shape.CIRCLE, other.shape)
        view.setMultiSelecting(false)
        profile.loadElements(view)
        assertEquals(3, profile.elements.size)
        for (button in profile.elements.take(2)) {
            assertTrue(button.isActivateOnRelease)
            assertEquals(1.2f, button.scale, .0001f)
            assertEquals(.75f, button.buttonOpacity, .0001f)
            assertEquals(ControlElement.Shape.SQUARE, button.shape)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun duplicateControlKeepsItsLayerBindingsAndAppearanceAfterSaving() {
        val one = element(180, ControlLayer.B).apply {
            text = "感知"
            wowIconKey = "forever.20600"
            showIconLabel = true
            buttonOpacity = .6f
            setScale(1.4f)
            setShape(ControlElement.Shape.SQUARE)
            radialMenuId = "spells"
            setBindingAt(0, Binding.OPEN_RADIAL_MENU)
        }
        view.layout(0, 0, 800, 600)
        profile.name = "Copy test"
        view.setProfile(profile)
        view.setEditMode(true)
        view.editorLayer = ControlLayer.B
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(800, 600, android.graphics.Bitmap.Config.ARGB_8888)))
        assertFalse(view.duplicateSelectedElement())
        down(0, 180f)
        up(0)
        assertTrue(view.duplicateSelectedElement())
        val copy = view.selectedElement
        assertTrue(copy !== one)
        assertFalse(android.graphics.Rect.intersects(one.boundingBox, copy.boundingBox))
        assertEquals(one.wowIconKey, copy.wowIconKey)
        assertEquals(one.controlLayer, copy.controlLayer)
        assertEquals(one.radialMenuId, copy.radialMenuId)
        assertEquals(one.shape, copy.shape)
        assertEquals(one.buttonOpacity, copy.buttonOpacity, .0001f)
        assertEquals(one.scale, copy.scale, .0001f)
        assertTrue(copy.showIconLabel)
        copy.text = "副本"
        copy.setBindingAt(0, Binding.KEY_SPACE)
        assertEquals(Binding.OPEN_RADIAL_MENU, one.getBindingAt(0))
        profile.save()
        profile.loadElements(view)
        assertEquals(listOf("感知", "副本"), profile.elements.map { it.text })
        assertEquals(listOf(Binding.OPEN_RADIAL_MENU, Binding.KEY_SPACE), profile.elements.map { it.getBindingAt(0) })
    }

    @Test
    fun smallVerticalOffsetIsSuppressedDuringHorizontalStickMovement() {
        val stick = element(150, ControlLayer.BASE, ControlElement.Type.STICK)
        listOf(Binding.GAMEPAD_RIGHT_THUMB_UP, Binding.GAMEPAD_RIGHT_THUMB_RIGHT, Binding.GAMEPAD_RIGHT_THUMB_DOWN, Binding.GAMEPAD_RIGHT_THUMB_LEFT)
            .forEachIndexed(stick::setBindingAt)
        stick.setStickDeadzones(.05f, .30f)
        view.setProfile(profile)
        stick.handleTouchDown(0, 180f, 110f)
        assertTrue(profile.gamepadState.thumbRX > 0f)
        assertEquals(0f, profile.gamepadState.thumbRY, 0f)
        stick.handleTouchMove(0, 180f, 135f)
        assertTrue(kotlin.math.abs(profile.gamepadState.thumbRY) > 0f)
        stick.handleTouchMove(0, 180f, 105f)
        assertEquals(0f, profile.gamepadState.thumbRY, 0f)
    }

    @Test
    fun controlGridIsReadyOnFirstLayoutBeforeAnyDraw() {
        val controls = InputControlsView(context)
        controls.layout(0, 0, 1116, 1364)
        assertEquals(11, controls.snappingSize)
        assertEquals(1111, controls.maxWidth)
        assertEquals(1364, controls.maxHeight)
    }

    private fun element(x: Int, layer: ControlLayer, type: ControlElement.Type = ControlElement.Type.BUTTON) =
        ControlElement(view).apply {
            setType(type)
            setX(x)
            setY(100)
            controlLayer = layer
            profile.addElement(this)
        }

    private fun down(id: Int, x: Float) {
        fingers.add(id to x)
        event(if (fingers.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, fingers.lastIndex)
    }

    private fun up(id: Int) {
        val index = fingers.indexOfFirst { it.first == id }
        event(if (fingers.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP, index)
        fingers.removeAt(index)
    }

    private fun event(action: Int, index: Int) {
        val properties = fingers.map { (id, _) ->
            MotionEvent.PointerProperties().apply {
                this.id = id
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }.toTypedArray()
        val coords = fingers.map { (_, x) ->
            MotionEvent.PointerCoords().apply {
                this.x = x
                y = 100f
            }
        }.toTypedArray()
        val event = MotionEvent.obtain(
            1L, ++eventTime, action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), fingers.size,
            properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun releasingModeWhileSkillIsHeldReleasesOnlyThatSkillAndPreservesStick() {
        val stick = element(100, ControlLayer.SHARED, ControlElement.Type.STICK)
        element(250, ControlLayer.SHARED, ControlElement.Type.MODE_SHIFT)
        element(400, ControlLayer.BASE).setBindingAt(0, Binding.GAMEPAD_BUTTON_A)
        element(400, ControlLayer.A).setBindingAt(0, Binding.GAMEPAD_BUTTON_B)
        view.setProfile(profile)

        down(0, 145f)
        val move = profile.gamepadState.thumbLX
        assertTrue(move > 0f)
        down(1, 400f)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        down(2, 250f)
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        up(1)
        down(1, 400f)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        up(2)
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        assertEquals(0, stick.currentPointerId)
        assertEquals(move, profile.gamepadState.thumbLX, 0f)
        up(1)
        up(0)
        assertEquals(0f, profile.gamepadState.thumbLX, 0f)
    }

    @Test
    fun modifierAndBackgroundFingersHaveIndependentGestureStreams() {
        element(250, ControlLayer.SHARED, ControlElement.Type.MODE_SHIFT)
        view.setProfile(profile)
        data class Sample(val action: Int, val ids: List<Int>, val xs: List<Float>, val downTime: Long)
        val samples = mutableListOf<Sample>()
        val touchpad = view.touchpadView
        every { touchpad.isTouchscreenMode } returns true
        every { touchpad.onTouchEvent(any()) } answers {
            val e = firstArg<MotionEvent>()
            val indices = 0 until e.pointerCount
            samples += Sample(e.action, indices.map { e.getPointerId(it) }, indices.map { e.getX(it) }, e.downTime)
            true
        }

        down(4, 250f)
        down(7, 600f)
        val firstBackgroundDown = eventTime
        event(MotionEvent.ACTION_MOVE, 0)
        down(12, 700f)
        event(MotionEvent.ACTION_MOVE, 0)
        up(7)
        up(4)
        event(MotionEvent.ACTION_MOVE, 0)
        up(12)

        val begin = MotionEvent.ACTION_DOWN
        val move = MotionEvent.ACTION_MOVE
        val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(listOf(
            Sample(begin, listOf(0), listOf(600f), firstBackgroundDown),
            Sample(move, listOf(0), listOf(600f), firstBackgroundDown),
            Sample(secondDown, listOf(0, 1), listOf(600f, 700f), firstBackgroundDown),
            Sample(move, listOf(0, 1), listOf(600f, 700f), firstBackgroundDown),
            Sample(MotionEvent.ACTION_POINTER_UP, listOf(0, 1), listOf(600f, 700f), firstBackgroundDown),
            Sample(move, listOf(1), listOf(700f), firstBackgroundDown),
            Sample(MotionEvent.ACTION_UP, listOf(1), listOf(700f), firstBackgroundDown),
        ), samples)
    }

    @Test
    fun hardwareSwitchCanBeDisabledWithoutBreakingVirtualModeOrClaimingNewVolumePresses() {
        element(250, ControlLayer.SHARED, ControlElement.Type.MODE_SHIFT)
        element(400, ControlLayer.A).setBindingAt(0, Binding.GAMEPAD_BUTTON_A)
        element(400, ControlLayer.B).setBindingAt(0, Binding.GAMEPAD_BUTTON_B)
        view.setProfile(profile)

        fun volume(action: Int, downTime: Long, repeat: Int = 0, gameplay: Boolean = true) =
            view.handleVolumeModeShift(KeyEvent(downTime, downTime + repeat, action, KeyEvent.KEYCODE_VOLUME_DOWN, repeat), gameplay)

        assertFalse(volume(KeyEvent.ACTION_DOWN, 1))
        assertFalse(volume(KeyEvent.ACTION_UP, 1))
        view.setVolumeModeShiftEnabled(true)
        down(0, 250f)
        assertTrue(volume(KeyEvent.ACTION_DOWN, 2))
        down(1, 400f)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        view.setVolumeModeShiftEnabled(false)
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        assertTrue(volume(KeyEvent.ACTION_DOWN, 2, repeat = 1, gameplay = false))
        assertTrue(volume(KeyEvent.ACTION_UP, 2, gameplay = false))
        up(1)
        down(1, 400f)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        assertFalse(volume(KeyEvent.ACTION_DOWN, 3))
        assertFalse(volume(KeyEvent.ACTION_UP, 3))
        up(1)
        up(0)
    }

    @Test
    fun wheelReceivesFingerPositionsOverItsButtonWithoutRepeatingAutorun() {
        element(400, ControlLayer.BASE).apply {
            radialMenuId = "spells"
            setBindingAt(0, Binding.OPEN_RADIAL_MENU)
        }
        val listener = mockk<InputControlsView.RadialMenuListener>(relaxed = true)
        every { listener.onRadialMenuTouchStart(any(), any(), any(), "spells", any()) } returns true
        view.layout(0, 0, 1000, 800)
        view.setProfile(profile)
        view.setRadialMenuListener(listener)
        view.setShooterModeConfig(app.gamenative.data.ShooterModeConfig(leftTapBinding = "KEY_NUM_LOCK", showRuntimeToggle = false))
        view.setContainerShooterMode(true)
        down(0, 90f)
        up(0)
        assertEquals(listOf(true, false), autorunKeys)
        down(0, 400f)
        fingers[0] = 0 to 416f
        event(MotionEvent.ACTION_MOVE, 0)
        verify { listener.onRadialMenuTouchMove(0, 416f, 100f) }
        fingers[0] = 0 to 404f
        up(0)
        verify { listener.onRadialMenuTouchMove(0, 404f, 100f) }
        assertEquals(listOf(true, false), autorunKeys)
        verify(exactly = 1) { listener.onRadialMenuTouchEnd(0, true) }
    }

    @Test
    fun hidingOpenWheelCancelsItsOwnerEvenWhenAnotherButtonOverlaps() {
        element(250, ControlLayer.SHARED, ControlElement.Type.MODE_SHIFT)
        element(400, ControlLayer.A).setBindingAt(0, Binding.GAMEPAD_BUTTON_B)
        element(400, ControlLayer.A).apply {
            radialMenuId = "spells"
            setBindingAt(0, Binding.OPEN_RADIAL_MENU)
        }
        val listener = mockk<InputControlsView.RadialMenuListener>(relaxed = true)
        every { listener.onRadialMenuTouchStart(1, any(), any(), "spells", any()) } returns true
        view.setRadialMenuListener(listener)
        view.setProfile(profile)

        down(0, 250f)
        down(1, 400f)
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_B.toInt()))
        up(0)
        up(1)
        verify(exactly = 1) { listener.onRadialMenuTouchEnd(1, false) }
        verify(exactly = 0) { listener.onRadialMenuTouchEnd(any(), true) }
    }

    @Test
    fun multiLayerButtonPreservesHoldAcrossItsAssignedLayersAndBatchEditsLayers() {
        val multi = element(200, ControlLayer.BASE).apply {
            setControlLayers(setOf(ControlLayer.BASE, ControlLayer.A))
            setBindingAt(0, Binding.GAMEPAD_BUTTON_A)
        }
        val other = element(400, ControlLayer.BASE).apply {
            setBindingAt(0, Binding.GAMEPAD_BUTTON_B)
        }
        val mode = element(600, ControlLayer.SHARED, ControlElement.Type.MODE_SHIFT)
        view.layout(0, 0, 1000, 800)
        profile.name = "MultiBatch"
        view.setProfile(profile)

        // Held button assigned to BASE+A stays pressed when switching BASE -> A, releases when switching to B.
        down(0, 200f)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        view.selectControlLayer(ControlLayer.A)
        assertTrue(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        view.selectControlLayer(ControlLayer.B)
        assertFalse(profile.gamepadState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
        up(0)
        view.selectControlLayer(ControlLayer.BASE)

        // Batch edit layers in multi-select mode (MODE_SHIFT stays SHARED; empty layer set rejected).
        view.setEditMode(true)
        view.editorLayer = ControlLayer.BASE
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1000, 800, android.graphics.Bitmap.Config.ARGB_8888)))
        view.setMultiSelecting(true)
        listOf(200f, 400f, 600f).forEach { down(0, it); up(0) }
        assertEquals(listOf(multi, other, mode), view.selectedButtons)

        assertFalse(view.applyButtonProperties(null, null, null, null, null, null, null, emptySet()))
        assertTrue(view.applyButtonProperties(null, null, null, null, null, null, null, setOf(ControlLayer.BASE, ControlLayer.C)))
        assertEquals(setOf(ControlLayer.BASE, ControlLayer.C), multi.controlLayers)
        assertEquals(setOf(ControlLayer.BASE, ControlLayer.C), other.controlLayers)
        assertEquals(setOf(ControlLayer.SHARED), mode.controlLayers)
        assertEquals(listOf(multi, other, mode), view.selectedButtons)

        // Moving controls off the previewed BASE layer to A+D prunes them from selectedButtons and persists to disk.
        assertTrue(view.applyButtonProperties(null, null, null, null, null, null, null, setOf(ControlLayer.A, ControlLayer.D)))
        assertEquals(listOf(mode), view.selectedButtons)

        view.setMultiSelecting(false)
        profile.loadElements(view)
        assertEquals(setOf(ControlLayer.A, ControlLayer.D), profile.elements[0].controlLayers)
        assertEquals(setOf(ControlLayer.A, ControlLayer.D), profile.elements[1].controlLayers)
        assertEquals(setOf(ControlLayer.SHARED), profile.elements[2].controlLayers)
    }
}
