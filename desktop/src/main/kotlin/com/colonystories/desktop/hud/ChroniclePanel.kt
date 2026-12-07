package com.colonystories.desktop.hud

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.desktop.inspection.EMBARGO_REASON
import com.colonystories.desktop.inspection.EMBARGO_REOPENED
import com.colonystories.desktop.inspection.EMBARGO_REOPENED_EARLY
import com.colonystories.desktop.inspection.description
import com.colonystories.desktop.inspection.startDescription
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.social.ChronicleEntry
import com.colonystories.simulation.colony.social.Relationship.FoodGesture.Kind
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import java.time.format.DateTimeFormatter

internal class ChroniclePanel(private val ui: Theme) {
    private val rows = Table().top().padRight(10f)
    val scroll = ui.verticalScroll(rows)
    private var displayed: List<ChronicleEntry>? = null
    private var displayedPolitics: TradePolitics? = null
    private var displayedEmbargo: TradeEmbargo? = null
    private var displayedConflict: List<TradeConflict.Event>? = null

    private data class Entry(val tick: Long, val text: String, val detail: String? = null)

    fun update(snapshot: WorldSnapshot) {
        val colony = checkNotNull(snapshot.colony)
        val entries = colony.chronicle
        val politics = colony.tradePolitics
        val embargo = colony.tradeRelations.embargo
        val conflict = colony.tradeRelations.conflict.history
        if (entries == displayed && politics == displayedPolitics && embargo == displayedEmbargo && conflict == displayedConflict) return
        displayed = entries
        displayedPolitics = politics
        displayedEmbargo = embargo
        displayedConflict = conflict
        val names = colony.colonists.associate { it.id to it.name } + colony.population.deceased.mapValues { it.value.name }
        rows.clear()
        val embargoHistory = buildList {
            if (embargo != null) {
                if (embargo.reopened) {
                    val message = if (embargo.earlyReopenedAt == null) EMBARGO_REOPENED else EMBARGO_REOPENED_EARLY
                    add(Entry(embargo.actualReopening, message))
                }
                embargo.outcome?.let { add(Entry(it.tick, it.description())) }
                add(Entry(embargo.startedAt, embargo.startDescription(), EMBARGO_REASON))
            }
        }
        val history = embargoHistory + conflict.asReversed().filter { it.kind != TradeConflict.Event.Kind.MILITARY_VICTORY }.map { Entry(it.tick, it.description()) } + entries.asReversed().map { entry ->
            val actor = names[entry.actorId].orEmpty()
            if (entry is ChronicleEntry.Milestone) return@map Entry(entry.tick, description(entry, actor, ""))
            val other = names.getValue(entry.otherId)
            val otherTrust = "$other en $actor ${signed(entry.otherTrustChange)}"
            val trust = when (entry) {
                is ChronicleEntry.Talk -> "$actor en $other ${signed(entry.actorTrustChange)} · $otherTrust"
                is ChronicleEntry.Food -> otherTrust
                is ChronicleEntry.Milestone -> error("Hito sin cambios de confianza")
            }
            Entry(entry.tick, description(entry, actor, other), "Confianza · $trust")
        } + politics.reactions.asReversed().map { reaction ->
            Entry(reaction.tick, "${names.getValue(reaction.colonistId)} · ${reaction.description()}")
        } + politics.votes.asReversed().map { vote ->
            val result = if (vote.approved) "envío aprobado" else "envío rechazado"
            val text = "Asamblea · ${vote.partner.label} · $result\n" +
                "Reserva de ${vote.reserve} raciones · ${vote.support} de ${vote.ballots.size} a favor"
            val details = vote.ballots.joinToString("\n") { ballot ->
                val stance = if (vote.reserve >= ballot.minimumReserve) "a favor" else "en contra"
                val motives = buildList {
                    add("pide al menos ${ballot.minimumReserve}")
                    if (ballot.buildingInterest) add("le importan las obras")
                    if (ballot.fearsEmbargo) add("teme que Valle del Sauce suspenda el trueque")
                    when (ballot.memory) {
                        TradePolitics.Reaction.Kind.ANGER -> add("recuerda la escasez tras el envío")
                        TradePolitics.Reaction.Kind.JOY -> add("recuerda una obra con madera importada")
                        TradePolitics.Reaction.Kind.JUNCO_CONCERN -> add("le preocupa la protesta del Valle por los envíos al Junco")
                        null -> Unit
                    }
                }
                "${names.getValue(ballot.colonistId)} · $stance · ${motives.joinToString(", ")}"
            }
            Entry(vote.tick, text, details)
        }
        if (history.isEmpty()) {
            rows.add(wrapped("Todavía no hay hechos en la crónica.", Theme.SOFT)).growX().pad(8f).row()
        }
        for (entry in history.sortedByDescending(Entry::tick)) {
            val time = WorldCalendar.at(entry.tick, snapshot.generationSeed)
            val row = ui.panel(Theme.ROW).pad(8f, 10f, 8f, 10f)
            row.add(ui.label("${DATE.format(time.day.date)} · ${time.time}", ui.small, Theme.GOLD))
                .left().padBottom(3f).row()
            row.add(wrapped(entry.text, Theme.WHITE)).growX().row()
            if (entry.detail != null) {
                row.add(wrapped(entry.detail, Theme.SOFT, small = true)).growX().padTop(4f).row()
            }
            rows.add(row).growX().padBottom(6f).row()
        }
    }

    private fun description(entry: ChronicleEntry, actor: String, other: String): String = when (entry) {
        is ChronicleEntry.Milestone -> when (entry.kind) {
            ChronicleEntry.Milestone.Kind.ARRIVAL -> "$actor llegó a la colonia."
            ChronicleEntry.Milestone.Kind.BIRTH -> "Nació $actor en la colonia."
            ChronicleEntry.Milestone.Kind.ADULTHOOD -> "$actor cumplió 18 años."
            ChronicleEntry.Milestone.Kind.MILITARY_VICTORY -> "Victoria militar · la guarnición repelió la incursión del Valle."
        }
        is ChronicleEntry.Talk -> {
            val topic = entry.topic.label.lowercase()
            val outcome = if (entry.agreed) "estuvieron de acuerdo" else "no estuvieron de acuerdo"
            "$actor y $other charlaron sobre $topic y $outcome."
        }
        is ChronicleEntry.Food -> when (entry.kind) {
            Kind.RECEIVED_RATION -> "$actor le cedió la última ración a $other y $other se la comió."
            Kind.WITNESSED_RATION_KEPT -> "$other vio cómo $actor se comió la última ración."
        }
    }

    private fun wrapped(text: String, color: String, small: Boolean = false): Label =
        ui.label(text, if (small) ui.small else ui.body, color).apply { setWrap(true) }

    private fun signed(value: Int): String = if (value > 0) "+$value" else value.toString()

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}

internal fun TradePolitics.Reaction.description(): String = when (kind) {
    TradePolitics.Reaction.Kind.ANGER -> "Se enojó al quedarse sin ración después del envío."
    TradePolitics.Reaction.Kind.JOY -> "Se alegró al completar ${checkNotNull(building).label.lowercase()} con madera importada."
    TradePolitics.Reaction.Kind.JUNCO_CONCERN -> "Le preocupa la reacción del Valle tras trabajar con un envío al Junco."
}
