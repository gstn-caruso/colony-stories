package com.colonystories.desktop.inspection

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar.ProgressBarStyle
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.utils.Align
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.ProfessionInterest
import com.colonystories.simulation.colony.social.Relationship.FoodGesture.Kind
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.inspection.Inspection.Activity
import com.colonystories.usecases.inspection.Inspection.MindReport
import com.colonystories.usecases.inspection.Inspection.RationReport
import java.util.EnumMap

/** Presenta las necesidades, la actividad y las decisiones del habitante seleccionado. */
internal class ColonistInspector(
    ui: Theme,
    width: Float,
    person: Colonist,
    private val seed: Long,
    others: List<Colonist>,
) {
    enum class Section(val label: String) {
        STATUS("Estado"),
        PROFESSION("Oficio"),
        RELATIONSHIPS("Vínculos"),
        DECISIONS("Decisiones"),
        HISTORY("Historia"),
    }

    val history = ui.label("", ui.small, Theme.SOFT).apply { setWrap(true) }
    val tabs = Table()
    val pane: ScrollPane
    var section = Section.STATUS
        private set

    private data class RelationshipRow(val trust: Label, val gesture: Label, val gestureRow: Cell<Label?>)
    private val summaryRole: Label
    private val professionRole: Label
    private val task: Label
    private val reason: Label
    private val warning: Label
    private val personality: Label
    private val cargo: Label
    private val reasonRow: Cell<Label?>
    private val warningRow: Cell<Label?>
    private val cargoRow: Cell<Label?>
    private val decisions: DecisionInspector
    private val hunger: Meter
    private val health: Meter
    private val fatigue: Meter
    private val relationships = mutableMapOf<Long, RelationshipRow>()
    private val tradeReaction: Label
    private val tradeReactionRow: Cell<Label?>
    private val experience: MutableMap<ColonySnapshot.Role, Label> =
        EnumMap<ColonySnapshot.Role, Label>(ColonySnapshot.Role::class.java)

    init {
        val textWidth: Float = width - SCROLL_GUTTER
        fun sectionBody() = Table().top().left().padRight(SCROLL_GUTTER.toFloat()).apply {
            defaults().left().width(textWidth)
        }
        val body = sectionBody()
        val professionBody = sectionBody()
        val relationshipsBody = sectionBody()
        val decisionsBody = sectionBody()
        pane = ui.verticalScroll(body)
        decisions = DecisionInspector(ui, textWidth, person.name, seed) { pane.scrollY = 0f }
        decisionsBody.add(decisions.panel).row()

        summaryRole = ui.label("", ui.small, Theme.SOFT)
        body.add(summaryRole).padBottom(5f).row()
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

        cargo = wrapped(ui, ui.small, Theme.SOFT, textWidth)
        cargoRow = body.add<Label?>(cargo)
        cargoRow.row()

        body.add<Table?>(ui.panel(Theme.LINE)).height(1f).padTop(12f).padBottom(9f).row()
        body.add(ui.label("Personalidad", ui.hudTitle, Theme.WHITE)).row()
        personality = wrapped(ui, ui.small, Theme.SOFT, textWidth)
        body.add(personality).padTop(4f).row()

        for (other in others) {
            val card = ui.panel(Theme.ROW).pad(8f, 10f, 8f, 10f)
            val heading = Table()
            heading.add(ui.label(other.name, ui.button, Theme.WHITE)).left().expandX()
            val trust = ui.label("", ui.small, Theme.GOLD)
            heading.add(trust).right()
            card.add(heading).width(textWidth - 20f).row()
            val gesture = wrapped(ui, ui.small, Theme.SOFT, textWidth - 20f)
            val gestureRow = card.add<Label?>(null).width(textWidth - 20f).left()
            gestureRow.row()
            relationships[other.id] = RelationshipRow(trust, gesture, gestureRow)
            relationshipsBody.add(card).padBottom(5f).row()
        }

        professionRole = ui.label("", ui.hudTitle, Theme.WHITE)
        professionBody.add(professionRole).row()
        professionBody.add(ui.panel(Theme.LINE)).height(1f).padTop(12f).padBottom(9f).row()
        professionBody.add(ui.label("Preferencias y experiencia", ui.small, Theme.SOFT)).padBottom(5f).row()
        professionBody.add(professions(ui, person.professionInterests(seed), textWidth)).row()

        val sections = mapOf(
            Section.HISTORY to sectionBody().apply { add(history).row() },
            Section.STATUS to body,
            Section.PROFESSION to professionBody,
            Section.RELATIONSHIPS to relationshipsBody,
            Section.DECISIONS to decisionsBody,
        )
        val sectionButtons = EnumMap<Section, TextButton>(Section::class.java)
        tabs.defaults().growX().height(32f).padRight(4f)
        for (item in Section.entries) {
            val button = ui.compactOption(item.label) {
                section = item
                pane.actor = sections.getValue(item)
                pane.scrollY = 0f
                sectionButtons.forEach { (candidate, tab) -> tab.isChecked = candidate == item }
            }
            button.isChecked = item == section
            sectionButtons[item] = button
            tabs.add(button)
        }
    }

    fun updateTradeReaction(description: String?, motive: String?) {
        val text = if (description == null) "" else {
            val reaction = "Última reacción al trueque · $description"
            if (motive == null) reaction else "$reaction\n$motive"
        }
        optionalText(tradeReactionRow, tradeReaction, text)
    }

    fun updateRelationships(person: Colonist, colony: ColonySnapshot) {
        relationships.forEach { (otherId, row) ->
            val relationship = colony.relationship(person.id, otherId)
            val trust = if (relationship.trust > 0) "+${relationship.trust}" else relationship.trust.toString()
            row.trust.setText("Confianza $trust / 4")
            val gesture = when (relationship.lastFoodGesture?.kind) {
                Kind.RECEIVED_RATION -> "Comió una ración que le cedió · +2"
                Kind.WITNESSED_RATION_KEPT -> "Le vio comer la última ración · −2"
                null -> ""
            }
            optionalText(row.gestureRow, row.gesture, gesture)
        }
    }

    fun updateStatus(person: Colonist, activity: Activity, economy: ReadEconomy.View) {
        summaryRole.setText("${person.gender.label} · ${person.role.label}")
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
        val boldness = person.boldness(seed)
        val workStyle = when (boldness) {
            0, 1 -> "Prefiere tareas de su oficio."
            2 -> "Considera tareas de otros oficios."
            else -> "Se anima a probar tareas de otros oficios."
        }
        personality.setText(
            "Osadía $boldness / 4 · $workStyle\n" +
                "Ideal de compartir ${person.generosity(seed)} / 4\n" +
                "Ideal de cumplir con su oficio ${person.duty(seed)} / 3",
        )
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
    }

    fun updateDecisions(ration: RationReport?, report: MindReport) {
        decisions.update(ration, report)
    }

    fun updateProfession(person: Colonist) {
        professionRole.setText(person.role.label)
        experience.forEach { (profession, label) ->
            label.setText(
                "Nv. " +
                    person.levelIn(profession) +
                    " · " +
                    person.experienceIn(profession) +
                    " XP"
            )
        }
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
        private const val EXPERIENCE_WIDTH = 106
        private const val ALERT = Theme.ALERT

        private fun wrapped(ui: Theme, font: BitmapFont?, color: String, width: Float): Label {
            val label = ui.label("", font, color)
            label.setWrap(true)
            label.setWidth(width)
            return label
        }

        private fun optionalText(row: Cell<Label?>, label: Label, text: String?) {
            val visible = !text.isNullOrEmpty()
            val actor = if (visible) label else null
            if (label.text.contentEquals(text.orEmpty()) && row.actor === actor) return
            label.setText(text)
            row.setActor(actor)
            row.padTop(if (visible) 4f else 0f)
        }
    }
}
