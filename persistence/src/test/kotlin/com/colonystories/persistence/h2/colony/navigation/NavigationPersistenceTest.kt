package com.colonystories.persistence.h2.colony.navigation

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.navigation.NavigationSnapshot
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.io.TempDir

internal class NavigationPersistenceTest {
    @TempDir var directory: Path? = null

    private val repository: SaveRepository = H2SaveRepository()

    @Test
    fun resumesFractionalProgressFromFinishedDirtOntoBareGround() {
        val storage = Cell(6, 1)
        val courier = Colonist(1, "Alba", START, Role.HAUL, 4, Job(Action.DELIVER, 0, null, storage, 4))
        val floor = Building(3, BuildingType.DIRT_FLOOR, Cell(2, 1), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val world = fixture(corridor(8), courier, emptyMap(), storage, buildings = listOf(floor))
        world.advanceTicks(1)
        assertEquals(floor.origin, courier(world).position)
        assertEquals(1, navigation(world).stepProgress)
        val resumed = roundTrip(directory!!.resolve("piso-de-tierra.mv.db"), world)
        verifyContinuation(world, resumed, 5)
        assertEquals(4, resumed.colony().snapshot().unitsAt(storage, Resource.WOOD))
    }

    @Test
    fun loadsAnOlderCatalogAndUpgradesWalkingProgress() {
        val storage = Cell(6, 1)
        val courier = Colonist(1, "Alba", START, Role.HAUL, 4, Job(Action.DELIVER, 0, null, storage, 4))
        val map = corridor(8)
        map.setTerrain(2, 1, Terrain.SAND)
        val world = fixture(map, courier, emptyMap(), storage)
        world.advanceTicks(1)
        val file = directory!!.resolve("partida-sin-pisos-de-tierra.mv.db")
        repository.save(file, world.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("ALTER TABLE colonist_navigation DROP COLUMN step_subticks")
                sql.executeUpdate("DELETE FROM catalog_buildings WHERE id = 'DIRT_FLOOR'")
                sql.executeUpdate("UPDATE catalog_buildings SET work = 4 WHERE id = 'STONE_FLOOR'")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 36")
            }
        }

        val loaded = repository.load(file)
        assertEquals(BuildingType.DIRT_FLOOR.definition(), loaded.catalog.buildings.getValue(BuildingType.DIRT_FLOOR))
        assertEquals(4, loaded.catalog.buildings.getValue(BuildingType.STONE_FLOOR).work)
        val resumed = restore(loaded)
        assertEquals(NavigationSnapshot.COLONIST_POINTS_PER_TICK, navigation(resumed).stepProgress)
        resumed.advanceTicks(1)
        assertEquals(Cell(2, 1), courier(resumed).position)
        roundTrip(file, resumed)
    }

    @Test
    fun restartsPendingSearchesFromBeforeStoneRoadsWereFaster() {
        val storage = Cell(314, 1)
        val courier = Colonist(1, "Alba", START, Role.HAUL, 4, Job(Action.DELIVER, 0, null, storage, 4))
        val floor = Building(3, BuildingType.STONE_FLOOR, Cell(2, 1), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val world = fixture(corridor(320), courier, emptyMap(), storage, buildings = listOf(floor))
        world.advanceTicks(1)
        assertTrue(navigation(world).search.isNotEmpty())
        val file = directory!!.resolve("búsqueda-con-piedra.mv.db")
        repository.save(file, world.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 37")
            }
        }

        val resumed = restore(repository.load(file))
        assertTrue(resumed.colony().snapshot().navigation.isEmpty())
        assertEquals(courier.job, courier(resumed).job)
        resumed.advanceTicks(1)
        assertEquals(1, navigation(resumed).search.first { it.cell == floor.origin }.ticks)
    }

    @Test
    fun resumesColonistsAndHensPartwayThroughACatalogDefinedStep() {
        val standard = ContentCatalog.STANDARD
        val slowGrass = ContentCatalog(
            standard.terrain + (Terrain.GRASS to 4),
            standard.buildings,
            standard.deposits,
            standard.crops,
            standard.items,
            standard.professions,
            standard.hens,
            standard.scenarios,
        )
        val storage = Cell(6, 1)
        val courier = Colonist(1, "Alba", START, Role.HAUL, 4, Job(Action.DELIVER, 0, null, storage, 4))
        val hen = HenSnapshot(
            id = 3,
            position = Cell(4, 1),
            hunger = 0,
            instinct = HenSnapshot.Instinct.WANDER,
            reason = HenSnapshot.Reason.EXPLORING,
            destination = Cell(5, 1),
        )
        val world = fixture(corridor(8), courier, emptyMap(), storage, catalog = slowGrass, hens = listOf(hen))
        assertFalse(world.colony().walkable(null))
        world.advanceTicks(2)
        assertEquals(START, courier(world).position)
        assertEquals(2 * NavigationSnapshot.COLONIST_POINTS_PER_TICK, navigation(world).stepProgress)
        val travellingHen = world.colony().snapshot().hens.single()
        assertEquals(hen.position, travellingHen.position)
        assertEquals(2, travellingHen.navigation!!.stepProgress)

        val resumed = roundTrip(directory!!.resolve("terreno-lento.mv.db"), world)
        verifyContinuation(world, resumed, 2)
        assertEquals(START.plus(1, 0), courier(resumed).position)
        assertEquals(hen.destination, resumed.colony().snapshot().hens.single().position)
    }

    @Test
    fun resumesAnUnfinishedSearchWithTheSameBudgetAndReservations() {
        val file = directory!!.resolve("busqueda.mv.db")
        val mark = Cell(50, 1)
        val world = distantPickup(mapOf(mark to GroundWear(12, 1)))
        world.advanceTicks(1)
        assertEquals(
            256,
            navigation(world).search.count(NavigationSnapshot.Visit::explored),
        )
        assertTrue(
            navigation(world).search.count { visit -> !visit.explored } > 1
        )
        assertEquals(1, navigation(world).search.first { it.cell == mark }.markedSteps)
        assertEquals(ColonySnapshot.Action.PICK_UP, courier(world).job.action)
        assertEquals(0, courier(world).cargo)
        assertEquals(4, world.colony().snapshot().unitsAt(DISTANT_PILE, Resource.WOOD))

        val resumed = roundTrip(file, world)
        verifyContinuation(world, resumed, 317)
        assertEquals(4, resumed.colony().snapshot().unitsAt(DISTANT_STORAGE, Resource.WOOD))
    }

    @Test
    fun resumesBeforeMidnightWithFootstepsStillWaitingToBecomeWear() {
        val storage = Cell(6, 1)
        val firstMark = Cell(2, 1)
        val wornGround = Cell(3, 1)
        val map = withWear(corridor(8), mapOf(firstMark to GroundWear(0, 11), wornGround to GroundWear(22, 3)))
        val courier = Colonist(1, "Alba", START, Role.HAUL, 4, Job(Action.DELIVER, 0, null, storage, 4))
        val world = fixture(map, courier, emptyMap(), storage, tick = 76)
        world.advanceTicks(3)
        assertEquals(GroundWear(0, 12), world.snapshot().map.groundWear[firstMark])

        val resumed = roundTrip(directory!!.resolve("antes-de-medianoche.mv.db"), world)
        verifyContinuation(world, resumed, 1)
        val wear = resumed.snapshot().map.groundWear
        assertEquals(GroundWear(12, 0), wear[firstMark])
        assertEquals(GroundWear(24, 0), wear[wornGround])
        assertEquals(GroundWear(0, 1), wear[Cell(5, 1)])
        verifyContinuation(world, resumed, 122)
    }

    @Test
    fun resumesTheSecondTickOfASlowStepAndThenTheRestOfTheDelivery() {
        val file = directory!!.resolve("entrega.mv.db")
        val sand = Cell(2, 1)
        val storage = Cell(6, 1)
        val map: WorldMap = corridor(8)
        map.setTerrain(sand.x, sand.y, Terrain.SAND)
        val person =
            Colonist(
                1,
                "Alba",
                START,
                ColonySnapshot.Role.HAUL,
                4,
                Job(ColonySnapshot.Action.DELIVER, 0, null, storage, 4),
            )
        val world: WorldState = Companion.fixture(map, person, emptyMap(), storage)

        world.advanceTicks(1)
        assertEquals(START, courier(world).position)
        assertEquals(NavigationSnapshot.COLONIST_POINTS_PER_TICK, navigation(world).stepProgress)
        var resumed = roundTrip(file, world)
        verifyContinuation(world, resumed, 1)
        assertEquals(sand, courier(resumed).position)
        assertEquals(0, navigation(resumed).stepProgress)
        assertEquals(4, courier(resumed).cargo)

        resumed = roundTrip(file, world)
        verifyContinuation(world, resumed, 5)
        assertEquals(4, resumed.colony().snapshot().unitsAt(storage, Resource.WOOD))
        assertTrue(resumed.colony().snapshot().navigation.isEmpty())
        assertEquals(0, courier(resumed).cargo)
    }

    @Test
    @Throws(Exception::class)
    fun failureWritingARouteRollsBackThePreviousSearchAndWorldTogether() {
        val file = directory!!.resolve("navegacion-atomica.mv.db")
        val world: WorldState = distantPickup()
        world.advanceTicks(1)
        val pending = world.snapshot()
        repository.save(file, pending)
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute(
                    "ALTER TABLE navigation_cells ADD CONSTRAINT only_search CHECK (travel_ticks IS NOT NULL)"
                )
            }
        }
        world.advanceTicks(1)
        assertFalse(navigation(world).route.isEmpty())
        assertThrows<SaveException>(
            SaveException::class.java,
            Executable { repository.save(file, world.snapshot()) },
        )
        assertEquals(pending, repository.load(file))
    }

    private fun roundTrip(file: Path, world: WorldState): WorldState {
        val snapshot = world.snapshot()
        repository.save(file, snapshot)
        val loaded = repository.load(file)
        assertEquals(snapshot, loaded)
        return restore(loaded)
    }

    companion object {
        private val START = Cell(1, 1)
        private val DISTANT_PILE = Cell(310, 1)
        private val DISTANT_STORAGE = Cell(314, 1)

        private fun verifyContinuation(uninterrupted: WorldState, resumed: WorldState, ticks: Int) {
            for (elapsed in 1..ticks) {
                uninterrupted.advanceTicks(1)
                resumed.advanceTicks(1)
                assertEquals(
                    uninterrupted.snapshot(),
                    resumed.snapshot(),
                    "Diferencia después de " + elapsed + " ticks",
                )
            }
        }

        private fun distantPickup(wear: Map<Cell, GroundWear> = emptyMap()): WorldState {
            val pickup = Job(ColonySnapshot.Action.PICK_UP, 0, DISTANT_PILE, DISTANT_STORAGE, 4)
            val colonist = Colonist(1, "Alba", START, ColonySnapshot.Role.HAUL, 0, pickup)
            val map: WorldMap = corridor(320)
            for (x in 0..319) map.setTerrain(x, 0, Terrain.GRASS)
            return Companion.fixture(
                withWear(map, wear),
                colonist,
                mapOf(DISTANT_PILE to ItemStack(Resource.WOOD, 4)),
                DISTANT_STORAGE,
            )
        }

        private fun corridor(width: Int): WorldMap {
            val map = WorldMap(width, 4, Terrain.WATER)
            for (x in 0..<width) map.setTerrain(x, 1, Terrain.GRASS)
            return map
        }

        private fun withWear(map: WorldMap, wear: Map<Cell, GroundWear>): WorldMap {
            val snapshot = map.snapshot()
            return WorldMap.restore(MapSnapshot(snapshot.width, snapshot.height, snapshot.terrain, wear))
        }

        private fun fixture(
            map: WorldMap,
            colonist: Colonist,
            piles: Map<Cell, ItemStack>,
            storage: Cell,
            tick: Long = 0,
            catalog: ContentCatalog = ContentCatalog.STANDARD,
            hens: List<HenSnapshot> = emptyList(),
            buildings: List<Building> = emptyList(),
        ): WorldState {
            val other = Colonist(2, "Bruno", Cell(1, 3), ColonySnapshot.Role.FREE, 0, Job.IDLE)
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    piles,
                    mapOf(storage to Stockpile.WOOD),
                    buildings,
                    listOf(colonist, other),
                    hens = hens,
                )
            return restore(
                WorldSnapshot(
                    "Navegación",
                    tick,
                    maxOf(3L, (hens.maxOfOrNull { it.id } ?: 0L) + 1, (buildings.maxOfOrNull { it.id } ?: 0L) + 1),
                    42,
                    42,
                    1,
                    map.snapshot(),
                    mutableListOf<ScheduledCommand>(),
                    colony,
                    catalog,
                )
            )
        }

        private fun courier(world: WorldState): Colonist {
            return world.colony().snapshot().colonists.first()
        }

        private fun navigation(world: WorldState): NavigationSnapshot {
            return world.colony().snapshot().navigation.getValue(1L)
        }

        @Throws(Exception::class)
        private fun rawConnection(file: Path): Connection {
            val path = file.toAbsolutePath().toString()
            return DriverManager.getConnection(
                "jdbc:h2:file:" + path.substring(0, path.length - ".mv.db".length),
                "sa",
                "",
            )
        }
    }
}
