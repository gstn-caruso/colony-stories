package com.colonystories.simulation.colonists

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.colony.social.Relationship.Direction
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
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

internal class ColonyRestTest {
    @Test
    fun bothColonistsReserveDifferentBedsInTheNearestCabinAndRestToZero() {
        val fartherCabin =
            Building(
                3,
                BuildingType.CABIN,
                Cell(0, 6),
                0,
                true,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val world: WorldState =
            Companion.flat(
                listOf(fartherCabin, CABIN),
                emptyMap(),
                carrier(DELIVERY, 0, ALMOST_TIRED),
                resident(ALMOST_TIRED),
            )
        world.advanceTicks(1)

        val traveling: Colonist = first(world)
        assertEquals(ColonySnapshot.Action.REST, traveling.job.action)
        assertEquals(
            ColonySnapshot.Action.REST,
            world.colony().snapshot().colonists.last().job.action,
        )
        assertEquals(CABIN.id, traveling.job.buildingId)
        assertEquals(
            CABIN.layout().inside,
            world
                .colony()
                .snapshot()
                .colonists
                .map { person -> person.job.destination },
        )
        assertEquals(DELIVERY, traveling.pausedJob)
        assertEquals(ColonySnapshot.FATIGUE_REST_THRESHOLD, traveling.fatigue)
        assertFalse(traveling.inBed())

        world.advanceTicks(2)
        val inBed: Colonist = first(world)
        assertEquals(inBed.job.destination, inBed.position)
        assertEquals(ColonySnapshot.FATIGUE_REST_THRESHOLD + 2, inBed.fatigue)
        assertTrue(inBed.inBed())
        world.advanceTicks(1)
        assertEquals(inBed.fatigue - ColonySnapshot.REST_RECOVERY, first(world).fatigue)
        assertEquals(2, first(world).cargo)

        world.advanceTicks((Math.ceilDiv(inBed.fatigue, ColonySnapshot.REST_RECOVERY) - 1).toLong())
        val awake: Colonist = first(world)
        assertEquals(0, awake.fatigue)
        assertEquals(DELIVERY, awake.job)
        assertEquals(Job.IDLE, awake.pausedJob)
        assertEquals(2, awake.cargo)
        world.advanceTicks(10)
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD))
    }

    @Test
    fun aTiredColonistSeeksTrustedCompanyAndAvoidsTenseCompanyInSimilarCabins() {
        val left = Building(3, BuildingType.CABIN, Cell(2, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val right = Building(4, BuildingType.CABIN, Cell(6, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val alba = carrier(DELIVERY, 0, ALMOST_TIRED).move(Cell(5, 3))

        fun choose(company: Building, trust: Int): Colonist {
            val bed = company.layout().inside.last()
            val bruno = resident(90).move(bed).assign(Job(Action.REST, company.id, null, bed, 0))
            val world = flat(
                listOf(left, right), emptyMap(), alba, bruno,
                relationships = mapOf(Direction(alba.id, bruno.id) to Relationship(trust)),
            )
            world.advanceTicks(1)
            return first(world)
        }

        assertEquals(left.id, choose(right, 0).job.buildingId)
        val trusting = choose(right, 1)
        assertEquals(right.id, trusting.job.buildingId)
        assertTrue(checkNotNull(trusting.mind.rest).calculation.contains("Compañía de confianza"))
        assertEquals(right.id, choose(left, -1).job.buildingId)
    }

    @Test
    fun aBlockedCabinLetsTheColonistFinishWorkAtMaximumFatigue() {
        val world: WorldState =
            Companion.flat(
                listOf(CABIN),
                emptyMap(),
                carrier(DELIVERY, 0, ColonySnapshot.MAX_FATIGUE - 1),
                resident(0),
            )
        blockDoorAt(world, 1)
        world.advanceTicks(1)

        val working: Colonist = first(world)
        assertEquals(DELIVERY, working.job)
        assertEquals(ColonySnapshot.MAX_FATIGUE, working.fatigue)
        assertTrue(world.colony().activityState(working).lacksBed)
        world.advanceTicks(4)
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD))
        assertEquals(ColonySnapshot.MAX_FATIGUE, first(world).fatigue)
    }

    @Test
    fun criticalHungerTakesPriorityWhenBothNeedsReachTheirThresholds() {
        val world: WorldState =
            Companion.flat(
                listOf(CABIN),
                mapOf(FOOD to ItemStack(Resource.FOOD, 1)),
                carrier(DELIVERY, ColonySnapshot.HUNGER_CRITICAL - 1, ALMOST_TIRED),
                resident(0),
            )
        world.advanceTicks(1)

        val eating: Colonist = first(world)
        assertEquals(ColonySnapshot.Action.EAT, eating.job.action)
        assertEquals(DELIVERY, eating.pausedJob)
        assertEquals(2, eating.cargo)
    }

    @Test
    fun aReachableMealInterruptsSleepAndKeepsTheOriginalDelivery() {
        val world: WorldState =
            Companion.flat(
                listOf(CABIN),
                mapOf(FOOD to ItemStack(Resource.FOOD, 1)),
                carrier(DELIVERY, ColonySnapshot.HUNGER_CRITICAL - 6, ALMOST_TIRED),
                resident(ColonySnapshot.FATIGUE_REST_THRESHOLD - 6),
            )
        world.advanceTicks(5)
        val asleep: Colonist = first(world)
        assertEquals(ColonySnapshot.Action.REST, asleep.job.action)
        assertEquals(asleep.position, asleep.job.destination)
        val otherBed: Cell? = CABIN.layout().inside.last()
        world.schedule(6, SetTerrain(otherBed!!.x, otherBed.y, Terrain.WATER))

        world.advanceTicks(1)

        val eating: Colonist = first(world)
        assertEquals(ColonySnapshot.Action.EAT, eating.job.action)
        assertEquals(DELIVERY, eating.pausedJob)
        assertEquals(asleep.fatigue + 1, eating.fatigue)
        assertEquals(Resource.WOOD, eating.cargoType)
        assertEquals(2, eating.cargo)
        val other: Colonist = world.colony().snapshot().colonists.last()
        assertEquals(ColonySnapshot.Action.REST, other.job.action)
        assertEquals(asleep.job.destination, other.job.destination)

        world.advanceTicks(7)
        assertEquals(0, first(world).hunger)
        assertEquals(DELIVERY, first(world).job)
        assertEquals(2, first(world).cargo)
        assertEquals(0, world.colony().snapshot().unitsAt(FOOD, Resource.FOOD))
    }

    @Test
    fun losingTheRouteToBedReleasesItAndResumesAReachableDelivery() {
        val world: WorldState =
            Companion.flat(
                listOf(CABIN),
                emptyMap(),
                carrier(DELIVERY, 0, ALMOST_TIRED),
                resident(0),
            )
        world.advanceTicks(1)
        assertEquals(ColonySnapshot.Action.REST, first(world).job.action)
        blockDoorAt(world, 2)

        world.advanceTicks(1)

        val diverted: Colonist = first(world)
        assertEquals(DELIVERY, diverted.job)
        assertEquals(Job.IDLE, diverted.pausedJob)
        assertEquals(2, diverted.cargo)
        world.advanceTicks(6)
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD))
    }

    @Test
    fun aColonistCanCrossADismantlingTradePostOnTheWayToBed() {
        val post = Building(3, BuildingType.TRADE_POST, Cell(7, 3), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val world = flat(
            listOf(post, CABIN), emptyMap(),
            carrier(DELIVERY, 0, ALMOST_TIRED), resident(0).changeRole(Role.BUILD),
        )
        assertTrue(world.colony().designateDismantling(post.id))
        world.advanceTicks(1)
        assertEquals(post.origin, first(world).position)
        val resumed = restore(world.snapshot())

        resumed.advanceTicks(4)
        assertTrue(first(resumed).inBed())
        resumed.advanceTicks(25)
        assertNull(resumed.colony().buildingAt(post.origin))
    }

    @Test
    fun cancelingPausedConstructionClearsTheDeliveryAndKeepsTheCargo() {
        val site =
            Building(
                3,
                BuildingType.DEPOT,
                Cell(10, 4),
                0,
                false,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val constructionDelivery =
            Job(ColonySnapshot.Action.DELIVER, site.id, null, site.layout().inside.first(), 2)
        val world: WorldState =
            Companion.flat(
                listOf(site, CABIN),
                emptyMap(),
                carrier(constructionDelivery, 0, ALMOST_TIRED),
                resident(0),
            )
        world.advanceTicks(1)
        val rest: Job = first(world).job
        assertEquals(ColonySnapshot.Action.REST, rest.action)
        assertEquals(constructionDelivery, first(world).pausedJob)

        assertTrue(world.colony().cancel(site.id))

        assertEquals(rest, first(world).job)
        assertEquals(Job.IDLE, first(world).pausedJob)
        assertEquals(2, first(world).cargo)
        world.advanceTicks(
            (2 +
                    Math.ceilDiv(
                        ColonySnapshot.FATIGUE_REST_THRESHOLD + 2,
                        ColonySnapshot.REST_RECOVERY,
                    ))
                .toLong()
        )
        assertEquals(Job.IDLE, first(world).job)
        assertEquals(0, first(world).fatigue)
        assertEquals(2, first(world).cargo)
        world.advanceTicks(10)
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD))
    }

    @Test
    fun anotherColonistCanFinishConstructionWhileADeliveryIsPaused() {
        val type = BuildingType.DEPOT
        val suppliedWood = type.wood - 2
        val site =
            Building(
                3,
                type,
                Cell(10, 4),
                0,
                false,
                suppliedWood,
                type.work * suppliedWood / type.wood,
                ColonySnapshot.FULL_CONDITION,
            )
        val stand = site.layout().inside.first()
        val constructionDelivery = Job(ColonySnapshot.Action.DELIVER, site.id, null, stand, 2)
        val second =
            Colonist(
                2,
                "Bruno",
                stand,
                ColonySnapshot.Role.HAUL,
                Resource.WOOD,
                2,
                Job.IDLE,
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
            )
        val world: WorldState =
            Companion.flat(
                listOf(site, CABIN),
                emptyMap(),
                carrier(constructionDelivery, 0, ALMOST_TIRED),
                second,
            )
        world.advanceTicks(1)
        assertEquals(constructionDelivery, first(world).pausedJob)
        assertEquals(type.wood, world.colony().buildingAt(stand)!!.delivered)

        world.advanceTicks(
            (2 +
                    Math.ceilDiv(
                        ColonySnapshot.FATIGUE_REST_THRESHOLD + 2,
                        ColonySnapshot.REST_RECOVERY,
                    ))
                .toLong()
        )

        assertTrue(world.colony().buildingAt(stand)!!.complete)
        assertEquals(0, world.colony().buildingAt(stand)!!.delivered)
        assertEquals(Job.IDLE, first(world).job)
        assertEquals(2, first(world).cargo)
    }

    companion object {
        private val FIRST_START = Cell(7, 2)
        private val SECOND_START = Cell(8, 2)
        private val STOCKPILE = Cell(3, 2)
        private val FOOD = Cell(11, 2)
        private val CABIN =
            Building(
                4,
                BuildingType.CABIN,
                Cell(6, 4),
                0,
                true,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        private val DELIVERY = Job(ColonySnapshot.Action.DELIVER, 0, null, STOCKPILE, 2)
        private val ALMOST_TIRED = ColonySnapshot.FATIGUE_REST_THRESHOLD - 1

        private fun carrier(job: Job, hunger: Int, fatigue: Int): Colonist {
            return Colonist(
                1,
                "Alba",
                FIRST_START,
                ColonySnapshot.Role.HAUL,
                Resource.WOOD,
                2,
                job,
                hunger,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                fatigue,
            )
        }

        private fun resident(fatigue: Int): Colonist {
            val move = Job(ColonySnapshot.Action.MOVE, 0, null, Cell(8, 9), 0)
            return Colonist(
                2,
                "Bruno",
                SECOND_START,
                ColonySnapshot.Role.FREE,
                null,
                0,
                move,
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                fatigue,
            )
        }

        private fun flat(
            buildings: List<Building>,
            piles: Map<Cell, ItemStack>,
            first: Colonist,
            second: Colonist,
            relationships: Map<Direction, Relationship> = emptyMap(),
        ): WorldState {
            val map = MapSnapshot(16, 12, List(16 * 12) { Terrain.GRASS })
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    piles,
                    mapOf(STOCKPILE to Stockpile.WOOD),
                    buildings,
                    listOf(first, second),
                    relationships = relationships,
                )
            return restore(
                WorldSnapshot(
                    "Descanso",
                    0,
                    5,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }

        private fun first(world: WorldState): Colonist {
            return world.colony().snapshot().colonists.first()
        }

        private fun blockDoorAt(world: WorldState, tick: Long) {
            val door: Cell? = CABIN.layout().door
            world.schedule(tick, SetTerrain(door!!.x, door.y, Terrain.WATER))
        }
    }
}
