package com.colonystories.persistence.h2.jdbc

import com.colonystories.simulation.map.Cell
import com.colonystories.usecases.saves.SaveException
import java.sql.ResultSet
import java.sql.SQLException

/** Interpreta campos JDBC compartidos por las tablas, incluidos los índices lineales del mapa. */
internal object Columns {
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
