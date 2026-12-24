package com.mutebi.isaacai

/**
 * The primary hand controls the single-pointer gesture unless both hands are
 * deliberately pinched for a two-contact gesture. A visible idle second hand
 * must not disable ordinary clicks and drags.
 */
internal fun shouldUsePrimaryHandGesture(
    handIndex: Int,
    detectedHandCount: Int,
    secondaryHandPinched: Boolean
): Boolean = handIndex == 0 && (detectedHandCount < 2 || !secondaryHandPinched)

/**
 * Accessibility continuation paths must have non-zero length, even when the
 * user is holding still during a long press.
 */
internal fun isStationaryGestureSegment(
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float
): Boolean = kotlin.math.abs(endX - startX) < 0.1f &&
    kotlin.math.abs(endY - startY) < 0.1f
