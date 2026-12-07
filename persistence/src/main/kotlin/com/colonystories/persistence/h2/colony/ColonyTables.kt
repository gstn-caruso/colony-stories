package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.colony.animals.HenTables
import com.colonystories.persistence.h2.colony.construction.StructureTables
import com.colonystories.persistence.h2.colony.inventory.InventoryTables
import com.colonystories.persistence.h2.colony.navigation.NavigationTables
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
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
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
            StructureTables.addRepairSlots(sql)
            PeopleTables.addRepairWorkshop(sql)
            WorkTables.allowTrailRepairs(sql)
        }
    }

    fun collect(changes: RowChanges, colony: ColonySnapshot?, width: Int) {
        val settlement = changes.table("colony", "world_id", "")
        if (colony == null) return
        settlement.add(1)

        ColonyResourceTables.collect(changes, colony, width)
        StructureTables.collect(changes, colony, width)
        PeopleTables.collect(changes, colony.colonists, colony.professionSlots, width)
        PopulationTables.collect(changes, colony.population, colony.army, width)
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
    ): ColonySnapshot? {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT world_id FROM colony").use { rows ->
                if (!rows.next()) return null
            }
        }
        val inventory = InventoryTables.read(db, width, height)
        val work = WorkTables.read(db, width, height)
        val land = ColonyResourceTables.read(db, width, height, catalog)
        val structures = StructureTables.read(db, width, height, catalog, inventory.materials, hasRepairWorkshops)
        val people = PeopleTables.read(db, width, height, inventory.cargo, work, hasPopulation, hasRepairWorkshops)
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
            legacyRelations.copy(conflict = TradeConflictTables.read(db, width, height, hasTradePrecedents, hasPopulation))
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
            navigation = NavigationTables.read(db, width, height),
            relationships = RelationshipTables.readRelationships(db),
            lastConversation = RelationshipTables.readConversation(db),
            chronicle = ChronicleTables.read(db, hasPopulation),
            hens = HenTables.readHens(db, width, height),
            forageConsumed = HenTables.readForage(db, width, height),
            tradePact = trade,
            tradePolitics = politics,
            stockPriorities = inventory.priorities,
            population = population,
            army = army,
            tradeRelations = if (hasTradeRoutes) relations.copy(routes = TradeRouteTable.read(db)) else TradeRouteTable.migrate(relations, trade),
        )
    }
}
