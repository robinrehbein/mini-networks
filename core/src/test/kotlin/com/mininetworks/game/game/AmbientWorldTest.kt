package com.mininetworks.game.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ambient background animation for the menu's demo town: packets move, nothing else changes. */
@OptIn(DebugApi::class)
class AmbientWorldTest {
    @Test
    fun packetsMoveWithoutChangingStatsTimeOrOverload() {
        val w = World(cols = 16, rows = 10, seed = 4L, spawnInitialNodes = false)
        for (row in w.water) row.fill(false)
        w.grant(100)
        val mail = w.addServer(Service.MAIL, 2, 2)
        val pc = w.addClient(Device.PC, 8, 2)
        assertTrue(w.connect(pc, mail, CableType.ISDN))
        val lonely = w.addClient(Device.PHONE, 2, 6)
        repeat(World.Tuning.MAX_PENDING) { lonely.pending.addLast(Service.CALL) }

        val timeBefore = w.time
        val weekBefore = w.week
        val deliveredBefore = w.delivered
        val deliveredByBefore = w.counters.deliveredBy.clone()
        val nodesBefore = w.nodes.size
        val cues = SoundCues()
        cues.poll(w)

        // Seed a request and run several seconds of ambient traffic.
        pc.pending.addLast(Service.MAIL)
        var sawPacketMoving = false
        repeat(60 * 10) {
            val prev = w.packets.map { it.progress }
            w.updateAmbient(1f / 60f)
            if (w.packets.isNotEmpty() && w.packets.map { it.progress } != prev) sawPacketMoving = true
        }

        assertTrue("packets should travel along cables", sawPacketMoving)
        assertEquals("time stands still", timeBefore, w.time, 0f)
        assertEquals("week stands still", weekBefore, w.week)
        assertEquals("delivered counter unchanged", deliveredBefore, w.delivered)
        assertTrue("per-service counters unchanged", deliveredByBefore.contentEquals(w.counters.deliveredBy))
        assertEquals("no new nodes spawn", nodesBefore, w.nodes.size)
        assertFalse("never ends the game", w.gameOver)
        assertTrue("no reward offer opens", w.rewardOffer == null)
        assertTrue("no client accumulates overload", w.nodes.all { it.overload == 0f })
        assertTrue("no sound cues emitted", cues.poll(w).isEmpty())
    }
}
