package com.colonystories.persistence.h2.colony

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

    fun write(db: Connection, colony: ColonySnapshot, width: Int) {
        db.prepareStatement(
            """
            INSERT INTO buildings(world_id, id, kind, origin, rotation, complete, progress,
                                  condition_points, owner_id, door_state, dismantle_progress)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { row ->
            for (site in colony.buildings) {
                row.setLong(1, site.id)
                row.setString(2, site.type.name)
                row.setInt(3, Columns.index(site.origin, width))
                row.setInt(4, site.rotation)
                row.setBoolean(5, site.complete)
                row.setInt(6, site.progress)
                row.setInt(7, site.condition)
                row.setLong(8, site.ownerId)
                row.setString(9, colony.doors[site.id]?.name)
                row.setObject(10, colony.dismantling[site.id])
                row.addBatch()
            }
            row.executeBatch()
        }
    }

    fun read(
        db: Connection,
        width: Int,
        height: Int,
        catalog: ContentCatalog,
        materials: Map<Long, ItemStack>,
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
