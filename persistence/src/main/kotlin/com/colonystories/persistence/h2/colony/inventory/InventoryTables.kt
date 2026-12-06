package com.colonystories.persistence.h2.colony.inventory

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.PendingReturn
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.map.Cell
import java.sql.Connection

/** Persiste la identidad de las pilas, su ubicación y las reglas de los acopios. */
internal object InventoryTables {
    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS stockpile_cells (
                    cell INTEGER PRIMARY KEY REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                    filter VARCHAR NOT NULL CHECK (filter IN ('ANY', 'WOOD', 'FOOD', 'STONE')),
                    priority VARCHAR NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH'))
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS item_stacks (
                    id BIGINT PRIMARY KEY CHECK (id > 0),
                    world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                    kind VARCHAR NOT NULL REFERENCES catalog_items(id),
                    units INT NOT NULL CHECK (units BETWEEN 1 AND 16),
                    imported_wood INT NOT NULL CHECK (imported_wood BETWEEN 0 AND units),
                    CHECK (imported_wood = 0 OR kind = 'WOOD')
                )
                """.trimIndent(),
                )
                sql.execute(
                    """
                    CREATE TABLE IF NOT EXISTS stack_locations (
                        stack_id BIGINT PRIMARY KEY REFERENCES item_stacks(id) ON DELETE CASCADE,
                        ground_cell INT UNIQUE REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    carrier_id BIGINT UNIQUE REFERENCES colonists(id) ON DELETE CASCADE,
                    site_id BIGINT UNIQUE REFERENCES buildings(id) ON DELETE CASCADE,
                        return_order INT UNIQUE,
                        return_anchor INT REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    trade_id INT REFERENCES trade_pact(world_id) ON DELETE CASCADE,
                    trade_slot VARCHAR CHECK (trade_slot IN ('STAGED', 'INCOMING')),
                    UNIQUE (trade_id, trade_slot),
                    UNIQUE (ground_cell, stack_id),
                    CHECK ((trade_id IS NULL) = (trade_slot IS NULL)),
                    CHECK ((return_order IS NULL) = (return_anchor IS NULL)),
                    CHECK (return_order >= 0),
                    CHECK (
                        CASE WHEN ground_cell IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN carrier_id IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN site_id IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN return_order IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN trade_id IS NULL THEN 0 ELSE 1 END = 1
                    )
                )
                """.trimIndent(),
            )
        }
    }

    fun collect(changes: RowChanges, colony: ColonySnapshot, width: Int) {
        val items = changes.table("item_stacks", "id", "world_id, kind, units, imported_wood")
        val slots = "ground_cell, carrier_id, site_id, return_order, return_anchor, trade_id, trade_slot"
        val locations = changes.table("stack_locations", "stack_id", slots, releaseOn = slots)
        fun record(
            stack: ItemStack,
            ground: Int? = null,
            carrier: Long? = null,
            site: Long? = null,
            returnOrder: Int? = null,
            returnAnchor: Int? = null,
            tradeSlot: String? = null,
        ) {
            items.add(stack.id, 1, stack.resource.name, stack.units, stack.importedWood)
            locations.add(stack.id, ground, carrier, site, returnOrder, returnAnchor, tradeSlot?.let { 1 }, tradeSlot)
        }
        for ((cell, stack) in colony.piles) record(stack, ground = Columns.index(cell, width))
        for (person in colony.colonists) {
            if (person.cargo == 0) continue
            val stack = ItemStack(checkNotNull(person.cargoType), person.cargo, person.importedWood, person.cargoId)
            record(stack, carrier = person.id)
        }
        for (site in colony.buildings) {
            if (site.delivered == 0) continue
            val stack = ItemStack(site.material(), site.delivered, site.importedWood, site.materialId)
            record(stack, site = site.id)
        }
        colony.pendingReturns.forEachIndexed { order, pending ->
            val stack = ItemStack(pending.material, pending.units, pending.importedWood, pending.id)
            record(stack, returnOrder = order, returnAnchor = Columns.index(pending.anchor, width))
        }
        val pact = colony.tradePact
        if (pact != null && pact.hasStagedStack()) {
            record(ItemStack(Resource.FOOD, pact.stagedRations, id = pact.stagedId), tradeSlot = "STAGED")
        }
        if (pact != null && pact.hasIncomingStack()) {
            record(ItemStack(Resource.WOOD, TradePact.WOOD, TradePact.WOOD, pact.incomingId), tradeSlot = "INCOMING")
        }
        val zones = changes.table("stockpile_cells", "cell", "world_id, filter, priority")
        for ((cell, filter) in colony.stockpiles) {
            zones.add(Columns.index(cell, width), 1, filter.name, colony.stockPriority(cell).name)
        }
    }

    data class State(
        val ground: MutableMap<Cell, ItemStack> = sortedMapOf(),
        val cargo: MutableMap<Long, ItemStack> = mutableMapOf(),
        val materials: MutableMap<Long, ItemStack> = mutableMapOf(),
        val returns: List<PendingReturn>,
        val trade: MutableMap<String, ItemStack> = mutableMapOf(),
        val zones: MutableMap<Cell, Stockpile> = sortedMapOf(),
        val priorities: MutableMap<Cell, StockPriority> = sortedMapOf(),
    )

    fun read(db: Connection, width: Int, height: Int): State {
        val pending = sortedMapOf<Int, PendingReturn>()
        val state = State(returns = emptyList())
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM item_stacks LEFT JOIN stack_locations ON id = stack_id").use { rows ->
                while (rows.next()) {
                    require(rows.getLong("id") == rows.getLong("stack_id")) { "Pila sin ubicación" }
                    val stack = ItemStack(
                        Resource.valueOf(rows.getString("kind")), rows.getInt("units"),
                        rows.getInt("imported_wood"), rows.getLong("id"),
                    )
                    val ground = Columns.cell(rows, "ground_cell", width, height)
                    val carrier = rows.getLong("carrier_id")
                    val site = rows.getLong("site_id")
                    val returned = rows.getObject("return_order", Int::class.javaObjectType)
                    when {
                        ground != null -> state.ground[ground] = stack
                        carrier != 0L -> state.cargo[carrier] = stack
                        site != 0L -> state.materials[site] = stack
                        returned != null -> pending[returned] = PendingReturn(
                            Columns.requiredCell(rows, "return_anchor", width, height),
                            stack.resource, stack.units, stack.importedWood, stack.id,
                        )
                        else -> state.trade[rows.getString("trade_slot")] = stack
                    }
                }
            }
            sql.executeQuery("SELECT * FROM stockpile_cells").use { rows ->
                while (rows.next()) {
                    val cell = Columns.requiredCell(rows, "cell", width, height)
                    state.zones[cell] = Stockpile.valueOf(rows.getString("filter"))
                    state.priorities[cell] = StockPriority.valueOf(rows.getString("priority"))
                }
            }
        }
        require(pending.keys.toList() == (0 until pending.size).toList()) { "Orden de devoluciones inválido" }
        return state.copy(returns = pending.values.toList())
    }
}
