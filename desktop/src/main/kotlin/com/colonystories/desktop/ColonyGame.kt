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
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.Cell as UiCell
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
import com.colonystories.desktop.ColonySaveWriter.Destination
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
        SAVING,
    }

    private enum class ResidentsView(val label: String) {
        LIST("Colonos"),
        PROFESSIONS("Oficios"),
        CHRONICLE("Crónica"),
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
    private val saveWriter = ColonySaveWriter { useCases.execute(Colonies.SAVE, it) }
    private val date: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/uuuu  HH:mm:ss").withZone(ZoneId.systemDefault())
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
    private var showRoofs = false
    private var showInterior = false
    private var residentsView: ResidentsView? = null
    private var rotation = 0
    private var displayScale = 1f
    private var tool = Tool.INSPECT
    private var gatheringTool = Tool.HARVEST
    private var stockFilter = StockFilter.WOOD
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
    private var clock: Label? = null
    private var dateAndSeason: Label? = null
    private var weather: Label? = null
    private var wood: Label? = null
    private var food: Label? = null
    private var foodCaption: Label? = null
    private var stone: Label? = null
    private var inspectorSubject: Label? = null
    private var details: Label? = null
    private var tradeButton: TextButton? = null
    private var tradeReserveLabel: Label? = null
    private var tradeReserveLess: TextButton? = null
    private var tradeReserveMore: TextButton? = null
    private var tradeReserve = DEFAULT_TRADE_RESERVE
    private var notice: Label? = null
    private var play: TextButton? = null
    private var speed: TextButton? = null
    private var windowedOption: TextButton? = null
    private var fullscreenOption: TextButton? = null
    private var menu: Table? = null
    private var displayOptions: Table? = null
    private var header: Table? = null
    private var rightPanel: Table? = null
    private var rightScroll: ScrollPane? = null
    private var bar: Table? = null
    private var residentConversation: Label? = null
    private var residentConversationRow: UiCell<Label>? = null
    private val residentNeeds = mutableMapOf<Long, Label>()
    private val professionOccupancy = mutableMapOf<ColonySnapshot.Role, Label>()
    private var chronicle: ChroniclePanel? = null
    private var minimapPanel: Table? = null
    private var minimapExpanded = true
    private var minimapInFront = false
    private val hudBounds = Rectangle()
    private val contextPosition = HudPanelPosition(1f, 1f)
    private val minimapPosition = HudPanelPosition(0f, 0f)
    private var statusPanel: Table? = null
    private var windowedWidth = 0
    private var windowedHeight = 0
    private var windowedX = 0
    private var windowedY = 0
    private var restoreWindowedBounds = false
    private var feedbackTime = 0f
    private var feedback = ""
        set(value) {
            field = value
            feedbackTime = if (value.isEmpty()) 0f else FEEDBACK_SECONDS
        }
    private var placement: Placement? = null
    private var trace: Colony.Trace? = null
    private var saves: List<Saved> = emptyList()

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
        val panelBottom = (TOOLBAR_HEIGHT + HUD_GAP).toFloat()
        hudBounds.set(HUD_GAP.toFloat(), panelBottom, width - 2 * HUD_GAP, mapTop - HUD_GAP - panelBottom)
        map.layout(width, TOOLBAR_HEIGHT.toFloat(), mapTop)
        scenery.layout(width, 0f, height)
        if (screen == Screen.COLONY) {
            header!!.setBounds(0f, mapTop, width, HEADER_HEIGHT.toFloat())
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
        saveFile = null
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
        gatheringTool = Tool.HARVEST
        blueprint = BuildingType.CABIN
        buildCategory = BuildCategory.SHELTER
        stockFilter = StockFilter.WOOD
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
        residentConversationRow = null
        residentNeeds.clear()
        professionOccupancy.clear()
        chronicle = null
        rightPanel = null
        rightScroll = null
        inspectorSubject = null
        details = null
        tradeButton = null
        tradeReserveLabel = null
        tradeReserveLess = null
        tradeReserveMore = null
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
        val top = ui.hudPanel(Theme.DARK).pad(0f, 14f, 0f, 14f)
        header = top
        stage.addActor(top)

        top.add(Image(art.emblem)).size(22f, 30f).padRight(8f)
        val colonyName = ui.label(snapshot.name, ui.hudTitle, Theme.WHITE).apply { setEllipsis(true) }
        top.add(colonyName).minWidth(120f).prefWidth(158f).left().padRight(12f)
        top.add(ui.button("Habitantes · ${colonyView.colonists.size}", residentsView != null) {
            if (residentsView == null) {
                setTool(Tool.INSPECT, rebuildHud = false)
                residentsView = ResidentsView.LIST
            } else {
                residentsView = null
            }
            hud()
        }).height(34f).padRight(16f)

        foodCaption = ui.label("", ui.small, Theme.GOLD)
        food = resource(top, art.berries, "Raciones", foodCaption)
        wood = resource(top, art.logs, "Madera")
        stone = resource(top, art.stones, "Piedra")

        top.add().expandX()
        val calendar = Table().left()
        dateAndSeason = ui.label("", ui.small, Theme.SOFT)
        calendar.add(dateAndSeason).colspan(2).left().row()
        clock = ui.label("", ui.button, Theme.WHITE)
        weather = ui.label("", ui.small, Theme.SOFT)
        calendar.add(clock).left().padRight(7f)
        calendar.add(weather).left().expandX()
        top.add(calendar).minWidth(178f).left().padLeft(10f).padRight(12f)

        play = ui.button("", true) { togglePause() }
        speed = ui.button("", false) { cycleSpeed() }
        top.add(play).width(98f).height(34f).padRight(5f)
        top.add(speed).width(54f).height(34f).padRight(10f)
        top.add(ui.button("Menú", false) { saveScreen("") }).width(66f).height(34f)
    }

    private fun resource(top: Table, icon: TextureRegion, caption: String, status: Label? = null): Label {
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
        top.add(metric).minWidth(if (status == null) 96f else 158f).height(46f).padRight(4f)
        return value
    }

    private fun buildResidents(view: ResidentsView) {
        val panel = openRightPanel("Habitantes") {
            residentsView = null
            hud()
        }
        val tabs = Table()
        tabs.defaults().uniformX().growX().height(32f).padRight(4f)
        for (item in ResidentsView.entries) {
            tabs.add(ui.compactButton(item.label, item == view) {
                residentsView = item
                hud()
            })
        }
        panel.add(tabs).padBottom(10f).row()
        val scroll = when (view) {
            ResidentsView.LIST -> ui.verticalScroll(residentList())
            ResidentsView.PROFESSIONS -> ui.verticalScroll(professionList())
            ResidentsView.CHRONICLE -> ChroniclePanel(ui).also { chronicle = it }.scroll
        }
        addRightScroll(panel, scroll)
    }

    private fun residentList(): Table {
        val list = Table().top().padRight(SCROLL_GUTTER)
        list.defaults().growX()
        for (person in colonyView.colonists) {
            val needs = ui.label("", ui.small, Theme.SOFT)
            residentNeeds[person.id] = needs
            val row = ui.illustratedChoice(person.name, needs, art.settlerPortrait(person.id), false) {
                inspectPerson(person.id)
            }
            list.add(row).height(52f).padBottom(5f).row()
        }
        residentConversation = ui.label("", ui.small, Theme.SOFT).apply {
            setWrap(true)
            setWidth(RIGHT_CONTENT_WIDTH - SCROLL_GUTTER - 6f)
        }
        residentConversationRow = list.add<Label>(null).pad(0f, 3f, 0f, 3f)
        residentConversationRow!!.row()
        updateResidentConversation()
        return list
    }

    private fun professionList(): Table {
        val list = Table().top().padRight(SCROLL_GUTTER)
        list.defaults().growX()
        val headings = Table()
        headings.add(ui.label("Oficio", ui.small, Theme.SOFT)).left().expandX()
        headings.add(ui.label("Ocupados / puestos", ui.small, Theme.SOFT)).right()
        list.add(headings).pad(0f, 4f, 6f, 4f).row()
        val colony = colonyView
        for (role in ColonySnapshot.Role.PROFESSIONS) {
            val slots = colony.slots(role)
            val row = ui.panel(Theme.ROW).pad(5f, 7f, 5f, 7f)
            row.add(ui.label(role.label, ui.button, Theme.WHITE)).left().expandX()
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
        return list
    }

    private fun residentConversationText(): String {
        val conversation = colonyView.lastConversation ?: return ""
        val topic = conversation.topic
        val initiator = colonyView.colonists.first { it.id == conversation.initiatorId }
        val listener = colonyView.colonists.first { it.id == conversation.listenerId }
        return "Última charla · ${topic.label}\n" +
            "${initiator.name} · ${topic.stance(conversation.initiatorFavorsIdeal)}\n" +
            "${listener.name} · ${topic.stance(conversation.listenerFavorsIdeal)}"
    }

    private fun updateResidentConversation() {
        val label = residentConversation ?: return
        val text = residentConversationText()
        label.setText(text)
        val row = checkNotNull(residentConversationRow)
        row.setActor(label.takeIf { text.isNotEmpty() })
        row.padTop(if (text.isEmpty()) 0f else 4f)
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
            else -> cellTitle(checkNotNull(selected))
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

    private fun cellTitle(cell: Cell): String {
        resources.plotAt(cell)?.let { return it.kind.label }
        return when {
            resources.treeAt(cell) != null -> "Árbol"
            resources.bushAt(cell) != null -> "Arbusto"
            resources.rockAt(cell) != null -> "Roca"
            else -> when (snapshot.map.terrainAt(cell.x, cell.y)) {
                Terrain.WATER -> "Agua"
                Terrain.SOIL -> "Tierra"
                Terrain.GRASS -> "Pasto"
                Terrain.SAND -> "Arena"
                Terrain.STONE -> "Piedra"
            }
        }
    }

    private fun inspectorControls(side: Table) {
        val selected = selected
        if (tool == Tool.BUILD) {
            buildCatalog(side)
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
            val cost = "${type.materialUnits} de ${type.material.label}"
            val choice = ui.illustratedChoice(
                type.label,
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
        val conditions = when {
            day.rainMm > 0 -> "${day.rainMm} mm de lluvia"
            day.low < 0 -> "Helada"
            else -> "Seco"
        }
        dateAndSeason!!.setText("${colonyDate.format(day.date)} · ${day.season.label}")
        clock!!.setText(reading.time.toString())
        weather!!.setText("${reading.temperature()} °C · $conditions")
        val playback = useCases.execute(Playback.STATUS, Unit)
        play!!.setText(if (playback.paused) "Reanudar" else "Pausar")
        speed!!.setText("${playback.speed}×")
        wood!!.setText(resources.wood)
        stone!!.setText(resources.stone)
        food!!.setText(resources.food)
        val reserve = when {
            resources.food == 0 -> "Sin reservas"
            resources.food < colonyView.colonists.size -> "Reserva baja"
            else -> ""
        }
        if (!reserve.contentEquals(foodCaption!!.text)) {
            val color = if (resources.food == 0) Theme.ALERT else Theme.GOLD
            foodCaption!!.setText(reserve)
            foodCaption!!.style.fontColor = Color.valueOf(color)
            food!!.style.fontColor = Color.valueOf(if (reserve.isEmpty()) Theme.WHITE else color)
        }

        updateResidents()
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

    private fun updateResidents() {
        if (residentNeeds.isNotEmpty()) {
            for (person in colonyView.colonists) {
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
            val occupied = colonyView.occupiedSlots(role)
            val slots = colonyView.slots(role)
            val text = "$occupied / $slots"
            if (!text.contentEquals(label.text)) {
                label.setText(text)
                label.style.fontColor = Color.valueOf(if (occupied < slots) Theme.GOLD else Theme.SOFT)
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
            val cost = trace?.cost ?: blueprint.materialUnits
            val caption = if (usesTrace() && trace == null) "Por casilla" else "Costo total"
            return "$instruction\n$caption · $cost de ${blueprint.material.label}"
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
            val plot = resources.plotAt(selected)
            if (plot != null) {
                return (plot.status +
                    "\nHumedad del suelo: " +
                    plot.moisturePercent +
                    " %" +
                    "\nPor cosechar: " +
                    plot.units +
                    "\nRaciones por retirar: " +
                    resources.unitsAt(selected, Goods.FOOD))
            }
            val tree = resources.treeAt(selected)
            if (tree != null)
                return if (tree.marked) "Tala marcada · ${tree.progress} / ${resources.chopTicks}"
                else "Rinde ${resources.treeWood} de madera."
            val bush = resources.bushAt(selected)
            if (bush != null)
                return "Raciones por recolectar · ${bush.units}" + if (bush.marked) "\nRecolección marcada" else ""
            val rock = resources.rockAt(selected)
            if (rock != null) {
                val blockage =
                    useCases.execute(ReadEconomy.ROCK_BLOCKAGE, RockRequest(world, selected))
                return buildString {
                    append("Rinde ${resources.rockStone} de piedra.")
                    if (rock.marked) append("\nExtracción marcada · ${rock.progress} / ${resources.quarryWork}")
                    if (blockage.isNotEmpty()) append("\n$blockage")
                }
            }
            val terrain = snapshot.map.terrainAt(selected.x, selected.y)
            return buildString {
                append("Casilla ${selected.x}, ${selected.y}")
                append(storageText(selected))
                if (terrain == Terrain.GRASS || terrain == Terrain.SOIL) {
                    val forage = useCases.execute(ReadEconomy.FORAGE, ForageRequest(world, selected))
                    if (forage > 0 || colonyView.hens.isNotEmpty()) append("\nForraje disponible · $forage")
                }
            }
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
        dirty = true
        refreshView()
    }

    private fun togglePause() {
        useCases.execute(Playback.TOGGLE_PAUSE, Unit)
        updateHud()
    }

    private fun toggleRoofs() {
        showRoofs = !showRoofs
        if (residentsView == null && buildingId != 0L) hud() else buildToolbar()
    }

    private fun cycleSpeed() {
        useCases.execute(Playback.CYCLE_SPEED, Unit)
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
            if (dirty) leaveScreen("") else returnHome()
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
        val started = saveWriter.request(destination) {
            useCases.execute(Playback.PAUSE, Unit)
            SaveRequest(checkNotNull(saveFile), useCases.execute(Colonies.SNAPSHOT, world))
        }
        if (started) menuPanel(Screen.SAVING, "Guardando partida…").touchable = Touchable.disabled
    }

    private fun finishSave(completion: ColonySaveWriter.Completion) {
        val failure = completion.failure
        if (failure != null) {
            Gdx.app.error("Guardado", "No se pudo guardar la partida", failure)
            val message = failure.localizedMessage ?: "No se pudo guardar la partida."
            if (completion.destination == Destination.HOME) leaveScreen(message) else saveScreen(message)
            return
        }

        dirty = false
        when (completion.destination) {
            Destination.PAUSE_MENU -> saveScreen("Partida guardada.")
            Destination.HOME -> returnHome()
            Destination.QUIT -> Gdx.app.exit()
        }
    }

    fun closeWindow(): Boolean {
        if (activeWorld == null) return true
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
        val ticks: Int =
            useCases.execute(
                Playback.ADVANCE_FRAME,
                com.colonystories.playback.Playback.Frame(world, dt),
            )
        if (ticks > 0) {
            val wasPlan = buildingId != 0L && !currentBuilding().complete
            val lastConversation = colonyView.lastConversation
            changed()
            if (lastConversation != colonyView.lastConversation) updateResidentConversation()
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
        saveWriter.poll()?.let(::finishSave)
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
        saveWriter.close()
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
