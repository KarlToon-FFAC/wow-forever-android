package app.gamenative.actionbar

import android.content.Context
import android.graphics.Rect
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.widget.InputControlsView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PartyMonitorFaceTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Before
    fun resetSync() {
        PartySync.reset()
        EnemySync.reset()
    }

    @Test
    fun buildsFilteredSlotsWithCombinedThreatAndHitsGridMembers() {
        val members = listOf(
            PartyMember(1, true, 2, false, false, 10, "自己", 95, threatStatus = 0),
            PartyMember(2, true, 1, false, false, 11, "战士", 70, threatStatus = 1),
            PartyMember(3, true, 8, false, false, 12, "法师", 55, threatStatus = 0),
        )
        val enemies = listOf(
            EnemySlot(1, true, false, false, true, 0, 0, threatCode = EnemyThreat.STATUS_3, holder = 3),
        )
        val now = android.os.SystemClock.uptimeMillis()
        PartySync.update(PartyFrame(members), now)
        EnemySync.update(EnemyFrame(true, false, enemies), now)

        val withSelf = PartyMonitorFace.buildSlots(showSelf = true, editMode = false, members, enemies)
        assertEquals(listOf(1, 2, 3), withSelf.map { it.member?.index })
        assertEquals(0, withSelf[0].effectiveThreat)
        assertEquals(1, withSelf[1].effectiveThreat)
        // Enemy holder overrides member's raw threatStatus to tanking (3).
        assertEquals(3, withSelf[2].effectiveThreat)
        assertEquals(1, withSelf[2].aggroCount)

        val noSelf = PartyMonitorFace.buildSlots(showSelf = false, editMode = false, members, enemies)
        assertEquals(listOf(2, 3), noSelf.map { it.member?.index })

        // Hit-testing on 2x3 grid for 3 members: row 0 = [1, 2], row 1 = [3, empty]
        val bounds = Rect(0, 0, 200, 200)
        assertEquals(1, PartyMonitorFace.hitMemberIndex(bounds, 50f, 50f, PartyMonitorFace.LAYOUT_GRID_2X3, true))
        assertEquals(2, PartyMonitorFace.hitMemberIndex(bounds, 150f, 50f, PartyMonitorFace.LAYOUT_GRID_2X3, true))
        assertEquals(3, PartyMonitorFace.hitMemberIndex(bounds, 50f, 150f, PartyMonitorFace.LAYOUT_GRID_2X3, true))
        assertEquals(0, PartyMonitorFace.hitMemberIndex(bounds, 150f, 150f, PartyMonitorFace.LAYOUT_GRID_2X3, true))

        // Vertical 1x5 layout puts 3rd member at bottom third.
        assertEquals(3, PartyMonitorFace.hitMemberIndex(bounds, 100f, 175f, PartyMonitorFace.LAYOUT_VERTICAL_1X5, true))

        // Relayed key wins when valid, F1..F5 fallback when unmapped.
        assertEquals(ActionBarSync.keyCombo(11), PartyMonitorFace.bindingForMember(2))
        PartySync.reset()
        assertEquals(BindingCombo.of(Binding.KEY_F3), PartyMonitorFace.bindingForMember(3))
    }

    @Test
    fun partyMonitorElementSurvivesSaveLoadAndCopy() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)
        whenever(view.snappingSize).thenReturn(10)

        val profile = ControlsProfile(context, 42).apply { name = "PartyMonitor" }
        val element = ControlElement(view).apply {
            setType(ControlElement.Type.PARTY_MONITOR)
            partyMonitorLayout = PartyMonitorFace.LAYOUT_VERTICAL_1X5
            isPartyMonitorShowSelf = false
        }
        profile.addElement(element)
        profile.save()

        val loadedProfile = ControlsProfile(context, 42).apply { loadElements(view) }
        val loaded = loadedProfile.elements.single()
        assertEquals(ControlElement.Type.PARTY_MONITOR, loaded.type)
        assertEquals(PartyMonitorFace.LAYOUT_VERTICAL_1X5, loaded.partyMonitorLayout)
        assertFalse(loaded.isPartyMonitorShowSelf)

        val copied = loaded.copyForView(view)
        assertEquals(PartyMonitorFace.LAYOUT_VERTICAL_1X5, copied.partyMonitorLayout)
        assertFalse(copied.isPartyMonitorShowSelf)
        assertTrue(loaded.boundingBox.width() > 0 && loaded.boundingBox.height() > 0)
    }

    @Test
    fun drawsTargetedPartyMemberMarkerAcrossNormalThreatAndCompactTiles() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        val view = android.view.View(context)
        val members = listOf(
            PartyMember(1, true, 2, false, false, 10, "自己", 100, threatStatus = -1, targeted = false),
            PartyMember(2, true, 1, false, false, 11, "坦克队友", 80, threatStatus = 3, targeted = true),
            PartyMember(3, true, 5, false, false, 12, "治疗队友", 90, threatStatus = 0, targeted = true),
        )
        val now = android.os.SystemClock.uptimeMillis()
        PartySync.update(PartyFrame(members), now)

        val slots = PartyMonitorFace.buildSlots(showSelf = true, editMode = false, members, emptyList())
        assertFalse(slots[0].member!!.targeted)
        assertTrue(slots[1].member!!.targeted)
        assertTrue(slots[2].member!!.targeted)

        val bmp = android.graphics.Bitmap.createBitmap(320, 240, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        // Wide grid (pill badge) and compact horizontal strip (reticle-only).
        PartyMonitorFace.draw(view, canvas, Rect(0, 0, 300, 180), PartyMonitorFace.LAYOUT_GRID_2X3, true, 0, 255, false, false)
        PartyMonitorFace.draw(view, canvas, Rect(0, 190, 220, 214), PartyMonitorFace.LAYOUT_HORIZONTAL_5X1, true, 0, 255, false, false)
        // Edit mode preview also highlights targeted member 2.
        PartyMonitorFace.draw(view, canvas, Rect(0, 0, 300, 180), PartyMonitorFace.LAYOUT_GRID_2X3, true, 0, 255, true, true)
    }
}
