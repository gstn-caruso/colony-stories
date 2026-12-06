package com.colonystories.persistence.h2.jdbc

import java.sql.Connection

/** Compara filas por su clave y aplica los cambios en el orden de sus dependencias. */
internal class RowChanges {
    private val tables = mutableListOf<Table>()

    fun table(name: String, key: String, fields: String, releaseOn: String = ""): Table =
        Table(name, columns(key), columns(fields), columns(releaseOn)).also(tables::add)

    fun apply(db: Connection, existing: Boolean) {
        val edits = tables.map { it.compare(db, existing) }
        // Release unique slots and their incoming references before assigning new locations.
        for (edit in edits.asReversed()) edit.table.delete(db, edit.released)
        for (edit in edits) edit.table.merge(db, edit.changed)
        for (edit in edits.asReversed()) edit.table.delete(db, edit.removed)
    }

    private fun columns(names: String): List<String> =
        if (names.isBlank()) emptyList() else names.split(',').map(String::trim)

    internal class Table(
        private val name: String,
        private val keys: List<String>,
        fields: List<String>,
        releaseOn: List<String>,
    ) {
        private val columns = keys + fields
        private val releaseIndexes = releaseOn.map { columns.indexOf(it).also { index -> check(index >= 0) } }
        private val desired = LinkedHashMap<List<Any?>, List<Any?>>()

        fun add(vararg values: Any?) {
            require(values.size == columns.size) { "Columnas incompletas en $name" }
            val row = values.toList()
            check(desired.put(row.take(keys.size), row) == null) { "Clave repetida en $name" }
        }

        fun compare(db: Connection, existing: Boolean): Edits {
            if (!existing) return Edits(this, desired.values.toList(), emptyList(), emptyList())
            val changed = mutableListOf<List<Any?>>()
            val removed = mutableListOf<List<Any?>>()
            val released = mutableListOf<List<Any?>>()
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT ${columns.joinToString()} FROM $name").use { rows ->
                    while (rows.next()) {
                        val current = columns.indices.map { rows.getObject(it + 1) }
                        val key = current.take(keys.size)
                        val next = desired.remove(key)
                        if (next == null) {
                            if (releaseIndexes.isEmpty()) removed.add(key) else released.add(key)
                        } else if (next != current) {
                            if (releaseIndexes.any { current[it] != next[it] }) released.add(key)
                            changed.add(next)
                        }
                    }
                }
            }
            changed.addAll(desired.values)
            return Edits(this, changed, removed, released)
        }

        fun delete(db: Connection, rows: List<List<Any?>>) {
            val where = keys.joinToString(" AND ") { "$it = ?" }
            batch(db, "DELETE FROM $name WHERE $where", rows)
        }

        fun merge(db: Connection, rows: List<List<Any?>>) {
            val placeholders = columns.joinToString { "?" }
            batch(db, "MERGE INTO $name (${columns.joinToString()}) KEY (${keys.joinToString()}) VALUES ($placeholders)", rows)
        }

        private fun batch(db: Connection, sql: String, rows: List<List<Any?>>) {
            if (rows.isEmpty()) return
            db.prepareStatement(sql).use { statement ->
                for (row in rows) {
                    row.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }
    }

    internal data class Edits(
        val table: Table,
        val changed: List<List<Any?>>,
        val removed: List<List<Any?>>,
        val released: List<List<Any?>>,
    )
}
