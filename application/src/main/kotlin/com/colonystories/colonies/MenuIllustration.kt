package com.colonystories.colonies

import com.colonystories.UseCase
import com.colonystories.economy.internal.ItemStack
import com.colonystories.economy.internal.Resource
import com.colonystories.simulation.BuildingType
import com.colonystories.simulation.Cell
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.Companion.FULL_CONDITION
import com.colonystories.simulation.ColonySnapshot.Job
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState

internal class MenuIllustration : UseCase<Unit, WorldSnapshot> {
    override fun execute(input: Unit): WorldSnapshot {
        val base = WorldState.newColony("Bosque", 113).snapshot()
        val cabin = Building(3, BuildingType.CABIN, Cell(35, 32), 0, true, 0, 0, FULL_CONDITION)
        val depot = Building(4, BuildingType.DEPOT, Cell(39, 27), 1, true, 0, 0, FULL_CONDITION)
        val buildings = listOf(cabin, depot)
        val trees = checkNotNull(base.colony).trees.toMutableMap()
        for (building in buildings) {
            for (cell in building.layout().footprint) trees.remove(cell)
        }
        val people =
            listOf(
                Colonist(1, "Alba", Cell(35, 30), Role.FREE, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(39, 32), Role.HAUL, 3, Job.IDLE),
            )
        val colony =
            ColonySnapshot(
                trees = trees,
                bushes = emptyMap(),
                piles =
                    mapOf(
                        Cell(40, 29) to ItemStack(Resource.WOOD, 7),
                        Cell(41, 29) to ItemStack(Resource.WOOD, 4),
                    ),
                stockpiles = emptyMap(),
                buildings = buildings,
                colonists = people,
            )
        return WorldSnapshot(
            base.name,
            0,
            5,
            base.generationSeed,
            base.randomState,
            1,
            base.map,
            emptyList(),
            colony,
        )
    }
}
