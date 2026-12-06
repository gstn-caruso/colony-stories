package com.colonystories.desktop.art

import com.colonystories.simulation.colony.ColonySnapshot
import java.time.LocalDate

internal enum class SettlerDress {
    CIVILIAN, CHILD, MILITARY;

    companion object {
        fun forResident(colony: ColonySnapshot, id: Long, date: LocalDate): SettlerDress = when {
            !colony.population.adult(id, date) -> CHILD
            id in colony.army.recruits -> MILITARY
            else -> CIVILIAN
        }
    }
}
