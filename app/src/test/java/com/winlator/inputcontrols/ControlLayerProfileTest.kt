package com.winlator.inputcontrols

import android.content.Context
import com.winlator.widget.InputControlsView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ControlLayerProfileTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun aSavedStickKeepsIndependentAxisValues() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)
        val profile = ControlsProfile(context, 8).apply { name = "Camera" }
        profile.addElement(ControlElement(view).apply {
            type = ControlElement.Type.STICK
            setStickSensitivity(1.5f, .4f)
        })
        profile.save()
        val loaded = ControlsProfile(context, 8).apply { loadElements(view) }.elements.single()
        assertEquals(1.5f, loaded.stickSensitivityX, .001f)
        assertEquals(.4f, loaded.stickSensitivityY, .001f)
    }

    @Test
    fun saveAsIncludesDraftChangesAndLeavesOriginalIntact() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val original = ControlsProfile(context, 11).apply { name = "Paladin"; save() }
        val originalFile = ControlsProfile.getProfileFile(context, 11)
        val before = originalFile.readText()
        val draft = original.newEditorDraft().apply { cursorSpeed = 2f; save() }
        assertEquals(before, originalFile.readText())
        val manager = InputControlsManager(context)
        org.robolectric.util.ReflectionHelpers.setField(manager, "profiles", arrayListOf(original))
        org.robolectric.util.ReflectionHelpers.setField(manager, "profilesLoaded", true)
        org.robolectric.util.ReflectionHelpers.setField(manager, "maxProfileId", 11)
        val copy = requireNotNull(manager.saveLayoutAs(draft, "  Tank  "))
        assertEquals("Tank", copy.name)
        assertEquals(2.0, JSONObject(ControlsProfile.getProfileFile(context, copy.id).readText()).getDouble("cursorSpeed"), 0.0)
        assertEquals(before, originalFile.readText())
        org.junit.Assert.assertNull(manager.saveLayoutAs(draft, "tank"))
    }

    @Test
    fun importedMenusWithoutUniqueIdsStayIndependentlyAddressable() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val file = ControlsProfile.getProfileFile(context, 2)
        file.writeText("""{"elements":[],"radialMenus":[{"name":"One"},{"name":"Two"},{"name":"Three","id":"menu-1"}]}""")
        val profile = ControlsProfile(context, 2)
        val ids = profile.radialMenus.map { it.id }
        assertEquals(3, ids.toSet().size)
        assertEquals("One", profile.getRadialMenu("default").name)
        assertEquals("Two", profile.getRadialMenu(ids[1]).name)
        assertEquals("Three", profile.getRadialMenu("menu-1").name)
        assertEquals(ids, profile.loadRadialMenus().map { it.id })
        profile.save()
        assertEquals(ids, ControlsProfile(context, 2).radialMenus.map { it.id })
    }

    @Test
    fun oldSharedControlsAndNewLayerAssignmentsSurviveSavingAndLoading() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)
        val source = ControlsProfile(context, 1).apply { name = "Layers" }
        source.addElement(ControlElement(view))
        source.addElement(ControlElement(view).apply { controlLayer = ControlLayer.A })
        source.addElement(ControlElement(view).apply {
            type = ControlElement.Type.MODE_SHIFT
            modeShiftTarget = ControlLayer.B
        })
        source.save()
        val file = ControlsProfile.getProfileFile(context, 1)
        val data = JSONObject(file.readText())
        // The first control uses the old format and has no layer metadata.
        data.getJSONArray("elements").getJSONObject(0).remove("controlLayer")
        file.writeText(data.toString())

        val restored = ControlsProfile(context, 1)
        restored.loadElements(view)
        assertEquals(listOf(ControlLayer.SHARED, ControlLayer.A, ControlLayer.SHARED), restored.elements.map { it.controlLayer })
        assertEquals(ControlElement.Type.MODE_SHIFT, restored.elements[2].type)
        assertEquals(ControlLayer.B, restored.elements[2].modeShiftTarget)
    }
}
