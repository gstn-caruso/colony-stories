package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.newColony
import com.colonystories.simulation.world.WorldState.Companion.restore
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.io.TempDir

internal class PlayableColonyTest {
    private val woodPerTree = ContentCatalog.STANDARD.deposits.getValue(ContentCatalog.Deposit.TREE).yield

    @TempDir var directory: Path? = null
    private val saves = H2SaveRepository()

    @Test
    fun settleSaveDuringDeliveryReopenStoreAndRepairWithBalancedWood() {
        val world = newColony("Río del sur", 42)
        val colony = world.colony()
        assertEquals(64, world.snapshot().map.width)
        assertTrue(
            colony
                .snapshot()
                .colonists
                .all { p -> p.role == ColonySnapshot.Role.FREE }
        )
        val originalTrees: Int = colony.snapshot().trees.size
        for (tree in
            listOf(
                Cell(26, 32),
                Cell(26, 34),
                Cell(37, 36),
                Cell(39, 31),
                Cell(28, 28),
                Cell(33, 37),
            )) assertTrue(colony.markTree(tree, true))
        assertTrue(colony.addStockpile(Cell(31, 29)))
        colony.assign(1, ColonySnapshot.Role.GATHER)
        val cabin = colony.place(BuildingType.CABIN, Cell(28, 33), 0)
        until(world) { building(colony, cabin).complete }
        val depot = colony.place(BuildingType.DEPOT, Cell(34, 29), 0)
        until(world) {
            val builder: Colonist = colony.snapshot().colonists.get(1)
            building(
                    colony,
                    depot,
                )
                .progress > 0 &&
                builder.job.buildingId == depot &&
                builder.job.action == ColonySnapshot.Action.DELIVER &&
                builder.cargo > 0
        }

        val file = directory!!.resolve("sur.mv.db")
        saves.save(file, world.snapshot())
        assertEquals("Río del sur", saves.colonies(directory!!).first().name)
        val restored = restore(H2SaveRepository().load(file))
        val resumed = restored.colony()
        val elapsed: Int = until(restored) { building(resumed, depot).complete }
        world.advanceTicks(elapsed.toLong())
        assertEquals(world.snapshot(), restored.snapshot())
        until(restored) { originalTrees - resumed.snapshot().trees.size == 6 }
        resumed.assign(1, ColonySnapshot.Role.HAUL)
        val inside: List<Cell> = building(resumed, depot).layout().inside
        until(restored) {
            inside.sumOf { cell -> resumed.snapshot().unitsAt(cell, Resource.WOOD) } == 16
        }
        assertEquals(ColonySnapshot.Role.HAUL, resumed.snapshot().colonists.first().role)
        // Both residents use separate cabin berths, making the first repair due naturally.
        until(restored) { building(resumed, cabin).needsRepair() }
        until(restored) { building(resumed, cabin).progress > 2 }
        saves.save(file, restored.snapshot())
        val repairing = restore(saves.load(file))
        val repairTicks: Int =
            until(repairing) { !building(repairing.colony(), cabin).needsRepair() }
        restored.advanceTicks(repairTicks.toLong())
        assertEquals(restored.snapshot(), repairing.snapshot())
        val end: Int = remainingWood(repairing.colony().snapshot())
        assertEquals(
            6 * woodPerTree -
                BuildingType.CABIN.wood -
                BuildingType.DEPOT.wood -
                ColonySnapshot.REPAIR_WOOD,
            end,
        )
    }

    @Test
    fun switchingRolesAndCancellingAPlanReleaseClaimsAndKeepAllWood() {
        val world = newColony("Claro", 8)
        val colony = world.colony()
        val originalTrees: Int = colony.snapshot().trees.size
        val id = colony.place(BuildingType.CABIN, Cell(28, 33), 0)
        colony.markTree(Cell(26, 32), true)
        colony.assign(1, ColonySnapshot.Role.GATHER)
        until(world) { colony.snapshot().colonists.get(1).cargo > 0 }
        val before: Colonist = colony.snapshot().colonists.get(1)
        colony.assign(2, ColonySnapshot.Role.HAUL)
        val after: Colonist = colony.snapshot().colonists.get(1)
        assertEquals(before.cargo, after.cargo)
        assertEquals(Job.IDLE, after.job)
        until(world) { building(colony, id).delivered > 0 }
        assertTrue(colony.cancel(id))
        world.advanceTicks(30)
        val treesFelled: Int = originalTrees - colony.snapshot().trees.size
        assertEquals(treesFelled * woodPerTree, remainingWood(colony.snapshot()))
        assertTrue(colony.snapshot().colonists.all { p -> p.job.buildingId == 0L })
    }

    @Test
    fun freeWorkersShareDistinctStandsAndPlansRejectBlockedApproaches() {
        val world = newColony("Bosque", 42)
        val colony = world.colony()
        val origin = Cell(28, 33)
        val cabin = colony.place(BuildingType.CABIN, origin, 0)
        assertFalse(colony.preview(BuildingType.DEPOT, origin, 1).valid())
        assertFalse(colony.preview(BuildingType.CABIN, Cell(0, 0), 0).valid())
        colony.markTree(Cell(26, 32), true)
        colony.markTree(Cell(26, 34), true)
        colony.assign(1, ColonySnapshot.Role.GATHER)
        until(world) { building(colony, cabin).delivered == BuildingType.CABIN.wood }
        colony.assign(1, ColonySnapshot.Role.FREE)
        until(world) {
            colony
                .snapshot()
                .colonists
                .all { p -> p.job.action == ColonySnapshot.Action.WORK }
        }
        val people = colony.snapshot().colonists
        assertNotEquals(people.get(0).job.destination, people.get(1).job.destination)
        until(world) { building(colony, cabin).complete }
        val layout: BuildingType.Layout = building(colony, cabin).layout()
        assertTrue(layout.walls.none { cell: Cell -> colony.walkable(cell) })
        assertFalse(colony.walkable(layout.door))
        until(world) {
            colony
                .snapshot()
                .colonists
                .all { p ->
                    p.job.action == ColonySnapshot.Action.SHELTER &&
                        p.position.equals(p.job.destination)
                }
        }
        assertNotEquals(
            colony.snapshot().colonists.get(0).position,
            colony.snapshot().colonists.get(1).position,
        )
    }

    @Test
    fun theFirstTreeStartsTheCabinAndCancellingReturnsTheDeliveredMaterial() {
        val tree = Cell(26, 32)
        val initial = newColony("Primer árbol", 42).snapshot()
        val resources = initial.colony!!
        val singleTree =
            ColonySnapshot(
                mapOf(tree to resources.trees.getValue(tree)),
                resources.bushes,
                resources.piles,
                resources.stockpiles,
                resources.buildings,
                resources.colonists,
            )
        val world =
            restore(
                WorldSnapshot(
                    initial.name,
                    initial.tick,
                    initial.nextEntityId,
                    initial.generationSeed,
                    initial.randomState,
                    initial.nextCommandSequence,
                    initial.map,
                    initial.pendingCommands,
                    singleTree,
                )
            )
        val colony = world.colony()
        val cabin = colony.place(BuildingType.CABIN, Cell(28, 33), 0)
        colony.assign(1, ColonySnapshot.Role.GATHER)
        world.advanceTicks(160)
        val site: Building = building(colony, cabin)
        assertEquals(woodPerTree, site.delivered)
        assertTrue(site.progress > 0 && site.progress < site.workNeeded())
        assertFalse(site.complete)
        assertTrue(colony.cancel(cabin))
        assertEquals(woodPerTree, remainingWood(colony.snapshot()))
    }

    @Test
    fun savingDuringAutomaticFellingPreservesTheWorkAndSuppliesTheCabin() {
        val world = newColony("Tala para la obra", 42)
        val colony = world.colony()
        val originalTrees: Int = colony.snapshot().trees.size
        val cabin = colony.place(BuildingType.CABIN, Cell(28, 33), 0)
        world.advanceTicks(1)
        val settlers = colony.snapshot().colonists
        assertTrue(
            settlers
                .all { p ->
                    p.job.action == ColonySnapshot.Action.CHOP && p.job.buildingId == cabin
                }
        )
        assertNotEquals(settlers.first().job.source, settlers.last().job.source)
        val target = checkNotNull(settlers.first().job.source)
        until(world) { colony.snapshot().trees.getValue(target).progress > 0 }
        assertFalse(colony.snapshot().trees.getValue(target).marked)

        val file = directory!!.resolve("tala-para-obra.mv.db")
        saves.save(file, world.snapshot())
        val restored = restore(saves.load(file))
        assertEquals(world.snapshot(), restored.snapshot())
        val elapsed: Int =
            until(restored) { building(restored.colony(), cabin).complete }
        world.advanceTicks(elapsed.toLong())
        assertEquals(world.snapshot(), restored.snapshot())
        assertEquals(2, originalTrees - restored.snapshot().colony!!.trees.size)
        assertEquals(
            2 * woodPerTree - BuildingType.CABIN.wood,
            remainingWood(restored.snapshot().colony!!),
        )
    }

    @Test
    fun aPlanOverResidentsAndResourcesCanBeSavedDuringClearingAndFinished() {
        val origin = Cell(5, 5)
        val layout = BuildingType.CABIN.layout(origin, 0)
        val bush = origin.plus(2, 0)
        val crop = origin.plus(2, 1)
        val stockpile = origin.plus(3, 0)
        val trees = mapOf(
            requireNotNull(layout.door) to Tree(false, 0),
            requireNotNull(layout.approach) to Tree(false, 0),
        )
        val colonists: List<Colonist> =
            listOf(
                Colonist(1, "Alba", origin, ColonySnapshot.Role.FREE, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(5, 3), ColonySnapshot.Role.FREE, 0, Job.IDLE),
            )
        val resources =
            ColonySnapshot(
                trees,
                mapOf(bush to Bush(false, 4)),
                mapOf(
                    stockpile to ItemStack(Resource.WOOD, BuildingType.CABIN.wood),
                ),
                mapOf(stockpile to Stockpile.WOOD),
                mutableListOf<Building>(),
                colonists,
                mapOf(crop to FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6)),
            )
        val map = MapSnapshot(18, 14, List(18 * 14) { Terrain.GRASS })
        val world =
            restore(
                WorldSnapshot(
                    "Preparación",
                    0,
                    3,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    resources,
                )
            )
        val colony = world.colony()

        assertTrue(colony.preview(BuildingType.CABIN, origin, 0).valid())
        val building = colony.place(BuildingType.CABIN, origin, 0)
        assertTrue(colony.siteNeedsClearing(building))
        until(world) {
            colony
                .snapshot()
                .colonists
                .any { p ->
                    p.job.action == ColonySnapshot.Action.HARVEST &&
                        p.job.buildingId == building
                }
        }
        val file = directory!!.resolve("despeje.mv.db")
        saves.save(file, world.snapshot())
        val restored = restore(saves.load(file))
        assertEquals(world.snapshot(), restored.snapshot())

        val elapsed: Int =
            until(restored) { building(restored.colony(), building).complete }
        world.advanceTicks(elapsed.toLong())
        assertEquals(world.snapshot(), restored.snapshot())
        val after = restored.snapshot().colony!!
        assertTrue(after.trees.isEmpty())
        assertTrue(after.bushes.isEmpty())
        assertTrue(after.foodPlots.isEmpty())
        assertTrue(after.stockpiles.isEmpty())
        assertTrue(layout.footprint.none(after.piles::containsKey))
        assertTrue(after.colonists.none { p -> layout.walls.contains(p.position) })
        assertEquals(
            10,
            after.piles.values
                .filter { pile -> pile.resource == Resource.FOOD }
                .sumOf(ItemStack::units) +
                after.colonists
                    .filter { p -> p.cargoType == Resource.FOOD }
                    .sumOf(Colonist::cargo),
        )
        assertEquals(2 * woodPerTree, remainingWood(after))
    }

    @Test
    fun savingOnTheWayToEatPreservesTheRationAndThePausedWork() {
        verifyMealRoundTrip(false)
        verifyMealRoundTrip(true)
    }

    @Test
    fun givenDeliveryPausedByHunger_whenReloaded_thenCompletesLikeAnUninterruptedDelivery() {
        val floor = Building(2, BuildingType.WOOD_FLOOR, Cell(3, 5), 0, false, 0, 0, ColonySnapshot.FULL_CONDITION)
        val delivery = Job(Action.DELIVER, floor.id, null, floor.layout().workStands.first(), 1)
        val ration = Cell(6, 2)
        val carrier = Colonist(
            1, "Alba", Cell(2, 2), Role.HAUL, Resource.WOOD, 1, delivery,
            ColonySnapshot.HUNGER_CRITICAL - 1, ColonySnapshot.MAX_HEALTH, Job.IDLE,
        )
        val colony = ColonySnapshot(
            emptyMap(), emptyMap(), mapOf(ration to ItemStack(Resource.FOOD, 1)), emptyMap(),
            listOf(floor), listOf(carrier),
        )
        val map = MapSnapshot(10, 8, List(80) { Terrain.GRASS })
        val continuous = restore(WorldSnapshot("Entrega interrumpida", 0, 3, 42, 42, 1, map, emptyList(), colony))
        continuous.advanceTicks(1)
        val checkpoint = continuous.snapshot()
        val eating = checkpoint.colony!!.colonists.single()
        assertEquals(Action.EAT, eating.job.action)
        assertEquals(delivery, eating.pausedJob)
        assertEquals(1, eating.cargo)

        val file = directory!!.resolve("entrega-interrumpida.mv.db")
        saves.save(file, checkpoint)
        val resumed = restore(saves.load(file))
        assertEquals(checkpoint, resumed.snapshot())

        val ticksToMeal = until(continuous) { continuous.colony().snapshot().colonists.single().hunger == 0 }
        resumed.advanceTicks(ticksToMeal.toLong())
        assertEquals(continuous.snapshot(), resumed.snapshot())
        val fed = resumed.colony().snapshot().colonists.single()
        assertEquals(delivery, fed.job)
        assertEquals(Job.IDLE, fed.pausedJob)
        assertEquals(1, fed.cargo)

        val ticksToDelivery = until(continuous) { building(continuous.colony(), floor.id).delivered == 1 }
        resumed.advanceTicks(ticksToDelivery.toLong())
        val after = resumed.colony().snapshot()
        assertEquals(continuous.snapshot(), resumed.snapshot())
        assertEquals(1, after.buildings.single().delivered)
        assertEquals(0, after.colonists.single().cargo)
        assertEquals(0, after.unitsAt(ration, Resource.FOOD))
    }

    @Test
    fun savingBeforeASharedMealPreservesItsOutcomeAndRecordsTheExperienceOnce() {
        val map = MapSnapshot(12, 8, List(96) { Terrain.GRASS })
        val ration = Cell(8, 5)
        val memory = ScarcityMemory(mutableListOf<Long>(3L), emptyMap(), null)
        val alba =
            Colonist(
                1,
                "Alba",
                Cell(1, 2),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                ColonySnapshot.HUNGER_CRITICAL - 1,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                0,
                memory,
            )
        val bruno =
            Colonist(
                2,
                "Bruno",
                Cell(2, 2),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                ColonySnapshot.HUNGER_CRITICAL + 59,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
            )
        val colony =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                mapOf(ration to ItemStack(Resource.FOOD, 1)),
                emptyMap(),
                mutableListOf<Building>(),
                listOf(alba, bruno),
            )
        val original =
            restore(
                WorldSnapshot(
                    "Escasez",
                    20,
                    3,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        original.advanceTicks(1)
        val pending = original.snapshot()
        assertEquals(
            RationDecision.Status.PENDING,
            pending.colony!!.colonists.first().scarcity.lastDecision!!.status,
        )
        assertEquals(2, pending.colony!!.colonists.first().generosity(42))
        assertEquals(ColonySnapshot.Action.EAT, pending.colony!!.colonists.last().job.action)
        assertEquals(
            emptyMap<Long, Int>(),
            pending.colony!!.colonists.last().scarcity.sharesReceived,
        )

        val file = directory!!.resolve("cesion.mv.db")
        saves.save(file, pending)
        val resumed = restore(saves.load(file))
        assertEquals(pending, resumed.snapshot())

        original.advanceTicks(40)
        resumed.advanceTicks(40)
        assertEquals(original.snapshot(), resumed.snapshot())
        val completed = resumed.snapshot()
        assertEquals(0, completed.colony!!.unitsAt(ration, Resource.FOOD))
        val giver = completed.colony!!.colonists.first().scarcity
        assertEquals(listOf(3L), giver.maximumHungerTicks)
        assertEquals(RationDecision.Status.SHARED, giver.lastDecision!!.status)
        assertEquals(2, giver.lastDecision!!.generosity)
        assertEquals(3, completed.colony!!.colonists.first().generosity(42))
        assertEquals(mapOf(1L to 1), completed.colony!!.colonists.last().scarcity.sharesReceived)

        saves.save(file, completed)
        val loadedAgain = restore(saves.load(file))
        loadedAgain.advanceTicks(40)
        assertEquals(3, loadedAgain.snapshot().colony!!.colonists.first().generosity(42))
        assertEquals(
            mapOf(1L to 1),
            loadedAgain.snapshot().colony!!.colonists.last().scarcity.sharesReceived,
        )
    }

    private fun verifyMealRoundTrip(cancelWhileEating: Boolean) {
        val world = newColony("Primera cosecha", 42)
        val colony = world.colony()
        val bush = Cell(29, 27)
        val foodStockpile = Cell(38, 34)
        assertTrue(colony.assign(1, ColonySnapshot.Role.FARM))
        assertTrue(colony.markBush(bush, true))
        assertTrue(colony.addStockpile(foodStockpile, Stockpile.FOOD))
        world.advanceTicks((ColonySnapshot.HUNGER_CRITICAL - 2).toLong())
        assertEquals(6, colony.snapshot().unitsAt(foodStockpile, Resource.FOOD))
        assertTrue(colony.assign(1, ColonySnapshot.Role.GATHER))
        assertTrue(colony.assign(2, ColonySnapshot.Role.GATHER))
        val tree = Cell(26, 34)
        assertTrue(colony.markTree(tree, true))
        world.advanceTicks(1)
        val working = colony.snapshot().colonists.first()
        val felling: Job = working.job
        assertEquals(ColonySnapshot.Action.CHOP, felling.action)
        assertEquals(JobReason.HELPING, felling.reason)
        assertNotEquals(0, working.boldnessAdjustment)
        world.advanceTicks(1)
        val eating = colony.snapshot().colonists.first()
        assertEquals(ColonySnapshot.Action.EAT, eating.job.action)
        assertEquals(JobReason.CRITICAL_HUNGER, eating.job.reason)
        assertEquals(working.boldnessAdjustment, eating.boldnessAdjustment)
        assertEquals(felling, eating.pausedJob)
        val file = directory!!.resolve("hambre.mv.db")

        saves.save(file, world.snapshot())
        val restored = restore(saves.load(file))

        assertEquals(world.snapshot(), restored.snapshot())
        if (cancelWhileEating) {
            assertTrue(world.colony().markTree(tree, false))
            assertTrue(restored.colony().markTree(tree, false))
            assertEquals(Job.IDLE, restored.colony().snapshot().colonists.first().pausedJob)
        }
        restored.advanceTicks(100)
        world.advanceTicks(100)
        assertEquals(world.snapshot(), restored.snapshot())
        assertEquals(cancelWhileEating, restored.snapshot().colony!!.trees.containsKey(tree))
        val after: Colonist = restored.snapshot().colony!!.colonists.first()
        assertEquals(
            Math.min(4, working.boldness(42) + (if (cancelWhileEating) 0 else 1)),
            after.boldness(42),
        )
        assertEquals(4, restored.snapshot().colony!!.unitsAt(foodStockpile, Resource.FOOD))
    }

    @Test
    fun savingOnTheWayToBedAndDuringSleepContinuesLikeAnUninterruptedColony() {
        val stockpile = Cell(3, 2)
        val delivery = Job(ColonySnapshot.Action.DELIVER, 0, null, stockpile, 2)
        val cabin =
            Building(
                3,
                BuildingType.CABIN,
                Cell(6, 4),
                0,
                true,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val colonists: List<Colonist> =
            listOf(
                Colonist(
                    1,
                    "Alba",
                    Cell(7, 2),
                    ColonySnapshot.Role.HAUL,
                    Resource.WOOD,
                    2,
                    delivery,
                    0,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                    emptyMap(),
                    0,
                    ColonySnapshot.FATIGUE_REST_THRESHOLD - 1,
                ),
                Colonist(2, "Bruno", Cell(8, 2), ColonySnapshot.Role.FREE, 0, Job.IDLE),
            )
        val colony =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                emptyMap(),
                mapOf(stockpile to Stockpile.WOOD),
                listOf(cabin),
                colonists,
            )
        val map = MapSnapshot(16, 12, List(16 * 12) { Terrain.GRASS })
        val continuous =
            restore(
                WorldSnapshot(
                    "Descanso",
                    0,
                    4,
                    42,
                    42,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )

        continuous.advanceTicks(1)
        val traveling: Colonist = continuous.colony().snapshot().colonists.first()
        assertEquals(ColonySnapshot.Action.REST, traveling.job.action)
        assertNotEquals(traveling.job.destination, traveling.position)
        assertEquals(delivery, traveling.pausedJob)
        val travelingSave = directory!!.resolve("camino-a-la-cama.mv.db")
        saves.save(travelingSave, continuous.snapshot())
        val fromTravel = restore(saves.load(travelingSave))
        assertEquals(continuous.snapshot(), fromTravel.snapshot())

        continuous.advanceTicks(3)
        val sleeping: Colonist = continuous.colony().snapshot().colonists.first()
        assertEquals(traveling.job, sleeping.job)
        assertEquals(sleeping.job.destination, sleeping.position)
        assertEquals(traveling.fatigue + 2 - ColonySnapshot.REST_RECOVERY, sleeping.fatigue)
        val sleepingSave = directory!!.resolve("durmiendo.mv.db")
        saves.save(sleepingSave, continuous.snapshot())
        val fromSleep = restore(saves.load(sleepingSave))
        assertEquals(continuous.snapshot(), fromSleep.snapshot())

        continuous.advanceTicks(60)
        for (restored in listOf(fromTravel, fromSleep)) {
            restored.advanceTicks(continuous.snapshot().tick - restored.snapshot().tick)
            assertEquals(continuous.snapshot(), restored.snapshot())
            assertEquals(2, restored.colony().snapshot().unitsAt(stockpile, Resource.WOOD))
        }
    }

    @Test
    fun buildsAnEnclosedRoomAndPersistsABedOwnerAndTheirRestReservation() {
        val world = newColony("Primer cuarto", 42)
        val colony = world.colony()
        val room = RoomPlan(Cell(32, 33), Cell(28, 30))
        val door = Cell(30, 30)
        val foot = Cell(29, 31)
        assertTrue(colony.previewRoom(room, null).valid())
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { colony.placeRoom(room, room.min) },
        )
        assertTrue(colony.snapshot().buildings.isEmpty())

        val doorId = colony.placeRoom(room, door)
        val bedId = colony.place(BuildingType.BED, foot, 0)
        assertFalse(colony.preview(BuildingType.BED, foot, 0).valid())
        assertEquals(BuildingType.DOOR, building(colony, doorId).type)
        assertEquals(0, colony.roomSize(foot))
        assertTrue(colony.walkable(room.min))
        until(world) {
            building(colony, bedId).complete &&
                colony.snapshot().buildings.all(Building::complete)
        }

        assertEquals(6, colony.roomSize(foot))
        assertEquals(0, colony.roomSize(door.plus(0, -1)))
        assertTrue(colony.setDoorOpen(doorId, true))
        assertTrue(colony.walkable(door))
        assertFalse(colony.walkable(room.min))
        assertFalse(colony.walkable(foot))
        assertTrue(colony.assignBedOwner(bedId, 2))
        until(world) {
            colony.snapshot().colonists.last().job.buildingId == bedId &&
                colony.snapshot().colonists.last().job.action == ColonySnapshot.Action.REST
        }
        val owner: Colonist = colony.snapshot().colonists.last()
        assertNotEquals(ColonySnapshot.Action.REST, colony.snapshot().colonists.first().job.action)
        assertEquals(foot, owner.job.destination)

        val file = directory!!.resolve("cuarto.mv.db")
        saves.save(file, world.snapshot())
        val resumed = restore(saves.load(file))
        assertEquals(world.snapshot(), resumed.snapshot())
        assertEquals(2, building(resumed.colony(), bedId).ownerId)
        val ticks: Int =
            until(resumed) { resumed.colony().snapshot().colonists.last().fatigue == 0 }
        world.advanceTicks(ticks.toLong())
        assertEquals(world.snapshot(), resumed.snapshot())
        assertTrue(resumed.colony().assignBedOwner(bedId, 0))
        until(resumed) {
            resumed.colony().snapshot().colonists.first().job.action ==
                ColonySnapshot.Action.REST
        }
        assertEquals(bedId, resumed.colony().snapshot().colonists.first().job.buildingId)
        assertTrue(resumed.colony().assignBedOwner(bedId, 2))
        assertNotEquals(
            ColonySnapshot.Action.REST,
            resumed.colony().snapshot().colonists.first().job.action,
        )
    }

    @Test
    fun savingDuringFoodTransportPreservesTheCargoTypeAndDestination() {
        val world = newColony("Raciones en tránsito", 42)
        val foodStockpile = Cell(38, 34)
        assertTrue(world.colony().addStockpile(foodStockpile, Stockpile.FOOD))
        until(world) {
            world
                .colony()
                .snapshot()
                .colonists
                .any { person -> person.cargoType == Resource.FOOD }
        }
        val file = directory!!.resolve("raciones.mv.db")

        saves.save(file, world.snapshot())
        val restored = restore(saves.load(file))

        assertEquals(world.snapshot(), restored.snapshot())
        restored.advanceTicks(30)
        assertEquals(2, restored.snapshot().colony!!.unitsAt(foodStockpile, Resource.FOOD))
        assertEquals(0, remainingWood(restored.snapshot().colony!!))
    }

    companion object {
        private fun remainingWood(state: ColonySnapshot): Int {
            return (state.piles.values
                .filter { pile -> pile.resource == Resource.WOOD }
                .sumOf(ItemStack::units) +
                state.colonists
                    .filter { p -> p.cargoType == Resource.WOOD }
                    .sumOf(Colonist::cargo) +
                state.buildings.sumOf(Building::delivered))
        }

        private fun building(colony: Colony, id: Long): Building {
            return colony
                .snapshot()
                .buildings
                .first { b -> b.id == id }
        }

        private fun until(world: WorldState, condition: () -> Boolean): Int {
            for (ticks in 0..3999) {
                if (condition()) return ticks
                world.advanceTicks(1)
            }
            fail<Any>("La tarea quedó bloqueada: " + world.colony().snapshot().colonists)
            return 0
        }
    }
}
