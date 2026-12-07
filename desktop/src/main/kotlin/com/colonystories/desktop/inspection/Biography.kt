package com.colonystories.desktop.inspection

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.population.LifeStage
import com.colonystories.simulation.world.WorldCalendar
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal object Biography {
    val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")

    fun describe(colony: ColonySnapshot, id: Long, today: LocalDate): String {
        val dead = colony.population.deceased[id]
        val resident = dead?.resident ?: colony.population.residents.getValue(id)
        val date = dead?.let { WorldCalendar.date(it.deathTick) } ?: today
        val age = resident.ageOn(date)
        val experience = dead?.experience ?: colony.colonists.first { it.id == id }.experience
        return buildString {
            appendLine("$age años · ${LifeStage.at(age).label}")
            appendLine("Nacimiento · ${dateFormat.format(resident.bornOn)}")
            appendLine("Escolaridad · ${resident.lessonTicks} ticks de clase")
            appendLine("Experiencia civil · " + experience.entries.sortedBy { it.key.ordinal }
                .joinToString { "${it.key.label} ${it.value}" }.ifEmpty { "sin experiencia" })
            appendLine()
            for (event in colony.population.histories[id].orEmpty()) {
                append(event.date?.format(dateFormat) ?: "Fecha desconocida")
                append(" · ").append(event.stage?.label ?: event.kind.label)
                event.relative?.let { append(" · ").append(colony.residentName(it)) }
                appendLine()
            }
            if (dead != null && dead.buriedOn == null) append("Entierro pendiente")
        }.trimEnd()
    }
}
