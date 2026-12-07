package com.colonystories.persistence.h2.colony.construction

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import java.sql.Connection
import java.sql.Statement

/** Persiste la obra, su condición, su ocupación y el estado de sus puertas. */
internal object StructureTables {
    data class State(
        val buildings: List<Building>,
        val doors: Map<Long, DoorState>,
        val dismantling: Map<Long, Int>,
    )

    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS buildings (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                id BIGINT PRIMARY KEY, kind VARCHAR NOT NULL, origin INTEGER NOT NULL,
                rotation INTEGER NOT NULL, complete BOOLEAN NOT NULL, progress INTEGER NOT NULL,
                condition_points INTEGER NOT NULL, owner_id BIGINT NOT NULL,
                door_state VARCHAR, dismantle_progress INTEGER
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, colony: ColonySnapshot, width: Int) {
        val buildings = changes.table(
            "buildings", "id", "world_id, kind, origin, rotation, complete, progress, " +
                "condition_points, owner_id, door_state, dismantle_progress, repair_slots, teacher_slots",
        )
        for (site in colony.buildings) {
            buildings.add(
                site.id, 1, site.type.name, Columns.index(site.origin, width), site.rotation,
                site.complete, site.progress, site.condition, site.ownerId,
                colony.doors[site.id]?.name, colony.dismantling[site.id],
                if (site.type == BuildingType.REPAIR_WORKSHOP) site.workplaceSlots else 0,
                if (site.type == BuildingType.SCHOOL) site.workplaceSlots else 0,
            )
        }
    }

    fun addWorkplaceSlots(sql: Statement) {
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS repair_slots INT DEFAULT 0 NOT NULL")
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS teacher_slots INT DEFAULT 0 NOT NULL")
    }

    fun read(
        db: Connection,
        width: Int,
        height: Int,
        catalog: ContentCatalog,
        materials: Map<Long, ItemStack>,
        hasRepairWorkshops: Boolean,
        hasSchoolStaff: Boolean,
    ): State {
        val buildings = mutableListOf<Building>()
        val doors = sortedMapOf<Long, DoorState>()
        val dismantling = sortedMapOf<Long, Int>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM buildings ORDER BY id").use { rows ->
                while (rows.next()) {
                    val id = rows.getLong("id")
                    val type = BuildingType.valueOf(rows.getString("kind"))
                    val stack = materials[id]
                    val site = Building(
                        id,
                        type,
                        Columns.requiredCell(rows, "origin", width, height),
                        rows.getInt("rotation"),
                        rows.getBoolean("complete"),
                        stack?.units ?: 0,
                        rows.getInt("progress"),
                        rows.getInt("condition_points"),
                        rows.getLong("owner_id"),
                        stack?.importedWood ?: 0,
                        catalog.buildings.getValue(type),
                        stack?.id ?: 0,
                        when {
                            type == BuildingType.REPAIR_WORKSHOP && hasRepairWorkshops -> rows.getInt("repair_slots")
                            type == BuildingType.SCHOOL && hasSchoolStaff -> rows.getInt("teacher_slots")
                            else -> 0
                        },
                    )
                    require(stack == null || site.material() == stack.resource) { "Material inválido en la obra $id" }
                    buildings.add(site)
                    rows.getString("door_state")?.let { doors[id] = DoorState.valueOf(it) }
                    rows.getObject("dismantle_progress", Int::class.javaObjectType)?.let { dismantling[id] = it }
                }
            }
        }
        return State(buildings, doors, dismantling)
    }
}
