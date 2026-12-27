package com.yuyan.imemodule.trackpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadMotionEngineTest {

    @Test
    fun pointerMovementScalesAndClampsWithinDisplayBounds() {
        val engine = TrackpadMotionEngine()
        engine.resetPointer(100f, 100f)

        val (x1, y1) = engine.applyPointerDelta(
            dx = 20f,
            dy = -10f,
            dtMs = 16L,
            sensitivity = 16,
            maxWidth = 1920,
            maxHeight = 1080
        )
        assertTrue("Expected positive X advance, got $x1", x1 > 120f)
        assertTrue("Expected negative Y advance, got $y1", y1 < 90f)

        // Extreme delta should clamp cleanly to [0..width-1] x [0..height-1]
        val (clampedX, clampedY) = engine.applyPointerDelta(
            dx = 50_000f,
            dy = -50_000f,
            dtMs = 10L,
            sensitivity = 40,
            maxWidth = 1920,
            maxHeight = 1080
        )
        assertEquals(1919f, clampedX, 0.01f)
        assertEquals(0f, clampedY, 0.01f)
    }

    @Test
    fun pointerFastFlickAcceleratesMoreThanSlowMove() {
        val slowEngine = TrackpadMotionEngine().apply { resetPointer(500f, 500f) }
        val fastEngine = TrackpadMotionEngine().apply { resetPointer(500f, 500f) }

        val (slowX, _) = slowEngine.applyPointerDelta(10f, 0f, dtMs = 60L, sensitivity = 16, maxWidth = 1920, maxHeight = 1080)
        val (fastX, _) = fastEngine.applyPointerDelta(10f, 0f, dtMs = 5L, sensitivity = 16, maxWidth = 1920, maxHeight = 1080)

        assertTrue("Fast flick ($fastX) should travel farther than slow move ($slowX)", fastX > slowX)
    }

    @Test
    fun cursorAccumulatorEmitsDiscreteStepsAndDampensCrossAxis() {
        val engine = TrackpadMotionEngine()
        // Horizontal drag with slight vertical wobble should emit X steps and 0 Y steps
        val t1 = engine.accumulateCursorDrag(dx = 20f, dy = 4f, stepPxX = 16f, stepPxY = 24f)
        assertEquals(1, t1.stepsX)
        assertEquals(0, t1.stepsY)

        // Residual 4px + 14px = 18px -> 1 more step
        val t2 = engine.accumulateCursorDrag(dx = 14f, dy = 0f, stepPxX = 16f, stepPxY = 24f)
        assertEquals(1, t2.stepsX)
        assertEquals(0, t2.stepsY)

        // Negative vertical drag emits negative Y steps
        val t3 = engine.accumulateCursorDrag(dx = 0f, dy = -50f, stepPxX = 16f, stepPxY = 24f)
        assertEquals(0, t3.stepsX)
        assertEquals(-2, t3.stepsY)
    }
}
