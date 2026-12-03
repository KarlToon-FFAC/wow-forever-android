package app.gamenative.actionbar

import android.os.SystemClock
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.renderer.NativeTexture
import com.winlator.xserver.Drawable
import java.nio.ByteOrder

internal enum class CharacterRelayState(val message: String) {
    WAITING("等待游戏提交画面"), UNREADABLE("已收到画面，暂时无法读取像素"),
    NO_PACKET("已读到画面，尚未识别「竖屏动作条」插件数据"),
    NO_IDENTITY("已识别插件数据，尚未收到有效角色信息"), OUTSIDE("插件报告角色尚未进入世界"),
    READY("已自动识别当前角色")
}

object ActionBarSync {
    private data class Snapshot(val frame: BarFrame, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    @Volatile var enabled = false
    @Volatile var hasActionSlots = false
    private val currentCharacter = kotlinx.coroutines.flow.MutableStateFlow<WowCharacter?>(null)
    internal val character: kotlinx.coroutines.flow.StateFlow<WowCharacter?> get() = currentCharacter
    private var nextIdentityRead = 0L
    private val state = kotlinx.coroutines.flow.MutableStateFlow(CharacterRelayState.WAITING)
    internal val characterState: kotlinx.coroutines.flow.StateFlow<CharacterRelayState> get() = state
    private val nextRead = LongArray(2)
    /** Cooldown lengths by icon, shared by every slot so a spell learnt on one button helps all. */
    private val durations = CooldownDurations()
    private val trackers = Array(ActionBarSlot.LAST_SLOT + 1) { CooldownTracker(durations) }
    @JvmStatic @Synchronized fun reset() {
        snapshot = null; nextRead.fill(0); nextIdentityRead = 0; currentCharacter.value = null; state.value = CharacterRelayState.WAITING
        trackers.forEach { it.clear() }
        EnemySync.reset()
    }

    internal fun reading(slot: Int): SlotReading? {
        val now = SystemClock.uptimeMillis()
        val snap = snapshot ?: return null
        val age = now - snap.observed
        if (age >= 650) return null
        val value = snap.frame.slots.getOrNull(slot) ?: return null
        trackers[slot].estimate(value, now)?.let { (seconds, remaining) -> return value.copy(seconds = seconds, remaining = remaining) }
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
    @JvmStatic fun binding(slot: Int): BindingCombo = keyCombo(reading(slot)?.key ?: 0)
    internal fun keyCombo(token: Int): BindingCombo = keys.getOrNull(token - 1) ?: BindingCombo.none()

    data class TooltipKeys(val show: BindingCombo, val dismiss: BindingCombo)
    @JvmStatic fun tooltipKeys(slot: Int): TooltipKeys? {
        val snap = snapshot ?: return null
        if (SystemClock.uptimeMillis() - snap.observed >= 650) return null
        val action = snap.frame.slots.getOrNull(slot) ?: return null
        val show = keys.getOrNull(action.previewKey - 1) ?: return null
        val dismiss = keys.getOrNull(snap.frame.dismissKey - 1) ?: return null
        return TooltipKeys(show, dismiss)
    }

    @JvmStatic @Synchronized fun onPresent(pixmap: Drawable, width: Int, height: Int, screenWidth: Int, screenHeight: Int, sharedMemory: Boolean) {
        val now = SystemClock.uptimeMillis()
        val path = if (sharedMemory) 1 else 0
        if (!enabled || now < nextRead[path] || width < screenWidth * .6 || height < screenHeight * .6) return
        val readIdentity = now >= nextIdentityRead
        nextRead[path] = now + if (hasActionSlots || EnemySync.enabled) 40 else 500
        synchronized(pixmap.renderLock) {
            val native = pixmap.texture as? NativeTexture
            val buffer = if (native != null) native.virtualData else pixmap.data
            if (buffer == null) {
                if (currentCharacter.value == null && state.value == CharacterRelayState.WAITING)
                    state.value = CharacterRelayState.UNREADABLE
                return
            }
            val h = minOf(height, pixmap.height.toInt())
            val stride = pixmap.stride.toInt()
            if (h <= 0 || stride <= 0) return
            val bytes = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            bytes.clear()
            val decoded = ActionBarWire.decode(bytes.asIntBuffer(), minOf(width, pixmap.width.toInt(), stride), h, stride, readIdentity)
            if (decoded == null) {
                if (currentCharacter.value == null && (state.value == CharacterRelayState.WAITING || state.value == CharacterRelayState.UNREADABLE))
                    state.value = CharacterRelayState.NO_PACKET
                return
            }
            if (readIdentity) {
                val sample = decoded.identity
                if (sample != null) {
                    nextIdentityRead = now + 750
                    currentCharacter.value = sample.character
                    state.value = if (sample.character == null) CharacterRelayState.OUTSIDE else CharacterRelayState.READY
                } else if (currentCharacter.value == null) state.value = CharacterRelayState.NO_IDENTITY
            }
            if (snapshot?.frame?.heartbeat != decoded.heartbeat) {
                snapshot = Snapshot(decoded, now)
                for (id in decoded.slots.indices) decoded.slots[id]?.let { trackers[id].observe(it, now) }
                EnemySync.update(decoded.enemies, now)
            }
        }
    }
}
