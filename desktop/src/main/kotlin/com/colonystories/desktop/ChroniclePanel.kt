package com.colonystories.desktop

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.simulation.ChronicleEntry
import com.colonystories.simulation.Relationship.FoodGesture.Kind
import com.colonystories.simulation.TradePolitics
import com.colonystories.simulation.WorldCalendar
import com.colonystories.simulation.WorldSnapshot
import java.time.format.DateTimeFormatter

internal class ChroniclePanel(private val ui: Theme, back: () -> Unit) {
    val panel = ui.hudPanel(Theme.PANEL)
    private val rows = Table().top().padRight(10f)
    val scroll = ScrollPane(rows, ScrollPane.ScrollPaneStyle().apply {
        vScroll = ui.fill(Theme.DARK).apply { minWidth = 4f }
        vScrollKnob = ui.fill(Theme.SOFT).apply { minWidth = 4f }
    })
    private var displayed: List<ChronicleEntry>? = null
    private var displayedPolitics: TradePolitics? = null

    private data class Entry(val tick: Long, val text: String, val detail: String? = null)

    init {
        panel.pad(12f)
        val heading = Table()
        heading.add(ui.label("Crónica", ui.hudTitle, Theme.WHITE)).left().expandX()
        heading.add(ui.compactButton("Volver", false, back)).height(30f)
        panel.add(heading).growX().padBottom(10f).row()
        scroll.setScrollingDisabled(true, false)
        scroll.setScrollbarsOnTop(true)
        scroll.setFadeScrollBars(false)
        panel.add(scroll).grow()
    }

    fun update(snapshot: WorldSnapshot) {
        val colony = checkNotNull(snapshot.colony)
        val entries = colony.chronicle
        val politics = colony.tradePolitics
        if (entries == displayed && politics == displayedPolitics) return
        displayed = entries
        displayedPolitics = politics
        val names = colony.colonists.associate { it.id to it.name }
        rows.clearChildren()
        val history = entries.asReversed().map { entry ->
            val actor = names.getValue(entry.actorId)
            val other = names.getValue(entry.otherId)
            val otherTrust = "$other en $actor ${signed(entry.otherTrustChange)}"
            val trust = when (entry) {
                is ChronicleEntry.Talk -> "$actor en $other ${signed(entry.actorTrustChange)} · $otherTrust"
                is ChronicleEntry.Food -> otherTrust
            }
            Entry(entry.tick, description(entry, actor, other), "Confianza · $trust")
        } + politics.reactions.asReversed().map { reaction ->
            Entry(reaction.tick, "${names.getValue(reaction.colonistId)} · ${reaction.description()}")
        } + politics.votes.asReversed().map { vote ->
            val result = if (vote.approved) "envío aprobado" else "envío rechazado"
            val text = "Asamblea · $result\nReserva de ${vote.reserve} raciones · ${vote.support} de ${vote.ballots.size} a favor"
            val details = vote.ballots.joinToString("\n") { ballot ->
                val stance = if (vote.reserve >= ballot.minimumReserve) "a favor" else "en contra"
                val motives = buildList {
                    add("pide al menos ${ballot.minimumReserve}")
                    if (ballot.buildingInterest) add("le importan las obras")
                    when (ballot.memory) {
                        TradePolitics.Reaction.Kind.ANGER -> add("recuerda la escasez tras el envío")
                        TradePolitics.Reaction.Kind.JOY -> add("recuerda una obra con madera importada")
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
        const val WIDTH = 390f
        const val MAX_HEIGHT = 500f
        private val DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}

internal fun TradePolitics.Reaction.description(): String = when (kind) {
    TradePolitics.Reaction.Kind.ANGER -> "Se enojó al quedarse sin ración después del envío."
    TradePolitics.Reaction.Kind.JOY -> "Se alegró al completar ${checkNotNull(building).label.lowercase()} con madera importada."
}
