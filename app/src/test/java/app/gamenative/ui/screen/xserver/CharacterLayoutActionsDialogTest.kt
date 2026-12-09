package app.gamenative.ui.screen.xserver

import android.content.Context
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.WowCharacter
import com.winlator.inputcontrols.ControlsProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BUD-17: both the account default and the character layout choices must be visible in 布局绑定. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CharacterLayoutActionsDialogTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val live = WowCharacter("卡普 叠叠", "")

    private fun SemanticsNode.visibleInRoot(): Boolean =
        size.height > 0 && !boundsInRoot.isEmpty && boundsInRoot.height >= size.height - 1f

    private fun open(orientation: LayoutOrientation, bindings: CharacterLayoutBindings) {
        val profiles = listOf(
            ControlsProfile(context, 1).apply { setName("布局A") },
            ControlsProfile(context, 2).apply { setName("布局B") },
        )
        compose.setContent {
            CharacterLayoutActions(1, live, null, {}, profiles, bindings, 0, {}, orientation)
        }
        compose.onNodeWithText("布局绑定").performClick()
        compose.waitForIdle()
    }

    private fun assertBothPickersVisible(tag: String) {
        val account = compose.onAllNodesWithText("使用手动布局", substring = true).fetchSemanticsNodes()
        val character = compose.onAllNodesWithText("跟随账号默认布局", substring = true).fetchSemanticsNodes()
        val layoutB = compose.onAllNodesWithText("布局B").fetchSemanticsNodes()
        println(
            "BUD17 $tag account=${account.map {
                it.boundsInRoot
            }} character=${character.map {
                it.boundsInRoot
            }} layoutB=${layoutB.map {
                "${it.boundsInRoot} pos=${it.positionInRoot}+${it.size}"
            }} character2=${character.map { "${it.positionInRoot}+${it.size}" }}",
        )
        assertTrue("$tag account rows", account.isNotEmpty() && account.all { it.visibleInRoot() })
        assertTrue("$tag character rows", character.isNotEmpty() && character.all { it.visibleInRoot() })
        assertEquals("$tag one 布局B row per section", 2, layoutB.size)
        assertTrue("$tag 布局B rows visible", layoutB.all { it.visibleInRoot() })
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h360dp-land-xxhdpi")
    fun landscapeShortScreenShowsCharacterPickerWithoutScrolling() {
        open(LayoutOrientation.LANDSCAPE, CharacterLayoutBindings(context))
        assertBothPickersVisible("land")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w400dp-h800dp-port-xxhdpi")
    fun portraitScreenShowsCharacterPicker() {
        open(LayoutOrientation.PORTRAIT, CharacterLayoutBindings(context))
        assertBothPickersVisible("port")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h360dp-land-xxhdpi")
    fun tappingRowsBindsAccountAndCharacterSeparatelyPerOrientation() {
        val bindings = CharacterLayoutBindings(context)
        open(LayoutOrientation.LANDSCAPE, bindings)
        // Left column = account default, right column = character. Both list 布局A then 布局B.
        val rowsA = compose.onAllNodesWithText("布局A").fetchSemanticsNodes()
        val rowsB = compose.onAllNodesWithText("布局B").fetchSemanticsNodes()
        assertEquals(2, rowsA.size)
        assertEquals(2, rowsB.size)
        val accountA = rowsA.indices.minBy { rowsA[it].positionInRoot.x }
        val characterB = rowsB.indices.maxBy { rowsB[it].positionInRoot.x }
        compose.onAllNodesWithText("布局A")[accountA].performClick()
        compose.onAllNodesWithText("布局B")[characterB].performClick()
        compose.waitForIdle()
        assertEquals(1, bindings.get(1, null, LayoutOrientation.LANDSCAPE))
        assertEquals(2, bindings.get(1, live, LayoutOrientation.LANDSCAPE))
        assertEquals(null, bindings.get(1, null, LayoutOrientation.PORTRAIT))
        assertEquals(null, bindings.get(1, live, LayoutOrientation.PORTRAIT))
    }
}
