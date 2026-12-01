package app.gamenative.externaldisplay

import android.app.Activity
import android.content.DialogInterface
import android.text.InputType
import android.widget.EditText
import com.winlator.container.Container
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
class GameTextInputTest {
    @Test fun phoneImeUsesNormalTextAndKeepsDraftIfTheGameIsUnavailable() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val input = GameTextInput(activity, mockk<Container>(), CoroutineScope(Dispatchers.Main)) { null }
        input.show()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        fun findEditor(view: android.view.View): EditText? {
            if (view is EditText) return view
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) findEditor(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        val field = requireNotNull(findEditor(dialog.window!!.decorView))
        assertEquals(InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, field.inputType and InputType.TYPE_MASK_VARIATION)
        field.setText("集合，准备出发")
        input.show()
        assertSame(dialog, ShadowAlertDialog.getLatestAlertDialog())
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(dialog.isShowing)
        assertNotNull(field.error)
        assertEquals("集合，准备出发", field.text.toString())
        input.hide()
        assertFalse(dialog.isShowing)
    }
}
