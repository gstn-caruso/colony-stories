package com.colonystories.desktop.menu

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.utils.Align
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonies.Colonies.ActiveColony
import com.colonystories.usecases.colonies.Colonies.Founding
import com.colonystories.usecases.colonies.Colonies.Scenario
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository.SavedColony
import java.nio.file.Path
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom

/** Presenta los menús de fundación, recuperación y pausa de una colonia. */
internal class ColonyMenus(
    private val stage: Stage,
    private val ui: Theme,
    private val art: PixelArt,
    private val directory: Path,
    private val useCases: UseCases,
) {
    data class PauseActions(val save: () -> Unit, val resume: () -> Unit, val home: () -> Unit, val exit: () -> Unit)

    private data class DisplayOptions(val panel: Table, val windowed: TextButton, val fullscreen: TextButton)
    private var panel: Table? = null
    private var notice: Label? = null
    private var displayOptions: DisplayOptions? = null

    fun home(
        onEnter: (ActiveColony, Boolean) -> Unit,
        onNew: () -> Unit,
        onRecover: () -> Unit,
        displayMode: (Boolean) -> Unit,
    ) {
        val menu = show("Colony\nStories", headline = true, displayMode = displayMode)
        val saves = saves()
        menu.add(paragraph("Dos colonos y un claro del bosque donde levantar su primer refugio.")).padTop(12f).row()
        rule(menu)
        saves.firstOrNull()?.let { entry -> button(menu, "Continuar", true) { recover(entry, onEnter) } }
        button(menu, "Nueva partida", saves.isEmpty(), onNew)
        button(menu, "Recuperar partida", false, onRecover)
        button(menu, "Salir", false) { Gdx.app.exit() }
        if (art.usesCuteFantasy()) {
            menu.add(ui.label("Arte: Cute Fantasy Free · Kenmi", ui.small, Theme.SOFT)).padTop(12f).row()
        }
        message(menu)
    }

    fun newColony(onEnter: (ActiveColony, Boolean) -> Unit, onBack: () -> Unit) {
        val menu = show("Nueva partida")
        menu.add(ui.label("Nombre de la colonia", ui.body, Theme.SOFT)).padTop(25f).padBottom(6f).row()
        val name = ui.field("Claro del Sur")
        name.setMaxLength(40)
        menu.add<TextField?>(name).height(42f).row()
        menu.add(ui.label("Semilla del mapa", ui.body, Theme.SOFT)).padTop(18f).padBottom(6f).row()
        val seed = ui.field(ThreadLocalRandom.current().nextLong(1_000_000_000).toString())
        seed.setMaxLength(20)
        menu.add<TextField?>(seed).height(42f).row()
        menu.add(ui.label("Escenario", ui.body, Theme.SOFT)).padTop(18f).padBottom(6f).row()
        var scenario = Scenario.CLEARING
        lateinit var scenarioButton: TextButton
        scenarioButton = ui.button(scenario.label, false) {
            scenario = if (scenario == Scenario.CLEARING) Scenario.EXPANDED else Scenario.CLEARING
            scenarioButton.setText(scenario.label)
        }
        menu.add(scenarioButton).height(42f).padBottom(24f).row()

        fun found() {
            val colonyName = name.text.trim()
            if (colonyName.isEmpty()) {
                say("Escribí un nombre para la colonia.")
                return
            }
            val value = seed.text.trim().toLongOrNull()
            if (value == null) {
                say("La semilla debe ser un entero de 64 bits.")
                return
            }
            open(onEnter, fresh = true) {
                useCases.execute(Colonies.CREATE, Founding(colonyName, value, directory, scenario))
            }
        }

        button(menu, "Fundar colonia", true, ::found)
        button(menu, "Volver", false, onBack)
        message(menu)
        name.setTextFieldListener { _, char -> if (char == '\r' || char == '\n') stage.keyboardFocus = seed }
        seed.setTextFieldListener { _, char -> if (char == '\r' || char == '\n') found() }
    }

    fun recover(onEnter: (ActiveColony, Boolean) -> Unit, onBack: () -> Unit) {
        val menu = show("Recuperar partida")
        val saves = saves()
        if (saves.isEmpty()) {
            menu.add(paragraph("Todavía no hay colonias guardadas.")).padTop(18f).padBottom(22f).row()
        } else {
            val entries = Table().top()
            for (entry in saves) {
                val button = ui.button(entry.name + "\n" + SAVE_DATE.format(entry.savedAt), false) { recover(entry, onEnter) }
                button.label.setEllipsis(true)
                entries.add<TextButton?>(button).growX().height(62f).padBottom(6f).row()
            }
            val scroll = ScrollPane(entries)
            scroll.setScrollingDisabled(true, false)
            scroll.setFadeScrollBars(false)
            menu.add<ScrollPane?>(scroll).height(minOf(350, saves.size * 68).toFloat()).padTop(20f).padBottom(16f).row()
            stage.scrollFocus = scroll
        }
        button(menu, "Volver", false, onBack)
        message(menu)
    }

    fun pause(
        colonyName: String,
        reading: WorldCalendar.Reading,
        text: String,
        actions: PauseActions,
        displayMode: (Boolean) -> Unit,
    ) {
        val menu = show("Colonia en pausa", displayMode = displayMode)
        menu.add(paragraph("$colonyName  ·  ${COLONY_DATE.format(reading.day.date)}  ${reading.time}")).padTop(12f).row()
        rule(menu)
        button(menu, "Guardar partida", true, actions.save)
        button(menu, "Seguir jugando", false, actions.resume)
        button(menu, "Volver al inicio", false, actions.home)
        button(menu, "Salir del juego", false, actions.exit)
        say(text)
        message(menu)
    }

    fun saving() {
        show("Guardando partida…").touchable = Touchable.disabled
    }

    fun clear() {
        panel = null
        notice = null
        displayOptions = null
    }

    fun layout() {
        val bottom = if (displayOptions == null) 0f else DISPLAY_OPTIONS_HEIGHT
        panel?.setBounds(0f, bottom, MENU_WIDTH, stage.height - bottom)
        displayOptions?.panel?.setBounds(0f, 0f, MENU_WIDTH, bottom)
    }

    fun say(text: String) {
        notice?.setText(text)
    }

    fun updateDisplayOptions() {
        val options = displayOptions ?: return
        val fullscreen = Gdx.graphics.isFullscreen
        options.windowed.isChecked = !fullscreen
        options.fullscreen.isChecked = fullscreen
    }

    private fun saves(): List<SavedColony> = try {
        useCases.execute(Colonies.LIST_SAVED, directory)
    } catch (failure: SaveException) {
        say(failure.message.orEmpty())
        emptyList()
    }

    private fun recover(entry: SavedColony, onEnter: (ActiveColony, Boolean) -> Unit) =
        open(onEnter, fresh = false) {
            useCases.execute(Colonies.OPEN, entry.file)
        }

    private inline fun open(onEnter: (ActiveColony, Boolean) -> Unit, fresh: Boolean, acquire: () -> ActiveColony) {
        val colony = try {
            acquire()
        } catch (failure: SaveException) {
            say(failure.message.orEmpty())
            return
        } catch (failure: IllegalArgumentException) {
            say(failure.message.orEmpty())
            return
        }
        onEnter(colony, fresh)
    }

    private fun show(title: String, headline: Boolean = false, displayMode: ((Boolean) -> Unit)? = null): Table {
        val menu = ui.panel(Theme.DARK)
        panel = menu
        notice = ui.label("", ui.small, Theme.GOLD).apply { setWrap(true) }
        menu.pad(38f)
        menu.defaults().left().growX()
        stage.addActor(menu)
        if (displayMode != null) addDisplayOptions(displayMode)
        menu.add(Image(art.emblem)).size(38f, 50f).left().growX().fill(false).align(Align.left).padBottom(18f).row()
        menu.add(ui.label(title, if (headline) ui.title else ui.heading, Theme.WHITE)).left().row()
        return menu
    }

    private fun addDisplayOptions(select: (Boolean) -> Unit) {
        val options = ui.panel(Theme.DARK).pad(0f, 38f, 16f, 38f)
        options.add(ui.label("Modo de pantalla", ui.small, Theme.SOFT)).left().growX()
        options.add(ui.label("F11", ui.small, Theme.SOFT)).right().row()
        val windowed = ui.displayOption("Ventana") { select(false) }
        val fullscreen = ui.displayOption("Pantalla completa") { select(true) }
        options.add<TextButton?>(windowed).growX().height(34f).padRight(6f)
        options.add<TextButton?>(fullscreen).growX().height(34f)
        displayOptions = DisplayOptions(options, windowed, fullscreen)
        updateDisplayOptions()
        stage.addActor(options)
    }

    private fun rule(menu: Table) {
        menu.add<Table?>(ui.panel(Theme.LINE)).height(1f).growX().padTop(14f).padBottom(14f).row()
    }

    private fun message(menu: Table) {
        menu.add<Label?>(notice).growX().padTop(8f).row()
    }

    private fun paragraph(text: String): Label = ui.label(text, ui.body, Theme.WHITE).apply { setWrap(true) }

    private fun button(menu: Table, text: String, primary: Boolean, action: () -> Unit) {
        menu.add<TextButton?>(ui.button(text, primary, action)).growX().height(43f).padBottom(7f).row()
    }

    private companion object {
        const val MENU_WIDTH = 430f
        const val DISPLAY_OPTIONS_HEIGHT = 74f
        val COLONY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
        val SAVE_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu  HH:mm:ss").withZone(ZoneId.systemDefault())
    }
}
