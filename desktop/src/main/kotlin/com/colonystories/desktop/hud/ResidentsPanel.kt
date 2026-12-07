package com.colonystories.desktop.hud

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.SettlerDress
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.colony.population.LifeStage
import java.time.format.DateTimeFormatter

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
        ARMY("Ejército"),
    }

    private var residentRows: Table? = null
    private var familyRows: Table? = null
    private var newArrival: Label? = null
    private var acceptArrival: TextButton? = null
    private var knownResidents = emptyMap<Long, SettlerDress>()
    private var knownDeaths = emptySet<Long>()
    private var pendingBurials = 0
    private var knownFamilies: FamilyView? = null
    private var inspectResident: (Long) -> Unit = {}
    private var marry: (Long, Long) -> Unit = { _, _ -> }

    private data class FamilyView(
        val summaries: List<String>,
        val couples: List<Pair<Long, Long>>,
    )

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

    fun colonists(
        inspectPerson: (Long) -> Unit,
        acceptImmigrants: () -> Unit,
        marryResidents: (Long, Long) -> Unit,
    ): ScrollPane {
        inspectResident = inspectPerson
        marry = marryResidents
        val list = Table().top().padRight(scrollGutter)
        list.defaults().growX()
        val invitation = ui.panel(Theme.ROW).pad(7f)
        val arrival = ui.label("", ui.small, Theme.SOFT).apply { setWrap(true) }
        newArrival = arrival
        invitation.add(arrival).growX().row()
        val accept = ui.compactButton("Recibir inmigrantes", false, acceptImmigrants)
        acceptArrival = accept
        invitation.add(accept).growX().height(31f).padTop(4f).row()
        list.add(invitation).padBottom(7f).row()
        val residents = Table().top()
        residentRows = residents
        list.add(residents).row()
        val families = Table().top()
        familyRows = families
        list.add(families).padTop(5f).row()
        residentConversation = ui.label("", ui.small, Theme.SOFT).apply {
            setWrap(true)
            setWidth(width - scrollGutter - 6f)
        }
        residentConversationRow = list.add<Label>(null).pad(0f, 3f, 0f, 3f)
        residentConversationRow!!.row()
        return ui.verticalScroll(list)
    }

    private fun updateResidents(snapshot: WorldSnapshot, immigration: Population.Immigration?) {
        val roster = residentRows ?: return
        val colony = checkNotNull(snapshot.colony)
        val date = WorldCalendar.date(snapshot.tick)
        val clothing = colony.colonists.associate { it.id to SettlerDress.forResident(colony, it.id, date) }
        val pending = colony.population.deceased.values.count { it.buriedOn == null }
        if (clothing != knownResidents || knownDeaths != colony.population.deceased.keys || pending != pendingBurials) {
            pendingBurials = pending
            knownDeaths = colony.population.deceased.keys
            knownResidents = clothing
            roster.clear()
            residentNeeds.clear()
            for (person in colony.colonists) {
                val needs = ui.label("", ui.small, Theme.SOFT)
                residentNeeds[person.id] = needs
                val portrait = art.settlerPortrait(person.gender, clothing.getValue(person.id))
                val row = ui.illustratedChoice(person.name, needs, portrait, false) {
                    inspectResident(person.id)
                }
                roster.add(row).growX().height(52f).padBottom(5f).row()
            }
            if (knownDeaths.isNotEmpty()) {
                val heading = if (pending == 0) "Fallecidos" else "Fallecidos · Entierros pendientes: $pending"
                roster.add(ui.label(heading, ui.button, Theme.WHITE)).left().padTop(6f).row()
            }
            for ((id, dead) in colony.population.deceased) {
                val age = dead.resident.ageOn(WorldCalendar.date(dead.deathTick))
                val portrait = art.settlerPortrait(dead.gender, SettlerDress.forAge(age, dead.military))
                val subtitle = ui.label("$age años · Historia", ui.small, Theme.SOFT)
                roster.add(ui.illustratedChoice(dead.name, subtitle, portrait, false) { inspectResident(id) })
                    .growX().height(52f).padBottom(5f).row()
            }
        }
        if (immigration != null) {
            val arrival = checkNotNull(newArrival)
            val accept = checkNotNull(acceptArrival)
            if (!immigration.label.contentEquals(arrival.text)) arrival.setText(immigration.label)
            accept.isDisabled = immigration != Population.Immigration.READY
            accept.color.a = if (accept.isDisabled) .6f else 1f
        }
        for (person in colony.colonists) {
            val label = residentNeeds.getValue(person.id)
            val concern = when {
                person.hunger >= ColonySnapshot.HUNGER_CRITICAL -> "Hambre crítica"
                person.health < ColonySnapshot.MAX_HEALTH -> "Salud ${person.health} %"
                person.fatigue >= ColonySnapshot.FATIGUE_REST_THRESHOLD -> "Cansancio alto"
                else -> ""
            }
            val resident = colony.population.residents[person.id]
            val occupation = when {
                resident?.infantOn(date) == true -> "Lactante"
                resident != null && !resident.adultOn(date) -> LifeStage.at(resident.ageOn(date)).label
                person.id in colony.army.recruits -> "Ejército"
                else -> person.role.label
            }
            val description = "${person.gender.label} · ${resident?.ageOn(date)} años · $occupation"
            val text = if (concern.isEmpty()) description else "$concern · $description"
            if (!text.contentEquals(label.text)) {
                label.setText(text)
                label.style.fontColor = Color.valueOf(if (concern.isEmpty()) Theme.SOFT else Theme.ALERT)
            }
        }
        updateFamilies(snapshot)
        updateConversation(colony)
    }

    private fun updateFamilies(snapshot: WorldSnapshot) {
        val colony = checkNotNull(snapshot.colony)
        val date = WorldCalendar.date(snapshot.tick)
        val population = colony.population
        val names = colony.colonists.associate { it.id to it.name } + population.deceased.mapValues { it.value.name }
        val adults = population.residents.keys.filter { population.adult(it, date) }
        val couples = buildList {
            for ((order, first) in adults.withIndex()) {
                for (second in adults.drop(order + 1)) {
                    if (colony.relationship(first, second).trust >= 2 && colony.relationship(second, first).trust >= 2 &&
                        population.eligiblePartners(first, second)) add(first to second)
                }
            }
        }
        val summaries = population.households.filterValues { it.adults.any { id -> id !in population.deceased } || it.homeId != null }.map { (id, family) ->
            val couple = family.adults.joinToString(" y ") { names.getValue(it) }
            val children = population.residents.filterValues { it.householdId == id }.keys
            val members = if (children.isEmpty()) couple else "$couple · Hijos: ${children.joinToString { names.getValue(it) }}"
            val home = if (family.homeId == null) "Buscan vivienda familiar" else "Vivienda familiar asignada"
            val pregnancy = family.dueOn?.let { "\nNacimiento previsto · ${DATE.format(it)}" }.orEmpty()
            "$members\n$home$pregnancy"
        }
        val view = FamilyView(summaries, couples)
        if (view == knownFamilies) return
        knownFamilies = view
        val rows = checkNotNull(familyRows)
        rows.clear()
        rows.add(ui.label("Matrimonios", ui.button, Theme.WHITE)).growX().padBottom(5f).row()
        for (summary in summaries) {
            rows.add(ui.label(summary, ui.small, Theme.SOFT).apply { setWrap(true) }).growX().padBottom(4f).row()
        }
        if (couples.isEmpty() && summaries.isEmpty()) {
            rows.add(ui.label("Un matrimonio necesita 2 puntos de confianza mutua.", ui.small, Theme.SOFT)
                .apply { setWrap(true) }).growX().row()
        }
        for ((first, second) in couples) {
            rows.add(ui.compactButton("Casar a ${names.getValue(first)} y ${names.getValue(second)}", false) {
                marry(first, second)
            }).growX().height(32f).padBottom(4f).row()
        }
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
            if (role.hasWorkplace) {
                list.add(row).padBottom(4f).row()
                continue
            }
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
        val initiator = colony.residentName(conversation.initiatorId)
        val listener = colony.residentName(conversation.listenerId)
        return "Última charla · ${topic.label}\n" +
            "$initiator · ${topic.stance(conversation.initiatorFavorsIdeal)}\n" +
            "$listener · ${topic.stance(conversation.listenerFavorsIdeal)}"
    }

    fun updateConversation(colony: ColonySnapshot) {
        val label = residentConversation ?: return
        val text = conversationText(colony)
        label.setText(text)
        val row = checkNotNull(residentConversationRow)
        row.setActor(label.takeIf { text.isNotEmpty() })
        row.padTop(if (text.isEmpty()) 0f else 4f)
    }

    fun update(snapshot: WorldSnapshot, immigration: Population.Immigration? = null) {
        chronicle?.update(snapshot)
        val colony = checkNotNull(snapshot.colony)
        updateResidents(snapshot, immigration)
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

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}
