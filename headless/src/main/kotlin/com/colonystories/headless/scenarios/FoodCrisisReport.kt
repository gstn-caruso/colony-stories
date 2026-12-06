package com.colonystories.headless.scenarios

import com.colonystories.headless.scenarios.FoodCrisis.Branch
import com.colonystories.headless.scenarios.FoodCrisis.Comparison
import com.colonystories.simulation.colonists.food.RationDecision.Status
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.social.ChronicleEntry
import com.colonystories.simulation.colony.social.Relationship.FoodGesture.Kind
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.world.WorldCalendar
import java.nio.file.Files
import java.nio.file.Path
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.io.path.writeText

internal object FoodCrisisReport {
    private val dateFormat = DateTimeFormatter.ofPattern("d 'de' MMMM 'del año' u", Locale.forLanguageTag("es-AR"))
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    private val placeholder = Regex("\\{\\{([A-Z_]+)}}")

    fun write(comparison: Comparison, reportRoot: Path): Path {
        val (control, intervention) = comparison
        val first = control.frames.first()
        val names = first.colony!!.colonists.map { it.name }
        val harvest = checkNotNull(control.harvest)
        val fields = mapOf(
            "SEED" to comparison.seed.toString(),
            "LAST_TICK" to comparison.lastTick.toString(),
            "FROST_TICK" to comparison.frostTick.toString(),
            "CHECKPOINT" to comparison.checkpointTick.toString(),
            "FROST_DATE" to stamp(comparison.frostTick, comparison.seed).html(),
            "LOW" to first.calendar().day.low.toString().replace('-', '−'),
            "LOST_CROP" to comparison.initialPlantedUnits.toString(),
            "HARVEST" to harvest.rations.toString(),
            "CONTROL_EVENTS" to timeline(control, comparison.seed),
            "INTERVENTION_EVENTS" to timeline(intervention, comparison.seed, comparison.designationTick),
            "RESULT_ROWS" to resultRows("Sin designación", control) + resultRows("Con designación", intervention),
            "DATA_ROWS" to dataRows(control, intervention, names),
            "FIRST_NAME" to names[0].html(),
            "SECOND_NAME" to names[1].html(),
            "CRITICAL_HUNGER" to ColonySnapshot.HUNGER_CRITICAL.toString(),
            "MAX_HUNGER" to ColonySnapshot.MAX_HUNGER.toString(),
        )
        val template = checkNotNull(javaClass.getResource("/food-crisis-report.html")) { "Falta la plantilla de la crónica." }
        val report = placeholder.replace(template.readText(Charsets.UTF_8)) { fields.getValue(it.groupValues[1]) }
        val directory = Files.createTempDirectory(Files.createDirectories(reportRoot), "corrida-")
        return directory.resolve("cronica.html").also { it.writeText(report) }
    }

    private data class Event(val tick: Long, val text: String)

    private fun timeline(branch: Branch, seed: Long, designationTick: Long? = null): String {
        val events = mutableListOf<Event>()
        val mealsByTick = branch.meals.groupBy { it.tick }
        val firstForager = branch.frames.firstOrNull { frame ->
            frame.colony!!.colonists.any { it.job.reason == JobReason.FOOD_SHORTAGE }
        }
        if (firstForager != null) {
            val person = firstForager.colony!!.colonists.first { it.job.reason == JobReason.FOOD_SHORTAGE }
            events.add(Event(firstForager.tick, "${person.name} salió a buscar comida al quedarse sin una ración accesible."))
        }
        for (frame in branch.frames) {
            val colony = checkNotNull(frame.colony)
            val people = colony.colonists.associateBy { it.id }
            for (person in people.values) {
                val decision = person.scarcity.lastDecision
                if (decision?.tick == frame.tick) {
                    val other = people.getValue(decision.otherId).name
                    when (decision.status) {
                        Status.KEPT -> events.add(Event(frame.tick, "${person.name} decidió quedarse con la última ración."))
                        Status.PENDING -> events.add(Event(frame.tick, "${person.name} dejó la última ración para $other."))
                        Status.SHARED, Status.CANCELLED -> Unit
                    }
                }
                if (frame.tick in person.scarcity.maximumHungerTicks) {
                    events.add(Event(frame.tick, "${person.name} llegó al hambre máxima y empezó a perder salud."))
                }
            }
            for (meal in mealsByTick[frame.tick].orEmpty()) {
                events.add(Event(frame.tick, "${meal.person} comió una ración."))
            }
            for (entry in colony.chronicle) {
                if (entry.tick != frame.tick || entry is ChronicleEntry.Milestone) continue
                val actor = people.getValue(entry.actorId).name
                val other = people.getValue(entry.otherId).name
                val description = when (entry) {
                    is ChronicleEntry.Milestone -> continue
                    is ChronicleEntry.Talk -> {
                        val outcome = if (entry.agreed) "estuvieron de acuerdo" else "discreparon"
                        "$actor y $other charlaron sobre ${entry.topic.label.lowercase()} y $outcome."
                    }
                    is ChronicleEntry.Food -> when (entry.kind) {
                        Kind.RECEIVED_RATION -> "$other comió la ración que le cedió $actor. " +
                            "El cambio en su confianza en $actor fue de ${entry.otherTrustChange} puntos."
                        Kind.WITNESSED_RATION_KEPT -> "$other vio a $actor quedarse con la última ración. " +
                            "Su confianza en $actor cambió ${entry.otherTrustChange} puntos."
                    }
                }
                events.add(Event(frame.tick, description))
            }
        }
        designationTick?.let { events.add(Event(it, "El jugador marcó el arbusto para recolectar bayas.")) }
        branch.harvest?.let { harvest ->
            events.add(Event(harvest.tick, "${harvest.person} recolectó el arbusto y dejó ${harvest.rations} raciones en el suelo."))
        }
        return events.sortedBy { it.tick }.joinToString("\n") { event ->
            "<li><span class=\"stamp\">${stamp(event.tick, seed).html()}</span><p>${event.text.html()}</p></li>"
        }
    }

    private fun stamp(tick: Long, seed: Long): String {
        val time = WorldCalendar.at(tick, seed)
        return "${dateFormat.format(time.day.date)} · ${timeFormat.format(time.time)} · tick $tick"
    }

    private fun resultRows(title: String, branch: Branch): String =
        branch.frames.last().colony!!.colonists.joinToString("\n") { person ->
            val meals = branch.meals.count { it.person == person.name }
            "<tr><td>${title.html()}</td><th scope=\"row\">${person.name.html()}</th>" +
                "<td>$meals</td><td>${person.hunger}</td><td>${person.health}</td></tr>"
        }

    private fun dataRows(control: Branch, intervention: Branch, names: List<String>): String =
        control.frames.zip(intervention.frames).joinToString("\n") { (plain, marked) ->
            val plainColony = checkNotNull(plain.colony)
            val markedColony = checkNotNull(marked.colony)
            val plainHunger = plainColony.colonists.associate { it.name to it.hunger }
            val markedHunger = markedColony.colonists.associate { it.name to it.hunger }
            val columns = buildList {
                add(plainColony.foodPlots.values.sumOf { it.units })
                add(groundRations(plainColony))
                add(groundRations(markedColony))
                for (name in names) {
                    add(plainHunger.getValue(name))
                    add(markedHunger.getValue(name))
                }
            }
            columns.joinToString("", "<tr><th scope=\"row\">${plain.tick}</th>", "</tr>") { "<td>$it</td>" }
        }

    private fun groundRations(colony: ColonySnapshot): Int =
        colony.piles.values.filter { it.resource == Resource.FOOD }.sumOf { it.units }

    private fun String.html(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
