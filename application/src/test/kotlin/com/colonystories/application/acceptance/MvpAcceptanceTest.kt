package com.colonystories.application.acceptance

import com.colonystories.application.desktop.desktopUseCases
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCommand
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonists.Colonists
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.economy.Designations
import com.colonystories.usecases.inspection.Inspection
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.AutoClose
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class MvpAcceptanceTest {
    @TempDir
    lateinit var directory: Path

    private val useCases = desktopUseCases()

    @AutoClose
    private lateinit var founded: Colonies.ActiveColony

    @AutoClose
    private lateinit var reopened: Colonies.ActiveColony

    @Test
    fun buildsAndFeedsAColonyThroughDetoursCancellationDismantlingAndReload() {
        val founding = Colonies.Founding("Aceptación M6", 42, directory, Colonies.Scenario.EXPANDED)
        founded = useCases.execute(Colonies.CREATE, founding)
        val world = founded.world
        val initial = world.snapshot()
        val start = checkNotNull(initial.colony)
        useCases.execute(Colonies.CREATE, founding).use { duplicate ->
            assertEquals(initial, duplicate.world.snapshot())
        }
        assertEquals(128, initial.map.width)
        assertEquals(128, initial.map.height)
        assertEquals(12, start.colonists.size)
        assertEquals(12, start.colonists.map { it.position }.toSet().size)
        val startingFood = start.piles.values.sumOf { it.units }
        assertEquals(12, startingFood)

        fun area(first: Cell, last: Cell = first) = Designations.Area(first, last, initial.map)
        fun designation(cell: Cell) = Designations.AreaRequest(world, area(cell))
        for ((role, slots) in listOf(Role.GATHER to 2, Role.LUMBER to 2, Role.HAUL to 3, Role.FARM to 2, Role.BUILD to 3)) {
            assertTrue(useCases.execute(Colonists.SET_PROFESSION_SLOTS, Colonists.ProfessionSlots(world, role, slots)))
        }
        for (cell in start.trees.keys.filter { it.distanceTo(Cell(64, 64)) <= 13 }) {
            assertEquals(1, useCases.execute(Designations.MARK_TREES, designation(cell)).trees)
        }
        val rock = start.rocks.keys.first()
        assertEquals(1, useCases.execute(Designations.MARK_ROCKS, designation(rock)).rocks)
        val storage = listOf(
            Cell(70, 66) to Designations.StockFilter.WOOD,
            Cell(69, 66) to Designations.StockFilter.STONE,
        )
        for ((cell, filter) in storage) {
            assertEquals(1, useCases.execute(Designations.ADD_STOCKPILES, Designations.StockRequest(world, area(cell), filter)).stockpiles)
        }
        val crop = Cell(64, 61)
        assertEquals(1, useCases.execute(Designations.PLANT, Designations.PlantRequest(world, area(crop), Designations.Crop.VEGETABLE)).plantings)
        for (cell in start.bushes.keys) {
            useCases.execute(Designations.MARK_BUSHES, designation(cell))
        }

        val carrying = advanceUntil(world, "transporte con una ruta activa") { courierWithRoute(it) != null }
        val courier = checkNotNull(courierWithRoute(carrying))
        val blocked = carrying.navigation.getValue(courier.id).route.first()
        world.schedule(world.snapshot().tick + 1, WorldCommand.SetTerrain(blocked.x, blocked.y, Terrain.WATER))
        world.advanceTicks(1)
        val detour = checkNotNull(world.snapshot().colony)
        assertNotEquals(blocked, detour.colonists.first { it.id == courier.id }.position)
        assertFalse(detour.navigation[courier.id]?.route.orEmpty().contains(blocked))
        assertEquals(material(carrying, Resource.WOOD), material(detour, Resource.WOOD))
        advanceUntil(world, "madera y piedra acopiadas") {
            it.unitsAt(Cell(70, 66), Resource.WOOD) > 0 && it.unitsAt(Cell(69, 66), Resource.STONE) == Rock.YIELD
        }
        advanceUntil(world, "bayas recolectadas") {
            it.bushes.size < start.bushes.size &&
                it.piles.values.filter { pile -> pile.resource == Resource.FOOD }.sumOf { pile -> pile.units } > startingFood
        }

        val doorCell = Cell(62, 62)
        val room = RoomPlan(Cell(60, 62), Cell(64, 65))
        val door = useCases.execute(Blueprints.PLACE_ROOM, Blueprints.RoomRequest(world, room, doorCell))
        val foot = Cell(61, 63)
        val floor = place(world, BuildingType.STONE_FLOOR, Cell(62, 64))
        val bed = place(world, BuildingType.BED, foot)
        val depot = place(world, BuildingType.DEPOT, Cell(67, 70))

        advanceUntil(world, "obra y entrega en curso") { state ->
            state.buildings.any { !it.complete && it.progress > 0 } &&
                state.colonists.any { it.job.action == Action.DELIVER && it.cargo > 0 }
        }
        val checkpoint = world.snapshot()
        useCases.execute(Colonies.SAVE, Colonies.SaveRequest(founded.edit, checkpoint))
        founded.close()
        reopened = useCases.execute(Colonies.OPEN, founded.edit.file)
        val resumed = reopened.world
        assertEquals(checkpoint, resumed.snapshot())
        world.advanceTicks(30)
        resumed.advanceTicks(30)
        assertEquals(world.snapshot(), resumed.snapshot())

        val complete = advanceUntil(resumed, "dormitorio y piso terminados") { state ->
            state.buildings.filter { it.id != depot }.all { it.complete }
        }
        assertTrue(complete.buildings.first { it.id == floor }.complete)
        assertTrue(useCases.execute(Blueprints.ROOM_SIZE, Blueprints.RoomProbe(resumed, foot)) > 0)
        val owner = complete.colonists.first {
            useCases.execute(Blueprints.ROOM_SIZE, Blueprints.RoomProbe(resumed, it.position)) == 0 &&
                it.position != doorCell
        }
        assertTrue(useCases.execute(Blueprints.ASSIGN_BED_OWNER, Blueprints.BedOwnership(resumed, bed, owner.id)))
        val crossing = advanceUntil(resumed, "la persona dueña de la cama cruza su puerta") { state ->
            state.colonists.any { it.id == owner.id && it.position == doorCell && it.job.buildingId == bed }
        }
        assertTrue(crossing.doors.getValue(door).open())
        val coop = place(resumed, BuildingType.COOP, Cell(67, 65))
        val housed = advanceUntil(resumed, "gallinero terminado") { state -> state.hens.size == 2 }
        val layout = housed.buildings.first { it.id == coop }.layout()
        assertTrue(housed.hens.all { it.position in layout.inside })
        assertFalse(housed.doors.getValue(coop).open())
        for (tick in 1..12) {
            resumed.advanceTicks(1)
            val state = checkNotNull(resumed.snapshot().colony)
            if (state.doors.getValue(coop).open()) break
            assertTrue(state.hens.all { it.position in layout.footprint })
        }
        assertTrue(useCases.execute(Blueprints.SET_DOOR_OPEN, Blueprints.DoorRequest(resumed, coop, true)))
        advanceUntil(resumed, "gallinas buscando forraje y un colono en la cama") { state ->
            state.hens.any { it.eatenToday > 0 } &&
                state.colonists.any { it.job.buildingId == bed && it.inBed() }
        }
        assertTrue(resumed.snapshot().colony!!.foodPlots.containsKey(crop))

        val pending = place(resumed, BuildingType.WALL, Cell(66, 66))
        advanceUntil(resumed, "material entregado al plano para cancelar") { state ->
            state.buildings.any { it.id == pending && !it.complete && it.delivered > 0 }
        }
        val wood = material(checkNotNull(resumed.snapshot().colony), Resource.WOOD)
        assertTrue(useCases.execute(Blueprints.CANCEL, Blueprints.Cancellation(resumed, pending)))
        assertEquals(wood, material(checkNotNull(resumed.snapshot().colony), Resource.WOOD))

        val wallCell = room.min.plus(0, 1)
        val wall = resumed.snapshot().colony!!.buildings.first { it.type == BuildingType.WALL && it.origin == wallCell }
        assertTrue(useCases.execute(Blueprints.SET_DISMANTLING, Blueprints.DismantlingRequest(resumed, wall.id, true)))
        val dismantled = advanceUntil(resumed, "pared desmontada") { state -> state.buildings.none { it.id == wall.id } }
        assertEquals(wood, material(dismantled, Resource.WOOD))
        assertEquals(0, useCases.execute(Blueprints.ROOM_SIZE, Blueprints.RoomProbe(resumed, foot)))
    }

    @Test
    fun inspectsEveryColonistSharingACell() {
        val world = WorldState.newExpandedColony("Inspección M6", 42)
        val colony = world.colony().snapshot()
        val cell = colony.colonists.first().position
        val crowd = colony.colonists.take(3).map { it.move(cell) }
        val view = ColonySnapshot(
            colony.trees, colony.bushes, colony.piles, colony.stockpiles, colony.buildings, crowd,
        )
        var previous = 0L
        for (expected in crowd.map { it.id } + crowd.first().id) {
            val selection = useCases.execute(Inspection.INSPECT_CELL, Inspection.CellRequest(world, cell, previous, view))
            assertEquals(expected, selection.personId)
            previous = selection.personId
        }
    }

    private fun courierWithRoute(state: ColonySnapshot): Colonist? =
        state.colonists.firstOrNull {
            it.job.action == Action.DELIVER && it.cargoType == Resource.WOOD &&
                (state.navigation[it.id]?.route?.size ?: 0) >= 2
        }

    private fun place(world: WorldState, type: BuildingType, at: Cell): Long =
        useCases.execute(Blueprints.PLACE, Blueprints.PlacementRequest(world, type, at, 0))

    private fun advanceUntil(world: WorldState, stage: String, condition: (ColonySnapshot) -> Boolean): ColonySnapshot {
        repeat(900) {
            val snapshot = checkNotNull(world.snapshot().colony)
            if (condition(snapshot)) return snapshot
            world.advanceTicks(1)
        }
        val final = world.snapshot()
        val colony = world.colony()
        val unfinished = final.colony!!.buildings.filterNot { it.complete }.joinToString { site ->
            "${site.type.label} ${site.origin}: ${site.progress}/${site.workNeeded()} · ${colony.siteBlockage(site.id)}"
        }
        error("No se alcanzó «$stage» en el tick ${final.tick}. Obras: $unfinished")
    }

    private fun material(state: ColonySnapshot, resource: Resource): Int {
        val trees = if (resource == Resource.WOOD) state.trees.size * ContentCatalog.STANDARD.deposits.getValue(ContentCatalog.Deposit.TREE).yield else 0
        return trees +
            state.piles.values.filter { it.resource == resource }.sumOf { it.units } +
            state.colonists.filter { it.cargoType == resource }.sumOf { it.cargo } +
            state.pendingReturns.filter { it.material == resource }.sumOf { it.units } +
            state.buildings.filter { it.type.material == resource }.sumOf {
                if (it.complete) it.type.materialUnits else it.delivered
            }
    }
}
