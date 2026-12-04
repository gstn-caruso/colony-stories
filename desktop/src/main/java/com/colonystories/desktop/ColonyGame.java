package com.colonystories.desktop;

import static com.colonystories.desktop.Theme.*;
import static com.colonystories.simulation.ColonySnapshot.*;

import com.badlogic.gdx.*;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.ScreenViewport;
import com.colonystories.UseCases;
import com.colonystories.economy.ReadEconomy;
import com.colonystories.economy.ReadEconomy.Goods;
import com.colonystories.economy.Designations.StockFilter;
import com.colonystories.economy.Designations.Crop;
import com.colonystories.colonies.Colonies;
import com.colonystories.construction.Blueprints;
import com.colonystories.economy.Designations;
import com.colonystories.roles.Colonists;
import com.colonystories.inspection.Inspection;
import com.colonystories.playback.Playback;
import com.colonystories.desktop.PixelArt.CommandIcon;
import com.colonystories.persistence.*;
import com.colonystories.simulation.*;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony.TraceShape;
import com.colonystories.simulation.ColonySnapshot.*;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class ColonyGame extends ApplicationAdapter {
    static final int MIN_UI_WIDTH = 1200, MIN_UI_HEIGHT = 720;
    private static final int HEADER_HEIGHT = 50, TOOLBAR_HEIGHT = 48, HUD_GAP = 10;
    private static final int INSPECTOR_WIDTH = 282, PERSON_INSPECTOR_WIDTH = 314, PANEL_PADDING = 12, MINIMAP_SIZE = 142;
    private static final int PERSON_TITLE_HEIGHT = 34, INSPECTOR_TITLE_GAP = 8;
    private static final int MENU_WIDTH = 430, DISPLAY_OPTIONS_HEIGHT = 74;

    private enum Screen {
        HOME,
        NEW,
        RECOVER,
        COLONY,
        SAVE,
        LEAVE
    }

    private enum Tool {
        INSPECT("Inspección", CommandIcon.INSPECT, Input.Keys.NUM_1),
        CHOP("Tala", CommandIcon.CHOP, Input.Keys.NUM_2),
        STOCK("Acopio", CommandIcon.STOCK, Input.Keys.NUM_3),
        BUILD("Construir", CommandIcon.BUILD, Input.Keys.NUM_4),
        CLEAR("Quitar marcas", CommandIcon.CLEAR, Input.Keys.NUM_5),
        HARVEST("Bayas", CommandIcon.HARVEST, Input.Keys.NUM_6),
        PLANT("Plantar", CommandIcon.PLANT, Input.Keys.NUM_7),
        QUARRY("Piedra", CommandIcon.QUARRY, Input.Keys.NUM_8);

        final String label;
        final CommandIcon icon;
        final int key;

        Tool(String label, CommandIcon icon, int key) {
            this.label = label;
            this.icon = icon;
            this.key = key;
        }

        boolean selectsArea() {
            return this != INSPECT && this != BUILD;
        }
    }

    private final UseCases useCases;
    private final Path directory;
    private final boolean useXWayland;
    private final Controls controls = new Controls();
    private final ScreenViewport viewport = new ScreenViewport();
    private final GlyphLayout statusMeasure = new GlyphLayout();
    private final DateTimeFormatter date =
            DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm").withZone(ZoneId.systemDefault());
    private final DateTimeFormatter colonyDate = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private Stage stage;
    private Theme ui;
    private PixelArt art;
    private ColonistInspector colonistInspector;
    private MapPainter map, scenery;
    private Minimap minimap;
    private Screen screen;
    private WorldState world;
    private WorldSnapshot view, illustration;
    private ReadEconomy.View economy, illustrationEconomy;
    private WorldCalendar.Reading calendar;
    private Path saveFile;
    private boolean dirty, grid, closingApp, showRoofs, showInterior, showResidents;
    private int rotation;
    private float displayScale = 1f;
    private Tool tool = Tool.INSPECT;
    private StockFilter stockFilter = StockFilter.WOOD;
    private Crop planting = Crop.VEGETABLE;
    private BuildingType blueprint = BuildingType.CABIN;
    private TraceShape floorShape = TraceShape.FILL;
    private boolean drawingRoom;
    private RoomPlan roomDraft;
    private long personId, buildingId;
    private Cell selected, hover, dragStart;
    private Cell traceAnchor, tracePlacedAt;
    private boolean previewShift;
    private Label clock, wood, food, stone, cargo, details, notice;
    private TextButton play;
    private TextButton windowedOption, fullscreenOption;
    private Table menu, displayOptions, header, side, bar, residents, minimapPanel, statusPanel;
    private int windowedWidth, windowedHeight, windowedX, windowedY;
    private boolean restoreWindowedBounds;
    private String feedback = "";
    private Colony.Placement placement;
    private Colony.Trace trace;
    private List<Colonies.Saved> saves = List.of();

    ColonyGame(Path directory, boolean useXWayland, UseCases useCases) {
        this.useCases = useCases;
        this.directory = directory;
        this.useXWayland = useXWayland;
    }

    @Override
    public void create() {
        stage = new Stage(viewport);
        art = new PixelArt();
        ui = new Theme(art);
        map = new MapPainter(art, ui.small, false);
        minimap = new Minimap(map, art.pixel);
        scenery = new MapPainter(art, ui.small, true);
        scenery.centerX = 34;
        scenery.centerY = 32;
        scenery.tile = 37;
        illustration = useCases.execute(Colonies.MENU_ILLUSTRATION, null);
        illustrationEconomy = useCases.execute(ReadEconomy.READ, illustration);
        Gdx.input.setInputProcessor(new InputMultiplexer(stage, controls));
        watchDisplayScale();
        home();
    }

    private void watchDisplayScale() {
        if (!Main.usesPixelCoordinates()) return;
        var window = ((Lwjgl3Graphics) Gdx.graphics).getWindow();
        long handle = window.getWindowHandle();
        float[] contentScale = new float[1];
        GLFW.glfwGetWindowContentScale(handle, contentScale, null);
        displayScale = Math.max(1f, contentScale[0]);
        GLFW.glfwSetWindowContentScaleCallback(handle, (changedWindow, xScale, yScale) ->
                Gdx.app.postRunnable(() -> {
                    displayScale = Math.max(1f, xScale);
                    updateViewport(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
                }));
    }

    private void begin(Screen next) {
        screen = next;
        stage.clear();
        controls.lastPan = null;
        dragStart = null;
        notice = null;
        displayOptions = null;
        windowedOption = fullscreenOption = null;
    }

    private void layoutScreen() {
        float width = stage.getWidth(), height = stage.getHeight();
        float mapTop = height - HEADER_HEIGHT;
        map.layout(width, TOOLBAR_HEIGHT, mapTop);
        scenery.layout(width, 0, height);
        if (screen == Screen.COLONY) {
            header.setBounds(0, mapTop, width, HEADER_HEIGHT);
            bar.setBounds(0, 0, width, TOOLBAR_HEIGHT);
            if (residents != null) residents.setPosition(HUD_GAP, mapTop - HUD_GAP, Align.topLeft);
            layoutRightPanels();
            statusPanel.setPosition(HUD_GAP, TOOLBAR_HEIGHT + HUD_GAP);
        } else {
            int menuBottom = displayOptions == null ? 0 : DISPLAY_OPTIONS_HEIGHT;
            menu.setBounds(0, menuBottom, MENU_WIDTH, height - menuBottom);
            if (displayOptions != null)
                displayOptions.setBounds(0, 0, MENU_WIDTH, DISPLAY_OPTIONS_HEIGHT);
        }
    }

    private void layoutRightPanels() {
        float right = stage.getWidth() - HUD_GAP;
        float minimapBottom = TOOLBAR_HEIGHT + HUD_GAP;
        if (side != null) {
            float top = stage.getHeight() - HEADER_HEIGHT - HUD_GAP;
            int width = INSPECTOR_WIDTH;
            if (colonistInspector != null) {
                width = PERSON_INSPECTOR_WIDTH;
                side.getCell(colonistInspector.pane())
                        .maxHeight(top - minimapBottom - 2 * PANEL_PADDING - PERSON_TITLE_HEIGHT - INSPECTOR_TITLE_GAP);
                side.invalidate();
            }
            side.setSize(width, side.getPrefHeight());
            side.setPosition(right, top, Align.topRight);
            if (side.getY() < minimapBottom + minimapPanel.getHeight() + HUD_GAP) {
                right = side.getX() - HUD_GAP;
            }
        }
        minimapPanel.setPosition(right, minimapBottom, Align.bottomRight);
    }

    private Label paragraph(String text) {
        Label label = ui.label(text, ui.body, WHITE);
        label.setWrap(true);
        return label;
    }

    private void rule(Table table) {
        table.add(ui.panel(LINE)).height(1).growX().padTop(14).padBottom(14).row();
    }

    private void menuButton(Table table, String text, boolean primary, Runnable action) {
        table.add(ui.button(text, primary, action)).growX().height(43).padBottom(7).row();
    }

    private Table menuPanel(Screen next, String title) {
        begin(next);
        Table panel = ui.panel(DARK);
        menu = panel;
        panel.pad(38);
        panel.defaults().left().growX();
        stage.addActor(panel);
        if (next == Screen.HOME || next == Screen.SAVE) addDisplayOptions();
        layoutScreen();
        panel.add(new Image(art.emblem))
                .size(38, 50)
                .left()
                .growX()
                .fill(false)
                .align(Align.left)
                .padBottom(18)
                .row();
        Label titleLabel = ui.label(title, next == Screen.HOME ? ui.title : ui.heading, WHITE);
        panel.add(titleLabel).left().row();
        return panel;
    }

    private void addDisplayOptions() {
        displayOptions = ui.panel(DARK);
        displayOptions.pad(0, 38, 16, 38);
        displayOptions.add(ui.label("Modo de pantalla", ui.small, SOFT)).left().growX();
        displayOptions.add(ui.label("F11", ui.small, SOFT)).right().row();
        windowedOption = ui.displayOption("Ventana", () -> requestDisplayMode(false));
        fullscreenOption =
                ui.displayOption("Pantalla completa", () -> requestDisplayMode(true));
        displayOptions.add(windowedOption).growX().height(34).padRight(6);
        displayOptions.add(fullscreenOption).growX().height(34);
        updateDisplayOptions();
        stage.addActor(displayOptions);
    }

    private void updateDisplayOptions() {
        if (displayOptions == null) return;
        boolean fullscreen = Gdx.graphics.isFullscreen();
        windowedOption.setChecked(!fullscreen);
        fullscreenOption.setChecked(fullscreen);
    }

    private void requestDisplayMode(boolean fullscreen) {
        Gdx.app.postRunnable(() -> {
            Graphics graphics = Gdx.graphics;
            if (fullscreen != graphics.isFullscreen()) {
                boolean switched;
                if (fullscreen) {
                    restoreWindowedBounds = false;
                    windowedWidth = graphics.getWidth();
                    windowedHeight = graphics.getHeight();
                    if (useXWayland) {
                        var window = ((Lwjgl3Graphics) graphics).getWindow();
                        windowedX = window.getPositionX();
                        windowedY = window.getPositionY();
                    }
                    switched = graphics.setFullscreenMode(graphics.getDisplayMode());
                } else {
                    switched = graphics.setWindowedMode(windowedWidth, windowedHeight);
                    restoreWindowedBounds = useXWayland && switched;
                }
                if (!switched) say("No se pudo cambiar el modo de pantalla.");
            }
            updateDisplayOptions();
        });
    }

    private void home() {
        world = null;
        view = null;
        economy = null;
        dirty = false;
        Table panel = menuPanel(Screen.HOME, "Colony\nStories");
        try {
            saves = useCases.execute(Colonies.LIST_SAVED, directory);
        } catch (SaveException failure) {
            saves = List.of();
            feedback = failure.getMessage();
        }
        panel.add(paragraph("Dos colonos y un claro del bosque donde levantar su primer refugio."))
                .padTop(12)
                .row();
        rule(panel);
        if (!saves.isEmpty()) menuButton(panel, "Continuar", true, () -> load(saves.getFirst()));
        menuButton(panel, "Nueva partida", saves.isEmpty(), this::newGame);
        menuButton(panel, "Recuperar partida", false, this::recover);
        menuButton(panel, "Salir", false, () -> Gdx.app.exit());
        if (art.usesCuteFantasy()) {
            panel.add(ui.label("Arte: Cute Fantasy Free · Kenmi", ui.small, SOFT))
                    .padTop(12).row();
        }
        message(panel);
    }

    private void message(Table panel) {
        notice = ui.label(feedback, ui.small, GOLD);
        notice.setWrap(true);
        panel.add(notice).growX().padTop(8).row();
    }

    private void newGame() {
        feedback = "";
        Table panel = menuPanel(Screen.NEW, "Nueva partida");
        panel.add(ui.label("Nombre de la colonia", ui.body, SOFT)).padTop(25).padBottom(6).row();
        TextField name = ui.field("Claro del Sur");
        name.setMaxLength(40);
        panel.add(name).height(42).row();
        panel.add(ui.label("Semilla del mapa", ui.body, SOFT)).padTop(18).padBottom(6).row();
        TextField seed =
                ui.field(Long.toString(ThreadLocalRandom.current().nextLong(1_000_000_000)));
        seed.setMaxLength(20);
        panel.add(seed).height(42).padBottom(24).row();
        Runnable start =
                () -> {
                    if (name.getText().isBlank()) {
                        say("Escribí un nombre para la colonia.");
                        return;
                    }
                    try {
                        Colonies.Founded colony = useCases.execute(Colonies.CREATE, new Colonies.Founding(
                                name.getText().strip(), Long.parseLong(seed.getText().strip()), directory));
                        enter(colony.world(), colony.file(), true);
                    } catch (NumberFormatException failure) {
                        say("La semilla debe ser un entero de 64 bits.");
                    }
                };
        menuButton(panel, "Fundar colonia", true, start);
        menuButton(panel, "Volver", false, this::home);
        message(panel);
        name.setTextFieldListener(
                (field, c) -> {
                    if (c == '\r' || c == '\n') stage.setKeyboardFocus(seed);
                });
        seed.setTextFieldListener(
                (field, c) -> {
                    if (c == '\r' || c == '\n') start.run();
                });
    }

    private void recover() {
        feedback = "";
        Table panel = menuPanel(Screen.RECOVER, "Recuperar partida");
        try {
            saves = useCases.execute(Colonies.LIST_SAVED, directory);
        } catch (SaveException error) {
            saves = List.of();
            feedback = error.getMessage();
        }
        if (saves.isEmpty()) {
            panel.add(paragraph("Todavía no hay colonias guardadas."))
                    .padTop(18)
                    .padBottom(22)
                    .row();
        } else {
            Table entries = new Table().top();
            for (var entry : saves) {
                var button =
                        ui.button(
                                entry.name() + "\n" + date.format(entry.savedAt()),
                                false,
                                () -> load(entry));
                button.getLabel().setEllipsis(true);
                entries.add(button).growX().height(62).padBottom(6).row();
            }
            ScrollPane scroll = new ScrollPane(entries);
            scroll.setScrollingDisabled(true, false);
            scroll.setFadeScrollBars(false);
            panel.add(scroll)
                    .height(Math.min(350, saves.size() * 68))
                    .padTop(20)
                    .padBottom(16)
                    .row();
            stage.setScrollFocus(scroll);
        }
        menuButton(panel, "Volver", false, this::home);
        message(panel);
    }

    private void load(Colonies.Saved entry) {
        try {
            enter(useCases.execute(Colonies.OPEN, entry.file()), entry.file(), false);
        } catch (SaveException | IllegalArgumentException error) {
            say(error.getMessage());
        }
    }

    private void enter(WorldState colony, Path file, boolean fresh) {
        world = colony;
        saveFile = file;
        dirty = fresh;
        useCases.execute(Playback.START_SESSION, null);
        tool = Tool.INSPECT;
        stockFilter = StockFilter.WOOD;
        planting = Crop.VEGETABLE;
        personId = buildingId = 0;
        showRoofs = showInterior = showResidents = false;
        selected = hover = null;
        drawingRoom = false;
        roomDraft = null;
        floorShape = TraceShape.FILL;
        resetTrace();
        rotation = 0;
        grid = false;
        map.reset();
        feedback =
                fresh
                        ? "Marcá bayas y plantá una huerta. Después pulsá Reanudar."
                        : "Partida recuperada en pausa.";
        refreshView();
        hud();
    }

    private void refreshView() {
        view = useCases.execute(Colonies.SNAPSHOT, world);
        economy = useCases.execute(ReadEconomy.READ, view);
        map.setWorldSize(view.map());
        minimap.show(view);
        calendar = view.calendar();
        if (screen == Screen.COLONY) updatePreview();
    }

    private void hud() {
        begin(Screen.COLONY);
        buildHeader();
        buildToolbar();
        residents = showResidents ? residentList() : null;
        if (residents != null) stage.addActor(residents);

        side = null;
        details = null;
        colonistInspector = null;
        if (tool != Tool.INSPECT || selected != null || personId != 0) {
            side = ui.hudPanel(PANEL);
            side.pad(PANEL_PADDING);
            side.defaults().left().growX();
            inspector(side);
            stage.addActor(side);
        }

        minimapPanel = ui.hudPanel(DARK);
        minimapPanel.pad(6);
        minimapPanel.add(ui.label("Minimapa", ui.small, SOFT)).left().pad(0, 3, 4, 0).row();
        minimap.setTouchable(personId == 0 ? Touchable.enabled : Touchable.disabled);
        minimapPanel.add(minimap).size(MINIMAP_SIZE);
        minimapPanel.pack();
        stage.addActor(minimapPanel);

        statusPanel = ui.hudPanel(DARK);
        statusPanel.setTouchable(Touchable.disabled);
        statusPanel.setVisible(false);
        statusPanel.pad(6, 10, 6, 10);
        notice = ui.label("", ui.small, GOLD);
        notice.setWrap(true);
        statusPanel.add(notice);
        stage.addActor(statusPanel);
        layoutScreen();
        updateHud();
    }

    private void buildHeader() {
        header = ui.hudPanel(DARK);
        header.pad(0, 10, 0, 10);
        stage.addActor(header);
        header.add(new Image(art.emblem)).size(21, 28).padRight(7);
        Label colonyName = ui.label(view.name(), ui.button, WHITE);
        colonyName.setEllipsis(true);
        header.add(colonyName).width(110).left().padRight(8);
        header.add(ui.button("Habitantes " + view.colony().colonists().size(), showResidents, () -> {
            showResidents = !showResidents;
            hud();
        })).height(32).padRight(8);
        wood = resource(art.logs, "Madera");
        food = resource(art.berries, "Raciones");
        stone = resource(art.stones, "Piedra");
        cargo = resource(art.commands.get(CommandIcon.STOCK), "Carga");
        header.add().expandX();
        clock = ui.label("", ui.small, SOFT);
        header.add(clock).padLeft(6).padRight(8);
        play = ui.button("", true, this::togglePause);
        header.add(play).width(100).height(32).padRight(4);
        header.add(ui.button(useCases.execute(Playback.STATUS, null).speed() + "×", false, this::cycleSpeed))
                .width(49).height(32).padRight(10);
        header.add(ui.button("Menú", false, () -> saveScreen(""))).width(66).height(32);
    }

    private Table residentList() {
        Table list = ui.hudPanel(PANEL);
        list.pad(8);
        list.defaults().width(246).growX();
        for (int i = 0; i < view.colony().colonists().size(); i++) {
            Colonist person = view.colony().colonists().get(i);
            Table row = new Table();
            row.add(new Image(art.settlers[i])).size(21, 27).pad(3, 2, 3, 7);
            TextButton pick = ui.button(person.name() + "  ·  " + person.role().label,
                    person.id() == personId, () -> inspectPerson(person.id()));
            pick.getLabel().setAlignment(Align.left);
            row.add(pick).growX().height(32).pad(2);
            list.add(row).row();
        }
        list.add(ui.label("Puestos por oficio", ui.button, WHITE)).left().pad(11, 3, 5, 0).row();
        ColonySnapshot colony = view.colony();
        for (Role role : Role.PROFESSIONS) {
            int slots = colony.slots(role);
            int occupied = colony.occupiedSlots(role);
            Table row = new Table();
            row.add(ui.label(role.label, ui.button, WHITE)).left().expandX().padLeft(3);
            row.add(ui.label(occupied + "/" + slots, ui.small, occupied < slots ? GOLD : SOFT)).padRight(8);
            TextButton fewer = ui.button("-", false, () -> setProfessionSlots(role, slots - 1));
            TextButton more = ui.button("+", false, () -> setProfessionSlots(role, slots + 1));
            fewer.setDisabled(slots == 0);
            fewer.getLabel().setColor(Color.valueOf(slots == 0 ? SOFT : WHITE));
            more.setDisabled(slots == Integer.MAX_VALUE);
            row.add(fewer).size(29, 28).padRight(4);
            row.add(more).size(29, 28);
            list.add(row).padBottom(3).row();
        }
        list.pack();
        return list;
    }

    private void setProfessionSlots(Role role, int slots) {
        if (useCases.execute(Colonists.SET_PROFESSION_SLOTS, new Colonists.ProfessionSlots(world, role, slots))) {
            changed();
            hud();
        }
    }

    private void buildToolbar() {
        bar = ui.hudPanel(DARK);
        stage.addActor(bar);
        bar.pad(6, 6, 6, 6);
        bar.add().expandX();
        addTools(Tool.INSPECT);
        addToolbarDivider();
        addTools(Tool.BUILD, Tool.STOCK);
        addToolbarDivider();
        addTools(Tool.CHOP, Tool.QUARRY, Tool.HARVEST, Tool.PLANT, Tool.CLEAR);
        addToolbarDivider();
        bar.add(ui.command("Grilla", CommandIcon.GRID, null, grid, () -> {
            grid = !grid;
            hud();
        })).height(34).padRight(4);
        bar.add(ui.command("Techos", CommandIcon.ROOF, Input.Keys.toString(Input.Keys.T),
                showRoofs, this::toggleRoofs)).height(34);
        bar.add().expandX();
    }

    private void addToolbarDivider() {
        bar.add(ui.panel(LINE)).size(1, 24).pad(0, 4, 0, 6);
    }

    private void addTools(Tool... tools) {
        for (Tool item : tools) bar.add(commandButton(item)).height(34).padRight(3);
    }

    private Button commandButton(Tool item) {
        return ui.command(item.label, item.icon, Input.Keys.toString(item.key),
                item == tool, () -> setTool(item));
    }

    private Label resource(TextureRegion icon, String caption) {
        Table metric = ui.hudPanel(PANEL);
        metric.pad(0, 5, 0, 5);
        metric.add(new Image(icon)).size(19, 16).padRight(5);
        metric.add(ui.label(caption, ui.small, SOFT)).padRight(6);
        Label value = ui.label("", ui.button, WHITE);
        metric.add(value).minWidth(Value.prefWidth).left();
        header.add(metric).height(32).padRight(4);
        return value;
    }

    private void inspector(Table side) {
        String title;
        if (tool == Tool.BUILD) title = "Construir";
        else if (tool == Tool.CHOP) title = "Tala de árboles";
        else if (tool == Tool.HARVEST) title = "Recolectar bayas";
        else if (tool == Tool.QUARRY) title = "Recolectar piedra";
        else if (tool == Tool.PLANT) title = "Plantar";
        else if (tool == Tool.STOCK) title = "Acopio exterior";
        else if (tool == Tool.CLEAR) title = tool.label;
        else if (personId != 0) title = currentPerson().name();
        else if (buildingId != 0) title = currentBuilding().type().label;
        else title = "Inspector";
        var heading = new Table();
        Label titleLabel = ui.label(title, personId != 0 ? ui.heading : ui.hudTitle, WHITE);
        titleLabel.setEllipsis(true);
        heading.add(titleLabel).left().growX().minWidth(0);
        heading.add(ui.button("×", false, () -> setTool(Tool.INSPECT))).size(26).padLeft(8);
        if (personId != 0) {
            side.add(heading).height(PERSON_TITLE_HEIGHT).padBottom(INSPECTOR_TITLE_GAP).row();
            int contentWidth = PERSON_INSPECTOR_WIDTH - 2 * PANEL_PADDING;
            colonistInspector = new ColonistInspector(ui, contentWidth, currentPerson(), view.generationSeed());
            side.add(colonistInspector.pane()).width(contentWidth).row();
            return;
        }
        side.add(heading).padBottom(INSPECTOR_TITLE_GAP).row();
        details = paragraph("");
        details.setWidth(INSPECTOR_WIDTH - PANEL_PADDING * 2);
        side.add(details).row();
        if (tool == Tool.BUILD) {
            side.add(ui.button("Cuarto", drawingRoom, () -> {
                drawingRoom = true;
                roomDraft = null;
                resetTrace();
                updatePreview();
                hud();
            })).height(36).padTop(7).row();
            Table tools = new Table();
            tools.defaults().width((INSPECTOR_WIDTH - 2 * PANEL_PADDING) / 2f - 6).height(34).pad(3);
            for (List<BuildingType> row : List.of(List.of(BuildingType.WALL, BuildingType.DOOR),
                    List.of(BuildingType.WOOD_FLOOR, BuildingType.STONE_FLOOR),
                    List.of(BuildingType.BED, BuildingType.CABIN), List.of(BuildingType.DEPOT, BuildingType.COOP))) {
                for (BuildingType type : row) tools.add(ui.compactButton(type.label, !drawingRoom && blueprint == type,
                        () -> selectBlueprint(type)));
                tools.row();
            }
            side.add(tools).padTop(4).row();
            if (!drawingRoom && blueprint.isFloor()) {
                Table modes = new Table();
                modes.defaults().uniformX().growX().height(31).pad(3);
                for (TraceShape shape : List.of(TraceShape.FILL, TraceShape.LINE, TraceShape.AREA)) {
                    String label = switch (shape) {
                        case FILL -> "Balde";
                        case LINE -> "Línea";
                        case AREA -> "Área";
                    };
                    modes.add(ui.compactButton(label, floorShape == shape, () -> {
                        floorShape = shape;
                        resetTrace();
                        updatePreview();
                        hud();
                    }));
                }
                side.add(modes).padTop(4).row();
            }
            if (!drawingRoom && !usesTrace()) {
                side.add(ui.button("Girar plano   [R]", false, this::rotate)).height(36).padTop(7).row();
            }
        } else if (tool == Tool.STOCK) {
            Table filters = new Table();
            int column = 0;
            for (StockFilter filter : StockFilter.values()) {
                filters.add(ui.button(filter.label, filter == stockFilter, () -> {
                    stockFilter = filter;
                    hud();
                })).uniformX().growX().height(34).pad(3);
                if (++column % 2 == 0) filters.row();
            }
            side.add(filters).padTop(9).row();
        } else if (tool == Tool.PLANT) {
            for (Crop kind : List.of(Crop.VEGETABLE, Crop.ORCHARD)) {
                side.add(ui.button(kind.label, planting == kind, () -> {
                    planting = kind;
                    hud();
                })).height(36).padTop(7).row();
            }
            side.add(ui.button("Construir gallinero", false, () -> {
                blueprint = BuildingType.COOP;
                drawingRoom = false;
                setTool(Tool.BUILD);
            })).height(36).padTop(7).row();
        } else if (buildingId != 0) {
            buildingControls(side);
        } else if (tool == Tool.INSPECT && selected != null && economy.plotAt(selected) != null) {
            side.add(ui.button("Retirar cultivo", false, () -> {
                if (useCases.execute(Designations.REMOVE_PLANTING, new Designations.Removal(world, selected))) {
                    changed();
                    say("Cultivo retirado.");
                    hud();
                }
            })).height(36).padTop(12).row();
        }
    }

    private void selectBlueprint(BuildingType type) {
        blueprint = type;
        drawingRoom = false;
        roomDraft = null;
        resetTrace();
        if (type == BuildingType.DOOR) rotation %= 2;
        updatePreview();
        hud();
    }

    private Building layerAt(boolean floor) {
        if (selected == null) return null;
        return floor ? world.colony().floorAt(selected) : world.colony().buildingAt(selected);
    }

    private void buildingControls(Table side) {
        Building site = currentBuilding();
        Building otherLayer = layerAt(!site.type().isFloor());
        if (otherLayer != null) {
            String label = otherLayer.type().isFloor() ? "Ver piso" : "Ver construcción";
            side.add(ui.button(label, false, () -> {
                buildingId = otherLayer.id();
                showInterior = false;
                hud();
            })).height(32).padTop(8).row();
        }
        if (!site.complete()) {
            side.add(ui.button("Cancelar plano", false, this::cancelPlan)).height(36).padTop(8).row();
            return;
        }
        if (view.colony().doors().containsKey(buildingId)) {
            Table doors = new Table();
            doors.add(ui.compactButton("Abrir puerta", false, () -> setDoor(true))).uniformX().growX().height(34).padRight(3);
            doors.add(ui.compactButton("Cerrar puerta", false, () -> setDoor(false))).uniformX().growX().height(34).padLeft(3);
            side.add(doors).padTop(8).row();
        }
        boolean dismantling = view.colony().dismantling().containsKey(buildingId);
        if (site.type() == BuildingType.BED && !dismantling) {
            bedOwnerButton(side, "Sin dueño", 0);
            for (Colonist person : view.colony().colonists()) bedOwnerButton(side, person.name(), person.id());
        } else if (showRoofs && site.type().hasRoof()) {
            side.add(ui.button(showInterior ? "Ver exterior" : "Ver interior", showInterior, () -> {
                showInterior = !showInterior;
                hud();
            })).height(34).padTop(8).row();
        }
        side.add(ui.button(dismantling ? "Cancelar desmontaje" : "Desmontar", dismantling, () -> {
            if (useCases.execute(Blueprints.SET_DISMANTLING,
                    new Blueprints.DismantlingRequest(world, buildingId, !dismantling))) {
                changed();
                hud();
            } else {
                say("Hay otra obra activa en la misma casilla.");
            }
        })).height(36).padTop(8).row();
    }

    private void setDoor(boolean open) {
        if (useCases.execute(Blueprints.SET_DOOR_OPEN, new Blueprints.DoorRequest(world, buildingId, open))) changed();
    }

    private void cancelPlan() {
        Building site = currentBuilding();
        if (!useCases.execute(Blueprints.CANCEL, new Blueprints.Cancellation(world, buildingId))) return;
        Building otherLayer = layerAt(!site.type().isFloor());
        buildingId = otherLayer == null ? 0 : otherLayer.id();
        changed();
        feedback = "Plano cancelado.";
        hud();
    }

    private void bedOwnerButton(Table side, String label, long ownerId) {
        side.add(ui.button(label, currentBuilding().ownerId() == ownerId, () -> {
            if (useCases.execute(Blueprints.ASSIGN_BED_OWNER, new Blueprints.BedOwnership(world, buildingId, ownerId))) {
                changed();
                hud();
            }
        })).height(36).padTop(7).row();
    }

    private void updateHud() {
        WorldCalendar.Day day = calendar.day();
        String weather = day.rainMm() > 0 ? "Lluvia " + day.rainMm() + " mm"
                : day.low() < 0 ? "Helada" : "Seco";
        clock.setText(colonyDate.format(day.date()) + "  ·  " + calendar.time() + "  ·  " + day.season().label
                + "\n" + (calendar.isDaylight() ? "Día" : "Noche") + "  ·  " + calendar.temperature() + " °C  ·  "
                + weather);
        play.setText(useCases.execute(Playback.STATUS, null).paused() ? "Reanudar" : "Pausar");
        wood.setText(economy.wood());
        food.setText(economy.food());
        stone.setText(economy.stone());
        cargo.setText(economy.carried());
        if (details != null) {
            String text = inspectorText();
            if (tool == Tool.INSPECT && !view.colony().pendingReturns().isEmpty()) {
                int units = view.colony().pendingReturns().stream().mapToInt(PendingReturn::units).sum();
                text += "\nDevolución pendiente · " + units + " unidades";
            }
            details.setText(text);
        }
        if (colonistInspector != null) {
            Colonist person = currentPerson();
            Cell position = person.position();
            map.centerOn(position.x() + .5f, position.y() + .5f);
            var activity = useCases.execute(Inspection.ACTIVITY, new Inspection.ActivityRequest(world, person));
            var ration = useCases.execute(Inspection.LAST_RATION, new Inspection.LastRationRequest(view.colony(), person));
            var mind = useCases.execute(Inspection.MIND, new Inspection.MindRequest(view.colony(), person,
                    view.generationSeed()));
            colonistInspector.update(person, view.generationSeed(), activity, ration, economy, mind);
        }
        if (side != null) layoutRightPanels();
        String status = tool == Tool.BUILD && placement != null && !placement.valid()
                ? placement.reason() : feedback;
        if (!status.contentEquals(notice.getText())) {
            notice.setText(status);
            statusPanel.setVisible(!status.isEmpty());
            if (statusPanel.isVisible()) {
                statusMeasure.setText(ui.small, status);
                float width = Math.min(390, (int) Math.ceil(statusMeasure.width) + 1);
                notice.setWidth(width);
                statusPanel.getCell(notice).width(width);
                statusPanel.pack();
            }
        }
    }

    private String inspectorText() {
        if (tool == Tool.BUILD) {
            if (drawingRoom) {
                RoomPlan outline = roomDraft;
                if (outline == null && dragStart != null && hover != null) outline = new RoomPlan(dragStart, hover);
                String instruction = roomDraft == null
                        ? "Arrastrá entre dos esquinas. Dibujá al menos 3 × 4 para colocar una cama."
                        : "Hacé clic en un lado para ubicar la puerta.";
                return outline == null ? instruction : instruction + "\nCosto total · "
                        + (outline.perimeter().size() + 1) + " de madera";
            }
            String instruction = switch (blueprint) {
                case WALL -> "Arrastrá o hacé Mayús + clic para continuar desde el último punto.";
                case WOOD_FLOOR, STONE_FLOOR -> switch (floorShape) {
                    case FILL -> "Hacé clic para rellenar. Arrastrá o usá Mayús + clic para trazar una línea.";
                    case LINE -> "Arrastrá o hacé Mayús + clic para continuar desde el último punto.";
                    case AREA -> "Arrastrá para pintar un rectángulo. Mayús + clic traza una línea.";
                };
                case DOOR -> "Hacé clic para colocar la puerta. Usá R para girarla.";
                case BED -> "Colocá la cama de dos casillas dentro de un cuarto.";
                case CABIN -> "Refugio de dos plazas.";
                case DEPOT -> "Las casillas interiores guardan madera, piedra y comida.";
                case COOP -> "Aloja dos gallinas. Dejá pasto libre cerca de la entrada.";
            };
            if (usesTrace() && trace == null) return instruction + "\nCosto total · —";
            int cost = trace == null ? blueprint.materialUnits : trace.cost();
            return instruction + "\nCosto total · " + cost + " de " + blueprint.material.label;
        }
        if (tool == Tool.CHOP)
            return "Hacé clic en un árbol o arrastrá para marcar varios. Cada árbol talado deja "
                    + economy.treeWood()
                    + " de madera.";
        if (tool == Tool.HARVEST)
            return "Hacé clic en un arbusto o arrastrá para marcar varios. "
                    + "Las bayas cosechadas quedan en una pila de comida.";
        if (tool == Tool.QUARRY)
            return "Hacé clic o arrastrá para marcar rocas. Cada roca deja " + economy.rockStone() + " de piedra.";
        if (tool == Tool.PLANT)
            return "Hacé clic o arrastrá sobre suelo fértil libre. " + (planting == Crop.VEGETABLE
                    ? "La lechuga vuelve a sembrarse después de cada cosecha."
                    : "El manzano injertado florece en primavera y da fruta en otoño.")
                    + "\nLos colonos recogen lo que madura.";
        if (tool == Tool.STOCK)
            return "Elegí qué guardar y pintá las casillas. Cada una admite una pila de hasta "
                    + economy.stackLimit() + " unidades.";
        if (tool == Tool.CLEAR)
            return "Hacé clic o arrastrá para quitar marcas de tala, recolección y acopio. "
                    + "Las pilas quedan en su lugar.";
        if (buildingId != 0) {
            Building b = currentBuilding();
            String blockage = useCases.execute(Blueprints.BLOCKAGE, new Blueprints.ClearanceRequest(world, buildingId));
            String status = blockage.isEmpty() ? "" : "\n" + blockage;
            String door = doorText();
            Integer dismantled = view.colony().dismantling().get(buildingId);
            if (dismantled != null) {
                return "Desmontaje · " + dismantled + " / " + b.type().dismantleWork()
                        + "\nRecuperación · " + b.type().salvageUnits() + " de " + b.type().material.label
                        + (b.delivered() == 0 ? "" : "\nMaterial de reparación · " + b.delivered() + " de " + b.material().label)
                        + door + status;
            }
            if (!b.complete()) {
                return "Material entregado · " + b.delivered() + " / " + b.cost() + " de " + b.material().label
                        + "\nConstrucción · " + b.progress() + " / " + b.workNeeded() + status;
            }
            if (b.type().isFloor()) return "Piso terminado" + storageText(selected);
            if (b.type() == BuildingType.BED) return bedText(b) + status;
            if (b.type() == BuildingType.WALL) return "Pared terminada" + status;
            if (b.type() == BuildingType.DOOR) return door.stripLeading() + status;
            var inside = b.layout().inside();
            String use;
            if (b.type() == BuildingType.COOP) {
                Cell nest = inside.getFirst();
                ReadEconomy.Plot plot = economy.plotAt(nest);
                use = economy.hensPerCoop() + " gallinas  ·  " + plot.units() + " huevos en el nido"
                        + "\n" + (useCases.execute(ReadEconomy.HAS_PASTURE, new ReadEconomy.PastureRequest(world, nest))
                                ? plot.status() : "Sin pasto accesible o refugio en mal estado")
                        + "\nRaciones por retirar: " + economy.unitsAt(nest, Goods.FOOD);
            } else if (b.type() == BuildingType.CABIN) {
                long occupants =
                        view.colony().colonists().stream()
                                .filter(p -> inside.contains(p.position()))
                                .count();
                use = "Plazas ocupadas: " + occupants + " / 2";
            } else {
                int stored =
                        inside.stream()
                                .mapToInt(c -> economy.unitsAt(c, Goods.WOOD))
                                .sum();
                int rations = inside.stream().mapToInt(c -> economy.unitsAt(c, Goods.FOOD)).sum();
                int stones = inside.stream().mapToInt(c -> economy.unitsAt(c, Goods.STONE)).sum();
                use = stored + " madera  ·  " + stones + " piedra\n" + rations + " raciones";
            }
            return use
                    + "\nEstado: "
                    + b.condition() / 100
                    + " %"
                    + (b.needsRepair()
                            ? "\nReparación: "
                                    + b.progress()
                                    + " / "
                                    + REPAIR_WORK
                                    + "\nMadera entregada: "
                                    + b.delivered()
                                    + " / "
                                    + REPAIR_WOOD
                            : "") + door + status;
        }
        if (selected != null) {
            var colony = economy;
            var plot = colony.plotAt(selected);
            if (plot != null) {
                return plot.kind().label + "\n" + plot.status()
                        + "\nHumedad del suelo: " + plot.moisturePercent() + " %"
                        + "\nPor cosechar: " + plot.units()
                        + "\nRaciones por retirar: " + colony.unitsAt(selected, Goods.FOOD);
            }
            var tree = colony.treeAt(selected);
            if (tree != null)
                return "Árbol"
                        + (tree.marked() ? " marcado" : "")
                        + "\nTala: "
                        + tree.progress()
                        + " / "
                        + economy.chopTicks();
            var bush = colony.bushAt(selected);
            if (bush != null) return "Arbusto" + (bush.marked() ? " marcado" : "")
                    + "\nRaciones por recolectar: " + bush.units();
            var rock = colony.rockAt(selected);
            if (rock != null) {
                String blockage = useCases.execute(ReadEconomy.ROCK_BLOCKAGE, new ReadEconomy.RockRequest(world, selected));
                return "Roca" + (rock.marked() ? " marcada" : "")
                        + "\nExtracción · " + rock.progress() + " / " + economy.quarryWork()
                        + "\nRinde " + economy.rockStone() + " de piedra"
                        + (blockage.isEmpty() ? "" : "\n" + blockage);
            }
            String terrain =
                    switch (view.map().terrainAt(selected.x(), selected.y())) {
                        case WATER -> "Agua";
                        case SOIL -> "Tierra";
                        case GRASS -> "Pasto";
                        case SAND -> "Arena";
                        case STONE -> "Piedra";
                    };
            return terrain
                    + "  ·  "
                    + selected.x()
                    + ", "
                    + selected.y()
                    + storageText(selected);
        }
        return "";
    }

    private String doorText() {
        DoorState door = view.colony().doors().get(buildingId);
        if (door == null) return "";
        return "\n" + switch (door) {
            case CLOSED -> "Puerta cerrada";
            case HELD_OPEN -> "Puerta abierta por el jugador";
            case AUTO_OPEN -> "Puerta abierta para el paso";
            case CLOSING -> "La puerta se cerrará al quedar libre";
        };
    }

    private String storageText(Cell cell) {
        if (cell == null) return "";
        StockFilter filter = economy.stockpileAt(cell);
        ReadEconomy.Pile pile = economy.pileAt(cell);
        return (filter == null ? "" : "\nAcopio · " + filter.label)
                + (pile == null ? "" : "\nPila · " + pile.units() + " de " + pile.resource().label);
    }

    private String bedText(Building bed) {
        Cell foot = bed.layout().footprint().getFirst();
        int room = useCases.execute(Blueprints.ROOM_SIZE, new Blueprints.RoomProbe(world, foot));
        String status = room > 0 ? "Cuarto de " + room + " casillas\nLibre" : "Necesita un cuarto cerrado con puerta";
        String owner = "Sin dueño";
        for (Colonist person : view.colony().colonists()) {
            if (person.id() == bed.ownerId()) owner = person.name();
            if (person.job().action() == Action.REST && person.job().buildingId() == bed.id()) {
                status = person.name() + (person.position().equals(foot) ? " está durmiendo" : " reservó esta cama");
            }
        }
        return status + "\nDueño: " + owner;
    }

    private Colonist currentPerson() {
        return view.colony().colonists().stream()
                .filter(p -> p.id() == personId)
                .findFirst()
                .orElseThrow();
    }

    private Building currentBuilding() {
        return view.colony().buildings().stream()
                .filter(b -> b.id() == buildingId)
                .findFirst()
                .orElseThrow();
    }

    private void inspectPerson(long id) {
        tool = Tool.INSPECT;
        personId = id;
        buildingId = 0;
        showInterior = showResidents = false;
        selected = null;
        feedback = "";
        hud();
    }

    private void setTool(Tool next) {
        tool = next;
        resetTrace();
        roomDraft = null;
        personId = buildingId = 0;
        showInterior = false;
        selected = null;
        feedback = "";
        updatePreview();
        hud();
    }

    private void changed() {
        dirty = true;
        refreshView();
    }

    private void togglePause() {
        useCases.execute(Playback.TOGGLE_PAUSE, null);
        updateHud();
    }

    private void toggleRoofs() {
        showRoofs = !showRoofs;
        hud();
    }

    private void cycleSpeed() {
        useCases.execute(Playback.CYCLE_SPEED, null);
        hud();
    }

    private void rotate() {
        if (drawingRoom || usesTrace()) return;
        rotation = (rotation + 1) % (blueprint == BuildingType.DOOR ? 2 : 4);
        updatePreview();
        updateHud();
    }

    private void updatePreview() {
        placement = null;
        trace = null;
        if (tool != Tool.BUILD || hover == null) return;
        if (!drawingRoom) {
            if (usesTrace()) {
                if (hover.equals(tracePlacedAt) && dragStart == null && !shiftHeld()) return;
                trace = useCases.execute(Blueprints.PREVIEW_TRACE, traceRequest(dragStart, hover));
                placement = trace.placement();
            } else {
                placement = useCases.execute(Blueprints.PREVIEW, new Blueprints.PlacementRequest(world, blueprint, hover, rotation));
            }
        } else if (roomDraft != null) {
            if (roomDraft.doorRotation(hover) >= 0)
                placement = useCases.execute(Blueprints.PREVIEW_ROOM, new Blueprints.RoomRequest(world, roomDraft, hover));
        } else if (dragStart != null && !dragStart.equals(hover)) {
            placement = useCases.execute(Blueprints.PREVIEW_ROOM,
                    new Blueprints.RoomRequest(world, new RoomPlan(dragStart, hover), null));
        }
    }

    private boolean usesTrace() {
        return blueprint == BuildingType.WALL || blueprint.isFloor();
    }

    private void resetTrace() {
        traceAnchor = null;
        tracePlacedAt = null;
    }

    private static boolean shiftHeld() {
        return Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) || Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT);
    }

    private Blueprints.TraceRequest traceRequest(Cell from, Cell to) {
        Cell start = from == null ? to : from;
        if (shiftHeld() && start.equals(to)) {
            Cell anchor = traceAnchor == null ? start : traceAnchor;
            return new Blueprints.TraceRequest(world, blueprint, anchor, to, TraceShape.LINE);
        }
        TraceShape shape = blueprint == BuildingType.WALL ? TraceShape.LINE : floorShape;
        if (shape == TraceShape.FILL && !start.equals(to)) shape = TraceShape.LINE;
        return new Blueprints.TraceRequest(world, blueprint, start, to, shape);
    }

    private void say(String text) {
        feedback = text;
        if (notice != null && screen != Screen.COLONY) notice.setText(text);
    }

    private void saveScreen(String text) {
        useCases.execute(Playback.PAUSE, null);
        feedback = text;
        Table panel = menuPanel(Screen.SAVE, "Colonia en pausa");
        panel.add(paragraph(view.name() + "  ·  " + colonyDate.format(calendar.day().date())
                + "  " + calendar.time())).padTop(12).row();
        rule(panel);
        menuButton(
                panel,
                "Guardar partida",
                true,
                () -> {
                    if (save()) saveScreen("Partida guardada.");
                });
        menuButton(
                panel,
                "Seguir jugando",
                false,
                () -> {
                    feedback = "";
                    hud();
                });
        menuButton(panel, "Volver al inicio", false, () -> leave(false));
        menuButton(panel, "Salir del juego", false, () -> leave(true));
        message(panel);
    }

    private boolean save() {
        try {
            useCases.execute(Colonies.SAVE, new Colonies.SaveRequest(saveFile, view));
            dirty = false;
            return true;
        } catch (SaveException | IllegalArgumentException error) {
            say(error.getMessage());
            return false;
        }
    }

    private void leave(boolean quit) {
        if (!dirty) {
            finishExit(quit);
            return;
        }
        useCases.execute(Playback.PAUSE, null);
        closingApp = quit;
        feedback = "";
        Table panel = menuPanel(Screen.LEAVE, "Guardar cambios");
        panel.add(paragraph("Hay avances pendientes en " + view.name() + ".")).padTop(12).row();
        rule(panel);
        menuButton(
                panel,
                "Guardar y salir",
                true,
                () -> {
                    if (save()) finishExit(closingApp);
                });
        menuButton(panel, "Descartar y salir", false, () -> finishExit(closingApp));
        menuButton(
                panel,
                "Seguir jugando",
                false,
                () -> {
                    feedback = "";
                    hud();
                });
        message(panel);
    }

    private void finishExit(boolean quit) {
        dirty = false;
        feedback = "";
        if (quit) Gdx.app.exit();
        else home();
    }

    boolean closeWindow() {
        if (world == null || !dirty) return true;
        leave(true);
        return false;
    }

    private void mapAction(Cell from, Cell to) {
        if (!tool.selectsArea() && !view.map().contains(to.x(), to.y())) return;
        switch (tool) {
            case INSPECT -> {
                Inspection.Selection selection = useCases.execute(Inspection.INSPECT_CELL, new Inspection.CellRequest(world, to, personId, view.colony()));
                if (selection.personId() != 0) {
                    inspectPerson(selection.personId());
                    return;
                }
                personId = 0;
                selected = selection.cell();
                if (buildingId != selection.buildingId()) showInterior = false;
                buildingId = selection.buildingId();
                feedback = "";
            }
            case BUILD -> {
                if (drawingRoom) {
                    placeRoom(from, to);
                    return;
                }
                if (usesTrace()) {
                    placeTrace(from, to);
                    return;
                }
                try {
                    buildingId = useCases.execute(Blueprints.PLACE,
                            new Blueprints.PlacementRequest(world, blueprint, to, rotation));
                } catch (IllegalArgumentException rejection) {
                    say(rejection.getMessage());
                    return;
                }
                selected = to;
                tool = Tool.INSPECT;
                changed();
                feedback = "Plano colocado.";
            }
            case CHOP, HARVEST, STOCK, CLEAR, PLANT, QUARRY -> {
                var area = new Designations.Area(from, to, view.map());
                Designations.Effects effects = switch (tool) {
                    case CHOP -> useCases.execute(Designations.MARK_TREES, new Designations.AreaRequest(world, area));
                    case HARVEST -> useCases.execute(Designations.MARK_BUSHES, new Designations.AreaRequest(world, area));
                    case QUARRY -> useCases.execute(Designations.MARK_ROCKS, new Designations.AreaRequest(world, area));
                    case STOCK -> useCases.execute(Designations.ADD_STOCKPILES, new Designations.StockRequest(world, area, stockFilter));
                    case CLEAR -> useCases.execute(Designations.CLEAR, new Designations.AreaRequest(world, area));
                    case PLANT -> useCases.execute(Designations.PLANT, new Designations.PlantRequest(world, area, planting));
                    default -> throw new IllegalStateException("La herramienta no marca áreas.");
                };
                if (effects.changed()) changed();
                feedback = switch (tool) {
                    case CHOP -> "Árboles marcados: " + effects.trees();
                    case HARVEST -> "Arbustos marcados: " + effects.bushes();
                    case QUARRY -> "Rocas marcadas · " + effects.rocks();
                    case STOCK -> "Casillas de acopio actualizadas: " + effects.stockpiles();
                    case PLANT -> effects.plantings() > 0 ? "Casillas plantadas: " + effects.plantings() : "Hace falta suelo fértil libre.";
                    case CLEAR -> "Marcas de tala quitadas: " + effects.trees()
                            + "\nMarcas de recolección quitadas: " + (effects.bushes() + effects.rocks())
                            + "\nCasillas de acopio quitadas: " + effects.stockpiles();
                    default -> throw new IllegalStateException("La herramienta no marca áreas.");
                };
            }
        }
        hud();
    }

    private void placeTrace(Cell from, Cell to) {
        var request = traceRequest(from, to);
        trace = useCases.execute(Blueprints.PREVIEW_TRACE, request);
        placement = trace.placement();
        if (!placement.valid()) {
            say(placement.reason());
            return;
        }
        traceAnchor = request.shape() == TraceShape.LINE && !trace.cells().isEmpty() ? trace.cells().getLast() : to;
        tracePlacedAt = to;
        if (trace.cells().isEmpty()) {
            feedback = "";
            updatePreview();
            return;
        }
        int count = useCases.execute(Blueprints.PLACE_TRACE, request).size();
        changed();
        feedback = count == 1 ? "Se colocó 1 plano." : "Se colocaron " + count + " planos.";
    }

    private void placeRoom(Cell from, Cell to) {
        if (roomDraft == null) {
            RoomPlan proposal = new RoomPlan(from, to);
            var check = useCases.execute(Blueprints.PREVIEW_ROOM, new Blueprints.RoomRequest(world, proposal, null));
            if (!check.valid()) {
                say(check.reason());
                return;
            }
            roomDraft = proposal;
            feedback = "";
            updatePreview();
            hud();
            return;
        }
        try {
            buildingId = useCases.execute(Blueprints.PLACE_ROOM, new Blueprints.RoomRequest(world, roomDraft, to));
        } catch (IllegalArgumentException rejection) {
            say(rejection.getMessage());
            return;
        }
        roomDraft = null;
        selected = to;
        tool = Tool.INSPECT;
        changed();
        feedback = "Plano del cuarto colocado.";
        hud();
    }

    private Vector2 pointer(int x, int y) {
        return stage.screenToStageCoordinates(new Vector2(x, y));
    }

    private boolean onMap(Vector2 p) {
        return map.contains(p.x, p.y) && !covers(side, p) && !covers(residents, p) && !covers(minimapPanel, p);
    }

    private boolean covers(Actor actor, Vector2 point) {
        return actor != null && point.x >= actor.getX() && point.x < actor.getRight()
                && point.y >= actor.getY() && point.y < actor.getTop();
    }

    private void updateHover() {
        Vector2 p = pointer(Gdx.input.getX(), Gdx.input.getY());
        Cell cell = onMap(p) ? map.cell(p.x, p.y) : null;
        boolean moved = !java.util.Objects.equals(cell, hover);
        boolean shift = shiftHeld();
        if (moved) tracePlacedAt = null;
        if (moved || previewShift != shift) {
            hover = cell;
            previewShift = shift;
            updatePreview();
        }
    }

    private final class Controls extends InputAdapter {
        Vector2 lastPan;

        @Override
        public boolean touchDown(int x, int y, int pointer, int button) {
            Vector2 p = pointer(x, y);
            if (screen != Screen.COLONY || !onMap(p)) return false;
            if (button == Input.Buttons.LEFT) dragStart = map.cell(p.x, p.y);
            else if (personId == 0) lastPan = p;
            else return false;
            return true;
        }

        @Override
        public boolean touchDragged(int x, int y, int pointer) {
            if (screen != Screen.COLONY || lastPan == null) return false;
            Vector2 p = pointer(x, y);
            map.pan((lastPan.x - p.x) / map.tile, (lastPan.y - p.y) / map.tile);
            lastPan = p;
            return true;
        }

        @Override
        public boolean touchUp(int x, int y, int pointer, int button) {
            lastPan = null;
            if (button != Input.Buttons.LEFT) return false;
            Cell start = dragStart;
            dragStart = null;
            Vector2 p = pointer(x, y);
            if (screen != Screen.COLONY || start == null || !onMap(p)) {
                if (screen == Screen.COLONY) updatePreview();
                return false;
            }
            hover = map.cell(p.x, p.y);
            if (tool != Tool.BUILD || !usesTrace() || drawingRoom) updatePreview();
            mapAction(start, hover);
            return true;
        }

        @Override
        public boolean scrolled(float dx, float dy) {
            if (screen != Screen.COLONY || !onMap(pointer(Gdx.input.getX(), Gdx.input.getY())))
                return false;
            map.tile = Math.clamp(Math.round(map.tile - dy * 4), 18, 64);
            map.centerOn(map.centerX, map.centerY);
            return true;
        }

        @Override
        public boolean keyDown(int key) {
            if (key == Input.Keys.F11) {
                requestDisplayMode(!Gdx.graphics.isFullscreen());
                return true;
            }
            if (key == Input.Keys.ESCAPE) {
                switch (screen) {
                    case HOME -> Gdx.app.exit();
                    case COLONY -> saveScreen("");
                    case SAVE, LEAVE -> {
                        feedback = "";
                        hud();
                    }
                    case RECOVER, NEW -> {
                        feedback = "";
                        home();
                    }
                }
                return true;
            }
            if (screen != Screen.COLONY) return false;
            for (Tool item : Tool.values()) {
                if (key == item.key) {
                    setTool(item);
                    return true;
                }
            }
            switch (key) {
                case Input.Keys.SPACE -> togglePause();
                case Input.Keys.T -> toggleRoofs();
                case Input.Keys.R -> {
                    if (tool == Tool.BUILD) rotate();
                }
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    private boolean key(int a, int b) {
        return Gdx.input.isKeyPressed(a) || Gdx.input.isKeyPressed(b);
    }

    private void playFrame(float dt) {
        if (personId == 0) {
            float distance = dt * 420 / map.tile;
            if (key(Input.Keys.A, Input.Keys.LEFT)) map.pan(-distance, 0);
            if (key(Input.Keys.D, Input.Keys.RIGHT)) map.pan(distance, 0);
            if (key(Input.Keys.W, Input.Keys.UP)) map.pan(0, distance);
            if (key(Input.Keys.S, Input.Keys.DOWN)) map.pan(0, -distance);
        }
        updateHover();
        int ticks = useCases.execute(Playback.ADVANCE_FRAME, new Playback.Frame(world, dt));
        if (ticks > 0) {
            boolean wasPlan = buildingId != 0 && !currentBuilding().complete();
            changed();
            if (buildingId != 0 && view.colony().buildings().stream().noneMatch(site -> site.id() == buildingId)) {
                Building exposed = layerAt(false);
                if (exposed == null) exposed = layerAt(true);
                buildingId = exposed == null ? 0 : exposed.id();
                showInterior = false;
                hud();
            } else if (wasPlan && currentBuilding().complete()) {
                hud();
            }
        }
        updateHud();
    }

    @Override
    public void render() {
        float dt = Math.min(.15f, Gdx.graphics.getDeltaTime());
        if (screen == Screen.COLONY) playFrame(dt);
        Gdx.gl.glClearColor(.10f, .12f, .10f, 1);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        stage.getViewport().apply();
        Batch batch = stage.getBatch();
        batch.setProjectionMatrix(stage.getCamera().combined);
        batch.begin();
        if (screen == Screen.COLONY) {
            map.draw(batch, view, economy, grid, showRoofs, personId, showInterior ? buildingId : 0, selected);
            if (tool == Tool.BUILD && drawingRoom) {
                RoomPlan outline = roomDraft;
                if (outline == null && hover != null)
                    outline = new RoomPlan(dragStart == null ? hover : dragStart, hover);
                if (outline != null)
                    map.roomPreview(batch, outline, roomDraft != null ? hover : null, view.map(), placement);
            } else if (tool == Tool.BUILD && trace != null)
                map.tracePreview(batch, blueprint, trace);
            else if (hover != null && tool == Tool.BUILD && placement != null)
                map.preview(batch, blueprint, hover, rotation, placement);
            else if (hover != null && tool.selectsArea())
                map.selection(batch, dragStart == null ? hover : dragStart, hover,
                        view.map(), tool == Tool.CLEAR);
            if (tool == Tool.BUILD && !drawingRoom && usesTrace() && shiftHeld() && traceAnchor != null)
                map.traceAnchor(batch, traceAnchor);
        } else if (world != null) {
            scenery.draw(batch, view, economy, false, showRoofs, 0, 0, null);
        } else {
            scenery.draw(batch, illustration, illustrationEconomy, false, true, 0, 0, null);
        }
        batch.setColor(Color.WHITE);
        batch.end();
        stage.act(dt);
        stage.draw();
    }

    @Override
    public void resize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        if (restoreWindowedBounds && !Gdx.graphics.isFullscreen()) {
            restoreWindowedBounds = false;
            // Reapply the client bounds after Mutter attaches the frame.
            Gdx.app.postRunnable(() -> {
                if (Gdx.graphics.isFullscreen()) return;
                var window = ((Lwjgl3Graphics) Gdx.graphics).getWindow();
                GLFW.glfwSetWindowSize(window.getWindowHandle(), windowedWidth, windowedHeight);
                window.setPosition(windowedX, windowedY);
            });
        }
        updateViewport(width, height);
        updateDisplayOptions();
    }

    private void updateViewport(int width, int height) {
        if (width <= 0 || height <= 0) return;
        float fitScale = Math.min(width / (float) MIN_UI_WIDTH, height / (float) MIN_UI_HEIGHT);
        viewport.setUnitsPerPixel(1f / Math.min(displayScale, fitScale));
        viewport.update(width, height, true);
        controls.lastPan = null;
        dragStart = null;
        layoutScreen();
    }

    @Override
    public void dispose() {
        if (Main.usesPixelCoordinates()) {
            var window = ((Lwjgl3Graphics) Gdx.graphics).getWindow();
            GLFW.glfwSetWindowContentScaleCallback(window.getWindowHandle(), null).free();
        }
        stage.dispose();
        ui.dispose();
        minimap.dispose();
        art.dispose();
    }
}
