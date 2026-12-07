package com.colonystories.desktop.hud

import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.Scaling
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.SettlerDress
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot

internal class ArmyPanel(
    private val ui: Theme,
    private val art: PixelArt,
    scrollGutter: Float,
    private val chooseYard: () -> Unit,
    private val assignPost: (Long) -> Unit,
    private val enlist: (Long) -> Unit,
    private val discharge: (Long) -> Unit,
    private val inspect: (Long) -> Unit,
) {
    private val rows = Table().top().padRight(scrollGutter)
    val scroll = ui.verticalScroll(rows)
    private val yard = wrapped()
    private val posts = Table().top()
    private val residents = Table().top()
    private val status = mutableMapOf<Long, Label>()
    private var shownPosts = emptyList<Triple<Long, String, Boolean>>()
    private var shownResidents: List<Pair<Long, SettlerDress>>? = null

    init {
        rows.defaults().growX().left()
        rows.add(yard).padBottom(4f).row()
        rows.add(ui.compactButton("Designar patio en el mapa", false, chooseYard)).height(32f).padBottom(8f).row()
        rows.add(ui.label("Puesto a defender", ui.button, Theme.WHITE)).padBottom(4f).row()
        rows.add(posts).padBottom(8f).row()
        rows.add(residents).row()
    }

    fun update(snapshot: WorldSnapshot, duties: Map<Long, Army.Duty>, choosingYard: Boolean) {
        val colony = checkNotNull(snapshot.colony)
        val army = colony.army
        val position = army.yard?.let { "Patio de instrucción · (${it.x}, ${it.y})" } ?: "Sin patio de instrucción"
        yard.setText(if (choosingYard) "Hacé clic en una casilla libre del mapa para designar el patio." else position)
        val availablePosts = colony.buildings.filter {
            it.type == BuildingType.TRADE_POST && it.complete && it.id !in colony.dismantling
        }.map { post ->
            val partner = colony.tradeRelations.routes[post.id]?.partner?.label ?: "Puesto"
            Triple(post.id, "$partner · (${post.origin.x}, ${post.origin.y})", post.id == army.postId)
        }
        if (availablePosts != shownPosts || posts.children.isEmpty) {
            shownPosts = availablePosts
            posts.clear()
            if (availablePosts.isEmpty()) posts.add(wrapped("Construí un puesto comercial para asignar la guarnición.")).growX().row()
            for ((id, name, assigned) in availablePosts) {
                posts.add(ui.compactButton(name, assigned) { if (!assigned) assignPost(id) }).growX().height(31f).padBottom(3f).row()
            }
        }
        val date = WorldCalendar.date(snapshot.tick)
        val roster = colony.colonists.filter { colony.population.adult(it.id, date) }
            .sortedByDescending { it.id in army.recruits }
        val keys = roster.map { it.id to SettlerDress.forResident(colony, it.id, date) }
        if (keys != shownResidents) {
            shownResidents = keys
            residents.clear()
            status.clear()
            for (person in roster) {
                val isEnlisted = person.id in army.recruits
                val row = ui.panel(Theme.ROW).pad(6f)
                val dress = SettlerDress.forResident(colony, person.id, date)
                val portrait = Image(art.settlerPortrait(person.gender, dress)).apply { setScaling(Scaling.fit) }
                row.add(portrait).size(24f, 29f).padRight(4f)
                row.add(ui.compactButton(person.name, false) { inspect(person.id) }).growX().height(29f).padRight(4f)
                val action = if (isEnlisted) "Licenciar" else "Alistar"
                row.add(ui.compactButton(action, false) {
                    if (isEnlisted) discharge(person.id) else enlist(person.id)
                }).height(29f).row()
                if (isEnlisted) {
                    val detail = wrapped()
                    status[person.id] = detail
                    row.add(detail).colspan(3).growX().padTop(4f).row()
                }
                residents.add(row).growX().padBottom(4f).row()
            }
        }
        for ((id, recruit) in army.recruits) {
            val duty = duties[id]?.label.orEmpty()
            val text = "${recruit.practiceTicks} / ${Army.TRAINING_TICKS} ticks · $duty"
            val label = status.getValue(id)
            if (!text.contentEquals(label.text)) label.setText(text)
        }
    }

    private fun wrapped(text: String = "") = ui.label(text, ui.small, Theme.SOFT).apply { setWrap(true) }
}
