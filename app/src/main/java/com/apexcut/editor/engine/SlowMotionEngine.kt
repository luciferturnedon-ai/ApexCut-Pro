package com.apexcut.editor.engine

import com.apexcut.editor.model.KeyframeInterpolation
import com.apexcut.editor.model.SpeedRampPoint
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import kotlin.math.floor

/**
 * Result describing which source frames should be sampled for smooth slow-motion rendering.
 * When [blendAlpha] > 0f and mode is FRAME_BLENDING or OPTICAL_FLOW, GPU composites
 * [frameAUs] and [frameBUs] using linear blending or optical-flow motion warping.
 */
data class SlowMotionFrameSample(
    val exactSourceUs: Long,
    val frameAUs: Long,
    val frameBUs: Long,
    val blendAlpha: Float,
    val instantaneousSpeed: Float
)

/**
 * Premiere Pro–inspired Time Remapping / Speed Ramping math engine.
 * Supports:
 *  - Constant speed (0.1x .. 10.0x)
 *  - Piecewise smooth speed ramp curves (normalized timeline fraction -> speed multiplier)
 *  - Reverse playback
 *  - Frame Sampling / Frame Blending / Optical Flow dual-frame phase calculation
 */
object SlowMotionEngine {

    private const val INTEGRATION_STEPS = 128
    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 10.0f

    /**
     * Evaluate instantaneous speed multiplier at normalized clip timeline position [fraction] in [0..1].
     */
    fun speedAtFraction(speed: SpeedSettings, fraction: Float): Float {
        if (speed.rampPoints.isEmpty()) return speed.speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val sorted = speed.rampPoints.sortedBy { it.fraction }
        val f = fraction.coerceIn(0f, 1f)
        if (f <= sorted.first().fraction) return sorted.first().speed.coerceIn(MIN_SPEED, MAX_SPEED)
        if (f >= sorted.last().fraction) return sorted.last().speed.coerceIn(MIN_SPEED, MAX_SPEED)

        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            if (f in a.fraction..b.fraction) {
                val span = (b.fraction - a.fraction).coerceAtLeast(1e-6f)
                val t = ((f - a.fraction) / span).coerceIn(0f, 1f)
                val eased = KeyframeEvaluator.applyEasing(t, b.interpolation)
                return (a.speed + (b.speed - a.speed) * eased).coerceIn(MIN_SPEED, MAX_SPEED)
            }
        }
        return sorted.last().speed.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /**
     * Average speed over the entire clip, computed by numerical integration of the ramp curve.
     */
    fun averageSpeed(speed: SpeedSettings): Float {
        if (speed.rampPoints.isEmpty()) return speed.speed.coerceIn(MIN_SPEED, MAX_SPEED)
        var sum = 0.0
        for (i in 0 until INTEGRATION_STEPS) {
            val f = (i + 0.5f) / INTEGRATION_STEPS
            sum += speedAtFraction(speed, f)
        }
        return (sum / INTEGRATION_STEPS).toFloat().coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /**
     * Compute the effective timeline duration required to play [sourceDurationUs] at [speed].
     */
    fun computeTimelineDurationUs(sourceDurationUs: Long, speed: SpeedSettings): Long {
        val avg = averageSpeed(speed)
        return (sourceDurationUs.toDouble() / avg.toDouble()).toLong().coerceAtLeast(33_333L)
    }

    /**
     * Maps a clip-relative timeline offset [timelineOffsetUs] into absolute source timestamp in microseconds.
     * Preserves monotonicity and smoothly integrates speed ramps.
     */
    fun mapTimelineToSourceUs(
        clip: TimelineClip,
        timelineOffsetUs: Long
    ): Long {
        val dur = clip.timelineDurationUs.coerceAtLeast(1L)
        val clamped = timelineOffsetUs.coerceIn(0L, dur)
        val targetFrac = clamped.toFloat() / dur.toFloat()

        val sourceProgress = if (clip.speed.rampPoints.isEmpty()) {
            targetFrac.toDouble()
        } else {
            // Normalize cumulative integral of speed(f) over [0..targetFrac] divided by total integral [0..1]
            val totalSteps = INTEGRATION_STEPS
            val df = 1.0 / totalSteps
            var totalIntegral = 0.0
            var partialIntegral = 0.0
            for (i in 0 until totalSteps) {
                val f0 = i * df
                val f1 = (i + 1) * df
                val fMid = ((f0 + f1) * 0.5).toFloat()
                val spd = speedAtFraction(clip.speed, fMid).toDouble()
                val segArea = spd * df
                totalIntegral += segArea
                when {
                    f1 <= targetFrac -> partialIntegral += segArea
                    f0 < targetFrac -> {
                        val sub = (targetFrac - f0) / df
                        partialIntegral += segArea * sub
                    }
                }
            }
            if (totalIntegral > 1e-9) (partialIntegral / totalIntegral).coerceIn(0.0, 1.0)
            else targetFrac.toDouble()
        }

        val srcSpan = clip.sourceDurationUs
        val offset = (sourceProgress * srcSpan).toLong()
        return if (clip.speed.reverse) {
            (clip.sourceOutUs - offset).coerceIn(clip.sourceInUs, clip.sourceOutUs)
        } else {
            (clip.sourceInUs + offset).coerceIn(clip.sourceInUs, clip.sourceOutUs)
        }
    }

    /**
     * Compute adjacent source frame timestamps and interpolation blend weight for smooth slow-mo.
     */
    fun sampleFrames(
        clip: TimelineClip,
        timelineOffsetUs: Long,
        sourceFps: Float,
        overrideMode: TimeInterpolationMode? = null
    ): SlowMotionFrameSample {
        val fps = sourceFps.coerceIn(1f, 240f)
        val frameDurUs = (1_000_000.0 / fps).coerceAtLeast(1.0)
        val dur = clip.timelineDurationUs.coerceAtLeast(1L)
        val frac = (timelineOffsetUs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        val instSpeed = speedAtFraction(clip.speed, frac)
        val exactSourceUs = mapTimelineToSourceUs(clip, timelineOffsetUs)

        val relUs = (exactSourceUs - clip.sourceInUs).coerceAtLeast(0L).toDouble()
        val exactFrameIndex = relUs / frameDurUs
        val idxA = floor(exactFrameIndex).toLong()
        val rawAlpha = (exactFrameIndex - idxA).toFloat().coerceIn(0f, 1f)

        val frameAUs = (clip.sourceInUs + (idxA * frameDurUs).toLong())
            .coerceIn(clip.sourceInUs, clip.sourceOutUs)
        val frameBUs = (clip.sourceInUs + ((idxA + 1) * frameDurUs).toLong())
            .coerceIn(clip.sourceInUs, clip.sourceOutUs)

        val mode = overrideMode ?: clip.speed.interpolationMode
        val effectiveAlpha = when {
            mode == TimeInterpolationMode.FRAME_SAMPLING -> 0f
            frameAUs == frameBUs -> 0f
            // Only interpolate meaningfully when slowing down (or near fractional frame boundaries)
            instSpeed < 0.99f -> rawAlpha
            else -> 0f
        }

        return SlowMotionFrameSample(
            exactSourceUs = exactSourceUs,
            frameAUs = if (clip.speed.reverse) frameBUs else frameAUs,
            frameBUs = if (clip.speed.reverse) frameAUs else frameBUs,
            blendAlpha = effectiveAlpha,
            instantaneousSpeed = instSpeed
        )
    }

    /**
     * Built-in Premiere-style Speed Ramp presets.
     */
    fun presetMontageRamp(): List<SpeedRampPoint> = listOf(
        SpeedRampPoint(fraction = 0.0f, speed = 1.0f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.25f, speed = 2.8f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.45f, speed = 0.35f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.72f, speed = 0.35f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.88f, speed = 2.4f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 1.0f, speed = 1.0f, interpolation = KeyframeInterpolation.BEZIER)
    )

    fun presetHeroSlowMo(): List<SpeedRampPoint> = listOf(
        SpeedRampPoint(fraction = 0.0f, speed = 1.0f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.20f, speed = 0.25f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.80f, speed = 0.25f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 1.0f, speed = 1.0f, interpolation = KeyframeInterpolation.BEZIER)
    )

    fun presetJumpCutRamp(): List<SpeedRampPoint> = listOf(
        SpeedRampPoint(fraction = 0.0f, speed = 4.0f, interpolation = KeyframeInterpolation.EASE_OUT),
        SpeedRampPoint(fraction = 0.30f, speed = 0.5f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.70f, speed = 0.5f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 1.0f, speed = 4.0f, interpolation = KeyframeInterpolation.EASE_IN)
    )

    fun presetBulletDrop(): List<SpeedRampPoint> = listOf(
        SpeedRampPoint(fraction = 0.0f, speed = 2.0f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.35f, speed = 0.15f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 0.65f, speed = 0.15f, interpolation = KeyframeInterpolation.BEZIER),
        SpeedRampPoint(fraction = 1.0f, speed = 2.0f, interpolation = KeyframeInterpolation.BEZIER)
    )
}
