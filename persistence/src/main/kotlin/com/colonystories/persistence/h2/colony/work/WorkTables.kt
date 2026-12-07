package com.colonystories.persistence.h2.colony.work

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Statement

/** Vincula las tareas y reservas activas a sus colonos, obras y pilas de origen. */
internal object WorkTables {
    private val tasks = allowedActions(Action.IDLE, Action.PICK_UP)
    private val steps = allowedActions(Action.IDLE)

    private fun allowedActions(vararg excluded: Action): String =
        Action.entries.filterNot { it in excluded }.joinToString(", ") { "'${it.name}'" }

    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS work_assignments (
                    colonist_id BIGINT REFERENCES colonists(id) ON DELETE CASCADE,
                    suspended BOOLEAN NOT NULL,
                    task VARCHAR NOT NULL CONSTRAINT work_assignments_task CHECK (task IN ($tasks)),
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
                    step VARCHAR NOT NULL CONSTRAINT action_plans_step CHECK (step IN ($steps)),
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
                    FOREIGN KEY (pickup_cell, pile_id) REFERENCES stack_locations(ground_cell, stack_id) ON DELETE CASCADE,
                    CHECK ((pile_id IS NULL) = (pickup_cell IS NULL)),
                    CHECK ((kind IS NULL) = (units = 0))
                )
                """.trimIndent(),
            )
        }
    }

    fun allowTrailRepairs(sql: Statement) {
        sql.execute("ALTER TABLE work_assignments ADD CONSTRAINT IF NOT EXISTS work_assignments_task CHECK (task IN ($tasks))")
        sql.execute("ALTER TABLE action_plans ADD CONSTRAINT IF NOT EXISTS action_plans_step CHECK (step IN ($steps))")
        val previousChecks = sql.executeQuery(
            """
            SELECT t.table_name, t.constraint_name FROM information_schema.table_constraints t
            JOIN information_schema.check_constraints c ON c.constraint_catalog = t.constraint_catalog
                AND c.constraint_schema = t.constraint_schema AND c.constraint_name = t.constraint_name
            WHERE t.table_schema = 'PUBLIC' AND t.table_name IN ('WORK_ASSIGNMENTS', 'ACTION_PLANS')
                AND c.check_clause LIKE '%DISMANTLE%' AND c.check_clause NOT LIKE '%REPAIR_TRAIL%'
            """.trimIndent(),
        ).use { rows ->
            buildList { while (rows.next()) add(rows.getString("table_name") to rows.getString("constraint_name")) }
        }
        for ((table, name) in previousChecks) {
            sql.execute("ALTER TABLE $table DROP CONSTRAINT \"${name.replace("\"", "\"\"")}\"")
        }
    }

    fun collect(changes: RowChanges, people: List<Colonist>, width: Int) {
        val assignments = changes.table("work_assignments", "colonist_id, suspended", "task, site_id, reason, infant_id")
        val plans = changes.table(
            "action_plans", "colonist_id, suspended", "step, source_cell, destination_cell, requested_units, kind, remembered_stack",
        )
        val reservations = changes.table(
            "work_reservations", "colonist_id", "pickup_cell, pile_id, storage_cell, stand_cell, site_id, units, kind",
            releaseOn = "pickup_cell, pile_id",
        )
        for (person in people) {
            collectJob(assignments, plans, person.id, false, person.job, width)
            collectJob(assignments, plans, person.id, true, person.pausedJob, width)
            person.job.reservation()?.let {
                reservations.add(person.id, it.pickup.index(width), it.stackId.nonzero(), it.storage.index(width),
                    it.stand.index(width), it.buildingId.nonzero().takeUnless { person.job.reason == JobReason.INFANT_CARE }, it.units, it.resource?.name)
            }
        }
    }

    private fun collectJob(
        assignments: RowChanges.Table,
        plans: RowChanges.Table,
        owner: Long,
        suspended: Boolean,
        job: Job,
        width: Int,
    ) {
        if (job == Job.IDLE) return
        val infant = job.buildingId.takeIf { job.reason == JobReason.INFANT_CARE }
        assignments.add(owner, suspended, job.assignment.task.name, job.buildingId.nonzero().takeIf { infant == null }, job.reason.name, infant)
        plans.add(owner, suspended, job.plan.step.name, job.plan.source.index(width), job.plan.destination.index(width),
            job.units, job.resource?.name, job.sourceStackId.nonzero())
    }

    data class State(val jobs: Map<Long, Job>, val paused: Map<Long, Job>)

    fun read(db: Connection, width: Int, height: Int, hasLifeHistory: Boolean): State {
        val jobs = mutableMapOf<Long, Job>()
        val paused = mutableMapOf<Long, Job>()
        db.createStatement().use { sql ->
            sql.executeQuery(
                """
                SELECT * FROM work_assignments LEFT JOIN action_plans USING (colonist_id, suspended)
                """.trimIndent(),
            ).use { rows ->
                while (rows.next()) {
                    val job = Job(
                        Action.valueOf(rows.getString("step") ?: throw SaveException("Falta el plan de acciones")),
                        if (hasLifeHistory && rows.getString("reason") == JobReason.INFANT_CARE.name) rows.getLong("infant_id") else rows.getLong("site_id"),
                        Columns.cell(rows, "source_cell", width, height),
                        Columns.requiredCell(rows, "destination_cell", width, height),
                        rows.getInt("requested_units"), rows.resource(), JobReason.valueOf(rows.getString("reason")),
                        rows.getLong("remembered_stack"),
                    )
                    require(rows.getString("task") == job.assignment.task.name) { "Asignación y acción incompatibles" }
                    val assignments = if (rows.getBoolean("suspended")) paused else jobs
                    assignments[rows.getLong("colonist_id")] = job
                }
            }
            val expected = jobs.mapNotNull { (owner, job) -> job.reservation()?.let { owner to it } }.toMap()
            val saved = mutableMapOf<Long, Job.Reservation>()
            sql.executeQuery("SELECT * FROM work_reservations").use { rows ->
                while (rows.next()) {
                    saved[rows.getLong("colonist_id")] = Job.Reservation(
                        Columns.cell(rows, "pickup_cell", width, height), rows.getLong("pile_id"),
                        Columns.cell(rows, "storage_cell", width, height),
                        Columns.cell(rows, "stand_cell", width, height),
                        jobs[rows.getLong("colonist_id")]?.takeIf { hasLifeHistory && it.reason == JobReason.INFANT_CARE }?.buildingId
                            ?: rows.getLong("site_id"), rows.getInt("units"), rows.resource(),
                    )
                }
            }
            require(saved == expected) { "Las reservas guardadas no coinciden con las acciones activas" }
        }
        return State(jobs, paused)
    }

    private fun Cell?.index(width: Int): Int? = this?.let { Columns.index(it, width) }
    private fun Long.nonzero(): Long? = takeUnless { it == 0L }
    private fun ResultSet.resource(): Resource? = getString("kind")?.let(Resource::valueOf)
}
