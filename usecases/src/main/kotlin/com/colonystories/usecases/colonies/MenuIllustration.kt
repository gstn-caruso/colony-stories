package com.colonystories.usecases.colonies

import com.colonystories.usecases.UseCase
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Companion.FULL_CONDITION
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.content.InitialContent

/** Prepara la escena fija que el menú dibuja con el mismo mapa que una partida. */
internal class MenuIllustration(private val content: InitialContent) : UseCase<Unit, WorldSnapshot> {
    override fun execute(input: Unit): WorldSnapshot {
        val base = WorldState.newColony("Bosque", 113, content.load()).snapshot()
        val cabin = Building(3, BuildingType.CABIN, Cell(35, 32), 0, true, 0, 0, FULL_CONDITION, definition = base.catalog.buildings.getValue(BuildingType.CABIN))
        val depot = Building(4, BuildingType.DEPOT, Cell(39, 27), 1, true, 0, 0, FULL_CONDITION, definition = base.catalog.buildings.getValue(BuildingType.DEPOT))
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
            base.catalog,
        )
    }
}
