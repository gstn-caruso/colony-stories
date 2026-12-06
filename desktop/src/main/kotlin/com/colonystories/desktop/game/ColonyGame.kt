package com.colonystories.desktop.game

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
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
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Scaling
import com.badlogic.gdx.utils.viewport.ScreenViewport
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.PixelArt.CommandIcon
import com.colonystories.desktop.hud.description
import com.colonystories.desktop.hud.ColonyHeader
import com.colonystories.desktop.hud.HudPanelPosition
import com.colonystories.desktop.hud.ResidentsPanel
import com.colonystories.desktop.hud.ResidentsPanel.View as ResidentsView
import com.colonystories.desktop.inspection.ColonistInspector
import com.colonystories.desktop.inspection.MapSelectionDetails
import com.colonystories.desktop.inspection.TradeInspector
import com.colonystories.desktop.map.MapPainter
import com.colonystories.desktop.map.Minimap
import com.colonystories.desktop.saves.ColonySaveWriter
import com.colonystories.desktop.saves.ColonySaveWriter.Destination
import com.colonystories.desktop.ui.Theme
import com.colonystories.desktop.window.WindowDisplay
import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.colony.Colony.Placement
import com.colonystories.simulation.colony.Colony.TraceShape
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonies.Colonies.Founding
import com.colonystories.usecases.colonies.Colonies.Scenario
import com.colonystories.usecases.colonists.Colonists
import com.colonystories.usecases.colonists.Colonists.ProfessionSlots
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.construction.Blueprints.BedOwnership
import com.colonystories.usecases.construction.Blueprints.Cancellation
import com.colonystories.usecases.construction.Blueprints.DismantlingRequest
import com.colonystories.usecases.construction.Blueprints.DoorRequest
import com.colonystories.usecases.construction.Blueprints.PlacementRequest
import com.colonystories.usecases.construction.Blueprints.RoomRequest
import com.colonystories.usecases.construction.Blueprints.TraceRequest
import com.colonystories.usecases.economy.Designations
import com.colonystories.usecases.economy.Designations.AreaRequest
import com.colonystories.usecases.economy.Designations.Crop
import com.colonystories.usecases.economy.Designations.PlantRequest
import com.colonystories.usecases.economy.Designations.Removal
import com.colonystories.usecases.economy.Designations.StockFilter
import com.colonystories.usecases.economy.Designations.StockRequest
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.inspection.Inspection
import com.colonystories.usecases.inspection.Inspection.ActivityRequest
import com.colonystories.usecases.inspection.Inspection.CellRequest
import com.colonystories.usecases.inspection.Inspection.LastRationRequest
import com.colonystories.usecases.inspection.Inspection.MindRequest
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository.SavedColony
import java.nio.file.Path
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Coordina las pantallas, el ciclo de libGDX y las operaciones de la partida activa. */
internal class ColonyGame(
    private val directory: Path,
    useXWayland: Boolean,
    private val useCases: UseCases,
) : ApplicationAdapter() {
    private enum class Screen {
        HOME,
        NEW,
        RECOVER,
        COLONY,
        SAVE,
        LEAVE,
        SAVING,
    }

    private enum class BuildCategory(val label: String, vararg val types: BuildingType) {
        SHELTER("Refugio", BuildingType.CABIN, BuildingType.BED),
        STRUCTURE(
            "Estructura",
            BuildingType.WALL,
            BuildingType.DOOR,
            BuildingType.WOOD_FLOOR,
            BuildingType.STONE_FLOOR,
        ),
        SERVICES("Servicios", BuildingType.DEPOT, BuildingType.COOP, BuildingType.TRADE_POST),
    }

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

        fun isGathering(): Boolean = this == CHOP || this == HARVEST || this == QUARRY
    }

    private val controls = Controls()
    private val viewport = ScreenViewport()
    private val statusMeasure = GlyphLayout()
    private val date: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/uuuu  HH:mm:ss").withZone(ZoneId.systemDefault())
    private val colonyDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    private lateinit var stage: Stage
    private lateinit var ui: Theme
    private lateinit var art: PixelArt
    private val selectionDetails = MapSelectionDetails(useCases)
    private lateinit var tradeInspector: TradeInspector
    private var colonistInspector: ColonistInspector? = null
    private lateinit var map: MapPainter
    private lateinit var scenery: MapPainter
    private lateinit var minimap: Minimap
    private var screen = Screen.HOME
    private var activeSession: ColonySession? = null
    private val session
        get() = checkNotNull(activeSession)

    private val world
        get() = session.world

    private val snapshot
        get() = session.view.snapshot

    private val colonyView
        get() = checkNotNull(snapshot.colony)

    private val resources
        get() = session.view.economy

    private val reading
        get() = session.view.calendar

    private lateinit var illustration: WorldSnapshot
    private lateinit var illustrationEconomy: ReadEconomy.View
    private var grid = false
    private var showRoofs = false
    private var showInterior = false
    private var residentsView: ResidentsView? = null
    private var rotation = 0
    private val display = WindowDisplay(useXWayland)
    private var tool = Tool.INSPECT
    private var gatheringTool = Tool.HARVEST
    private var stockFilter = StockFilter.WOOD
    private var stockPriority = StockPriority.NORMAL
    private var planting = Crop.VEGETABLE
    private var blueprint = BuildingType.CABIN
    private var buildCategory = BuildCategory.SHELTER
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
    private var inspectorSubject: Label? = null
    private var details: Label? = null
    private var notice: Label? = null
    private var windowedOption: TextButton? = null
    private var fullscreenOption: TextButton? = null
    private var menu: Table? = null
    private var displayOptions: Table? = null
    private lateinit var header: ColonyHeader
    private var rightPanel: Table? = null
    private var rightScroll: ScrollPane? = null
    private var bar: Table? = null
    private var residentsPanel: ResidentsPanel? = null
    private var minimapPanel: Table? = null
    private var minimapExpanded = true
    private var minimapInFront = false
    private val hudBounds = Rectangle()
    private val contextPosition = HudPanelPosition(1f, 1f)
    private val minimapPosition = HudPanelPosition(0f, 0f)
    private var statusPanel: Table? = null
    private var feedbackTime = 0f
    private var feedback = ""
        set(value) {
            field = value
            feedbackTime = if (value.isEmpty()) 0f else FEEDBACK_SECONDS
        }
    private var placement: Placement? = null
    private var trace: Colony.Trace? = null
    private var saves: List<SavedColony> = emptyList()

    override fun create() {
        stage = object : Stage(viewport) {
            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                if (screen == Screen.COLONY) {
                    val point = pointer(Gdx.input.x, Gdx.input.y)
                    val pane = rightScroll
                    val target = hit(point.x, point.y, true)
                    scrollFocus = pane?.takeIf { target?.isDescendantOf(it) == true }
                }
                return super.scrolled(amountX, amountY)
            }
        }
        art = PixelArt()
        ui = Theme(art)
        tradeInspector = TradeInspector(ui, useCases)
        map = MapPainter(art, ui.small, false)
        minimap = Minimap(map, art.pixel)
        scenery = MapPainter(art, ui.small, true)
        scenery.centerX = 34f
        scenery.centerY = 32f
        scenery.tile = 37f
        illustration = useCases.execute(Colonies.MENU_ILLUSTRATION, Unit)
        illustrationEconomy = useCases.execute(ReadEconomy.READ, illustration)
        Gdx.input.setInputProcessor(InputMultiplexer(stage, controls))
        display.watchScale(::updateViewport)
        home()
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
        val panelBottom = (TOOLBAR_HEIGHT + HUD_GAP).toFloat()
        hudBounds.set(HUD_GAP.toFloat(), panelBottom, width - 2 * HUD_GAP, mapTop - HUD_GAP - panelBottom)
        map.layout(width, TOOLBAR_HEIGHT.toFloat(), mapTop)
        scenery.layout(width, 0f, height)
        if (screen == Screen.COLONY) {
            header.actor.setBounds(0f, mapTop, width, HEADER_HEIGHT.toFloat())
            bar!!.setBounds(0f, 0f, width, TOOLBAR_HEIGHT.toFloat())
            layoutRightPanel()
            minimapPosition.place(checkNotNull(minimapPanel), hudBounds)
            positionStatus()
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

    private fun layoutRightPanel() {
        val panel = rightPanel ?: return
        panel.height = min(panel.prefHeight, hudBounds.height)
        contextPosition.place(panel, hudBounds)
    }

    private fun positionStatus() {
        statusPanel!!.setPosition(HUD_GAP.toFloat(), stage.height - HEADER_HEIGHT - HUD_GAP, Align.topLeft)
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
            if (screen == Screen.SAVING) return@postRunnable
            if (!display.setFullscreen(fullscreen)) say("No se pudo cambiar el modo de pantalla.")
            updateDisplayOptions()
        }
    }

    private fun home() {
        activeSession?.close()
        activeSession = null
        val panel = menuPanel(Screen.HOME, "Colony\nStories")
        try {
            saves = useCases.execute(Colonies.LIST_SAVED, directory)
        } catch (failure: SaveException) {
            saves = mutableListOf<SavedColony>()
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
            saves = mutableListOf<SavedColony>()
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

    private fun load(entry: SavedColony) {
        try {
            enter(useCases.execute(Colonies.OPEN, entry.file), entry.file, false)
        } catch (error: SaveException) {
            say(error.message!!)
        } catch (error: IllegalArgumentException) {
            say(error.message!!)
        }
    }

    private fun enter(colony: WorldState, file: Path, fresh: Boolean) {
        activeSession = ColonySession(colony, file, useCases, fresh)
        tool = Tool.INSPECT
        gatheringTool = Tool.HARVEST
        blueprint = BuildingType.CABIN
        buildCategory = BuildCategory.SHELTER
        stockFilter = StockFilter.WOOD
        stockPriority = StockPriority.NORMAL
        planting = Crop.VEGETABLE
        buildingId = 0
        personId = buildingId
        henId = 0
        residentsView = null
        minimapExpanded = true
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
            if (fresh) "Marcá bayas desde Recolectar o plantá una huerta. Después pulsá Reanudar."
            else "Partida recuperada en pausa."
        refreshMap()
        tradeInspector.reset(colonyView.tradePolitics.votes.lastOrNull()?.reserve)
        map.reset(snapshot.map)
        hud()
    }

    private fun refreshMap() {
        map.setWorldSize(snapshot.map)
        minimap.show(snapshot)
        if (screen == Screen.COLONY) updatePreview()
    }

    private fun hud() {
        begin(Screen.COLONY)
        buildHeader()
        buildToolbar()
        residentsPanel = null
        rightPanel = null
        rightScroll = null
        inspectorSubject = null
        details = null
        tradeInspector.clearControls()
        colonistInspector = null
        val residents = residentsView
        if (residents != null) {
            buildResidents(residents)
        } else if (tool != Tool.INSPECT || selected != null || personId != 0L || henId != 0L) {
            buildInspector()
        }

        buildMinimap()
        statusPanel = ui.hudPanel(Theme.DARK).apply {
            touchable = Touchable.disabled
            isVisible = false
            pad(8f, 12f, 8f, 12f)
        }
        notice = ui.label("", ui.small, Theme.GOLD).apply { setWrap(true) }
        statusPanel!!.add(notice)
        stage.addActor(statusPanel)

        layoutScreen()
        updateHud()
    }

    private fun buildHeader() {
        header = ColonyHeader(ui, art, snapshot.name, colonyView.colonists.size, residentsView != null) { action ->
            when (action) {
                ColonyHeader.Action.RESIDENTS -> {
                    if (residentsView == null) {
                        setTool(Tool.INSPECT, rebuildHud = false)
                        residentsView = ResidentsView.LIST
                    } else {
                        residentsView = null
                    }
                    hud()
                }
                ColonyHeader.Action.TOGGLE_PAUSE -> togglePause()
                ColonyHeader.Action.CYCLE_SPEED -> cycleSpeed()
                ColonyHeader.Action.MENU -> saveScreen("")
            }
        }
        stage.addActor(header.actor)
    }

    private fun buildResidents(view: ResidentsView) {
        val panel = openRightPanel("Habitantes") {
            residentsView = null
            hud()
        }
        val content = ResidentsPanel(ui, art, RIGHT_CONTENT_WIDTH, SCROLL_GUTTER)
        residentsPanel = content
        panel.add(content.tabs(view) {
            residentsView = it
            hud()
        }).padBottom(10f).row()
        val scroll = when (view) {
            ResidentsView.LIST -> content.colonists(colonyView, ::inspectPerson)
            ResidentsView.PROFESSIONS -> content.professions(colonyView, snapshot.catalog, ::setProfessionSlots)
            ResidentsView.CHRONICLE -> content.chronicle()
        }
        addRightScroll(panel, scroll)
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
        bar?.remove()
        val commands = ui.hudPanel(Theme.DARK).pad(7f, 14f, 7f, 14f)
        bar = commands
        commands.setBounds(0f, 0f, stage.width, TOOLBAR_HEIGHT.toFloat())
        stage.addActor(commands)
        commands.add(commandButton(Tool.INSPECT)).height(36f).padRight(10f)
        commands.add(ui.command("Recolectar", gatheringTool.icon, null, tool.isGathering()) {
            setTool(gatheringTool)
        }).height(36f).padRight(5f)
        for (item in listOf(Tool.PLANT, Tool.BUILD, Tool.STOCK, Tool.CLEAR)) {
            commands.add(commandButton(item)).height(36f).padRight(5f)
        }
        commands.add().expandX()
        commands.add(ui.command("Grilla", CommandIcon.GRID, null, grid) {
            grid = !grid
            buildToolbar()
        }).height(36f).padRight(5f)
        commands.add(ui.command("Techos", CommandIcon.ROOF, "T", showRoofs, ::toggleRoofs)).height(36f)
    }

    private fun commandButton(item: Tool): Button =
        ui.command(item.label, item.icon, Input.Keys.toString(item.key), item == tool) {
            setTool(item)
        }

    private fun buildMinimap() {
        minimapPanel?.remove()
        val panel = ui.hudPanel(Theme.DARK).pad(6f)
        val title = if (personId == 0L) "Minimapa" else "Sigue a ${currentPerson().name}"
        val direction = if (minimapExpanded) "-" else "+"
        val heading = Table()
        val handle = dragHandle(panel, minimapPosition)
        handle.add(ui.label(title, ui.small, Theme.WHITE)).left().expandX()
        heading.add(handle).grow()
        heading.add(ui.compactButton(direction, false) {
            minimapExpanded = !minimapExpanded
            buildMinimap()
        }).size(26f).padLeft(4f)
        panel.add(heading).minWidth(MINIMAP_SIZE.toFloat()).growX().height(27f).row()
        if (minimapExpanded) {
            minimap.touchable = if (personId == 0L) Touchable.enabled else Touchable.disabled
            panel.add(minimap).size(MINIMAP_SIZE.toFloat()).padTop(6f)
        }
        panel.pack()
        minimapPanel = panel
        minimapPosition.place(panel, hudBounds)
        stage.addActor(panel)
        if (!minimapInFront) rightPanel?.toFront()
    }

    private fun openRightPanel(title: String, close: () -> Unit): Table {
        val panel = ui.hudPanel(Theme.PANEL).pad(PANEL_PADDING.toFloat())
        panel.width = RIGHT_PANEL_WIDTH.toFloat()
        panel.defaults().growX()
        val heading = Table()
        val handle = dragHandle(panel, contextPosition)
        val titleLabel = ui.label(title, ui.hudTitle, Theme.WHITE).apply { setEllipsis(true) }
        val sprite = when {
            personId != 0L -> art.settlerPortrait(personId)
            tool == Tool.STOCK -> art.storageIcon
            else -> null
        }
        if (sprite != null) {
            handle.add(Image(sprite).apply { setScaling(Scaling.fit) }).size(26f, 31f).padRight(8f)
        }
        handle.add(titleLabel).minWidth(0f).growX()
        heading.add(handle).grow()
        heading.add(ui.compactButton("×", false, close)).size(30f).padLeft(8f)
        panel.add(heading).height(34f).padBottom(9f).row()
        rightPanel = panel
        stage.addActor(panel)
        return panel
    }

    private fun dragHandle(panel: Table, position: HudPanelPosition): Table {
        val grip = Table()
        val dot = ui.fill(Theme.SOFT)
        repeat(3) {
            repeat(2) { grip.add(Image(dot)).size(2f).pad(1f) }
            grip.row()
        }
        val handle = Table().apply { touchable = Touchable.enabled }
        handle.add(grip).padRight(7f)
        handle.addListener(object : InputListener() {
            private var grabbedPointer = -1
            private var grabX = 0f
            private var grabY = 0f

            override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
                if (button != Input.Buttons.LEFT || grabbedPointer != -1) return false
                grabbedPointer = pointer
                grabX = event.stageX - panel.x
                grabY = event.stageY - panel.top
                minimapInFront = position === minimapPosition
                panel.toFront()
                statusPanel?.toFront()
                return true
            }

            override fun touchDragged(event: InputEvent, x: Float, y: Float, pointer: Int) {
                if (pointer == grabbedPointer) {
                    position.move(panel, hudBounds, event.stageX - grabX, event.stageY - grabY)
                }
            }

            override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
                if (pointer == grabbedPointer) grabbedPointer = -1
            }
        })
        return handle
    }

    private fun addRightScroll(panel: Table, scroll: ScrollPane) {
        rightScroll = scroll
        panel.add(scroll).minHeight(0f).grow().row()
    }

    private fun buildInspector() {
        val title = when {
            tool == Tool.BUILD -> "Construir"
            tool.isGathering() -> "Recolectar"
            tool == Tool.STOCK -> "Acopio exterior"
            tool != Tool.INSPECT -> tool.label
            personId != 0L -> currentPerson().name
            henId != 0L -> "Gallina #$henId"
            buildingId != 0L -> {
                val type = currentBuilding().type
                if (type == BuildingType.COOP) "Gallinero #$buildingId" else type.label
            }
            else -> selectionDetails.cellTitle(checkNotNull(selected), snapshot.map, resources)
        }
        val panel = openRightPanel(title) { setTool(Tool.INSPECT) }
        if (personId != 0L) {
            val inspector = ColonistInspector(
                ui,
                RIGHT_CONTENT_WIDTH,
                currentPerson(),
                snapshot.generationSeed,
                colonyView.colonists.filter { it.id != personId },
            )
            colonistInspector = inspector
            panel.add(inspector.tabs).padBottom(10f).row()
            addRightScroll(panel, inspector.pane)
            return
        }

        val content = Table().top().padRight(SCROLL_GUTTER)
        content.defaults().left().growX()
        if (tool.isGathering()) {
            val tools = Table()
            tools.defaults().uniformX().growX().height(34f).padRight(4f)
            for (item in listOf(Tool.HARVEST, Tool.CHOP, Tool.QUARRY)) tools.add(commandButton(item))
            content.add(tools).padBottom(8f).row()
        }
        if (tool == Tool.BUILD) {
            inspectorSubject = ui.label("", ui.button, Theme.WHITE)
            content.add(inspectorSubject).padBottom(4f).row()
        }
        details = paragraph("").apply { setWidth(RIGHT_CONTENT_WIDTH - SCROLL_GUTTER) }
        content.add(details).row()
        inspectorControls(content)
        addRightScroll(panel, ui.verticalScroll(content))
    }

    private fun inspectorControls(side: Table) {
        val selected = selected
        if (tool == Tool.BUILD) {
            buildCatalog(side)
        } else if (tool == Tool.STOCK) {
            stockFilterButtons(side, stockFilter) {
                stockFilter = it
                hud()
            }
            stockPriorityButtons(side, stockPriority) {
                stockPriority = it
                hud()
            }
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
                            buildCategory = BuildCategory.SERVICES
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
        } else if (tool == Tool.INSPECT && selected != null && resources.stockpileAt(selected) != null) {
            val filter = checkNotNull(resources.stockpileAt(selected))
            val priority = resources.stockPriorityAt(selected)
            stockFilterButtons(side, filter) { editStockpile(selected, it, priority) }
            stockPriorityButtons(side, priority) { editStockpile(selected, filter, it) }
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

    private fun buildCatalog(side: Table) {
        if (!drawingRoom && blueprint.isFloor) {
            val modes = Table()
            modes.defaults().uniformX().growX().height(32f).padRight(4f)
            val options = listOf(TraceShape.FILL to "Balde", TraceShape.LINE to "Línea", TraceShape.AREA to "Área")
            for ((shape, label) in options) {
                modes.add(ui.compactButton(label, floorShape == shape) {
                    floorShape = shape
                    resetTrace()
                    updatePreview()
                    hud()
                })
            }
            side.add(modes).padTop(8f).row()
        } else if (!drawingRoom && !usesTrace()) {
            side.add(ui.compactButton("Girar plano  [R]", false, ::rotate)).height(32f).padTop(8f).row()
        }
        side.add(ui.panel(Theme.LINE)).height(1f).padTop(12f).padBottom(10f).row()

        val categories = Table()
        categories.defaults().uniformX().growX().height(32f).padRight(4f)
        for (category in BuildCategory.entries) {
            categories.add(ui.compactButton(category.label, buildCategory == category) {
                buildCategory = category
                hud()
            })
        }
        side.add(categories).padBottom(7f).row()
        if (buildCategory == BuildCategory.SHELTER) {
            val room = ui.illustratedChoice(
                "Cuarto",
                ui.label("Paredes y puerta", ui.small, Theme.SOFT),
                art.wall,
                drawingRoom,
            ) {
                drawingRoom = true
                roomDraft = null
                resetTrace()
                updatePreview()
                hud()
            }
            side.add(room).height(47f).padBottom(4f).row()
        }
        for (type in buildCategory.types) {
            val rule = snapshot.catalog.buildings.getValue(type)
            val cost = "${rule.units} de ${snapshot.catalog.items.getValue(rule.material).label}"
            val choice = ui.illustratedChoice(
                rule.label,
                ui.label(cost, ui.small, Theme.SOFT),
                art.blueprintSprite(type),
                !drawingRoom && blueprint == type,
            ) { selectBlueprint(type) }
            side.add(choice).height(47f).padBottom(4f).row()
        }
    }

    private fun selectBlueprint(type: BuildingType) {
        blueprint = type
        buildCategory = BuildCategory.entries.first { type in it.types }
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
            tradeInspector.addControls(side, ::updateHud, {
                val text = tradeInspector.submit(world, site.id, colonyView.tradePact)
                if (text != null) {
                    feedback = text
                    changed()
                    updateHud()
                }
            }) {
                residentsView = ResidentsView.CHRONICLE
                hud()
            }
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
        header.update(reading, resources, session.playbackStatus(), colonyView.colonists.size)

        residentsPanel?.update(snapshot)
        updateInspector()
        layoutRightPanel()
        val blocked = if (tool == Tool.BUILD) placement?.takeUnless { it.valid() }?.reason else null
        val status = blocked ?: if (feedbackTime > 0f) feedback else ""
        notice!!.style.fontColor = if (blocked == null) FEEDBACK_COLOR else BLOCKED_COLOR
        if (!status.contentEquals(notice!!.text)) {
            notice!!.setText(status)
            statusPanel!!.isVisible = status.isNotEmpty()
            if (statusPanel!!.isVisible) {
                statusMeasure.setText(ui.small, status)
                val width = min(420f, ceil(statusMeasure.width) + 1f)
                notice!!.setWidth(width)
                statusPanel!!.getCell(notice).width(width)
                statusPanel!!.pack()
                positionStatus()
            }
        }
    }

    private fun updateInspector() {
        details?.setText(inspectorText())
        inspectorSubject?.setText(if (drawingRoom) "Plano activo · Cuarto" else "Plano activo · ${blueprint.label}")

        val inspector = colonistInspector ?: return
        val person = currentPerson()
        val position = person.position
        map.centerOn(position.x + .5f, position.y + .5f)
        when (inspector.section) {
            ColonistInspector.Section.STATUS -> {
                val activity = useCases.execute(Inspection.ACTIVITY, ActivityRequest(world, person))
                inspector.updateStatus(person, activity, resources)
                val politics = colonyView.tradePolitics
                val reaction = politics.lastReaction(person.id)
                val motive = politics.activeReaction(person.id, snapshot.tick)?.kind?.workMotive
                inspector.updateTradeReaction(reaction?.description(), motive)
            }
            ColonistInspector.Section.PROFESSION -> inspector.updateProfession(person)
            ColonistInspector.Section.RELATIONSHIPS -> inspector.updateRelationships(person, colonyView)
            ColonistInspector.Section.DECISIONS -> {
                val ration = useCases.execute(Inspection.LAST_RATION, LastRationRequest(colonyView, person))
                val mind = useCases.execute(Inspection.MIND, MindRequest(colonyView, person, snapshot.generationSeed))
                inspector.updateDecisions(ration, mind)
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
                if (outline == null) return instruction
                val wall = snapshot.catalog.buildings.getValue(BuildingType.WALL)
                val door = snapshot.catalog.buildings.getValue(BuildingType.DOOR)
                val costs = linkedMapOf(wall.material to (outline.perimeter().size - 1) * wall.units)
                costs.merge(door.material, door.units, Int::plus)
                val total = costs.entries.joinToString(" y ") { (material, units) ->
                    "$units de ${snapshot.catalog.items.getValue(material).label}"
                }
                return "$instruction\nCosto total · $total"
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
                    BuildingType.COOP -> "Ponedoras iniciales · ${snapshot.catalog.hens.perCoop}. Dejá pasto libre cerca de la entrada."
                    BuildingType.TRADE_POST -> "Intercambia raciones del depósito por madera."
                }
            val rule = snapshot.catalog.buildings.getValue(blueprint)
            val cost = trace?.cost ?: rule.units
            val caption = if (usesTrace() && trace == null) "Por casilla" else "Costo total"
            return "$instruction\n$caption · $cost de ${snapshot.catalog.items.getValue(rule.material).label}"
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
            return ("Elegí el filtro y la prioridad. Pintá o repintá las casillas. Cada una admite una pila de hasta " +
                resources.stackLimit +
                " unidades.")
        if (tool == Tool.CLEAR)
            return ("Hacé clic o arrastrá para quitar marcas de tala, recolección y acopio. " +
                "Las pilas quedan en su lugar.")
        return when {
            henId != 0L -> selectionDetails.hen(colonyView.hens.first { it.id == henId })
            buildingId != 0L -> {
                val site = currentBuilding()
                val tradeStatus =
                    if (site.type == BuildingType.TRADE_POST && site.complete && site.id !in colonyView.dismantling)
                        tradeInspector.describe(world, snapshot, site.id)
                    else ""
                selectionDetails.building(site, selected, world, colonyView, resources, tradeStatus)
            }
            selected != null -> selectionDetails.cell(selected, world, snapshot, resources)
            else -> ""
        }
    }

    private fun editStockpile(cell: Cell, filter: StockFilter, priority: StockPriority) {
        val area = Designations.Area(cell, cell, snapshot.map)
        if (useCases.execute(Designations.ADD_STOCKPILES, StockRequest(world, area, filter, priority)).changed()) {
            changed()
            hud()
        }
    }

    private fun stockFilterButtons(side: Table, filter: StockFilter, change: (StockFilter) -> Unit) {
        val buttons = Table()
        for ((index, option) in StockFilter.entries.withIndex()) {
            buttons.add(ui.compactButton(option.label, option == filter) { change(option) })
                .growX().uniformX().height(34f).pad(3f)
            if (index % 2 == 1) buttons.row()
        }
        side.add(buttons).growX().padTop(9f).row()
    }

    private fun stockPriorityButtons(side: Table, priority: StockPriority, change: (StockPriority) -> Unit) {
        side.add(ui.label("Prioridad", ui.small, Theme.WHITE)).padTop(9f).row()
        val buttons = Table()
        for (option in StockPriority.entries) {
            buttons.add(ui.compactButton(option.label, option == priority) { change(option) })
                .growX().uniformX().height(32f).pad(3f)
        }
        side.add(buttons).growX().row()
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
        residentsView = null
        showInterior = false
        selected = null
        feedback = ""
        hud()
    }

    private fun setTool(next: Tool, rebuildHud: Boolean = true) {
        tool = next
        if (next.isGathering()) gatheringTool = next
        residentsView = null
        resetTrace()
        roomDraft = null
        buildingId = 0
        personId = buildingId
        henId = 0
        showInterior = false
        selected = null
        feedback = ""
        updatePreview()
        if (rebuildHud) hud()
    }

    private fun changed() {
        session.refreshAfterChange()
        refreshMap()
    }

    private fun togglePause() {
        session.togglePause()
        updateHud()
    }

    private fun toggleRoofs() {
        showRoofs = !showRoofs
        if (residentsView == null && buildingId != 0L) hud() else buildToolbar()
    }

    private fun cycleSpeed() {
        session.cycleSpeed()
        updateHud()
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
        session.pause()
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
        menuButton(panel, "Guardar partida", true) { requestSave(Destination.PAUSE_MENU) }
        menuButton(
            panel,
            "Seguir jugando",
            false,
            {
                feedback = ""
                hud()
            },
        )
        menuButton(panel, "Volver al inicio", false) {
            if (session.dirty) leaveScreen("") else returnHome()
        }
        menuButton(panel, "Salir del juego", false) { closeWindow() }
        message(panel)
    }

    private fun leaveScreen(text: String) {
        feedback = text
        val panel = menuPanel(Screen.LEAVE, "Guardar cambios")
        panel
            .add<Label?>(paragraph("Hay avances pendientes en " + snapshot.name + "."))
            .padTop(12f)
            .row()
        rule(panel)
        menuButton(panel, "Guardar y salir", true) { requestSave(Destination.HOME) }
        menuButton(panel, "Descartar y salir", false) { returnHome() }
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

    private fun returnHome() {
        feedback = ""
        home()
    }

    private fun requestSave(destination: Destination) {
        if (session.requestSave(destination)) {
            menuPanel(Screen.SAVING, "Guardando partida…").touchable = Touchable.disabled
        }
    }

    private fun finishSave(completion: ColonySaveWriter.Completion) {
        val failure = completion.failure
        if (failure != null) {
            Gdx.app.error("Guardado", "No se pudo guardar la partida", failure)
            val message = failure.localizedMessage ?: "No se pudo guardar la partida."
            if (completion.destination == Destination.HOME) leaveScreen(message) else saveScreen(message)
            return
        }

        when (completion.destination) {
            Destination.PAUSE_MENU -> saveScreen("Partida guardada.")
            Destination.HOME -> returnHome()
            Destination.QUIT -> Gdx.app.exit()
        }
    }

    fun closeWindow(): Boolean {
        if (activeSession == null) return true
        requestSave(Destination.QUIT)
        return false
    }

    private fun mapAction(from: Cell, to: Cell) {
        if (!tool.selectsArea() && !snapshot.map.contains(to.x, to.y)) return
        when (tool) {
            Tool.INSPECT -> {
                residentsView = null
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
                                StockRequest(world, area, stockFilter, stockPriority),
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
                feedback = if (effects.changed()) {
                    when (tool) {
                        Tool.CHOP -> "Árboles marcados · ${effects.trees}"
                        Tool.HARVEST -> "Arbustos marcados · ${effects.bushes}"
                        Tool.QUARRY -> "Rocas marcadas · ${effects.rocks}"
                        Tool.STOCK -> "Casillas de acopio actualizadas · ${effects.stockpiles}"
                        Tool.PLANT -> "Casillas plantadas · ${effects.plantings}"
                        Tool.CLEAR -> {
                            val count = effects.trees + effects.bushes + effects.rocks + effects.stockpiles
                            "Marcas quitadas · $count"
                        }
                        else -> error("La herramienta no marca áreas.")
                    }
                } else if (tool == Tool.PLANT) {
                    "Hace falta suelo fértil libre."
                } else {
                    "No hay casillas aplicables en esa selección."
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
            !covers(rightPanel, p) &&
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
            if (key == Input.Keys.F11 && screen != Screen.SAVING) {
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

                    Screen.SAVING -> Unit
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
        feedbackTime = max(0f, feedbackTime - dt)
        if (personId == 0L) {
            val distance = dt * 420 / map.tile
            if (key(Input.Keys.A, Input.Keys.LEFT)) map.pan(-distance, 0f)
            if (key(Input.Keys.D, Input.Keys.RIGHT)) map.pan(distance, 0f)
            if (key(Input.Keys.W, Input.Keys.UP)) map.pan(0f, distance)
            if (key(Input.Keys.S, Input.Keys.DOWN)) map.pan(0f, -distance)
        }
        updateHover()
        val previous = colonyView
        if (session.advance(dt)) {
            val wasPlan = buildingId != 0L && !previous.buildings.first { it.id == buildingId }.complete
            refreshMap()
            if (previous.lastConversation != colonyView.lastConversation) residentsPanel?.updateConversation(colonyView)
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
                    snapshot.catalog.buildings.getValue(blueprint),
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
        } else if (activeSession != null) {
            scenery.draw(batch, snapshot, resources, false, showRoofs, 0, 0, null)
        } else {
            scenery.draw(batch, illustration, illustrationEconomy, false, true, 0, 0, null)
        }
        batch.setColor(Color.WHITE)
        batch.end()
        stage.act(dt)
        stage.draw()
        activeSession?.pollSave()?.let(::finishSave)
    }

    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        display.restoreBoundsOnResize()
        updateViewport(width, height)
        updateDisplayOptions()
    }

    private fun updateViewport(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val fitScale = min(width / MIN_UI_WIDTH.toFloat(), height / MIN_UI_HEIGHT.toFloat())
        viewport.setUnitsPerPixel(1f / min(display.scale, fitScale))
        viewport.update(width, height, true)
        controls.lastPan = null
        dragStart = null
        layoutScreen()
    }

    override fun dispose() {
        activeSession?.close()
        display.dispose()
        stage.dispose()
        ui.dispose()
        minimap.dispose()
        art.dispose()
    }

    companion object {
        const val MIN_UI_WIDTH: Int = 1200
        const val MIN_UI_HEIGHT: Int = 720
        private const val HEADER_HEIGHT = 60
        private const val TOOLBAR_HEIGHT = 52
        private const val HUD_GAP = 12
        private const val RIGHT_PANEL_WIDTH = 384
        private const val PANEL_PADDING = 12
        private const val RIGHT_CONTENT_WIDTH = (RIGHT_PANEL_WIDTH - 2 * PANEL_PADDING).toFloat()
        private const val SCROLL_GUTTER = 7f
        private const val MINIMAP_SIZE = 130
        private const val FEEDBACK_SECONDS = 8f
        private val FEEDBACK_COLOR = Color.valueOf(Theme.GOLD)
        private val BLOCKED_COLOR = Color.valueOf(Theme.ALERT)
        private const val MENU_WIDTH = 430
        private const val DISPLAY_OPTIONS_HEIGHT = 74

        private fun shiftHeld(): Boolean {
            return Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) ||
                Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)
        }
    }
}
