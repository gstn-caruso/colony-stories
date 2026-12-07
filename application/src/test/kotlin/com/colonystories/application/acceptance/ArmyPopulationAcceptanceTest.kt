package com.colonystories.application.acceptance

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.colony.social.ChronicleEntry.Milestone
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonists.Colonists
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.economy.Trade
import com.colonystories.usecases.inspection.Inspection
import java.nio.file.Path
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class ArmyPopulationAcceptanceTest {
    @TempDir lateinit var directory: Path

    private val repository = H2SaveRepository()
    private val operations = UseCases().also(Trade::register).also(Colonists::register).also(Inspection::register).also(Blueprints::register)
    private val day = WorldCalendar.TICKS_PER_DAY.toLong()
    private val yard = Cell(11, 7)
    private val junco = Cell(17, 6)
    private val berries = Cell(9, 5)
    private val wood = Cell(11, 8)
    private val valleyPost = 6L
    private val juncoPost = 7L
    private val home = 8L

    @Test
    fun twoImmigrantsDefendAnOpenTradeRouteAsRetaliationEscalates() {
        val world = admitImmigrants()
        val recruits = state(world).population.residents.filterValues { it.arrivedOn != null }.keys.toList()
        val initialWood = stockWood(world)
        recruits.forEach { assertTrue(operations.execute(Colonists.ENLIST, Colonists.Resident(world, it))) }
        assertTrue(operations.execute(Colonists.SET_YARD, Colonists.TrainingYard(world, yard)))
        until(world) { state(world).army.recruits.values.all { it.practiceTicks >= 20 } }
        assertEquals(initialWood - 2 * Army.EQUIPMENT_WOOD, stockWood(world))
        val practice = state(world).army.recruits.getValue(recruits[0]).practiceTicks
        world.schedule(world.snapshot().tick + 1, SetTerrain(yard.x, yard.y, Terrain.WATER))
        world.advanceTicks(3)
        assertEquals(practice, state(world).army.recruits.getValue(recruits[0]).practiceTicks)
        assertEquals(Army.Duty.BLOCKED, operations.execute(Colonists.DUTIES, world)[recruits[0]])
        world.schedule(world.snapshot().tick + 1, SetTerrain(yard.x, yard.y, Terrain.GRASS))
        val trainingSave = reload(world, "instrucción interrumpida")
        until(world, trainingSave) { state(world).army.recruits.values.all { it.trained } }
        assertTrue(state(world).colonists.filter { it.id in recruits }.all { it.mind.army != null && it.role == Role.FREE })
        assertTrue(world.colony().assign(1, Role.HAUL))
        assertTrue(world.colony().assign(2, Role.BUILD))
        assertTrue(world.colony().markBush(berries, true))
        until(world) { (state(world).piles[berries]?.units ?: 0) > 0 ||
            state(world).colonists.any { it.experienceIn(Role.GATHER) > 0 } }

        arrive(world, dispatch(world, VALLE_DEL_SAUCE))
        arrive(world, dispatch(world))
        arrive(world, dispatch(world))
        assertEquals(TradeConflict.Tension.WARNING, conflict(world).tension)

        val thirdArrival = dispatch(world)
        val underway = reload(world, "en tránsito durante la movilización")
        until(world, underway) { checkNotNull(conflict(world).raid).soldiers.any { it.attacking } }
        assertFalse(checkNotNull(conflict(world).raid).blocked)
        advanceTo(world, thirdArrival - 32, underway)
        assertTrue(operations.execute(Colonists.ASSIGN_DEFENSE, Colonists.DefensePost(world, juncoPost)))
        assertTrue(operations.execute(Colonists.ASSIGN_DEFENSE, Colonists.DefensePost(underway, juncoPost)))
        advanceTo(world, thirdArrival, underway)
        until(world, underway, limit = 100) {
            assertNotNull(conflict(world).raid, "La incursión debe seguir activa hasta que se descargue la madera")
            checkNotNull(state(world).tradePact).received
        }
        val ongoingRaid = checkNotNull(conflict(world).raid)
        val pressure = reload(world, "nuevo despacho durante la misma incursión")
        assertTrue(pressure.colony().assignDefensePost(valleyPost))
        dispatch(pressure, load = TradeLoad.SMALL)
        assertEquals(ongoingRaid.mobilizedAt, conflict(pressure).raid?.mobilizedAt)
        assertEquals(ongoingRaid.enteredAt, conflict(pressure).raid?.enteredAt)
        assertEquals(6, conflict(pressure).strikeDamagePercent)
        assertEquals(TradeConflict.Event.Kind.DISPATCH_DURING_RAID, conflict(pressure).history.last().kind)
        until(world, underway) { conflict(world).raid == null }
        assertEquals(TradeConflict.Event.Kind.MILITARY_VICTORY, conflict(world).history.last().kind)
        assertTrue(state(world).colonists.first { it.id == 2L }.experienceIn(Role.BUILD) > 0)

        val fourthArrival = dispatch(world)
        assertEquals(6, conflict(world).strikeDamagePercent)
        until(world) { conflict(world).raid?.soldiers?.any { it.interceptions > 0 } == true }
        val duringCombat = reload(world, "intercepciones")
        assertEquals(2, operations.execute(Trade.OFFER, Trade.Request(world, juncoPost, PASO_DEL_JUNCO)).defendersInPosition)
        until(world, duringCombat) { conflict(world).raid == null }
        assertEquals(TradeConflict.Event.Kind.MILITARY_VICTORY, conflict(world).history.last().kind)
        advanceTo(world, fourthArrival, duringCombat)
        assertTrue(checkNotNull(state(world).tradePact).received)

        for (shipment in 5..9) {
            val arrival = dispatch(world, load = TradeLoad.SMALL)
            assertEquals((shipment + 2).coerceAtMost(10), conflict(world).strikeDamagePercent)
            arrive(world, arrival)
            until(world) { conflict(world).raid == null }
            assertEquals(TradeConflict.Event.Kind.MILITARY_VICTORY, conflict(world).history.last().kind)
        }
        assertEquals(9L, state(world).tradeRelations.routes.getValue(juncoPost).completedShipments)
        assertTrue(checkNotNull(world.colony().buildingAt(junco)).condition > 0)
        assertEquals(7, state(world).chronicle.filterIsInstance<Milestone>().count { it.kind == Milestone.Kind.MILITARY_VICTORY })
        assertTrue(state(world).army.recruits.values.all { it.lastInterceptAt != null })
    }

    @Test
    fun aChildOfAnImmigrantUsesTheFamilyHomeAndJoinsOnlyAfterTurningEighteen() {
        val world = admitImmigrants()
        val immigrant = state(world).population.residents.entries.first { it.value.arrivedOn != null }.key
        assertFalse(operations.execute(Colonists.MARRY, Colonists.Marriage(world, 1, immigrant)))
        val mutual = mapOf(Relationship.Direction(1, immigrant) to Relationship(2), Relationship.Direction(immigrant, 1) to Relationship(2))
        val marriage = prepareAt(world, world.snapshot().tick, relationships = mutual)
        assertTrue(operations.execute(Colonists.MARRY, Colonists.Marriage(marriage, 1, immigrant)))
        val (familyId, family) = state(marriage).population.households.entries.single()
        val due = checkNotNull(family.dueOn)
        assertEquals(home, family.homeId)
        assertEquals(WorldCalendar.date(marriage.snapshot().tick).plusMonths(9), due)
        val parent = state(marriage).colonists.first { it.id == immigrant }
        val mind = operations.execute(Inspection.MIND, Inspection.MindRequest(state(marriage), parent, 42))
        assertTrue(checkNotNull(mind.family).outcome.contains("nueve meses"))

        val nearBirth = prepareAt(marriage, firstTick(due) - 1)
        val duringGestation = reload(nearBirth, "gestación")
        advanceTo(nearBirth, firstTick(due), duringGestation)
        val child = state(nearBirth).population.residents.entries.single { it.value.householdId == familyId }
        assertEquals(due, child.value.bornOn)
        val infantId = child.key
        val nursery = state(nearBirth).colonists.first { it.id == infantId }.position
        assertTrue(nursery in state(nearBirth).buildings.first { it.id == home }.layout().inside)
        assertFalse(nearBirth.colony().assign(infantId, Role.BUILD))
        assertFalse(nearBirth.colony().enlist(infantId))
        until(nearBirth, duringGestation) {
            state(nearBirth).colonists.first { it.id == infantId }.mind.family?.outcome?.contains("ración") == true
        }
        val infancy = state(nearBirth).colonists.first { it.id == infantId }
        assertEquals(nursery, infancy.position)
        assertEquals(Action.IDLE, infancy.job.action)
        assertEquals(0, infancy.hunger)

        val birthday = firstTick(due.plusYears(1))
        val nearlyOne = prepareAt(nearBirth, birthday - 1, hungriest = infantId)
        val birthdaySave = reload(nearlyOne, "primer cumpleaños")
        advanceTo(nearlyOne, birthday, birthdaySave)
        assertEquals(Action.EAT, state(nearlyOne).colonists.first { it.id == infantId }.job.action)
        val proposal = checkNotNull(operations.execute(Trade.VOTE, Trade.Proposal(nearlyOne, valleyPost, 10)))
        assertFalse(proposal.ballots.any { it.colonistId == infantId })
        assertFalse(nearlyOne.colony().assign(infantId, Role.BUILD))
        assertFalse(nearlyOne.colony().enlist(infantId))

        val schoolAge = firstTick(due.plusYears(6))
        val schoolWorld = prepareAt(nearBirth, schoolAge - 1)
        val school = state(schoolWorld).buildings.single { it.type == BuildingType.SCHOOL }
        assertTrue(operations.execute(Blueprints.SET_WORKPLACE_SLOTS, Blueprints.WorkplaceSlots(schoolWorld, school.id, 2)))
        val teachers = state(schoolWorld).colonists.filter { it.role == Role.TEACH && it.workplaceId == school.id }
        assertEquals(2, teachers.size)
        until(schoolWorld) { state(schoolWorld).population.residents.getValue(infantId).lessonTicks > 0 }
        val schoolSave = reload(schoolWorld, "clase en curso")
        until(schoolWorld, schoolSave, limit = 7_000) { state(schoolWorld).population.residents.getValue(infantId).lessonTicks >= day }
        val student = state(schoolWorld).colonists.first { it.id == infantId }
        assertEquals(infancy.gender, student.gender)
        assertEquals(Role.FREE, student.role)
        assertEquals(JobReason.STUDYING, student.job.reason)
        assertTrue(checkNotNull(student.mind.school).outcome.contains("Aprende"))

        val teaching = state(schoolWorld).colonists.single { it.job.reason == JobReason.TEACHING }
        val substitute = teachers.single { it.id != teaching.id }
        val lessonTicks = state(schoolWorld).population.residents.getValue(infantId).lessonTicks
        assertTrue(schoolWorld.colony().enlist(teaching.id))
        until(schoolWorld) {
            state(schoolWorld).colonists.any { it.id == substitute.id && it.job.reason == JobReason.TEACHING } &&
                state(schoolWorld).population.residents.getValue(infantId).lessonTicks > lessonTicks
        }
        assertTrue(schoolWorld.colony().setWorkplaceSlots(school.id, 0))
        assertEquals(0, state(schoolWorld).occupiedSlots(Role.TEACH))
        assertTrue(state(schoolWorld).colonists.none { it.job.reason == JobReason.TEACHING || it.job.reason == JobReason.STUDYING })

        val majority = firstTick(due.plusYears(18))
        val nearlyAdult = prepareAt(schoolWorld, majority - 1)
        val adulthoodSave = reload(nearlyAdult, "mayoría de edad")
        assertFalse(nearlyAdult.colony().enlist(infantId))
        advanceTo(nearlyAdult, majority, adulthoodSave)
        assertTrue(state(nearlyAdult).chronicle.contains(Milestone(majority, Milestone.Kind.ADULTHOOD, infantId)))
        assertTrue(state(nearlyAdult).colonists.first { it.id == infantId }.experienceIn(Role.BUILD) > 0)
        assertTrue(nearlyAdult.colony().assign(infantId, Role.BUILD))
        val adultProposal = checkNotNull(operations.execute(Trade.VOTE, Trade.Proposal(nearlyAdult, valleyPost, 10)))
        assertTrue(adultProposal.ballots.any { it.colonistId == infantId })
        assertTrue(nearlyAdult.colony().enlist(infantId))
        assertTrue(nearlyAdult.colony().enlist(immigrant))
        assertTrue(nearlyAdult.colony().designateTrainingYard(yard))
        assertTrue(nearlyAdult.colony().assignDefensePost(juncoPost))
        until(nearlyAdult) { state(nearlyAdult).army.recruits.values.all { it.trained } }
        arrive(nearlyAdult, checkNotNull(state(nearlyAdult).tradePact?.arrivalTick))
        repeat(2) { arrive(nearlyAdult, dispatch(nearlyAdult)) }
        dispatch(nearlyAdult)
        until(nearlyAdult) { state(nearlyAdult).army.recruits.getValue(infantId).lastInterceptAt != null }
        assertTrue(checkNotNull(state(nearlyAdult).colonists.first { it.id == infantId }.mind.army).outcome.contains("Interceptó"))
        val adult = state(nearlyAdult).colonists.first { it.id == infantId }
        assertTrue(nearlyAdult.colony().discharge(infantId))
        assertEquals(adult.experience, state(nearlyAdult).colonists.first { it.id == infantId }.experience)
        assertTrue(nearlyAdult.colony().assign(infantId, Role.BUILD))
    }

    @Test
    fun immigrantsNeedPublicRestPlacesAFoodReserveAndAccessFromTheEdge() {
        val withoutPublicBeds = fixture(publicCabins = 0)
        withoutPublicBeds.advanceTicks(1)
        assertEquals(Population.Immigration.NO_BEDS, withoutPublicBeds.colony().immigration())
        assertFalse(withoutPublicBeds.colony().acceptImmigrants())

        val withoutFood = fixture(provisions = 3)
        withoutFood.advanceTicks(1)
        assertEquals(Population.Immigration.NO_FOOD, withoutFood.colony().immigration())
        assertFalse(withoutFood.colony().acceptImmigrants())

        val isolated = fixture(openBorder = false)
        isolated.advanceTicks(1)
        assertEquals(Population.Immigration.NO_ACCESS, isolated.colony().immigration())
        assertFalse(isolated.colony().acceptImmigrants())
    }

    private fun admitImmigrants(): WorldState {
        val world = fixture()
        assertEquals(Population.Immigration.WAITING, world.colony().immigration())
        world.advanceTicks(1)
        assertEquals(Population.Immigration.READY, world.colony().immigration())
        assertTrue(operations.execute(Colonists.ACCEPT_IMMIGRANTS, world))
        assertFalse(operations.execute(Colonists.ACCEPT_IMMIGRANTS, world))
        val colony = state(world)
        val arrived = colony.colonists.filter { colony.population.residents.getValue(it.id).arrivedOn != null }
        assertEquals(2, arrived.size)
        assertEquals(2, arrived.map { it.gender }.distinct().size)
        assertTrue(arrived.all { it.position.x == 0 || it.position.x == 21 || it.position.y == 0 || it.position.y == 15 })
        assertTrue(arrived.all { colony.population.adult(it.id, WorldCalendar.date(world.snapshot().tick)) })
        return world
    }

    private fun fixture(publicCabins: Int = 2, provisions: Int = 192, openBorder: Boolean = true): WorldState {
        val buildings = listOf(
            finished(3, BuildingType.DEPOT, Cell(3, 3)),
            finished(4, BuildingType.CABIN, Cell(9, 2)),
            finished(5, BuildingType.CABIN, Cell(15, 2)),
            finished(valleyPost, BuildingType.TRADE_POST, Cell(14, 7)),
            finished(juncoPost, BuildingType.TRADE_POST, junco).wear(2_000),
            finished(home, BuildingType.FAMILY_HOME, Cell(8, 10)),
            finished(9, BuildingType.DEPOT, Cell(13, 10)),
            finished(10, BuildingType.SCHOOL, Cell(1, 10)),
        ).filterNot { site -> site.type == BuildingType.CABIN && site.id > 3 + publicCabins }
        val depot = buildings.filter { it.type == BuildingType.DEPOT }.flatMap { it.layout().inside }
        val food = depot.mapIndexedNotNull { index, cell ->
            val units = (provisions - 16 * index).coerceIn(0, 16)
            if (units == 0) null else cell to ItemStack(Resource.FOOD, units)
        }
        val piles = food.toMap() + (wood to ItemStack(Resource.WOOD, 12))
        val people = listOf(
            Colonist(1, "Alba", Cell(8, 5), Role.FREE, 0, Job.IDLE),
            Colonist(2, "Bruno", Cell(10, 5), Role.FREE, 0, Job.IDLE),
        )
        val woodStockpiles = (listOf(wood) + (14..19).map { Cell(it, 8) }).associateWith { Stockpile.WOOD }
        val colony = ColonySnapshot(emptyMap(), mapOf(berries to Bush(false, 4)), piles, woodStockpiles, buildings, people)
        val map = MapSnapshot(22, 16, List(22 * 16) { index ->
            val border = index % 22 in listOf(0, 21) || index / 22 in listOf(0, 15)
            if (border && !openBorder) Terrain.WATER else Terrain.GRASS
        })
        return WorldState.restore(WorldSnapshot("Junco defendido", day * 7 - day / 3 - 1, 11, 42, 42, 1, map, emptyList(), colony))
    }

    private fun prepareAt(
        world: WorldState,
        tick: Long,
        relationships: Map<Relationship.Direction, Relationship> = state(world).relationships,
        hungriest: Long? = null,
    ): WorldState {
        val source = world.snapshot()
        val colony = checkNotNull(source.colony)
        val people = colony.colonists.map {
            val position = if (it.id in colony.population.residents && colony.population.residents.getValue(it.id).householdId != null)
                it.position else Cell(8, 7)
            Colonist(
                it.id, it.name, position, Role.FREE, null, 0, Job.IDLE,
                if (it.id == hungriest) ColonySnapshot.HUNGER_CRITICAL - 1 else 0, ColonySnapshot.MAX_HEALTH, Job.IDLE,
                gender = it.gender,
                mind = MindState.EMPTY.withTrace(MindState.Decision.SCHOOL, it.mind.school),
            )
        }
        val prepared = ColonySnapshot(
            colony.trees, colony.bushes, colony.piles, colony.stockpiles, colony.buildings, people,
            rocks = colony.rocks, relationships = relationships, chronicle = colony.chronicle,
            population = colony.population.copy(households = colony.population.households.mapValues { (_, family) ->
                // This fixture jumps between birthdays without simulating the intervening pregnancies.
                family.copy(dueOn = family.dueOn?.takeIf { it > WorldCalendar.date(tick) })
            }),
        )
        return WorldState.restore(WorldSnapshot(
            source.name, tick, source.nextEntityId, source.generationSeed, source.randomState, source.nextCommandSequence,
            source.map, emptyList(), prepared,
        ))
    }

    private fun dispatch(
        world: WorldState,
        partner: TradePartner = PASO_DEL_JUNCO,
        load: TradeLoad = TradeLoad.STANDARD,
    ): Long {
        val post = if (partner == PASO_DEL_JUNCO) juncoPost else valleyPost
        until(world) { operations.execute(Trade.OFFER, Trade.Request(world, post, partner, load)).canVote }
        assertTrue(checkNotNull(operations.execute(Trade.VOTE, Trade.Proposal(world, post, 10, partner, load))).approved)
        until(world) { state(world).tradePact?.arrivalTick != null }
        return checkNotNull(state(world).tradePact?.arrivalTick)
    }

    private fun arrive(world: WorldState, tick: Long) {
        if (tick > world.snapshot().tick) advanceTo(world, tick)
        until(world) { state(world).tradePact?.received == true }
    }

    private fun reload(world: WorldState, stage: String): WorldState {
        val file = directory.resolve("$stage.mv.db")
        repository.save(file, world.snapshot())
        val saved = repository.load(file)
        assertEquals(world.snapshot(), saved)
        return WorldState.restore(saved)
    }

    private fun state(world: WorldState): ColonySnapshot = world.colony().snapshot()

    private fun conflict(world: WorldState): TradeConflict = state(world).tradeRelations.conflict

    private fun stockWood(world: WorldState): Int = state(world).let { colony ->
        colony.piles.values.filter { it.resource == Resource.WOOD }.sumOf { it.units } +
            colony.colonists.filter { it.cargoType == Resource.WOOD }.sumOf { it.cargo }
    }

    private fun firstTick(date: LocalDate): Long = ChronoUnit.DAYS.between(WorldCalendar.date(0), date) * day - day / 3

    private fun finished(id: Long, type: BuildingType, cell: Cell): Building =
        Building(id, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun advanceTo(world: WorldState, tick: Long, resumed: WorldState? = null) {
        val elapsed = tick - world.snapshot().tick
        world.advanceTicks(elapsed)
        resumed?.let {
            it.advanceTicks(elapsed)
            assertEquals(world.snapshot(), it.snapshot())
        }
    }

    private fun until(world: WorldState, resumed: WorldState? = null, limit: Int = 2_000, condition: () -> Boolean) {
        repeat(limit) {
            if (condition()) return
            advanceTo(world, world.snapshot().tick + 1, resumed)
        }
                assertTrue(condition()) {
            val colony = state(world)
            "Paso pendiente en ${world.snapshot().tick} · " +
                colony.colonists.joinToString { "${it.name}: ${it.position} ${it.job.reason} h${it.hunger} c${it.fatigue}" } +
                " · lecciones ${colony.population.residents.values.map { it.lessonTicks }} · incursión ${colony.tradeRelations.conflict}"
        }
    }
}
