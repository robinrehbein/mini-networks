package com.mininetworks.game.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FixedStepTest {

    @Test
    fun runsOneTickPerWholeStepAndCarriesRemainder() {
        val clock = FixedStep()
        val ticks = mutableListOf<Float>()
        assertEquals(0, clock.advance(0.01f) { ticks += it })
        assertEquals(1, clock.advance(0.01f) { ticks += it })
        assertEquals(listOf(FixedStep.FIXED_DT), ticks)
        assertEquals(0.02f - FixedStep.FIXED_DT, clock.accumulator, 1e-6f)
    }

    @Test
    fun capsTicksPerFrameAndDropsBacklog() {
        val clock = FixedStep()
        var n = 0
        assertEquals(FixedStep.MAX_STEPS_PER_FRAME, clock.advance(1f) { n++ })
        assertEquals(FixedStep.MAX_STEPS_PER_FRAME, n)
        assertTrue("backlog is dropped", clock.accumulator < FixedStep.FIXED_DT)
    }

    @Test
    fun simulationIsIndependentOfFrameRate() {
        fun run(frame: Float): World {
            val w = World(seed = 7L)
            val clock = FixedStep()
            var ticks = 0
            while (ticks < 1800) clock.advance(frame) { if (ticks < 1800) { w.update(it); ticks++ } }
            return w
        }
        val a = run(1f / 60f)
        val b = run(1f / 23f)
        assertEquals(a.time, b.time, 0f)
        assertEquals(a.delivered, b.delivered)
        assertEquals(a.nodes.map { it.toString() }, b.nodes.map { it.toString() })
    }

    @Test
    fun ignoresNegativeFrameTime() {
        val clock = FixedStep()
        assertEquals(0, clock.advance(-1f) {})
        assertEquals(0f, clock.accumulator, 0f)
    }

    @Test
    fun doubleSpeedRunsTwiceAsManyFixedStepsAtSixtyThirtyAndTwentyFps() {
        for (fps in listOf(60, 30, 20)) {
            val frame = 1f / fps
            val slow = FixedStep()
            val fast = FixedStep()
            val slowDts = mutableListOf<Float>()
            val fastDts = mutableListOf<Float>()
            repeat(fps * 10) { slow.advance(frame) { slowDts += it } }
            repeat(fps * 5) { fast.advance(frame, speed = 2) { fastDts += it } }
            val slowTotal = slowDts.size + slow.accumulator / FixedStep.FIXED_DT
            val fastTotal = fastDts.size + fast.accumulator / FixedStep.FIXED_DT
            assertEquals("same simulated steps at $fps fps", slowTotal, fastTotal, 1e-3f)
            assertEquals("2x reaches 600 steps in 5s at $fps fps", 600, fastDts.size)
            assertTrue("always fixed dt at $fps fps", fastDts.all { it == FixedStep.FIXED_DT })
        }
    }

    @Test
    fun doubleSpeedMatchesNormalSpeedSimulationDeterministically() {
        fun run(frame: Float, speed: Int, frames: Int): World {
            val w = World(seed = 7L)
            val clock = FixedStep()
            repeat(frames) { clock.advance(frame, speed = speed) { w.update(it) } }
            return w
        }
        val normal = run(1f / 30f, speed = 1, frames = 600)
        val fast = run(1f / 30f, speed = 2, frames = 300)
        assertEquals(normal.time, fast.time, 0f)
        assertEquals(normal.delivered, fast.delivered)
        assertEquals(normal.nodes.map { it.toString() }, fast.nodes.map { it.toString() })
    }

    @Test
    fun doubleSpeedCapsTicksPerFrameAndDropsBacklog() {
        val clock = FixedStep()
        var n = 0
        val ran = clock.advance(1f, speed = 2) { n++ }
        assertEquals(FixedStep.MAX_STEPS_PER_FRAME * 2, ran)
        assertEquals(FixedStep.MAX_STEPS_PER_FRAME * 2, n)
        assertTrue("backlog is dropped", clock.accumulator < FixedStep.FIXED_DT)
    }

    @Test
    fun doubleSpeedTreatsNonPositiveSpeedAsOne() {
        val clock = FixedStep()
        assertEquals(1, clock.advance(FixedStep.FIXED_DT, speed = 0) {})
        assertEquals(1, clock.advance(FixedStep.FIXED_DT, speed = -3) {})
    }
}
