package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.map.Cell
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.ResultSet

/** Persiste la ubicación de cada pila y las referencias desde planes y reservas de trabajo. */
internal object InventoryAndWorkTables {
    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS stockpile_cells (
                    cell INTEGER PRIMARY KEY REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    filter VARCHAR NOT NULL CHECK (filter IN ('ANY', 'WOOD', 'FOOD', 'STONE')),
                    priority VARCHAR NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH'))
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS item_stacks (
                    id BIGINT PRIMARY KEY CHECK (id > 0),
                    kind VARCHAR NOT NULL REFERENCES catalog_items(id),
                    units INT NOT NULL CHECK (units BETWEEN 1 AND 16),
                    imported_wood INT NOT NULL CHECK (imported_wood BETWEEN 0 AND units),
                    ground_cell INT UNIQUE REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    carrier_id BIGINT UNIQUE REFERENCES colonists(id) ON DELETE CASCADE,
                    site_id BIGINT UNIQUE REFERENCES buildings(id) ON DELETE CASCADE,
                    return_id INT UNIQUE REFERENCES pending_returns(queue_index) ON DELETE CASCADE,
                    trade_id INT REFERENCES trade_pact(world_id) ON DELETE CASCADE,
                    trade_slot VARCHAR CHECK (trade_slot IN ('STAGED', 'INCOMING')),
                    UNIQUE (trade_id, trade_slot),
                    UNIQUE (ground_cell, id),
                    CHECK ((trade_id IS NULL) = (trade_slot IS NULL)),
                    CHECK (imported_wood = 0 OR kind = 'WOOD'),
                    CHECK (carrier_id IS NULL OR units <= 4),
                    CHECK (
                        CASE WHEN ground_cell IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN carrier_id IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN site_id IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN return_id IS NULL THEN 0 ELSE 1 END +
                        CASE WHEN trade_id IS NULL THEN 0 ELSE 1 END = 1
                    )
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS work_assignments (
                    colonist_id BIGINT REFERENCES colonists(id) ON DELETE CASCADE,
                    suspended BOOLEAN NOT NULL,
                    task VARCHAR NOT NULL CHECK (task IN ('CHOP', 'HARVEST', 'DELIVER', 'EAT', 'REST',
                        'WORK', 'SHELTER', 'MOVE', 'QUARRY', 'DISMANTLE')),
                    site_id BIGINT REFERENCES buildings(id) ON DELETE CASCADE,
                    reason VARCHAR NOT NULL,
                    PRIMARY KEY (colonist_id, suspended)
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS action_plans (
                    colonist_id BIGINT NOT NULL, suspended BOOLEAN NOT NULL,
                    step VARCHAR NOT NULL CHECK (step IN ('CHOP', 'HARVEST', 'PICK_UP', 'DELIVER', 'EAT', 'REST',
                        'WORK', 'SHELTER', 'MOVE', 'QUARRY', 'DISMANTLE')),
                    source_cell INT REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    destination_cell INT NOT NULL REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    requested_units INT NOT NULL CHECK (requested_units BETWEEN 0 AND 4),
                    kind VARCHAR REFERENCES catalog_items(id),
                    remembered_stack BIGINT CHECK (remembered_stack > 0),
                    PRIMARY KEY (colonist_id, suspended),
                    FOREIGN KEY (colonist_id, suspended)
                        REFERENCES work_assignments(colonist_id, suspended) ON DELETE CASCADE,
                    CHECK ((kind IS NULL) = (requested_units = 0)),
                    CHECK ((step IN ('PICK_UP', 'CHOP', 'QUARRY')) = (source_cell IS NOT NULL)),
                    CHECK (remembered_stack IS NULL OR step IN ('PICK_UP', 'EAT'))
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS work_reservations (
                    colonist_id BIGINT PRIMARY KEY,
                    suspended BOOLEAN NOT NULL DEFAULT FALSE CHECK (suspended = FALSE),
                    pickup_cell INT REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    pile_id BIGINT,
                    storage_cell INT REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    stand_cell INT REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                    site_id BIGINT REFERENCES buildings(id) ON DELETE CASCADE,
                    units INT NOT NULL CHECK (units BETWEEN 0 AND 4),
                    kind VARCHAR REFERENCES catalog_items(id),
                    FOREIGN KEY (colonist_id, suspended)
                        REFERENCES action_plans(colonist_id, suspended) ON DELETE CASCADE,
                    FOREIGN KEY (pickup_cell, pile_id) REFERENCES item_stacks(ground_cell, id) ON DELETE CASCADE,
                    CHECK ((pile_id IS NULL) = (pickup_cell IS NULL)),
                    CHECK ((kind IS NULL) = (units = 0))
                )
                """.trimIndent(),
            )
        }
    }

    private data class LocatedStack(val stack: ItemStack, val column: String, val location: Any)

    fun write(db: Connection, colony: ColonySnapshot, width: Int) {
        val stacks = buildList {
            for ((cell, stack) in colony.piles) add(LocatedStack(stack, "ground_cell", Columns.index(cell, width)))
            for (person in colony.colonists) {
                if (person.cargo > 0) {
                    val stack = ItemStack(checkNotNull(person.cargoType), person.cargo, person.importedWood, person.cargoId)
                    add(LocatedStack(stack, "carrier_id", person.id))
                }
            }
            for (site in colony.buildings) {
                if (site.delivered > 0) add(LocatedStack(
                    ItemStack(site.material(), site.delivered, site.importedWood, site.materialId), "site_id", site.id,
                ))
            }
            for ((index, pending) in colony.pendingReturns.withIndex()) {
                add(LocatedStack(ItemStack(pending.material, pending.units, pending.importedWood, pending.id), "return_id", index))
            }
            val pact = colony.tradePact
            if (pact != null && pact.hasStagedStack()) {
                add(LocatedStack(ItemStack(Resource.FOOD, pact.stagedRations, id = pact.stagedId), "trade_slot", "STAGED"))
            }
            if (pact != null && pact.hasIncomingStack()) {
                add(LocatedStack(ItemStack(Resource.WOOD, TradePact.WOOD, TradePact.WOOD, pact.incomingId), "trade_slot", "INCOMING"))
            }
        }
        for ((column, rows) in stacks.groupBy(LocatedStack::column)) {
            val trade = column == "trade_slot"
            val columns = if (trade) "trade_id, trade_slot" else column
            val location = if (trade) "1, ?" else "?"
            insert(db, "item_stacks(id,kind,units,imported_wood,$columns)", "?,?,?,?,$location", rows.map {
                val stack = it.stack
                listOf(stack.id, stack.resource.name, stack.units, stack.importedWood, it.location)
            })
        }
        insert(db, "stockpile_cells", "?,?,?", colony.stockpiles.map { (cell, filter) ->
            listOf(Columns.index(cell, width), filter.name, colony.stockPriority(cell).name)
        })
        val jobs = buildList {
            for (person in colony.colonists) {
                if (person.job != Job.IDLE) add(SavedJob(person.id, false, person.job))
                if (person.pausedJob != Job.IDLE) add(SavedJob(person.id, true, person.pausedJob))
            }
        }
        insert(db, "work_assignments", "?,?,?,?,?", jobs.map { (owner, suspended, job) ->
            listOf(owner, suspended, job.assignment.task.name, job.assignment.buildingId.nonzero(), job.assignment.reason.name)
        })
        insert(db, "action_plans", "?,?,?,?,?,?,?,?", jobs.map { (owner, suspended, job) ->
            listOf(owner, suspended, job.plan.step.name, job.plan.source.index(width), job.plan.destination.index(width),
                job.units, job.resource?.name, job.sourceStackId.nonzero())
        })
        insert(db, "work_reservations(colonist_id,pickup_cell,pile_id,storage_cell,stand_cell,site_id,units,kind)",
            "?,?,?,?,?,?,?,?", jobs.filterNot(SavedJob::suspended).mapNotNull { (owner, _, job) ->
                job.reservation()?.let {
                    listOf(owner, it.pickup.index(width), it.stackId.nonzero(), it.storage.index(width),
                        it.stand.index(width), it.buildingId.nonzero(), it.units, it.resource?.name)
                }
            },
        )
    }

    private data class SavedJob(val owner: Long, val suspended: Boolean, val job: Job)

    data class State(
        val ground: MutableMap<Cell, ItemStack> = sortedMapOf(),
        val cargo: MutableMap<Long, ItemStack> = mutableMapOf(),
        val materials: MutableMap<Long, ItemStack> = mutableMapOf(),
        val returns: MutableMap<Int, ItemStack> = mutableMapOf(),
        val trade: MutableMap<String, ItemStack> = mutableMapOf(),
        val zones: MutableMap<Cell, Stockpile> = sortedMapOf(),
        val priorities: MutableMap<Cell, StockPriority> = sortedMapOf(),
        val jobs: MutableMap<Long, Job> = mutableMapOf(),
        val paused: MutableMap<Long, Job> = mutableMapOf(),
    )

    fun read(db: Connection, width: Int, height: Int): State {
        val state = State()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM item_stacks").use { rows ->
                while (rows.next()) {
                    val stack = ItemStack(
                        Resource.valueOf(rows.getString("kind")), rows.getInt("units"),
                        rows.getInt("imported_wood"), rows.getLong("id"),
                    )
                    val ground = Columns.cell(rows, "ground_cell", width, height)
                    val carrier = rows.getLong("carrier_id")
                    val site = rows.getLong("site_id")
                    val returned = rows.getObject("return_id", Int::class.javaObjectType)
                    when {
                        ground != null -> state.ground[ground] = stack
                        carrier != 0L -> state.cargo[carrier] = stack
                        site != 0L -> state.materials[site] = stack
                        returned != null -> state.returns[returned] = stack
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
            sql.executeQuery(
                """
                SELECT * FROM work_assignments LEFT JOIN action_plans USING (colonist_id, suspended)
                """.trimIndent(),
            ).use { rows ->
                while (rows.next()) {
                    val job = Job(
                        Action.valueOf(rows.getString("step") ?: throw SaveException("Falta el plan de acciones")),
                        rows.getLong("site_id"), Columns.cell(rows, "source_cell", width, height),
                        Columns.requiredCell(rows, "destination_cell", width, height),
                        rows.getInt("requested_units"), rows.resource(), JobReason.valueOf(rows.getString("reason")),
                        rows.getLong("remembered_stack"),
                    )
                    require(rows.getString("task") == job.assignment.task.name) { "Asignación y acción incompatibles" }
                    val jobs = if (rows.getBoolean("suspended")) state.paused else state.jobs
                    jobs[rows.getLong("colonist_id")] = job
                }
            }
            val expected = state.jobs.mapNotNull { (owner, job) -> job.reservation()?.let { owner to it } }.toMap()
            val saved = mutableMapOf<Long, Job.Reservation>()
            sql.executeQuery("SELECT * FROM work_reservations").use { rows ->
                while (rows.next()) {
                    saved[rows.getLong("colonist_id")] = Job.Reservation(
                        Columns.cell(rows, "pickup_cell", width, height), rows.getLong("pile_id"),
                        Columns.cell(rows, "storage_cell", width, height),
                        Columns.cell(rows, "stand_cell", width, height),
                        rows.getLong("site_id"), rows.getInt("units"), rows.resource(),
                    )
                }
            }
            require(saved == expected) { "Las reservas guardadas no coinciden con las acciones activas" }
        }
        return state
    }

    private fun insert(db: Connection, table: String, placeholders: String, rows: List<List<Any?>>) {
        if (rows.isEmpty()) return
        db.prepareStatement("INSERT INTO $table VALUES ($placeholders)").use { sql ->
            for (row in rows) {
                row.forEachIndexed { index, value -> sql.setObject(index + 1, value) }
                sql.addBatch()
            }
            sql.executeBatch()
        }
    }

    private fun Cell?.index(width: Int): Int? = this?.let { Columns.index(it, width) }
    private fun Long.nonzero(): Long? = takeUnless { it == 0L }
    private fun ResultSet.resource(): Resource? = getString("kind")?.let(Resource::valueOf)
}
