package com.colonystories.desktop

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar.ProgressBarStyle
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane.ScrollPaneStyle
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.utils.Align
import com.colonystories.economy.ReadEconomy
import com.colonystories.inspection.Inspection.MindReport
import com.colonystories.inspection.Inspection.RationReport
import com.colonystories.simulation.Colony.Activity
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.ProfessionInterest
import com.colonystories.simulation.MindState
import com.colonystories.simulation.RationDecision
import com.colonystories.simulation.Relationship
import com.colonystories.simulation.Relationship.FoodGesture.Kind
import java.util.EnumMap

internal class ColonistInspector(ui: Theme, width: Float, person: Colonist, seed: Long) {
    private val pane: ScrollPane
    private val role: Label
    private val task: Label
    private val reason: Label
    private val warning: Label
    private val boldness: Label
    private val cargo: Label
    private val reasonRow: Cell<Label?>
    private val warningRow: Cell<Label?>
    private val cargoRow: Cell<Label?>
    private val rationReasonsRow: Cell<Label?>
    private val rationStatus: Label
    private val rationSummary: Label
    private val decisionIdeal: Label
    private val rationReasons: Label
    private val rationPanel: Table
    private val rationRow: Cell<Table?>
    private val hunger: Meter
    private val health: Meter
    private val fatigue: Meter
    private val trust: Label
    private val foodGesture: Label
    private val tradeReaction: Label
    private val tradeReactionRow: Cell<Label?>
    private val experience: MutableMap<ColonySnapshot.Role, Label> =
        EnumMap<ColonySnapshot.Role, Label>(ColonySnapshot.Role::class.java)
    private val mindTabs: MutableMap<MindState.Decision, TextButton> =
        EnumMap<MindState.Decision, TextButton>(MindState.Decision::class.java)
    private val ideals: Label
    private val mindResult: Label
    private val conscious: Label
    private val preconscious: Label
    private val unconscious: Label
    private val calculation: Label
    private val consciousRow: Cell<Label?>
    private val preconsciousRow: Cell<Label?>
    private val unconsciousRow: Cell<Label?>
    private val calculationRow: Cell<Label?>
    private var selectedDecision = MindState.Decision.WORK
    private var mind: MindReport? = null

    init {
        val textWidth: Float = width - SCROLL_GUTTER
        val body = Table().top().left().padRight(SCROLL_GUTTER.toFloat())
        body.defaults().left().width(textWidth)

        role = ui.label("", ui.small, Theme.SOFT)
        body.add<Label?>(role).padBottom(8f).row()
        task = wrapped(ui, ui.hudTitle, Theme.WHITE, textWidth)
        body.add<Label?>(task).row()
        reason = wrapped(ui, ui.small, Theme.SOFT, textWidth)
        reasonRow = body.add<Label?>(reason)
        reasonRow.row()
        warning = wrapped(ui, ui.small, ALERT, textWidth)
        warningRow = body.add<Label?>(warning)
        warningRow.row()
        tradeReaction = wrapped(ui, ui.small, Theme.GOLD, textWidth)
        tradeReactionRow = body.add<Label?>(null)
        tradeReactionRow.row()

        body.add<Table?>(ui.panel(Theme.LINE)).height(1f).padTop(12f).padBottom(9f).row()
        val needs = Table()
        hunger = Meter(ui, "Hambre", ColonySnapshot.MAX_HUNGER, Theme.GOLD)
        health = Meter(ui, "Salud", ColonySnapshot.MAX_HEALTH, ALERT)
        fatigue = Meter(ui, "Cansancio", ColonySnapshot.MAX_FATIGUE, Theme.GOLD)
        val meterWidth = (textWidth - 24) / 3
        needs.add<Table?>(hunger.panel).width(meterWidth).padRight(12f)
        needs.add<Table?>(health.panel).width(meterWidth).padRight(12f)
        needs.add<Table?>(fatigue.panel).width(meterWidth)
        body.add<Table?>(needs).row()

        boldness = wrapped(ui, ui.small, Theme.SOFT, textWidth)
        body.add<Label?>(boldness).padTop(9f).row()
        cargo = wrapped(ui, ui.small, Theme.SOFT, textWidth)
        cargoRow = body.add<Label?>(cargo)
        cargoRow.row()

        rationPanel = ui.panel(Theme.DARK).pad(RATION_PADDING.toFloat())
        val rationWidth: Float = textWidth - RATION_PADDING * 2
        rationPanel.defaults().left().width(rationWidth)
        val rationHeading = Table()
        rationHeading.add<Label?>(ui.label("Última ración", ui.small, Theme.GOLD)).left().expandX()
        rationStatus = ui.label("", ui.small, Theme.SOFT)
        rationHeading.add<Label?>(rationStatus).right()
        rationPanel.add<Table?>(rationHeading).padBottom(5f).row()
        rationSummary = wrapped(ui, ui.button, Theme.WHITE, rationWidth)
        rationPanel.add<Label?>(rationSummary).row()
        decisionIdeal = wrapped(ui, ui.small, Theme.GOLD, rationWidth)
        rationPanel.add<Label?>(decisionIdeal).padTop(5f).row()
        rationReasons = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        rationReasonsRow = rationPanel.add<Label?>(rationReasons)
        rationReasonsRow.row()
        rationRow = body.add<Table?>(rationPanel)
        rationRow.row()

        val relationshipPanel = ui.panel(Theme.DARK).pad(RATION_PADDING.toFloat())
        relationshipPanel.defaults().left().width(rationWidth)
        relationshipPanel.add<Label?>(ui.label("Vínculos", ui.small, Theme.GOLD)).padBottom(5f).row()
        trust = wrapped(ui, ui.button, Theme.WHITE, rationWidth)
        relationshipPanel.add<Label?>(trust).row()
        foodGesture = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        relationshipPanel.add<Label?>(foodGesture).padTop(4f).row()
        body.add<Table?>(relationshipPanel).padTop(12f).row()

        val mindPanel = ui.panel(Theme.DARK).pad(RATION_PADDING.toFloat())
        mindPanel.defaults().left().width(rationWidth)
        mindPanel.add<Label?>(ui.label("Aparato psíquico", ui.small, Theme.GOLD)).row()
        ideals = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        mindPanel.add<Label?>(ideals).padBottom(7f).row()
        val tabs = Table()
        tabs.defaults().width(rationWidth / MindState.Decision.entries.size).height(28f)
        addMindTab(ui, tabs, MindState.Decision.RATION, "Ración")
        addMindTab(ui, tabs, MindState.Decision.WORK, "Trabajo")
        addMindTab(ui, tabs, MindState.Decision.REST, "Descanso")
        mindPanel.add<Table?>(tabs).padBottom(7f).row()
        mindResult = wrapped(ui, ui.button, Theme.WHITE, rationWidth)
        mindPanel.add<Label?>(mindResult).row()
        conscious = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        consciousRow = mindPanel.add<Label?>(conscious)
        consciousRow.row()
        preconscious = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        preconsciousRow = mindPanel.add<Label?>(preconscious)
        preconsciousRow.row()
        unconscious = wrapped(ui, ui.small, Theme.SOFT, rationWidth)
        unconsciousRow = mindPanel.add<Label?>(unconscious)
        unconsciousRow.row()
        calculation = wrapped(ui, ui.small, Theme.WHITE, rationWidth)
        calculationRow = mindPanel.add<Label?>(calculation)
        calculationRow.row()
        body.add<Table?>(mindPanel).padTop(12f).row()

        body.add<Table?>(ui.panel(Theme.LINE)).height(1f).padTop(12f).padBottom(9f).row()
        body
            .add<Label?>(ui.label("Preferencias y experiencia", ui.small, Theme.SOFT))
            .padBottom(5f)
            .row()
        body.add<Table?>(professions(ui, person.professionInterests(seed), textWidth)).row()

        val style = ScrollPaneStyle()
        style.vScrollKnob = ui.fill(Theme.SOFT)
        style.vScrollKnob.setMinWidth(3f)
        pane = ScrollPane(body, style)
        pane.setScrollingDisabled(true, false)
        pane.setScrollbarsOnTop(true)
        pane.setFadeScrollBars(false)
        pane.addListener(
            object : InputListener() {
                override fun enter(
                    event: InputEvent,
                    x: Float,
                    y: Float,
                    pointer: Int,
                    fromActor: Actor?,
                ) {
                    if (pointer == -1) event.getStage().setScrollFocus(pane)
                }

                override fun exit(
                    event: InputEvent,
                    x: Float,
                    y: Float,
                    pointer: Int,
                    toActor: Actor?,
                ) {
                    if (pointer == -1 && (toActor == null || !toActor.isDescendantOf(pane))) {
                        event.getStage().setScrollFocus(null)
                    }
                }
            }
        )
    }

    fun pane(): ScrollPane {
        return pane
    }

    fun updateTradeReaction(description: String?, motive: String?) {
        val text = if (description == null) "" else {
            val reaction = "Última reacción al trueque · $description"
            if (motive == null) reaction else "$reaction\n$motive"
        }
        if (!tradeReaction.text.contentEquals(text)) {
            tradeReaction.setText(text)
            tradeReactionRow.setActor<Label?>(if (text.isEmpty()) null else tradeReaction)
        }
    }

    fun updateRelationship(otherName: String, relationship: Relationship) {
        val amount = if (relationship.trust > 0) "+${relationship.trust}" else relationship.trust.toString()
        trust.setText("Confianza hacia $otherName · $amount / 4")
        val gesture = relationship.lastFoodGesture
        foodGesture.setText(
            when (gesture?.kind) {
                Kind.RECEIVED_RATION -> "Comió una ración cedida por $otherName · +2"
                Kind.WITNESSED_RATION_KEPT -> "Vio a $otherName comer la última ración · −2"
                null -> "Todavía no recuerda gestos de comida."
            }
        )
    }

    fun update(
        person: Colonist,
        seed: Long,
        activity: Activity,
        ration: RationReport?,
        economy: ReadEconomy.View,
        report: MindReport,
    ) {
        role.setText(person.role.label)
        task.setText(activity.description)
        optionalText(
            reasonRow,
            reason,
            if (person.job.action == ColonySnapshot.Action.EAT) "" else activity.reason,
        )
        var needs = if (activity.lacksFood) "Sin comida accesible" else ""
        if (activity.lacksBed)
            needs = if (needs.isEmpty()) "Sin cama accesible" else "Sin comida ni cama accesibles"
        optionalText(warningRow, warning, needs)
        hunger.set(
            person.hunger,
            (person.hunger * 100 / ColonySnapshot.MAX_HUNGER).toString() + " %",
            person.hunger >= ColonySnapshot.HUNGER_CRITICAL,
        )
        health.set(
            person.health,
            person.health.toString() + " %",
            person.health < ColonySnapshot.MAX_HEALTH,
        )
        fatigue.set(
            person.fatigue,
            person.fatigue.toString() + " / " + ColonySnapshot.MAX_FATIGUE,
            person.fatigue >= ColonySnapshot.FATIGUE_REST_THRESHOLD,
        )
        boldness.setText("Osadía " + person.boldness(seed) + " / 4")
        val carried = economy.cargo(person.id)
        optionalText(
            cargoRow,
            cargo,
            if (carried.units == 0) ""
            else
                ("Carga · " +
                    carried.units +
                    " / " +
                    economy.carryLimit +
                    " de " +
                    carried.resource!!.label),
        )
        updateRation(ration)
        mind = report
        updateMind()
        experience.forEach { (profession, label) ->
            label.setText(
                "Nv. " +
                    person.levelIn(profession) +
                    " · " +
                    person.experienceIn(profession) +
                    " XP"
            )
        }
        pane.invalidateHierarchy()
    }

    private fun addMindTab(ui: Theme, tabs: Table, decision: MindState.Decision, label: String) {
        val tab = ui.compactOption(label) {
            selectedDecision = decision
            updateMind()
            pane.invalidateHierarchy()
        }
        mindTabs.put(decision, tab)
        tabs.add<TextButton?>(tab)
    }

    private fun updateMind() {
        if (mind == null) return
        mindTabs.forEach { (category: MindState.Decision?, tab: TextButton?) ->
            tab!!.setChecked(category == selectedDecision)
        }
        var profile =
            ("Superyó · ideal del yo\nCompartir " +
                mind!!.sharingIdeal +
                " / 4 · Cumplir el oficio " +
                mind!!.workIdeal +
                " / 3")
        if (!mind!!.identification.isEmpty())
            profile += "\nIdentificación con " + mind!!.identification
        if (mind!!.repressed) profile += "\nRepresentación reprimida · guardar comida para sí"
        ideals.setText(profile)
        val trace =
            when (selectedDecision) {
                MindState.Decision.RATION -> mind!!.ration
                MindState.Decision.WORK -> mind!!.work
                MindState.Decision.REST -> mind!!.rest
            }
        mindResult.setText(
            if (trace == null) "Todavía no tomó una decisión de este tipo."
            else "Tick " + trace.tick + "\n" + trace.outcome
        )
        optionalText(
            consciousRow,
            conscious,
            if (trace == null) "" else detail("Percepción consciente", trace.conscious),
        )
        optionalText(
            preconsciousRow,
            preconscious,
            if (trace == null) "" else detail("Evocación preconsciente", trace.preconscious),
        )
        optionalText(
            unconsciousRow,
            unconscious,
            if (trace == null) "" else detail("Inconsciente", trace.unconscious),
        )
        optionalText(
            calculationRow,
            calculation,
            if (trace == null) "" else detail("Yo · principio de realidad", trace.calculation),
        )
    }

    private fun updateRation(ration: RationReport?) {
        rationRow.setActor<Table?>(if ((ration != null)) rationPanel else null)
        rationRow.padTop((if ((ration != null)) 12 else 0).toFloat())
        if ((ration == null)) return
        val report = ration
        rationStatus.setText(
            when (report.status) {
                RationDecision.Status.KEPT -> ""
                RationDecision.Status.PENDING -> "Pendiente"
                RationDecision.Status.SHARED -> "Consumida"
                RationDecision.Status.CANCELLED -> "Cancelada"
            }
        )
        rationStatus.getStyle().fontColor =
            when (report.status) {
                RationDecision.Status.PENDING -> GOLD_TEXT
                RationDecision.Status.CANCELLED -> ALERT_TEXT
                else -> MUTED_TEXT
            }
        rationSummary.setText(report.summary)
        decisionIdeal.setText("Ideal de compartir al decidir · " + report.sharingIdeal + " / 4")
        optionalText(rationReasonsRow, rationReasons, report.reasons)
    }

    private fun professions(
        ui: Theme,
        interests: Map<ColonySnapshot.Role, ProfessionInterest>,
        width: Float,
    ): Table {
        val profile = Table()
        val professions =
            ColonySnapshot.Role.PROFESSIONS.sortedByDescending { interests.getValue(it).ordinal }
        for (profession in professions) {
            val interest = interests.get(profession)
            val interestWidth = 78f
            profile
                .add<Label?>(ui.label(profession.label, ui.small, Theme.WHITE))
                .width(width - EXPERIENCE_WIDTH - interestWidth - 16)
                .left()
                .padRight(8f)
            profile
                .add<Label?>(
                    ui.label(
                        interest!!.label,
                        ui.small,
                        if (interest == ProfessionInterest.PASSIONATE) Theme.GOLD
                        else Theme.Companion.SOFT,
                    )
                )
                .width(interestWidth)
                .left()
                .padRight(8f)
            val value: Label = wrapped(ui, ui.small, Theme.SOFT, EXPERIENCE_WIDTH.toFloat())
            value.setAlignment(Align.right)
            experience.put(profession, value)
            profile.add<Label?>(value).width(EXPERIENCE_WIDTH.toFloat()).right().row()
        }
        return profile
    }

    private class Meter(ui: Theme, caption: String, max: Int, color: String) {
        val panel = Table()
        private val value: Label
        private val meter: ProgressBar
        private val normal: ProgressBarStyle
        private val elevated: ProgressBarStyle
        private val emphasis: Color?

    init {
            normal = style(ui, Theme.SOFT)
            elevated = style(ui, color)
            emphasis = Color.valueOf(color)
            meter = ProgressBar(0f, max.toFloat(), 1f, false, normal)
            meter.setTouchable(Touchable.disabled)
            value = ui.label("", ui.button, Theme.WHITE)
            panel.add<Label?>(ui.label(caption, ui.small, Theme.SOFT)).left().row()
            panel.add<Label?>(value).left().padBottom(3f).row()
            panel.add<ProgressBar?>(meter).minWidth(0f).prefWidth(0f).height(4f).growX()
        }

        fun set(amount: Int, text: String, highlight: Boolean) {
            val style = if (highlight) elevated else normal
            if (meter.getStyle() !== style) meter.setStyle(style)
            meter.setValue(amount.toFloat())
            value.setText(text)
            value.setColor(if (highlight) emphasis else Color.WHITE)
        }

        companion object {
            private fun style(ui: Theme, fill: String): ProgressBarStyle {
                val style = ProgressBarStyle(ui.fill(Theme.LINE), null)
                style.background.setMinHeight(4f)
                style.knobBefore = ui.fill(fill)
                style.knobBefore.setMinHeight(4f)
                return style
            }
        }
    }

    companion object {
        private const val SCROLL_GUTTER = 6
        private const val RATION_PADDING = 10
        private const val EXPERIENCE_WIDTH = 106
        private const val ALERT = "efaa91"
        private val MUTED_TEXT: Color? = Color.valueOf(Theme.SOFT)
        private val GOLD_TEXT: Color? = Color.valueOf(Theme.GOLD)
        private val ALERT_TEXT: Color? = Color.valueOf(ALERT)

        private fun detail(title: String, text: String?): String {
            return if (text!!.isEmpty()) "" else title + "\n" + text
        }

        private fun wrapped(ui: Theme, font: BitmapFont?, color: String, width: Float): Label {
            val label = ui.label("", font, color)
            label.setWrap(true)
            label.setWidth(width)
            return label
        }

        private fun optionalText(row: Cell<Label?>, label: Label, text: String?) {
            label.setText(text)
            row.setActor<Label?>(if (text!!.isEmpty()) null else label)
            row.padTop((if (text.isEmpty()) 0 else 4).toFloat())
        }
    }
}
