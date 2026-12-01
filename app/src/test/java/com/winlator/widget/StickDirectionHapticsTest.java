package com.winlator.widget;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class StickDirectionHapticsTest {
    @Test public void directionsStayStableAroundCenterAndSectorEdges() {
        assertEquals(-1, StickDirectionHaptics.direction(.25f, 0f, -1));
        assertEquals(0, StickDirectionHaptics.direction(0f, -1f, -1));
        assertEquals(0, StickDirectionHaptics.direction(.45f, -1f, 0));
        assertEquals(1, StickDirectionHaptics.direction(.8f, -.8f, 0));
        assertEquals(6, StickDirectionHaptics.direction(-1f, 0f, 1));
        assertEquals(-1, StickDirectionHaptics.direction(0f, -.1f, 6));
    }
}
