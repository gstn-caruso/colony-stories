package com.colonystories.desktop.hud

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.utils.Scaling
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.world.WorldCalendar.Reading
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.playback.Playback
import java.time.format.DateTimeFormatter

/** Dibuja los indicadores de la partida y emite las acciones de la barra superior. */
internal class ColonyHeader(
    private val ui: Theme,
    art: PixelArt,
    name: String,
    inhabitants: Int,
    residentsOpen: Boolean,
    commerceOpen: Boolean,
    damageOpen: Boolean,
    onAction: (Action) -> Unit,
) {
    enum class Action {
        RESIDENTS, COMMERCE, DAMAGE, TOGGLE_PAUSE, CYCLE_SPEED, MENU,
    }

    val actor: Table = ui.hudPanel(Theme.DARK).pad(0f, 14f, 0f, 14f)
    private val foodCaption = ui.label("", ui.small, Theme.GOLD)
    private val food: Label
    private val wood: Label
    private val stone: Label
    private val dateAndSeason = ui.label("", ui.small, Theme.SOFT)
    private val clock = ui.label("", ui.button, Theme.WHITE)
    private val weather = ui.label("", ui.small, Theme.SOFT)
    private val residents: TextButton
    private val play: TextButton
    private val speed: TextButton

    init {
        actor.add(Image(art.emblem)).size(22f, 30f).padRight(8f)
        val colonyName = ui.label(name, ui.hudTitle, Theme.WHITE).apply { setEllipsis(true) }
        actor.add(colonyName).minWidth(148f).prefWidth(158f).left().padRight(8f)
        residents = ui.button("Habitantes · $inhabitants", residentsOpen) { onAction(Action.RESIDENTS) }
        actor.add(residents)
            .height(34f).padRight(5f).getActor().pad(5f, 8f, 5f, 8f)
        actor.add(ui.button("Comercio", commerceOpen) { onAction(Action.COMMERCE) })
            .height(34f).padRight(5f).getActor().pad(5f, 8f, 5f, 8f)
        actor.add(ui.button("Daños", damageOpen) { onAction(Action.DAMAGE) })
            .height(34f).padRight(8f).getActor().pad(5f, 8f, 5f, 8f)

        food = resource(art.berries, "Raciones", foodCaption)
        wood = resource(art.logs, "Madera")
        stone = resource(art.stones, "Piedra")

        actor.add().expandX()
        val calendar = Table().left()
        calendar.add(dateAndSeason).colspan(2).left().row()
        calendar.add(clock).left().padRight(7f)
        calendar.add(weather).left().expandX()
        actor.add(calendar).minWidth(168f).left().padLeft(8f).padRight(10f)

        play = ui.button("", true) { onAction(Action.TOGGLE_PAUSE) }
        speed = ui.button("", false) { onAction(Action.CYCLE_SPEED) }
        actor.add(play).width(98f).height(34f).padRight(5f)
        actor.add(speed).width(54f).height(34f).padRight(10f)
        actor.add(ui.button("Menú", false) { onAction(Action.MENU) }).width(66f).height(34f)
    }

    fun update(reading: Reading, resources: ReadEconomy.View, playback: Playback.Status, inhabitants: Int) {
        val people = "Habitantes · $inhabitants"
        if (!people.contentEquals(residents.text)) residents.setText(people)
        val day = reading.day
        val conditions = when {
            day.rainMm > 0 -> "${day.rainMm} mm de lluvia"
            day.low < 0 -> "Helada"
            else -> "Seco"
        }
        dateAndSeason.setText("${COLONY_DATE.format(day.date)} · ${day.season.label}")
        clock.setText(reading.time.toString())
        weather.setText("${reading.temperature()} °C · $conditions")
        play.setText(if (playback.paused) "Reanudar" else "Pausar")
        speed.setText("${playback.speed}×")
        wood.setText(resources.wood)
        stone.setText(resources.stone)
        food.setText(resources.food)
        val reserve = when {
            resources.food == 0 -> "Sin reservas"
            resources.food < inhabitants -> "Reserva baja"
            else -> ""
        }
        if (!reserve.contentEquals(foodCaption.text)) {
            val color = if (resources.food == 0) Theme.ALERT else Theme.GOLD
            foodCaption.setText(reserve)
            foodCaption.style.fontColor = Color.valueOf(color)
            food.style.fontColor = Color.valueOf(if (reserve.isEmpty()) Theme.WHITE else color)
        }
    }

    private fun resource(icon: TextureRegion, caption: String, status: Label? = null): Label {
        val metric = if (status == null) Table() else ui.hudPanel(Theme.PANEL)
        metric.pad(3f, 8f, 3f, 8f)
        metric.add(Image(icon).apply { setScaling(Scaling.fit) }).size(24f).padRight(7f)
        val content = Table().left()
        content.add(ui.label(caption, ui.small, Theme.SOFT)).colspan(2).left().row()
        val value = ui.label("", ui.hudTitle, Theme.WHITE)
        content.add(value).left()
        if (status != null) content.add(status).left().padLeft(6f)
        content.add().expandX()
        metric.add(content).growX()
        actor.add(metric).minWidth(if (status == null) 86f else 146f).height(46f).padRight(4f)
        return value
    }

    private companion object {
        val COLONY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}
