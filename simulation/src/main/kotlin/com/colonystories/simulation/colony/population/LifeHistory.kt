package com.colonystories.simulation.colony.population

import com.colonystories.simulation.colony.ColonySnapshot.Gender
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.StatefulRandom
import java.time.LocalDate

enum class LifeStage(val from: Int, val label: String) {
    INFANT(0, "Lactancia"), TODDLER(1, "Primera infancia"), CHILD(6, "Niñez escolar"),
    TEEN(13, "Adolescencia"), ADULT(18, "Adultez"), ELDER(65, "Vejez");

    companion object {
        fun at(age: Int) = entries.last { age >= it.from }
    }
}

data class LifeEvent(val date: LocalDate?, val kind: Kind, val relative: Long? = null, val stage: LifeStage? = null) {
    enum class Kind(val label: String) {
        BIRTH("Nacimiento"), ARRIVAL("Llegada a la colonia"), STAGE("Cambio de etapa"),
        MARRIAGE("Matrimonio"), CHILD("Nacimiento de su hijo/a"), WIDOWED("Viudez"),
        DEATH("Fallecimiento"), BURIAL("Entierro")
    }
}

data class Grave(val cemetery: Long, val slot: Int) {
    init { require(slot in 0..5) }
}

data class Deceased(
    val name: String, val gender: Gender, val resident: Population.Resident,
    val experience: Map<Role, Int>, val military: Boolean, val deathTick: Long,
    val location: Cell, val grave: Grave? = null, val carrier: Long? = null,
    val carrying: Boolean = false, val buriedOn: LocalDate? = null,
)

object LifeSpan {
    fun founderAge(seed: Long, id: Long) = 24 + StatefulRandom(seed + id).nextInt(11)
    fun deathAge(seed: Long, id: Long) = 75 + StatefulRandom(seed.inv() + id).nextInt(16)
}
