package com.colonystories.persistence

import com.colonystories.economy.internal.*
import com.colonystories.persistence.ScarcityTables.Histories
import com.colonystories.simulation.*
import com.colonystories.simulation.ColonySnapshot.*
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.EnumMap
import java.util.TreeMap
import java.util.TreeSet

internal object ColonyTables {
    @Throws(SQLException::class)
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony (
              world_id INTEGER PRIMARY KEY REFERENCES world_metadata(singleton) ON DELETE CASCADE,
              saved_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_tiles (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              cell INTEGER PRIMARY KEY, marked BOOLEAN, chopping INTEGER, wood INTEGER NOT NULL,
              stockpile BOOLEAN NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS buildings (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              id BIGINT PRIMARY KEY, kind VARCHAR NOT NULL, origin INTEGER NOT NULL,
              rotation INTEGER NOT NULL, complete BOOLEAN NOT NULL, delivered INTEGER NOT NULL,
              progress INTEGER NOT NULL, condition_points INTEGER NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colonists (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              id BIGINT PRIMARY KEY, person_name VARCHAR NOT NULL, position INTEGER NOT NULL,
              role_name VARCHAR NOT NULL, cargo INTEGER NOT NULL, action_name VARCHAR NOT NULL,
              building_id BIGINT NOT NULL, source_cell INTEGER, destination_cell INTEGER, units INTEGER NOT NULL)

            """
                .trimIndent()
        )
        // Keep the original fields readable if a write fails after H2 commits the schema changes.
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS bush_marked BOOLEAN")
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS bush_units INTEGER")
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stack_kind VARCHAR")
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stack_units INTEGER")
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stock_filter VARCHAR")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS cargo_kind VARCHAR")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS job_kind VARCHAR")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS hunger INTEGER")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS health INTEGER")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS fatigue INTEGER")
        sql.execute(
            "ALTER TABLE buildings ADD COLUMN IF NOT EXISTS owner_id BIGINT DEFAULT 0 NOT NULL"
        )
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS door_state VARCHAR")
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS dismantle_progress INTEGER")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS boldness_adjustment INTEGER")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS generosity_adjustment INTEGER")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS choice_reason VARCHAR")
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS paused_jobs (
              colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
              action_name VARCHAR NOT NULL, building_id BIGINT NOT NULL, source_cell INTEGER,
              destination_cell INTEGER, units INTEGER NOT NULL, resource_kind VARCHAR)

            """
                .trimIndent()
        )
        sql.execute("ALTER TABLE paused_jobs ADD COLUMN IF NOT EXISTS choice_reason VARCHAR")
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS food_plots (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              cell INTEGER PRIMARY KEY, kind VARCHAR NOT NULL,
              growth INTEGER NOT NULL, moisture INTEGER NOT NULL, harvest_units INTEGER NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS profession_slots (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              role_name VARCHAR NOT NULL, slots INTEGER NOT NULL CHECK (slots > 0),
              PRIMARY KEY (world_id, role_name))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS profession_experience (
              colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              role_name VARCHAR NOT NULL, points INTEGER NOT NULL CHECK (points > 0),
              PRIMARY KEY (colonist_id, role_name))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_rocks (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              cell INTEGER PRIMARY KEY, marked BOOLEAN NOT NULL, progress INTEGER NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS pending_returns (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              queue_index INTEGER PRIMARY KEY, cell INTEGER NOT NULL, kind VARCHAR NOT NULL,
              units INTEGER NOT NULL)

            """
                .trimIndent()
        )
        ScarcityTables.create(sql)
        MindTables.create(sql)
        NavigationTables.create(sql)
        RelationshipTables.create(sql)
        ChronicleTables.create(sql)
        HenTables.create(sql)
        TradeTable.create(sql)
        TradePoliticsTables.create(sql)
        for (table in listOf("colony_tiles", "buildings", "colonists", "pending_returns")) {
            sql.execute("ALTER TABLE $table ADD COLUMN IF NOT EXISTS imported_wood INTEGER DEFAULT 0 NOT NULL")
        }
    }

    @Throws(SQLException::class)
    fun write(db: Connection, colony: ColonySnapshot?, width: Int) {
        if (colony == null) return
        db.createStatement().use { sql ->
            sql.executeUpdate("INSERT INTO colony(world_id) VALUES (1)")
        }
        db.prepareStatement(
                """
                INSERT INTO colony_tiles(world_id, cell, marked, chopping, wood, stockpile,
                                         bush_marked, bush_units, stack_kind, stack_units, stock_filter, imported_wood)
                VALUES (1, ?, ?, ?, 0, FALSE, ?, ?, ?, ?, ?, ?)

                """
                    .trimIndent()
            )
            .use { row ->
                val cells: MutableSet<Cell> = TreeSet(colony.trees.keys)
                cells.addAll(colony.bushes.keys)
                cells.addAll(colony.piles.keys)
                cells.addAll(colony.stockpiles.keys)
                for (cell in cells) {
                    val tree: Tree? = colony.trees.get(cell)
                    val bush: Bush? = colony.bushes.get(cell)
                    val stack: ItemStack? = colony.piles.get(cell)
                    row.setInt(1, index(cell, width))
                    row.setObject(2, if (tree == null) null else tree.marked)
                    row.setObject(3, if (tree == null) null else tree.progress)
                    row.setObject(4, if (bush == null) null else bush.marked)
                    row.setObject(5, if (bush == null) null else bush.units)
                    row.setString(6, if (stack == null) null else stack.resource.name)
                    row.setObject(7, if (stack == null) null else stack.units)
                    row.setString(8, name(colony.stockpiles.get(cell)))
                    row.setInt(9, stack?.importedWood ?: 0)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO buildings(world_id,id,kind,origin,rotation,complete,delivered,progress,
                                      condition_points,owner_id,door_state,dismantle_progress,imported_wood)
                VALUES (1,?,?,?,?,?,?,?,?,?,?,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (site in colony.buildings) {
                    row.setLong(1, site.id)
                    row.setString(2, site.type.name)
                    row.setInt(3, index(site.origin, width))
                    row.setInt(4, site.rotation)
                    row.setBoolean(5, site.complete)
                    row.setInt(6, site.delivered)
                    row.setInt(7, site.progress)
                    row.setInt(8, site.condition)
                    row.setLong(9, site.ownerId)
                    row.setString(10, ColonyTables.name(colony.doors.get(site.id)))
                    row.setObject(11, colony.dismantling.get(site.id))
                    row.setInt(12, site.importedWood)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO colonists(world_id,id,person_name,position,role_name,cargo,action_name,
                                      building_id,source_cell,destination_cell,units,job_kind,choice_reason,
                                      cargo_kind,hunger,health,boldness_adjustment,fatigue,generosity_adjustment,
                                      imported_wood)
                VALUES (1,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (person in colony.colonists) {
                    row.setLong(1, person.id)
                    row.setString(2, person.name)
                    row.setInt(3, index(person.position, width))
                    row.setString(4, person.role.name)
                    row.setInt(5, person.cargo)
                    writeJob(row, 6, person.job, width)
                    row.setString(13, name(person.cargoType))
                    row.setInt(14, person.hunger)
                    row.setInt(15, person.health)
                    row.setInt(16, person.boldnessAdjustment)
                    row.setInt(17, person.fatigue)
                    row.setInt(18, person.scarcity.generosityAdjustment)
                    row.setInt(19, person.importedWood)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO paused_jobs(colonist_id,action_name,building_id,source_cell,destination_cell,
                                        units,resource_kind,choice_reason) VALUES (?,?,?,?,?,?,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (person in colony.colonists) {
                    if (person.pausedJob == Job.IDLE) continue
                    row.setLong(1, person.id)
                    writeJob(row, 2, person.pausedJob, width)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO food_plots(world_id,cell,kind,growth,moisture,harvest_units)
                VALUES (1,?,?,?,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (entry in colony.foodPlots.entries) {
                    val plot: FoodPlot = entry.value
                    row.setInt(1, index(entry.key, width))
                    row.setString(2, plot.kind.name)
                    row.setInt(3, plot.growth)
                    row.setInt(4, plot.moisture)
                    row.setInt(5, plot.units)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO profession_slots(world_id, role_name, slots) VALUES (1,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (entry in colony.professionSlots.entries) {
                    row.setString(1, entry.key.name)
                    row.setInt(2, entry.value)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                """
                INSERT INTO profession_experience(colonist_id, role_name, points) VALUES (?,?,?)

                """
                    .trimIndent()
            )
            .use { row ->
                for (person in colony.colonists) {
                    for (entry in person.experience.entries) {
                        row.setLong(1, person.id)
                        row.setString(2, entry.key.name)
                        row.setInt(3, entry.value)
                        row.addBatch()
                    }
                }
                row.executeBatch()
            }
        ScarcityTables.write(db, colony.colonists, width)
        MindTables.write(db, colony.colonists, width)
        NavigationTables.write(db, colony.navigation, width)
        RelationshipTables.write(db, colony)
        ChronicleTables.write(db, colony.chronicle)
        HenTables.write(db, colony, width)
        TradeTable.write(db, colony.tradePact)
        TradePoliticsTables.write(db, colony.tradePolitics, width)
        writeConstructionResources(db, colony, width)
    }

    @Throws(SQLException::class)
    private fun writeConstructionResources(db: Connection, colony: ColonySnapshot, width: Int) {
        db.prepareStatement(
                "INSERT INTO colony_rocks(world_id,cell,marked,progress) VALUES (1,?,?,?)"
            )
            .use { row ->
                for (entry in colony.rocks.entries) {
                    row.setInt(1, index(entry.key, width))
                    row.setBoolean(2, entry.value.marked)
                    row.setInt(3, entry.value.progress)
                    row.addBatch()
                }
                row.executeBatch()
            }
        db.prepareStatement(
                "INSERT INTO pending_returns(world_id,queue_index,cell,kind,units,imported_wood) VALUES (1,?,?,?,?,?)"
            )
            .use { row ->
                for (index in 0..<colony.pendingReturns.size) {
                    val pending: PendingReturn = colony.pendingReturns.get(index)
                    row.setInt(1, index)
                    row.setInt(2, index(pending.anchor, width))
                    row.setString(3, pending.material.name)
                    row.setInt(4, pending.units)
                    row.setInt(5, pending.importedWood)
                    row.addBatch()
                }
                row.executeBatch()
            }
    }

    @Throws(SQLException::class)
    fun writeJob(row: PreparedStatement, start: Int, job: Job?, width: Int) {
        row.setString(start, job!!.action.name)
        row.setLong(start + 1, job.buildingId)
        row.setObject(start + 2, if (job.source == null) null else index(job.source, width))
        row.setObject(
            start + 3,
            if (job.destination == null) null else index(job.destination, width),
        )
        row.setInt(start + 4, job.units)
        row.setString(start + 5, name(job.resource))
        row.setString(start + 6, job.reason.name)
    }

    @Throws(SQLException::class)
    fun read(
        db: Connection, width: Int, height: Int, schema: Int, restartTrailSearches: Boolean,
    ): ColonySnapshot? {
        val legacy = schema == 2
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT world_id FROM colony").use { rows ->
                if (!rows.next()) return null
            }
        }
        val trees: MutableMap<Cell, Tree> = TreeMap<Cell, Tree>()
        val bushes: MutableMap<Cell, Bush> = TreeMap<Cell, Bush>()
        val piles: MutableMap<Cell, ItemStack> = TreeMap<Cell, ItemStack>()
        val zones: MutableMap<Cell, Stockpile> = TreeMap<Cell, Stockpile>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colony_tiles").use { rows ->
                while (rows.next()) {
                    val cell = requiredCell(rows, "cell", width, height)
                    val marked = rows.getObject<Boolean>("marked", Boolean::class.javaObjectType)
                    if (marked != null) trees.put(cell, Tree(marked, rows.getInt("chopping")))
                    if (legacy) {
                        val wood = rows.getInt("wood")
                        if (wood != 0) piles.put(cell, ItemStack(Resource.WOOD, wood))
                        if (rows.getBoolean("stockpile")) zones.put(cell, Stockpile.WOOD)
                        continue
                    }
                    val bushMarked =
                        rows.getObject<Boolean>("bush_marked", Boolean::class.javaObjectType)
                    val bushUnits = rows.getObject<Int>("bush_units", Int::class.javaObjectType)
                    if ((bushMarked == null) != (bushUnits == null))
                        throw SaveException("Datos de arbusto incompletos")
                    if (bushMarked != null) bushes.put(cell, Bush(bushMarked, bushUnits!!))
                    val kind = resource(rows.getString("stack_kind"))
                    val stackUnits = rows.getObject<Int>("stack_units", Int::class.javaObjectType)
                    if ((kind == null) != (stackUnits == null))
                        throw SaveException("Datos de pila incompletos")
                    val importedWood = if (schema < 21) 0 else rows.getInt("imported_wood")
                    require(kind != null || importedWood == 0) { "Madera importada sin pila" }
                    if (kind != null) piles[cell] = ItemStack(kind, stackUnits!!, importedWood)
                    val filter = rows.getString("stock_filter")
                    if (filter != null) zones.put(cell, Stockpile.valueOf(filter))
                }
            }
        }
        val buildings: MutableList<Building> = ArrayList<Building>()
        val doors: MutableMap<Long, DoorState> = TreeMap<Long, DoorState>()
        val dismantling: MutableMap<Long, Int> = TreeMap<Long, Int>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM buildings ORDER BY id").use { rows ->
                while (rows.next()) {
                    buildings.add(
                        Building(
                            rows.getLong("id"),
                            BuildingType.valueOf(rows.getString("kind")),
                            requiredCell(rows, "origin", width, height),
                            rows.getInt("rotation"),
                            rows.getBoolean("complete"),
                            rows.getInt("delivered"),
                            rows.getInt("progress"),
                            rows.getInt("condition_points"),
                            if (schema < 10) 0 else rows.getLong("owner_id"),
                            if (schema < 21) 0 else rows.getInt("imported_wood"),
                        )
                    )
                    if (schema >= 11) {
                        val id = rows.getLong("id")
                        val door = rows.getString("door_state")
                        if (door != null) doors.put(id, DoorState.valueOf(door))
                        val progress =
                            rows.getObject<Int>("dismantle_progress", Int::class.javaObjectType)
                        if (progress != null) dismantling.put(id, progress)
                    }
                }
            }
        }
        val paused: MutableMap<Long, Job> = TreeMap<Long, Job>()
        if (!legacy) {
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT * FROM paused_jobs").use { rows ->
                    while (rows.next()) {
                        paused.put(
                            rows.getLong("colonist_id"),
                            readJob(
                                rows,
                                width,
                                height,
                                resource(rows.getString("resource_kind")),
                                schema,
                            ),
                        )
                    }
                }
            }
        }
        val slots: MutableMap<ColonySnapshot.Role, Int> =
            EnumMap<ColonySnapshot.Role, Int>(ColonySnapshot.Role::class.java)
        val experience: MutableMap<Long, MutableMap<ColonySnapshot.Role, Int>> =
            TreeMap<Long, MutableMap<ColonySnapshot.Role, Int>>()
        if (schema >= 5) {
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT role_name, slots FROM profession_slots").use { rows ->
                    while (rows.next()) slots.put(
                        ColonySnapshot.Role.valueOf(rows.getString("role_name")),
                        rows.getInt("slots"),
                    )
                }
            }
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT * FROM profession_experience").use { rows ->
                    while (rows.next()) {
                        experience
                            .computeIfAbsent(rows.getLong("colonist_id")) { id: kotlin.Long? ->
                                java.util.EnumMap<
                                    com.colonystories.simulation.ColonySnapshot.Role,
                                    kotlin.Int,
                                >(
                                    com.colonystories.simulation.ColonySnapshot.Role::class.java
                                )
                            }
                            .put(
                                ColonySnapshot.Role.valueOf(rows.getString("role_name")),
                                rows.getInt("points"),
                            )
                    }
                }
            }
        }
        val people: MutableList<Colonist> = ArrayList<Colonist>()
        val scarcity =
            if (schema < 8) Histories.EMPTY else ScarcityTables.read(db, width, height, schema)
        val minds: Map<Long, MindState> =
            if (schema < 13) emptyMap() else MindTables.read(db, width, height, schema)
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colonists ORDER BY id").use { rows ->
                while (rows.next()) {
                    val job =
                        readJob(
                            rows,
                            width,
                            height,
                            if (legacy) (if (rows.getInt("units") == 0) null else Resource.WOOD)
                            else resource(rows.getString("job_kind")),
                            schema,
                        )
                    val id = rows.getLong("id")
                    val cargo = rows.getInt("cargo")
                    people.add(
                        Colonist(
                            id,
                            rows.getString("person_name"),
                            requiredCell(rows, "position", width, height),
                            ColonySnapshot.Role.valueOf(rows.getString("role_name")),
                            if (legacy) (if (cargo == 0) null else Resource.WOOD)
                            else resource(rows.getString("cargo_kind")),
                            cargo,
                            job,
                            if (legacy) 0 else requiredInt(rows, "hunger"),
                            if (legacy) ColonySnapshot.MAX_HEALTH else requiredInt(rows, "health"),
                            paused.getOrDefault(id, Job.IDLE),
                            experience.getOrDefault(id, emptyMap()),
                            if (schema < 6) 0 else requiredInt(rows, "boldness_adjustment"),
                            if (schema < 7) 0 else requiredInt(rows, "fatigue"),
                            scarcity.forColonist(
                                id,
                                if (schema < 9) 0 else requiredInt(rows, "generosity_adjustment"),
                            ),
                            minds.getOrDefault(id, MindState.EMPTY),
                            if (schema < 21) 0 else rows.getInt("imported_wood"),
                        )
                    )
                }
            }
        }
        val foodPlots: MutableMap<Cell, FoodPlot> = TreeMap<Cell, FoodPlot>()
        if (schema >= 4) {
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT * FROM food_plots").use { rows ->
                    while (rows.next()) {
                        foodPlots.put(
                            requiredCell(rows, "cell", width, height),
                            FoodPlot(
                                FoodPlot.Kind.valueOf(rows.getString("kind")),
                                rows.getInt("growth"),
                                rows.getInt("moisture"),
                                rows.getInt("harvest_units"),
                            ),
                        )
                    }
                }
            }
        }
        if (schema < 11)
            return ColonySnapshot(trees, bushes, piles, zones, buildings, people, foodPlots, slots)
        val rocks: MutableMap<Cell, Rock> = TreeMap<Cell, Rock>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colony_rocks").use { rows ->
                while (rows.next()) {
                    rocks.put(
                        requiredCell(rows, "cell", width, height),
                        Rock(rows.getBoolean("marked"), rows.getInt("progress")),
                    )
                }
            }
        }
        val pending: MutableList<PendingReturn> = ArrayList<PendingReturn>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM pending_returns ORDER BY queue_index").use { rows ->
                while (rows.next()) {
                    pending.add(
                        PendingReturn(
                            requiredCell(rows, "cell", width, height),
                            requireNotNull(resource(rows.getString("kind"))),
                            rows.getInt("units"),
                            if (schema < 21) 0 else rows.getInt("imported_wood"),
                        )
                    )
                }
            }
        }
        val navigation = if (schema < 12) emptyMap() else {
            NavigationTables.read(db, width, height, hasMarkedSteps = schema >= 18).apply {
                if (restartTrailSearches) values.removeIf { it.search.isNotEmpty() }
            }
        }
        val pact = if (schema < 20) null else TradeTable.read(db, schema)
        val politics = if (schema >= 21) TradePoliticsTables.read(db, width, height) else {
            val departure = pact?.arrivalTick?.let { arrival ->
                buildings.firstOrNull { it.id == pact.postId }?.let { post ->
                    TradePolitics.Departure(arrival - TradePact.TRAVEL_TICKS, post.origin)
                }
            }
            TradePolitics(emptyList(), emptyList(), departure)
        }
        return ColonySnapshot(
            trees,
            bushes,
            piles,
            zones,
            buildings,
            people,
            foodPlots,
            slots,
            rocks,
            doors,
            dismantling,
            pending,
            navigation,
            if (schema < 15) emptyMap() else RelationshipTables.readRelationships(db),
            if (schema < 15) null else RelationshipTables.readConversation(db),
            if (schema < 16) emptyList() else ChronicleTables.read(db),
            if (schema < 17) emptyList() else HenTables.readHens(db, width, height),
            if (schema < 17) emptyMap() else HenTables.readForage(db, width, height),
            pact,
            politics,
        )
    }

    @Throws(SQLException::class)
    fun readJob(row: ResultSet, width: Int, height: Int, resource: Resource?, schema: Int): Job {
        val action = ColonySnapshot.Action.valueOf(row.getString("action_name"))
        val building = row.getLong("building_id")
        val source = cell(row, "source_cell", width, height)
        val destination = cell(row, "destination_cell", width, height)
        val units = row.getInt("units")
        if (schema < 6) return Job(action, building, source, destination, units, resource)
        val reason = row.getString("choice_reason")
        if (reason == null) throw SaveException("Falta el motivo de la tarea")
        return Job(
            action,
            building,
            source,
            destination,
            units,
            resource,
            JobReason.valueOf(reason),
        )
    }

    private fun name(value: Enum<*>?): String? {
        return if (value == null) null else value.name
    }

    private fun resource(name: String?): Resource? {
        return if (name == null) null else Resource.valueOf(name)
    }

    @Throws(SQLException::class)
    fun requiredInt(rows: ResultSet, column: String): Int {
        val value = rows.getInt(column)
        if (rows.wasNull()) throw SaveException("Falta el dato " + column)
        return value
    }

    fun index(cell: Cell?, width: Int): Int {
        return cell!!.y * width + cell.x
    }

    @Throws(SQLException::class)
    fun requiredCell(row: ResultSet, column: String, width: Int, height: Int): Cell =
        cell(row, column, width, height) ?: throw SaveException("Falta la casilla de $column")

    fun cell(row: ResultSet, column: String, width: Int, height: Int): Cell? {
        val value = row.getObject<Int>(column, Int::class.javaObjectType)
        if (value == null) return null
        if (value < 0 || value >= Math.multiplyExact(width, height))
            throw SaveException("Casilla inválida")
        return Cell(value % width, value / width)
    }
}
