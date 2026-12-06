package com.colonystories.persistence.h2

import com.colonystories.persistence.h2.content.H2InitialContent
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.saves.SaveException
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class CatalogPersistenceTest {
    @TempDir lateinit var directory: Path
    private val repository = H2SaveRepository()

    @Test
    fun readsTheCatalogFromTheSaveAndKeepsItOnLaterWrites() {
        val file = directory.resolve("catalogo.mv.db")
        val original = H2InitialContent.load()
        assertEquals(ContentCatalog.STANDARD, original)
        repository.save(file, WorldState.newColony("Claro", 42, original).snapshot())

        open(file).use { db ->
            db.createStatement().use { sql ->
                sql.executeUpdate("UPDATE catalog_buildings SET units = 2 WHERE id = 'WALL'")
                sql.executeUpdate("UPDATE catalog_scenarios SET height = 70, population = 3, rations = 9 WHERE id = 'CLEARING'")
            }
        }
        val loaded = repository.load(file)
        assertEquals(64, loaded.map.height)
        assertEquals(2, loaded.catalog.buildings.getValue(BuildingType.WALL).units)
        val founded = WorldState.newColony("Otra", 42, loaded.catalog).snapshot()
        assertEquals(70, founded.map.height)
        val settlement = checkNotNull(founded.colony)
        assertEquals(3, settlement.colonists.size)
        assertEquals(9, settlement.piles.values.sumOf { it.units })
        val restored = WorldState.restore(loaded)
        val wall = restored.colony().place(BuildingType.WALL, Cell(32, 32), 0)
        assertEquals(2, restored.colony().snapshot().buildings.single { it.id == wall }.cost())
        repository.save(file, restored.snapshot())
        assertEquals(restored.snapshot(), repository.load(file))
        assertThrows(SaveException::class.java) {
            repository.save(file, WorldState.newColony("Otro catálogo", 42, original).snapshot())
        }
        assertEquals(loaded.catalog, repository.load(file).catalog)

        open(file).use { db ->
            db.createStatement().use { it.executeUpdate("UPDATE catalog_buildings SET work = 0 WHERE id = 'WALL'") }
        }
        assertTrue(assertThrows(SaveException::class.java) { repository.load(file) }.message!!.contains("catalog_buildings, ID WALL"))
    }

    private fun open(file: Path): Connection =
        DriverManager.getConnection("jdbc:h2:file:" + file.toString().removeSuffix(".mv.db"), "sa", "")
}
