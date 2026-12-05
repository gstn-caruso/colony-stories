package com.colonystories.desktop

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.simulation.ChronicleEntry
import com.colonystories.simulation.Relationship.FoodGesture.Kind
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
        if (entries == displayed) return
        displayed = entries
        val names = colony.colonists.associate { it.id to it.name }
        rows.clearChildren()
        if (entries.isEmpty()) {
            rows.add(wrapped("Todavía no hay hechos en la crónica.", Theme.SOFT)).growX().pad(8f).row()
        }
        for (entry in entries.asReversed()) {
            val actor = names.getValue(entry.actorId)
            val other = names.getValue(entry.otherId)
            val time = WorldCalendar.at(entry.tick, snapshot.generationSeed)
            val row = ui.panel(Theme.ROW).pad(8f, 10f, 8f, 10f)
            row.add(ui.label("${DATE.format(time.day.date)} · ${time.time}", ui.small, Theme.GOLD))
                .left().padBottom(3f).row()
            row.add(wrapped(description(entry, actor, other), Theme.WHITE)).growX().row()
            val otherTrust = "$other en $actor ${signed(entry.otherTrustChange)}"
            val trust = when (entry) {
                is ChronicleEntry.Talk -> "$actor en $other ${signed(entry.actorTrustChange)} · $otherTrust"
                is ChronicleEntry.Food -> otherTrust
            }
            row.add(wrapped("Confianza · $trust", Theme.SOFT, small = true)).growX().padTop(4f).row()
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
