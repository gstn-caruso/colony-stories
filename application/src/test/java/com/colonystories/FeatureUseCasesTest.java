package com.colonystories;

import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.colonies.Colonies;
import com.colonystories.economy.Designations;
import com.colonystories.economy.ReadEconomy;
import com.colonystories.persistence.H2SaveRepository;
import com.colonystories.playback.Playback;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.WorldState;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeatureUseCasesTest {
    @Test
    void givenAnEconomicViewWhenTreesAreMarkedThenOnlyTheNextCapturedViewChanges() {
        var useCases = economyUseCases();
        WorldState world = WorldState.newColony("Bosque", 113);
        var snapshot = world.snapshot();
        Cell tree = snapshot.colony().trees().keySet().iterator().next();
        var before = useCases.execute(ReadEconomy.READ, snapshot);
        var area = new Designations.Area(tree, tree, snapshot.map());

        var effects = useCases.execute(Designations.MARK_TREES, new Designations.AreaRequest(world, area));
        var after = useCases.execute(ReadEconomy.READ, world.snapshot());

        assertEquals(1, effects.trees());
        assertFalse(before.treeAt(tree).marked());
        assertTrue(after.treeAt(tree).marked());
    }

    @Test
    void givenPublicCropAndStorageFiltersWhenDesignatedThenTheReadContractReturnsThoseChoices() {
        var useCases = economyUseCases();
        WorldState world = WorldState.newColony("Bosque", 113);
        var snapshot = world.snapshot();
        var area = new Designations.Area(new Cell(0, 0), new Cell(63, 63), snapshot.map());

        var planted = useCases.execute(Designations.PLANT,
                new Designations.PlantRequest(world, area, Designations.Crop.ORCHARD));
        var stored = useCases.execute(Designations.ADD_STOCKPILES,
                new Designations.StockRequest(world, area, Designations.StockFilter.FOOD));
        var view = useCases.execute(ReadEconomy.READ, world.snapshot());

        assertTrue(planted.plantings() > 0);
        assertTrue(stored.stockpiles() > 0);
        int orchards = 0, foodStorage = 0;
        for (int y = 0; y < snapshot.map().height(); y++) {
            for (int x = 0; x < snapshot.map().width(); x++) {
                Cell cell = new Cell(x, y);
                var plot = view.plotAt(cell);
                if (plot != null) {
                    assertEquals(ReadEconomy.PlotKind.ORCHARD, plot.kind());
                    assertFalse(plot.status().isBlank());
                    orchards++;
                }
                if (view.stockpileAt(cell) == Designations.StockFilter.FOOD) foodStorage++;
            }
        }
        assertEquals(planted.plantings(), orchards);
        assertEquals(stored.stockpiles(), foodStorage);
    }

    @Test
    void givenTheMenuIllustrationWhenReadThenEmptyAndLoadedCargoAndPilesRemainRenderable() {
        var useCases = economyUseCases();
        Colonies.register(useCases, new H2SaveRepository(), directory -> List.of());

        var illustration = useCases.execute(Colonies.MENU_ILLUSTRATION, null);
        var economy = useCases.execute(ReadEconomy.READ, illustration);

        assertEquals(11, economy.wood());
        assertEquals(0, economy.food());
        assertEquals(new ReadEconomy.Cargo(null, 0), economy.cargo(1));
        assertEquals(new ReadEconomy.Cargo(ReadEconomy.Goods.WOOD, 3), economy.cargo(2));
        assertEquals(3, economy.carried());
        assertEquals(new ReadEconomy.Pile(ReadEconomy.Goods.WOOD, 7), economy.pileAt(new Cell(40, 29)));
        assertEquals(0, economy.unitsAt(new Cell(40, 29), ReadEconomy.Goods.FOOD));
    }

    @Test
    void givenRegisteredPlaybackWhenSessionStartsThenFramesAdvanceOnlyAfterResuming() {
        var useCases = new UseCases();
        Playback.register(useCases);
        WorldState world = WorldState.newColony("Bosque", 113);
        useCases.execute(Playback.START_SESSION, null);

        assertEquals(new Playback.Status(true, 1), useCases.execute(Playback.STATUS, null));
        assertEquals(0, useCases.execute(Playback.ADVANCE_FRAME, new Playback.Frame(world, 1)));
        useCases.execute(Playback.TOGGLE_PAUSE, null);
        useCases.execute(Playback.CYCLE_SPEED, null);
        assertEquals(10, useCases.execute(Playback.ADVANCE_FRAME, new Playback.Frame(world, 1)));
        useCases.execute(Playback.PAUSE, null);
        assertEquals(new Playback.Status(true, 2), useCases.execute(Playback.STATUS, null));
    }

    private UseCases economyUseCases() {
        var useCases = new UseCases();
        Designations.register(useCases);
        ReadEconomy.register(useCases);
        return useCases;
    }
}
