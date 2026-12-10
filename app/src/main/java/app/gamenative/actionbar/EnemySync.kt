package app.gamenative.actionbar

import android.graphics.Bitmap
import android.os.SystemClock

/** Latest enemy nameplate trailer. Targeting must never act on a frame older than [STALE_MS]. */
object EnemySync {
    const val STALE_MS = 400L
    const val NAME_BITMAP_STALE_MS = 8_000L
    private data class Snapshot(val frame: EnemyFrame, val observed: Long)
    private data class NameBitmapSnapshot(val bitmaps: Map<Int, Bitmap>, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    @Volatile private var nameBitmapSnapshot: NameBitmapSnapshot? = null
    /** Notified on the present thread when fresh secret-name bitmaps arrive so open menus redraw. */
    @Volatile var onNameBitmapsUpdated: (() -> Unit)? = null
    /** Counts accepted frames, so a caller can tell a frame newer than its own key press. */
    @Volatile var sequence = 0L
        private set
    /** Any saved layout binds a radial slot, or a whole nearby-enemies menu, to enemy numbers. */
    @Volatile var enabled = false
    /**
     * A nameplate click is waiting for the game to show its cursor on the plate: read every
     * presented frame instead of every 40 ms, so the press follows the game's hover at once.
     */
    @Volatile var urgent = false
    /**
     * A Tab seek is waiting for its press to land: read every presented frame as well. Kept apart
     * from [urgent] so the click targeter and the seeker never switch each other's reads off.
     */
    @Volatile var seeking = false
    /** Waiting for a one-shot dungeon enemy name atlas frame from WoW. */
    @Volatile var capturingNames = false
    /** Any job wants every presented frame decoded. */
    val fast: Boolean get() = urgent || seeking || capturingNames

    @JvmStatic fun reset() {
        snapshot = null
        nameBitmapSnapshot = null
        seeking = false
        capturingNames = false
    }

    internal fun update(frame: EnemyFrame?, now: Long) {
        if (frame != null) { snapshot = Snapshot(frame, now); sequence++ }
    }

    internal fun updateNameBitmaps(bitmaps: Map<Int, Bitmap>, now: Long) {
        if (bitmaps.isNotEmpty()) {
            nameBitmapSnapshot = NameBitmapSnapshot(bitmaps, now)
            onNameBitmapsUpdated?.invoke()
        }
    }

    internal fun nameBitmap(index: Int, now: Long = SystemClock.uptimeMillis()): Bitmap? =
        nameBitmapSnapshot?.takeIf { now - it.observed in 0 until NAME_BITMAP_STALE_MS }?.bitmaps?.get(index)

    internal fun frame(now: Long = SystemClock.uptimeMillis()): EnemyFrame? =
        snapshot?.takeIf { now - it.observed in 0 until STALE_MS }?.frame

    /** The live enemy for radial number [index], or null when absent, friendly, dead or stale. */
    internal fun slot(index: Int, now: Long = SystemClock.uptimeMillis()): EnemySlot? =
        frame(now)?.slot(index)?.takeIf { it.exists }

    /** Live non-friendly units in number order; empty when none are visible or the frame is stale. */
    internal fun nearby(now: Long = SystemClock.uptimeMillis()): List<EnemySlot> =
        frame(now)?.slots?.filter { it.exists }.orEmpty()
}
