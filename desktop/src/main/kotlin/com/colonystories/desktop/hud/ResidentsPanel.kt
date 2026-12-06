package com.colonystories.desktop.hud

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.world.WorldSnapshot

/** Construye y actualiza las vistas de colonos, cupos de oficio y crónica del panel de habitantes. */
internal class ResidentsPanel(
    private val ui: Theme,
    private val art: PixelArt,
    private val width: Float,
    private val scrollGutter: Float,
) {
    enum class View(val label: String) {
        LIST("Colonos"),
        PROFESSIONS("Oficios"),
        CHRONICLE("Crónica"),
    }

    private var residentConversation: Label? = null
    private var residentConversationRow: Cell<Label>? = null
    private val residentNeeds = mutableMapOf<Long, Label>()
    private val professionOccupancy = mutableMapOf<Role, Label>()
    private var chronicle: ChroniclePanel? = null

    fun tabs(view: View, select: (View) -> Unit): Table {
        val tabs = Table()
        tabs.defaults().uniformX().growX().height(32f).padRight(4f)
        for (item in View.entries) {
            tabs.add(ui.compactButton(item.label, item == view) { select(item) })
        }
        return tabs
    }

    fun chronicle(): ScrollPane = ChroniclePanel(ui).also { chronicle = it }.scroll

    fun colonists(colony: ColonySnapshot, inspectPerson: (Long) -> Unit): ScrollPane {
        val list = Table().top().padRight(scrollGutter)
        list.defaults().growX()
        for (person in colony.colonists) {
            val needs = ui.label("", ui.small, Theme.SOFT)
            residentNeeds[person.id] = needs
            val row = ui.illustratedChoice(person.name, needs, art.settlerPortrait(person.id), false) {
                inspectPerson(person.id)
            }
            list.add(row).height(52f).padBottom(5f).row()
        }
        residentConversation = ui.label("", ui.small, Theme.SOFT).apply {
            setWrap(true)
            setWidth(width - scrollGutter - 6f)
        }
        residentConversationRow = list.add<Label>(null).pad(0f, 3f, 0f, 3f)
        residentConversationRow!!.row()
        updateConversation(colony)
        return ui.verticalScroll(list)
    }

    fun professions(
        colony: ColonySnapshot,
        catalog: ContentCatalog,
        setProfessionSlots: (Role, Int) -> Unit,
    ): ScrollPane {
        val list = Table().top().padRight(scrollGutter)
        list.defaults().growX()
        val headings = Table()
        headings.add(ui.label("Oficio", ui.small, Theme.SOFT)).left().expandX()
        headings.add(ui.label("Ocupados / puestos", ui.small, Theme.SOFT)).right()
        list.add(headings).pad(0f, 4f, 6f, 4f).row()
        for (role in Role.PROFESSIONS) {
            val slots = colony.slots(role)
            val row = ui.panel(Theme.ROW).pad(5f, 7f, 5f, 7f)
            row.add(ui.label(catalog.professions.getValue(role), ui.button, Theme.WHITE)).left().expandX()
            val count = ui.label("", ui.small, Theme.SOFT)
            professionOccupancy[role] = count
            row.add(count).padRight(8f)
            val fewer = ui.compactButton("-", false) { setProfessionSlots(role, slots - 1) }
            val more = ui.compactButton("+", false) { setProfessionSlots(role, slots + 1) }
            fewer.setDisabled(slots == 0)
            fewer.label.setColor(Color.valueOf(if (slots == 0) Theme.SOFT else Theme.WHITE))
            more.setDisabled(slots == Int.MAX_VALUE)
            row.add(fewer).size(30f).padRight(4f)
            row.add(more).size(30f)
            list.add(row).padBottom(4f).row()
        }
        return ui.verticalScroll(list)
    }

    private fun conversationText(colony: ColonySnapshot): String {
        val conversation = colony.lastConversation ?: return ""
        val topic = conversation.topic
        val initiator = colony.colonists.first { it.id == conversation.initiatorId }
        val listener = colony.colonists.first { it.id == conversation.listenerId }
        return "Última charla · ${topic.label}\n" +
            "${initiator.name} · ${topic.stance(conversation.initiatorFavorsIdeal)}\n" +
            "${listener.name} · ${topic.stance(conversation.listenerFavorsIdeal)}"
    }

    fun updateConversation(colony: ColonySnapshot) {
        val label = residentConversation ?: return
        val text = conversationText(colony)
        label.setText(text)
        val row = checkNotNull(residentConversationRow)
        row.setActor(label.takeIf { text.isNotEmpty() })
        row.padTop(if (text.isEmpty()) 0f else 4f)
    }

    fun update(snapshot: WorldSnapshot) {
        chronicle?.update(snapshot)
        val colony = checkNotNull(snapshot.colony)
        if (residentNeeds.isNotEmpty()) {
            for (person in colony.colonists) {
                val label = residentNeeds.getValue(person.id)
                val concern = when {
                    person.hunger >= ColonySnapshot.HUNGER_CRITICAL -> "Hambre crítica"
                    person.health < ColonySnapshot.MAX_HEALTH -> "Salud ${person.health} %"
                    person.fatigue >= ColonySnapshot.FATIGUE_REST_THRESHOLD -> "Cansancio alto"
                    else -> ""
                }
                val text = if (concern.isEmpty()) person.role.label else "$concern · ${person.role.label}"
                if (!text.contentEquals(label.text)) {
                    label.setText(text)
                    label.style.fontColor = Color.valueOf(if (concern.isEmpty()) Theme.SOFT else Theme.ALERT)
                }
            }
        }
        professionOccupancy.forEach { (role, label) ->
            val occupied = colony.occupiedSlots(role)
            val slots = colony.slots(role)
            val text = "$occupied / $slots"
            if (!text.contentEquals(label.text)) {
                label.setText(text)
                label.style.fontColor = Color.valueOf(if (occupied < slots) Theme.GOLD else Theme.SOFT)
            }
        }
    }
}
