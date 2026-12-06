package com.colonystories.simulation.economy.production

import com.colonystories.simulation.animals.Flock
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot.Companion.start
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCalendar.Day
import com.colonystories.simulation.world.WorldCalendar.Season
import com.colonystories.simulation.world.WorldCalendar.at
import com.colonystories.simulation.world.WorldCalendar.day
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState.Companion.newColony
import com.colonystories.simulation.world.WorldState.Companion.restore
import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class SeasonalFoodTest {
    @Test
    fun calendarCrossesMidnightAndHasLongerSummerDaysInTheSouth() {
        val first = at(0, 42)
        assertEquals(LocalDate.of(1, 9, 1), first.day.date)
        assertEquals(LocalTime.of(8, 0), first.time)
        assertTrue(first.isDaylight)
        assertFalse(at(79, 42).isDaylight)
        val midnight = at(80, 42)
        assertEquals(LocalTime.MIDNIGHT, midnight.time)
        assertEquals(first.day.date.plusDays(1), midnight.day.date)

        val summer = day(111, 42)
        val winter = day(292, 42)
        assertEquals(Season.SUMMER, summer.season)
        assertEquals(Season.WINTER, winter.season)
        assertTrue(summer.daylightMinutes() > 14 * 60)
        assertTrue(winter.daylightMinutes() < 10 * 60)
        assertTrue(summer.meanTemperature() > winter.meanTemperature())
        assertEquals(summer, day(111, 42))
        assertNotEquals(summer, day(111, 17))
    }

    @Test
    fun vegetablesPauseInDryWeatherLoseGrowthInHardFrostAndRegrowAfterHarvest() {
        val dry = FoodPlot(FoodPlot.Kind.VEGETABLE, 8, 0, 0)
        assertEquals(8, dry.nextDay(day(Season.SPRING, 9, 20, 0, 750)).growth)
        var recovering = dry.nextDay(day(Season.SPRING, 9, 20, 15, 750))
        assertTrue(recovering.growth > dry.growth)
        assertTrue(
            recovering.nextDay(day(Season.WINTER, -7, 10, 0, 570)).growth < recovering.growth
        )
        val mild: Day = day(Season.SPRING, 9, 20, 7, 750)
        for (i in 0..4) recovering = recovering.nextDay(mild)
        assertEquals(6, recovering.units)
        assertEquals(0, recovering.afterHarvest().growth)
        assertEquals(0, recovering.afterHarvest().units)
    }

    @Test
    fun applesRipenOnceInAutumnAndIndividualLayingDependsOnFoodLightAndTemperature() {
        var apples = start(FoodPlot.Kind.ORCHARD)
        val summer: Day = day(Season.SUMMER, 14, 25, 8, 870)
        for (i in 0..34) apples = apples.nextDay(summer)
        assertEquals(0, apples.units)
        val autumn: Day = day(Season.AUTUMN, 8, 18, 4, 690)
        apples = apples.nextDay(autumn)
        assertEquals(8, apples.units)
        assertEquals(0, apples.afterHarvest().nextDay(autumn).units)
        val winter: Day = day(Season.WINTER, 0, 10, 4, 570)
        assertEquals(0, apples.nextDay(winter).growth)
        assertEquals(0, apples.nextDay(winter).units)

        assertEquals(0, Flock.layingGain(summer, 0))
        assertEquals(1, Flock.layingGain(summer, 1))
        assertEquals(4, Flock.layingGain(summer, 4))
        assertEquals(0, Flock.layingGain(winter, 4))
        assertEquals(0, Flock.layingGain(summer.copy(high = 35), 4))
        assertEquals(1, Flock.layingGain(summer.copy(low = -2, high = 15), 4))
    }

    @Test
    fun ripenedOrchardKeepsItsCatalogDefinitionUntilHarvest() {
        val kind = FoodPlot.Kind.ORCHARD
        val definition = ContentCatalog.STANDARD.crops.getValue(kind).copy(growth = 12, yield = 5)
        val autumn = day(Season.AUTUMN, 8, 18, 4, 690)
        val ripe = FoodPlot(kind, definition.growth, 20, 0, definition).nextDay(autumn)

        val waiting = ripe.nextDay(autumn)
        assertEquals(definition, waiting.definition)
        assertEquals(5, waiting.units)
        assertEquals(0, waiting.afterHarvest().nextDay(autumn).units)
    }

    @Test
    fun farmAndGatheringPostsClaimTheirOwnHarvestAndGainExperienceSeparately() {
        val lettuce = Cell(4, 3)
        val berries = Cell(4, 5)
        val map = MapSnapshot(10, 10, List(100) { Terrain.GRASS })
        val people: List<Colonist> =
            listOf(
                Colonist(1, "Alba", Cell(1, 2), ColonySnapshot.Role.FREE, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(2, 2), ColonySnapshot.Role.FREE, 0, Job.IDLE),
            )
        val state =
            ColonySnapshot(
                emptyMap(),
                mapOf(berries to Bush(true, 4)),
                emptyMap(),
                emptyMap(),
                mutableListOf<Building>(),
                people,
                mapOf(lettuce to FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6)),
            )
        val world =
            restore(
                WorldSnapshot(
                    "Cosechas",
                    0,
                    3,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    state,
                )
            )
        val colony = world.colony()
        assertTrue(colony.setProfessionSlots(ColonySnapshot.Role.FARM, 1))
        assertTrue(colony.setProfessionSlots(ColonySnapshot.Role.GATHER, 1))
        world.advanceTicks(1)
        for (person in colony.snapshot().colonists) {
            assertEquals(ColonySnapshot.Action.HARVEST, person.job.action)
            assertEquals(
                if (person.role == ColonySnapshot.Role.FARM) lettuce else berries,
                person.job.destination,
            )
        }

        world.advanceTicks(20)
        for (person in colony.snapshot().colonists) {
            assertEquals(
                if (person.role == ColonySnapshot.Role.FARM) 6 else 4,
                person.experienceIn(person.role),
            )
            assertEquals(1, person.experience.size)
        }
    }

    @Test
    fun colonistsBuildACoopAndCarryVegetablesAndEggsToCompatibleStorage() {
        val vegetables = Cell(4, 3)
        val food = Cell(6, 2)
        val wood = Cell(5, 2)
        val coopOrigin = Cell(9, 3)
        val map = MapSnapshot(16, 10, List(160) { Terrain.GRASS })
        val people: List<Colonist> =
            listOf(
                Colonist(1, "Alba", Cell(1, 2), ColonySnapshot.Role.FREE, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(2, 2), ColonySnapshot.Role.FREE, 0, Job.IDLE),
            )
        val state =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                mapOf(
                    Cell(2, 1) to ItemStack(Resource.WOOD, BuildingType.COOP.wood),
                ),
                emptyMap(),
                mutableListOf<Building>(),
                people,
            )
        val world =
            restore(
                WorldSnapshot(
                    "Granja",
                    0,
                    3,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    state,
                )
            )
        val colony = world.colony()
        assertTrue(colony.plant(vegetables, FoodPlot.Kind.VEGETABLE))
        assertFalse(colony.addStockpile(vegetables, Stockpile.FOOD))
        assertTrue(colony.addStockpile(food, Stockpile.FOOD))
        assertTrue(colony.addStockpile(wood, Stockpile.WOOD))
        val coopId = colony.place(BuildingType.COOP, coopOrigin, 0)

        world.advanceTicks(75)
        val nest = BuildingType.COOP.layout(coopOrigin, 0).inside.first()
        assertEquals(FoodPlot.Kind.COOP, colony.snapshot().foodPlots.getValue(nest).kind)
        assertEquals(2, colony.snapshot().hens.count { it.homeId == coopId })
        assertTrue(colony.setDoorOpen(coopId, true))
        colony.assign(1, ColonySnapshot.Role.FARM)
        colony.assign(2, ColonySnapshot.Role.HAUL)

        var collectedVegetables = false
        var collectedEggs = false
        var hauledEggs = false
        var previousNestUnits = 0
        var i = 0
        while (i < 55 * WorldCalendar.TICKS_PER_DAY && !hauledEggs) {
            world.advanceTicks(1)
            val snapshot = colony.snapshot()
            val nestUnits = snapshot.unitsAt(nest, Resource.FOOD)
            collectedVegetables =
                collectedVegetables or (snapshot.unitsAt(vegetables, Resource.FOOD) > 0)
            collectedEggs = collectedEggs or (nestUnits > 0)
            if (nestUnits < previousNestUnits) {
                hauledEggs =
                    snapshot.colonists
                        .any { person ->
                            nest == person.position &&
                                person.job.action == ColonySnapshot.Action.DELIVER &&
                                person.cargoType == Resource.FOOD &&
                                food == person.job.destination
                        }
            }
            previousNestUnits = nestUnits
            i++
        }
        assertTrue(collectedVegetables)
        assertTrue(collectedEggs)
        assertTrue(hauledEggs)
        world.advanceTicks(30)
        assertTrue(colony.snapshot().unitsAt(food, Resource.FOOD) > 0)
        assertEquals(0, colony.snapshot().unitsAt(wood, Resource.FOOD))
    }

    @Test
    fun anOrchardPlantedInSpringReachesTheStockpileInAutumn() {
        val world = newColony("Manzanos", 42)
        val appleTree = Cell(30, 31)
        val stock = Cell(34, 31)
        assertTrue(world.colony().plant(appleTree, FoodPlot.Kind.ORCHARD))
        assertTrue(world.colony().addStockpile(stock, Stockpile.FOOD))

        // Begin the check after the initial two rations have been eaten and just before autumn.
        world.advanceTicks(180L * WorldCalendar.TICKS_PER_DAY)
        assertEquals(0, world.snapshot().colony!!.unitsAt(stock, Resource.FOOD))
        world.advanceTicks(5L * WorldCalendar.TICKS_PER_DAY)
        val harvested = world.snapshot()
        assertEquals(Season.AUTUMN, harvested.calendar().day.season)
        assertEquals(0, harvested.colony!!.foodPlots.getValue(appleTree).units)
        assertTrue(harvested.colony.unitsAt(stock, Resource.FOOD) > 0)
    }

    companion object {
        private fun day(season: Season, low: Int, high: Int, rain: Int, light: Int): Day {
            return Day(
                LocalDate.of(1, 9, 1),
                season,
                low,
                high,
                rain,
                720 - light / 2,
                720 + light / 2,
            )
        }
    }
}
