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
        PartySync.reset()
        CombatSync.reset()
    }

    internal fun allReadings(now: Long = SystemClock.uptimeMillis()): Map<Int, SlotReading> {
        val snap = snapshot ?: return emptyMap()
        val age = now - snap.observed
        if (age >= 650) return emptyMap()
        val out = HashMap<Int, SlotReading>()
        for (slot in 1 until snap.frame.slots.size) {
            val value = snap.frame.slots[slot] ?: continue
            val tracked = trackers[slot].estimate(value, now)
            out[slot] = when {
                tracked != null -> value.copy(seconds = tracked.first, remaining = tracked.second)
                value.seconds <= 0f -> value
                else -> {
                    val seconds = (value.seconds - age / 1000f).coerceAtLeast(0f)
                    value.copy(seconds = seconds, remaining = value.remaining * seconds / value.seconds)
                }
            }
        }
        return out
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

    /** A marker position in X root-window (pointer) coordinates. */
    data class ScreenPoint(val x: Int, val y: Int)
    /** Called once, on the present thread, with every marker found in the next large frame. */
    fun interface MarkerScanCallback { fun onMarkers(markers: Map<Int, ScreenPoint>) }
    private val markerScan = java.util.concurrent.atomic.AtomicReference<MarkerScanCallback?>()
    private val presents = java.util.concurrent.atomic.AtomicLong()
    /** Full-size game frames presented so far; null before the first one. */
    @JvmStatic fun presentCount(): Long? = presents.get().takeIf { it > 0 }

    /** Asks for one marker scan of the next presented frame. Frames are never scanned otherwise. */
    @JvmStatic fun requestMarkerScan(callback: MarkerScanCallback) { markerScan.set(callback) }
    @JvmStatic fun cancelMarkerScan(callback: MarkerScanCallback? = null) {
        if (callback == null) markerScan.set(null) else markerScan.compareAndSet(callback, null)
    }

    /**
     * Scans the mapped frame in place (no copy). The buffer holds the window's pixels at its own size; [originX]
     * and [originY] are the window's root position, so buffer pixel (px, py) is pointer position
     * (originX + px * sx, originY + py * sy), sx and sy being window size over pixmap size (normally 1).
     */
    internal fun locateMarkers(bytes: java.nio.IntBuffer, bufferWidth: Int, bufferHeight: Int, stride: Int,
                               sx: Float, sy: Float, originX: Int, originY: Int, region: ScanRegion? = null): Map<Int, ScreenPoint> {
        val swapped = WireGrid.locate(bytes, bufferWidth, bufferHeight, stride)?.isSwapped ?: false
        val hits = runCatching {
            if (region == null) EnemyMarker.scan(bytes, bufferWidth, bufferHeight, stride, swapped)
            else EnemyMarker.scan(bytes, bufferWidth, bufferHeight, stride, swapped,
                kotlin.math.floor((region.left - originX) / sx).toInt(), kotlin.math.floor((region.top - originY) / sy).toInt(),
                kotlin.math.ceil((region.right - originX) / sx).toInt(), kotlin.math.ceil((region.bottom - originY) / sy).toInt())
        }.getOrDefault(emptyMap())
        return hits.mapValues { (_, hit) -> ScreenPoint(originX + (hit.x * sx).toInt(), originY + (hit.y * sy).toInt()) }
    }

    /** Test hook: the pending one-shot scan, removed as the present thread would. */
    internal fun takeMarkerScan(): MarkerScanCallback? = markerScan.getAndSet(null)

    /** A rectangle in X root-window (pointer) coordinates, end exclusive. */
    data class ScanRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun contains(p: ScreenPoint) = p.x in left until right && p.y in top until bottom
    }
    /** Null means the whole frame. Two regional requests become their union; any full-frame request stays full. */
    internal fun unionScanRegion(a: ScanRegion?, b: ScanRegion?): ScanRegion? {
        if (a == null || b == null) return null
        return ScanRegion(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
    /** Answer to a preview scan; [region] is null when the whole frame was searched. */
    fun interface PreviewScanCallback { fun onMarkers(markers: Map<Int, ScreenPoint>, region: ScanRegion?) }
    internal class PreviewScan(val callback: PreviewScanCallback, val region: ScanRegion?)
    /**
     * The nameplate preview's own one-shot scan, kept apart from [requestMarkerScan] so the click
     * targeter's request is never replaced. When both wait on the same frame it is searched once, fully.
     */
    private val previewScan = java.util.concurrent.atomic.AtomicReference<PreviewScan?>()
    @JvmStatic fun requestPreviewScan(callback: PreviewScanCallback, region: ScanRegion?) { previewScan.set(PreviewScan(callback, region)) }
    @JvmStatic fun cancelPreviewScan(callback: PreviewScanCallback? = null) {
        if (callback == null) previewScan.set(null) else previewScan.updateAndGet { if (it?.callback === callback) null else it }
    }
    /** Test hook: the pending preview scan, removed as the present thread would. */
    internal fun takePreviewScan(): PreviewScan? = previewScan.getAndSet(null)

    /**
     * Live nameplate-number tap targets. Kept apart from [requestPreviewScan] and [requestMarkerScan]
     * so a hover preview or a click job never replaces it. When more than one waits on the same frame
     * the buffer is searched once (fully if any caller needs the whole frame).
     */
    private val hitScan = java.util.concurrent.atomic.AtomicReference<PreviewScan?>()
    @JvmStatic fun requestHitScan(callback: PreviewScanCallback, region: ScanRegion?) { hitScan.set(PreviewScan(callback, region)) }
    @JvmStatic fun cancelHitScan(callback: PreviewScanCallback? = null) {
        if (callback == null) hitScan.set(null) else hitScan.updateAndGet { if (it?.callback === callback) null else it }
    }
    internal fun takeHitScan(): PreviewScan? = hitScan.getAndSet(null)

    /** Independent one-shot marker scan for Auto-Engage nameplate steering (never replaces click/preview/hit scans). */
    fun interface AutoEngageScanCallback {
        fun onMarkers(markers: Map<Int, ScreenPoint>, frameWidth: Int, frameHeight: Int, originX: Int, originY: Int)
    }
    private val autoEngageScan = java.util.concurrent.atomic.AtomicReference<AutoEngageScanCallback?>()
    @JvmStatic fun requestAutoEngageScan(callback: AutoEngageScanCallback) { autoEngageScan.set(callback) }
    @JvmStatic fun cancelAutoEngageScan(callback: AutoEngageScanCallback? = null) {
        if (callback == null) autoEngageScan.set(null) else autoEngageScan.compareAndSet(callback, null)
    }
    /** Duration of the last preview scan (ns) and whether it was regional, for diagnostics. */
    @Volatile var lastPreviewScanNanos = 0L
        private set

    private fun consumeNavRequest(pixmap: Drawable, width: Int, height: Int) {
        synchronized(pixmap.renderLock) {
            val native = pixmap.texture as? NativeTexture
            val buffer = if (native != null) native.virtualData else pixmap.data
            val h = minOf(height, pixmap.height.toInt())
            val stride = pixmap.stride.toInt()
            val w = minOf(width, pixmap.width.toInt(), stride)
            if (buffer == null || h <= 0 || w <= 0) return
            val ints = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).also { it.clear() }.asIntBuffer()
            val grid = WireGrid.locate(ints, w, h, stride)
            val hintRightX = grid?.takeIf { it.isPerimeter }?.let { it.originX + it.gridW }
            NavigationAutoRun.consumePixels(ints, w, h, stride, grid?.originX, grid?.originY, grid?.isSwapped, hintRightX)
            SoftKeyboardAssist.consumePixels(ints, w, h, stride, grid?.originX, grid?.originY, grid?.isSwapped, hintRightX)
            app.gamenative.chat.ChatWhisperSync.consumePixels(ints, w, h, stride, grid?.isSwapped, hintRightX)
            EnemyNameAtlas.consumePixels(ints, w, h, stride, grid?.isSwapped)
        }
    }

    @JvmStatic @JvmOverloads @Synchronized fun onPresent(pixmap: Drawable, width: Int, height: Int, screenWidth: Int, screenHeight: Int,
                                                          sharedMemory: Boolean, originX: Int = 0, originY: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val path = if (sharedMemory) 1 else 0
        val large = width >= screenWidth * .6 && height >= screenHeight * .6
        if (large) presents.incrementAndGet()
        if (large) consumeNavRequest(pixmap, width, height)
        val scan = if (large) markerScan.getAndSet(null) else null
        val preview = if (large) previewScan.getAndSet(null) else null
        val hit = if (large) hitScan.getAndSet(null) else null
        val autoEngage = if (large) autoEngageScan.getAndSet(null) else null
        // A click or auto-engage scan needs the whole frame; preview/hit alone may look only near last markers.
        val region = if (scan != null || autoEngage != null) null else when {
            preview != null && hit != null -> unionScanRegion(preview.region, hit.region)
            preview != null -> preview.region
            else -> hit?.region
        }
        if (scan != null || preview != null || hit != null || autoEngage != null) {
            var delivered = false
            synchronized(pixmap.renderLock) {
                val native = pixmap.texture as? NativeTexture
                val buffer = if (native != null) native.virtualData else pixmap.data
                val h = minOf(height, pixmap.height.toInt())
                val stride = pixmap.stride.toInt()
                val w = minOf(width, pixmap.width.toInt(), stride)
                if (buffer != null && h > 0 && w > 0) {
                    val ints = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).also { it.clear() }.asIntBuffer()
                    // Present pixmaps match the window size; a differently sized buffer is scaled onto it.
                    val pw = pixmap.width.toInt().coerceAtLeast(1)
                    val ph = pixmap.height.toInt().coerceAtLeast(1)
                    val started = System.nanoTime()
                    val found = locateMarkers(ints, w, h, stride, width.toFloat() / pw, height.toFloat() / ph, originX, originY, region)
                    if (preview != null) lastPreviewScanNanos = System.nanoTime() - started
                    delivered = true
                    scan?.onMarkers(found)
                    preview?.callback?.onMarkers(found, region)
                    hit?.callback?.onMarkers(found, region)
                    autoEngage?.onMarkers(found, width, height, originX, originY)
                }
            }
            if (!delivered) {
                scan?.onMarkers(emptyMap())
                preview?.callback?.onMarkers(emptyMap(), region)
                hit?.callback?.onMarkers(emptyMap(), region)
                autoEngage?.onMarkers(emptyMap(), width, height, originX, originY)
            }
        }
        if (!enabled || (now < nextRead[path] && !EnemySync.fast) || width < screenWidth * .6 || height < screenHeight * .6) return
        val readIdentity = now >= nextIdentityRead
        nextRead[path] = now + if (hasActionSlots || EnemySync.enabled || PartySync.enabled) 40 else 500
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
                PartySync.update(decoded.party, now)
                CombatSync.update(decoded.combat, now)
            }
        }
    }
}
