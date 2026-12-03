package com.colonystories.desktop;

import static com.colonystories.desktop.Theme.*;
import static com.colonystories.simulation.ColonySnapshot.*;

import com.badlogic.gdx.*;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.ScreenViewport;
import com.colonystories.colonies.Colonies;
import com.colonystories.construction.Blueprints;
import com.colonystories.economy.Designations;
import com.colonystories.inspection.Inspection;
import com.colonystories.playback.Playback;
import com.colonystories.roles.Colonists;
import com.colonystories.desktop.PixelArt.CommandIcon;
import com.colonystories.persistence.*;
import com.colonystories.simulation.*;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot.*;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

final class ColonyGame extends ApplicationAdapter {
    static final int MIN_UI_WIDTH = 1200, MIN_UI_HEIGHT = 720;
    private static final int HEADER_HEIGHT = 70, TOOLBAR_HEIGHT = 72, SIDEBAR_WIDTH = 308;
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
        PLANT("Plantar", CommandIcon.PLANT, Input.Keys.NUM_7);

        final String label;
        final CommandIcon icon;
        final int key;

        Tool(String label, CommandIcon icon, int key) {
            this.label = label;
            this.icon = icon;
            this.key = key;
        }

        boolean selectsArea() {
            return this == CHOP || this == HARVEST || this == STOCK || this == CLEAR || this == PLANT;
        }
    }

    private final H2SaveRepository repository = new H2SaveRepository();
    private final Colonies.Create createColony = new Colonies.Create();
    private final Colonies.ListSaved listColonies = new Colonies.ListSaved(directory ->
            repository.colonies(directory).stream()
                    .map(saved -> new Colonies.Saved(saved.file(), saved.name(), saved.savedAt()))
                    .toList());
    private final Colonies.Open openColony = new Colonies.Open(repository);
    private final Colonies.Save saveColony = new Colonies.Save(repository);
    private final Playback playback = new Playback();
    private final Path directory;
    private final boolean useXWayland;
    private final Controls controls = new Controls();
    private final ScreenViewport viewport = new ScreenViewport();
    private final DateTimeFormatter date =
            DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm").withZone(ZoneId.systemDefault());
    private final DateTimeFormatter colonyDate = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private Stage stage;
    private Theme ui;
    private PixelArt art;
    private MapPainter map, scenery;
    private Screen screen;
    private WorldState world;
    private WorldSnapshot view, illustration;
    private WorldCalendar.Reading calendar;
    private Path saveFile;
    private boolean dirty, grid, closingApp;
    private int rotation;
    private float displayScale = 1f;
    private Tool tool = Tool.INSPECT;
    private Stockpile stockFilter = Stockpile.WOOD;
    private FoodPlot.Kind planting = FoodPlot.Kind.VEGETABLE;
    private BuildingType blueprint = BuildingType.CABIN;
    private long personId, buildingId;
    private Cell selected, hover, dragStart;
    private Label clock, wood, food, cargo, details, notice;
    private TextButton play;
    private TextButton windowedOption, fullscreenOption;
    private Table menu, displayOptions, header, side, bar;
    private int windowedWidth, windowedHeight, windowedX, windowedY;
    private boolean restoreWindowedBounds;
    private String feedback = "";
    private Colony.Placement placement;
    private List<Colonies.Saved> saves = List.of();

    ColonyGame(Path directory, boolean useXWayland) {
        this.directory = directory;
        this.useXWayland = useXWayland;
    }

    @Override
    public void create() {
        stage = new Stage(viewport);
        art = new PixelArt();
        ui = new Theme(art);
        map = new MapPainter(art, ui.small, false);
        scenery = new MapPainter(art, ui.small, true);
        scenery.centerX = 34;
        scenery.centerY = 32;
        scenery.tile = 37;
        illustration = illustration();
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

    private WorldSnapshot illustration() {
        WorldSnapshot base = WorldState.newColony("Bosque", 113).snapshot();
        var cabin =
                new Building(
                        3, BuildingType.CABIN, new Cell(35, 32), 0, true, 0, 0, FULL_CONDITION);
        var depot =
                new Building(
                        4, BuildingType.DEPOT, new Cell(39, 27), 1, true, 0, 0, FULL_CONDITION);
        var trees = new java.util.TreeMap<>(base.colony().trees());
        for (Building b : List.of(cabin, depot)) {
            for (Cell c : b.layout().footprint()) trees.remove(c);
        }
        var people =
                List.of(
                        new Colonist(1, "Alba", new Cell(35, 30), Role.FREE, 0, Job.IDLE),
                        new Colonist(2, "Bruno", new Cell(39, 32), Role.HAUL, 3, Job.IDLE));
        var colony =
                new ColonySnapshot(
                        trees,
                        Map.of(),
                        Map.of(new Cell(40, 29), new ItemStack(Resource.WOOD, 7),
                                new Cell(41, 29), new ItemStack(Resource.WOOD, 4)),
                        Map.of(),
                        List.of(cabin, depot),
                        people);
        return new WorldSnapshot(
                base.name(),
                0,
                5,
                base.generationSeed(),
                base.randomState(),
                1,
                base.map(),
                List.of(),
                colony);
    }

    private void begin(Screen next) {
        screen = next;
        stage.clear();
        dragStart = null;
        notice = null;
        displayOptions = null;
        windowedOption = fullscreenOption = null;
    }

    private void layoutScreen() {
        float width = stage.getWidth(), height = stage.getHeight();
        float mapRight = width - SIDEBAR_WIDTH;
        float mapTop = height - HEADER_HEIGHT;
        map.layout(mapRight, TOOLBAR_HEIGHT, mapTop);
        scenery.layout(width, 0, height);
        if (screen == Screen.COLONY) {
            header.setBounds(0, mapTop, width, HEADER_HEIGHT);
            side.setBounds(mapRight, 0, SIDEBAR_WIDTH, mapTop);
            bar.setBounds(0, 0, mapRight, TOOLBAR_HEIGHT);
        } else {
            int menuBottom = displayOptions == null ? 0 : DISPLAY_OPTIONS_HEIGHT;
            menu.setBounds(0, menuBottom, MENU_WIDTH, height - menuBottom);
            if (displayOptions != null)
                displayOptions.setBounds(0, 0, MENU_WIDTH, DISPLAY_OPTIONS_HEIGHT);
        }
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
        dirty = false;
        Table panel = menuPanel(Screen.HOME, "Colony\nStories");
        try {
            saves = listColonies.execute(directory);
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
                        Colonies.Founded colony = createColony.execute(new Colonies.Founding(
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
            saves = listColonies.execute(directory);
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
            enter(openColony.execute(entry.file()), entry.file(), false);
        } catch (SaveException | IllegalArgumentException error) {
            say(error.getMessage());
        }
    }

    private void enter(WorldState colony, Path file, boolean fresh) {
        world = colony;
        saveFile = file;
        dirty = fresh;
        new Playback.StartSession().execute(playback);
        tool = Tool.INSPECT;
        stockFilter = Stockpile.WOOD;
        planting = FoodPlot.Kind.VEGETABLE;
        personId = buildingId = 0;
        selected = hover = null;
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
        view = world.snapshot();
        calendar = view.calendar();
        if (screen == Screen.COLONY) updatePreview();
    }

    private void hud() {
        begin(Screen.COLONY);
        header = ui.hudPanel(DARK);
        header.pad(11, 20, 11, 16);
        stage.addActor(header);
        header.add(new Image(art.emblem)).size(29, 38).padRight(12);
        Label colonyName = ui.label(view.name(), ui.heading, WHITE);
        colonyName.setEllipsis(true);
        header.add(colonyName).width(214).left().padRight(12);
        Table resources = ui.hudPanel(PANEL);
        resources.pad(3, 12, 4, 11);
        resources.add(new Image(art.logs)).size(28, 22).padRight(10);
        wood = resource(resources, "Madera en pilas");
        resources.add(new Image(art.berries)).size(23, 19).padRight(5);
        food = resource(resources, "Raciones");
        cargo = resource(resources, "En tránsito");
        header.add(resources).left().expandX().height(48);
        clock = ui.label("", ui.small, SOFT);
        header.add(clock).padLeft(12).padRight(16);
        play = ui.button("", true, this::togglePause);
        header.add(play).width(111).height(38).padRight(5);
        header.add(ui.button(playback.speed() + "×", false, this::cycleSpeed))
                .width(58)
                .height(38)
                .padRight(18);
        header.add(ui.button("Menú", false, () -> saveScreen(""))).width(89).height(38);

        side = ui.hudPanel(PANEL);
        stage.addActor(side);
        side.top().pad(22, 20, 16, 20);
        side.defaults().left().growX();
        side.add(ui.label("Habitantes", ui.heading, WHITE)).row();
        for (int i = 0; i < view.colony().colonists().size(); i++) {
            Colonist person = view.colony().colonists().get(i);
            Table row = new Table();
            row.add(new Image(art.settlers[i])).size(26, 35).padRight(11);
            TextButton pick =
                    ui.button(
                            person.name() + "  ·  " + person.role().label,
                            person.id() == personId,
                            () -> inspectPerson(person.id()));
            pick.getLabel().setAlignment(Align.left);
            row.add(pick).growX().height(36);
            side.add(row).padTop(9).row();
        }
        rule(side);
        inspector(side);
        side.add().expandY().row();
        message(side);
        side.add(commandButton(Tool.CLEAR)).height(42).padTop(10).row();

        bar = ui.hudPanel(DARK);
        stage.addActor(bar);
        bar.pad(12);
        for (Tool item : Tool.values()) {
            if (item != Tool.CLEAR)
                bar.add(commandButton(item)).height(44).padRight(6);
        }
        bar.add().expandX();
        bar.add(
                        ui.command(
                                "Grilla",
                                CommandIcon.GRID,
                                null,
                                grid,
                                () -> {
                                    grid = !grid;
                                    hud();
                                }))
                .width(92)
                .height(44);
        layoutScreen();
        updateHud();
    }

    private Button commandButton(Tool item) {
        return ui.command(item.label, item.icon, Input.Keys.toString(item.key),
                item == tool, () -> setTool(item));
    }

    private Label resource(Table resources, String caption) {
        Table metric = new Table();
        metric.add(ui.label(caption, ui.small, SOFT)).left().row();
        Label value = ui.label("", ui.button, WHITE);
        metric.add(value).left();
        resources.add(metric).width(95).left();
        return value;
    }

    private void inspector(Table side) {
        String title;
        if (tool == Tool.BUILD) title = "Construir";
        else if (tool == Tool.CHOP) title = "Tala de árboles";
        else if (tool == Tool.HARVEST) title = "Recolectar bayas";
        else if (tool == Tool.PLANT) title = "Plantar";
        else if (tool == Tool.STOCK) title = "Acopio exterior";
        else if (tool == Tool.CLEAR) title = tool.label;
        else if (personId != 0) title = currentPerson().name();
        else if (buildingId != 0) title = currentBuilding().type().label;
        else title = "Inspector";
        side.add(ui.label(title, ui.heading, WHITE)).padBottom(8).row();
        details = paragraph("");
        if (personId != 0) {
            // Keep role controls stationary when the colonist starts a different activity.
            details.setAlignment(Align.topLeft);
            side.add(details).height(126).row();
        } else {
            side.add(details).row();
        }
        if (tool == Tool.BUILD) {
            for (BuildingType type : BuildingType.values()) {
                side.add(
                                ui.button(
                                        type.label + "  ·  " + type.wood + " madera",
                                        blueprint == type,
                                        () -> {
                                            blueprint = type;
                                            updatePreview();
                                            hud();
                                        }))
                        .height(36)
                        .padTop(7)
                        .row();
            }
            side.add(ui.button("Girar plano   [R]", false, this::rotate))
                    .height(36)
                    .padTop(7)
                    .row();
        } else if (tool == Tool.STOCK) {
            Table filters = new Table();
            for (Stockpile filter : Stockpile.values()) {
                filters.add(ui.button(filter.label, filter == stockFilter, () -> {
                    stockFilter = filter;
                    hud();
                })).uniformX().growX().height(34).padRight(4);
            }
            side.add(filters).padTop(9).row();
        } else if (tool == Tool.PLANT) {
            for (FoodPlot.Kind kind : List.of(FoodPlot.Kind.VEGETABLE, FoodPlot.Kind.ORCHARD)) {
                side.add(ui.button(kind.label, planting == kind, () -> {
                    planting = kind;
                    hud();
                })).height(36).padTop(7).row();
            }
            side.add(ui.button("Construir gallinero", false, () -> {
                blueprint = BuildingType.COOP;
                setTool(Tool.BUILD);
            })).height(36).padTop(7).row();
        } else if (personId != 0) {
            side.add(ui.label("Oficio asignado", ui.small, SOFT)).padTop(13).padBottom(3).row();
            for (Role role : Role.values()) {
                side.add(
                                ui.button(
                                        role.label,
                                        role == currentPerson().role(),
                                        () -> {
                                            if (new Colonists.AssignRole(personId, role).execute(world)) changed();
                                            hud();
                                        }))
                        .height(34)
                        .padTop(5)
                        .row();
            }
        } else if (buildingId != 0 && !currentBuilding().complete()) {
            side.add(
                            ui.button(
                                    "Cancelar plano",
                                    false,
                                    () -> {
                                        if (new Blueprints.Cancel(buildingId).execute(world)) {
                                            buildingId = 0;
                                            changed();
                                            feedback =
                                                    "Plano cancelado. La madera entregada quedó en"
                                                        + " el terreno.";
                                            hud();
                                        } else {
                                            say("No hay espacio para devolver la madera.");
                                        }
                                    }))
                    .height(36)
                    .padTop(12)
                    .row();
        } else if (tool == Tool.INSPECT && selected != null && buildingId == 0
                && view.colony().foodPlots().containsKey(selected)) {
            side.add(ui.button("Retirar cultivo", false, () -> {
                if (new Designations.RemovePlanting(selected).execute(world)) {
                    changed();
                    say("Cultivo retirado.");
                    hud();
                }
            })).height(36).padTop(12).row();
        }
    }

    private void updateHud() {
        WorldCalendar.Day day = calendar.day();
        String weather = day.rainMm() > 0 ? "Lluvia " + day.rainMm() + " mm"
                : day.low() < 0 ? "Helada" : "Seco";
        clock.setText(colonyDate.format(day.date()) + "  ·  " + calendar.time() + "  ·  " + day.season().label
                + "\n" + (calendar.isDaylight() ? "Día" : "Noche") + "  ·  " + calendar.temperature() + " °C  ·  "
                + weather);
        play.setText(playback.paused() ? "Reanudar" : "Pausar");
        var piles = view.colony().piles().values();
        int ground = piles.stream().filter(pile -> pile.resource() == Resource.WOOD)
                .mapToInt(ItemStack::units).sum();
        int rations = piles.stream().filter(pile -> pile.resource() == Resource.FOOD)
                .mapToInt(ItemStack::units).sum();
        int carried = view.colony().colonists().stream().mapToInt(Colonist::cargo).sum();
        wood.setText(ground);
        food.setText(rations);
        cargo.setText(carried);
        details.setText(inspectorText());
        if (notice != null)
            notice.setText(
                    tool == Tool.BUILD && placement != null && !placement.valid()
                            ? placement.reason()
                            : feedback);
    }

    private String inspectorText() {
        if (tool == Tool.BUILD)
            return switch (blueprint) {
                        case CABIN -> "Refugio con dos plazas.";
                        case DEPOT -> "Las casillas interiores guardan madera y comida.";
                        case COOP -> "Aloja dos gallinas. Dejá pasto libre cerca de la entrada para el forrajeo.";
                    }
                    + "\nMadera necesaria: "
                    + blueprint.wood
                    + ".\nEl borde amarillo señala la entrada.";
        if (tool == Tool.CHOP)
            return "Hacé clic en un árbol o arrastrá para marcar varios. Cada árbol talado deja "
                    + TREE_WOOD
                    + " de madera.";
        if (tool == Tool.HARVEST)
            return "Hacé clic en un arbusto o arrastrá para marcar varios. "
                    + "Las bayas cosechadas quedan en una pila de comida.";
        if (tool == Tool.PLANT)
            return "Hacé clic o arrastrá sobre suelo fértil libre. " + (planting == FoodPlot.Kind.VEGETABLE
                    ? "La lechuga vuelve a sembrarse después de cada cosecha."
                    : "El manzano injertado florece en primavera y da fruta en otoño.")
                    + "\nLos colonos recogen lo que madura.";
        if (tool == Tool.STOCK)
            return "Elegí qué guardar y pintá las casillas. Cada una admite una pila de hasta "
                    + STACK_LIMIT + " unidades.";
        if (tool == Tool.CLEAR)
            return "Hacé clic o arrastrá para quitar marcas de tala, recolección y acopio. "
                    + "Las pilas quedan en su lugar.";
        if (personId != 0) {
            Colonist p = currentPerson();
            return world.colony().activity(p)
                    + "\nHambre: " + p.hunger() * 100 / MAX_HUNGER + " %"
                    + "   Salud: " + p.health() + " %"
                    + (p.cargo() == 0 ? "\nSin carga" : "\nCarga: " + p.cargo() + " / "
                            + CARRY_LIMIT + " de " + p.cargoType().label);
        }
        if (buildingId != 0) {
            Building b = currentBuilding();
            if (!b.complete())
                return "Plano de madera\nEntregado: "
                        + b.delivered()
                        + " / "
                        + b.cost()
                        + "\nConstrucción: "
                        + b.progress()
                        + " / "
                        + b.workNeeded();
            var inside = b.layout().inside();
            String use;
            if (b.type() == BuildingType.COOP) {
                Cell nest = inside.getFirst();
                FoodPlot plot = view.colony().foodPlots().get(nest);
                use = FoodPlot.HENS_PER_COOP + " gallinas  ·  " + plot.units() + " huevos en el nido"
                        + "\n" + (world.colony().coopHasPasture(nest)
                                ? plot.status(calendar.day().season()) : "Sin pasto accesible o refugio en mal estado")
                        + "\nRaciones por retirar: " + view.colony().unitsAt(nest, Resource.FOOD);
            } else if (b.type() == BuildingType.CABIN) {
                long occupants =
                        view.colony().colonists().stream()
                                .filter(p -> inside.contains(p.position()))
                                .count();
                use = "Plazas ocupadas: " + occupants + " / 2";
            } else {
                int stored =
                        inside.stream()
                                .mapToInt(c -> view.colony().unitsAt(c, Resource.WOOD))
                                .sum();
                int rations = inside.stream().mapToInt(c -> view.colony().unitsAt(c, Resource.FOOD)).sum();
                use = "Madera: " + stored + "   Raciones: " + rations;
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
                            : "");
        }
        if (selected != null) {
            var colony = view.colony();
            var plot = colony.foodPlots().get(selected);
            if (plot != null) {
                return plot.kind().label + "\n" + plot.status(calendar.day().season())
                        + "\nHumedad del suelo: " + plot.moisturePercent() + " %"
                        + "\nPor cosechar: " + plot.units()
                        + "\nRaciones por retirar: " + colony.unitsAt(selected, Resource.FOOD);
            }
            var tree = colony.trees().get(selected);
            if (tree != null)
                return "Árbol"
                        + (tree.marked() ? " marcado" : "")
                        + "\nTala: "
                        + tree.progress()
                        + " / "
                        + CHOP_TICKS;
            var bush = colony.bushes().get(selected);
            if (bush != null) return "Arbusto" + (bush.marked() ? " marcado" : "")
                    + "\nRaciones por recolectar: " + bush.units();
            String terrain =
                    switch (view.map().terrainAt(selected.x(), selected.y())) {
                        case WATER -> "Agua";
                        case SOIL -> "Tierra";
                        case GRASS -> "Pasto";
                        case SAND -> "Arena";
                        case STONE -> "Piedra";
                    };
            Stockpile filter = colony.stockpiles().get(selected);
            ItemStack pile = colony.piles().get(selected);
            return terrain
                    + "  ·  "
                    + selected.x()
                    + ", "
                    + selected.y()
                    + (filter == null ? "" : "\nAcopio: " + filter.label)
                    + (pile == null ? "" : "\nPila: " + pile.units() + " de " + pile.resource().label);
        }
        return "Seleccioná un colono, un edificio o una casilla.\n\n"
                   + "Flechas o WASD para mover la cámara. Rueda del ratón para acercar.";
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
        selected = null;
        feedback = "";
        hud();
    }

    private void setTool(Tool next) {
        tool = next;
        personId = buildingId = 0;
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
        new Playback.TogglePause().execute(playback);
        updateHud();
    }

    private void cycleSpeed() {
        new Playback.CycleSpeed().execute(playback);
        hud();
    }

    private void rotate() {
        rotation = (rotation + 1) % 4;
        updatePreview();
        updateHud();
    }

    private void updatePreview() {
        placement =
                tool == Tool.BUILD && hover != null
                        ? new Blueprints.Preview(blueprint, hover, rotation).execute(world)
                        : null;
    }

    private void say(String text) {
        feedback = text;
        if (notice != null) notice.setText(text);
    }

    private void saveScreen(String text) {
        new Playback.Pause().execute(playback);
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
            saveColony.execute(new Colonies.SaveRequest(saveFile, view));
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
        new Playback.Pause().execute(playback);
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
                Inspection.Selection selection = new Inspection.InspectCell(to, personId, view.colony()).execute(world);
                if (selection.personId() != 0) {
                    inspectPerson(selection.personId());
                    return;
                }
                personId = 0;
                selected = selection.cell();
                buildingId = selection.buildingId();
                feedback = "";
            }
            case BUILD -> {
                try {
                    buildingId = new Blueprints.Place(blueprint, to, rotation).execute(world);
                } catch (IllegalArgumentException rejection) {
                    say(rejection.getMessage());
                    return;
                }
                selected = to;
                tool = Tool.INSPECT;
                changed();
                feedback = "Plano colocado.";
            }
            case CHOP, HARVEST, STOCK, CLEAR, PLANT -> {
                var area = new Designations.Area(from, to, view.map());
                Designations.Effects effects = switch (tool) {
                    case CHOP -> new Designations.MarkTrees(area).execute(world);
                    case HARVEST -> new Designations.MarkBushes(area).execute(world);
                    case STOCK -> new Designations.AddStockpiles(area, stockFilter).execute(world);
                    case CLEAR -> new Designations.Clear(area).execute(world);
                    case PLANT -> new Designations.Plant(area, planting).execute(world);
                    default -> throw new IllegalStateException("La herramienta no marca áreas.");
                };
                if (effects.changed()) changed();
                feedback = switch (tool) {
                    case CHOP -> "Árboles marcados: " + effects.trees();
                    case HARVEST -> "Arbustos marcados: " + effects.bushes();
                    case STOCK -> "Casillas de acopio actualizadas: " + effects.stockpiles();
                    case PLANT -> effects.plantings() > 0 ? "Casillas plantadas: " + effects.plantings() : "Hace falta suelo fértil libre.";
                    case CLEAR -> "Marcas de tala quitadas: " + effects.trees()
                            + "\nMarcas de recolección quitadas: " + effects.bushes()
                            + "\nCasillas de acopio quitadas: " + effects.stockpiles();
                    default -> throw new IllegalStateException("La herramienta no marca áreas.");
                };
            }
        }
        hud();
    }

    private Vector2 pointer(int x, int y) {
        return stage.screenToStageCoordinates(new Vector2(x, y));
    }

    private boolean onMap(Vector2 p) {
        return map.contains(p.x, p.y);
    }

    private void updateHover() {
        Vector2 p = pointer(Gdx.input.getX(), Gdx.input.getY());
        Cell cell = onMap(p) ? map.cell(p.x, p.y) : null;
        if (!java.util.Objects.equals(cell, hover)) {
            hover = cell;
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
            else lastPan = p;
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
            Cell start = dragStart;
            dragStart = null;
            Vector2 p = pointer(x, y);
            if (screen != Screen.COLONY
                    || start == null
                    || !onMap(p)
                    || button != Input.Buttons.LEFT) return false;
            mapAction(start, map.cell(p.x, p.y));
            return true;
        }

        @Override
        public boolean scrolled(float dx, float dy) {
            if (screen != Screen.COLONY || !onMap(pointer(Gdx.input.getX(), Gdx.input.getY())))
                return false;
            map.tile = Math.clamp(Math.round(map.tile - dy * 4), 18, 64);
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
        float distance = dt * 420 / map.tile;
        if (key(Input.Keys.A, Input.Keys.LEFT)) map.pan(-distance, 0);
        if (key(Input.Keys.D, Input.Keys.RIGHT)) map.pan(distance, 0);
        if (key(Input.Keys.W, Input.Keys.UP)) map.pan(0, distance);
        if (key(Input.Keys.S, Input.Keys.DOWN)) map.pan(0, -distance);
        updateHover();
        int ticks = new Playback.AdvanceFrame(world, dt).execute(playback);
        if (ticks > 0) {
            boolean wasPlan = buildingId != 0 && !currentBuilding().complete();
            changed();
            if (wasPlan && currentBuilding().complete()) hud();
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
            map.draw(batch, view, grid, personId, selected);
            if (hover != null && tool == Tool.BUILD && placement != null)
                map.preview(batch, blueprint.layout(hover, rotation), placement);
            else if (hover != null && tool.selectsArea())
                map.selection(batch, dragStart == null ? hover : dragStart, hover,
                        view.map(), tool == Tool.CLEAR);
        } else if (world != null) {
            scenery.draw(batch, view, false, 0, null);
        } else {
            scenery.draw(batch, illustration, false, 0, null);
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
        art.dispose();
    }
}
