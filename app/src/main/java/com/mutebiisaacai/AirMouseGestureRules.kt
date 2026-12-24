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
