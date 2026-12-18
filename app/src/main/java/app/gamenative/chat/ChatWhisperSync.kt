package app.gamenative.chat

import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks the latest recent whisper partners reported by `WFP_ChatChannels` via [ChatWhisperWire].
 */
object ChatWhisperSync {
    @Volatile private var targets: List<String> = emptyList()
    @Volatile private var lastSeq: Int = -1
    private val framesSeen = AtomicLong()
    private val framesDecoded = AtomicLong()

    @JvmStatic fun recentTargets(): List<String> = targets

    /**
     * Strips cross-realm suffix (`-服务器名`) for compact radial sector labels while keeping
     * the full name intact in the `/w <FullName> ` command.
     */
    @JvmStatic fun shortDisplayName(fullName: String): String {
        val trimmed = fullName.trim()
        val dash = trimmed.indexOf('-')
        return if (dash > 0) trimmed.substring(0, dash) else trimmed
    }

    @JvmStatic @JvmOverloads fun consumePixels(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        swapped: Boolean? = null,
        hintRightX: Int? = null,
    ) {
        framesSeen.incrementAndGet()
        val state = ChatWhisperWire.decode(pixels, width, height, stride, swapped, hintRightX) ?: return
        framesDecoded.incrementAndGet()
        if (state.seq == lastSeq && state.targets == targets) return
        lastSeq = state.seq
        targets = state.targets
    }

    internal fun diagSummary(): String =
        "seen=${framesSeen.get()} decoded=${framesDecoded.get()} seq=$lastSeq targets=${targets.size}"

    internal fun setTargetsForTest(list: List<String>) {
        targets = list
    }

    internal fun resetForTest() {
        targets = emptyList()
        lastSeq = -1
        framesSeen.set(0)
        framesDecoded.set(0)
    }
}
