package com.apexcut.editor

import com.apexcut.editor.engine.KeyframeEvaluator
import com.apexcut.editor.engine.SlowMotionEngine
import com.apexcut.editor.model.Keyframe
import com.apexcut.editor.model.KeyframeInterpolation
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeAndSpeedTest {

    @Test
    fun keyframeLinearAndBezierInterpolationWork() {
        val kfs = listOf(
            Keyframe(fraction = 0f, value = 0f, interpolation = KeyframeInterpolation.LINEAR),
            Keyframe(fraction = 1f, value = 100f, interpolation = KeyframeInterpolation.LINEAR)
        )
        assertEquals(50f, KeyframeEvaluator.evaluate(kfs, 0.5f, 0f), 0.01f)

        val bez = listOf(
            Keyframe(fraction = 0f, value = 0f, interpolation = KeyframeInterpolation.BEZIER),
            Keyframe(fraction = 1f, value = 100f, interpolation = KeyframeInterpolation.BEZIER)
        )
        assertEquals(50f, KeyframeEvaluator.evaluate(bez, 0.5f, 0f), 0.01f)
        // Ease slope slower near 0.2 than linear
        assertTrue(KeyframeEvaluator.evaluate(bez, 0.2f, 0f) < 20f)
    }

    @Test
    fun speedRampMappingIsMonotonicAndCoversFullSource() {
        val ramp = SlowMotionEngine.presetHeroSlowMo()
        val clip = TimelineClip(
            id = "c1",
            assetId = "a1",
            name = "ramp",
            mediaType = MediaType.VIDEO,
            timelineStartUs = 0L,
            sourceInUs = 1_000_000L,
            sourceOutUs = 11_000_000L,
            timelineDurationUs = 10_000_000L,
            speed = SpeedSettings(rampPoints = ramp)
        )
        var prev = -1L
        for (step in 0..20) {
            val t = (step * 500_000L)
            val src = SlowMotionEngine.mapTimelineToSourceUs(clip, t)
            assertTrue("Expected monotonic mapping at step $step", src >= prev)
            prev = src
        }
        assertEquals(1_000_000L, SlowMotionEngine.mapTimelineToSourceUs(clip, 0L))
        assertEquals(11_000_000L, SlowMotionEngine.mapTimelineToSourceUs(clip, 10_000_000L))
    }

    @Test
    fun reverseSlowMoMapsStartToSourceOut() {
        val clip = TimelineClip(
            id = "c1",
            assetId = "a1",
            name = "rev",
            mediaType = MediaType.VIDEO,
            timelineStartUs = 0L,
            sourceInUs = 0L,
            sourceOutUs = 4_000_000L,
            timelineDurationUs = 8_000_000L,
            speed = SpeedSettings(speed = 0.5f, reverse = true)
        )
        assertEquals(4_000_000L, SlowMotionEngine.mapTimelineToSourceUs(clip, 0L))
        assertEquals(2_000_000L, SlowMotionEngine.mapTimelineToSourceUs(clip, 4_000_000L))
        assertEquals(0L, SlowMotionEngine.mapTimelineToSourceUs(clip, 8_000_000L))
    }

    @Test
    fun opticalFlowProducesSubframeBlendAlphaDuringSlowMo() {
        val clip = TimelineClip(
            id = "c1",
            assetId = "a1",
            name = "slo",
            mediaType = MediaType.VIDEO,
            timelineStartUs = 0L,
            sourceInUs = 0L,
            sourceOutUs = 2_000_000L,
            timelineDurationUs = 8_000_000L,
            speed = SpeedSettings(speed = 0.25f, interpolationMode = TimeInterpolationMode.OPTICAL_FLOW)
        )
        val sample = SlowMotionEngine.sampleFrames(clip, timelineOffsetUs = 66_666L, sourceFps = 30f)
        assertTrue(sample.blendAlpha > 0f && sample.blendAlpha < 1f)
        assertTrue(sample.frameBUs > sample.frameAUs)

        val sampling = SlowMotionEngine.sampleFrames(
            clip.copy(speed = clip.speed.copy(interpolationMode = TimeInterpolationMode.FRAME_SAMPLING)),
            timelineOffsetUs = 66_666L,
            sourceFps = 30f
        )
        assertEquals(0f, sampling.blendAlpha, 0.0001f)
    }
}
