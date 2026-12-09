package com.cinemahub.app

import com.cinemahub.app.core.ui.AmbientColorHelper
import com.cinemahub.app.core.ui.CinemaAnimations
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaMotionAndAmbientTest {

    @Test
    fun motionTokens_stayWithinRequestedCinematicRanges() {
        assertTrue(CinemaAnimations.DURATION_MICRO in 120L..180L)
        assertTrue(CinemaAnimations.DURATION_COMPONENT in 180L..280L)
        assertTrue(CinemaAnimations.DURATION_FLOATING in 250L..350L)
        assertTrue(CinemaAnimations.DURATION_PAGE in 200L..350L)
    }

    @Test
    fun ambientColorHelper_fallsBackGracefullyOnEmptyPixels() {
        val fallback = 0xFF12263C.toInt()
        val result = AmbientColorHelper.computeAmbientColor(intArrayOf(), fallback)
        assertTrue(result == fallback)
    }
}
