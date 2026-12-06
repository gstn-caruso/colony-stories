package com.colonystories.desktop.inspection

import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colonists.mind.MindState.Decision
import com.colonystories.simulation.colonists.mind.MindState.Trace
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.usecases.inspection.Inspection.MindReport
import com.colonystories.usecases.inspection.Inspection.RationReport
import java.time.format.DateTimeFormatter
import java.util.EnumMap

internal class DecisionInspector(
    private val ui: Theme,
    width: Float,
    private val personName: String,
    private val seed: Long,
    onTopicChange: () -> Unit,
) {
    val panel = Table().top()
    private val textWidth = width - 2 * CARD_PADDING
    private val summary = ui.panel(Theme.ROW).pad(CARD_PADDING)
    private val date = ui.label("", ui.small, Theme.GOLD)
    private val dateRow = summary.add<Label>(null).width(textWidth).left()
    private val headline = wrapped("", prominent = true)
    private val explanation = wrapped("")
    private val explanationRow: Cell<Label>
    private val technical = ui.panel(Theme.DARK).pad(CARD_PADDING)
    private val technicalRow: Cell<Table>
    private val toggle: TextButton
    private val tabs = EnumMap<Decision, TextButton>(Decision::class.java)
    private var topic = Decision.WORK
    private var expanded = false
    private var mind: MindReport? = null
    private var lastMeal: RationReport? = null
    private var shownDetails = emptyList<Pair<String, String>>()

    init {
        val topics = Table()
        topics.defaults().uniformX().growX().height(31f).padRight(4f)
        val categories = listOf(
            Decision.RATION to "Comida", Decision.WORK to "Trabajo", Decision.REST to "Descanso",
            Decision.FAMILY to "Familia", Decision.ARMY to "Ejército", Decision.SCHOOL to "Escuela",
        )
        for ((index, option) in categories.withIndex()) {
            val (decision, label) = option
            val tab = ui.compactOption(label) {
                topic = decision
                tabs.forEach { (item, button) -> button.isChecked = item == topic }
                render()
                onTopicChange()
            }
            tab.isChecked = decision == topic
            tabs[decision] = tab
            topics.add(tab)
            if (index == 2) topics.row()
        }
        panel.add(topics).width(width).padBottom(8f).row()

        dateRow.row()
        summary.add(headline).width(textWidth).row()
        explanationRow = summary.add<Label>(null).width(textWidth)
        explanationRow.row()
        panel.add(summary).width(width).row()
        toggle = ui.compactOption("Ver detalle técnico") {
            expanded = !expanded
            toggleDetails()
        }
        panel.add(toggle).width(width).height(33f).padTop(8f).row()
        technicalRow = panel.add<Table>(null).width(width)
        technicalRow.row()
    }

    fun update(meal: RationReport?, report: MindReport) {
        if (lastMeal == meal && mind == report) return
        lastMeal = meal
        mind = report
        render()
    }

    private fun toggleDetails() {
        toggle.setText(if (expanded) "Ocultar detalle técnico" else "Ver detalle técnico")
        toggle.isChecked = expanded
        technicalRow.setActor(technical.takeIf { expanded })
        technicalRow.padTop(if (expanded) 8f else 0f)
        render()
        panel.invalidateHierarchy()
    }

    private fun render() {
        val report = mind ?: return
        val meal = lastMeal.takeIf { topic == Decision.RATION }
        val trace = when (topic) {
            Decision.RATION -> if (meal == null) report.ration else meal.trace
            Decision.WORK -> report.work
            Decision.REST -> report.rest
            Decision.FAMILY -> report.family
            Decision.ARMY -> report.army
            Decision.SCHOOL -> report.school
        }
        val story = DecisionStory.read(topic, trace, meal)
        headline.setText(story.headline)
        explanation.setText(story.explanation)
        val explanationActor = explanation.takeIf { story.explanation.isNotBlank() }
        if (explanationRow.actor !== explanationActor) {
            explanationRow.setActor(explanationActor)
            explanationRow.padTop(if (explanationActor == null) 0f else 5f)
        }
        val tick = meal?.tick ?: trace?.tick
        if (tick != null) {
            val time = WorldCalendar.at(tick, seed)
            date.setText("${DATE.format(time.day.date)} · ${time.time}")
        }
        val dateActor = date.takeIf { tick != null }
        if (dateRow.actor !== dateActor) {
            dateRow.setActor(dateActor)
            dateRow.padBottom(if (dateActor == null) 0f else 4f)
        }
        if (expanded) updateTechnical(report, meal, trace)
    }

    private fun updateTechnical(report: MindReport, meal: RationReport?, trace: Trace?) {
        val profile = buildList {
            add("Compartir ${report.sharingIdeal} / 4 · Cumplir el oficio ${report.workIdeal} / 3")
            if (report.identification.isNotEmpty()) add("Identificación con ${report.identification}")
            if (report.repressed) add("Representación reprimida · guardar comida para sí")
        }
        val details = buildList {
            add("Superyó · ideal del yo" to profile.joinToString("\n"))
            if (meal != null) {
                add("Ideal de compartir al decidir" to "${meal.chooser} · ${meal.sharingIdeal} / 4")
                if (trace == null) add("Cálculo" to "No se guardó el cálculo de esta decisión.")
            }
            if (trace != null) {
                val result = if (meal != null && meal.chooser != personName) "Decisión de ${meal.chooser}" else "Decisión"
                add(result to trace.outcome)
                add("Percepción consciente" to trace.conscious)
                add("Evocación preconsciente" to trace.preconscious)
                add("Inconsciente" to trace.unconscious)
                add("Yo · principio de realidad" to trace.calculation)
            }
        }
        if (shownDetails == details) return
        shownDetails = details
        technical.clear()
        technical.add(wrapped("Aparato psíquico de $personName", prominent = true)).width(textWidth).left().row()
        details.forEach { (title, text) -> addDetail(title, text) }
    }

    private fun addDetail(title: String, text: String) {
        if (text.isBlank()) return
        technical.add(ui.label(title, ui.small, Theme.GOLD)).left().padTop(10f).row()
        val copy = FOOD_PORTION.replace(text) { match ->
            val noun = if (match.value.endsWith("es", ignoreCase = true)) "porciones" else "porción"
            if (match.value.first().isUpperCase()) noun.replaceFirstChar(Char::uppercase) else noun
        }
        technical.add(wrapped(copy)).width(textWidth).row()
    }

    private fun wrapped(text: String, prominent: Boolean = false): Label =
        ui.label(text, if (prominent) ui.button else ui.small, if (prominent) Theme.WHITE else Theme.SOFT).apply {
            setWrap(true)
            setWidth(textWidth)
        }

    companion object {
        private const val CARD_PADDING = 10f
        private val DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
        private val FOOD_PORTION = Regex("\\braci(?:ón|ones)\\b", RegexOption.IGNORE_CASE)
    }
}
