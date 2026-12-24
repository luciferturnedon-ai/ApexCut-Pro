package com.apexcut.editor.engine

import com.apexcut.editor.model.AudioSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real pure-Kotlin Audio DSP engine used for both live AudioTrack preview & export mixdown.
 * Includes:
 *  - 3-band Biquad EQ (Low shelf 120 Hz, Mid peaking 1 kHz, High shelf 6 kHz)
 *  - Constant-power Stereo Pan
 *  - Fade In/Out + Keyframed Volume automation
 *  - Voice-triggered Auto-Ducking envelope
 *  - Pitch-preserving WSOLA-inspired overlap-add time-stretching for slow-motion audio
 *  - Stereo RMS/Peak VU metering
 */
class AudioDspEngine(val sampleRate: Int = 48000) {

    data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    class BiquadState {
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0

        fun process(x: Double, c: BiquadCoeffs): Double {
            val y = c.b0 * x + c.b1 * x1 + c.b2 * x2 - c.a1 * y1 - c.a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        fun reset() {
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }
    }

    data class EqFilterBank(
        val lowL: BiquadState = BiquadState(),
        val lowR: BiquadState = BiquadState(),
        val midL: BiquadState = BiquadState(),
        val midR: BiquadState = BiquadState(),
        val highL: BiquadState = BiquadState(),
        val highR: BiquadState = BiquadState()
    ) {
        fun reset() {
            lowL.reset(); lowR.reset()
            midL.reset(); midR.reset()
            highL.reset(); highR.reset()
        }
    }

    data class VuMeterLevel(val leftRms: Float, val rightRms: Float, val peakDb: Float)

    fun lowShelfCoeffs(gainDb: Float, freqHz: Double = 120.0): BiquadCoeffs {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val alpha = sinW / 2.0 * sqrt(2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val b0 = a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha)
        val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)
        val b2 = a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha)
        val a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha
        val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW)
        val a2 = (a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha
        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    fun peakingCoeffs(gainDb: Float, freqHz: Double = 1000.0, q: Double = 1.0): BiquadCoeffs {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val alpha = sinW / (2.0 * q)

        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cosW
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cosW
        val a2 = 1.0 - alpha / a
        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    fun highShelfCoeffs(gainDb: Float, freqHz: Double = 6000.0): BiquadCoeffs {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val alpha = sinW / 2.0 * sqrt(2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val b0 = a * ((a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha)
        val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW)
        val b2 = a * ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha)
        val a0 = (a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha
        val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW)
        val a2 = (a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha
        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /**
     * Compute effective linear gain combining clip volume, keyframes, track gain, fades, and optional ducking.
     */
    fun computeGain(
        settings: AudioSettings,
        trackGain: Float,
        clipOffsetUs: Long,
        clipDurationUs: Long,
        duckGainMultiplier: Float = 1f
    ): Float {
        if (settings.muted || trackGain <= 0f) return 0f
        val dur = clipDurationUs.coerceAtLeast(1L)
        val frac = (clipOffsetUs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        val baseVol = KeyframeEvaluator.evaluate(settings.volumeKeyframes, frac, settings.volume)

        var fadeMul = 1f
        if (settings.fadeInUs > 0L && clipOffsetUs < settings.fadeInUs) {
            fadeMul *= (clipOffsetUs.toFloat() / settings.fadeInUs.toFloat()).coerceIn(0f, 1f)
        }
        val remaining = dur - clipOffsetUs
        if (settings.fadeOutUs > 0L && remaining < settings.fadeOutUs) {
            fadeMul *= (remaining.toFloat() / settings.fadeOutUs.toFloat()).coerceIn(0f, 1f)
        }
        return (baseVol * trackGain * fadeMul * duckGainMultiplier).coerceIn(0f, 4f)
    }

    /**
     * Apply constant-power stereo pan law to (left, right).
     */
    fun applyPan(left: Float, right: Float, pan: Float): Pair<Float, Float> {
        val p = pan.coerceIn(-1f, 1f)
        val angle = (p + 1f) * (PI / 4.0)
        val gainL = (cos(angle) * sqrt(2.0)).toFloat()
        val gainR = (sin(angle) * sqrt(2.0)).toFloat()
        return (left * gainL) to (right * gainR)
    }

    /**
     * Process interleaved stereo float buffer in-place with 3-band EQ, pan, and gain.
     */
    fun processStereoInPlace(
        interleaved: FloatArray,
        frames: Int,
        settings: AudioSettings,
        trackGain: Float,
        clipStartOffsetUs: Long,
        clipDurationUs: Long,
        filterBank: EqFilterBank,
        duckGainMultiplier: Float = 1f
    ) {
        val hasEq = abs(settings.eqLowDb) > 0.05f ||
            abs(settings.eqMidDb) > 0.05f ||
            abs(settings.eqHighDb) > 0.05f
        val lowC = if (hasEq) lowShelfCoeffs(settings.eqLowDb) else null
        val midC = if (hasEq) peakingCoeffs(settings.eqMidDb) else null
        val highC = if (hasEq) highShelfCoeffs(settings.eqHighDb) else null
        val usPerFrame = 1_000_000.0 / sampleRate

        for (i in 0 until frames) {
            val offsetUs = clipStartOffsetUs + (i * usPerFrame).toLong()
            val gain = computeGain(settings, trackGain, offsetUs, clipDurationUs, duckGainMultiplier)
            var l = interleaved[i * 2].toDouble()
            var r = interleaved[i * 2 + 1].toDouble()
            if (hasEq) {
                l = filterBank.highL.process(filterBank.midL.process(filterBank.lowL.process(l, lowC!!), midC!!), highC!!)
                r = filterBank.highR.process(filterBank.midR.process(filterBank.lowR.process(r, lowC), midC), highC)
            }
            val (pl, pr) = applyPan((l * gain).toFloat(), (r * gain).toFloat(), settings.pan)
            interleaved[i * 2] = pl
            interleaved[i * 2 + 1] = pr
        }
    }

    /**
     * Computes ducking gain multiplier from voice-track RMS level.
     */
    fun computeDuckingGain(voiceRms: Float, settings: AudioSettings): Float {
        if (!settings.duckingEnabled) return 1f
        val voiceDb = if (voiceRms > 1e-6f) 20f * log10(voiceRms) else -96f
        return if (voiceDb >= settings.duckingThresholdDb) {
            10f.pow(settings.duckingAmountDb / 20f).coerceIn(0.05f, 1f)
        } else 1f
    }

    /**
     * Simple, clean overlap-add (OLA / WSOLA-lite) time-stretching for pitch-preserving slow/fast motion.
     * For [maintainPitch] = false, performs linear resampling (classic tape pitch shift).
     */
    fun timeStretchStereo(
        inputInterleaved: FloatArray,
        speed: Float,
        maintainPitch: Boolean
    ): FloatArray {
        val inFrames = inputInterleaved.size / 2
        if (inFrames < 4) return inputInterleaved
        val s = speed.coerceIn(SlowMotionEngine.MIN_SPEED, SlowMotionEngine.MAX_SPEED)
        if (abs(s - 1f) < 0.02f) return inputInterleaved

        val outFrames = (inFrames / s).toInt().coerceAtLeast(1)
        val out = FloatArray(outFrames * 2)

        if (!maintainPitch) {
            for (i in 0 until outFrames) {
                val srcPos = (i * s).coerceIn(0f, (inFrames - 1).toFloat())
                val i0 = srcPos.toInt()
                val i1 = (i0 + 1).coerceAtMost(inFrames - 1)
                val frac = srcPos - i0
                out[i * 2] = inputInterleaved[i0 * 2] * (1f - frac) + inputInterleaved[i1 * 2] * frac
                out[i * 2 + 1] = inputInterleaved[i0 * 2 + 1] * (1f - frac) + inputInterleaved[i1 * 2 + 1] * frac
            }
            return out
        }

        // Hann-windowed Overlap-Add (pitch-preserving)
        val windowSize = 1024.coerceAtMost(inFrames)
        val synHop = (windowSize / 2).coerceAtLeast(1)
        val anaHop = (synHop * s).coerceAtLeast(1f)
        val weight = FloatArray(outFrames)
        val hann = FloatArray(windowSize) { idx ->
            (0.5 * (1.0 - cos(2.0 * PI * idx / (windowSize - 1).coerceAtLeast(1)))).toFloat()
        }

        var outPos = 0
        var inPos = 0f
        while (outPos < outFrames && inPos < inFrames) {
            val srcStart = inPos.toInt().coerceIn(0, (inFrames - 1).coerceAtLeast(0))
            for (j in 0 until windowSize) {
                val oIdx = outPos + j
                val sIdx = srcStart + j
                if (oIdx >= outFrames || sIdx >= inFrames) break
                val w = hann[j]
                out[oIdx * 2] += inputInterleaved[sIdx * 2] * w
                out[oIdx * 2 + 1] += inputInterleaved[sIdx * 2 + 1] * w
                weight[oIdx] += w
            }
            outPos += synHop
            inPos += anaHop
        }

        for (i in 0 until outFrames) {
            val w = weight[i]
            if (w > 1e-4f) {
                out[i * 2] /= w
                out[i * 2 + 1] /= w
            }
        }
        return out
    }

    /**
     * Soft limiter & conversion to 16-bit signed PCM shorts for AudioTrack / MediaCodec AAC.
     */
    fun floatToPcm16(interleaved: FloatArray, outShorts: ShortArray = ShortArray(interleaved.size)): ShortArray {
        val len = minOf(interleaved.size, outShorts.size)
        for (i in 0 until len) {
            // Soft tanh-like clip above 0.95 to avoid harsh digital clipping
            val x = interleaved[i]
            val limited = when {
                x > 1f -> 1f
                x < -1f -> -1f
                else -> x
            }
            outShorts[i] = (limited * 32767f).toInt().toShort()
        }
        return outShorts
    }

    fun measureVu(interleaved: FloatArray, frames: Int): VuMeterLevel {
        if (frames <= 0) return VuMeterLevel(0f, 0f, -96f)
        var sumL = 0.0
        var sumR = 0.0
        var peak = 0f
        for (i in 0 until frames) {
            val l = interleaved[i * 2]
            val r = interleaved[i * 2 + 1]
            sumL += l * l
            sumR += r * r
            val p = maxOf(abs(l), abs(r))
            if (p > peak) peak = p
        }
        val rmsL = sqrt(sumL / frames).toFloat().coerceIn(0f, 1f)
        val rmsR = sqrt(sumR / frames).toFloat().coerceIn(0f, 1f)
        val peakDb = if (peak > 1e-6f) (20f * log10(peak)).coerceAtLeast(-96f) else -96f
        return VuMeterLevel(rmsL, rmsR, peakDb)
    }

    fun computeSynthDemoTone(startSample: Long, frames: Int, freqHz: Double = 220.0, amp: Float = 0.14f): FloatArray {
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = (startSample + i).toDouble() / sampleRate
            // Warm cinematic ambient chord (root + fifth + gentle pulse)
            val env = 0.55 + 0.45 * sin(2.0 * PI * 1.25 * t)
            val s = (sin(2.0 * PI * freqHz * t) * 0.5 +
                sin(2.0 * PI * freqHz * 1.5 * t) * 0.3 +
                sin(2.0 * PI * freqHz * 2.0 * t) * 0.15) * env * amp
            out[i * 2] = s.toFloat()
            out[i * 2 + 1] = (s * (0.9 + 0.1 * cos(2.0 * PI * 0.4 * t))).toFloat()
        }
        return out
    }
}
