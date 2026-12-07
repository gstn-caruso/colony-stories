package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.map.Cell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class ColonyRaidTest {
    @Test
    fun troopsDamageEachBuildingOnceOnApproachAndThenStrikeThePost() {
        val post = building(1, BuildingType.TRADE_POST, Cell(5, 4))
        val wall = building(2, BuildingType.WALL, Cell(4, 0))
        val plan = building(3, BuildingType.WALL, Cell(6, 0)).copy(complete = false)
        val floor = building(4, BuildingType.STONE_FLOOR, Cell(5, 0))
        val colony = ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), listOf(post, wall, plan, floor), emptyList())
        val buildings = ColonyBuildings(colony, 12, 9)
        val raid = ColonyRaid(12, 9, { !buildings.blocks(it) }, buildings)
        var nextId = 5L
        val mobilized = TradeConflict(
            tension = TradeConflict.Tension.MOBILIZED,
            raid = TradeConflict.Raid(post.id, mobilizedAt = 1, entersAt = 2),
            juncoDispatches = 3,
        )

        val entered = raid.advance(mobilized, 2, { nextId++ }) { _, _ -> false }
        assertEquals(setOf(wall.id), entered.raid?.proximityDamaged)
        assertEquals(9_000, buildings.requireSite(wall.id).condition)
        assertEquals(10_000, buildings.requireSite(plan.id).condition)
        assertEquals(10_000, buildings.requireSite(floor.id).condition)

        var approaching = entered
        for (tick in 3L..5L) approaching = raid.advance(approaching, tick, { nextId++ }) { _, _ -> false }
        assertEquals(setOf(wall.id, post.id), approaching.raid?.proximityDamaged)
        assertEquals(9_000, buildings.requireSite(post.id).condition)
        for (tick in 6L..17L) approaching = raid.advance(approaching, tick, { nextId++ }) { _, _ -> false }
        assertEquals(8_000, buildings.requireSite(post.id).condition)
        assertEquals(9_000, buildings.requireSite(wall.id).condition)
        assertEquals(setOf(wall.id, post.id), approaching.raid?.proximityDamaged)
    }

    private fun building(id: Long, type: BuildingType, cell: Cell): Building =
        Building(id, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
}
