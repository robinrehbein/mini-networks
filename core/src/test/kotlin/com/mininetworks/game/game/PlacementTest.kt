package com.mininetworks.game.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Why a router cannot go somewhere ([World.placeError]) and picking an uncabled router up again ([World.pickUp]). */
@OptIn(DebugApi::class)
class PlacementTest {

    /** The river town grid, all dry; its unlocked block is x 8..23, y 5..14. */
    private fun world() = World(seed = 1L, spawnInitialNodes = false).also { w ->
        for (row in w.water) row.fill(false)
    }

    @Test
    fun placeErrorsNameTheReason() {
        val w = world()
        w.setTerrain(10, 10, Terrain.WATER)
        w.addClient(Device.PC, 11, 11)
        assertEquals(PlaceError.TERRAIN, w.placeError(NodeKind.ROUTER, 10, 10))
        assertEquals(PlaceError.OCCUPIED, w.placeError(NodeKind.ROUTER, 11, 11))
        assertEquals(PlaceError.LOCKED, w.placeError(NodeKind.ROUTER, 0, 0))
        assertEquals("no access point in stock", PlaceError.NO_STOCK, w.placeError(NodeKind.ACCESS_POINT, 12, 12))
        assertNull(w.placeError(NodeKind.ROUTER, 12, 12))
        repeat(w.routersAvailable) { assertNotNull(w.placeRouter(12 + it, 6)) }
        assertEquals(PlaceError.NO_STOCK, w.placeError(NodeKind.ROUTER, 12, 12))
    }

    @Test
    fun uncabledRouterGoesBackIntoStock() {
        val w = world()
        val pc = w.addClient(Device.PC, 10, 8)
        val mail = w.addServer(Service.MAIL, 15, 8)
        val stock = w.routersAvailable
        val router = w.placeRouter(12, 8)!!
        assertEquals(PickUpError.NOT_A_ROUTER, w.pickUpError(pc))
        w.connect(pc, router, CableType.ISDN)
        assertEquals(PickUpError.HAS_CABLES, w.pickUpError(router))
        w.removeCable(w.cableBetween(pc, router)!!)
        assertNull(w.pickUpError(router))
        assertTrue(w.pickUp(router))
        assertEquals(stock, w.routersAvailable)
        assertFalse(router in w.nodes)
        assertTrue("the cell is free again", w.isFree(12, 8))
        assertTrue("routing still works after the node list shrank", w.connect(pc, mail, CableType.ISDN))
        assertNotNull(w.routeFor(pc, Service.MAIL))
        assertFalse("only once", w.pickUp(router))
    }

    @Test
    fun routerWithIncidentStays() {
        val w = world()
        val router = w.placeRouter(12, 8)!!
        w.announcePowerOutage(router)
        assertEquals(PickUpError.INCIDENT, w.pickUpError(router))
    }

    @Test
    fun pickingUpFiveGhzAccessPointRefundsTheUpgradeCost() {
        val w = world()
        w.jumpToWeek(RadioType.WLAN.unlockWeek)
        w.grant(50, extraAccessPoints = 2)
        val pc = w.addClient(Device.PC, 10, 8)
        val startBudget = w.budget
        val startStock = w.accessPointsAvailable

        // Unupgraded 2.4 GHz access point: picking up gives back stock only, no extra budget.
        val plain = w.placeRadio(RadioType.WLAN, 12, 8)!!
        assertTrue(w.pickUp(plain))
        assertEquals(startBudget, w.budget)
        assertEquals(startStock, w.accessPointsAvailable)

        // 5 GHz access point without cables: picking up returns both stock and the 6-budget upgrade cost.
        val fast = w.placeRadio(RadioType.WLAN, 12, 8)!!
        assertTrue(w.upgradeTo5Ghz(fast))
        assertEquals(startBudget - Wifi.UPGRADE_5_GHZ_COST, w.budget)

        // While cabled or under an incident, pick-up is refused and gives no refund.
        assertTrue(w.connect(pc, fast, CableType.DSL))
        val cabledBudget = w.budget
        assertFalse(w.pickUp(fast))
        assertEquals(cabledBudget, w.budget)
        w.removeCable(w.cableBetween(pc, fast)!!)
        assertEquals(startBudget - Wifi.UPGRADE_5_GHZ_COST, w.budget)

        assertTrue(w.pickUp(fast))
        assertEquals("picking up a 5 GHz AP costs nothing", startBudget, w.budget)
        assertEquals(startStock, w.accessPointsAvailable)
        assertFalse("picking up the same AP twice fails and refunds nothing", w.pickUp(fast))
        assertEquals(startBudget, w.budget)

        // A 5 GHz AP saved and restored still refunds its 6 budget when picked up.
        val savedAp = w.placeRadio(RadioType.WLAN, 12, 8)!!
        assertTrue(w.upgradeTo5Ghz(savedAp))
        val restored = Save.decode(Save.encode(w))!!
        val restoredAp = restored.nodes.single { it.kind == NodeKind.ACCESS_POINT }
        assertTrue(restoredAp.fiveGhz)
        assertTrue(restored.pickUp(restoredAp))
        assertEquals(startBudget, restored.budget)
        assertEquals(startStock, restored.accessPointsAvailable)

        // An incident still blocks pick-up of a 5 GHz AP.
        w.announcePowerOutage(savedAp)
        assertFalse(w.pickUp(savedAp))
        assertEquals(startBudget - Wifi.UPGRADE_5_GHZ_COST, w.budget)
    }

    /** A tower built later sends with a newer generation: picking an old one up would upgrade it for free. */
    @Test
    fun aCellTowerStaysWhereItIs() {
        val w = world()
        w.jumpToWeek(RadioType.CELL.unlockWeek)
        w.grant(0, extraCellTowers = 1)
        val tower = w.placeRadio(RadioType.CELL, 12, 8)!!
        assertEquals(PickUpError.NOT_A_ROUTER, w.pickUpError(tower))
        assertFalse(w.pickUp(tower))
    }

    /** Packets that already passed a router keep it in their route; once it is gone, the save must still load. */
    @Test
    fun aGameSavedAfterAPickUpStillLoads() {
        val w = world()
        w.grant(200, extraRouters = 2)
        val pc = w.addClient(Device.PC, 10, 8)
        val near = w.placeRouter(12, 8)!!
        val far = w.placeRouter(14, 8)!!
        val server = w.addServer(Service.MAIL, 17, 8)
        assertTrue(w.connect(pc, near, CableType.ISDN) && w.connect(near, far, CableType.ISDN) && w.connect(far, server, CableType.ISDN))
        pc.pending.addLast(Service.MAIL)
        var passed = 0
        repeat(240) {
            w.update(1f / 60f)
            val copy = Save.decode(Save.encode(w))!!
            val router = copy.nodes.first { it.kind == NodeKind.ROUTER }
            for (c in copy.cables.filter { it.connects(router) }) copy.removeCable(c)
            if (copy.packets.any { router in it.route }) passed++
            assertTrue(copy.pickUp(router))
            assertNotNull("frame $it", Save.decode(Save.encode(copy)))
        }
        assertTrue("some packet was past the router", passed > 0)
    }
}
