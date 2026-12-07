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
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Scaling
import com.badlogic.gdx.utils.viewport.ScreenViewport
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.PixelArt.CommandIcon
import com.colonystories.desktop.art.SettlerDress
import com.colonystories.desktop.hud.description
import com.colonystories.desktop.hud.ColonyHeader
import com.colonystories.desktop.hud.ArmyPanel
import com.colonystories.desktop.hud.CommercePanel
import com.colonystories.desktop.hud.DamagePanel
import com.colonystories.desktop.hud.HudPanelPosition
import com.colonystories.desktop.hud.ResidentsPanel
import com.colonystories.desktop.hud.ResidentsPanel.View as ResidentsView
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.desktop.inspection.Biography
import com.colonystories.desktop.inspection.ColonistInspector
import com.colonystories.desktop.inspection.EMBARGO_REOPENED
import com.colonystories.desktop.inspection.EMBARGO_REOPENED_EARLY
import com.colonystories.desktop.inspection.MapSelectionDetails
import com.colonystories.desktop.inspection.TradeInspector
import com.colonystories.desktop.inspection.description
import com.colonystories.desktop.inspection.startDescription
import com.colonystories.desktop.map.MapPainter
import com.colonystories.desktop.map.Minimap
import com.colonystories.desktop.menu.ColonyMenus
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
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonies.Colonies.ActiveColony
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
import com.colonystories.usecases.economy.Trade
import com.colonystories.usecases.inspection.Inspection
import com.colonystories.usecases.inspection.Inspection.ActivityRequest
import com.colonystories.usecases.inspection.Inspection.CellRequest
import com.colonystories.usecases.inspection.Inspection.LastRationRequest
import com.colonystories.usecases.inspection.Inspection.MindRequest
import java.nio.file.Path
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Coordina las pantallas, el ciclo de libGDX y las operaciones de la partida activa. */
internal class ColonyGame(
    private val directory: Path,
    useXWayland: Boolean,
    private val useCases: UseCases,
    private val autosaveTicks: Long,
) : ApplicationAdapter() {
    private enum class Screen {
        HOME,
        NEW,
        RECOVER,
        COLONY,
        SAVE,
        SAVING,
    }

    private enum class Overview { COMMERCE, DAMAGE }

    private enum class BuildCategory(val label: String, vararg val types: BuildingType) {
        SHELTER("Refugio", BuildingType.CABIN, BuildingType.FAMILY_HOME, BuildingType.BED),
        STRUCTURE(
            "Estructura",
            BuildingType.WALL,
            BuildingType.DOOR,
            BuildingType.DIRT_FLOOR,
            BuildingType.WOOD_FLOOR,
            BuildingType.STONE_FLOOR,
        ),
        SERVICES(
            "Servicios", BuildingType.DEPOT, BuildingType.COOP, BuildingType.TRADE_POST,
            BuildingType.SCHOOL, BuildingType.REPAIR_WORKSHOP, BuildingType.CEMETERY,
        ),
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
    private lateinit var menus: ColonyMenus
    private lateinit var stage: Stage
    private lateinit var ui: Theme
    private lateinit var art: PixelArt
    private val selectionDetails = MapSelectionDetails()
    private lateinit var tradeInspector: TradeInspector
    private var colonistInspector: ColonistInspector? = null
    private var inspectorPortrait: Image? = null
    private lateinit var map: MapPainter
    private lateinit var scenery: MapPainter
    private lateinit var minimap: Minimap
    private var screen = Screen.HOME
    private var activeSession: ColonySession? = null
    private val session
        get() = checkNotNull(activeSession)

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
    private var overview: Overview? = null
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
    private var biographyId = 0L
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
    private lateinit var header: ColonyHeader
    private var rightPanel: Table? = null
    private var rightScroll: ScrollPane? = null
    private var bar: Table? = null
    private var residentsPanel: ResidentsPanel? = null
    private var armyPanel: ArmyPanel? = null
    private var choosingTrainingYard = false
    private var commercePanel: CommercePanel? = null
    private var damagePanel: DamagePanel? = null
    private var minimapPanel: Table? = null
    private var minimapExpanded = true
    private var minimapInFront = false
    private val hudBounds = Rectangle()
    private val contextPosition = HudPanelPosition(1f, 1f)
    private val minimapPosition = HudPanelPosition(0f, 0f)
    private var statusPanel: Table? = null
    private var embargoFeedbackTime = 0f
    private var embargoFeedback = ""
    private var feedbackTime = 0f
    private var feedback = ""
        set(value) {
            field = value
            feedbackTime = if (value.isEmpty()) 0f else FEEDBACK_SECONDS
        }
    private var placement: Placement? = null
    private var trace: Colony.Trace? = null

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
        menus = ColonyMenus(stage, ui, art, directory, useCases)
        tradeInspector = TradeInspector(ui)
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
        menus.clear()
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
            menus.layout()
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

    private fun requestDisplayMode(fullscreen: Boolean) {
        Gdx.app.postRunnable {
            if (screen == Screen.SAVING) return@postRunnable
            if (!display.setFullscreen(fullscreen)) say("No se pudo cambiar el modo de pantalla.")
            menus.updateDisplayOptions()
        }
    }

    private fun home() {
        activeSession?.close()
        activeSession = null
        begin(Screen.HOME)
        menus.home(::enter, ::newGame, ::recover, ::requestDisplayMode)
        layoutScreen()
    }

    private fun newGame() {
        feedback = ""
        begin(Screen.NEW)
        menus.newColony(::enter, ::home)
        layoutScreen()
    }

    private fun recover() {
        feedback = ""
        begin(Screen.RECOVER)
        menus.recover(::enter, ::home)
        layoutScreen()
    }

    private fun enter(colony: ActiveColony, fresh: Boolean) {
        try {
            activeSession = ColonySession(colony, useCases, fresh, autosaveTicks)
            showColony(fresh)
        } catch (failure: Throwable) {
            val opened = activeSession ?: colony
            activeSession = null
            opened.use { throw failure }
        }
    }

    private fun showColony(fresh: Boolean) {
        embargoFeedbackTime = 0f
        tool = Tool.INSPECT
        gatheringTool = Tool.HARVEST
        blueprint = BuildingType.CABIN
        buildCategory = BuildCategory.SHELTER
        stockFilter = StockFilter.WOOD
        stockPriority = StockPriority.NORMAL
        planting = Crop.VEGETABLE
        buildingId = 0
        personId = buildingId
        biographyId = 0L
        henId = 0
        residentsView = null
        overview = null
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
        tradeInspector.reset(colonyView.tradePolitics.votes.lastOrNull())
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
        armyPanel = null
        commercePanel = null
        damagePanel = null
        rightPanel = null
        rightScroll = null
        inspectorSubject = null
        details = null
        tradeInspector.clearControls()
        colonistInspector = null
        inspectorPortrait = null
        val residents = residentsView
        if (overview == Overview.COMMERCE) {
            buildCommerce()
        } else if (overview == Overview.DAMAGE) {
            buildDamage()
        } else if (residents != null) {
            buildResidents(residents)
        } else if (tool != Tool.INSPECT || selected != null || biographyId != 0L || personId != 0L || henId != 0L) {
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
        header = ColonyHeader(
            ui, art, snapshot.name, colonyView.colonists.size, residentsView != null,
            overview == Overview.COMMERCE, overview == Overview.DAMAGE,
        ) { action ->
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
                ColonyHeader.Action.COMMERCE -> toggleOverview(Overview.COMMERCE)
                ColonyHeader.Action.DAMAGE -> toggleOverview(Overview.DAMAGE)
                ColonyHeader.Action.TOGGLE_PAUSE -> togglePause()
                ColonyHeader.Action.CYCLE_SPEED -> cycleSpeed()
                ColonyHeader.Action.MENU -> saveScreen("")
            }
        }
        stage.addActor(header.actor)
    }

    private fun toggleOverview(next: Overview) {
        val opening = overview != next
        setTool(Tool.INSPECT, rebuildHud = false)
        if (opening) overview = next
        hud()
    }

    private fun buildDamage() {
        val panel = openRightPanel("Daños") { toggleOverview(Overview.DAMAGE) }
        val content = DamagePanel(ui, SCROLL_GUTTER, ::inspectBuilding)
        damagePanel = content
        addRightScroll(panel, content.scroll)
    }

    private fun buildCommerce() {
        val panel = openRightPanel("Comercio") { toggleOverview(Overview.COMMERCE) }
        val content = CommercePanel(ui, SCROLL_GUTTER, ::inspectBuilding)
        commercePanel = content
        addRightScroll(panel, content.scroll)
        panel.add(ui.compactButton("Ver crónica", false, ::openTradeChronicle)).height(32f).padTop(7f).row()
    }

    private fun inspectBuilding(id: Long) {
        val site = colonyView.buildings.firstOrNull { it.id == id } ?: return
        setTool(Tool.INSPECT, rebuildHud = false)
        buildingId = site.id
        selected = site.origin
        map.centerOn(site.origin.x + site.width() / 2f, site.origin.y + site.height() / 2f)
        hud()
    }

    private fun openTradeChronicle() {
        overview = null
        residentsView = ResidentsView.CHRONICLE
        hud()
    }

    private fun buildResidents(view: ResidentsView) {
        val panel = openRightPanel("Habitantes") {
            residentsView = null
            hud()
        }
        val content = ResidentsPanel(ui, art, RIGHT_CONTENT_WIDTH, SCROLL_GUTTER)
        residentsPanel = content
        panel.add(content.tabs(view) {
            choosingTrainingYard = false
            residentsView = it
            hud()
        }).padBottom(10f).row()
        val scroll = when (view) {
            ResidentsView.LIST -> content.colonists(::inspectPerson, ::acceptImmigrants, ::marryResidents)
            ResidentsView.PROFESSIONS -> content.professions(colonyView, snapshot.catalog, ::setProfessionSlots)
            ResidentsView.CHRONICLE -> content.chronicle()
            ResidentsView.ARMY -> ArmyPanel(
                ui, art, SCROLL_GUTTER, ::chooseTrainingYard, ::assignDefense,
                { changeMilitaryService(it, enlist = true) }, { changeMilitaryService(it, enlist = false) }, ::inspectPerson,
            ).also { armyPanel = it }.scroll
        }
        addRightScroll(panel, scroll)
    }

    private fun acceptImmigrants() {
        if (session.order(Colonists.ACCEPT_IMMIGRANTS) { it }) refreshMap()
        updateHud()
    }

    private fun marryResidents(first: Long, second: Long) {
        session.order(Colonists.MARRY) { Colonists.Marriage(it, first, second) }
        updateHud()
    }

    private fun chooseTrainingYard() {
        choosingTrainingYard = !choosingTrainingYard
        updateHud()
    }

    private fun assignDefense(postId: Long) {
        session.order(Colonists.ASSIGN_DEFENSE) { Colonists.DefensePost(it, postId) }
        updateHud()
    }

    private fun changeMilitaryService(personId: Long, enlist: Boolean) {
        val order = if (enlist) Colonists.ENLIST else Colonists.DISCHARGE
        session.order(order) { Colonists.Resident(it, personId) }
        updateHud()
    }

    private fun setProfessionSlots(role: ColonySnapshot.Role, slots: Int) {
        if (
            session.order(Colonists.SET_PROFESSION_SLOTS) { ProfessionSlots(it, role, slots) }
        ) {
            refreshMap()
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
            biographyId != 0L -> colonyView.population.deceased.getValue(biographyId).let { dead ->
                val age = dead.resident.ageOn(WorldCalendar.date(dead.deathTick))
                art.settlerPortrait(dead.gender, SettlerDress.forAge(age, dead.military))
            }
            personId != 0L -> portraitOf(currentPerson())
            tool == Tool.STOCK -> art.storageIcon
            else -> null
        }
        if (sprite != null) {
            val portrait = Image(sprite).apply { setScaling(Scaling.fit) }
            if (personId != 0L) inspectorPortrait = portrait
            handle.add(portrait).size(26f, 31f).padRight(8f)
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
            biographyId != 0L -> colonyView.population.deceased.getValue(biographyId).name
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
        if (biographyId == 0L) inspectorControls(content)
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
                                session.order(Designations.REMOVE_PLANTING) { Removal(it, selected) }
                            ) {
                                refreshMap()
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
            val cost = if (rule.units == 0) "Sin materiales"
                else "${rule.units} de ${snapshot.catalog.items.getValue(rule.material).label}"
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
        return session.buildingAt(selected, floor)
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
        if (site.type == BuildingType.CEMETERY) {
            val occupied = colonyView.population.deceased.filterValues { it.grave?.cemetery == site.id && it.buriedOn != null }
            occupied.entries.firstOrNull { it.value.location == selected }?.let { (id, _) ->
                side.add(ui.button("Abrir biografía", false) { inspectPerson(id) }).height(36f).padTop(8f).row()
            }
            if (occupied.isNotEmpty()) return
        }
        if (site.workplaceRole != null && !dismantling) {
            val controls = Table()
            controls.add(ui.label("Cupo máximo", ui.small, Theme.SOFT)).left().expandX().padRight(8f)
            val fewer = ui.compactButton("-", false) { setWorkplaceSlots(site, site.workplaceSlots - 1) }
            val more = ui.compactButton("+", false) { setWorkplaceSlots(site, site.workplaceSlots + 1) }
            fewer.setDisabled(site.workplaceSlots == 0)
            more.setDisabled(site.workplaceSlots == Int.MAX_VALUE)
            controls.add(fewer).size(30f).padRight(4f)
            controls.add(more).size(30f)
            side.add(controls).growX().padTop(8f).row()
        }
        if (site.type == BuildingType.TRADE_POST && !dismantling) {
            if (site.id in colonyView.tradeRelations.routes) {
                tradeInspector.addControls(
                    side, site.id, ::updateHud,
                    onSubmit = { submitTrade(site.id) },
                    onNegotiate = { orderDiplomacy(Trade.NEGOTIATE, site.id) },
                    onSuspendJunco = { orderDiplomacy(Trade.SUSPEND_JUNCO, site.id) },
                    onChronicle = ::openTradeChronicle,
                )
            } else {
                for (partner in TradePartner.entries) {
                    val button = ui.compactButton(partner.label, false) { assignTradeRoute(site.id, partner) }
                    side.add(button).height(32f).padTop(6f).row()
                }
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
                            session.order(Blueprints.SET_DISMANTLING) { DismantlingRequest(it, buildingId, !dismantling) }
                        ) {
                            refreshMap()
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

    private fun setWorkplaceSlots(site: Building, slots: Int) {
        if (session.order(Blueprints.SET_WORKPLACE_SLOTS) { Blueprints.WorkplaceSlots(it, site.id, slots) }) {
            refreshMap()
            hud()
        }
    }

    private fun submitTrade(postId: Long) {
        val previousEmbargo = colonyView.tradeRelations.embargo
        val route = colonyView.tradeRelations.routes.getValue(postId)
        val text = tradeInspector.submit(
            colonyView.tradePact,
            postId,
            cancel = { session.order(Trade.CANCEL) { Trade.Request(it, postId) } },
            vote = { reserve -> session.order(Trade.VOTE) { Trade.Proposal(it, postId, reserve, route.partner, tradeInspector.load) } },
        ) ?: return
        feedback = text
        refreshMap()
        announceEmbargo(previousEmbargo, text)
        updateHud()
    }

    private fun assignTradeRoute(postId: Long, partner: TradePartner) {
        if (!session.order(Trade.ASSIGN_ROUTE) { Trade.Request(it, postId, partner) }) return
        refreshMap()
        hud()
    }

    private fun orderDiplomacy(command: UseCases.Command<Trade.Request, Boolean>, postId: Long) {
        val previous = colonyView.tradeRelations.conflict.history
        if (!session.order(command) { Trade.Request(it, postId) }) {
            if (command == Trade.NEGOTIATE) say("Valle del Sauce rechazó el pedido de reapertura.")
            return
        }
        refreshMap()
        val history = colonyView.tradeRelations.conflict.history
        if (history != previous) history.lastOrNull()?.let { feedback = it.description() }
        updateHud()
    }

    private fun setDoor(open: Boolean) {
        if (
            session.order(Blueprints.SET_DOOR_OPEN) { DoorRequest(it, buildingId, open) }
        )
            refreshMap()
    }

    private fun cancelPlan() {
        val site = currentBuilding()
        if (!session.order(Blueprints.CANCEL) { Cancellation(it, buildingId) }) return
        val otherLayer = layerAt(!site.type.isFloor)
        buildingId = if (otherLayer == null) 0 else otherLayer.id
        refreshMap()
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
                            session.order(Blueprints.ASSIGN_BED_OWNER) { BedOwnership(it, buildingId, ownerId) }
                        ) {
                            refreshMap()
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

        residentsPanel?.update(
            snapshot, if (residentsView == ResidentsView.LIST) session.query(Colonists.IMMIGRATION) { it } else null,
        )
        armyPanel?.update(snapshot, session.query(Colonists.DUTIES) { it }, choosingTrainingYard)
        commercePanel?.update(snapshot, session.query(Colonists.ON_GUARD) { it })
        damagePanel?.update(useCases.execute(Inspection.DAMAGE, snapshot))
        updateInspector()
        layoutRightPanel()
        val blocked = if (embargoFeedbackTime <= 0f && tool == Tool.BUILD)
            placement?.takeUnless { it.valid() }?.reason else null
        val status = when {
            embargoFeedbackTime > 0f -> embargoFeedback
            blocked != null -> blocked
            feedbackTime > 0f -> feedback
            else -> ""
        }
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

    private fun portraitOf(person: Colonist) =
        art.settlerPortrait(person.gender, SettlerDress.forResident(colonyView, person.id, reading.day.date))

    private fun updateInspector() {
        details?.setText(inspectorText())
        inspectorSubject?.setText(if (drawingRoom) "Plano activo · Cuarto" else "Plano activo · ${blueprint.label}")

        val inspector = colonistInspector ?: return
        val person = currentPerson()
        inspectorPortrait?.let { portrait ->
            val next = portraitOf(person)
            if ((portrait.drawable as? TextureRegionDrawable)?.region !== next) {
                portrait.drawable = TextureRegionDrawable(next)
            }
        }
        val position = person.position
        map.centerOn(position.x + .5f, position.y + .5f)
        when (inspector.section) {
            ColonistInspector.Section.STATUS -> {
                val activity = session.query(Inspection.ACTIVITY) { ActivityRequest(it, person) }
                inspector.updateStatus(person, activity, resources)
                val politics = colonyView.tradePolitics
                val active = politics.activeReaction(person.id, snapshot.tick, colonyView.tradeRelations.conflict.tension)
                val reaction = active ?: politics.lastReaction(person.id)
                inspector.updateTradeReaction(reaction?.description(), active?.kind?.workMotive)
            }
            ColonistInspector.Section.HISTORY -> inspector.history.setText(Biography.describe(colonyView, person.id, reading.day.date))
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
        if (biographyId != 0L) return "Historia\n\n" + Biography.describe(colonyView, biographyId, reading.day.date)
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
                    BuildingType.DIRT_FLOOR,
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
                    BuildingType.FAMILY_HOME -> "Cinco plazas reservadas para un matrimonio y sus hijos."
                    BuildingType.DEPOT -> "Las casillas interiores guardan madera, piedra y comida."
                    BuildingType.COOP -> "Ponedoras iniciales · ${snapshot.catalog.hens.perCoop}. Dejá pasto libre cerca de la entrada."
                    BuildingType.CEMETERY -> "Seis sepulturas y un pasillo central. Usá R para girar el plano."
                    BuildingType.SCHOOL -> "Cinco plazas para menores de 6 a 17 años. Elegí el cupo de docentes al inspeccionar la escuela terminada."
                    BuildingType.REPAIR_WORKSHOP -> "Mantiene caminos y edificios. Elegí el cupo al inspeccionar el taller terminado."
                    BuildingType.TRADE_POST -> "Intercambia raciones del depósito por madera."
                }
            val rule = snapshot.catalog.buildings.getValue(blueprint)
            val cost = trace?.cost ?: rule.units
            val work = if (blueprint.isFloor) {
                val speed = when (blueprint) {
                    BuildingType.STONE_FLOOR -> "Paso a 4×"
                    BuildingType.WOOD_FLOOR -> "Paso a 2×"
                    else -> "Paso más rápido"
                }
                "\n$speed · ${rule.work} de trabajo por casilla"
            } else ""
            val materials = if (rule.units == 0) "Sin materiales" else {
                val caption = if (usesTrace() && trace == null) "Por casilla" else "Costo total"
                "$caption · $cost de ${snapshot.catalog.items.getValue(rule.material).label}"
            }
            return "$instruction$work\n$materials"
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
                    if (site.type == BuildingType.TRADE_POST && site.complete && site.id !in colonyView.dismantling) {
                        val route = colonyView.tradeRelations.routes[site.id]
                        if (route == null) {
                            "Elegí el socio al que quedará dedicado este puesto."
                        } else {
                            val offer = session.query(Trade.OFFER) { Trade.Request(it, site.id, route.partner, tradeInspector.load) }
                            tradeInspector.describe(offer, snapshot, site.id, resources)
                        }
                    } else ""
                selectionDetails.building(site, selected, session, snapshot, resources, tradeStatus)
            }
            selected != null -> selectionDetails.cell(selected, session, snapshot, resources)
            else -> ""
        }
    }

    private fun editStockpile(cell: Cell, filter: StockFilter, priority: StockPriority) {
        val area = Designations.Area(cell, cell, snapshot.map)
        val effects = session.order(Designations.ADD_STOCKPILES) { StockRequest(it, area, filter, priority) }
        if (effects.changed()) {
            refreshMap()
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
        choosingTrainingYard = false
        biographyId = id.takeIf { it in colonyView.population.deceased } ?: 0L
        personId = if (biographyId == 0L) id else 0L
        henId = 0
        buildingId = 0
        residentsView = null
        overview = null
        showInterior = false
        selected = null
        feedback = ""
        hud()
    }

    private fun setTool(next: Tool, rebuildHud: Boolean = true) {
        tool = next
        choosingTrainingYard = false
        if (next.isGathering()) gatheringTool = next
        residentsView = null
        overview = null
        resetTrace()
        roomDraft = null
        buildingId = 0
        personId = buildingId
        biographyId = 0L
        henId = 0
        showInterior = false
        selected = null
        feedback = ""
        updatePreview()
        if (rebuildHud) hud()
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
                    session.query(Blueprints.PREVIEW_TRACE) { traceRequest(it, dragStart, hover) }
                placement = trace!!.placement
            } else {
                placement =
                    session.query(Blueprints.PREVIEW) { PlacementRequest(it, blueprint, hover, rotation) }
            }
        } else if (roomDraft != null) {
            if (roomDraft.doorRotation(hover) >= 0)
                placement =
                    session.query(Blueprints.PREVIEW_ROOM) { RoomRequest(it, roomDraft, hover) }
        } else if (dragStart != null && dragStart != hover) {
            placement =
                session.query(Blueprints.PREVIEW_ROOM) { RoomRequest(it, RoomPlan(dragStart!!, hover), null) }
        }
    }

    private fun usesTrace(): Boolean {
        return blueprint == BuildingType.WALL || blueprint.isFloor
    }

    private fun resetTrace() {
        traceAnchor = null
        tracePlacedAt = null
    }

    private fun traceRequest(world: WorldState, from: Cell?, to: Cell): TraceRequest {
        val start = from ?: to
        if (shiftHeld() && start == to) {
            return TraceRequest(world, blueprint, traceAnchor ?: start, to, TraceShape.LINE)
        }
        return TraceRequest(world, blueprint, start, to, traceShape(start, to))
    }

    private fun traceShape(start: Cell, end: Cell): TraceShape = when {
        blueprint == BuildingType.WALL -> TraceShape.LINE
        start == end && shiftHeld() -> TraceShape.LINE
        floorShape == TraceShape.FILL && start != end -> TraceShape.LINE
        else -> floorShape
    }

    private fun say(text: String) {
        feedback = text
        menus.say(text)
    }

    private fun saveScreen(text: String) {
        session.pause()
        feedback = text
        begin(Screen.SAVE)
        menus.pause(
            snapshot.name,
            reading,
            text,
            ColonyMenus.PauseActions(
                save = { requestSave(Destination.PAUSE_MENU) },
                resume = {
                    feedback = ""
                    hud()
                },
                home = { if (session.dirty) requestSave(Destination.HOME) else returnHome() },
                exit = { closeWindow() },
            ),
            ::requestDisplayMode,
        )
        layoutScreen()
    }

    private fun returnHome() {
        feedback = ""
        home()
    }

    private fun requestSave(destination: Destination) {
        if (session.requestSave(destination)) {
            begin(Screen.SAVING)
            menus.saving()
            layoutScreen()
        }
    }

    private fun finishSave(completion: ColonySaveWriter.Completion) {
        val failure = completion.failure
        if (failure != null) {
            Gdx.app.error("Guardado", "No se pudo guardar la partida", failure)
            val message = failure.localizedMessage ?: "No se pudo guardar la partida."
            saveScreen(message)
            return
        }

        when (completion.destination) {
            Destination.PAUSE_MENU -> saveScreen("Partida guardada.")
            Destination.HOME -> returnHome()
            Destination.QUIT -> Gdx.app.exit()
            null -> Unit
        }
    }

    fun closeWindow(): Boolean {
        if (activeSession == null) return true
        requestSave(Destination.QUIT)
        return false
    }

    private fun mapAction(from: Cell, to: Cell) {
        if (!tool.selectsArea() && !snapshot.map.contains(to.x, to.y)) return
        if (residentsView == ResidentsView.ARMY && choosingTrainingYard) {
            val placed = session.order(Colonists.SET_YARD) { Colonists.TrainingYard(it, to) }
            if (placed) {
                choosingTrainingYard = false
                refreshMap()
            } else {
                feedback = "Elegí una casilla libre y accesible para el patio."
                feedbackTime = 3f
            }
            updateHud()
            return
        }
        when (tool) {
            Tool.INSPECT -> {
                residentsView = null
                overview = null
                val selection =
                    session.query(Inspection.INSPECT_CELL) { CellRequest(it, to, personId, colonyView, henId) }
                if (selection.personId != 0L) {
                    inspectPerson(selection.personId)
                    return
                }
                personId = 0
                biographyId = 0L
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
                        session.order(Blueprints.PLACE) { PlacementRequest(it, blueprint, to, rotation) }
                } catch (rejection: IllegalArgumentException) {
                    say(rejection.message!!)
                    return
                }
                selected = to
                tool = Tool.INSPECT
                refreshMap()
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
                            session.order(Designations.MARK_TREES) { AreaRequest(it, area) }

                        Tool.HARVEST ->
                            session.order(Designations.MARK_BUSHES) { AreaRequest(it, area) }

                        Tool.QUARRY ->
                            session.order(Designations.MARK_ROCKS) { AreaRequest(it, area) }

                        Tool.STOCK ->
                            session.order(Designations.ADD_STOCKPILES) { StockRequest(it, area, stockFilter, stockPriority) }

                        Tool.CLEAR -> session.order(Designations.CLEAR) { AreaRequest(it, area) }
                        Tool.PLANT ->
                            session.order(Designations.PLANT) { PlantRequest(it, area, planting) }

                        else -> throw IllegalStateException("La herramienta no marca áreas.")
                    }
                if (effects.changed()) refreshMap()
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
        val shape = traceShape(from, to)
        val start = if (shiftHeld() && from == to) traceAnchor ?: from else from
        val request: (WorldState) -> TraceRequest = { TraceRequest(it, blueprint, start, to, shape) }
        val trace = session.query(Blueprints.PREVIEW_TRACE, request)
        this.trace = trace
        placement = trace.placement
        if (!placement!!.valid()) {
            say(placement!!.reason)
            return
        }
        traceAnchor = if (shape == TraceShape.LINE) trace.cells.lastOrNull() ?: to else to
        tracePlacedAt = to
        if (trace.cells.isEmpty()) {
            feedback = ""
            updatePreview()
            return
        }
        val count = session.order(Blueprints.PLACE_TRACE, request).size
        refreshMap()
        feedback = if (count == 1) "Se colocó 1 plano." else "Se colocaron " + count + " planos."
    }

    private fun placeRoom(from: Cell, to: Cell) {
        val draft = roomDraft
        if (draft == null) {
            val proposal = RoomPlan(from, to)
            val check =
                session.query(Blueprints.PREVIEW_ROOM) { RoomRequest(it, proposal, null) }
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
            buildingId = session.order(Blueprints.PLACE_ROOM) { RoomRequest(it, draft, to) }
        } catch (rejection: IllegalArgumentException) {
            say(rejection.message!!)
            return
        }
        roomDraft = null
        selected = to
        tool = Tool.INSPECT
        refreshMap()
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
                    Screen.SAVE -> {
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

    private fun announceEmbargo(previous: TradeEmbargo?, voteMessage: String? = null) {
        val embargo = colonyView.tradeRelations.embargo ?: return
        if (embargo == previous) return
        embargoFeedback = buildList {
            if (previous == null) {
                if (voteMessage != null) add(voteMessage)
                add(embargo.startDescription())
            }
            embargo.outcome?.takeIf { previous?.outcome == null }?.let { add(it.description()) }
            if (embargo.reopened && previous?.reopened != true) {
                add(if (embargo.earlyReopenedAt == null) EMBARGO_REOPENED else EMBARGO_REOPENED_EARLY)
            }
        }.joinToString("\n")
        embargoFeedbackTime = FEEDBACK_SECONDS
    }

    private fun playFrame(dt: Float) {
        feedbackTime = max(0f, feedbackTime - dt)
        embargoFeedbackTime = max(0f, embargoFeedbackTime - dt)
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
            announceEmbargo(previous.tradeRelations.embargo)
            val history = colonyView.tradeRelations.conflict.history
            if (history != previous.tradeRelations.conflict.history) history.lastOrNull()?.let { feedback = it.description() }
            if (previous.lastConversation != colonyView.lastConversation) residentsPanel?.updateConversation(colonyView)
            if (personId in colonyView.population.deceased) {
                inspectPerson(personId)
            } else if (buildingId != 0L && colonyView.buildings.none { it.id == buildingId }) {
                var exposed = layerAt(false)
                if (exposed == null) exposed = layerAt(true)
                buildingId = if (exposed == null) 0 else exposed.id
                showInterior = false
                hud()
            } else if (buildingId != 0L && currentBuilding().type == BuildingType.CEMETERY &&
                previous.population.deceased.values.count { it.buriedOn != null } != colonyView.population.deceased.values.count { it.buriedOn != null }) {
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
        menus.updateDisplayOptions()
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

        private fun shiftHeld(): Boolean {
            return Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) ||
                Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)
        }
    }
}
