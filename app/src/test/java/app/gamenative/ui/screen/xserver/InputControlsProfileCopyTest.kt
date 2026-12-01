package app.gamenative.ui.screen.xserver

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import com.winlator.widget.InputControlsView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class InputControlsProfileCopyTest {
    @Test
    fun copyingTheActiveLayoutOntoItselfKeepsItsContents() {
        val current = mock<ControlsProfile>()
        val view = mock<InputControlsView>()
        copyInputControlsProfileElements(current, current, view)
        org.mockito.Mockito.verifyNoInteractions(view)
        verify(current, org.mockito.kotlin.never()).loadElements(view)
    }

    @Test
    fun copyReplacesProfileContentsAndNotifiesView() {
        val source = mock<ControlsProfile>()
        val target = mock<ControlsProfile>()
        val view = mock<InputControlsView>()
        val sourceElement = ControlElement(view).apply {
            setType(ControlElement.Type.BUTTON)
            setX(24)
            setY(48)
            controlLayer = ControlLayer.B
            text = "Utility"
            wowIconKey = "spell_holy_sealofmight"
            radialMenuId = "utility"
            setBindingAt(0, Binding.OPEN_RADIAL_MENU)
        }
        val oldTargetElement = ControlElement(view).apply {
            setType(ControlElement.Type.BUTTON)
            setBinding(Binding.KEY_E)
        }
        val sourceMenus = listOf(RadialMenu.createDefault(), RadialMenu().apply {
            id = "utility"
            style = RadialMenu.Style.DIRECTIONAL
            addSlot(RadialMenu.Slot("Mount", Binding.KEY_7))
        })
        `when`(source.elements).thenReturn(arrayListOf(sourceElement))
        `when`(target.elements).thenReturn(arrayListOf(oldTargetElement))
        `when`(source.radialMenus).thenReturn(sourceMenus)
        `when`(source.defaultRadialMenu).thenReturn(sourceMenus.first())

        copyInputControlsProfileElements(source, target, view)

        verify(target).removeElement(oldTargetElement)
        val elementCaptor = argumentCaptor<ControlElement>()
        verify(target).addElement(elementCaptor.capture())
        val copiedElement = elementCaptor.firstValue
        assertNotSame(sourceElement, copiedElement)
        assertEquals(sourceElement.type, copiedElement.type)
        assertEquals(sourceElement.x, copiedElement.x)
        assertEquals(sourceElement.y, copiedElement.y)
        assertEquals(sourceElement.text, copiedElement.text)
        assertEquals(sourceElement.wowIconKey, copiedElement.wowIconKey)
        assertEquals(sourceElement.getBindingComboAt(0), copiedElement.getBindingComboAt(0))

        assertEquals(ControlLayer.B, copiedElement.controlLayer)
        assertEquals(sourceElement.radialMenuId, copiedElement.radialMenuId)
        val radialMenuCaptor = argumentCaptor<List<RadialMenu>>()
        verify(target).setRadialMenus(radialMenuCaptor.capture(), org.mockito.kotlin.eq(sourceMenus.first().id))
        val copiedMenus = radialMenuCaptor.firstValue
        assertEquals(sourceMenus.size, copiedMenus.size)
        for ((sourceMenu, copiedMenu) in sourceMenus.zip(copiedMenus)) {
            assertNotSame(sourceMenu, copiedMenu)
            assertEquals(sourceMenu.toJSONObject().toString(), copiedMenu.toJSONObject().toString())
        }
        verify(view).onControlsProfileContentChanged(true)
        verify(view).invalidate()
    }
}
