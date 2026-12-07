package com.colonystories.simulation.navigation

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class ColonyNavigationTest {
    @Test
    fun takesTheFasterGrassDetourAndBreaksTiesByRemainingDistanceThenDiscovery() {
        val map = WorldMap(8, 6, Terrain.GRASS)
        map.setTerrain(2, 2, Terrain.SAND)
        map.setTerrain(3, 2, Terrain.STONE)
        map.setTerrain(4, 2, Terrain.SAND)
        val world: WorldState =
            Companion.delivery(map, START, GOAL, mutableListOf<Building>(), emptyMap())

        world.advanceTicks(1)
        assertEquals(Cell(1, 1), courier(world).position)
        assertEquals(
            listOf(Cell(2, 1), Cell(3, 1), Cell(4, 1), Cell(5, 1), GOAL),
            navigation(world).route,
        )
        world.advanceTicks(5)
        assertEquals(GOAL, courier(world).position)
        assertEquals(4, courier(world).cargo)
        world.advanceTicks(1)
        assertEquals(4, world.colony().snapshot().unitsAt(GOAL, Resource.WOOD))
        assertEquals(0, courier(world).cargo)
        assertEquals(Job.IDLE, courier(world).job)
        assertTrue(world.colony().snapshot().navigation.isEmpty())
    }

    @Test
    fun prefersMoreTrailCellsOnlyWhenTheRoutesTakeTheSameTime() {
        val trail = (1..4).associate { Cell(it, 3) to GroundWear(12, 0) }
        for (slowerTrail in listOf(false, true)) {
            val map = WorldMap(8, 6, Terrain.GRASS)
            for (x in 2..4) map.setTerrain(x, 2, Terrain.STONE)
            if (slowerTrail) map.setTerrain(5, 3, Terrain.SAND)
            val world = delivery(withWear(map, trail), START, GOAL, emptyList(), emptyMap())

            world.advanceTicks(1)
            val y = if (slowerTrail) 1 else 3
            assertEquals(Cell(1, y), courier(world).position)
            assertEquals((2..5).map { Cell(it, y) } + GOAL, navigation(world).route)
            world.advanceTicks(5)
            assertEquals(GOAL, courier(world).position)
        }
    }

    @Test
    fun finishedFloorsIncreaseTravelSpeedAndPlansStillCollectFootprints() {
        val goal = Cell(13, 2)
        val path = (2..13).map { Cell(it, 2) }
        for ((type, finished, ticks) in listOf(
            Triple(BuildingType.DIRT_FLOOR, false, 12),
            Triple(BuildingType.DIRT_FLOOR, true, 9),
            Triple(BuildingType.WOOD_FLOOR, true, 6),
            Triple(BuildingType.STONE_FLOOR, true, 3),
        )) {
            val floors = path.mapIndexed { index, cell ->
                Building(index + 3L, type, cell, 0, finished, 0, 0, if (finished) ColonySnapshot.FULL_CONDITION else 0)
            }
            val world = delivery(corridor(15), START, goal, floors, emptyMap())
            world.advanceTicks(ticks - 1L)
            assertNotEquals(goal, courier(world).position, "$type terminado=$finished")
            world.advanceTicks(1)
            assertEquals(goal, courier(world).position, "$type terminado=$finished")
            if (finished) {
                assertTrue(path.all { world.colony().floorAt(it)!!.condition < ColonySnapshot.FULL_CONDITION })
            } else {
                assertTrue(path.all { world.snapshot().map.groundWear.getValue(it).footsteps == 1 })
            }
        }
    }

    @Test
    fun takesALongerPavedRouteWhenItSavesTime() {
        for (type in listOf(BuildingType.DIRT_FLOOR, BuildingType.WOOD_FLOOR, BuildingType.STONE_FLOOR)) {
            val map = corridor(8)
            val detour = (1..5).map { Cell(it, 1) }
            val floors = detour.mapIndexed { index, cell ->
                map.setTerrain(cell.x, cell.y, Terrain.GRASS)
                Building(index + 3L, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
            }
            val world = delivery(map, START, GOAL, floors, emptyMap())
            world.advanceTicks(1)
            val expectedPosition = when (type) {
                BuildingType.DIRT_FLOOR -> Cell(2, 2)
                BuildingType.WOOD_FLOOR -> Cell(2, 1)
                else -> Cell(4, 1)
            }
            assertEquals(expectedPosition, courier(world).position)
        }
    }

    @Test
    fun newTrailMarksRestartPendingSearchesAndLeaveChosenRoutesInProgress() {
        val newMark = Cell(50, 2)
        val longMap = withWear(corridor(320), mapOf(newMark to GroundWear(11, 1)))
        val searching = delivery(longMap, START, Cell(310, 2), emptyList(), emptyMap(), tick = 78)
        searching.advanceTicks(1)
        assertEquals(256, navigation(searching).search.count { it.explored })
        assertTrue(navigation(searching).search.all { it.markedSteps == 0 })
        searching.advanceTicks(1)
        val restarted = navigation(searching).search
        assertEquals(256, restarted.count { it.explored })
        assertEquals(1, restarted.first { it.cell == newMark }.markedSteps)
        assertEquals(START, courier(searching).position)

        val shortMap = WorldMap(8, 6, Terrain.GRASS)
        for (x in 2..4) shortMap.setTerrain(x, 2, Terrain.STONE)
        val newTrail = (1..5).associate { Cell(it, 3) to GroundWear(11, 1) }
        val walking = delivery(withWear(shortMap, newTrail), START, GOAL, emptyList(), emptyMap(), tick = 78)
        walking.advanceTicks(1)
        val chosenRoute = navigation(walking).route
        assertEquals(Cell(1, 1), courier(walking).position)
        walking.advanceTicks(1)
        assertEquals(chosenRoute.first(), courier(walking).position)
        assertEquals(chosenRoute.drop(1), navigation(walking).route)
        assertEquals(1, walking.snapshot().map.groundWear.getValue(Cell(2, 3)).intensity)
    }

    @Test
    fun repeatedEntrancesMarkExposedGroundThenFadeAndCanBeCleared() {
        val source = Cell(0, 2)
        val map = corridor(8)
        val markedGrass = Cell(1, 2)
        val walkedSoil = Cell(2, 2)
        val storage = Cell(4, 2)
        val overflow = Cell(5, 2)
        map.setTerrain(walkedSoil.x, walkedSoil.y, Terrain.SOIL)
        map.setTerrain(0, 1, Terrain.GRASS)
        val world = fixture(
            map,
            Colonist(1, "Alba", START, ColonySnapshot.Role.HAUL, 0, Job.IDLE),
            mapOf(source to ItemStack(Resource.WOOD, 16), Cell(0, 1) to ItemStack(Resource.WOOD, 12)),
            mapOf(storage to Stockpile.WOOD, overflow to Stockpile.WOOD),
            emptyList(),
            emptyMap(),
            emptyMap(),
        )

        world.advanceTicks(79)
        val beforeMidnight = world.snapshot().map.groundWear
        assertEquals(16, world.colony().snapshot().unitsAt(storage, Resource.WOOD))
        assertEquals(12, world.colony().snapshot().unitsAt(overflow, Resource.WOOD))
        assertEquals(GroundWear(0, 13), beforeMidnight[walkedSoil])
        assertTrue(world.colony().snapshot().colonists.all { it.job == Job.IDLE })
        world.advanceTicks(1)
        val afterMidnight = world.snapshot().map.groundWear
        assertEquals(GroundWear(13, 0), afterMidnight[walkedSoil])
        assertEquals(1, afterMidnight.getValue(walkedSoil).intensity)
        assertEquals(1, afterMidnight.getValue(markedGrass).intensity)
        assertEquals(0, afterMidnight.getValue(overflow).intensity)

        assertTrue(world.colony().plant(walkedSoil, FoodPlot.Kind.VEGETABLE))
        assertFalse(world.colony().plant(storage, FoodPlot.Kind.VEGETABLE))
        val changedTerrain = Cell(3, 2)
        world.schedule(81, SetTerrain(changedTerrain.x, changedTerrain.y, Terrain.SOIL))
        world.advanceTicks(1)
        assertFalse(walkedSoil in world.snapshot().map.groundWear)
        assertFalse(changedTerrain in world.snapshot().map.groundWear)
        assertEquals(afterMidnight[storage], world.snapshot().map.groundWear[storage])
        world.advanceTicks(119)
        val faded = world.snapshot().map.groundWear.getValue(markedGrass)
        assertEquals(GroundWear(11, 0), faded)
        assertEquals(0, faded.intensity)
        world.advanceTicks(720)
        assertTrue(world.snapshot().map.groundWear.isEmpty())
    }

    @Test
    fun comparesJobsByTravelTimeFromTheSameOrigin() {
        val map = WorldMap(8, 6, Terrain.WATER)
        val nearButSlow = Cell(3, 2)
        val furtherButFast = Cell(1, 5)
        map.setTerrain(1, 2, Terrain.GRASS)
        map.setTerrain(2, 2, Terrain.SAND)
        map.setTerrain(3, 2, Terrain.STONE)
        for (y in 3..5) map.setTerrain(1, y, Terrain.GRASS)
        val world: WorldState =
            Companion.fixture(
                map,
                Colonist(1, "Alba", START, ColonySnapshot.Role.HAUL, 4, Job.IDLE),
                emptyMap(),
                mapOf(
                    nearButSlow to Stockpile.WOOD,
                    furtherButFast to Stockpile.WOOD,
                ),
                mutableListOf<Building>(),
                emptyMap(),
                emptyMap(),
            )

        world.advanceTicks(1)
        assertEquals(furtherButFast, courier(world).job.destination)
        assertEquals(Cell(1, 3), courier(world).position)
    }

    @Test
    fun anOnlySlowStepTakesTwoTicksAndOpeningItsDoorAddsOne() {
        for (slow in listOf(Terrain.SAND, Terrain.STONE)) {
            for (doorState in listOf(DoorState.HELD_OPEN, DoorState.CLOSED)) {
                val map: WorldMap = corridor(8)
                val door: Cell = START.plus(1, 0)
                map.setTerrain(door.x, door.y, slow)
                val world: WorldState =
                    Companion.delivery(
                        map,
                        START,
                        GOAL,
                        listOf(door(door)),
                        mapOf(3L to doorState),
                    )

                if (doorState == DoorState.CLOSED) {
                    assertFalse(world.colony().walkable(door))
                    world.advanceTicks(1)
                    assertEquals(START, courier(world).position)
                    assertEquals(DoorState.AUTO_OPEN, world.colony().snapshot().doors.get(3L))
                }
                assertTrue(world.colony().walkable(door))
                world.advanceTicks(1)
                assertEquals(START, courier(world).position)
                assertEquals(NavigationSnapshot.COLONIST_POINTS_PER_TICK, navigation(world).stepProgress)
                world.advanceTicks(1)
                assertEquals(door, courier(world).position)
                world.advanceTicks(1)
                assertEquals(door.plus(1, 0), courier(world).position)
                assertEquals(doorState == DoorState.HELD_OPEN, world.colony().walkable(door))
            }
        }
    }

    @Test
    fun changingADoorsEffectiveStateReplansTheDeliveryThroughTheCheapestPassage() {
        for (reopen in mutableListOf<Boolean>(false, true)) {
            val map = WorldMap(11, 6, Terrain.WATER)
            val start = Cell(0, 3)
            val fork = Cell(1, 3)
            val door = Cell(7, 3)
            val goal = Cell(9, 3)
            for (x in 0..9) map.setTerrain(x, 3, Terrain.GRASS)
            for (x in 1..9) map.setTerrain(x, 1, Terrain.GRASS)
            map.setTerrain(1, 2, Terrain.GRASS)
            map.setTerrain(9, 2, Terrain.GRASS)
            for (x in 3..6) map.setTerrain(x, 3, Terrain.SAND)
            val initial = if (reopen) DoorState.CLOSED else DoorState.HELD_OPEN
            val world: WorldState =
                Companion.delivery(
                    map,
                    start,
                    goal,
                    listOf(door(door)),
                    mapOf(3L to initial),
                )

            world.advanceTicks(1)
            assertEquals(fork, courier(world).position)
            assertEquals(
                if (reopen) fork.plus(0, -1) else fork.plus(1, 0),
                navigation(world).route.first(),
            )

            assertTrue(world.colony().setDoorOpen(3, reopen))
            world.advanceTicks(1)
            assertEquals(if (reopen) fork.plus(1, 0) else fork.plus(0, -1), courier(world).position)
            assertEquals(4, courier(world).cargo)
            assertEquals(ColonySnapshot.Action.DELIVER, courier(world).job.action)
            world.advanceTicks(20)
            assertEquals(4, world.colony().snapshot().unitsAt(goal, Resource.WOOD))
        }
    }

    @Test
    fun blockingTheCurrentSlowStepReplansWithoutConsumingCargo() {
        val map = WorldMap(8, 6, Terrain.GRASS)
        val slow: Cell = START.plus(1, 0)
        map.setTerrain(slow.x, slow.y, Terrain.STONE)
        val world: WorldState =
            Companion.delivery(map, START, GOAL, mutableListOf<Building>(), emptyMap())
        world.schedule(2, SetTerrain(slow.x, slow.y, Terrain.WATER))
        world.schedule(3, SetTerrain(slow.x, slow.y, Terrain.GRASS))

        world.advanceTicks(1)
        assertEquals(slow, navigation(world).route.first())
        assertEquals(NavigationSnapshot.COLONIST_POINTS_PER_TICK, navigation(world).stepProgress)
        world.advanceTicks(1)
        assertEquals(START.plus(0, -1), courier(world).position)
        world.advanceTicks(1)
        assertEquals(START.plus(1, -1), courier(world).position)
        assertEquals(4, courier(world).cargo)
        assertEquals(ColonySnapshot.Action.DELIVER, courier(world).job.action)
        world.advanceTicks(5)
        assertEquals(4, world.colony().snapshot().unitsAt(GOAL, Resource.WOOD))
    }

    @Test
    fun finishingAndDismantlingAWallUpdateAnInFlightDelivery() {
        val map = WorldMap(10, 6, Terrain.GRASS)
        val goal = Cell(8, 2)
        val wall = Cell(5, 2)
        val stand = wall.plus(0, 1)
        val plan =
            Building(3, BuildingType.WALL, wall, 0, false, 1, 3, ColonySnapshot.FULL_CONDITION)
        val carrier =
            Colonist(
                1,
                "Alba",
                START,
                ColonySnapshot.Role.HAUL,
                4,
                Job(ColonySnapshot.Action.DELIVER, 0, null, goal, 4),
            )
        val builder =
            Colonist(
                2,
                "Bruno",
                stand,
                ColonySnapshot.Role.BUILD,
                0,
                Job(ColonySnapshot.Action.WORK, 3, null, stand, 0),
            )
        val colony =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                emptyMap(),
                mapOf(goal to Stockpile.WOOD),
                listOf(plan),
                listOf(carrier, builder),
            )
        val world =
            restore(
                WorldSnapshot(
                    "Obras y rutas",
                    0,
                    4,
                    42,
                    42,
                    1,
                    withWear(map, mapOf(wall to GroundWear(16, 2))).snapshot(),
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )

        world.advanceTicks(1)
        assertTrue(world.colony().buildingAt(wall)!!.complete)
        assertFalse(wall in world.snapshot().map.groundWear)
        assertFalse(world.colony().walkable(wall))
        assertEquals(START.plus(1, 0), courier(world).position)
        assertTrue(world.colony().snapshot().navigation.isEmpty())

        assertTrue(world.colony().designateDismantling(3))
        world.advanceTicks(1)
        assertFalse(navigation(world).route.contains(wall))
        world.advanceTicks(1)
        assertNull(world.colony().buildingAt(wall))
        world.advanceTicks(1)
        assertEquals(wall, courier(world).position)
        assertEquals(GroundWear(0, 1), world.snapshot().map.groundWear[wall])
        assertEquals(4, courier(world).cargo)
        world.advanceTicks(4)
        assertEquals(0, courier(world).cargo)
        assertEquals(4, courier(world).experienceIn(ColonySnapshot.Role.HAUL))
        assertTrue(world.colony().snapshot().unitsAt(goal, Resource.WOOD) >= 4)
    }

    @Test
    fun pendingPickupKeepsReservationsUntilFailureAndThenCanBeClaimedAgain() {
        val pile = Cell(310, 2)
        val storage = Cell(314, 2)
        val world: WorldState = Companion.pickup(pile, storage, emptyMap())
        val job = Job(ColonySnapshot.Action.PICK_UP, 0, pile, storage, 4, sourceStackId = world.colony().snapshot().piles.getValue(pile).id)

        world.advanceTicks(1)
        assertEquals(
            256,
            navigation(world).search.count(NavigationSnapshot.Visit::explored),
        )
        assertEquals(START, courier(world).position)
        assertEquals(job, courier(world).job)

        world.schedule(2, SetTerrain(270, 2, Terrain.WATER))
        world.advanceTicks(1)
        assertEquals(job, courier(world).job)
        world.advanceTicks(1)
        assertEquals(Job.IDLE, courier(world).job)
        assertTrue(world.colony().snapshot().navigation.isEmpty())
        assertEquals(4, world.colony().snapshot().unitsAt(pile, Resource.WOOD))

        world.schedule(4, SetTerrain(270, 2, Terrain.GRASS))
        world.advanceTicks(1)
        assertEquals(ColonySnapshot.Action.PICK_UP, courier(world).job.action)
        assertEquals(4, courier(world).job.units)
        assertFalse(navigation(world).search.isEmpty())
    }

    @Test
    fun changingProfessionReleasesAReservationAndClosingAQuotaKeepsWorkInFlight() {
        val pile = Cell(310, 2)
        val storage = Cell(314, 2)
        val manual: WorldState = Companion.pickup(pile, storage, emptyMap())
        manual.advanceTicks(1)
        assertTrue(manual.colony().assign(1, ColonySnapshot.Role.FARM))
        assertEquals(Job.IDLE, courier(manual).job)
        assertTrue(manual.colony().snapshot().navigation.isEmpty())
        assertEquals(4, manual.colony().snapshot().unitsAt(pile, Resource.WOOD))

        val quota: WorldState =
            Companion.pickup(
                pile,
                storage,
                mapOf(ColonySnapshot.Role.HAUL to 1),
            )
        quota.advanceTicks(1)
        val active: Job = courier(quota).job
        val pending: NavigationSnapshot? = navigation(quota)
        assertTrue(quota.colony().setProfessionSlots(ColonySnapshot.Role.HAUL, 0))
        assertEquals(ColonySnapshot.Role.FREE, courier(quota).role)
        assertEquals(active, courier(quota).job)
        assertEquals(pending, navigation(quota))
        quota.advanceTicks(318)
        assertEquals(4, quota.colony().snapshot().unitsAt(storage, Resource.WOOD))
    }

    @Test
    fun eatingInterruptsTheSearchAndRestartsTheStillValidPickup() {
        val pile = Cell(310, 2)
        val storage = Cell(314, 2)
        val food: Cell = START.plus(1, 0)
        val job = Job(ColonySnapshot.Action.PICK_UP, 0, pile, storage, 4)
        val hungry =
            Colonist(
                1,
                "Alba",
                START,
                ColonySnapshot.Role.HAUL,
                null,
                0,
                job,
                ColonySnapshot.HUNGER_CRITICAL - 2,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
            )
        val world: WorldState =
            Companion.fixture(
                corridor(320),
                hungry,
                mapOf(
                    pile to ItemStack(Resource.WOOD, 4),
                    food to ItemStack(Resource.FOOD, 1),
                ),
                mapOf(storage to Stockpile.WOOD),
                mutableListOf<Building>(),
                emptyMap(),
                emptyMap(),
            )

        world.advanceTicks(1)
        assertEquals(job.withSourceStack(world.colony().snapshot().piles.getValue(pile).id), courier(world).job)
        assertFalse(navigation(world).search.isEmpty())
        world.advanceTicks(1)
        assertEquals(ColonySnapshot.Action.EAT, courier(world).job.action)
        assertEquals(job.withSourceStack(world.colony().snapshot().piles.getValue(pile).id), courier(world).pausedJob)
        assertEquals(food, courier(world).position)
        assertTrue(world.colony().snapshot().navigation.isEmpty())
        world.advanceTicks(1)
        assertEquals(job.withSourceStack(world.colony().snapshot().piles.getValue(pile).id), courier(world).job)
        assertEquals(Job.IDLE, courier(world).pausedJob)
        world.advanceTicks(1)
        assertEquals(food, navigation(world).search.first().cell)
        assertEquals(4, world.colony().snapshot().unitsAt(pile, Resource.WOOD))
    }

    companion object {
        private val START = Cell(1, 2)
        private val GOAL = Cell(5, 2)

        private fun corridor(width: Int): WorldMap {
            val map = WorldMap(width, 6, Terrain.WATER)
            for (x in 0..<width) map.setTerrain(x, 2, Terrain.GRASS)
            return map
        }

        private fun withWear(map: WorldMap, wear: Map<Cell, GroundWear>): WorldMap {
            val snapshot = map.snapshot()
            return WorldMap.restore(MapSnapshot(snapshot.width, snapshot.height, snapshot.terrain, wear))
        }

        private fun door(cell: Cell): Building {
            return Building(
                3,
                BuildingType.DOOR,
                cell,
                0,
                true,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        }

        private fun delivery(
            map: WorldMap,
            start: Cell,
            goal: Cell,
            buildings: List<Building>,
            doors: Map<Long, DoorState>,
            tick: Long = 0,
        ): WorldState {
            val colonist =
                Colonist(
                    1,
                    "Alba",
                    start,
                    ColonySnapshot.Role.HAUL,
                    4,
                    Job(ColonySnapshot.Action.DELIVER, 0, null, goal, 4),
                )
            return Companion.fixture(
                map,
                colonist,
                emptyMap(),
                mapOf(goal to Stockpile.WOOD),
                buildings,
                doors,
                emptyMap(),
                tick,
            )
        }

        private fun pickup(
            pile: Cell,
            storage: Cell,
            slots: Map<ColonySnapshot.Role, Int>,
        ): WorldState {
            val colonist =
                Colonist(
                    1,
                    "Alba",
                    START,
                    ColonySnapshot.Role.HAUL,
                    0,
                    Job(ColonySnapshot.Action.PICK_UP, 0, pile, storage, 4),
                )
            return Companion.fixture(
                corridor(320),
                colonist,
                mapOf(pile to ItemStack(Resource.WOOD, 4)),
                mapOf(storage to Stockpile.WOOD),
                mutableListOf<Building>(),
                emptyMap(),
                slots,
            )
        }

        private fun fixture(
            map: WorldMap,
            first: Colonist,
            piles: Map<Cell, ItemStack>,
            zones: Map<Cell, Stockpile>,
            buildings: List<Building>,
            doors: Map<Long, DoorState>,
            slots: Map<ColonySnapshot.Role, Int>,
            tick: Long = 0,
        ): WorldState {
            val other = Colonist(2, "Bruno", Cell(0, 5), ColonySnapshot.Role.FREE, 0, Job.IDLE)
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    piles,
                    zones,
                    buildings,
                    listOf(first, other),
                    emptyMap(),
                    slots,
                    emptyMap(),
                    doors,
                    emptyMap(),
                    mutableListOf<PendingReturn>(),
                )
            return restore(
                WorldSnapshot(
                    "Rutas",
                    tick,
                    maxOf(4L, (buildings.maxOfOrNull(Building::id) ?: 0L) + 1),
                    42,
                    42,
                    1,
                    map.snapshot(),
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }

        private fun courier(world: WorldState): Colonist {
            return world.colony().snapshot().colonists.first()
        }

        private fun navigation(world: WorldState): NavigationSnapshot {
            return world.colony().snapshot().navigation.get(1L)!!
        }
    }
}
