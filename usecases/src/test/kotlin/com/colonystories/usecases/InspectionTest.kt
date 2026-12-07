package com.colonystories.usecases

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeRelations
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.inspection.Inspection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class InspectionTest {
    @Test
    fun givenAColonistGoingToBed_whenInspectedBeforeAndAfterArrival_thenDescribesTheCurrentStep() {
        val cabin = Building(2, BuildingType.CABIN, Cell(3, 3), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val bed = cabin.layout().inside.first()
        val resting = Job(Action.REST, cabin.id, null, bed, 0)
        val colonist = Colonist(1, "Alba", Cell(1, 2), Role.FREE, 0, resting)
            .withFatigue(ColonySnapshot.FATIGUE_REST_THRESHOLD)
        val world = activityWorld(colonist, buildings = listOf(cabin))
        val operations = UseCases().also(Inspection::register)
        val travel = operations.execute(Inspection.ACTIVITY, Inspection.ActivityRequest(world, colonist))
        assertEquals("Yendo a dormir", travel.description)

        repeat(12) {
            if (!world.colony().snapshot().colonists.single().inBed()) world.advanceTicks(1)
        }
        val asleep = world.colony().snapshot().colonists.single()
        assertTrue(asleep.inBed())
        val sleeping = operations.execute(Inspection.ACTIVITY, Inspection.ActivityRequest(world, asleep))
        assertEquals("Durmiendo", sleeping.description)
        assertEquals("", sleeping.reason)
    }

    @Test
    fun givenAColonistHarvestingByPreference_whenInspected_thenExplainsTheCropAndChoice() {
        val crop = Cell(4, 4)
        val job = Job(Action.HARVEST, 0, null, crop, 0, reason = JobReason.PREFERRED_WORK)
        val colonist = Colonist(1, "Alba", Cell(1, 2), Role.GATHER, 0, job)
        val world = activityWorld(colonist, plots = mapOf(crop to FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6)))
        val operations = UseCases().also(Inspection::register)

        val report = operations.execute(Inspection.ACTIVITY, Inspection.ActivityRequest(world, colonist))

        assertEquals("Cosechando lechuga", report.description)
        assertEquals("Prefirió cosechar porque le atraía más", report.reason)
    }

    @Test
    fun givenAColonistLookingForFood_whenInspectedBeforeHarvest_thenExplainsTheShortage() {
        val bush = Cell(4, 4)
        val job = Job(Action.HARVEST, 0, null, bush, 0, reason = JobReason.FOOD_SHORTAGE)
        val colonist = Colonist(1, "Alba", Cell(1, 2), Role.GATHER, 0, job)
        val world = activityWorld(colonist, bushes = mapOf(bush to Bush(marked = false, units = 4)))
        val operations = UseCases().also(Inspection::register)

        val report = operations.execute(Inspection.ACTIVITY, Inspection.ActivityRequest(world, colonist))

        assertEquals("Buscando comida", report.description)
        assertEquals("Busca comida porque se agotaron las raciones accesibles", report.reason)
    }

    @Test
    fun damageReportRanksWearAndIncludesThePostUnderAttack() {
        val floor = Building(1, BuildingType.STONE_FLOOR, Cell(1, 1), 0, true, 0, 0, 4_000)
        val wall = Building(2, BuildingType.WALL, Cell(2, 2), 0, true, 0, 0, 1_000)
        val post = Building(3, BuildingType.TRADE_POST, Cell(3, 3), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val plan = Building(4, BuildingType.DOOR, Cell(3, 2), 0, false, 0, 0, ColonySnapshot.FULL_CONDITION)
        val raid = TradeConflict.Raid(
            post.id, 1, enteredAt = 121, endsAt = 361,
            soldiers = listOf(TradeConflict.Soldier(5, Cell(4, 3), nextStrikeAt = 122)),
        )
        val colony = ColonySnapshot(
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), listOf(floor, wall, post, plan), emptyList(),
            dismantling = mapOf(wall.id to 0),
            tradeRelations = TradeRelations(conflict = TradeConflict(raid = raid)),
        )
        val trails = mapOf(Cell(0, 0) to GroundWear(18, 0), Cell(1, 0) to GroundWear(24, 0), Cell(2, 0) to GroundWear(8, 0))
        val map = MapSnapshot(6, 6, List(36) { Terrain.GRASS }, trails)
        val snapshot = WorldSnapshot("Estado", 121, 6, 42, 42, 1, map, emptyList(), colony)

        val report = UseCases().also(Inspection::register).execute(Inspection.DAMAGE, snapshot)

        assertEquals(3, report.completed)
        assertEquals(2, report.damaged)
        assertEquals(1, report.needsRepair)
        assertEquals(1, report.trailCellsToMaintain)
        assertEquals(
            listOf(
                Inspection.DamageEntry(wall, underAttack = false, dismantling = true),
                Inspection.DamageEntry(floor, underAttack = false, dismantling = false),
                Inspection.DamageEntry(post, underAttack = true, dismantling = false),
            ),
            report.entries,
        )
    }

    @Test
    fun technicalFoodDetailsBelongToThePersonWhoMadeTheDisplayedChoice() {
        val giverTrace = MindState.Trace(9, "Hambre", "", "", "Ceder 2", "Cedió la ración.")
        val receiverTrace = MindState.Trace(4, "Hambre", "", "", "Ceder −1", "Se reservó la ración.")
        val giver = colonist(1, "Alba", giverTrace, otherId = 2, decisionTick = 9)
        val receiver = colonist(2, "Bruno", receiverTrace, otherId = 1, decisionTick = 4)
        val useCases = UseCases().also(Inspection::register)
        val colony = ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(giver, receiver))
        val report = checkNotNull(useCases.execute(Inspection.LAST_RATION, Inspection.LastRationRequest(colony, receiver)))

        assertEquals("Alba le dejó la última porción a Bruno", report.summary)
        assertEquals(9L, report.tick)
        assertEquals(giverTrace, report.trace)

        val giverWithNewerTrace = giver.withMind(
            MindState.EMPTY.withTrace(MindState.Decision.RATION, giverTrace.copy(tick = 10)),
        )
        val laterColony = ColonySnapshot(
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(giverWithNewerTrace, receiver),
        )
        val laterReport = checkNotNull(
            useCases.execute(Inspection.LAST_RATION, Inspection.LastRationRequest(laterColony, receiver)),
        )
        assertEquals(report.summary, laterReport.summary)
        assertNull(laterReport.trace)
    }

    private fun activityWorld(
        person: Colonist,
        buildings: List<Building> = emptyList(),
        plots: Map<Cell, FoodPlot> = emptyMap(),
        bushes: Map<Cell, Bush> = emptyMap(),
    ): WorldState {
        val colony = ColonySnapshot(
            emptyMap(), bushes, emptyMap(), emptyMap(), buildings, listOf(person), foodPlots = plots,
        )
        return WorldState.restore(
            WorldSnapshot(
                "Inspección", 0, 3, 42, 42, 1, MapSnapshot(10, 8, List(80) { Terrain.GRASS }), emptyList(), colony,
            ),
        )
    }

    private fun colonist(id: Long, name: String, trace: MindState.Trace, otherId: Long, decisionTick: Long): Colonist {
        val portion = Cell(2, 2)
        val decision = RationDecision(
            decisionTick, otherId, portion, RationDecision.Status.SHARED,
            predisposition = 2, generosity = 2, sharingBonus = 0, reciprocityBonus = 0,
            otherHungrier = false, hungerPenalty = 0, urgent = false,
        )
        return Colonist(id, name, Cell(id.toInt(), 1), Role.FREE, 0, Job.IDLE)
            .withScarcity(ScarcityMemory.EMPTY.withDecision(decision))
            .withMind(MindState.EMPTY.withTrace(MindState.Decision.RATION, trace))
    }
}
