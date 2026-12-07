package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.colony.animals.HenTables
import com.colonystories.persistence.h2.colony.construction.StructureTables
import com.colonystories.persistence.h2.colony.inventory.InventoryTables
import com.colonystories.persistence.h2.colony.navigation.NavigationTables
import com.colonystories.persistence.h2.colony.people.LifeTables
import com.colonystories.persistence.h2.colony.people.PeopleTables
import com.colonystories.persistence.h2.colony.people.PopulationTables
import com.colonystories.persistence.h2.colony.resources.ColonyResourceTables
import com.colonystories.persistence.h2.colony.social.ChronicleTables
import com.colonystories.persistence.h2.colony.social.RelationshipTables
import com.colonystories.persistence.h2.colony.trade.TradePoliticsTables
import com.colonystories.persistence.h2.colony.trade.TradeConflictTables
import com.colonystories.persistence.h2.colony.trade.TradeRelationsTables
import com.colonystories.persistence.h2.colony.trade.TradeRouteTable
import com.colonystories.persistence.h2.colony.trade.TradeTable
import com.colonystories.persistence.h2.colony.work.WorkTables
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.trade.NeighborInventory
import com.colonystories.simulation.economy.trade.TradeRelations
import java.sql.Connection

/** Ordena los cambios de los habitantes, sus recursos y sus vínculos. */
internal object ColonyTables {
    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS colony (
                    world_id INTEGER PRIMARY KEY REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                    saved_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
                )
                """.trimIndent(),
            )
            ColonyResourceTables.create(sql)
            StructureTables.create(sql)
            PeopleTables.create(sql)
            NavigationTables.create(sql)
            RelationshipTables.create(sql)
            ChronicleTables.create(sql)
            HenTables.create(sql)
            TradeTable.create(sql)
            TradePoliticsTables.create(sql)
        }
        InventoryTables.create(db)
        WorkTables.create(db)
        upgradeSchema(db)
    }

    fun upgradeSchema(db: Connection) {
        db.createStatement().use { sql ->
            TradeTable.upgrade(sql)
            TradePoliticsTables.upgrade(sql)
            TradeRelationsTables.create(sql)
            TradeTable.addConflictColumns(sql)
            TradeRelationsTables.addConflictColumns(sql)
            TradeConflictTables.create(sql)
            TradeRouteTable.create(sql)
            TradeTable.createLoadingCrew(sql)
            PeopleTables.addGender(sql)
            PopulationTables.create(sql)
            ChronicleTables.createMilestones(sql)
            StructureTables.addWorkplaceSlots(sql)
            PeopleTables.addWorkplaces(sql)
            WorkTables.allowTrailRepairs(sql)
            LifeTables.create(sql)
            NavigationTables.addFractionalProgress(sql)
        }
    }

    fun collect(changes: RowChanges, colony: ColonySnapshot?, width: Int) {
        val settlement = changes.table("colony", "world_id", "")
        if (colony == null) return
        settlement.add(1)

        LifeTables.identities(changes, colony.population)
        ColonyResourceTables.collect(changes, colony, width)
        StructureTables.collect(changes, colony, width)
        PeopleTables.collect(changes, colony.colonists, colony.professionSlots, width)
        PopulationTables.collect(changes, colony.population, colony.army, width)
        LifeTables.collect(changes, colony.population, width)
        NavigationTables.collect(changes, colony.navigation, width)
        RelationshipTables.collect(changes, colony)
        ChronicleTables.collect(changes, colony.chronicle)
        HenTables.collect(changes, colony, width)
        TradeTable.collect(changes, colony.tradePact, width)
        TradePoliticsTables.collect(changes, colony.tradePolitics, width)
        TradeRelationsTables.collect(changes, colony.tradeRelations)
        TradeConflictTables.collect(changes, colony.tradeRelations.conflict, width)
        TradeRouteTable.collect(changes, colony.tradeRelations.routes)
        InventoryTables.collect(changes, colony, width)
        WorkTables.collect(changes, colony.colonists, width)
    }

    fun read(
        db: Connection,
        width: Int,
        height: Int,
        catalog: ContentCatalog,
        tick: Long,
        hasValleyInventory: Boolean,
        hasPartners: Boolean,
        hasEmbargoDeadline: Boolean,
        hasTradeConflict: Boolean,
        hasTradeRoutes: Boolean,
        hasLoadingCrew: Boolean,
        hasTradePrecedents: Boolean,
        hasPopulation: Boolean,
        hasRepairWorkshops: Boolean,
        hasSchoolStaff: Boolean,
        hasRaidProximityDamage: Boolean,
        hasLifeHistory: Boolean,
        hasRoads: Boolean,
        hasFasterStoneRoads: Boolean,
    ): ColonySnapshot? {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT world_id FROM colony").use { rows ->
                if (!rows.next()) return null
            }
        }
        val inventory = InventoryTables.read(db, width, height)
        val work = WorkTables.read(db, width, height, hasLifeHistory)
        val land = ColonyResourceTables.read(db, width, height, catalog)
        val storedStructures = StructureTables.read(db, width, height, catalog, inventory.materials, hasRepairWorkshops, hasSchoolStaff)
        val storedPeople = PeopleTables.read(db, width, height, inventory.cargo, work, hasPopulation, hasRepairWorkshops, hasSchoolStaff)
        val (structures, people) = if (hasSchoolStaff) storedStructures to storedPeople
            else migrateSchoolStaff(storedStructures, storedPeople)
        val navigation = NavigationTables.read(db, width, height, hasFractionalProgress = hasRoads)
        if (!hasFasterStoneRoads && structures.buildings.any {
                it.complete && if (hasRoads) it.type == BuildingType.STONE_FLOOR else it.type.isFloor
            }) {
            // Pending searches from older saves may contain entry costs that have since changed.
            navigation.values.removeIf { it.search.isNotEmpty() }
        }
        val changedJobs = if (hasSchoolStaff) emptySet() else storedPeople.colonists.zip(people.colonists)
            .filter { (previous, next) -> previous.job != next.job }.map { (previous, _) -> previous.id }.toSet()
        val trade = TradeTable.read(db, inventory.trade, hasPartners, hasTradeConflict, hasLoadingCrew, width, height)
        val politics = TradePoliticsTables.read(db, width, height, hasPartners)
        val legacyRelations = if (hasPartners) TradeRelationsTables.read(db, hasEmbargoDeadline, hasTradeConflict) else {
            val valley = if (hasValleyInventory) TradeRelationsTables.readLegacyInventory(db)
                else NeighborInventory.fromLegacySave(trade, tick)
            TradeRelations(
                valleyInventory = valley,
                valleyDispatched = politics.lastDeparture != null || trade?.arrivalTick != null,
            )
        }
        val relations = if (hasTradeConflict) {
            legacyRelations.copy(conflict = TradeConflictTables.read(db, width, height, hasTradePrecedents, hasPopulation, hasRaidProximityDamage))
        } else legacyRelations

        val (population, army) = if (hasPopulation) PopulationTables.read(db, width, height) else Population() to Army()

        return ColonySnapshot(
            trees = land.trees,
            bushes = land.bushes,
            piles = inventory.ground,
            stockpiles = inventory.zones,
            buildings = structures.buildings,
            colonists = people.colonists,
            foodPlots = land.plots,
            professionSlots = people.slots,
            rocks = land.rocks,
            doors = structures.doors,
            dismantling = structures.dismantling,
            pendingReturns = inventory.returns,
            navigation = navigation - changedJobs,
            relationships = RelationshipTables.readRelationships(db),
            lastConversation = RelationshipTables.readConversation(db),
            chronicle = ChronicleTables.read(db, hasPopulation),
            hens = HenTables.readHens(db, width, height),
            forageConsumed = HenTables.readForage(db, width, height),
            tradePact = trade,
            tradePolitics = politics,
            stockPriorities = inventory.priorities,
            population = if (hasLifeHistory) LifeTables.read(db, population, width, height).also { restored ->
                require(restored.residents.keys == people.colonists.map { it.id }.toSet() &&
                    restored.histories.keys == restored.residents.keys + restored.deceased.keys) { "Historia personal incompleta" }
            } else population,
            army = army,
            tradeRelations = if (hasTradeRoutes) relations.copy(routes = TradeRouteTable.read(db)) else TradeRouteTable.migrate(relations, trade),
        )
    }

    private fun migrateSchoolStaff(
        structures: StructureTables.State,
        people: PeopleTables.State,
    ): Pair<StructureTables.State, PeopleTables.State> {
        val schools = structures.buildings.filter { it.workplaceRole == Role.TEACH && it.complete && it.id !in structures.dismantling }
            .associateBy(Building::id)
        val teachers = people.colonists.filter { it.role == Role.TEACH }
        val occupied = mutableMapOf<Long, Int>()
        val assignments = mutableMapOf<Long, Building>()
        for (teacher in teachers) {
            val teaching = listOf(teacher.job, teacher.pausedJob).firstOrNull { it.reason == JobReason.TEACHING }
            val school = schools[teaching?.buildingId] ?: continue
            assignments[teacher.id] = school
            occupied.merge(school.id, 1, Int::plus)
        }
        for (teacher in teachers) {
            if (teacher.id in assignments) continue
            val school = schools.values.minWithOrNull(
                compareBy<Building> { occupied.getOrDefault(it.id, 0) }.thenBy { it.origin.distanceTo(teacher.position) },
            ) ?: break
            assignments[teacher.id] = school
            occupied.merge(school.id, 1, Int::plus)
        }

        val vacancies = (people.slots.getOrDefault(Role.TEACH, teachers.size) - teachers.size).coerceAtLeast(0)
        val capacities = schools.keys.withIndex().associate { (index, id) ->
            val extraSlot = if (index < vacancies % schools.size) 1 else 0
            val capacity = occupied.getOrDefault(id, 0) + vacancies / schools.size + extraSlot
            id to capacity
        }
        val migratedBuildings = structures.buildings.map { site ->
            capacities[site.id]?.let { site.copy(workplaceSlots = it) } ?: site
        }
        val residents = people.colonists.map { person ->
            val school = assignments[person.id]
            val next = when {
                school != null -> person.takeWorkplace(school)
                person.role == Role.TEACH -> person.takeProfession(Role.FREE)
                else -> person
            }
            fun valid(job: Job): Boolean = when (job.reason) {
                JobReason.TEACHING -> job.buildingId == school?.id
                JobReason.STUDYING -> job.buildingId in schools
                else -> true
            }
            when {
                !valid(next.job) -> next.assign(Job.IDLE)
                !valid(next.pausedJob) -> next.clearPausedJob()
                else -> next
            }
        }
        return structures.copy(buildings = migratedBuildings) to people.copy(colonists = residents, slots = people.slots - Role.TEACH)
    }
}
