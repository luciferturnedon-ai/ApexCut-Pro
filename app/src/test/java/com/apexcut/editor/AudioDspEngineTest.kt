package com.apexcut.editor

import com.apexcut.editor.engine.AudioDspEngine
import com.apexcut.editor.model.AudioSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioDspEngineTest {

    @Test
    fun fadesAndMuteComputeExpectedGain() {
        val dsp = AudioDspEngine(48000)
        val settings = AudioSettings(volume = 1f, fadeInUs = 1_000_000L, fadeOutUs = 1_000_000L)
        assertEquals(0f, dsp.computeGain(settings, 1f, 0L, 4_000_000L), 0.01f)
        assertEquals(0.5f, dsp.computeGain(settings, 1f, 500_000L, 4_000_000L), 0.02f)
        assertEquals(1f, dsp.computeGain(settings, 1f, 2_000_000L, 4_000_000L), 0.01f)
        assertEquals(0.5f, dsp.computeGain(settings, 1f, 3_500_000L, 4_000_000L), 0.02f)
        assertEquals(0f, dsp.computeGain(settings.copy(muted = true), 1f, 2_000_000L, 4_000_000L), 0.001f)
    }

    @Test
    fun constantPowerPanPreservesEnergy() {
        val dsp = AudioDspEngine(48000)
        val (lCenter, rCenter) = dsp.applyPan(1f, 1f, 0f)
        assertEquals(lCenter, rCenter, 0.001f)
        assertEquals(1f, lCenter, 0.02f)

        val (lHard, rHard) = dsp.applyPan(1f, 1f, -1f)
        assertTrue(lHard > 1.3f)
        assertTrue(abs(rHard) < 0.01f)
    }

    @Test
    fun duckingAttenuatesWhenVoiceCrossesThreshold() {
        val dsp = AudioDspEngine(48000)
        val s = AudioSettings(duckingEnabled = true, duckingThresholdDb = -20f, duckingAmountDb = -12f)
        val quiet = dsp.computeDuckingGain(0.01f, s) // -40 dB
        val loud = dsp.computeDuckingGain(0.3f, s)   // ~-10 dB
        assertEquals(1f, quiet, 0.001f)
        assertTrue(loud < 0.3f)
    }

    @Test
    fun wsolaTimeStretchExtendsDurationForHalfSpeedSlowMo() {
        val dsp = AudioDspEngine(48000)
        val input = dsp.computeSynthDemoTone(0L, 2048, 220.0, 0.25f)
        val stretched = dsp.timeStretchStereo(input, speed = 0.5f, maintainPitch = true)
        assertEquals(4096 * 2, stretched.size)
        val vu = dsp.measureVu(stretched, 4096)
        assertTrue(vu.leftRms > 0.01f)
    }
}
