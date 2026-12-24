package com.mutebi.isaacai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AirMouseGestureRulesTest {
    @Test fun primaryHandWorksWhenItIsTheOnlyDetectedHand() {
        assertTrue(shouldUsePrimaryHandGesture(0, 1, false))
    }

    @Test fun primaryHandWorksWhenSecondHandIsVisibleButIdle() {
        assertTrue(shouldUsePrimaryHandGesture(0, 2, false))
    }

    @Test fun primarySinglePointerIsSuppressedForTwoHandPinch() {
        assertFalse(shouldUsePrimaryHandGesture(0, 2, true))
    }

    @Test fun secondaryHandNeverStartsTheSinglePointerGesture() {
        assertFalse(shouldUsePrimaryHandGesture(1, 2, false))
        assertFalse(shouldUsePrimaryHandGesture(1, 2, true))
    }

    @Test fun stationaryHoldIsDetectedSoAZeroLengthContinuationIsAvoided() {
        assertTrue(isStationaryGestureSegment(100f, 100f, 100f, 100f))
        assertTrue(isStationaryGestureSegment(100f, 100f, 100.05f, 100.05f))
        assertFalse(isStationaryGestureSegment(100f, 100f, 101f, 100f))
    }
}
