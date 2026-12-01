package app.gamenative.actionbar

import android.os.SystemClock
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.renderer.GPUImage
import com.winlator.xserver.Drawable
import java.nio.ByteOrder

object ActionBarSync {
    private data class Snapshot(val frame: BarFrame, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    @Volatile var enabled = false
    @Volatile var hasActionSlots = false
    private val currentCharacter = kotlinx.coroutines.flow.MutableStateFlow<WowCharacter?>(null)
    internal val character: kotlinx.coroutines.flow.StateFlow<WowCharacter?> get() = currentCharacter
    private var nextIdentityRead = 0L
    private var nextRead = 0L
    @JvmStatic @Synchronized fun reset() { snapshot = null; nextRead = 0; nextIdentityRead = 0; currentCharacter.value = null }

    internal fun reading(slot: Int): SlotReading? {
        val now = SystemClock.uptimeMillis()
        val snap = snapshot ?: return null
        val age = now - snap.observed
        if (age >= 650) return null
        val value = snap.frame.slots.getOrNull(slot) ?: return null
        if (value.seconds <= 0) return value
        val seconds = (value.seconds - age / 1000f).coerceAtLeast(0f)
        return value.copy(seconds = seconds, remaining = value.remaining * seconds / value.seconds)
    }

    // These are additional bindings on otherwise unassigned keys; Lua checks for conflicts.
    private val keys = buildList {
        val base = "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890-=".map { when (it) {
            '-' -> Binding.KEY_MINUS; '=' -> Binding.KEY_EQUAL; else -> Binding.valueOf("KEY_$it")
        } } + (1..12).map { Binding.valueOf("KEY_F$it") } + listOf(Binding.KEY_HOME, Binding.KEY_END, Binding.KEY_INSERT,
            Binding.KEY_DEL, Binding.KEY_PG_UP, Binding.KEY_PG_DOWN, Binding.KEY_UP, Binding.KEY_DOWN, Binding.KEY_LEFT,
            Binding.KEY_RIGHT, Binding.KEY_SPACE, Binding.KEY_TAB, Binding.MOUSE_MIDDLE_BUTTON) + (0..9).map { Binding.valueOf("KEY_KP_$it") }
        val shift = Binding.KEY_SHIFT_L; val ctrl = Binding.KEY_CTRL_L; val alt = Binding.KEY_ALT_L
        for (mods in listOf(emptyList(), listOf(shift), listOf(ctrl), listOf(alt), listOf(ctrl, shift), listOf(alt, shift), listOf(alt, ctrl))) {
            for (key in base) add(BindingCombo.fromBindings(mods + key))
        }
    }
    @JvmStatic fun binding(slot: Int): BindingCombo = keys.getOrNull((reading(slot)?.key ?: 0) - 1) ?: BindingCombo.none()

    data class TooltipKeys(val show: BindingCombo, val dismiss: BindingCombo)
    @JvmStatic fun tooltipKeys(slot: Int): TooltipKeys? {
        val snap = snapshot ?: return null
        if (SystemClock.uptimeMillis() - snap.observed >= 650) return null
        val action = snap.frame.slots.getOrNull(slot) ?: return null
        val show = keys.getOrNull(action.previewKey - 1) ?: return null
        val dismiss = keys.getOrNull(snap.frame.dismissKey - 1) ?: return null
        return TooltipKeys(show, dismiss)
    }

    @JvmStatic @Synchronized fun onPresent(pixmap: Drawable, width: Int, height: Int, screenWidth: Int, screenHeight: Int) {
        val now = SystemClock.uptimeMillis()
        if (!enabled || now < nextRead || width < screenWidth * .6 || height < screenHeight * .6) return
        val readIdentity = now >= nextIdentityRead
        nextRead = now + if (hasActionSlots) 40 else 500
        synchronized(pixmap.renderLock) {
            val gpu = pixmap.texture as? GPUImage
            val buffer = (if (gpu != null) gpu.virtualData else pixmap.data) ?: return
            val h = pixmap.height.toInt()
            if (h <= 0) return
            val stride = gpu?.stride?.toInt()?.takeIf { it > 0 } ?: (buffer.capacity() / h / 4)
            val bytes = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            bytes.clear()
            val decoded = ActionBarWire.decode(bytes.asIntBuffer(), minOf(width, stride), minOf(height, h), stride, readIdentity) ?: return
            if (readIdentity) {
                nextIdentityRead = now + 750
                decoded.identity?.let { currentCharacter.value = it.character }
            }
            if (snapshot?.frame?.heartbeat != decoded.heartbeat) snapshot = Snapshot(decoded, now)
        }
    }
}
