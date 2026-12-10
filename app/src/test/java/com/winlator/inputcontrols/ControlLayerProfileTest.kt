package com.winlator.inputcontrols

import android.content.Context
import com.winlator.widget.InputControlsView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun multiLayerSelectionEnforcesMutualExclusivityWithSharedAndPersistsAcrossSaveLoad() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)

        var selected: Set<ControlLayer> = setOf(ControlLayer.SHARED)
        selected = ControlLayer.toggleSelection(selected, ControlLayer.BASE)
        assertEquals(setOf(ControlLayer.BASE), selected)
        selected = ControlLayer.toggleSelection(selected, ControlLayer.A)
        selected = ControlLayer.toggleSelection(selected, ControlLayer.D)
        assertEquals(setOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.D), selected)
        // Selecting SHARED clears every non-shared layer; toggling SHARED again leaves empty.
        selected = ControlLayer.toggleSelection(selected, ControlLayer.SHARED)
        assertEquals(setOf(ControlLayer.SHARED), selected)
        selected = ControlLayer.toggleSelection(selected, ControlLayer.SHARED)
        assertEquals(emptySet<ControlLayer>(), selected)

        assertEquals(setOf(ControlLayer.SHARED), ControlLayer.normalize(emptySet()))
        assertEquals(setOf(ControlLayer.SHARED), ControlLayer.normalize(listOf(ControlLayer.SHARED, ControlLayer.C)))

        val profile = ControlsProfile(context, 5).apply { name = "MultiLayer" }
        val multi = ControlElement(view).apply {
            setControlLayers(setOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.D))
        }
        val single = ControlElement(view).apply {
            setControlLayer(ControlLayer.B)
        }
        val copied = multi.copyForView(view)
        assertEquals(setOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.D), copied.controlLayers)

        profile.addElement(multi)
        profile.addElement(single)
        profile.save()

        val raw = JSONObject(ControlsProfile.getProfileFile(context, 5).readText()).getJSONArray("elements")
        assertEquals("BASE", raw.getJSONObject(0).getString("controlLayer"))
        assertEquals(3, raw.getJSONObject(0).getJSONArray("controlLayers").length())
        assertFalse(raw.getJSONObject(1).has("controlLayers"))

        val restored = ControlsProfile(context, 5).apply { loadElements(view) }
        assertEquals(setOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.D), restored.elements[0].controlLayers)
        assertEquals(setOf(ControlLayer.B), restored.elements[1].controlLayers)
        assertTrue(restored.elements[0].isVisibleOnLayer(ControlLayer.A))
        assertFalse(restored.elements[0].isVisibleOnLayer(ControlLayer.C))
    }

    @Test
    fun actionBarCornerLabelAndFontScalePersistClampAndCopy() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)

        val button = ControlElement(view).apply {
            type = ControlElement.Type.BUTTON
            actionBarSlot = 3
            text = "爆发"
            showIconLabel = true
            iconLabelScale = 1.7f
        }
        val copied = button.copyForView(view)
        assertTrue(copied.showIconLabel)
        assertEquals(1.7f, copied.iconLabelScale, 0.001f)

        val clampedLow = ControlElement(view).apply { iconLabelScale = 0.1f }
        val clampedHigh = ControlElement(view).apply { iconLabelScale = 9.0f }
        assertEquals(ControlElement.MIN_ICON_LABEL_SCALE, clampedLow.iconLabelScale, 0.001f)
        assertEquals(ControlElement.MAX_ICON_LABEL_SCALE, clampedHigh.iconLabelScale, 0.001f)

        val profile = ControlsProfile(context, 6).apply { name = "ActionBarLabel" }
        profile.addElement(button)
        profile.addElement(ControlElement(view).apply { actionBarSlot = 4 })
        profile.save()

        val raw = JSONObject(ControlsProfile.getProfileFile(context, 6).readText()).getJSONArray("elements")
        assertTrue(raw.getJSONObject(0).getBoolean("showIconLabel"))
        assertEquals(1.7, raw.getJSONObject(0).getDouble("iconLabelScale"), 0.001)
        assertFalse(raw.getJSONObject(1).has("iconLabelScale"))

        val restored = ControlsProfile(context, 6).apply { loadElements(view) }
        assertTrue(restored.elements[0].showIconLabel)
        assertEquals(1.7f, restored.elements[0].iconLabelScale, 0.001f)
        assertEquals("爆发", restored.elements[0].text)
        assertFalse(restored.elements[1].showIconLabel)
        assertEquals(ControlElement.DEFAULT_ICON_LABEL_SCALE, restored.elements[1].iconLabelScale, 0.001f)
    }
}
