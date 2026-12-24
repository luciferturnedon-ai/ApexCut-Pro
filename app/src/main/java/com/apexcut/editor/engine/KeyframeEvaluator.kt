package com.apexcut.editor.engine

import com.apexcut.editor.model.Keyframe
import com.apexcut.editor.model.KeyframeInterpolation
import kotlin.math.abs

object KeyframeEvaluator {

    fun evaluate(
        keyframes: List<Keyframe>,
        fraction: Float,
        defaultValue: Float
    ): Float {
        if (keyframes.isEmpty()) return defaultValue
        val f = fraction.coerceIn(0f, 1f)
        val sorted = keyframes.sortedBy { it.fraction }
        if (f <= sorted.first().fraction) return sorted.first().value
        if (f >= sorted.last().fraction) return sorted.last().value

        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            if (f in a.fraction..b.fraction) {
                val span = (b.fraction - a.fraction).coerceAtLeast(1e-6f)
                val rawT = ((f - a.fraction) / span).coerceIn(0f, 1f)
                val easedT = applyEasing(rawT, b.interpolation)
                return a.value + (b.value - a.value) * easedT
            }
        }
        return sorted.last().value
    }

    fun applyEasing(t: Float, mode: KeyframeInterpolation): Float {
        val x = t.coerceIn(0f, 1f)
        return when (mode) {
            KeyframeInterpolation.LINEAR -> x
            KeyframeInterpolation.EASE_IN -> x * x * x
            KeyframeInterpolation.EASE_OUT -> {
                val inv = 1f - x
                1f - inv * inv * inv
            }
            KeyframeInterpolation.BEZIER -> {
                // Smooth cubic Hermite (Easy Ease)
                x * x * (3f - 2f * x)
            }
        }
    }

    fun upsert(
        list: List<Keyframe>,
        fraction: Float,
        value: Float,
        interpolation: KeyframeInterpolation = KeyframeInterpolation.BEZIER,
        tolerance: Float = 0.015f
    ): List<Keyframe> {
        val f = fraction.coerceIn(0f, 1f)
        val existingIdx = list.indexOfFirst { abs(it.fraction - f) <= tolerance }
        return if (existingIdx >= 0) {
            list.mapIndexed { idx, kf ->
                if (idx == existingIdx) kf.copy(value = value, interpolation = interpolation) else kf
            }.sortedBy { it.fraction }
        } else {
            (list + Keyframe(fraction = f, value = value, interpolation = interpolation))
                .sortedBy { it.fraction }
        }
    }

    fun removeNear(list: List<Keyframe>, fraction: Float, tolerance: Float = 0.02f): List<Keyframe> =
        list.filterNot { abs(it.fraction - fraction) <= tolerance }

    fun hasNear(list: List<Keyframe>, fraction: Float, tolerance: Float = 0.02f): Boolean =
        list.any { abs(it.fraction - fraction) <= tolerance }

    fun prevFraction(list: List<Keyframe>, current: Float): Float? =
        list.map { it.fraction }.filter { it < current - 0.005f }.maxOrNull()

    fun nextFraction(list: List<Keyframe>, current: Float): Float? =
        list.map { it.fraction }.filter { it > current + 0.005f }.minOrNull()
}
