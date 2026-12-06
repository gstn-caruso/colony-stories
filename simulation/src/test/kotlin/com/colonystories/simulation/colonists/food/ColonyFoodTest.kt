package com.colonystories.simulation.colonists.food

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class ColonyFoodTest {
    @Test
    fun markedBushIsHarvestedOnceAndOnlyFoodStorageReceivesTheLooseRations() {
        val woodStockpile = Cell(5, 2)
        val foodStockpile = Cell(6, 2)
        val looseWood = Cell(9, 2)
        val world: WorldState =
            Companion.flat(
                mapOf(BUSH to Bush(false, 5)),
                mapOf(looseWood to ItemStack(Resource.WOOD, 3)),
                worker(1, ColonySnapshot.Role.GATHER, 0),
                worker(2, ColonySnapshot.Role.HAUL, 0),
            )
        val colony = world.colony()
        assertTrue(colony.addStockpile(woodStockpile, Stockpile.WOOD))
        assertTrue(colony.addStockpile(foodStockpile, Stockpile.FOOD))
        assertTrue(colony.markBush(BUSH, true))

        world.advanceTicks(80)

        assertFalse(colony.snapshot().bushes.containsKey(BUSH))
        assertEquals(
            mapOf(
                woodStockpile to ItemStack(Resource.WOOD, 3),
                foodStockpile to ItemStack(Resource.FOOD, 5),
            ),
            colony.snapshot().piles.mapValues { (_, pile) -> pile.copy(id = 0) },
        )
    }

    @Test
    fun twoHungryColonistsCanClaimTheLastRationOnlyOnce() {
        val world: WorldState =
            Companion.flat(
                emptyMap(),
                mapOf(FOOD to ItemStack(Resource.FOOD, 1)),
                worker(1, ColonySnapshot.Role.FREE, ColonySnapshot.HUNGER_CRITICAL - 1),
                worker(2, ColonySnapshot.Role.FREE, ColonySnapshot.HUNGER_CRITICAL - 1),
            )
        world.advanceTicks(1)

        assertEquals(
            1,
            world
                .snapshot()
                .colony!!
                .colonists
                .count { person -> person.job.action == ColonySnapshot.Action.EAT },
        )
        assertEquals(1, world.snapshot().colony!!.unitsAt(FOOD, Resource.FOOD))

        world.advanceTicks(20)

        val colony = world.snapshot().colony!!
        assertEquals(0, colony.unitsAt(FOOD, Resource.FOOD))
        assertEquals(
            1,
            colony.colonists
                .count { person -> person.hunger < ColonySnapshot.HUNGER_CRITICAL },
        )
        val stillHungry =
            colony.colonists
                .first { person -> person.hunger >= ColonySnapshot.HUNGER_CRITICAL }
        assertTrue(world.colony().activity(stillHungry).contains("comida accesible"))
    }

    @Test
    fun hungerPausesAnActiveHarvestAndResumesItAfterEating() {
        val harvest = Job(ColonySnapshot.Action.HARVEST, 0, null, BUSH, 0)
        val world: WorldState =
            Companion.flat(
                mapOf(BUSH to Bush(true, 2)),
                mapOf(FOOD to ItemStack(Resource.FOOD, 1)),
                worker(1, ColonySnapshot.Role.GATHER, ColonySnapshot.HUNGER_CRITICAL - 1)
                    .assign(harvest),
                worker(2, ColonySnapshot.Role.HAUL, 0),
            )
        world.advanceTicks(1)
        val eating: Colonist = world.snapshot().colony!!.colonists.first()
        assertEquals(ColonySnapshot.Action.EAT, eating.job.action)
        assertEquals(harvest, eating.pausedJob)
        assertEquals(1, world.snapshot().colony!!.unitsAt(FOOD, Resource.FOOD))

        world.advanceTicks(40)

        val colony = world.snapshot().colony!!
        assertEquals(Job.IDLE, colony.colonists.first().pausedJob)
        assertEquals(2, colony.unitsAt(BUSH, Resource.FOOD))
        assertEquals(0, colony.unitsAt(FOOD, Resource.FOOD))
    }

    @Test
    fun aColonyWithoutRationsSendsOneForagerToTheNearestReachableUnmarkedBush() {
        val blocked = Cell(3, 2)
        val distant = Cell(10, 2)
        val farther = Cell(10, 7)
        val world = flat(
            mapOf(blocked to Bush(false, 4), distant to Bush(false, 4), farther to Bush(false, 4)),
            emptyMap(),
            worker(1, Role.FREE, 0),
            worker(2, Role.FREE, 0),
        )
        world.schedule(1, SetTerrain(blocked.x, blocked.y, Terrain.WATER))
        world.advanceTicks(1)

        val people = world.snapshot().colony!!.colonists
        val forager = people.single { it.job.reason == JobReason.FOOD_SHORTAGE }
        assertEquals(distant, forager.job.destination)
        assertTrue(world.colony().activity(forager).contains("Buscando comida"))

        world.advanceTicks(20)

        val colony = world.snapshot().colony!!
        assertEquals(4, colony.unitsAt(distant, Resource.FOOD))
        assertEquals(setOf(blocked, farther), colony.bushes.keys)
    }

    @Test
    fun aStarvingCollectorKeepsWorkingAndCanEatTheFoodTheyHarvest() {
        val world: WorldState =
            Companion.flat(
                mapOf(BUSH to Bush(false, 2)),
                emptyMap(),
                worker(1, ColonySnapshot.Role.GATHER, ColonySnapshot.MAX_HUNGER - 1),
                worker(2, ColonySnapshot.Role.HAUL, 0),
            )
        world.advanceTicks(1)
        val collector = world.snapshot().colony!!.colonists.first()
        assertEquals(ColonySnapshot.Action.HARVEST, collector.job.action)
        assertEquals(JobReason.FOOD_SHORTAGE, collector.job.reason)
        assertTrue(collector.health < ColonySnapshot.MAX_HEALTH)

        world.advanceTicks(30)

        val colony = world.snapshot().colony!!
        assertTrue(colony.colonists.first().hunger < ColonySnapshot.HUNGER_CRITICAL)
        assertEquals(1, colony.unitsAt(BUSH, Resource.FOOD))
    }

    @Test
    fun aNewPlanReleasesAFoodDropInsideItsFootprintWithoutLosingTheCargo() {
        val origin = Cell(7, 2)
        val drop = Job(ColonySnapshot.Action.DELIVER, 0, null, origin, 2, Resource.FOOD)
        val carrier: Colonist = worker(1, ColonySnapshot.Role.HAUL, 0).carry(Resource.FOOD, 2, drop)
        val world: WorldState =
            Companion.flat(
                emptyMap(),
                emptyMap(),
                carrier,
                worker(2, ColonySnapshot.Role.GATHER, 0),
            )
        val colony = world.colony()

        colony.place(BuildingType.CABIN, origin, 0)

        val released = colony.snapshot().colonists.first()
        assertEquals(Job.IDLE, released.job)
        assertEquals(2, released.cargo)
        world.advanceTicks(20)
        assertTrue(
            BuildingType.CABIN.layout(origin, 0)
                .footprint
                .none(colony.snapshot().piles::containsKey)
        )
        assertEquals(2, colony.snapshot().piles.values.sumOf(ItemStack::units))
    }

    @Test
    fun losingTheRouteToAReservedMealLeavesTheRationForOthers() {
        val world: WorldState =
            Companion.flat(
                emptyMap(),
                mapOf(FOOD to ItemStack(Resource.FOOD, 1)),
                worker(1, ColonySnapshot.Role.FREE, ColonySnapshot.HUNGER_CRITICAL - 1),
                worker(2, ColonySnapshot.Role.FREE, 0),
            )
        world.advanceTicks(1)
        assertEquals(
            ColonySnapshot.Action.EAT,
            world.snapshot().colony!!.colonists.first().job.action,
        )
        world.schedule(2, SetTerrain(FOOD.x, FOOD.y, Terrain.WATER))
        world.advanceTicks(3)
        assertEquals(Job.IDLE, world.snapshot().colony!!.colonists.first().job)
        assertEquals(1, world.snapshot().colony!!.unitsAt(FOOD, Resource.FOOD))

        world.schedule(5, SetTerrain(FOOD.x, FOOD.y, Terrain.GRASS))
        world.advanceTicks(20)

        assertTrue(
            world.snapshot().colony!!.colonists.first().hunger < ColonySnapshot.HUNGER_CRITICAL
        )
        assertEquals(0, world.snapshot().colony!!.unitsAt(FOOD, Resource.FOOD))
    }

    companion object {
        private val BUSH = Cell(8, 2)
        private val FOOD = Cell(8, 5)

        private fun worker(id: Int, role: ColonySnapshot.Role, hunger: Int): Colonist {
            return Colonist(
                id.toLong(),
                "Colono " + id,
                Cell(id, 2),
                role,
                null,
                0,
                Job.IDLE,
                hunger,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
            )
        }

        private fun flat(
            bushes: Map<Cell, Bush>,
            piles: Map<Cell, ItemStack>,
            vararg people: Colonist,
        ): WorldState {
            val map = MapSnapshot(12, 8, List(96) { Terrain.GRASS })
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    bushes,
                    piles,
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(*people),
                )
            return restore(
                WorldSnapshot(
                    "Comida",
                    0,
                    3,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }
    }
}
