package com.winlator.widget

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EqualSpacingSnapTest {
    private val area = Rect(0, 0, 400, 400)
    private val moving = Rect(0, 0, 20, 20)
    private fun peer(x: Int, w: Int = 20) = Rect(x, 80, x+w, 120)
    private fun snap(axis: EqualSpacingSnap, x: Int, peers: List<Rect>, direct: Float = Float.POSITIVE_INFINITY) =
        axis.find(x.toFloat(), 100f, moving, area, peers, 6f, direct)

    @Test fun matchesEdgeGapsOnEitherEndAndBetweenDifferentSizedPeers() {
        val axis = EqualSpacingSnap(true)
        val pair = listOf(peer(165, 45), peer(100, 30))
        assertTrue(snap(axis, 252, pair))
        assertEquals(255, axis.center)
        assertEquals(35, axis.gapEnd1 - axis.gapStart1)
        assertEquals(35, axis.gapEnd2 - axis.gapStart2)
        assertTrue(snap(axis, 58, pair))
        assertEquals(55, axis.center)
        assertTrue(snap(axis, 150, pair))
        assertEquals(148, axis.center)
        assertTrue(kotlin.math.abs((axis.gapEnd1-axis.gapStart1) - (axis.gapEnd2-axis.gapStart2)) <= 1)
    }

    @Test fun ignoresOtherRowsOverlapOutsideCanvasAndPrefersCloserAlignment() {
        val axis = EqualSpacingSnap(true)
        val peers = listOf(peer(100), peer(150))
        assertFalse(snap(axis, 214, peers, 2f))
        assertTrue(snap(axis, 214, peers))
        assertTrue(snap(axis, 218, peers))
        assertFalse(snap(axis, 220, peers))
        assertFalse(snap(axis, 210, peers + peer(203)))
        assertFalse(snap(axis, 210, listOf(peer(100), Rect(150, 250, 170, 280))))
        assertFalse(snap(axis, 395, listOf(peer(265), peer(325))))
    }

    @Test fun matchesColumnsWithTheSameEdgeRules() {
        val axis = EqualSpacingSnap(false)
        val peers = listOf(Rect(80, 100, 120, 130), Rect(80, 165, 120, 210))
        assertTrue(axis.find(100f, 251f, moving, area, peers, 6f, Float.POSITIVE_INFINITY))
        assertEquals(255, axis.center)
    }
}
