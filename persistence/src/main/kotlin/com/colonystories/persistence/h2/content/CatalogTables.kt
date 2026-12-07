package com.colonystories.persistence.h2.content

import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.content.ContentCatalog.*
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Terrain
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import org.h2.tools.RunScript

/** Reconstruye las definiciones del dominio desde las tablas que acompañan cada partida. */
internal object CatalogTables {
    const val CONTENT_VERSION = 1

    fun original(version: Int): ContentCatalog {
        val script = checkNotNull(javaClass.getResourceAsStream("/content-v$version.sql"))
        return DriverManager.getConnection("jdbc:h2:mem:", "sa", "").use { db ->
            create(db)
            script.bufferedReader().use { RunScript.execute(db, it) }
            read(db)
        }
    }

    fun create(db: Connection) {
        val tables = linkedMapOf(
            "terrain" to "movement INT NOT NULL",
            "items" to "label VARCHAR NOT NULL, stack_limit INT NOT NULL, carry_limit INT NOT NULL",
            "buildings" to """label VARCHAR NOT NULL, width INT NOT NULL, height INT NOT NULL,
                material VARCHAR NOT NULL REFERENCES catalog_items(id), units INT NOT NULL, work INT NOT NULL""",
            "resources" to "work INT NOT NULL, yield_units INT NOT NULL",
            "crops" to "label VARCHAR NOT NULL, growth INT NOT NULL, moisture INT NOT NULL, yield_units INT NOT NULL",
            "professions" to "label VARCHAR NOT NULL",
            "species" to "per_coop INT NOT NULL, start_hunger INT NOT NULL",
            "scenarios" to """width INT NOT NULL, height INT NOT NULL, population INT NOT NULL,
                rations INT NOT NULL, bush_radius INT NOT NULL""",
        )
        db.createStatement().use { sql ->
            for ((table, columns) in tables) {
                sql.execute("CREATE TABLE IF NOT EXISTS catalog_$table (id VARCHAR PRIMARY KEY, $columns)")
            }
        }
    }

    fun clear(db: Connection) {
        db.createStatement().use { sql ->
            for (table in listOf("buildings", "resources", "crops", "professions", "species", "scenarios", "terrain", "items")) {
                sql.executeUpdate("DELETE FROM catalog_$table")
            }
        }
    }

    fun write(db: Connection, catalog: ContentCatalog) {
        writeRows(db, "terrain", catalog.terrain.map { (id, ticks) -> listOf(id.name, ticks) })
        writeRows(db, "items", catalog.items.map { (id, rule) -> listOf(id.name, rule.label, rule.stackLimit, rule.carryLimit) })
        writeRows(db, "buildings", catalog.buildings.map { (id, rule) ->
            listOf(id.name, rule.label, rule.width, rule.height, rule.material.name, rule.units, rule.work)
        })
        writeRows(db, "resources", catalog.deposits.map { (id, rule) -> listOf(id.name, rule.work, rule.yield) })
        writeRows(db, "crops", catalog.crops.map { (id, rule) ->
            listOf(id.name, rule.label, rule.growth, rule.moisture, rule.yield)
        })
        writeRows(db, "professions", catalog.professions.map { (id, label) -> listOf(id.name, label) })
        writeRows(db, "species", listOf(listOf("HEN", catalog.hens.perCoop, catalog.hens.startHunger)))
        writeRows(db, "scenarios", catalog.scenarios.map { (id, rule) ->
            listOf(id.name, rule.width, rule.height, rule.population, rule.rations, rule.extraBushRadius)
        })
    }

    private fun writeRows(db: Connection, table: String, rows: List<List<Any>>) {
        val parameters = rows.first().joinToString(",") { "?" }
        db.prepareStatement("INSERT INTO catalog_$table VALUES ($parameters)").use { sql ->
            for (row in rows) {
                row.forEachIndexed { index, value -> sql.setObject(index + 1, value) }
                sql.addBatch()
            }
            sql.executeBatch()
        }
    }

    fun addPopulationDefinitions(db: Connection) =
        addDefinitions(db, listOf(BuildingType.FAMILY_HOME, BuildingType.SCHOOL), Role.TEACH)

    fun addRepairDefinitions(db: Connection) =
        addDefinitions(db, listOf(BuildingType.REPAIR_WORKSHOP), Role.REPAIR)

    fun addCemetery(db: Connection) = addDefinitions(db, listOf(BuildingType.CEMETERY))

    fun addDirtFloor(db: Connection) = addDefinitions(db, listOf(BuildingType.DIRT_FLOOR))

    private fun addDefinitions(db: Connection, buildings: List<BuildingType>, role: Role? = null) {
        val insertBuilding = "INSERT INTO catalog_buildings SELECT ?, ?, ?, ?, ?, ?, ? " +
            "WHERE NOT EXISTS (SELECT 1 FROM catalog_buildings WHERE id = ?)"
        db.prepareStatement(insertBuilding).use { sql ->
            for (type in buildings) {
                listOf(type.name, type.label, type.width, type.height, type.material.name, type.materialUnits, type.work, type.name)
                    .forEachIndexed { index, value -> sql.setObject(index + 1, value) }
                sql.addBatch()
            }
            sql.executeBatch()
        }
        if (role == null) return
        db.prepareStatement("INSERT INTO catalog_professions SELECT ?, ? " +
            "WHERE NOT EXISTS (SELECT 1 FROM catalog_professions WHERE id = ?)").use { sql ->
            sql.setString(1, role.name)
            sql.setString(2, role.label)
            sql.setString(3, role.name)
            sql.executeUpdate()
        }
    }

    fun read(
        db: Connection,
        allowLegacyDefinitions: Boolean = false,
        allowLegacyRepairs: Boolean = false,
        allowLegacyCemetery: Boolean = false,
        allowLegacyFloors: Boolean = false,
    ): ContentCatalog = try {
        ContentCatalog(
            readRows(db, "terrain", Terrain::valueOf) { it.getInt("movement") },
            readRows(db, "buildings", BuildingType::valueOf) {
                BuildingDefinition(
                    it.getString("label"), it.getInt("width"), it.getInt("height"),
                    Resource.valueOf(it.getString("material")), it.getInt("units"), it.getInt("work"),
                )
            }.let {
                val legacyBuildings = buildList {
                    if (allowLegacyDefinitions) addAll(listOf(BuildingType.FAMILY_HOME, BuildingType.SCHOOL))
                    if (allowLegacyRepairs) add(BuildingType.REPAIR_WORKSHOP)
                    if (allowLegacyCemetery) add(BuildingType.CEMETERY)
                    if (allowLegacyFloors) add(BuildingType.DIRT_FLOOR)
                }
                it + legacyBuildings.filterNot(it::containsKey).associateWith(BuildingType::definition)
            },
            readRows(db, "resources", Deposit::valueOf) { DepositDefinition(it.getInt("work"), it.getInt("yield_units")) },
            readRows(db, "crops", FoodPlot.Kind::valueOf) {
                CropDefinition(it.getString("label"), it.getInt("growth"), it.getInt("moisture"), it.getInt("yield_units"))
            },
            readRows(db, "items", Resource::valueOf) {
                ItemDefinition(it.getString("label"), it.getInt("stack_limit"), it.getInt("carry_limit"))
            },
            readRows(db, "professions", Role::valueOf) { it.getString("label") }.let {
                val legacyRoles = buildList {
                    if (allowLegacyDefinitions) add(Role.TEACH)
                    if (allowLegacyRepairs) add(Role.REPAIR)
                }
                it + legacyRoles.filterNot(it::containsKey).associateWith { role -> role.label }
            },
            readRows(db, "species", { id -> require(id == "HEN"); id }) {
                HenDefinition(it.getInt("per_coop"), it.getInt("start_hunger"))
            }["HEN"] ?: throw SaveException("Falta la definición en catalog_species, ID HEN"),
            readRows(db, "scenarios", Scenario::valueOf) {
                ScenarioDefinition(
                    it.getInt("width"), it.getInt("height"), it.getInt("population"), it.getInt("rations"), it.getInt("bush_radius"),
                )
            },
        )
    } catch (failure: IllegalArgumentException) {
        throw SaveException(checkNotNull(failure.message), failure)
    }

    private fun <K, V> readRows(
        db: Connection, table: String, key: (String) -> K, decode: (ResultSet) -> V,
    ): Map<K, V> = buildMap {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM catalog_$table").use { rows ->
                while (rows.next()) {
                    val id = rows.getString("id")
                    try {
                        put(key(id), decode(rows))
                    } catch (failure: IllegalArgumentException) {
                        throw SaveException("Definición inválida en catalog_$table, ID $id", failure)
                    } catch (failure: SQLException) {
                        throw SaveException("Definición inválida en catalog_$table, ID $id", failure)
                    }
                }
            }
        }
    }
}
