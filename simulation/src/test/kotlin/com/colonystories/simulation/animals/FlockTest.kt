package com.colonystories.simulation.animals

import com.colonystories.simulation.animals.HenSnapshot.Instinct
import com.colonystories.simulation.animals.HenSnapshot.Reason
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class FlockTest {
    @Test
    fun theStartingClearingHasGrassAndBareSoilAcrossSeeds() {
        for (seed in listOf(0L, 1L, 42L, 113L, Long.MIN_VALUE)) {
            val world = WorldState.newColony("Claro", seed)
            val cells = (29..35).flatMap { x -> (30..34).map { y -> Cell(x, y) } }
            assertTrue(cells.count { world.colony().forageAt(it) == 3 } >= 4)
            assertTrue(cells.count { world.colony().forageAt(it) == 1 } >= 2)
            assertEquals(0, world.colony().forageAt(Cell(32, 32)))
        }
    }

    @Test
    fun constructionPlantingStorageAndPilesCoverForage() {
        val pile = Cell(2, 2)
        val crop = Cell(3, 2)
        val stockpile = Cell(4, 2)
        val floor = finished(3, BuildingType.WOOD_FLOOR, Cell(5, 2))
        val wall = finished(4, BuildingType.WALL, Cell(6, 2))
        val world = fixture(
            WorldMap(14, 12, Terrain.GRASS), listOf(floor, wall), emptyList(),
            piles = mapOf(pile to ItemStack(Resource.WOOD, 3)),
        )
        assertTrue(world.colony().plant(crop, FoodPlot.Kind.VEGETABLE))
        assertTrue(world.colony().addStockpile(stockpile, Stockpile.FOOD))
        for (cell in listOf(pile, crop, stockpile, floor.origin, wall.origin)) {
            assertEquals(0, world.colony().forageAt(cell), cell.toString())
        }
        assertEquals(3, world.colony().forageAt(Cell(7, 2)))
    }

    @Test
    fun hensForageUntilGroundIsEmptyThenRoostAndOnlyClearGroundRegrows() {
        val coop = finished(3, BuildingType.COOP, Cell(3, 4))
        val layout = coop.layout()
        val soil = checkNotNull(layout.approach)
        val grass = soil.plus(0, -1)
        val map = WorldMap(14, 12, Terrain.SAND)
        map.setTerrain(soil.x, soil.y, Terrain.SOIL)
        map.setTerrain(grass.x, grass.y, Terrain.GRASS)
        val hens = layout.inside.mapIndexed { index, cell -> HenSnapshot(10L + index, cell, coop.id, hunger = 100) }
        val world = fixture(map, listOf(coop), hens, doors = mapOf(coop.id to DoorState.CLOSED))

        world.advanceTicks(6)
        assertTrue(world.hens().all { it.position in layout.inside && it.eatenToday == 0 })
        assertTrue(world.colony().setDoorOpen(coop.id, true))
        until(world) { world.hens().sumOf { it.eatenToday } == 4 }
        assertEquals(0, world.colony().forageAt(soil))
        assertEquals(0, world.colony().forageAt(grass))
        assertTrue(world.hens().all { it.position !in layout.footprint })
        assertTrue(world.snapshot().map.groundWear.isEmpty())

        until(world) { world.hens().none { it.position == layout.door } }
        assertTrue(world.colony().setDoorOpen(coop.id, false))
        until(world) { world.hens().all { it.instinct == Instinct.REST && it.reason == Reason.NIGHT_OUTSIDE } }
        assertTrue(world.hens().all { it.position !in layout.footprint })
        assertTrue(world.colony().setDoorOpen(coop.id, true))
        until(world) { world.hens().all { it.position == layout.inside.last() } }
        assertTrue(world.colony().setDoorOpen(coop.id, false))

        assertTrue(world.colony().addStockpile(grass, Stockpile.FOOD))
        world.advanceTicks(80 - world.snapshot().tick)
        assertEquals(1, world.colony().forageAt(soil))
        assertEquals(0, world.colony().forageAt(grass))
        assertEquals(3, world.snapshot().colony!!.forageConsumed[grass])
        assertTrue(world.colony().removeStockpile(grass))
        assertEquals(0, world.colony().forageAt(grass))
        world.advanceTicks(WorldCalendar.TICKS_PER_DAY.toLong())
        assertEquals(1, world.colony().forageAt(grass))
    }

    @Test
    fun terrainWallsAndClosedDoorsCutOffFoodAndOpeningAccessReplansImmediately() {
        for (barrier in listOf(null, BuildingType.WALL, BuildingType.DOOR)) {
            val map = WorldMap(12, 8, Terrain.WATER)
            val gap = Cell(4, 2)
            val food = Cell(6, 2)
            for (x in 1..6) map.setTerrain(x, 2, Terrain.SAND)
            map.setTerrain(food.x, food.y, Terrain.GRASS)
            val site = barrier?.let { finished(3, it, gap) }
            if (site == null) map.setTerrain(gap.x, gap.y, Terrain.WATER)
            val doors = if (barrier == BuildingType.DOOR) mapOf(3L to DoorState.CLOSED) else emptyMap()
            val hen = HenSnapshot(10, Cell(3, 2), hunger = 90)
            val people = listOf(worker(1, Cell(1, 2)), worker(2, Cell(2, 2)))
            val world = fixture(map, listOfNotNull(site), listOf(hen), people, doors)
            world.advanceTicks(7)
            assertEquals(0, world.hens().single().eatenToday, barrier.toString())
            assertEquals(Reason.NO_FORAGE, world.hens().single().reason, barrier.toString())
            assertTrue(world.hens().single().position.x < gap.x, barrier.toString())

            when (barrier) {
                null -> world.schedule(8, WorldCommand.SetTerrain(gap.x, gap.y, Terrain.SAND))
                BuildingType.DOOR -> assertTrue(world.colony().setDoorOpen(3, true))
                else -> continue
            }
            world.advanceTicks(1)
            assertEquals(Instinct.FORAGE, world.hens().single().instinct)
            assertEquals(food, world.hens().single().destination)
            until(world) { world.hens().single().eatenToday > 0 }
        }
    }

    @Test
    fun activeFellingTakesPrecedenceOverHungerAndHensHeadForReachableShelter() {
        val map = WorldMap(16, 12, Terrain.GRASS)
        val coop = finished(3, BuildingType.COOP, Cell(5, 5))
        val layout = coop.layout()
        val tree = Cell(8, 3)
        val stand = Cell(9, 3)
        val hungryHen = HenSnapshot(10, Cell(6, 3), coop.id, hunger = 99)
        val hens = listOf(hungryHen, HenSnapshot(11, layout.inside.last(), coop.id))
        val people = listOf(
            worker(1, stand, Role.LUMBER, Job(Action.CHOP, 0, tree, stand, 0)),
            worker(2, Cell(13, 8), Role.BUILD),
        )
        val world = fixture(
            map, listOf(coop), hens, people, mapOf(coop.id to DoorState.HELD_OPEN),
            trees = mapOf(tree to Tree(true, 0)),
        )

        world.advanceTicks(1)
        val fleeing = world.hens().first()
        assertEquals(Instinct.FLEE, fleeing.instinct)
        assertEquals(Reason.FELLING, fleeing.reason)
        assertEquals(layout.inside.first(), fleeing.destination)
        assertEquals(0, fleeing.eatenToday)
        until(world) { world.hens().first().position == layout.inside.first() }
    }

    @Test
    fun finalConstructionWaitsForAHenToLeaveTheClosingCell() {
        val wallCell = Cell(5, 4)
        val stand = Cell(4, 4)
        val wall = Building(3, BuildingType.WALL, wallCell, 0, false, 1, 3, ColonySnapshot.FULL_CONDITION)
        val hen = HenSnapshot(10, wallCell, hunger = 99)
        val people = listOf(
            worker(1, stand, Role.BUILD, Job(Action.WORK, wall.id, null, stand, 0)),
            worker(2, Cell(12, 8), Role.BUILD),
        )
        val world = fixture(WorldMap(16, 12, Terrain.GRASS), listOf(wall), listOf(hen), people)
        assertTrue(world.colony().siteBlockage(wall.id).contains("ocupantes"))
        world.advanceTicks(1)
        assertFalse(world.colony().buildingAt(wallCell)!!.complete)
        assertNotEquals(wallCell, world.hens().single().position)
        assertEquals(Reason.CONSTRUCTION, world.hens().single().reason)
        until(world) { world.colony().buildingAt(wallCell)!!.complete }
    }

    @Test
    fun dismantlingMakesHensLeaveAndTheNextCoopAdoptsReachableHensBeforeSpawning() {
        val map = WorldMap(18, 12, Terrain.GRASS)
        val coop = finished(3, BuildingType.COOP, Cell(4, 4))
        val approach = checkNotNull(coop.layout().approach)
        val isolated = Cell(0, 0)
        isolated.neighbors().filter { map.contains(it.x, it.y) }.forEach {
            map.setTerrain(it.x, it.y, Terrain.WATER)
        }
        val hens = listOf(
            HenSnapshot(9, isolated),
            HenSnapshot(10, approach, coop.id, hunger = 99),
            HenSnapshot(11, coop.layout().inside.first(), coop.id),
        )
        val people = listOf(worker(1, approach), worker(2, Cell(12, 3)))
        val wood = Cell(12, 2)
        val world = fixture(
            map, listOf(coop), hens, people, mapOf(coop.id to DoorState.HELD_OPEN),
            piles = mapOf(wood to ItemStack(Resource.WOOD, 6)),
        )
        world.colony().assign(1, Role.BUILD)
        assertTrue(world.colony().designateDismantling(coop.id))
        until(world) { world.hens().any { it.reason == Reason.DISMANTLING } }
        until(world) { world.colony().buildingAt(coop.origin) == null }
        assertTrue(world.hens().all { it.homeId == null })
        assertEquals(listOf(9L, 10L, 11L), world.hens().map { it.id })

        val replacement = Cell(9, 5)
        val id = world.colony().place(BuildingType.COOP, replacement, 0)
        until(world, 200) { world.colony().buildingAt(replacement)?.complete == true }
        assertEquals(listOf(10L, 11L), world.hens().filter { it.homeId == id }.map { it.id })
        assertNull(world.hens().first().homeId)
    }

    private fun fixture(
        map: WorldMap,
        buildings: List<Building>,
        hens: List<HenSnapshot>,
        people: List<Colonist> = listOf(worker(1, Cell(10, 8)), worker(2, Cell(11, 8))),
        doors: Map<Long, DoorState> = emptyMap(),
        trees: Map<Cell, Tree> = emptyMap(),
        piles: Map<Cell, ItemStack> = emptyMap(),
    ): WorldState {
        val nests = buildings.filter { it.type == BuildingType.COOP && it.complete }
            .associate { it.layout().inside.first() to FoodPlot.start(FoodPlot.Kind.COOP) }
        val colony = ColonySnapshot(
            trees, emptyMap(), piles, emptyMap(), buildings, people, nests, doors = doors, hens = hens,
        )
        return WorldState.restore(WorldSnapshot("Ponedoras", 0, 100, 42, 42, 1, map.snapshot(), emptyList(), colony))
    }

    private fun WorldState.hens(): List<HenSnapshot> = colony().snapshot().hens

    private fun until(world: WorldState, limit: Int = 120, condition: () -> Boolean) {
        repeat(limit) {
            if (condition()) return
            world.advanceTicks(1)
        }
        assertTrue(condition(), "Tick ${world.snapshot().tick}: ${world.hens()}")
    }

    private fun finished(id: Long, type: BuildingType, origin: Cell) =
        Building(id, type, origin, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun worker(id: Long, cell: Cell, role: Role = Role.FREE, job: Job = Job.IDLE) =
        Colonist(id, "Colono $id", cell, role, 0, job)
}
