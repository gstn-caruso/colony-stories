package com.colonystories

import com.colonystories.colonies.Colonies
import com.colonystories.colonies.Colonies.Saved
import com.colonystories.colonies.Colonies.register
import com.colonystories.construction.Blueprints
import com.colonystories.construction.Blueprints.TraceRequest
import com.colonystories.economy.Designations
import com.colonystories.economy.Designations.AreaRequest
import com.colonystories.economy.Designations.PlantRequest
import com.colonystories.economy.Designations.StockRequest
import com.colonystories.economy.ReadEconomy
import com.colonystories.economy.ReadEconomy.Cargo
import com.colonystories.economy.ReadEconomy.Pile
import com.colonystories.persistence.H2SaveRepository
import com.colonystories.playback.Playback
import com.colonystories.simulation.*
import com.colonystories.simulation.Colony.TraceShape
import com.colonystories.simulation.WorldState.Companion.newColony
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class FeatureUseCasesTest {
    @Test
    fun givenAnEconomicViewWhenTreesAreMarkedThenOnlyTheNextCapturedViewChanges() {
        val useCases = economyUseCases()
        val world = newColony("Bosque", 113)
        val snapshot = world.snapshot()
        val tree = snapshot.colony!!.trees.keys.iterator().next()
        val before = useCases.execute(ReadEconomy.READ, snapshot)
        val area = Designations.Area(tree, tree, snapshot.map)

        val effects = useCases.execute(Designations.MARK_TREES, AreaRequest(world, area))
        val after = useCases.execute(ReadEconomy.READ, world.snapshot())

        assertEquals(1, effects.trees)
        assertFalse(before.treeAt(tree)!!.marked)
        assertTrue(after.treeAt(tree)!!.marked)
    }

    @Test
    fun givenPublicCropAndStorageFiltersWhenDesignatedThenTheReadContractReturnsThoseChoices() {
        val useCases = economyUseCases()
        val world = newColony("Bosque", 113)
        val snapshot = world.snapshot()
        val area = Designations.Area(Cell(0, 0), Cell(63, 63), snapshot.map)

        val planted =
            useCases.execute(
                Designations.PLANT,
                PlantRequest(world, area, Designations.Crop.ORCHARD),
            )
        val stored =
            useCases.execute(
                Designations.ADD_STOCKPILES,
                StockRequest(world, area, Designations.StockFilter.FOOD),
            )
        val view = useCases.execute(ReadEconomy.READ, world.snapshot())

        assertTrue(planted.plantings > 0)
        assertTrue(stored.stockpiles > 0)
        var orchards = 0
        var foodStorage = 0
        for (y in 0..<snapshot.map.height) {
            for (x in 0..<snapshot.map.width) {
                val cell = Cell(x, y)
                val plot = view.plotAt(cell)
                if (plot != null) {
                    assertEquals(ReadEconomy.PlotKind.ORCHARD, plot.kind)
                    assertFalse(plot.status.isBlank())
                    orchards++
                }
                if (view.stockpileAt(cell) == Designations.StockFilter.FOOD) foodStorage++
            }
        }
        assertEquals(planted.plantings, orchards)
        assertEquals(stored.stockpiles, foodStorage)
    }

    @Test
    fun givenTheMenuIllustrationWhenReadThenEmptyAndLoadedCargoAndPilesRemainRenderable() {
        val useCases = economyUseCases()
        register(
            useCases,
            H2SaveRepository(),
            Colonies.Catalog { directory: Path? -> mutableListOf<Saved>() },
        )

        val illustration = useCases.execute(Colonies.MENU_ILLUSTRATION, Unit)
        val economy = useCases.execute(ReadEconomy.READ, illustration)

        assertEquals(11, economy.wood)
        assertEquals(0, economy.food)
        assertEquals(Cargo(null, 0), economy.cargo(1))
        assertEquals(Cargo(ReadEconomy.Goods.WOOD, 3), economy.cargo(2))
        assertEquals(3, economy.carried)
        assertEquals(Pile(ReadEconomy.Goods.WOOD, 7), economy.pileAt(Cell(40, 29)))
        assertEquals(0, economy.unitsAt(Cell(40, 29), ReadEconomy.Goods.FOOD))
    }

    @Test
    fun givenRegisteredPlaybackWhenSessionStartsThenFramesAdvanceOnlyAfterResuming() {
        val useCases = UseCases()
        Playback.register(useCases)
        val world = newColony("Bosque", 113)
        useCases.execute(Playback.START_SESSION, Unit)

        assertEquals(
            Playback.Status(true, 1),
            useCases.execute(Playback.STATUS, Unit),
        )
        assertEquals(
            0,
            useCases.execute(Playback.ADVANCE_FRAME, Playback.Frame(world, 1f)),
        )
        useCases.execute(Playback.TOGGLE_PAUSE, Unit)
        useCases.execute(Playback.CYCLE_SPEED, Unit)
        assertEquals(
            10,
            useCases.execute(Playback.ADVANCE_FRAME, Playback.Frame(world, 1f)),
        )
        useCases.execute(Playback.PAUSE, Unit)
        assertEquals(
            Playback.Status(true, 2),
            useCases.execute(Playback.STATUS, Unit),
        )
    }

    @Test
    fun wallAndFloorLinesSnapToTheDominantAxisAndReuseTheirStartingPiece() {
        val useCases = UseCases()
        Blueprints.register(useCases)
        val world = newColony("Trazados", 42)
        for (type in listOf(BuildingType.WALL, BuildingType.STONE_FLOOR)) {
            val row = if (type == BuildingType.WALL) 30 else 32
            val anchor = Cell(28, row)
            world.colony().place(type, anchor, 0)
            val line = TraceRequest(world, type, anchor, Cell(31, row + 1), TraceShape.LINE)
            val preview = useCases.execute(Blueprints.PREVIEW_TRACE, line)

            assertTrue(preview.placement.valid(), preview.placement.reason)
            assertEquals(listOf(Cell(29, row), Cell(30, row), Cell(31, row)), preview.cells)
            assertEquals(3, preview.cost)
            assertEquals(
                3,
                useCases.execute(Blueprints.PLACE_TRACE, line).size,
            )
        }
        assertEquals(8, world.snapshot().colony!!.buildings.size)
    }

    @Test
    fun floorBucketFillsOneConnectedAreaInsideTheWallsAndDoor() {
        val useCases = UseCases()
        Blueprints.register(useCases)
        val world = newColony("Balde", 42)
        val room = RoomPlan(Cell(28, 30), Cell(32, 33))
        val door = Cell(30, 30)
        world.colony().placeRoom(room, door)
        world.colony().place(BuildingType.STONE_FLOOR, Cell(31, 32), 0)
        val seed = Cell(29, 31)
        val fill = TraceRequest(world, BuildingType.WOOD_FLOOR, seed, seed, TraceShape.FILL)
        val preview = useCases.execute(Blueprints.PREVIEW_TRACE, fill)

        assertTrue(preview.placement.valid(), preview.placement.reason)
        assertEquals(
            setOf(
                Cell(29, 31),
                Cell(30, 31),
                Cell(31, 31),
                Cell(29, 32),
                Cell(30, 32),
            ),
            HashSet<Any>(preview.cells),
        )
        assertEquals(5, preview.cost)
        assertEquals(
            5,
            useCases.execute(Blueprints.PLACE_TRACE, fill).size,
        )
        assertNull(world.colony().floorAt(door))
        assertNull(world.colony().floorAt(Cell(30, 29)))
        assertFalse(
            useCases
                .execute(
                    Blueprints.PREVIEW_TRACE,
                    fill,
                )
                .placement
                .valid()
        )
    }

    private fun economyUseCases(): UseCases {
        val useCases = UseCases()
        Designations.register(useCases)
        ReadEconomy.register(useCases)
        return useCases
    }
}
