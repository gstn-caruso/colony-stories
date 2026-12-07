package com.colonystories.desktop.hud

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.usecases.inspection.Inspection.DamageEntry
import com.colonystories.usecases.inspection.Inspection.DamageReport

internal class DamagePanel(
    private val ui: Theme,
    scrollGutter: Float,
    private val inspectBuilding: (Long) -> Unit,
) {
    private data class Row(val id: Long, val title: String, val condition: String, val status: String, val color: String)

    private val content = Table().top().padRight(scrollGutter)
    val scroll = ui.verticalScroll(content)
    private val summary = label("", Theme.WHITE)
    private val rows = Table().top()
    private var displayedRows: List<Row>? = null

    init {
        val overview = ui.panel(Theme.ROW).pad(8f, 9f, 8f, 9f)
        overview.add(summary).growX()
        content.add(overview).growX().padBottom(8f).row()
        content.add(rows).growX().row()
    }

    fun update(report: DamageReport) {
        val structures = if (report.completed == 0) "Todavía no hay construcciones terminadas."
            else "${report.damaged} de ${report.completed} construcciones con desgaste\n${report.needsRepair} para reparar"
        val overview = "$structures\nCasillas de sendero por mantener · ${report.trailCellsToMaintain}"
        if (!overview.contentEquals(summary.text)) summary.setText(overview)
        val current = report.entries.map(::row)
        if (current == displayedRows) return
        displayedRows = current
        rows.clear()
        for (entry in current) {
            val card = ui.panel(Theme.ROW).pad(7f, 9f, 7f, 9f)
            val text = Table().left()
            text.add(label(entry.title, Theme.WHITE)).growX().row()
            text.add(label(entry.status, entry.color)).growX().padTop(2f)
            card.add(text).growX().padRight(6f)
            card.add(ui.label("Estado · ${entry.condition}", ui.small, entry.color)).padRight(8f)
            card.add(ui.compactButton("Ver", false) { inspectBuilding(entry.id) }).height(30f)
            rows.add(card).growX().padBottom(4f).row()
        }
    }

    private fun row(entry: DamageEntry): Row {
        val site = entry.site
        val status = when {
            entry.underAttack -> "Bajo ataque"
            entry.dismantling -> "En desmontaje"
            site.progress > 0 -> "En reparación"
            site.condition == 0 -> "Daño total"
            site.needsRepair() -> "Necesita reparación"
            else -> "Desgaste leve"
        }
        val color = when {
            entry.underAttack || site.condition == 0 -> Theme.ALERT
            !entry.dismantling && site.needsRepair() -> Theme.GOLD
            else -> Theme.SOFT
        }
        val unitsPerPercent = ColonySnapshot.FULL_CONDITION / 100
        val condition = if (site.condition in 1 until unitsPerPercent) "<1 %" else "${site.condition / unitsPerPercent} %"
        val cell = site.origin
        return Row(site.id, "${site.definition.label} · (${cell.x}, ${cell.y})", condition, status, color)
    }

    private fun label(text: String, color: String): Label =
        ui.label(text, ui.small, color).apply { setWrap(true) }
}
