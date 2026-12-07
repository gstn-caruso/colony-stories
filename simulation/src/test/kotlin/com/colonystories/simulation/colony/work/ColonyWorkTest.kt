package com.colonystories.simulation.colony.work

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.newColony
import com.colonystories.simulation.world.WorldState.Companion.restore
import java.util.TreeMap
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

internal class ColonyWorkTest {
    @Test
    fun twoFreeColonistsFellMarkedTreesBuildTheCabinAndStoreTheSurplus() {
        val world = newColony("Trabajo compartido", 42)
        val colony = world.colony()
        val initialTrees: Int = colony.snapshot().trees.size
        colony.markTree(Cell(26, 32), true)
        colony.markTree(Cell(26, 34), true)
        val stockpile = Cell(31, 29)
        assertTrue(colony.addStockpile(stockpile))
        colony.place(BuildingType.CABIN, Cell(28, 33), 0)

        world.advanceTicks(1)
        val workers = colony.snapshot().colonists
        assertTrue(workers.all { p -> p.job.action == ColonySnapshot.Action.CHOP })
        assertNotEquals(workers.first().job.source, workers.last().job.source)

        world.advanceTicks(250)
        val settled = colony.snapshot()
        assertTrue(settled.buildings.first().complete)
        assertEquals(initialTrees - 2, settled.trees.size)
        assertEquals(
            2 * Economy.TREE_WOOD - BuildingType.CABIN.wood,
            settled.unitsAt(stockpile, Resource.WOOD),
        )
        assertEquals(
            1,
            settled.piles.values.count { pile -> pile.resource == Resource.WOOD },
        )
        assertTrue(settled.colonists.all { p -> p.role == ColonySnapshot.Role.FREE })
    }

    @Test
    fun theSpecialistClaimsWorkFirstAndTheFreeColonistCoversTheOtherJob() {
        val looseWood = Cell(3, 4)
        val tree = Cell(4, 3)
        for (specialist in listOf(ColonySnapshot.Role.HAUL, ColonySnapshot.Role.LUMBER)) {
            val settlers: List<Colonist> =
                listOf(person(1, ColonySnapshot.Role.FREE), person(2, specialist))
            val world: WorldState =
                Companion.flat(
                    mutableListOf<Building>(),
                    mapOf(looseWood to Economy.TREE_WOOD),
                    settlers,
                    mapOf(tree to Tree(true, 0)),
                )
            world.advanceTicks(1)
            val workers = world.colony().snapshot().colonists
            assertEquals(
                if (specialist == ColonySnapshot.Role.HAUL) ColonySnapshot.Action.PICK_UP
                else ColonySnapshot.Action.CHOP,
                workers.last().job.action,
            )
            assertEquals(
                if (specialist == ColonySnapshot.Role.HAUL) ColonySnapshot.Action.CHOP
                else ColonySnapshot.Action.PICK_UP,
                workers.first().job.action,
            )
        }
    }

    @Test
    fun residentsChooseVacanciesByPreferenceAndKeepTheirOccupiedPosts() {
        val world = newColony("Puestos", 42)
        val colony = world.colony()
        val settlers = colony.snapshot().colonists
        val alba = settlers.first().professionInterests(42)
        val bruno = settlers.last().professionInterests(42)
        assertFalse(alba.containsValue(ProfessionInterest.PASSIONATE))
        assertNotEquals(alba, bruno)
        val preferred =
            ColonySnapshot.Role.PROFESSIONS
                .first { role: ColonySnapshot.Role ->
                    alba.getValue(role).compareTo(bruno.getValue(role)) > 0
                }
        val other =
            ColonySnapshot.Role.PROFESSIONS
                .first { role: ColonySnapshot.Role -> role != preferred }

        assertTrue(colony.setProfessionSlots(preferred, 1))
        assertEquals(preferred, colony.snapshot().colonists.first().role)
        assertTrue(colony.setProfessionSlots(other, 2))
        val staffed = colony.snapshot()
        assertEquals(2, staffed.slots(other))
        assertEquals(1, staffed.occupiedSlots(other))
        assertEquals(preferred, staffed.colonists.first().role)

        assertTrue(colony.setProfessionSlots(preferred, 0))
        assertEquals(2, colony.snapshot().occupiedSlots(other))
        assertTrue(colony.setProfessionSlots(other, 0))
        assertTrue(
            colony
                .snapshot()
                .colonists
                .all { person -> person.role == ColonySnapshot.Role.FREE }
        )
    }

    @Test
    fun fellingAndConstructionAwardExperienceForWorkEvenWhenAQuotaClosesInFlight() {
        val tree = Cell(4, 3)
        val site =
            Building(
                3,
                BuildingType.CABIN,
                Cell(8, 5),
                0,
                false,
                BuildingType.CABIN.wood,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val world: WorldState =
            Companion.flat(
                listOf(site),
                emptyMap(),
                listOf(person(1, ColonySnapshot.Role.FREE), person(2, ColonySnapshot.Role.FREE)),
                mapOf(tree to Tree(true, 0)),
            )
        val colony = world.colony()
        assertTrue(colony.setProfessionSlots(ColonySnapshot.Role.LUMBER, 1))
        assertTrue(colony.setProfessionSlots(ColonySnapshot.Role.BUILD, 1))
        world.advanceTicks(1)
        val lumberjack: Colonist =
            colony
                .snapshot()
                .colonists
                .first { person -> person.role == ColonySnapshot.Role.LUMBER }
        assertEquals(ColonySnapshot.Action.CHOP, lumberjack.job.action)
        assertEquals(0, lumberjack.experienceIn(ColonySnapshot.Role.LUMBER))
        assertTrue(
            colony
                .snapshot()
                .colonists
                .any { person ->
                    person.role == ColonySnapshot.Role.BUILD &&
                        person.job.action == ColonySnapshot.Action.WORK
                }
        )

        assertTrue(colony.setProfessionSlots(ColonySnapshot.Role.LUMBER, 0))
        val released: Colonist =
            colony
                .snapshot()
                .colonists
                .first { person -> person.id == lumberjack.id }
        assertEquals(ColonySnapshot.Role.FREE, released.role)
        assertEquals(lumberjack.job, released.job)
        world.advanceTicks(100)

        val after = colony.snapshot()
        assertTrue(after.buildings.first().complete)
        assertEquals(
            Economy.TREE_WOOD,
            after.colonists
                .sumOf { person -> person.experienceIn(ColonySnapshot.Role.LUMBER) },
        )
        assertEquals(
            site.workNeeded(),
            after.colonists
                .sumOf { person -> person.experienceIn(ColonySnapshot.Role.BUILD) },
        )
    }

    @Test
    fun unmarkingAnActiveFellingJobKeepsTheTreeAndItsProgress() {
        val treeCell = Cell(4, 3)
        val stand = Cell(4, 2)
        val progress = Economy.CHOP_TICKS - 1
        val worker =
            Colonist(
                1,
                "Colono 1",
                stand,
                ColonySnapshot.Role.GATHER,
                0,
                Job(ColonySnapshot.Action.CHOP, 0, treeCell, stand, 0),
            )
        val world: WorldState =
            Companion.flat(
                mutableListOf<Building>(),
                emptyMap(),
                listOf(worker, person(2, ColonySnapshot.Role.HAUL)),
                mapOf(treeCell to Tree(true, progress)),
            )
        val colony = world.colony()

        assertTrue(colony.markTree(treeCell, false))
        assertFalse(colony.markTree(treeCell, false))
        world.advanceTicks(Economy.CHOP_TICKS.toLong())
        val after = colony.snapshot()
        assertEquals(Tree(false, progress), after.trees.get(treeCell))
        assertTrue(after.piles.isEmpty())
        assertEquals(ColonySnapshot.Action.IDLE, after.colonists.first().job.action)
    }

    @Test
    fun cancellingConstructionStopsAutomaticFellingAndKeepsTheTreesProgress() {
        val tree = Cell(1, 2)
        val world: WorldState =
            Companion.flat(
                mutableListOf<Building>(),
                emptyMap(),
                listOf(person(1, ColonySnapshot.Role.GATHER), person(2, ColonySnapshot.Role.FREE)),
                mapOf(tree to Tree(false, 0)),
            )
        val colony = world.colony()
        val plan = colony.place(BuildingType.CABIN, Cell(4, 7), 0)
        world.advanceTicks(1)
        assertEquals(plan, colony.snapshot().colonists.first().job.buildingId)
        assertEquals(Tree(false, 1), colony.snapshot().trees.get(tree))

        assertTrue(colony.cancel(plan))
        world.advanceTicks(Economy.CHOP_TICKS.toLong())
        assertEquals(Tree(false, 1), colony.snapshot().trees.get(tree))
        assertTrue(colony.snapshot().piles.isEmpty())
    }

    @Test
    fun woodInStorageAndInTransitSuppliesConstructionWithoutFelling() {
        val tree = Cell(1, 2)
        val carrier: Colonist =
            person(2, ColonySnapshot.Role.FREE).carry(Resource.WOOD, 3, Job.IDLE)
        val world: WorldState =
            Companion.flat(
                mutableListOf<Building>(),
                mapOf(OUTDOOR to 5),
                listOf(person(1, ColonySnapshot.Role.GATHER), carrier),
                mapOf(tree to Tree(false, 0)),
            )
        val colony = world.colony()
        colony.place(BuildingType.CABIN, Cell(4, 7), 0)
        world.advanceTicks(120)
        assertTrue(colony.snapshot().buildings.first().complete)
        assertEquals(Tree(false, 0), colony.snapshot().trees.get(tree))
    }

    @Test
    fun aWorkerStepsOffTheWallBeforeTheBuilderFinishesIt() {
        val origin = Cell(5, 5)
        val plan =
            Building(
                3,
                BuildingType.CABIN,
                origin,
                0,
                false,
                BuildingType.CABIN.wood,
                BuildingType.CABIN.work - 1,
                ColonySnapshot.FULL_CONDITION,
            )
        val stand = plan.layout().inside.first()
        val tree = origin.plus(-1, 0)
        val builder =
            Colonist(
                1,
                "Alba",
                stand,
                ColonySnapshot.Role.FREE,
                0,
                Job(ColonySnapshot.Action.WORK, plan.id, null, stand, 0),
            )
        val gatherer =
            Colonist(
                2,
                "Bruno",
                origin,
                ColonySnapshot.Role.GATHER,
                0,
                Job(ColonySnapshot.Action.CHOP, 0, tree, origin, 0),
            )
        val world: WorldState =
            Companion.flat(
                listOf(plan),
                emptyMap(),
                listOf(builder, gatherer),
                mapOf(tree to Tree(true, 0)),
            )

        world.advanceTicks(1)
        var after = world.colony().snapshot()
        assertFalse(after.buildings.first().complete)
        assertEquals(ColonySnapshot.Action.MOVE, after.colonists.last().job.action)
        world.advanceTicks(4)
        after = world.colony().snapshot()
        assertTrue(after.buildings.first().complete)
        assertFalse(plan.layout().walls.contains(after.colonists.last().position))
    }

    @Test
    fun aBuilderCrossesTheDepotDoorToFinishConstruction() {
        val plan = Building(
            3, BuildingType.DEPOT, DEPOT, 0, false,
            BuildingType.DEPOT.wood, BuildingType.DEPOT.work - 1, ColonySnapshot.FULL_CONDITION,
        )
        val layout = plan.layout()
        val door = checkNotNull(layout.door)
        val stand = door.plus(0, 1)
        val job = Job(Action.WORK, plan.id, null, stand, 0)
        val builder = person(1, Role.BUILD).move(checkNotNull(layout.approach)).assign(job)
        val world = flat(listOf(plan), emptyMap(), listOf(builder, person(2, Role.HAUL)))
        val colony = world.colony()

        world.advanceTicks(1)
        assertEquals(door, colony.snapshot().colonists.first().position)
        assertFalse(colony.snapshot().buildings.single().complete)

        world.advanceTicks(1)
        val inside = colony.snapshot().colonists.first()
        assertEquals(stand, inside.position)
        assertEquals(job, inside.job)

        world.advanceTicks(1)
        assertTrue(colony.snapshot().buildings.single().complete)
    }

    @Test
    fun priorityChangesAffectTheNextClaimAndAnIncompatibleFilterReleasesBothEnds() {
        val source = Cell(5, 3)
        val preferred = Cell(7, 4)
        val world = flat(emptyList(), mapOf(source to 4),
            listOf(person(1, ColonySnapshot.Role.HAUL), person(2, ColonySnapshot.Role.GATHER)))
        val colony = world.colony()
        assertTrue(colony.addStockpile(OUTDOOR, Stockpile.WOOD, StockPriority.LOW))
        assertTrue(colony.addStockpile(preferred, Stockpile.WOOD, StockPriority.HIGH))
        val pileId = colony.snapshot().piles.getValue(source).id

        world.advanceTicks(1)
        val worker = colony.snapshot().colonists.single { it.job.action == Action.PICK_UP }
        assertEquals(preferred, worker.job.destination)

        assertTrue(colony.addStockpile(OUTDOOR, Stockpile.WOOD, StockPriority.HIGH))
        assertTrue(colony.addStockpile(preferred, Stockpile.WOOD, StockPriority.LOW))
        assertEquals(worker.job, colony.snapshot().colonists.single { it.id == worker.id }.job)

        assertTrue(colony.addStockpile(preferred, Stockpile.FOOD, StockPriority.LOW))
        assertTrue(colony.snapshot().colonists.all { it.job == Job.IDLE })
        world.advanceTicks(30)
        assertEquals(ItemStack(Resource.WOOD, 4, id = pileId), colony.snapshot().piles[OUTDOOR])
    }

    @Test
    fun removingAStockpileReleasesIncomingJobsAndPreservesWood() {
        val source = Cell(4, 1)
        val picker: Colonist =
            person(1, ColonySnapshot.Role.HAUL)
                .assign(Job(ColonySnapshot.Action.PICK_UP, 0, source, OUTDOOR, 4))
        val carrier: Colonist =
            person(2, ColonySnapshot.Role.HAUL)
                .carry(
                    Resource.WOOD,
                    3,
                    Job(ColonySnapshot.Action.DELIVER, 0, null, OUTDOOR, 3),
                )
        val piles: Map<Cell, Int> = mapOf(source to 4, OUTDOOR to 2)
        val world = flat(mutableListOf<Building>(), piles, listOf(picker, carrier))
        val colony = world.colony()

        val originalPiles = colony.snapshot().piles
        assertTrue(colony.removeStockpile(OUTDOOR))
        assertFalse(colony.removeStockpile(OUTDOOR))
        val after = colony.snapshot()
        assertTrue(after.stockpiles.isEmpty())
        assertEquals(originalPiles, after.piles)
        assertEquals(3, after.colonists.last().cargo)
        assertTrue(
            after.colonists.all { p -> p.job.action == ColonySnapshot.Action.IDLE }
        )

        val newStockpile = Cell(5, 4)
        assertTrue(colony.addStockpile(newStockpile))
        world.advanceTicks(60)
        assertEquals(
            9,
            colony.snapshot().unitsAt(newStockpile, Resource.WOOD),
        )
    }

    @Test
    fun aRotatedDepotReceivesOutdoorWoodThroughItsDoorAndSuppliesTheNextPlan() {
        val depot =
            Building(3, BuildingType.DEPOT, DEPOT, 1, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val settlers: List<Colonist> =
            listOf(person(1, ColonySnapshot.Role.HAUL), person(2, ColonySnapshot.Role.GATHER))
        val world = flat(listOf(depot), mapOf(OUTDOOR to 12), settlers)
        val colony = world.colony()
        val layout = depot.layout()
        var enteredWithWood = false
        for (i in 0..149) {
            world.advanceTicks(1)
            val carrier: Colonist = colony.snapshot().colonists.first()
            assertFalse(layout.walls.contains(carrier.position))
            if (carrier.cargo > 0 && carrier.position.equals(layout.door)) enteredWithWood = true
        }
        assertTrue(enteredWithWood)
        assertEquals(
            12,
            layout.inside
                .sumOf { c: Cell -> colony.snapshot().unitsAt(c, Resource.WOOD) },
        )
        assertFalse(colony.snapshot().piles.containsKey(OUTDOOR))

        colony.place(BuildingType.CABIN, Cell(4, 2), 2)
        world.advanceTicks(150)
        assertTrue(colony.snapshot().buildings.last().complete)
        assertEquals(
            4,
            colony.snapshot().piles.values.sumOf(ItemStack::units),
        )
    }

    @Test
    fun sharedPickupReservesOnlyAvailableUnitsAndRoleChangeReleasesTheUncollectedShare() {
        val settlers: List<Colonist> =
            listOf(person(1, ColonySnapshot.Role.FREE), person(2, ColonySnapshot.Role.FREE))
        val world = flat(mutableListOf<Building>(), mapOf(OUTDOOR to 5), settlers)
        val colony = world.colony()
        val siteId = colony.place(BuildingType.CABIN, Cell(4, 7), 0)
        world.advanceTicks(1)
        val working = colony.snapshot().colonists
        assertTrue(
            working
                .all { p ->
                    p.job.action == ColonySnapshot.Action.PICK_UP && p.job.source == OUTDOOR
                }
        )
        assertEquals(5, working.sumOf { p -> p.job.units })
        colony.assign(1, ColonySnapshot.Role.GATHER)
        world.advanceTicks(100)
        val site: Building = colony.snapshot().buildings.first()
        assertEquals(siteId, site.id)
        assertEquals(5, site.delivered)
        assertTrue(colony.snapshot().piles.isEmpty())
        assertTrue(colony.cancel(siteId))
        assertEquals(
            ItemStack(Resource.WOOD, 5, id = site.materialId),
            colony.snapshot().piles[requireNotNull(site.layout().door)],
        )
    }

    @Test
    fun repairsWithAvailableMaterialsTakePriorityAndUnfundedRepairsAllowConstruction() {
        val firstPlan =
            Building(
                3,
                BuildingType.CABIN,
                Cell(3, 7),
                0,
                false,
                8,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val damaged = Building(4, BuildingType.DEPOT, DEPOT, 2, true, 0, 0, 7400)
        val settlers: List<Colonist> =
            listOf(person(1, ColonySnapshot.Role.HAUL), person(2, ColonySnapshot.Role.BUILD))
        val funded = flat(listOf(firstPlan, damaged), mapOf(OUTDOOR to 2), settlers)
        funded.advanceTicks(1)
        assertEquals(
            damaged.id,
            funded.colony().snapshot().colonists.first().job.buildingId,
        )
        val unfunded = flat(listOf(firstPlan, damaged), emptyMap(), settlers)
        unfunded.advanceTicks(1)
        assertEquals(
            firstPlan.id,
            unfunded.colony().snapshot().colonists.first().job.buildingId,
        )
    }

    @ParameterizedTest
    @EnumSource(value = BuildingType::class, names = ["REPAIR_WORKSHOP", "SCHOOL"])
    fun onlyWillingAdultsTakePostsAndEachWorkplaceEnforcesItsOwnLimit(type: BuildingType) {
        val site = Building(30, type, Cell(7, 6), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val role = checkNotNull(site.workplaceRole)
        val candidates = (1L..24L).map { person(it, Role.FREE).move(Cell(it.toInt() % 16 + 1, 2)) }
        val unwilling = candidates.first { it.professionInterests(42).getValue(role) == ProfessionInterest.DISLIKES }
        val volunteers = candidates.filter { it.professionInterests(42).getValue(role) != ProfessionInterest.DISLIKES }.take(2)
        val otherSite = site.copy(id = 31, origin = Cell(12, 6))
        val world = flat(listOf(site, otherSite), emptyMap(), listOf(unwilling) + volunteers)
        val colony = world.colony()

        assertFalse(colony.setProfessionSlots(role, 3))
        assertFalse(colony.assign(unwilling.id, role))
        assertTrue(colony.setWorkplaceSlots(site.id, 1))
        assertEquals(1, colony.snapshot().occupiedSlots(role))
        assertTrue(colony.setWorkplaceSlots(site.id, 3))
        assertEquals(2, colony.snapshot().occupiedSlots(role))
        assertEquals(3, colony.snapshot().slots(role))
        assertEquals(Role.FREE, colony.snapshot().colonists.first { it.id == unwilling.id }.role)
        assertTrue(colony.setWorkplaceSlots(site.id, 1))
        assertEquals(1, colony.snapshot().occupiedSlots(role))
        assertTrue(colony.setWorkplaceSlots(otherSite.id, 1))
        assertEquals(setOf(site.id, otherSite.id), colony.snapshot().colonists
            .filter { it.role == role }.map(Colonist::workplaceId).toSet())
        assertTrue(colony.designateDismantling(site.id))
        assertEquals(1, colony.snapshot().occupiedSlots(role))
        assertEquals(1, colony.snapshot().slots(role))
        assertTrue(colony.cancelDismantling(site.id))
        assertEquals(2, colony.snapshot().occupiedSlots(role))
    }

    @Test
    fun aRepairerUsesTheExistingMaterialsAndMaintainsOnlyEstablishedPaths() {
        val workshop = Building(3, BuildingType.REPAIR_WORKSHOP, Cell(7, 6), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val post = Building(4, BuildingType.TRADE_POST, Cell(8, 4), 0, true, 0, 0, 7_400)
        val path = Building(5, BuildingType.STONE_FLOOR, Cell(5, 3), 0, true, 1, 0, 7_400)
        val trail = Cell(4, 1)
        val footprints = Cell(4, 2)
        val world = flat(
            listOf(workshop, post, path),
            mapOf(OUTDOOR to ColonySnapshot.REPAIR_WOOD),
            listOf(person(1, Role.FREE), person(2, Role.FREE)),
            trails = mapOf(trail to GroundWear(16, 0), footprints to GroundWear(8, 0)),
        )
        val colony = world.colony()
        world.advanceTicks(5)
        assertTrue(colony.buildingAt(post.origin)!!.needsRepair())
        assertEquals(16, world.snapshot().map.groundWear.getValue(trail).wear)

        assertTrue(colony.setWorkplaceSlots(workshop.id, 1))
        world.advanceTicks(60)

        assertFalse(colony.buildingAt(post.origin)!!.needsRepair())
        assertFalse(colony.floorAt(path.origin)!!.needsRepair())
        assertEquals(0, colony.floorAt(path.origin)!!.delivered)
        assertEquals(24, world.snapshot().map.groundWear.getValue(trail).wear)
        assertEquals(8, world.snapshot().map.groundWear.getValue(footprints).wear)
        assertTrue(colony.snapshot().colonists.single { it.role == Role.REPAIR }.experienceIn(Role.REPAIR) > 0)
    }

    @Test
    fun dailyWearCreatesARepairJobEvenWhenTheBuildingIsUnused() {
        val workshop = Building(3, BuildingType.REPAIR_WORKSHOP, Cell(7, 6), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val wall = Building(4, BuildingType.WALL, Cell(7, 3), 0, true, 0, 0, 7_500)
        val world = flat(listOf(workshop, wall), mapOf(OUTDOOR to 2), listOf(person(1, Role.FREE), person(2, Role.FREE)))
        val colony = world.colony()
        assertTrue(colony.setWorkplaceSlots(workshop.id, 1))

        world.advanceTicks(79)
        assertEquals(7_500, colony.buildingAt(wall.origin)?.condition)
        world.advanceTicks(1)
        assertEquals(7_400, colony.buildingAt(wall.origin)?.condition)
        world.advanceTicks(55)
        assertEquals(ColonySnapshot.FULL_CONDITION, colony.buildingAt(wall.origin)?.condition)
        assertTrue(colony.snapshot().colonists.single { it.role == Role.REPAIR }.experienceIn(Role.REPAIR) > 0)
    }

    @Test
    fun previewIdentifiesTheWaterAtTheEntranceBeforeAnyPlanOrIdIsCommitted() {
        val world =
            flat(
                mutableListOf<Building>(),
                emptyMap(),
                listOf(person(1, ColonySnapshot.Role.FREE), person(2, ColonySnapshot.Role.FREE)),
            )
        val origin = Cell(6, 6)
        val approach = BuildingType.CABIN.layout(origin, 0).approach
        world.schedule(1, SetTerrain(approach!!.x, approach.y, Terrain.WATER))
        world.advanceTicks(1)
        val before = world.snapshot()
        val colony = world.colony()
        assertEquals(approach, colony.preview(BuildingType.CABIN, origin, 0).problem)
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { colony.place(BuildingType.CABIN, origin, 0) },
        )
        assertEquals(before, world.snapshot())
        assertTrue(colony.preview(BuildingType.CABIN, origin, 1).valid())
        assertEquals(approach, colony.preview(BuildingType.DEPOT, approach, 3).problem)
    }

    @Test
    fun aCabinCanBeBuiltAgainstAnotherCabinWithNoPassageAtTheSharedCorner() {
        val cabin = Building(3, BuildingType.CABIN, Cell(4, 0), 2, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val world = flat(
            listOf(cabin),
            mapOf(OUTDOOR to 8),
            listOf(person(1, Role.FREE), person(2, Role.FREE)),
        )
        val colony = world.colony()
        val neighbor = Cell(8, 0)

        val preview = colony.preview(BuildingType.CABIN, neighbor, 2)
        assertTrue(preview.valid(), preview.reason)
        val id = colony.place(BuildingType.CABIN, neighbor, 2)
        world.advanceTicks(150)
        assertTrue(colony.snapshot().buildings.single { it.id == id }.complete)

        val entrance = checkNotNull(cabin.layout().approach)
        assertEquals("Bloquea otra entrada", colony.preview(BuildingType.WALL, entrance, 0).reason)
        assertFalse(colony.preview(BuildingType.CABIN, neighbor, 2).valid())
    }

    @Test
    fun aWallCanCloseAnEmptyPocketWhenItsOtherSideIsReachable() {
        val world = flat(
            emptyList(),
            mapOf(OUTDOOR to 4),
            listOf(person(1, Role.FREE), person(2, Role.FREE)),
        )
        val colony = world.colony()
        for (cell in listOf(Cell(7, 4), Cell(6, 5), Cell(8, 5))) {
            colony.place(BuildingType.WALL, cell, 0)
        }
        world.advanceTicks(100)
        assertTrue(colony.snapshot().buildings.all(Building::complete))

        val closingWall = Cell(7, 6)
        val trace = colony.previewTrace(BuildingType.WALL, closingWall, closingWall)
        assertTrue(trace.placement.valid(), trace.placement.reason)
        colony.placeTrace(BuildingType.WALL, closingWall, closingWall)
        world.advanceTicks(100)
        assertTrue(colony.buildingAt(closingWall)?.complete == true)
    }

    @Test
    fun aNewWallCanCoverTheLastWorkStandOfAFinishedWall() {
        val wall = Building(3, BuildingType.WALL, Cell(7, 5), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val world = flat(
            listOf(wall),
            mapOf(OUTDOOR to 1),
            listOf(person(1, Role.FREE), person(2, Role.FREE)),
        )
        for (cell in listOf(Cell(7, 4), Cell(6, 5), Cell(8, 5))) {
            world.schedule(1, SetTerrain(cell.x, cell.y, Terrain.WATER))
        }
        world.advanceTicks(1)

        val colony = world.colony()
        val neighbor = Cell(7, 6)
        assertTrue(colony.designateDismantling(wall.id))
        assertFalse(colony.previewTrace(BuildingType.WALL, neighbor, neighbor).placement.valid())
        assertTrue(colony.cancelDismantling(wall.id))

        val trace = colony.previewTrace(BuildingType.WALL, neighbor, neighbor)
        assertTrue(trace.placement.valid(), trace.placement.reason)
        colony.placeTrace(BuildingType.WALL, neighbor, neighbor)
        world.advanceTicks(100)
        assertTrue(colony.buildingAt(neighbor)?.complete == true)
    }

    @Test
    fun aWalkableConstructionCanShareTheApproachOfACabinInEitherPlacementOrder() {
        val origin = Cell(6, 6)
        val approach = checkNotNull(BuildingType.CABIN.layout(origin, 0).approach)
        for (approachType in listOf(BuildingType.WOOD_FLOOR, BuildingType.TRADE_POST)) {
            val placements = listOf(BuildingType.CABIN to origin, approachType to approach)
            for (order in listOf(placements, placements.reversed())) {
                val world = flat(
                    emptyList(),
                    mapOf(OUTDOOR to 12),
                    listOf(person(1, Role.FREE), person(2, Role.FREE)),
                )
                val colony = world.colony()
                for ((type, cell) in order) {
                    val preview = colony.preview(type, cell, 0)
                    assertTrue(preview.valid(), "${type.label} en $cell: ${preview.reason}")
                    colony.place(type, cell, 0)
                }
                world.advanceTicks(200)
                assertTrue(colony.snapshot().buildings.all(Building::complete))
                assertTrue(colony.walkable(approach))
            }
        }
    }

    @Test
    fun facingCabinDoorsCannotSealTheOnlyWayOutsideEvenWhenEveryoneIsInside() {
        val cabin = Building(3, BuildingType.CABIN, Cell(4, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val settlers = cabin.layout().inside.mapIndexed { index, cell ->
            person(index + 1L, Role.FREE).move(cell)
        }
        val colony = flat(listOf(cabin), emptyMap(), settlers).colony()

        val preview = colony.preview(BuildingType.CABIN, Cell(3, 1), 2)
        assertFalse(preview.valid())
        assertEquals(cabin.layout().door, preview.problem)
    }

    companion object {
        private val OUTDOOR = Cell(2, 4)
        private val DEPOT = Cell(8, 6)

        private fun person(id: Long, role: ColonySnapshot.Role): Colonist {
            return Colonist(id, "Colono " + id, Cell(id.toInt(), 1), role, 0, Job.IDLE)
        }

        private fun flat(
            buildings: List<Building>,
            piles: Map<Cell, Int>,
            settlers: List<Colonist>,
            trees: Map<Cell, Tree> = emptyMap(),
            trails: Map<Cell, GroundWear> = emptyMap(),
        ): WorldState {
            val colony =
                ColonySnapshot(
                    trees,
                    emptyMap(),
                    woodPiles(piles),
                    mapOf(OUTDOOR to Stockpile.WOOD),
                    buildings,
                    settlers,
                )
            val terrain = MapSnapshot(18, 14, List(18 * 14) { Terrain.GRASS }, trails)
            return restore(
                WorldSnapshot(
                    "Prueba",
                    0,
                    maxOf(5, (buildings.map(Building::id) + settlers.map(Colonist::id)).max() + 1),
                    42,
                    42,
                    1,
                    terrain,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }

        private fun woodPiles(piles: Map<Cell, Int>): Map<Cell, ItemStack> {
            val typed: MutableMap<Cell, ItemStack> = TreeMap<Cell, ItemStack>()
            piles.forEach { (cell, units) -> typed.put(cell, ItemStack(Resource.WOOD, units)) }
            return typed
        }
    }
}
