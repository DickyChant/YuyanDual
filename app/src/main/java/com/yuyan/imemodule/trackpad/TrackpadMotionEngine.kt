package com.yuyan.imemodule.trackpad

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Pure-Kotlin motion engine for both:
 *  - Pointer mode: velocity-accelerated delta scaling + display-bounds clamping.
 *  - Text-cursor mode: smooth 2D residual accumulator emitting discrete DPAD ticks.
 */
class TrackpadMotionEngine {
    var pointerX: Float = 0f
        private set
    var pointerY: Float = 0f
        private set

    private var cursorAccumX: Float = 0f
    private var cursorAccumY: Float = 0f

    fun resetPointer(centerX: Float, centerY: Float) {
        pointerX = centerX
        pointerY = centerY
    }

    fun resetCursorAccumulator() {
        cursorAccumX = 0f
        cursorAccumY = 0f
    }

    /**
     * Applies velocity-based acceleration to a raw touch delta and clamps the result
     * inside [0..maxWidth-1] x [0..maxHeight-1].
     *
     * @param sensitivity user setting in [5..40], default 16 (~1.6x base gain)
     * @param dtMs elapsed milliseconds since previous sample
     */
    fun applyPointerDelta(
        dx: Float,
        dy: Float,
        dtMs: Long,
        sensitivity: Int,
        maxWidth: Int,
        maxHeight: Int
    ): Pair<Float, Float> {
        val baseGain = (sensitivity.coerceIn(5, 40) / 10f)
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val safeDt = dtMs.coerceIn(4L, 64L).toFloat()
        val speedPxPerMs = dist / safeDt
        // Gentle acceleration curve: precision at slow speed, fast traversal on flicks
        val accel = when {
            speedPxPerMs < 0.25f -> 0.8f
            speedPxPerMs < 0.8f -> 1.0f + (speedPxPerMs - 0.25f) * 1.1f
            else -> (1.6f + (speedPxPerMs - 0.8f) * 0.65f).coerceAtMost(2.8f)
        }
        val gain = baseGain * accel
        val maxX = (maxWidth - 1).coerceAtLeast(1).toFloat()
        val maxY = (maxHeight - 1).coerceAtLeast(1).toFloat()
        pointerX = (pointerX + dx * gain).coerceIn(0f, maxX)
        pointerY = (pointerY + dy * gain).coerceIn(0f, maxY)
        return pointerX to pointerY
    }

    data class CursorTicks(val stepsX: Int, val stepsY: Int)

    /**
     * Accumulates 2D finger drag into discrete horizontal/vertical text-cursor steps.
     * Uses axis-damping when moving predominantly along one axis to avoid accidental line jumps.
     */
    fun accumulateCursorDrag(
        dx: Float,
        dy: Float,
        stepPxX: Float,
        stepPxY: Float
    ): CursorTicks {
        val safeX = stepPxX.coerceAtLeast(6f)
        val safeY = stepPxY.coerceAtLeast(10f)
        // Dampen minor cross-axis wobble when dragging strongly horizontally or vertically
        val effDx = if (abs(dy) > abs(dx) * 2.2f) dx * 0.25f else dx
        val effDy = if (abs(dx) > abs(dy) * 2.2f) dy * 0.25f else dy
        cursorAccumX += effDx
        cursorAccumY += effDy

        var stepsX = 0
        var stepsY = 0
        while (abs(cursorAccumX) >= safeX) {
            val dir = sign(cursorAccumX).toInt()
            stepsX += dir
            cursorAccumX -= dir * safeX
        }
        while (abs(cursorAccumY) >= safeY) {
            val dir = sign(cursorAccumY).toInt()
            stepsY += dir
            cursorAccumY -= dir * safeY
        }
        return CursorTicks(stepsX, stepsY)
    }
}
