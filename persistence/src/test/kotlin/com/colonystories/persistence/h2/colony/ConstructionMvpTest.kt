package com.colonystories.persistence.h2.colony

import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.newColony
import com.colonystories.simulation.world.WorldState.Companion.restore
import java.nio.file.Path
import java.sql.DriverManager
import java.util.TreeMap
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.io.TempDir

internal class ConstructionMvpTest {
    @TempDir var directory: Path? = null
    private val saves = H2SaveRepository()

    @Test
    fun existingTeachingJobsAndVacanciesMoveToTheSchoolWhenLoadingTheOldSchema() {
        val school = finished(3, BuildingType.SCHOOL, Cell(7, 6)).copy(workplaceSlots = 2)
        val teacher = Colonist(1, "Alba", school.layout().inside.first(), Role.FREE, 0, Job.IDLE)
            .takeWorkplace(school)
            .assign(Job(Action.SHELTER, school.id, null, school.layout().inside.first(), 0, reason = JobReason.TEACHING))
        val people = listOf(teacher, Colonist(2, "Bruno", Cell(2, 2), Role.FREE, 0, Job.IDLE))
        val colony = ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), listOf(school), people)
        val snapshot = fixture(WorldMap(18, 14, Terrain.GRASS), colony).snapshot()
        val file = directory!!.resolve("escuela anterior.mv.db")
        saves.save(file, snapshot)
        val base = file.toString().removeSuffix(".mv.db")
        DriverManager.getConnection("jdbc:h2:file:$base", "sa", "").use { db ->
            db.createStatement().use { sql ->
                sql.execute("ALTER TABLE buildings DROP COLUMN teacher_slots")
                sql.execute("ALTER TABLE colonists DROP COLUMN teaching_school_id")
                sql.execute("INSERT INTO profession_slots VALUES (1, 'TEACH', 2)")
                sql.execute("UPDATE world_metadata SET schema_version = 33")
            }
        }

        val migrated = saves.load(file)
        assertEquals(snapshot, migrated)
        saves.save(file, migrated)
        assertEquals(snapshot, saves.load(file))
    }

    @Test
    fun savingDuringTrailMaintenancePreservesTheRepairPostAndItsTask() {
        val trail = Cell(12, 2)
        val map = WorldMap.restore(MapSnapshot(18, 14, List(18 * 14) { Terrain.GRASS }, mapOf(trail to GroundWear(16, 0))))
        val workshop = finished(3, BuildingType.REPAIR_WORKSHOP, Cell(7, 6))
        val people = listOf(
            Colonist(1, "Alba", Cell(1, 2), Role.FREE, 0, Job.IDLE),
            Colonist(2, "Bruno", Cell(2, 2), Role.FREE, 0, Job.IDLE),
        )
        val world = fixture(map, ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), listOf(workshop), people))
        val colony = world.colony()
        assertTrue(colony.setWorkplaceSlots(workshop.id, 1))
        world.advanceTicks(1)
        val repairer = colony.snapshot().colonists.single { it.role == Role.REPAIR }
        assertEquals(workshop.id, repairer.workplaceId)
        assertEquals(Action.REPAIR_TRAIL, repairer.job.action)
        assertNotEquals(trail, repairer.position)

        advanceWithReloadCheck(world, "reparación del sendero", 20)

        assertEquals(24, world.snapshot().map.groundWear.getValue(trail).wear)
        assertEquals(1, colony.snapshot().slots(Role.REPAIR))
    }

    @Test
    fun buildsAndDismantlesDirtFloorsWithoutMaterials() {
        val people = listOf(worker(1, Cell(3, 3)), worker(2, Cell(6, 3)))
        val world = fixture(
            WorldMap(12, 10, Terrain.GRASS),
            ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), people),
        )
        val colony = world.colony()
        val from = Cell(3, 4)
        val to = Cell(5, 4)
        val trace = colony.previewTrace(BuildingType.DIRT_FLOOR, from, to)
        assertTrue(trace.placement.valid(), trace.placement.reason)
        assertEquals(0, trace.cost)
        colony.placeTrace(BuildingType.DIRT_FLOOR, from, to)
        assertTrue(trace.cells.all { colony.floorAt(it)?.complete == false })
        until(world) { trace.cells.all { colony.floorAt(it)?.complete == true } }

        val floor = checkNotNull(colony.floorAt(from))
        assertTrue(colony.salvageMaterials(floor.id).isEmpty())
        assertTrue(colony.designateDismantling(floor.id))
        until(world) { colony.floorAt(from) == null }
        assertTrue(colony.snapshot().piles.isEmpty())
    }

    @Test
    fun quarriesStocksAndBuildsAFloorWithDeterministicReloads() {
        val world = newColony("Piedra para el cuarto", 42)
        val colony = world.colony()
        assertEquals(2, colony.snapshot().rocks.size)
        val rock: Cell = colony.snapshot().rocks.keys.iterator().next()
        assertFalse(colony.walkable(rock))
        assertTrue(colony.assign(1, ColonySnapshot.Role.GATHER))
        assertTrue(colony.assign(2, ColonySnapshot.Role.HAUL))
        val stock = Cell(32, 30)
        assertTrue(colony.addStockpile(stock, Stockpile.STONE))
        assertTrue(colony.markRock(rock, true))
        until(world) { colony.snapshot().rocks.getValue(rock).progress > 0 }
        advanceWithReloadCheck(world, "extracción", Rock.WORK)
        until(world) { colony.snapshot().unitsAt(stock, Resource.STONE) == Rock.YIELD }
        assertTrue(colony.walkable(rock))

        val from = Cell(28, 30)
        val to = Cell(29, 30)
        val trace = colony.previewTrace(BuildingType.STONE_FLOOR, from, to)
        assertTrue(trace.placement.valid(), trace.placement.reason)
        assertEquals(2, trace.cost)
        colony.placeTrace(BuildingType.STONE_FLOOR, from, to)
        assertFalse(colony.preview(BuildingType.WALL, from, 0).valid())
        until(world) {
            colony
                .snapshot()
                .colonists
                .any { person ->
                    person.job.action == ColonySnapshot.Action.DELIVER &&
                        person.cargoType == Resource.STONE
                }
        }
        advanceWithReloadCheck(world, "entrega", 10)
        until(world) { colony.floorAt(from)!!.complete && colony.floorAt(to)!!.complete }
        assertEquals(4, colony.snapshot().unitsAt(stock, Resource.STONE))
        assertTrue(colony.walkable(from))
        assertTrue(colony.addStockpile(from, Stockpile.STONE))
        assertEquals(Stockpile.STONE, colony.snapshot().stockpiles.get(from))

        val end = Cell(31, 30)
        assertEquals(4, colony.previewTrace(BuildingType.WALL, from, end).cost)
        colony.placeTrace(BuildingType.WALL, from, end)
        val blocked = colony.previewTrace(BuildingType.WALL, Cell(32, 30), from)
        assertEquals(end, blocked.placement.problem)
        val before = world.snapshot()
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { colony.placeTrace(BuildingType.WALL, Cell(32, 30), from) },
        )
        assertEquals(before, world.snapshot())
        assertTrue(colony.floorAt(from)!!.complete)
    }

    @Test
    fun opensDoorForRestWaitsForOccupantAndKeepsTheRoomUntilAWallIsRemoved() {
        val map = WorldMap(13, 12, Terrain.GRASS)
        val room = RoomPlan(Cell(4, 4), Cell(8, 7))
        val door = Cell(6, 4)
        val foot = Cell(5, 5)
        val side = Cell(4, 5)
        val floor: Building = finished(20, BuildingType.WOOD_FLOOR, side)
        val buildings: MutableList<Building> = ArrayList<Building>()
        for (wall in room.perimeter()) {
            if (wall != door)
                buildings.add(
                    Companion.finished(
                        (20 + buildings.size + 1).toLong(),
                        BuildingType.WALL,
                        wall,
                    )
                )
        }
        buildings.addFirst(floor)
        buildings.add(finished(40, BuildingType.DOOR, door))
        buildings.add(
            Building(41, BuildingType.BED, foot, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION, 1)
        )
        val sleeper =
            Colonist(
                1,
                "Alba",
                door.plus(0, -1),
                ColonySnapshot.Role.BUILD,
                null,
                0,
                Job.IDLE,
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                ColonySnapshot.FATIGUE_REST_THRESHOLD,
            )
        val colonySnapshot =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                emptyMap(),
                emptyMap(),
                buildings,
                listOf(sleeper, worker(2, Cell(2, 2))),
                emptyMap(),
                emptyMap(),
                emptyMap(),
                mapOf(40L to DoorState.CLOSED),
                emptyMap(),
                mutableListOf<PendingReturn>(),
            )
        val world: WorldState = fixture(map, colonySnapshot)
        val colony = world.colony()
        assertFalse(colony.walkable(door))
        assertEquals(6, colony.roomSize(foot))

        world.advanceTicks(1)
        assertEquals(sleeper.position, colony.snapshot().colonists.first().position)
        assertEquals(DoorState.AUTO_OPEN, colony.snapshot().doors.get(40L))
        advanceWithReloadCheck(world, "abriendo", 1)
        assertEquals(door, colony.snapshot().colonists.first().position)
        assertTrue(colony.setDoorOpen(40, false))
        assertEquals(DoorState.CLOSING, colony.snapshot().doors.get(40L))
        assertTrue(colony.walkable(door))
        advanceWithReloadCheck(world, "cruce", 1)
        assertFalse(colony.walkable(door))
        assertEquals(6, colony.roomSize(foot))
        until(world) { colony.snapshot().colonists.first().position.equals(foot) }

        assertTrue(colony.setDoorOpen(40, true))
        world.advanceTicks(3)
        assertEquals(DoorState.HELD_OPEN, colony.snapshot().doors.get(40L))
        val wall = colony.buildingAt(side)!!.id
        assertTrue(colony.designateDismantling(wall))
        assertFalse(colony.designateDismantling(floor.id))
        until(world) { colony.buildingAt(side) == null }
        assertEquals(0, colony.roomSize(foot))
        assertEquals(floor, colony.floorAt(side))
        assertTrue(colony.walkable(side))
        assertTrue(colony.designateDismantling(floor.id))
        until(world) { colony.floorAt(side) == null }
        assertEquals(2, total(world, Resource.WOOD))
    }

    @Test
    fun cancellationKeepsCargoAndQueuesDeliveredWoodUntilSpaceOpens() {
        val map = WorldMap(12, 10, Terrain.GRASS)
        val release = Cell(0, 5)
        map.setTerrain(release.x, release.y, Terrain.WATER)
        val plan =
            Building(
                3,
                BuildingType.CABIN,
                Cell(2, 4),
                0,
                false,
                4,
                4,
                ColonySnapshot.FULL_CONDITION,
            )
        val stand: Cell? = plan.layout().workStands.first()
        val hauler =
            Colonist(
                2,
                "Bruno",
                Cell(2, 2),
                ColonySnapshot.Role.HAUL,
                Resource.WOOD,
                4,
                Job(ColonySnapshot.Action.DELIVER, plan.id, null, stand, 4, Resource.WOOD),
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
            )
        val world: WorldState =
            fixture(
                map,
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    fullGround(map),
                    emptyMap(),
                    listOf(plan),
                    listOf(worker(1, Cell(1, 1)), hauler),
                ),
            )
        val colony = world.colony()
        assertTrue(colony.cancel(plan.id))
        assertTrue(colony.snapshot().buildings.isEmpty())
        assertEquals(4, colony.snapshot().pendingReturns.first().units)
        assertEquals(4, colony.snapshot().colonists.last().cargo)
        assertEquals(Job.IDLE, colony.snapshot().colonists.last().job)
        assertEquals(8, total(world, Resource.WOOD))
        advanceWithReloadCheck(world, "devolución bloqueada", 3)
        assertEquals(4, colony.snapshot().pendingReturns.first().units)

        openCell(world, release)
        until(world) { colony.snapshot().unitsAt(release, Resource.WOOD) == 8 }
        assertTrue(colony.snapshot().pendingReturns.isEmpty())
        assertEquals(8, total(world, Resource.WOOD))
    }

    @Test
    fun dismantlingReturnsTheCatalogMaterialAndTheSeparateRepairStock() {
        val standard = ContentCatalog.STANDARD
        val type = BuildingType.WALL
        val stoneWall = standard.buildings.getValue(type).copy(material = Resource.STONE, units = 4)
        val catalog = ContentCatalog(
            standard.terrain, standard.buildings + (type to stoneWall), standard.deposits, standard.crops,
            standard.items, standard.professions, standard.hens, standard.scenarios,
        )
        val wall = Building(3, type, Cell(3, 2), 0, true, 1, 0, 7000, definition = stoneWall)
        val state = ColonySnapshot(
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), listOf(wall),
            listOf(worker(1, Cell(2, 2)), worker(2, Cell(4, 2))),
        )
        val world = fixture(WorldMap(8, 8, Terrain.GRASS), state, catalog)
        val colony = world.colony()

        assertEquals(mapOf(Resource.STONE to 2, Resource.WOOD to 1), colony.salvageMaterials(wall.id))
        assertTrue(colony.designateDismantling(wall.id))
        advanceWithReloadCheck(world, "pared-de-piedra", 2)
        until(world) { colony.buildingAt(wall.origin) == null }
        assertEquals(2, total(world, Resource.STONE))
        assertEquals(1, total(world, Resource.WOOD))
    }

    @Test
    fun dismantlingWaitsForAllOutputsAndPreservesEggsRepairsAndDepotPiles() {
        val map = WorldMap(16, 12, Terrain.GRASS)
        val first = Cell(0, 5)
        val second = Cell(0, 6)
        map.setTerrain(first.x, first.y, Terrain.WATER)
        map.setTerrain(second.x, second.y, Terrain.WATER)
        val coop = Building(3, BuildingType.COOP, Cell(3, 4), 0, true, 1, 0, 7000)
        val depot: Building = finished(4, BuildingType.DEPOT, Cell(9, 4))
        val nest = coop.layout().inside.first()
        val stored = depot.layout().inside.first()
        val piles = fullGround(map).toMutableMap()
        coop.layout().footprint.forEach { piles.remove(it) }
        depot.layout().footprint.forEach { piles.remove(it) }
        piles.put(stored, ItemStack(Resource.STONE, 6))
        val state =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                piles,
                emptyMap(),
                listOf(coop, depot),
                listOf(worker(1, nest), worker(2, Cell(3, 3))),
                mapOf(nest to FoodPlot(FoodPlot.Kind.COOP, 0, 0, 4)),
                hens = coop.layout().inside.take(ContentCatalog.STANDARD.hens.perCoop).mapIndexed { index, cell ->
                    HenSnapshot(100L + index, cell, coop.id)
                },
            )
        val world: WorldState = fixture(map, state)
        val colony = world.colony()

        assertEquals(mapOf(Resource.WOOD to 4, Resource.FOOD to 4), colony.salvageMaterials(coop.id))
        assertTrue(colony.designateDismantling(coop.id))
        until(world) { colony.snapshot().dismantling.getOrDefault(coop.id, 0) > 0 }
        assertTrue(colony.cancelDismantling(coop.id))
        assertTrue(colony.designateDismantling(coop.id))
        until(world) { colony.snapshot().dismantling.getOrDefault(coop.id, 0) > 0 }
        advanceWithReloadCheck(world, "desmontaje", coop.type.dismantleWork() + 5)
        assertEquals(coop.type.dismantleWork(), colony.snapshot().dismantling.get(coop.id))
        assertTrue(colony.siteBlockage(coop.id).contains("espacio"))
        assertTrue(
            colony
                .snapshot()
                .colonists
                .none { p -> coop.layout().footprint.contains(p.position) }
        )
        assertEquals(4, colony.snapshot().foodPlots.getValue(nest).units)
        assertEquals(1, colony.buildingAt(nest)!!.delivered)

        openCell(world, first)
        world.advanceTicks(5)
        assertNotNull(colony.buildingAt(nest))
        assertFalse(colony.snapshot().piles.containsKey(first))
        assertTrue(colony.siteBlockage(coop.id).contains("espacio"))
        openCell(world, second)
        until(world) { colony.buildingAt(nest) == null }
        assertEquals(4, total(world, Resource.WOOD))
        assertEquals(4, total(world, Resource.FOOD))
        assertFalse(colony.snapshot().foodPlots.containsKey(nest))

        val stoneAtDesignation = colony.snapshot().unitsAt(stored, Resource.STONE)
        val stoneTotal: Int = total(world, Resource.STONE)
        assertTrue(colony.designateDismantling(depot.id))
        until(world) { colony.buildingAt(stored) == null }
        assertEquals(stoneAtDesignation, colony.snapshot().unitsAt(stored, Resource.STONE))
        assertEquals(stoneTotal, total(world, Resource.STONE))
        assertEquals(10, total(world, Resource.WOOD))
    }

    private fun advanceWithReloadCheck(world: WorldState, name: String, ticks: Int) {
        val file = directory!!.resolve(name + ".mv.db")
        val before = world.snapshot()
        saves.save(file, before)
        val resumed = restore(saves.load(file))
        assertEquals(before, resumed.snapshot())
        resumed.advanceTicks(ticks.toLong())
        world.advanceTicks(ticks.toLong())
        assertEquals(world.snapshot(), resumed.snapshot())
    }

    companion object {
        private fun fixture(map: WorldMap, colony: ColonySnapshot, catalog: ContentCatalog = ContentCatalog.STANDARD): WorldState {
            return restore(
                WorldSnapshot(
                    "Prueba de construcción",
                    0,
                    100L + colony.hens.size,
                    42,
                    7,
                    1,
                    map.snapshot(),
                    mutableListOf<ScheduledCommand>(),
                    colony,
                    catalog,
                )
            )
        }

        private fun finished(id: Long, type: BuildingType, origin: Cell): Building {
            return Building(id, type, origin, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        }

        private fun worker(id: Long, position: Cell): Colonist {
            return Colonist(id, "Colono " + id, position, ColonySnapshot.Role.BUILD, 0, Job.IDLE)
        }

        private fun fullGround(map: WorldMap): Map<Cell, ItemStack> {
            val terrain = map.snapshot()
            val piles: MutableMap<Cell, ItemStack> = TreeMap<Cell, ItemStack>()
            for (y in 0..<terrain.height) {
                for (x in 0..<terrain.width) {
                    if (terrain.terrainAt(x, y).walkable())
                        piles.put(
                            Cell(x, y),
                            ItemStack(Resource.STONE, ContentCatalog.STANDARD.items.getValue(Resource.STONE).stackLimit),
                        )
                }
            }
            return piles
        }

        private fun openCell(world: WorldState, cell: Cell) {
            world.schedule(world.snapshot().tick + 1, SetTerrain(cell.x, cell.y, Terrain.GRASS))
        }

        private fun total(world: WorldState, material: Resource): Int {
            val colony = world.snapshot().colony!!
            val ground: Int =
                colony.piles.values
                    .filter { pile -> pile.resource == material }
                    .sumOf(ItemStack::units)
            val carried: Int =
                colony.colonists
                    .filter { person -> person.cargoType == material }
                    .sumOf(Colonist::cargo)
            val pending: Int =
                colony.pendingReturns
                    .filter { result -> result.material == material }
                    .sumOf(PendingReturn::units)
            return ground + carried + pending
        }

        private fun until(world: WorldState, done: () -> Boolean) {
            var tick = 0
            while (tick < 600 && !done()) {
                world.advanceTicks(1)
                tick++
            }
            assertTrue(
                done(),
                "La condición sigue pendiente al tick " + world.snapshot().tick,
            )
        }
    }
}
