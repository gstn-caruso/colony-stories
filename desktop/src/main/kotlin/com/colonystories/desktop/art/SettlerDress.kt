package com.colonystories.desktop.art

import com.colonystories.simulation.colony.ColonySnapshot
import java.time.LocalDate

internal data class SettlerDress(val age: Int, val military: Boolean) {
    companion object {
        val ages = listOf(0, 1, 3, 6, 10, 13, 16, 18, 35, 50, 65, 75, 85)

        fun forAge(age: Int, military: Boolean) = SettlerDress(ages.last { it <= age }, military && age >= 18)

        fun forResident(colony: ColonySnapshot, id: Long, date: LocalDate): SettlerDress {
            val age = colony.population.residents.getValue(id).ageOn(date)
            return forAge(age, id in colony.army.recruits)
        }
    }
}
