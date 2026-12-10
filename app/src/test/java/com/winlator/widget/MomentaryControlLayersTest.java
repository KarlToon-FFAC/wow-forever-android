package com.winlator.widget;

import com.winlator.inputcontrols.ControlLayer;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class MomentaryControlLayersTest {
    private final MomentaryControlLayers layers = new MomentaryControlLayers();

    @Test
    public void toggleCanBeActivatedAndClearedByEitherInput() {
        layers.setToggle(true);
        layers.pressTouch(1, ControlLayer.A);
        layers.releaseTouch(1);
        assertEquals(ControlLayer.A, layers.active());
        layers.volumeDown(7L, 100L, false, true, ControlLayer.A);
        assertEquals(ControlLayer.BASE, layers.active());
        layers.volumeDown(7L, 100L, true, true, ControlLayer.A);
        layers.volumeUp(7L, 100L);
        assertEquals(ControlLayer.BASE, layers.active());
        layers.volumeDown(8L, 110L, false, true, ControlLayer.B);
        layers.volumeUp(8L, 110L);
        assertEquals(ControlLayer.B, layers.active());
        layers.pressTouch(2, ControlLayer.A);
        layers.releaseVolumeKeys();
        assertEquals(ControlLayer.A, layers.active());
        layers.releaseTouch(2);
        layers.pressTouch(2, ControlLayer.A);
        assertEquals(ControlLayer.BASE, layers.active());
    }

    @Test
    public void switchingBehaviorAndDisablingPhysicalInputClearTheRelevantLatch() {
        layers.setToggle(true);
        layers.volumeDown(8L, 110L, false, true, ControlLayer.B);
        layers.volumeUp(8L, 110L);
        layers.releaseVolumeKeys();
        assertEquals(ControlLayer.BASE, layers.active());
        layers.pressTouch(2, ControlLayer.A);
        layers.setToggle(false);
        assertEquals(ControlLayer.BASE, layers.active());
        layers.pressTouch(3, ControlLayer.B);
        layers.releaseTouch(3);
        assertEquals(ControlLayer.BASE, layers.active());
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

    @Test
    public void radialLayerSelectionPersistsAcrossMomentaryHoldsAndNeverHijacksVolumeTouch() {
        layers.selectLayer(ControlLayer.C);
        assertEquals(ControlLayer.C, layers.active());
        assertEquals(ControlLayer.BASE, layers.volumeTouchLayer());

        // Momentary mode key overrides temporarily and switches volumeTouchLayer only while held.
        layers.pressTouch(1, ControlLayer.A);
        assertEquals(ControlLayer.A, layers.active());
        assertEquals(ControlLayer.A, layers.volumeTouchLayer());

        layers.releaseTouch(1);
        assertEquals(ControlLayer.C, layers.active());
        assertEquals(ControlLayer.BASE, layers.volumeTouchLayer());

        // Transient cleanup (e.g. IME / focus change) clears holds while keeping radial selection.
        layers.pressTouch(2, ControlLayer.B);
        layers.releaseTransientHolds();
        assertEquals(ControlLayer.C, layers.active());
        assertEquals(ControlLayer.BASE, layers.volumeTouchLayer());
    }
}
