package com.colonystories.desktop

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.ui.TextField.TextFieldListener
import com.badlogic.gdx.scenes.scene2d.ui.Value
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.viewport.ScreenViewport
import com.colonystories.UseCases
import com.colonystories.colonies.Colonies
import com.colonystories.colonies.Colonies.Founding
import com.colonystories.colonies.Colonies.SaveRequest
import com.colonystories.colonies.Colonies.Saved
import com.colonystories.colonies.Colonies.Scenario
import com.colonystories.construction.Blueprints
import com.colonystories.construction.Blueprints.BedOwnership
import com.colonystories.construction.Blueprints.Cancellation
import com.colonystories.construction.Blueprints.ClearanceRequest
import com.colonystories.construction.Blueprints.DismantlingRequest
import com.colonystories.construction.Blueprints.DoorRequest
import com.colonystories.construction.Blueprints.PlacementRequest
import com.colonystories.construction.Blueprints.RoomProbe
import com.colonystories.construction.Blueprints.RoomRequest
import com.colonystories.construction.Blueprints.TraceRequest
import com.colonystories.desktop.PixelArt.CommandIcon
import com.colonystories.economy.Designations
import com.colonystories.economy.Designations.AreaRequest
import com.colonystories.economy.Designations.Crop
import com.colonystories.economy.Designations.PlantRequest
import com.colonystories.economy.Designations.Removal
import com.colonystories.economy.Designations.StockFilter
import com.colonystories.economy.Designations.StockRequest
import com.colonystories.economy.ReadEconomy
import com.colonystories.economy.ReadEconomy.ForageRequest
import com.colonystories.economy.ReadEconomy.Goods
import com.colonystories.economy.ReadEconomy.RockRequest
import com.colonystories.economy.Trade
import com.colonystories.inspection.Inspection
import com.colonystories.inspection.Inspection.ActivityRequest
import com.colonystories.inspection.Inspection.CellRequest
import com.colonystories.inspection.Inspection.LastRationRequest
import com.colonystories.inspection.Inspection.MindRequest
import com.colonystories.persistence.SaveException
import com.colonystories.playback.Playback
import com.colonystories.roles.Colonists
import com.colonystories.roles.Colonists.ProfessionSlots
import com.colonystories.simulation.BuildingType
import com.colonystories.simulation.Cell
import com.colonystories.simulation.Colony
import com.colonystories.simulation.Colony.Placement
import com.colonystories.simulation.Colony.TraceShape
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.DoorState
import com.colonystories.simulation.ColonySnapshot.PendingReturn
import com.colonystories.simulation.RoomPlan
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.TradePact
import com.colonystories.simulation.WorldCalendar
import com.colonystories.simulation.WorldCalendar.Reading
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
import java.nio.file.Path
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import org.lwjgl.glfw.GLFW
import org.lwjgl.glfw.GLFWWindowContentScaleCallbackI

internal class ColonyGame(
    private val directory: Path,
    private val useXWayland: Boolean,
    private val useCases: UseCases,
) : ApplicationAdapter() {
    private enum class Screen {
        HOME,
        NEW,
        RECOVER,
        COLONY,
        SAVE,
        LEAVE,
    }

    private enum class ResidentsView { CLOSED, LIST, CHRONICLE }

    private enum class Tool(val label: String, val icon: CommandIcon, val key: Int) {
        INSPECT("Inspección", CommandIcon.INSPECT, Input.Keys.NUM_1),
        CHOP("Tala", CommandIcon.CHOP, Input.Keys.NUM_2),
        STOCK("Acopio", CommandIcon.STOCK, Input.Keys.NUM_3),
        BUILD("Construir", CommandIcon.BUILD, Input.Keys.NUM_4),
        CLEAR("Quitar marcas", CommandIcon.CLEAR, Input.Keys.NUM_5),
        HARVEST("Bayas", CommandIcon.HARVEST, Input.Keys.NUM_6),
        PLANT("Plantar", CommandIcon.PLANT, Input.Keys.NUM_7),
        QUARRY("Piedra", CommandIcon.QUARRY, Input.Keys.NUM_8);

        fun selectsArea(): Boolean {
            return this != INSPECT && this != BUILD
        }
    }

    private val controls = Controls()
    private val viewport = ScreenViewport()
    private val statusMeasure = GlyphLayout()
    private val date: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm").withZone(ZoneId.systemDefault())
    private val colonyDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    private lateinit var stage: Stage
    private lateinit var ui: Theme
    private lateinit var art: PixelArt
    private var colonistInspector: ColonistInspector? = null
    private lateinit var map: MapPainter
    private lateinit var scenery: MapPainter
    private lateinit var minimap: Minimap
    private var screen = Screen.HOME
    private var activeWorld: WorldState? = null
    private val world
        get() = checkNotNull(activeWorld)

    private val snapshot
        get() = checkNotNull(view)

    private val colonyView
        get() = checkNotNull(snapshot.colony)

    private val resources
        get() = checkNotNull(economy)

    private val reading
        get() = checkNotNull(calendar)

    private var view: WorldSnapshot? = null
    private lateinit var illustration: WorldSnapshot
    private var economy: ReadEconomy.View? = null
    private lateinit var illustrationEconomy: ReadEconomy.View
    private var calendar: Reading? = null
    private var saveFile: Path? = null
    private var dirty = false
    private var grid = false
    private var closingApp = false
    private var showRoofs = false
    private var showInterior = false
    private var residentsView = ResidentsView.CLOSED
    private var rotation = 0
    private var displayScale = 1f
    private var tool = Tool.INSPECT
    private var stockFilter = StockFilter.WOOD
    private var planting = Crop.VEGETABLE
    private var blueprint = BuildingType.CABIN
    private var floorShape = TraceShape.FILL
    private var drawingRoom = false
    private var roomDraft: RoomPlan? = null
    private var personId: Long = 0
    private var henId: Long = 0
    private var buildingId: Long = 0
    private var selected: Cell? = null
    private var hover: Cell? = null
    private var dragStart: Cell? = null
    private var traceAnchor: Cell? = null
    private var tracePlacedAt: Cell? = null
    private var previewShift = false
    private var clock: Label? = null
    private var wood: Label? = null
    private var food: Label? = null
    private var stone: Label? = null
    private var cargo: Label? = null
    private var details: Label? = null
    private var tradeButton: TextButton? = null
    private var tradeReserveLabel: Label? = null
    private var tradeReserveLess: TextButton? = null
    private var tradeReserveMore: TextButton? = null
    private var tradeReserve = DEFAULT_TRADE_RESERVE
    private var notice: Label? = null
    private var play: TextButton? = null
    private var windowedOption: TextButton? = null
    private var fullscreenOption: TextButton? = null
    private var menu: Table? = null
    private var displayOptions: Table? = null
    private var header: Table? = null
    private var side: Table? = null
    private var bar: Table? = null
    private var residents: Table? = null
    private var residentScroll: ScrollPane? = null
    private var residentConversation: Label? = null
    private var chronicle: ChroniclePanel? = null
    private var minimapPanel: Table? = null
    private var statusPanel: Table? = null
    private var windowedWidth = 0
    private var windowedHeight = 0
    private var windowedX = 0
    private var windowedY = 0
    private var restoreWindowedBounds = false
    private var feedback = ""
    private var placement: Placement? = null
    private var trace: Colony.Trace? = null
    private var saves: List<Saved> = emptyList()

    override fun create() {
        stage = object : Stage(viewport) {
            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                val pane = chronicle?.scroll ?: residentScroll
                if (screen == Screen.COLONY && pane != null) {
                    val point = pointer(Gdx.input.x, Gdx.input.y)
                    if (hit(point.x, point.y, true)?.isDescendantOf(pane) == true) {
                        scrollFocus = pane
                    } else if (scrollFocus == pane || onMap(point)) {
                        scrollFocus = null
                    }
                }
                return super.scrolled(amountX, amountY)
            }
        }
        art = PixelArt()
        ui = Theme(art)
        map = MapPainter(art, ui.small, false)
        minimap = Minimap(map, art.pixel)
        scenery = MapPainter(art, ui.small, true)
        scenery.centerX = 34f
        scenery.centerY = 32f
        scenery.tile = 37f
        illustration = useCases.execute(Colonies.MENU_ILLUSTRATION, Unit)
        illustrationEconomy = useCases.execute(ReadEconomy.READ, illustration)
        Gdx.input.setInputProcessor(InputMultiplexer(stage, controls))
        watchDisplayScale()
        home()
    }

    private fun watchDisplayScale() {
        if (!usesPixelCoordinates()) return
        val window = (Gdx.graphics as Lwjgl3Graphics).getWindow()
        val handle = window.getWindowHandle()
        val contentScale = FloatArray(1)
        GLFW.glfwGetWindowContentScale(handle, contentScale, null)
        displayScale = max(1f, contentScale[0])
        GLFW.glfwSetWindowContentScaleCallback(
            handle,
            GLFWWindowContentScaleCallbackI { changedWindow: Long, xScale: Float, yScale: Float ->
                Gdx.app.postRunnable {
                    displayScale = max(1f, xScale)
                    updateViewport(Gdx.graphics.width, Gdx.graphics.height)
                }
            },
        )
    }

    private fun begin(next: Screen) {
        screen = next
        stage.clear()
        controls.lastPan = null
        dragStart = null
        notice = null
        displayOptions = null
        fullscreenOption = null
        windowedOption = fullscreenOption
    }

    private fun layoutScreen() {
        val width = stage.width
        val height = stage.height
        val mapTop: Float = height - HEADER_HEIGHT
        map.layout(width, TOOLBAR_HEIGHT.toFloat(), mapTop)
        scenery.layout(width, 0f, height)
        if (screen == Screen.COLONY) {
            header!!.setBounds(0f, mapTop, width, HEADER_HEIGHT.toFloat())
            bar!!.setBounds(0f, 0f, width, TOOLBAR_HEIGHT.toFloat())
            residents?.let { panel ->
                val top = mapTop - HUD_GAP
                val availableHeight = top - TOOLBAR_HEIGHT - HUD_GAP
                if (chronicle != null) {
                    panel.setSize(ChroniclePanel.WIDTH, min(ChroniclePanel.MAX_HEIGHT, availableHeight))
                } else {
                    panel.setHeight(min(panel.prefHeight, availableHeight))
                }
                panel.setPosition(HUD_GAP.toFloat(), top, Align.topLeft)
            }
            layoutRightPanels()
            val statusX = residents?.let { it.x + it.width + HUD_GAP } ?: HUD_GAP.toFloat()
            statusPanel!!.setPosition(statusX, (TOOLBAR_HEIGHT + HUD_GAP).toFloat())
        } else {
            val menuBottom = if (displayOptions == null) 0 else DISPLAY_OPTIONS_HEIGHT
            menu!!.setBounds(0f, menuBottom.toFloat(), MENU_WIDTH.toFloat(), height - menuBottom)
            if (displayOptions != null)
                displayOptions!!.setBounds(
                    0f,
                    0f,
                    MENU_WIDTH.toFloat(),
                    DISPLAY_OPTIONS_HEIGHT.toFloat(),
                )
        }
    }

    private fun layoutRightPanels() {
        var right: Float = stage.width - HUD_GAP
        val minimapBottom = (TOOLBAR_HEIGHT + HUD_GAP).toFloat()
        if (side != null) {
            val top: Float = stage.height - HEADER_HEIGHT - HUD_GAP
            var width: Int = INSPECTOR_WIDTH
            if (colonistInspector != null) {
                width = PERSON_INSPECTOR_WIDTH
                side!!
                    .getCell<ScrollPane?>(colonistInspector!!.pane())
                    .maxHeight(
                        top -
                            minimapBottom -
                            2 * PANEL_PADDING -
                            PERSON_TITLE_HEIGHT -
                            INSPECTOR_TITLE_GAP
                    )
                side!!.invalidate()
            }
            side!!.setSize(width.toFloat(), side!!.getPrefHeight())
            side!!.setPosition(right, top, Align.topRight)
            if (side!!.y < minimapBottom + minimapPanel!!.height + HUD_GAP) {
                right = side!!.x - HUD_GAP
            }
        }
        minimapPanel!!.setPosition(right, minimapBottom, Align.bottomRight)
    }

    private fun paragraph(text: String): Label {
        val label = ui.label(text, ui.body, Theme.WHITE)
        label.setWrap(true)
        return label
    }

    private fun rule(table: Table) {
        table.add<Table?>(ui.panel(Theme.LINE)).height(1f).growX().padTop(14f).padBottom(14f).row()
    }

    private fun menuButton(table: Table, text: String, primary: Boolean, action: () -> Unit) {
        table
            .add<TextButton?>(ui.button(text, primary, action))
            .growX()
            .height(43f)
            .padBottom(7f)
            .row()
    }

    private fun menuPanel(next: Screen, title: String): Table {
        begin(next)
        val panel = ui.panel(Theme.DARK)
        menu = panel
        panel.pad(38f)
        panel.defaults().left().growX()
        stage.addActor(panel)
        if (next == Screen.HOME || next == Screen.SAVE) addDisplayOptions()
        layoutScreen()
        panel
            .add<Image?>(Image(art.emblem))
            .size(38f, 50f)
            .left()
            .growX()
            .fill(false)
            .align(Align.left)
            .padBottom(18f)
            .row()
        val titleLabel =
            ui.label(title, if (next == Screen.HOME) ui.title else ui.heading, Theme.WHITE)
        panel.add<Label?>(titleLabel).left().row()
        return panel
    }

    private fun addDisplayOptions() {
        displayOptions = ui.panel(Theme.DARK)
        displayOptions!!.pad(0f, 38f, 16f, 38f)
        displayOptions!!
            .add<Label?>(ui.label("Modo de pantalla", ui.small, Theme.SOFT))
            .left()
            .growX()
        displayOptions!!.add<Label?>(ui.label("F11", ui.small, Theme.SOFT)).right().row()
        windowedOption = ui.displayOption("Ventana") { requestDisplayMode(false) }
        fullscreenOption =
            ui.displayOption("Pantalla completa") { requestDisplayMode(true) }
        displayOptions!!.add<TextButton?>(windowedOption).growX().height(34f).padRight(6f)
        displayOptions!!.add<TextButton?>(fullscreenOption).growX().height(34f)
        updateDisplayOptions()
        stage.addActor(displayOptions)
    }

    private fun updateDisplayOptions() {
        if (displayOptions == null) return
        val fullscreen = Gdx.graphics.isFullscreen()
        windowedOption!!.setChecked(!fullscreen)
        fullscreenOption!!.setChecked(fullscreen)
    }

    private fun requestDisplayMode(fullscreen: Boolean) {
        Gdx.app.postRunnable {
            val graphics = Gdx.graphics
            if (fullscreen != graphics.isFullscreen()) {
                val switched: Boolean
                if (fullscreen) {
                    restoreWindowedBounds = false
                    windowedWidth = graphics.width
                    windowedHeight = graphics.height
                    if (useXWayland) {
                        val window = (graphics as Lwjgl3Graphics).getWindow()
                        windowedX = window.getPositionX()
                        windowedY = window.getPositionY()
                    }
                    switched = graphics.setFullscreenMode(graphics.getDisplayMode())
                } else {
                    switched = graphics.setWindowedMode(windowedWidth, windowedHeight)
                    restoreWindowedBounds = useXWayland && switched
                }
                if (!switched) say("No se pudo cambiar el modo de pantalla.")
            }
            updateDisplayOptions()
        }
    }

    private fun home() {
        activeWorld = null
        view = null
        economy = null
        dirty = false
        val panel = menuPanel(Screen.HOME, "Colony\nStories")
        try {
            saves = useCases.execute(Colonies.LIST_SAVED, directory)
        } catch (failure: SaveException) {
            saves = mutableListOf<Saved>()
            feedback = failure.message!!
        }
        panel
            .add<Label?>(
                paragraph("Dos colonos y un claro del bosque donde levantar su primer refugio.")
            )
            .padTop(12f)
            .row()
        rule(panel)
        if (!saves.isEmpty()) menuButton(panel, "Continuar", true) { load(saves.first()) }
        menuButton(panel, "Nueva partida", saves.isEmpty()) { this.newGame() }
        menuButton(panel, "Recuperar partida", false) { this.recover() }
        menuButton(panel, "Salir", false) { Gdx.app.exit() }
        if (art.usesCuteFantasy()) {
            panel
                .add<Label?>(ui.label("Arte: Cute Fantasy Free · Kenmi", ui.small, Theme.SOFT))
                .padTop(12f)
                .row()
        }
        message(panel)
    }

    private fun message(panel: Table) {
        notice = ui.label(feedback, ui.small, Theme.GOLD)
        notice!!.setWrap(true)
        panel.add<Label?>(notice).growX().padTop(8f).row()
    }

    private fun newGame() {
        feedback = ""
        val panel = menuPanel(Screen.NEW, "Nueva partida")
        panel
            .add<Label?>(ui.label("Nombre de la colonia", ui.body, Theme.SOFT))
            .padTop(25f)
            .padBottom(6f)
            .row()
        val name = ui.field("Claro del Sur")
        name.setMaxLength(40)
        panel.add<TextField?>(name).height(42f).row()
        panel
            .add<Label?>(ui.label("Semilla del mapa", ui.body, Theme.SOFT))
            .padTop(18f)
            .padBottom(6f)
            .row()
        val seed = ui.field(ThreadLocalRandom.current().nextLong(1000000000).toString())
        seed.setMaxLength(20)
        panel.add<TextField?>(seed).height(42f).row()
        panel.add(ui.label("Escenario", ui.body, Theme.SOFT)).padTop(18f).padBottom(6f).row()
        var scenario = Scenario.CLEARING
        lateinit var scenarioButton: TextButton
        scenarioButton = ui.button(scenario.label, false) {
            scenario = if (scenario == Scenario.CLEARING) Scenario.EXPANDED else Scenario.CLEARING
            scenarioButton.setText(scenario.label)
        }
        panel.add(scenarioButton).height(42f).padBottom(24f).row()
        fun startColony() {
            if (name.getText().isBlank()) {
                say("Escribí un nombre para la colonia.")
                return
            }
            try {
                val colony =
                    useCases.execute(
                        Colonies.CREATE,
                        Founding(
                            name.getText().trim(),
                            seed.getText().trim().toLong(),
                            directory,
                            scenario,
                        ),
                    )
                enter(colony.world, colony.file, true)
            } catch (failure: NumberFormatException) {
                say("La semilla debe ser un entero de 64 bits.")
            }
        }
        menuButton(panel, "Fundar colonia", true, ::startColony)
        menuButton(panel, "Volver", false) { this.home() }
        message(panel)
        name.setTextFieldListener(
            TextFieldListener { field: TextField?, c: Char ->
                if (c == '\r' || c == '\n') stage.setKeyboardFocus(seed)
            }
        )
        seed.setTextFieldListener(
            TextFieldListener { field: TextField?, c: Char ->
                if (c == '\r' || c == '\n') startColony()
            }
        )
    }

    private fun recover() {
        feedback = ""
        val panel = menuPanel(Screen.RECOVER, "Recuperar partida")
        try {
            saves = useCases.execute(Colonies.LIST_SAVED, directory)
        } catch (error: SaveException) {
            saves = mutableListOf<Saved>()
            feedback = error.message!!
        }
        if (saves.isEmpty()) {
            panel
                .add<Label?>(paragraph("Todavía no hay colonias guardadas."))
                .padTop(18f)
                .padBottom(22f)
                .row()
        } else {
            val entries = Table().top()
            for (entry in saves) {
                val button =
                    ui.button(
                        entry.name + "\n" + date.format(entry.savedAt),
                        false,
                        { load(entry) },
                    )
                button.getLabel().setEllipsis(true)
                entries.add<TextButton?>(button).growX().height(62f).padBottom(6f).row()
            }
            val scroll = ScrollPane(entries)
            scroll.setScrollingDisabled(true, false)
            scroll.setFadeScrollBars(false)
            panel
                .add<ScrollPane?>(scroll)
                .height(min(350, saves.size * 68).toFloat())
                .padTop(20f)
                .padBottom(16f)
                .row()
            stage.setScrollFocus(scroll)
        }
        menuButton(panel, "Volver", false) { this.home() }
        message(panel)
    }

    private fun load(entry: Saved) {
        try {
            enter(useCases.execute(Colonies.OPEN, entry.file), entry.file, false)
        } catch (error: SaveException) {
            say(error.message!!)
        } catch (error: IllegalArgumentException) {
            say(error.message!!)
        }
    }

    private fun enter(colony: WorldState, file: Path, fresh: Boolean) {
        activeWorld = colony
        saveFile = file
        dirty = fresh
        useCases.execute(Playback.START_SESSION, Unit)
        tool = Tool.INSPECT
        stockFilter = StockFilter.WOOD
        planting = Crop.VEGETABLE
        buildingId = 0
        personId = buildingId
        henId = 0
        residentsView = ResidentsView.CLOSED
        showInterior = false
        showRoofs = false
        hover = null
        selected = hover
        drawingRoom = false
        roomDraft = null
        floorShape = TraceShape.FILL
        resetTrace()
        rotation = 0
        grid = false
        feedback =
            if (fresh) "Marcá bayas y plantá una huerta. Después pulsá Reanudar."
            else "Partida recuperada en pausa."
        refreshView()
        tradeReserve = colonyView.tradePolitics.votes.lastOrNull()?.reserve ?: DEFAULT_TRADE_RESERVE
        map.reset(snapshot.map)
        hud()
    }

    private fun refreshView() {
        view = useCases.execute(Colonies.SNAPSHOT, world)
        economy = useCases.execute(ReadEconomy.READ, snapshot)
        map.setWorldSize(snapshot.map)
        minimap.show(snapshot)
        calendar = snapshot.calendar()
        if (screen == Screen.COLONY) updatePreview()
    }

    private fun hud() {
        begin(Screen.COLONY)
        buildHeader()
        buildToolbar()
        residentConversation = null
        residentScroll = null
        chronicle = null
        residents = when (residentsView) {
            ResidentsView.CLOSED -> null
            ResidentsView.LIST -> residentList()
            ResidentsView.CHRONICLE -> ChroniclePanel(ui) {
                residentsView = ResidentsView.LIST
                hud()
            }.also { chronicle = it }.panel
        }
        if (residents != null) stage.addActor(residents)

        side = null
        details = null
        tradeButton = null
        tradeReserveLabel = null
        tradeReserveLess = null
        tradeReserveMore = null
        colonistInspector = null
        if (tool != Tool.INSPECT || selected != null || personId != 0L || henId != 0L) {
            val inspectorPanel = ui.hudPanel(Theme.PANEL)
            inspectorPanel.pad(PANEL_PADDING.toFloat())
            inspectorPanel.defaults().left().growX()
            side = inspectorPanel
            inspector(inspectorPanel)
            stage.addActor(inspectorPanel)
        }

        minimapPanel = ui.hudPanel(Theme.DARK)
        minimapPanel!!.pad(6f)
        minimapPanel!!
            .add<Label?>(ui.label("Minimapa", ui.small, Theme.SOFT))
            .left()
            .pad(0f, 3f, 4f, 0f)
            .row()
        minimap.setTouchable(if (personId == 0L) Touchable.enabled else Touchable.disabled)
        minimapPanel!!.add<Minimap?>(minimap).size(MINIMAP_SIZE.toFloat())
        minimapPanel!!.pack()
        stage.addActor(minimapPanel)

        statusPanel = ui.hudPanel(Theme.DARK)
        statusPanel!!.setTouchable(Touchable.disabled)
        statusPanel!!.setVisible(false)
        statusPanel!!.pad(6f, 10f, 6f, 10f)
        notice = ui.label("", ui.small, Theme.GOLD)
        notice!!.setWrap(true)
        statusPanel!!.add<Label?>(notice)
        stage.addActor(statusPanel)
        layoutScreen()
        updateHud()
    }

    private fun buildHeader() {
        header = ui.hudPanel(Theme.DARK)
        header!!.pad(0f, 10f, 0f, 10f)
        stage.addActor(header)
        header!!.add<Image?>(Image(art.emblem)).size(21f, 28f).padRight(7f)
        val colonyName = ui.label(snapshot.name, ui.button, Theme.WHITE)
        colonyName.setEllipsis(true)
        header!!.add<Label?>(colonyName).width(110f).left().padRight(8f)
        header!!
            .add<TextButton?>(
                ui.button(
                    "Habitantes " + colonyView.colonists.size,
                    residentsView != ResidentsView.CLOSED,
                    {
                        residentsView = if (residentsView == ResidentsView.CLOSED) ResidentsView.LIST
                        else ResidentsView.CLOSED
                        hud()
                    },
                )
            )
            .height(32f)
            .padRight(8f)
        wood = resource(art.logs, "Madera")
        food = resource(art.berries, "Raciones")
        stone = resource(art.stones, "Piedra")
        cargo = resource(art.commands.get(CommandIcon.STOCK), "Carga")
        header!!.add().expandX()
        clock = ui.label("", ui.small, Theme.SOFT)
        header!!.add<Label?>(clock).padLeft(6f).padRight(8f)
        play = ui.button("", true) { this.togglePause() }
        header!!.add<TextButton?>(play).width(100f).height(32f).padRight(4f)
        header!!
            .add<TextButton?>(
                ui.button(
                    useCases
                        .execute(
                            Playback.STATUS,
                            Unit,
                        )
                        .speed
                        .toString() + "×",
                    false,
                    { this.cycleSpeed() },
                )
            )
            .width(49f)
            .height(32f)
            .padRight(10f)
        header!!
            .add<TextButton?>(ui.button("Menú", false) { saveScreen("") })
            .width(66f)
            .height(32f)
    }

    private fun residentList(): Table {
        val list = Table().top()
        list.pad(8f)
        list.defaults().width(246f).growX()
        for (person in colonyView.colonists) {
            val row = Table()
            row.add<Image?>(Image(art.settlerPortrait(person.id))).size(21f, 27f).pad(3f, 2f, 3f, 7f)
            val pick =
                ui.button(
                    person.name + "  ·  " + person.role.label,
                    person.id == personId,
                    { inspectPerson(person.id) },
                )
            pick.getLabel().setAlignment(Align.left)
            row.add<TextButton?>(pick).growX().height(32f).pad(2f)
            list.add<Table?>(row).row()
        }
        val conversation = ui.label(residentConversationText(), ui.small, Theme.SOFT)
        conversation.setWrap(true)
        residentConversation = conversation
        list.add<Label?>(conversation).pad(8f, 3f, 0f, 3f).row()
        list.add(ui.button("Crónica", false) {
            residentsView = ResidentsView.CHRONICLE
            hud()
        }).height(32f).padTop(8f).row()

        list
            .add<Label?>(ui.label("Puestos por oficio", ui.button, Theme.WHITE))
            .left()
            .pad(11f, 3f, 5f, 0f)
            .row()
        val colony = colonyView
        for (role in ColonySnapshot.Role.PROFESSIONS) {
            val slots = colony.slots(role)
            val occupied = colony.occupiedSlots(role)
            val row = Table()
            row.add<Label?>(ui.label(role.label, ui.button, Theme.WHITE))
                .left()
                .expandX()
                .padLeft(3f)
            row.add<Label?>(
                    ui.label(
                        occupied.toString() + "/" + slots,
                        ui.small,
                        if (occupied < slots) Theme.GOLD else Theme.Companion.SOFT,
                    )
                )
                .padRight(8f)
            val fewer = ui.button("-", false) { setProfessionSlots(role, slots - 1) }
            val more = ui.button("+", false) { setProfessionSlots(role, slots + 1) }
            fewer.setDisabled(slots == 0)
            fewer.getLabel().setColor(Color.valueOf(if (slots == 0) Theme.SOFT else Theme.WHITE))
            more.setDisabled(slots == Int.MAX_VALUE)
            row.add<TextButton?>(fewer).size(29f, 28f).padRight(4f)
            row.add<TextButton?>(more).size(29f, 28f)
            list.add<Table?>(row).padBottom(3f).row()
        }
        val scroll = ScrollPane(list, ScrollPane.ScrollPaneStyle().apply {
            vScroll = ui.fill(Theme.DARK).apply { minWidth = 4f }
            vScrollKnob = ui.fill(Theme.SOFT).apply { minWidth = 4f }
        })
        scroll.setScrollingDisabled(true, false)
        scroll.setFadeScrollBars(false)
        residentScroll = scroll
        val panel = ui.hudPanel(Theme.PANEL)
        panel.add(scroll).grow()
        panel.pack()
        return panel
    }

    private fun residentConversationText(): String {
        val conversation = colonyView.lastConversation ?: return "Todavía no hubo charlas."
        val topic = conversation.topic
        val initiator = colonyView.colonists.first { it.id == conversation.initiatorId }
        val listener = colonyView.colonists.first { it.id == conversation.listenerId }
        return "Última charla · ${topic.label}\n" +
            "${initiator.name} · ${topic.stance(conversation.initiatorFavorsIdeal)}\n" +
            "${listener.name} · ${topic.stance(conversation.listenerFavorsIdeal)}"
    }

    private fun setProfessionSlots(role: ColonySnapshot.Role, slots: Int) {
        if (
            useCases.execute(
                Colonists.SET_PROFESSION_SLOTS,
                ProfessionSlots(world, role, slots),
            )
        ) {
            changed()
            hud()
        }
    }

    private fun buildToolbar() {
        bar = ui.hudPanel(Theme.DARK)
        stage.addActor(bar)
        bar!!.pad(6f, 6f, 6f, 6f)
        bar!!.add().expandX()
        addTools(Tool.INSPECT)
        addToolbarDivider()
        addTools(Tool.BUILD, Tool.STOCK)
        addToolbarDivider()
        addTools(Tool.CHOP, Tool.QUARRY, Tool.HARVEST, Tool.PLANT, Tool.CLEAR)
        addToolbarDivider()
        bar!!
            .add<Button?>(
                ui.command(
                    "Grilla",
                    CommandIcon.GRID,
                    null,
                    grid,
                    {
                        grid = !grid
                        hud()
                    },
                )
            )
            .height(34f)
            .padRight(4f)
        bar!!
            .add<Button?>(
                ui.command(
                    "Techos",
                    CommandIcon.ROOF,
                    Input.Keys.toString(Input.Keys.T),
                    showRoofs,
                    { this.toggleRoofs() },
                )
            )
            .height(34f)
        bar!!.add().expandX()
    }

    private fun addToolbarDivider() {
        bar!!.add<Table?>(ui.panel(Theme.LINE)).size(1f, 24f).pad(0f, 4f, 0f, 6f)
    }

    private fun addTools(vararg tools: Tool) {
        for (item in tools) bar!!.add<Button?>(commandButton(item)).height(34f).padRight(3f)
    }

    private fun commandButton(item: Tool): Button {
        return ui.command(
            item.label,
            item.icon,
            Input.Keys.toString(item.key),
            item == tool,
            { setTool(item) },
        )
    }

    private fun resource(icon: TextureRegion?, caption: String): Label {
        val metric = ui.hudPanel(Theme.PANEL)
        metric.pad(0f, 5f, 0f, 5f)
        metric.add<Image?>(Image(icon)).size(19f, 16f).padRight(5f)
        metric.add<Label?>(ui.label(caption, ui.small, Theme.SOFT)).padRight(6f)
        val value = ui.label("", ui.button, Theme.WHITE)
        metric.add<Label?>(value).minWidth(Value.prefWidth).left()
        header!!.add<Table?>(metric).height(32f).padRight(4f)
        return value
    }

    private fun inspector(side: Table) {
        val selected = selected
        val title: String?
        if (tool == Tool.BUILD) title = "Construir"
        else if (tool == Tool.CHOP) title = "Tala de árboles"
        else if (tool == Tool.HARVEST) title = "Recolectar bayas"
        else if (tool == Tool.QUARRY) title = "Recolectar piedra"
        else if (tool == Tool.PLANT) title = "Plantar"
        else if (tool == Tool.STOCK) title = "Acopio exterior"
        else if (tool == Tool.CLEAR) title = tool.label
        else if (personId != 0L) title = currentPerson().name
        else if (henId != 0L) title = "Gallina #$henId"
        else if (buildingId != 0L) {
            val site = currentBuilding()
            title = if (site.type == BuildingType.COOP) "Gallinero #$buildingId" else site.type.label
        } else title = "Inspector"
        val heading = Table()
        val titleLabel =
            ui.label(title, if (personId != 0L) ui.heading else ui.hudTitle, Theme.WHITE)
        titleLabel.setEllipsis(true)
        heading.add<Label?>(titleLabel).left().growX().minWidth(0f)
        heading
            .add<TextButton?>(ui.button("×", false) { setTool(Tool.INSPECT) })
            .size(26f)
            .padLeft(8f)
        if (personId != 0L) {
            side
                .add<Table?>(heading)
                .height(PERSON_TITLE_HEIGHT.toFloat())
                .padBottom(INSPECTOR_TITLE_GAP.toFloat())
                .row()
            val contentWidth: Int = PERSON_INSPECTOR_WIDTH - 2 * PANEL_PADDING
            colonistInspector =
                ColonistInspector(
                    ui,
                    contentWidth.toFloat(),
                    currentPerson(),
                    snapshot.generationSeed,
                )
            side.add<ScrollPane?>(colonistInspector!!.pane()).width(contentWidth.toFloat()).row()
            return
        }
        side.add<Table?>(heading).padBottom(INSPECTOR_TITLE_GAP.toFloat()).row()
        details = paragraph("")
        details!!.setWidth((INSPECTOR_WIDTH - PANEL_PADDING * 2).toFloat())
        side.add<Label?>(details).row()
        if (tool == Tool.BUILD) {
            side
                .add<TextButton?>(
                    ui.button(
                        "Cuarto",
                        drawingRoom,
                        {
                            drawingRoom = true
                            roomDraft = null
                            resetTrace()
                            updatePreview()
                            hud()
                        },
                    )
                )
                .height(36f)
                .padTop(7f)
                .row()
            val tools = Table()
            tools
                .defaults()
                .width((INSPECTOR_WIDTH - 2 * PANEL_PADDING) / 2f - 6)
                .height(34f)
                .pad(3f)
            for (row in
                listOf(
                    listOf(BuildingType.WALL, BuildingType.DOOR),
                    listOf(BuildingType.WOOD_FLOOR, BuildingType.STONE_FLOOR),
                    listOf(BuildingType.BED, BuildingType.CABIN),
                    listOf(BuildingType.DEPOT, BuildingType.COOP),
                    listOf(BuildingType.TRADE_POST),
                )) {
                for (type in row) tools.add<TextButton?>(
                    ui.compactButton(
                        type.label,
                        !drawingRoom && blueprint == type,
                        { selectBlueprint(type) },
                    )
                )
                tools.row()
            }
            side.add<Table?>(tools).padTop(4f).row()
            if (!drawingRoom && blueprint.isFloor) {
                val modes = Table()
                modes.defaults().uniformX().growX().height(31f).pad(3f)
                for (shape in listOf(TraceShape.FILL, TraceShape.LINE, TraceShape.AREA)) {
                    val label =
                        when (shape) {
                            TraceShape.FILL -> "Balde"
                            TraceShape.LINE -> "Línea"
                            TraceShape.AREA -> "Área"
                        }
                    modes.add<TextButton?>(
                        ui.compactButton(
                            label,
                            floorShape == shape,
                            {
                                floorShape = shape
                                resetTrace()
                                updatePreview()
                                hud()
                            },
                        )
                    )
                }
                side.add<Table?>(modes).padTop(4f).row()
            }
            if (!drawingRoom && !usesTrace()) {
                side
                    .add<TextButton?>(
                        ui.button("Girar plano   [R]", false) { this.rotate() }
                    )
                    .height(36f)
                    .padTop(7f)
                    .row()
            }
        } else if (tool == Tool.STOCK) {
            val filters = Table()
            var column = 0
            for (filter in StockFilter.entries) {
                filters
                    .add<TextButton?>(
                        ui.button(
                            filter.label,
                            filter == stockFilter,
                            {
                                stockFilter = filter
                                hud()
                            },
                        )
                    )
                    .uniformX()
                    .growX()
                    .height(34f)
                    .pad(3f)
                if (++column % 2 == 0) filters.row()
            }
            side.add<Table?>(filters).padTop(9f).row()
        } else if (tool == Tool.PLANT) {
            for (kind in listOf(Crop.VEGETABLE, Crop.ORCHARD)) {
                side
                    .add<TextButton?>(
                        ui.button(
                            kind.label,
                            planting == kind,
                            {
                                planting = kind
                                hud()
                            },
                        )
                    )
                    .height(36f)
                    .padTop(7f)
                    .row()
            }
            side
                .add<TextButton?>(
                    ui.button(
                        "Construir gallinero",
                        false,
                        {
                            blueprint = BuildingType.COOP
                            drawingRoom = false
                            setTool(Tool.BUILD)
                        },
                    )
                )
                .height(36f)
                .padTop(7f)
                .row()
        } else if (buildingId != 0L) {
            buildingControls(side)
        } else if (tool == Tool.INSPECT && selected != null && resources.plotAt(selected) != null) {
            side
                .add<TextButton?>(
                    ui.button(
                        "Retirar cultivo",
                        false,
                        {
                            if (
                                useCases.execute(
                                    Designations.REMOVE_PLANTING,
                                    Removal(world, selected),
                                )
                            ) {
                                changed()
                                say("Cultivo retirado.")
                                hud()
                            }
                        },
                    )
                )
                .height(36f)
                .padTop(12f)
                .row()
        }
    }

    private fun selectBlueprint(type: BuildingType) {
        blueprint = type
        drawingRoom = false
        roomDraft = null
        resetTrace()
        if (type == BuildingType.DOOR) rotation %= 2
        updatePreview()
        hud()
    }

    private fun layerAt(floor: Boolean): Building? {
        if (selected == null) return null
        return if (floor) world.colony().floorAt(selected) else world.colony().buildingAt(selected)
    }

    private fun buildingControls(side: Table) {
        val site = currentBuilding()
        val otherLayer = layerAt(!site.type.isFloor)
        if (otherLayer != null) {
            val label = if (otherLayer.type.isFloor) "Ver piso" else "Ver construcción"
            side
                .add<TextButton?>(
                    ui.button(
                        label,
                        false,
                        {
                            buildingId = otherLayer.id
                            showInterior = false
                            hud()
                        },
                    )
                )
                .height(32f)
                .padTop(8f)
                .row()
        }
        if (!site.complete) {
            side
                .add<TextButton?>(
                    ui.button("Cancelar plano", false) { this.cancelPlan() }
                )
                .height(36f)
                .padTop(8f)
                .row()
            return
        }
        if (colonyView.doors.containsKey(buildingId)) {
            val doors = Table()
            doors
                .add<TextButton?>(
                    ui.compactButton("Abrir puerta", false) { setDoor(true) }
                )
                .uniformX()
                .growX()
                .height(34f)
                .padRight(3f)
            doors
                .add<TextButton?>(
                    ui.compactButton("Cerrar puerta", false) { setDoor(false) }
                )
                .uniformX()
                .growX()
                .height(34f)
                .padLeft(3f)
            side.add<Table?>(doors).padTop(8f).row()
        }
        val dismantling = colonyView.dismantling.containsKey(buildingId)
        if (site.type == BuildingType.TRADE_POST && !dismantling) {
            val proposal = Table()
            val less = ui.compactButton("−", false) { adjustTradeReserve(-1) }
            val more = ui.compactButton("+", false) { adjustTradeReserve(1) }
            val reserve = ui.label("", ui.small, Theme.WHITE)
            tradeReserveLabel = reserve
            tradeReserveLess = less
            tradeReserveMore = more
            proposal.add(less).size(28f)
            proposal.add(reserve).expandX()
            proposal.add(more).size(28f)
            side.add(proposal).growX().padTop(8f).row()
            val button = ui.button("Votar el envío", true) { changeTrade(site.id) }
            tradeButton = button
            side.add<TextButton?>(button).height(36f).padTop(8f).row()
            side.add(ui.compactButton("Ver crónica de la asamblea", false) {
                residentsView = ResidentsView.CHRONICLE
                hud()
            }).height(32f).padTop(6f).row()
        }
        if (site.type == BuildingType.BED && !dismantling) {
            bedOwnerButton(side, "Sin dueño", 0)
            for (person in colonyView.colonists) bedOwnerButton(side, person.name, person.id)
        } else if (showRoofs && site.type.hasRoof()) {
            side
                .add<TextButton?>(
                    ui.button(
                        if (showInterior) "Ver exterior" else "Ver interior",
                        showInterior,
                        {
                            showInterior = !showInterior
                            hud()
                        },
                    )
                )
                .height(34f)
                .padTop(8f)
                .row()
        }
        side
            .add<TextButton?>(
                ui.button(
                    if (dismantling) "Cancelar desmontaje" else "Desmontar",
                    dismantling,
                    {
                        if (
                            useCases.execute(
                                Blueprints.SET_DISMANTLING,
                                DismantlingRequest(world, buildingId, !dismantling),
                            )
                        ) {
                            changed()
                            hud()
                        } else if (colonyView.tradePact?.let { it.postId == site.id && !it.received } == true) {
                            say("El puesto tiene un trueque en curso.")
                        } else {
                            say("Hay otra obra activa en la misma casilla.")
                        }
                    },
                )
            )
            .height(36f)
            .padTop(8f)
            .row()
    }

    private fun changeTrade(postId: Long) {
        val pact = colonyView.tradePact
        val cancel = pact?.postId == postId && pact.arrivalTick == null
        if (cancel) {
            if (!useCases.execute(Trade.CANCEL, Trade.Request(world, postId))) return
            feedback = "Trueque cancelado."
        } else {
            val vote = useCases.execute(Trade.VOTE, Trade.Proposal(world, postId, tradeReserve)) ?: return
            val result = if (vote.approved) "aprobó" else "rechazó"
            feedback = "La asamblea $result el envío · ${vote.support} de ${vote.ballots.size} a favor."
        }
        changed()
        updateHud()
    }

    private fun adjustTradeReserve(change: Int) {
        tradeReserve = (tradeReserve + change).coerceAtLeast(0)
        updateHud()
    }

    private fun tradeText(postId: Long): String {
        val offer = useCases.execute(Trade.OFFER, Trade.Request(world, postId))
        val pact = offer.pact
        val canCancel = pact?.postId == postId && pact.arrivalTick == null
        val active = pact?.received == false
        val reserve = if (active && pact.postId == postId) pact.reserve else tradeReserve
        val maxReserve = offer.freeRations - TradePact.RATIONS
        tradeReserveLabel?.setText("Reserva mínima · $reserve")
        tradeReserveLess?.isDisabled = active || tradeReserve == 0
        tradeReserveMore?.isDisabled = active || tradeReserve >= maxReserve
        tradeButton?.apply {
            setText(if (canCancel) "Cancelar trueque" else "Votar el envío")
            isDisabled = !canCancel && (!offer.canVote || tradeReserve > maxReserve)
            color.a = if (isDisabled) .6f else 1f
        }
        val header = "${TradePact.NEIGHBOR}\n${TradePact.RATIONS} raciones por ${TradePact.WOOD} de madera" +
            "\nRaciones libres en depósitos conectados · ${offer.freeRations}"
        val needed = (TradePact.RATIONS + tradeReserve - offer.freeRations).coerceAtLeast(0)
        val detail = when {
            !active && needed > 0 -> "Faltan $needed raciones para votar esta propuesta"
            pact == null || (pact.postId != postId && pact.received) ->
                "Entrega un día después de la salida"
            pact.postId != postId -> "Hay un trueque en curso en otro puesto"
            pact.received -> "Último envío · madera recibida"
            pact.arrivalTick == null -> {
                val loaded = "Cargadas · ${pact.stagedRations} / ${TradePact.RATIONS}"
                if (pact.stagedRations + offer.freeRations < TradePact.RATIONS + pact.reserve)
                    "$loaded\nEn espera de raciones para respetar la reserva"
                else "$loaded\nEntrega un día después de la salida"
            }
            else -> {
                val arrival = checkNotNull(pact.arrivalTick)
                val date = WorldCalendar.at(arrival, snapshot.generationSeed)
                if (snapshot.tick >= arrival) "Entrega pendiente · liberá la casilla del puesto"
                else "Madera en camino\nLlegada · ${colonyDate.format(date.day.date)} ${date.time}"
            }
        }
        return "$header\n$detail" + storageText(selected)
    }

    private fun setDoor(open: Boolean) {
        if (
            useCases.execute(
                Blueprints.SET_DOOR_OPEN,
                DoorRequest(world, buildingId, open),
            )
        )
            changed()
    }

    private fun cancelPlan() {
        val site = currentBuilding()
        if (!useCases.execute(Blueprints.CANCEL, Cancellation(world, buildingId))) return
        val otherLayer = layerAt(!site.type.isFloor)
        buildingId = if (otherLayer == null) 0 else otherLayer.id
        changed()
        feedback = "Plano cancelado."
        hud()
    }

    private fun bedOwnerButton(side: Table, label: String?, ownerId: Long) {
        side
            .add<TextButton?>(
                ui.button(
                    label,
                    currentBuilding().ownerId == ownerId,
                    {
                        if (
                            useCases.execute(
                                Blueprints.ASSIGN_BED_OWNER,
                                BedOwnership(world, buildingId, ownerId),
                            )
                        ) {
                            changed()
                            hud()
                        }
                    },
                )
            )
            .height(36f)
            .padTop(7f)
            .row()
    }

    private fun updateHud() {
        chronicle?.update(snapshot)
        val day = reading.day
        val weather =
            if (day.rainMm > 0) "Lluvia " + day.rainMm + " mm"
            else if (day.low < 0) "Helada" else "Seco"
        clock!!.setText(
            (colonyDate.format(day.date) +
                "  ·  " +
                reading.time +
                "  ·  " +
                day.season.label +
                "\n" +
                (if (reading.isDaylight) "Día" else "Noche") +
                "  ·  " +
                reading.temperature() +
                " °C  ·  " +
                weather)
        )
        play!!.setText(
            if (
                useCases
                    .execute(
                        Playback.STATUS,
                        Unit,
                    )
                    .paused
            )
                "Reanudar"
            else "Pausar"
        )
        wood!!.setText(resources.wood)
        food!!.setText(resources.food)
        stone!!.setText(resources.stone)
        cargo!!.setText(resources.carried)
        if (details != null) {
            var text = inspectorText()
            val cell = selected
            if (tool == Tool.INSPECT && cell != null) {
                val forage = useCases.execute(ReadEconomy.FORAGE, ForageRequest(world, cell))
                text += "\nForraje disponible · $forage"
            }
            if (tool == Tool.INSPECT && !colonyView.pendingReturns.isEmpty()) {
                val units: Int = colonyView.pendingReturns.sumOf(PendingReturn::units)
                text += "\nDevolución pendiente · " + units + " unidades"
            }
            details!!.setText(text)
        }
        if (colonistInspector != null) {
            val person = currentPerson()
            val other = colonyView.colonists.first { it.id != person.id }
            colonistInspector!!.updateRelationship(other.name, colonyView.relationship(person.id, other.id))
            val reaction = colonyView.tradePolitics.lastReaction(person.id)
            val motive = colonyView.tradePolitics.activeReaction(person.id, snapshot.tick)?.kind?.workMotive
            colonistInspector!!.updateTradeReaction(reaction?.description(), motive)
            val position: Cell = person.position
            map.centerOn(position.x + .5f, position.y + .5f)
            val activity = useCases.execute(Inspection.ACTIVITY, ActivityRequest(world, person))
            val ration =
                useCases.execute(
                    Inspection.LAST_RATION,
                    LastRationRequest(colonyView, person),
                )
            val mind =
                useCases.execute(
                    Inspection.MIND,
                    MindRequest(
                        colonyView,
                        person,
                        snapshot.generationSeed,
                    ),
                )
            colonistInspector!!.update(
                person,
                snapshot.generationSeed,
                activity,
                ration,
                resources,
                mind,
            )
        }
        if (side != null) layoutRightPanels()
        val status: String =
            if (tool == Tool.BUILD && placement != null && !placement!!.valid()) placement!!.reason
            else feedback
        if (!status.contentEquals(notice!!.getText())) {
            notice!!.setText(status)
            statusPanel!!.setVisible(!status.isEmpty())
            if (statusPanel!!.isVisible()) {
                statusMeasure.setText(ui.small, status)
                val width = min(390, ceil(statusMeasure.width.toDouble()).toInt() + 1).toFloat()
                notice!!.setWidth(width)
                statusPanel!!.getCell<Label?>(notice).width(width)
                statusPanel!!.pack()
            }
        }
    }

    private fun inspectorText(): String {
        val hover = hover
        val selected = selected
        if (tool == Tool.BUILD) {
            if (drawingRoom) {
                var outline = roomDraft
                if (outline == null && dragStart != null && hover != null)
                    outline = RoomPlan(dragStart!!, hover)
                val instruction =
                    if (roomDraft == null)
                        "Arrastrá entre dos esquinas. Dibujá al menos 3 × 4 para colocar una cama."
                    else "Hacé clic en un lado para ubicar la puerta."
                return if (outline == null) instruction
                else
                    (instruction +
                        "\nCosto total · " +
                        (outline.perimeter().size + 1) +
                        " de madera")
            }
            val instruction =
                when (blueprint) {
                    BuildingType.WALL ->
                        "Arrastrá o hacé Mayús + clic para continuar desde el último punto."
                    BuildingType.WOOD_FLOOR,
                    BuildingType.STONE_FLOOR ->
                        when (floorShape) {
                            TraceShape.FILL ->
                                "Hacé clic para rellenar. Arrastrá o usá Mayús + clic para trazar una línea."
                            TraceShape.LINE ->
                                "Arrastrá o hacé Mayús + clic para continuar desde el último punto."
                            TraceShape.AREA ->
                                "Arrastrá para pintar un rectángulo. Mayús + clic traza una línea."
                        }

                    BuildingType.DOOR -> "Hacé clic para colocar la puerta. Usá R para girarla."
                    BuildingType.BED -> "Colocá la cama de dos casillas dentro de un cuarto."
                    BuildingType.CABIN -> "Refugio de dos plazas."
                    BuildingType.DEPOT -> "Las casillas interiores guardan madera, piedra y comida."
                    BuildingType.COOP -> "Aloja dos gallinas. Dejá pasto libre cerca de la entrada."
                    BuildingType.TRADE_POST -> "Intercambia raciones del depósito por madera."
                }
            if (usesTrace() && trace == null) return instruction + "\nCosto total · —"
            val cost = if (trace == null) blueprint.materialUnits else trace!!.cost
            return instruction + "\nCosto total · " + cost + " de " + blueprint.material.label
        }
        if (tool == Tool.CHOP)
            return ("Hacé clic en un árbol o arrastrá para marcar varios. Cada árbol talado deja " +
                resources.treeWood +
                " de madera.")
        if (tool == Tool.HARVEST)
            return ("Hacé clic en un arbusto o arrastrá para marcar varios. " +
                "Las bayas cosechadas quedan en una pila de comida.")
        if (tool == Tool.QUARRY)
            return "Hacé clic o arrastrá para marcar rocas. Cada roca deja " +
                resources.rockStone +
                " de piedra."
        if (tool == Tool.PLANT)
            return ("Hacé clic o arrastrá sobre suelo fértil libre. " +
                (if (planting == Crop.VEGETABLE)
                    "La lechuga vuelve a sembrarse después de cada cosecha."
                else "El manzano injertado florece en primavera y da fruta en otoño.") +
                "\nLos colonos recogen lo que madura.")
        if (tool == Tool.STOCK)
            return ("Elegí qué guardar y pintá las casillas. Cada una admite una pila de hasta " +
                resources.stackLimit +
                " unidades.")
        if (tool == Tool.CLEAR)
            return ("Hacé clic o arrastrá para quitar marcas de tala, recolección y acopio. " +
                "Las pilas quedan en su lugar.")
        if (henId != 0L) {
            val hen = colonyView.hens.first { it.id == henId }
            val home = hen.homeId?.let { "Gallinero #$it" } ?: "Sin hogar"
            return "${hen.instinct.label}\n${hen.reason.label}\n" +
                "Hambre · ${hen.hunger} %\nCansancio · ${hen.fatigue} %\n$home" +
                if (hen.eggReady) "\nHuevo listo para poner" else ""
        }
        if (buildingId != 0L) {
            val b = currentBuilding()
            val blockage =
                useCases.execute(Blueprints.BLOCKAGE, ClearanceRequest(world, buildingId))
            val status = if (blockage.isEmpty()) "" else "\n" + blockage
            val door = doorText()
            val dismantled: Int? = colonyView.dismantling.get(buildingId)
            if (dismantled != null) {
                val hens = if (b.type == BuildingType.COOP) "\n" + coopText(b) else ""
                return ("Desmontaje · " +
                    dismantled +
                    " / " +
                    b.type.dismantleWork() +
                    "\nRecuperación · " +
                    b.type.salvageUnits() +
                    " de " +
                    b.type.material.label +
                    (if (b.delivered == 0) ""
                    else
                        "\nMaterial de reparación · " + b.delivered + " de " + b.material().label) +
                    door +
                    status +
                    hens)
            }
            if (!b.complete) {
                return ("Material entregado · " +
                    b.delivered +
                    " / " +
                    b.cost() +
                    " de " +
                    b.material().label +
                    "\nConstrucción · " +
                    b.progress +
                    " / " +
                    b.workNeeded() +
                    status)
            }
            if (b.type.isFloor) return "Piso terminado" + storageText(selected)
            if (b.type == BuildingType.BED) return bedText(b) + status
            if (b.type == BuildingType.WALL) return "Pared terminada" + status
            if (b.type == BuildingType.DOOR) return door.trimStart() + status
            val inside = b.layout().inside
            val use: String
            if (b.type == BuildingType.TRADE_POST) {
                use = tradeText(b.id)
            } else if (b.type == BuildingType.COOP) {
                use = coopText(b)
            } else if (b.type == BuildingType.CABIN) {
                val occupants: Int = colonyView.colonists.count { it.position in inside }
                use = "Plazas ocupadas: " + occupants + " / 2"
            } else {
                val stored = inside.sumOf { resources.unitsAt(it, Goods.WOOD) }
                val rations = inside.sumOf { resources.unitsAt(it, Goods.FOOD) }
                val stones = inside.sumOf { resources.unitsAt(it, Goods.STONE) }
                use =
                    stored.toString() +
                        " madera  ·  " +
                        stones +
                        " piedra\n" +
                        rations +
                        " raciones"
            }
            return (use +
                "\nEstado: " +
                b.condition / 100 +
                " %" +
                (if (b.needsRepair())
                    ("\nReparación: " +
                        b.progress +
                        " / " +
                        ColonySnapshot.REPAIR_WORK +
                        "\nMadera entregada: " +
                        b.delivered +
                        " / " +
                        ColonySnapshot.REPAIR_WOOD)
                else "") +
                door +
                status)
        }
        if (selected != null) {
            val colony = economy
            val plot = colony!!.plotAt(selected)
            if (plot != null) {
                return (plot.kind.label +
                    "\n" +
                    plot.status +
                    "\nHumedad del suelo: " +
                    plot.moisturePercent +
                    " %" +
                    "\nPor cosechar: " +
                    plot.units +
                    "\nRaciones por retirar: " +
                    colony.unitsAt(selected, Goods.FOOD))
            }
            val tree = colony.treeAt(selected)
            if (tree != null)
                return ("Árbol" +
                    (if (tree.marked) " marcado" else "") +
                    "\nTala: " +
                    tree.progress +
                    " / " +
                    resources.chopTicks)
            val bush = colony.bushAt(selected)
            if (bush != null)
                return ("Arbusto" +
                    (if (bush.marked) " marcado" else "") +
                    "\nRaciones por recolectar: " +
                    bush.units)
            val rock = colony.rockAt(selected)
            if (rock != null) {
                val blockage =
                    useCases.execute(ReadEconomy.ROCK_BLOCKAGE, RockRequest(world, selected))
                return ("Roca" +
                    (if (rock.marked) " marcada" else "") +
                    "\nExtracción · " +
                    rock.progress +
                    " / " +
                    resources.quarryWork +
                    "\nRinde " +
                    resources.rockStone +
                    " de piedra" +
                    (if (blockage.isEmpty()) "" else "\n" + blockage))
            }
            val terrain =
                when (snapshot.map.terrainAt(selected.x, selected.y)) {
                    Terrain.WATER -> "Agua"
                    Terrain.SOIL -> "Tierra"
                    Terrain.GRASS -> "Pasto"
                    Terrain.SAND -> "Arena"
                    Terrain.STONE -> "Piedra"
                }
            return (terrain + "  ·  " + selected.x + ", " + selected.y + storageText(selected))
        }
        return ""
    }

    private fun coopText(coop: Building): String {
        val nest = coop.layout().inside.first()
        val eggs = checkNotNull(resources.plotAt(nest)).units
        val waiting = resources.unitsAt(nest, Goods.FOOD)
        val residents = colonyView.hens.filter { it.homeId == coop.id }
        return buildString {
            append("${residents.size} ponedoras")
            for (hen in residents) append("\nGallina #${hen.id} · ${hen.instinct.label}")
            append("\nHuevos en el nido · $eggs / 6")
            if (waiting > 0) append("\nRaciones por retirar · $waiting")
        }
    }

    private fun doorText(): String {
        val door: DoorState? = colonyView.doors.get(buildingId)
        if (door == null) return ""
        return "\n" +
            when (door) {
                DoorState.CLOSED -> "Puerta cerrada"
                DoorState.HELD_OPEN -> "Puerta abierta por el jugador"
                DoorState.AUTO_OPEN -> "Puerta abierta para el paso"
                DoorState.CLOSING -> "La puerta se cerrará al quedar libre"
            }
    }

    private fun storageText(cell: Cell?): String {
        if (cell == null) return ""
        val filter = resources.stockpileAt(cell)
        val pile = resources.pileAt(cell)
        return ((if (filter == null) "" else "\nAcopio · " + filter.label) +
            (if (pile == null) "" else "\nPila · " + pile.units + " de " + pile.resource.label))
    }

    private fun bedText(bed: Building): String {
        val foot = bed.layout().footprint.first()
        val room: Int = useCases.execute(Blueprints.ROOM_SIZE, RoomProbe(world, foot))
        var status =
            if (room > 0) "Cuarto de " + room + " casillas\nLibre"
            else "Necesita un cuarto cerrado con puerta"
        var owner: String? = "Sin dueño"
        for (person in colonyView.colonists) {
            if (person.id == bed.ownerId) owner = person.name
            if (
                person.job.action == ColonySnapshot.Action.REST && person.job.buildingId == bed.id
            ) {
                status =
                    person.name +
                        (if (person.position.equals(foot)) " está durmiendo"
                        else " reservó esta cama")
            }
        }
        return status + "\nDueño: " + owner
    }

    private fun currentPerson(): Colonist {
        return colonyView.colonists.first { it.id == personId }
    }

    private fun currentBuilding(): Building {
        return colonyView.buildings.first { it.id == buildingId }
    }

    private fun inspectPerson(id: Long) {
        tool = Tool.INSPECT
        personId = id
        henId = 0
        buildingId = 0
        residentsView = ResidentsView.CLOSED
        showInterior = false
        selected = null
        feedback = ""
        hud()
    }

    private fun setTool(next: Tool) {
        tool = next
        resetTrace()
        roomDraft = null
        buildingId = 0
        personId = buildingId
        henId = 0
        showInterior = false
        selected = null
        feedback = ""
        updatePreview()
        hud()
    }

    private fun changed() {
        dirty = true
        refreshView()
    }

    private fun togglePause() {
        useCases.execute(Playback.TOGGLE_PAUSE, Unit)
        updateHud()
    }

    private fun toggleRoofs() {
        showRoofs = !showRoofs
        hud()
    }

    private fun cycleSpeed() {
        useCases.execute(Playback.CYCLE_SPEED, Unit)
        hud()
    }

    private fun rotate() {
        if (drawingRoom || usesTrace()) return
        rotation = (rotation + 1) % (if (blueprint == BuildingType.DOOR) 2 else 4)
        updatePreview()
        updateHud()
    }

    private fun updatePreview() {
        placement = null
        trace = null
        val hover = hover ?: return
        val roomDraft = roomDraft
        if (tool != Tool.BUILD) return
        if (!drawingRoom) {
            if (usesTrace()) {
                if (hover == tracePlacedAt && dragStart == null && !shiftHeld()) return
                trace =
                    useCases.execute(
                        Blueprints.PREVIEW_TRACE,
                        traceRequest(dragStart, hover),
                    )
                placement = trace!!.placement
            } else {
                placement =
                    useCases.execute(
                        Blueprints.PREVIEW,
                        PlacementRequest(world, blueprint, hover, rotation),
                    )
            }
        } else if (roomDraft != null) {
            if (roomDraft.doorRotation(hover) >= 0)
                placement =
                    useCases.execute(
                        Blueprints.PREVIEW_ROOM,
                        RoomRequest(world, roomDraft, hover),
                    )
        } else if (dragStart != null && dragStart != hover) {
            placement =
                useCases.execute(
                    Blueprints.PREVIEW_ROOM,
                    RoomRequest(world, RoomPlan(dragStart!!, hover), null),
                )
        }
    }

    private fun usesTrace(): Boolean {
        return blueprint == BuildingType.WALL || blueprint.isFloor
    }

    private fun resetTrace() {
        traceAnchor = null
        tracePlacedAt = null
    }

    private fun traceRequest(from: Cell?, to: Cell): TraceRequest {
        val start = from ?: to
        if (shiftHeld() && start == to) {
            val anchor = traceAnchor ?: start
            return TraceRequest(world, blueprint, anchor, to, TraceShape.LINE)
        }
        var shape = if (blueprint == BuildingType.WALL) TraceShape.LINE else floorShape
        if (shape == TraceShape.FILL && start != to) shape = TraceShape.LINE
        return TraceRequest(world, blueprint, start, to, shape)
    }

    private fun say(text: String) {
        feedback = text
        if (notice != null && screen != Screen.COLONY) notice!!.setText(text)
    }

    private fun saveScreen(text: String) {
        useCases.execute(Playback.PAUSE, Unit)
        feedback = text
        val panel = menuPanel(Screen.SAVE, "Colonia en pausa")
        panel
            .add<Label?>(
                paragraph(
                    (snapshot.name +
                        "  ·  " +
                        colonyDate.format(reading.day.date) +
                        "  " +
                        reading.time)
                )
            )
            .padTop(12f)
            .row()
        rule(panel)
        menuButton(
            panel,
            "Guardar partida",
            true,
            {
                if (save()) saveScreen("Partida guardada.")
            },
        )
        menuButton(
            panel,
            "Seguir jugando",
            false,
            {
                feedback = ""
                hud()
            },
        )
        menuButton(panel, "Volver al inicio", false) { leave(false) }
        menuButton(panel, "Salir del juego", false) { leave(true) }
        message(panel)
    }

    private fun save(): Boolean {
        try {
            useCases.execute(Colonies.SAVE, SaveRequest(checkNotNull(saveFile), snapshot))
            dirty = false
            return true
        } catch (error: SaveException) {
            say(error.message!!)
            return false
        } catch (error: IllegalArgumentException) {
            say(error.message!!)
            return false
        }
    }

    private fun leave(quit: Boolean) {
        if (!dirty) {
            finishExit(quit)
            return
        }
        useCases.execute(Playback.PAUSE, Unit)
        closingApp = quit
        feedback = ""
        val panel = menuPanel(Screen.LEAVE, "Guardar cambios")
        panel
            .add<Label?>(paragraph("Hay avances pendientes en " + snapshot.name + "."))
            .padTop(12f)
            .row()
        rule(panel)
        menuButton(
            panel,
            "Guardar y salir",
            true,
            {
                if (save()) finishExit(closingApp)
            },
        )
        menuButton(panel, "Descartar y salir", false) { finishExit(closingApp) }
        menuButton(
            panel,
            "Seguir jugando",
            false,
            {
                feedback = ""
                hud()
            },
        )
        message(panel)
    }

    private fun finishExit(quit: Boolean) {
        dirty = false
        feedback = ""
        if (quit) Gdx.app.exit() else home()
    }

    fun closeWindow(): Boolean {
        if (activeWorld == null || !dirty) return true
        leave(true)
        return false
    }

    private fun mapAction(from: Cell, to: Cell) {
        if (!tool.selectsArea() && !snapshot.map.contains(to.x, to.y)) return
        when (tool) {
            Tool.INSPECT -> {
                val selection =
                    useCases.execute(
                        Inspection.INSPECT_CELL,
                        CellRequest(world, to, personId, colonyView, henId),
                    )
                if (selection.personId != 0L) {
                    inspectPerson(selection.personId)
                    return
                }
                personId = 0
                henId = selection.henId
                selected = selection.cell
                if (buildingId != selection.buildingId) showInterior = false
                buildingId = selection.buildingId
                feedback = ""
            }

            Tool.BUILD -> {
                if (drawingRoom) {
                    placeRoom(from, to)
                    return
                }
                if (usesTrace()) {
                    placeTrace(from, to)
                    return
                }
                try {
                    buildingId =
                        useCases.execute(
                            Blueprints.PLACE,
                            PlacementRequest(world, blueprint, to, rotation),
                        )
                } catch (rejection: IllegalArgumentException) {
                    say(rejection.message!!)
                    return
                }
                selected = to
                tool = Tool.INSPECT
                changed()
                feedback = "Plano colocado."
            }

            Tool.CHOP,
            Tool.HARVEST,
            Tool.STOCK,
            Tool.CLEAR,
            Tool.PLANT,
            Tool.QUARRY -> {
                val area = Designations.Area(from, to, snapshot.map)
                val effects =
                    when (tool) {
                        Tool.CHOP ->
                            useCases.execute(
                                Designations.MARK_TREES,
                                AreaRequest(world, area),
                            )

                        Tool.HARVEST ->
                            useCases.execute(
                                Designations.MARK_BUSHES,
                                AreaRequest(world, area),
                            )

                        Tool.QUARRY ->
                            useCases.execute(
                                Designations.MARK_ROCKS,
                                AreaRequest(world, area),
                            )

                        Tool.STOCK ->
                            useCases.execute(
                                Designations.ADD_STOCKPILES,
                                StockRequest(world, area, stockFilter),
                            )

                        Tool.CLEAR -> useCases.execute(Designations.CLEAR, AreaRequest(world, area))
                        Tool.PLANT ->
                            useCases.execute(
                                Designations.PLANT,
                                PlantRequest(world, area, planting),
                            )

                        else -> throw IllegalStateException("La herramienta no marca áreas.")
                    }
                if (effects.changed()) changed()
                feedback =
                    when (tool) {
                        Tool.CHOP -> "Árboles marcados: " + effects.trees
                        Tool.HARVEST -> "Arbustos marcados: " + effects.bushes
                        Tool.QUARRY -> "Rocas marcadas · " + effects.rocks
                        Tool.STOCK -> "Casillas de acopio actualizadas: " + effects.stockpiles
                        Tool.PLANT ->
                            if (effects.plantings > 0) "Casillas plantadas: " + effects.plantings
                            else "Hace falta suelo fértil libre."
                        Tool.CLEAR ->
                            ("Marcas de tala quitadas: " +
                                effects.trees +
                                "\nMarcas de recolección quitadas: " +
                                (effects.bushes + effects.rocks) +
                                "\nCasillas de acopio quitadas: " +
                                effects.stockpiles)

                        else -> throw IllegalStateException("La herramienta no marca áreas.")
                    }
            }
        }
        hud()
    }

    private fun placeTrace(from: Cell, to: Cell) {
        val request = traceRequest(from, to)
        val trace = useCases.execute(Blueprints.PREVIEW_TRACE, request)
        this.trace = trace
        placement = trace.placement
        if (!placement!!.valid()) {
            say(placement!!.reason)
            return
        }
        traceAnchor =
            if (request.shape == TraceShape.LINE && !trace.cells.isEmpty()) trace.cells.last()
            else to
        tracePlacedAt = to
        if (trace.cells.isEmpty()) {
            feedback = ""
            updatePreview()
            return
        }
        val count = useCases.execute(Blueprints.PLACE_TRACE, request).size
        changed()
        feedback = if (count == 1) "Se colocó 1 plano." else "Se colocaron " + count + " planos."
    }

    private fun placeRoom(from: Cell, to: Cell) {
        val draft = roomDraft
        if (draft == null) {
            val proposal = RoomPlan(from, to)
            val check =
                useCases.execute(Blueprints.PREVIEW_ROOM, RoomRequest(world, proposal, null))
            if (!check.valid()) {
                say(check.reason)
                return
            }
            roomDraft = proposal
            feedback = ""
            updatePreview()
            hud()
            return
        }
        try {
            buildingId = useCases.execute(Blueprints.PLACE_ROOM, RoomRequest(world, draft, to))
        } catch (rejection: IllegalArgumentException) {
            say(rejection.message!!)
            return
        }
        roomDraft = null
        selected = to
        tool = Tool.INSPECT
        changed()
        feedback = "Plano del cuarto colocado."
        hud()
    }

    private fun pointer(x: Int, y: Int): Vector2 {
        return stage.screenToStageCoordinates(Vector2(x.toFloat(), y.toFloat()))
    }

    private fun onMap(p: Vector2): Boolean {
        return map.contains(p.x, p.y) &&
            !covers(side, p) &&
            !covers(residents, p) &&
            !covers(minimapPanel, p)
    }

    private fun covers(actor: Actor?, point: Vector2): Boolean {
        return actor != null &&
            point.x >= actor.x &&
            point.x < actor.getRight() &&
            point.y >= actor.y &&
            point.y < actor.getTop()
    }

    private fun updateHover() {
        val p = pointer(Gdx.input.x, Gdx.input.y)
        val cell = if (onMap(p)) map.cell(p.x, p.y) else null
        val moved = cell != hover
        val shift: Boolean = shiftHeld()
        if (moved) tracePlacedAt = null
        if (moved || previewShift != shift) {
            hover = cell
            previewShift = shift
            updatePreview()
        }
    }

    private inner class Controls : InputAdapter() {
        var lastPan: Vector2? = null

        override fun touchDown(x: Int, y: Int, pointer: Int, button: Int): Boolean {
            val p = pointer(x, y)
            if (screen != Screen.COLONY || !onMap(p)) return false
            if (button == Input.Buttons.LEFT) dragStart = map.cell(p.x, p.y)
            else if (personId == 0L) lastPan = p else return false
            return true
        }

        override fun touchDragged(x: Int, y: Int, pointer: Int): Boolean {
            if (screen != Screen.COLONY || lastPan == null) return false
            val p = pointer(x, y)
            map.pan((lastPan!!.x - p.x) / map.tile, (lastPan!!.y - p.y) / map.tile)
            lastPan = p
            return true
        }

        override fun touchUp(x: Int, y: Int, pointer: Int, button: Int): Boolean {
            lastPan = null
            if (button != Input.Buttons.LEFT) return false
            val start = dragStart
            dragStart = null
            val p = pointer(x, y)
            if (screen != Screen.COLONY || start == null || !onMap(p)) {
                if (screen == Screen.COLONY) updatePreview()
                return false
            }
            val destination = map.cell(p.x, p.y)
            hover = destination
            if (tool != Tool.BUILD || !usesTrace() || drawingRoom) updatePreview()
            mapAction(start, destination)
            return true
        }

        override fun scrolled(dx: Float, dy: Float): Boolean {
            if (screen != Screen.COLONY || !onMap(pointer(Gdx.input.x, Gdx.input.y))) return false
            map.tile = Math.clamp(Math.round(map.tile - dy * 4).toLong(), 18, 64).toFloat()
            map.centerOn(map.centerX, map.centerY)
            return true
        }

        override fun keyDown(key: Int): Boolean {
            if (key == Input.Keys.F11) {
                requestDisplayMode(!Gdx.graphics.isFullscreen())
                return true
            }
            if (key == Input.Keys.ESCAPE) {
                when (screen) {
                    Screen.HOME -> Gdx.app.exit()
                    Screen.COLONY -> saveScreen("")
                    Screen.SAVE,
                    Screen.LEAVE -> {
                        feedback = ""
                        hud()
                    }

                    Screen.RECOVER,
                    Screen.NEW -> {
                        feedback = ""
                        home()
                    }
                }
                return true
            }
            if (screen != Screen.COLONY) return false
            for (item in Tool.entries) {
                if (key == item.key) {
                    setTool(item)
                    return true
                }
            }
            when (key) {
                Input.Keys.SPACE -> togglePause()
                Input.Keys.T -> toggleRoofs()
                Input.Keys.R -> {
                    if (tool == Tool.BUILD) rotate()
                }

                else -> {
                    return false
                }
            }
            return true
        }
    }

    private fun key(a: Int, b: Int): Boolean {
        return Gdx.input.isKeyPressed(a) || Gdx.input.isKeyPressed(b)
    }

    private fun playFrame(dt: Float) {
        if (personId == 0L) {
            val distance = dt * 420 / map.tile
            if (key(Input.Keys.A, Input.Keys.LEFT)) map.pan(-distance, 0f)
            if (key(Input.Keys.D, Input.Keys.RIGHT)) map.pan(distance, 0f)
            if (key(Input.Keys.W, Input.Keys.UP)) map.pan(0f, distance)
            if (key(Input.Keys.S, Input.Keys.DOWN)) map.pan(0f, -distance)
        }
        updateHover()
        val ticks: Int =
            useCases.execute(
                Playback.ADVANCE_FRAME,
                com.colonystories.playback.Playback.Frame(world, dt),
            )
        if (ticks > 0) {
            val wasPlan = buildingId != 0L && !currentBuilding().complete
            val lastConversation = colonyView.lastConversation
            changed()
            if (residentConversation != null && lastConversation != colonyView.lastConversation) {
                residentConversation!!.setText(residentConversationText())
                layoutScreen()
            }
            if (buildingId != 0L && colonyView.buildings.none { it.id == buildingId }) {
                var exposed = layerAt(false)
                if (exposed == null) exposed = layerAt(true)
                buildingId = if (exposed == null) 0 else exposed.id
                showInterior = false
                hud()
            } else if (wasPlan && currentBuilding().complete) {
                hud()
            }
        }
        updateHud()
    }

    override fun render() {
        val dt = min(.15f, Gdx.graphics.getDeltaTime())
        if (screen == Screen.COLONY) playFrame(dt)
        Gdx.gl.glClearColor(.10f, .12f, .10f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        stage.getViewport().apply()
        val batch = stage.getBatch()
        batch.setProjectionMatrix(stage.getCamera().combined)
        batch.begin()
        if (screen == Screen.COLONY) {
            val hover = hover
            val placement = placement
            val trace = trace
            val traceAnchor = traceAnchor
            map.draw(
                batch,
                snapshot,
                resources,
                grid,
                showRoofs,
                if (henId != 0L) henId else personId,
                if (showInterior) buildingId else 0,
                selected,
            )
            if (tool == Tool.BUILD && drawingRoom) {
                var outline = roomDraft
                if (outline == null && hover != null) outline = RoomPlan(dragStart ?: hover, hover)
                if (outline != null)
                    map.roomPreview(
                        batch,
                        outline,
                        if (roomDraft != null) hover else null,
                        snapshot.map,
                        placement,
                    )
            } else if (tool == Tool.BUILD && trace != null)
                map.tracePreview(batch, blueprint, trace)
            else if (hover != null && tool == Tool.BUILD && placement != null)
                map.preview(
                    batch,
                    blueprint,
                    hover,
                    rotation,
                    placement,
                )
            else if (hover != null && tool.selectsArea())
                map.selection(
                    batch,
                    dragStart ?: hover,
                    hover,
                    snapshot.map,
                    tool == Tool.CLEAR,
                )
            if (
                tool == Tool.BUILD &&
                    !drawingRoom &&
                    usesTrace() &&
                    shiftHeld() &&
                    traceAnchor != null
            )
                map.traceAnchor(
                    batch,
                    traceAnchor,
                )
        } else if (activeWorld != null) {
            scenery.draw(batch, snapshot, resources, false, showRoofs, 0, 0, null)
        } else {
            scenery.draw(batch, illustration, illustrationEconomy, false, true, 0, 0, null)
        }
        batch.setColor(Color.WHITE)
        batch.end()
        stage.act(dt)
        stage.draw()
    }

    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (restoreWindowedBounds && !Gdx.graphics.isFullscreen()) {
            restoreWindowedBounds = false
            // Reapply the client bounds after Mutter attaches the frame.
            Gdx.app.postRunnable {
                if (Gdx.graphics.isFullscreen()) return@postRunnable
                val window = (Gdx.graphics as Lwjgl3Graphics).getWindow()
                GLFW.glfwSetWindowSize(window.getWindowHandle(), windowedWidth, windowedHeight)
                window.setPosition(windowedX, windowedY)
            }
        }
        updateViewport(width, height)
        updateDisplayOptions()
    }

    private fun updateViewport(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val fitScale = min(width / MIN_UI_WIDTH.toFloat(), height / MIN_UI_HEIGHT.toFloat())
        viewport.setUnitsPerPixel(1f / min(displayScale, fitScale))
        viewport.update(width, height, true)
        controls.lastPan = null
        dragStart = null
        layoutScreen()
    }

    override fun dispose() {
        if (usesPixelCoordinates()) {
            val window = (Gdx.graphics as Lwjgl3Graphics).getWindow()
            GLFW.glfwSetWindowContentScaleCallback(window.getWindowHandle(), null)!!.free()
        }
        stage.dispose()
        ui.dispose()
        minimap.dispose()
        art.dispose()
    }

    companion object {
        const val MIN_UI_WIDTH: Int = 1200
        const val MIN_UI_HEIGHT: Int = 720
        private const val DEFAULT_TRADE_RESERVE = 3
        private const val HEADER_HEIGHT = 50
        private const val TOOLBAR_HEIGHT = 48
        private const val HUD_GAP = 10
        private const val INSPECTOR_WIDTH = 282
        private const val PERSON_INSPECTOR_WIDTH = 314
        private const val PANEL_PADDING = 12
        private const val MINIMAP_SIZE = 142
        private const val PERSON_TITLE_HEIGHT = 34
        private const val INSPECTOR_TITLE_GAP = 8
        private const val MENU_WIDTH = 430
        private const val DISPLAY_OPTIONS_HEIGHT = 74

        private fun shiftHeld(): Boolean {
            return Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) ||
                Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)
        }
    }
}
