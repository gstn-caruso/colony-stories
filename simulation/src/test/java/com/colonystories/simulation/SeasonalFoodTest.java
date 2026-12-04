package com.colonystories.simulation;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;

import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.economy.internal.FoodPlot.Kind;
import com.colonystories.simulation.WorldCalendar.Day;
import com.colonystories.simulation.WorldCalendar.Season;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SeasonalFoodTest {
    @Test
    void calendarCrossesMidnightAndHasLongerSummerDaysInTheSouth() {
        var first = WorldCalendar.at(0, 42);
        assertEquals(LocalDate.of(1, 9, 1), first.day().date());
        assertEquals(LocalTime.of(8, 0), first.time());
        assertTrue(first.isDaylight());
        assertFalse(WorldCalendar.at(79, 42).isDaylight());
        var midnight = WorldCalendar.at(80, 42);
        assertEquals(LocalTime.MIDNIGHT, midnight.time());
        assertEquals(first.day().date().plusDays(1), midnight.day().date());

        Day summer = WorldCalendar.day(111, 42);
        Day winter = WorldCalendar.day(292, 42);
        assertEquals(Season.SUMMER, summer.season());
        assertEquals(Season.WINTER, winter.season());
        assertTrue(summer.daylightMinutes() > 14 * 60);
        assertTrue(winter.daylightMinutes() < 10 * 60);
        assertTrue(summer.meanTemperature() > winter.meanTemperature());
        assertEquals(summer, WorldCalendar.day(111, 42));
        assertNotEquals(summer, WorldCalendar.day(111, 17));
    }

    @Test
    void vegetablesPauseInDryWeatherLoseGrowthInHardFrostAndRegrowAfterHarvest() {
        FoodPlot dry = new FoodPlot(Kind.VEGETABLE, 8, 0, 0);
        assertEquals(8, dry.nextDay(day(Season.SPRING, 9, 20, 0, 750), false).growth());
        var recovering = dry.nextDay(day(Season.SPRING, 9, 20, 15, 750), false);
        assertTrue(recovering.growth() > dry.growth());
        assertTrue(recovering.nextDay(day(Season.WINTER, -7, 10, 0, 570), false).growth()
                < recovering.growth());
        Day mild = day(Season.SPRING, 9, 20, 7, 750);
        for (int i = 0; i < 5; i++) recovering = recovering.nextDay(mild, false);
        assertEquals(6, recovering.units());
        assertEquals(0, recovering.afterHarvest().growth());
        assertEquals(0, recovering.afterHarvest().units());
    }

    @Test
    void applesRipenOnceInAutumnAndHensNeedLightAndAccessiblePasture() {
        FoodPlot apples = FoodPlot.start(Kind.ORCHARD);
        Day summer = day(Season.SUMMER, 14, 25, 8, 870);
        for (int i = 0; i < 35; i++) apples = apples.nextDay(summer, false);
        assertEquals(0, apples.units());
        Day autumn = day(Season.AUTUMN, 8, 18, 4, 690);
        apples = apples.nextDay(autumn, false);
        assertEquals(8, apples.units());
        assertEquals(0, apples.afterHarvest().nextDay(autumn, false).units());
        Day winter = day(Season.WINTER, 0, 10, 4, 570);
        assertEquals(0, apples.nextDay(winter, false).growth());
        assertEquals(0, apples.nextDay(winter, false).units());

        FoodPlot hens = FoodPlot.start(Kind.COOP);
        assertEquals(0, hens.nextDay(summer, false).units());
        assertEquals(0, hens.nextDay(winter, true).units());
        assertEquals(2, hens.nextDay(summer, true).units());
    }

    @Test
    void farmAndGatheringPostsClaimTheirOwnHarvestAndGainExperienceSeparately() {
        Cell lettuce = new Cell(4, 3);
        Cell berries = new Cell(4, 5);
        var map = new MapSnapshot(10, 10, Collections.nCopies(100, Terrain.GRASS));
        var people = List.of(
                new Colonist(1, "Alba", new Cell(1, 2), Role.FREE, 0, Job.IDLE),
                new Colonist(2, "Bruno", new Cell(2, 2), Role.FREE, 0, Job.IDLE));
        var state = new ColonySnapshot(Map.of(), Map.of(berries, new Bush(true, 4)),
                Map.of(), Map.of(), List.of(), people,
                Map.of(lettuce, new FoodPlot(Kind.VEGETABLE, 18, 32, 6)));
        WorldState world = WorldState.restore(new WorldSnapshot("Cosechas", 0, 3, 42, 42, 1, map, List.of(), state));
        Colony colony = world.colony();
        assertTrue(colony.setProfessionSlots(Role.FARM, 1));
        assertTrue(colony.setProfessionSlots(Role.GATHER, 1));
        world.advanceTicks(1);
        for (Colonist person : colony.snapshot().colonists()) {
            assertEquals(Action.HARVEST, person.job().action());
            assertEquals(person.role() == Role.FARM ? lettuce : berries, person.job().destination());
        }

        world.advanceTicks(20);
        for (Colonist person : colony.snapshot().colonists()) {
            assertEquals(person.role() == Role.FARM ? 6 : 4, person.experienceIn(person.role()));
            assertEquals(1, person.experience().size());
        }
    }

    @Test
    void colonistsBuildACoopAndCarryVegetablesAndEggsToCompatibleStorage() {
        Cell vegetables = new Cell(4, 3);
        Cell food = new Cell(6, 2);
        Cell wood = new Cell(5, 2);
        Cell coopOrigin = new Cell(9, 3);
        var map = new MapSnapshot(16, 10, Collections.nCopies(160, Terrain.GRASS));
        var people = List.of(
                new Colonist(1, "Alba", new Cell(1, 2), Role.FREE, 0, Job.IDLE),
                new Colonist(2, "Bruno", new Cell(2, 2), Role.FREE, 0, Job.IDLE));
        var state = new ColonySnapshot(Map.of(), Map.of(),
                Map.of(new Cell(2, 1), new ItemStack(Resource.WOOD, BuildingType.COOP.wood)),
                Map.of(), List.of(), people);
        var world = WorldState.restore(new WorldSnapshot("Granja", 0, 3, 42, 42, 1, map, List.of(), state));
        var colony = world.colony();
        assertTrue(colony.plant(vegetables, Kind.VEGETABLE));
        assertFalse(colony.addStockpile(vegetables, Stockpile.FOOD));
        assertTrue(colony.addStockpile(food, Stockpile.FOOD));
        assertTrue(colony.addStockpile(wood, Stockpile.WOOD));
        colony.place(BuildingType.COOP, coopOrigin, 0);

        world.advanceTicks(75);
        Cell nest = BuildingType.COOP.layout(coopOrigin, 0).inside().getFirst();
        assertEquals(Kind.COOP, colony.snapshot().foodPlots().get(nest).kind());
        assertTrue(colony.coopHasPasture(nest));
        colony.assign(1, Role.FARM);
        colony.assign(2, Role.HAUL);

        boolean collectedVegetables = false;
        boolean collectedEggs = false;
        boolean hauledEggs = false;
        int previousNestUnits = 0;
        for (int i = 0; i < 55 * WorldCalendar.TICKS_PER_DAY && !hauledEggs; i++) {
            world.advanceTicks(1);
            var snapshot = colony.snapshot();
            int nestUnits = snapshot.unitsAt(nest, Resource.FOOD);
            collectedVegetables |= snapshot.unitsAt(vegetables, Resource.FOOD) > 0;
            collectedEggs |= nestUnits > 0;
            if (nestUnits < previousNestUnits) {
                hauledEggs = snapshot.colonists().stream().anyMatch(person -> nest.equals(person.position())
                        && person.job().action() == Action.DELIVER && person.cargoType() == Resource.FOOD
                        && food.equals(person.job().destination()));
            }
            previousNestUnits = nestUnits;
        }
        assertTrue(collectedVegetables);
        assertTrue(collectedEggs);
        assertTrue(hauledEggs);
        world.advanceTicks(30);
        assertTrue(colony.snapshot().unitsAt(food, Resource.FOOD) > 0);
        assertEquals(0, colony.snapshot().unitsAt(wood, Resource.FOOD));
    }

    @Test
    void anOrchardPlantedInSpringReachesTheStockpileInAutumn() {
        WorldState world = WorldState.newColony("Manzanos", 42);
        Cell appleTree = new Cell(30, 31);
        Cell stock = new Cell(34, 31);
        assertTrue(world.colony().plant(appleTree, Kind.ORCHARD));
        assertTrue(world.colony().addStockpile(stock, Stockpile.FOOD));

        // Begin the check after the initial two rations have been eaten and just before autumn.
        world.advanceTicks(180L * WorldCalendar.TICKS_PER_DAY);
        assertEquals(0, world.snapshot().colony().unitsAt(stock, Resource.FOOD));
        world.advanceTicks(5L * WorldCalendar.TICKS_PER_DAY);
        var harvested = world.snapshot();
        assertEquals(Season.AUTUMN, harvested.calendar().day().season());
        assertEquals(0, harvested.colony().foodPlots().get(appleTree).units());
        assertTrue(harvested.colony().unitsAt(stock, Resource.FOOD) > 0);
    }

    private static Day day(Season season, int low, int high, int rain, int light) {
        return new Day(LocalDate.of(1, 9, 1), season, low, high, rain, 720 - light / 2, 720 + light / 2);
    }
}
