package com.winlator.widget;

import com.winlator.inputcontrols.ControlLayer;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class MomentaryControlLayersTest {
    private final MomentaryControlLayers layers = new MomentaryControlLayers();

    @Test
    public void newestHeldPhysicalKeyControlsTheUpperScreenIndependentlyOfVirtualKeys() {
        layers.pressTouch(1, ControlLayer.B);
        assertEquals(ControlLayer.BASE, layers.physicalLayer());
        layers.volumeDown(7L, 100L, false, true, ControlLayer.A);
        layers.volumeDown(8L, 110L, false, true, ControlLayer.B);
        layers.pressTouch(2, ControlLayer.A);
        assertEquals(ControlLayer.B, layers.physicalLayer());
        layers.volumeUp(8L, 110L);
        assertEquals(ControlLayer.A, layers.physicalLayer());
        layers.releaseVolumeKeys();
        assertEquals(ControlLayer.BASE, layers.physicalLayer());
        assertEquals(ControlLayer.A, layers.active());
    }

    @Test
    public void overlappingTouchAndVolumeHoldsRestoreMostRecentRemainingLayer() {
        layers.pressTouch(7, ControlLayer.A);
        assertTrue(layers.volumeDown(7L, 100L, false, true, ControlLayer.B));
        layers.pressTouch(8, ControlLayer.A);
        assertEquals(ControlLayer.A, layers.active());
        assertTrue(layers.volumeDown(7L, 100L, true, true, ControlLayer.B));
        assertEquals(ControlLayer.A, layers.active());
        layers.releaseTouch(8);
        assertEquals(ControlLayer.B, layers.active());
        layers.releaseTouch(7);
        assertEquals(ControlLayer.B, layers.active());
        assertTrue(layers.volumeUp(7L, 100L));
        assertEquals(ControlLayer.BASE, layers.active());
    }

    @Test
    public void disablingVolumeRestoresTouchHoldAndConsumesRemainderOfClaimedPress() {
        layers.pressTouch(1, ControlLayer.A);
        layers.volumeDown(5L, 200L, false, true, ControlLayer.B);
        layers.releaseVolumeKeys();
        assertEquals(ControlLayer.A, layers.active());
        assertTrue(layers.volumeDown(5L, 200L, true, false, ControlLayer.B));
        assertTrue(layers.volumeUp(5L, 200L));
        assertFalse(layers.volumeDown(5L, 300L, false, false, ControlLayer.B));
        assertFalse(layers.volumeDown(5L, 300L, true, true, ControlLayer.B));
        assertFalse(layers.volumeUp(5L, 300L));
    }

    @Test
    public void cancellationDoesNotRearmHeldModifiersOnRepeatsAndSurvivesMissingKeyUp() {
        layers.volumeDown(5L, 100L, false, true, ControlLayer.B);
        layers.pressTouch(2, ControlLayer.A);
        layers.clear();
        assertTrue(layers.volumeDown(5L, 100L, true, true, ControlLayer.B));
        assertEquals(ControlLayer.BASE, layers.active());
        assertTrue(layers.volumeDown(5L, 200L, false, true, ControlLayer.A));
        assertFalse(layers.volumeUp(5L, 100L));
        assertEquals(ControlLayer.A, layers.active());
        assertTrue(layers.volumeUp(5L, 200L));
        assertEquals(ControlLayer.BASE, layers.active());
    }
}
