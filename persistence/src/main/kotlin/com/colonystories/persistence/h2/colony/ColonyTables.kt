package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.colony.animals.HenTables
import com.colonystories.persistence.h2.colony.navigation.NavigationTables
import com.colonystories.persistence.h2.colony.people.PeopleTables
import com.colonystories.persistence.h2.colony.social.ChronicleTables
import com.colonystories.persistence.h2.colony.social.RelationshipTables
import com.colonystories.persistence.h2.colony.trade.TradePoliticsTables
import com.colonystories.persistence.h2.colony.trade.TradeTable
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.PendingReturn
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import java.sql.Connection

/** Coordina las tablas que componen la instantánea de una colonia. */
internal object ColonyTables {
    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS colony (
                    world_id INTEGER PRIMARY KEY REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                    saved_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                    last_trade_departure BIGINT,
                    last_trade_post INTEGER
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS pending_returns (
                    world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                    queue_index INTEGER PRIMARY KEY,
                    cell INTEGER NOT NULL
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
        InventoryAndWorkTables.create(db)
    }

    fun write(db: Connection, colony: ColonySnapshot?, width: Int) {
        if (colony == null) return
        db.createStatement().use { it.executeUpdate("INSERT INTO colony(world_id) VALUES (1)") }
        ColonyResourceTables.write(db, colony, width)
        StructureTables.write(db, colony, width)
        PeopleTables.write(db, colony.colonists, colony.professionSlots, width)
        NavigationTables.write(db, colony.navigation, width)
        RelationshipTables.write(db, colony)
        ChronicleTables.write(db, colony.chronicle)
        HenTables.write(db, colony, width)
        TradeTable.write(db, colony.tradePact)
        TradePoliticsTables.write(db, colony.tradePolitics, width)
        writeReturns(db, colony.pendingReturns, width)
        InventoryAndWorkTables.write(db, colony, width)
    }

    fun read(db: Connection, width: Int, height: Int, catalog: ContentCatalog): ColonySnapshot? {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT world_id FROM colony").use { rows ->
                if (!rows.next()) return null
            }
        }
        val inventory = InventoryAndWorkTables.read(db, width, height)
        val land = ColonyResourceTables.read(db, width, height, catalog)
        val structures = StructureTables.read(db, width, height, catalog, inventory.materials)
        val people = PeopleTables.read(db, width, height, inventory)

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
            pendingReturns = readReturns(db, width, height, inventory.returns),
            navigation = NavigationTables.read(db, width, height),
            relationships = RelationshipTables.readRelationships(db),
            lastConversation = RelationshipTables.readConversation(db),
            chronicle = ChronicleTables.read(db),
            hens = HenTables.readHens(db, width, height),
            forageConsumed = HenTables.readForage(db, width, height),
            tradePact = TradeTable.read(db, inventory.trade),
            tradePolitics = TradePoliticsTables.read(db, width, height),
            stockPriorities = inventory.priorities,
        )
    }

    private fun writeReturns(db: Connection, pending: List<PendingReturn>, width: Int) {
        db.prepareStatement("INSERT INTO pending_returns(world_id, queue_index, cell) VALUES (1, ?, ?)").use { row ->
            for ((index, returned) in pending.withIndex()) {
                row.setInt(1, index)
                row.setInt(2, Columns.index(returned.anchor, width))
                row.addBatch()
            }
            row.executeBatch()
        }
    }

    private fun readReturns(
        db: Connection,
        width: Int,
        height: Int,
        stacks: Map<Int, ItemStack>,
    ): List<PendingReturn> = db.createStatement().use { sql ->
        sql.executeQuery("SELECT queue_index, cell FROM pending_returns ORDER BY queue_index").use { rows ->
            buildList {
                while (rows.next()) {
                    val index = rows.getInt("queue_index")
                    val stack = requireNotNull(stacks[index]) { "Falta la pila de la devolución $index" }
                    val anchor = Columns.requiredCell(rows, "cell", width, height)
                    add(PendingReturn(anchor, stack.resource, stack.units, stack.importedWood, stack.id))
                }
            }
        }
    }
}
