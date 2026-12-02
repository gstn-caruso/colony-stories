package com.colonystories.desktop;

import static com.colonystories.desktop.MapPainter.*;
import static com.colonystories.desktop.Theme.*;
import static com.colonystories.simulation.ColonySnapshot.*;

import com.badlogic.gdx.*;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.FitViewport;
import com.colonystories.persistence.*;
import com.colonystories.simulation.*;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot.*;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

final class ColonyGame extends ApplicationAdapter {
    private enum Screen {
        HOME,
        NEW,
        RECOVER,
        COLONY,
        SAVE,
        LEAVE
    }

    private enum Tool {
        INSPECT,
        CHOP,
        STOCK,
        BUILD
    }

    private final H2SaveRepository repository = new H2SaveRepository();
    private final Path directory;
    private final DateTimeFormatter date =
            DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm").withZone(ZoneId.systemDefault());
    private Stage stage;
    private Theme ui;
    private PixelArt art;
    private MapPainter map, scenery;
    private Screen screen;
    private WorldState world;
    private WorldSnapshot view, illustration;
    private Path saveFile;
    private boolean dirty, paused, grid, closingApp;
    private int speed = 1, rotation;
    private float accumulator;
    private Tool tool = Tool.INSPECT;
    private BuildingType blueprint = BuildingType.CABIN;
    private long personId, buildingId;
    private Cell selected, hover, dragStart;
    private Label clock, wood, details, notice;
    private TextButton play;
    private String feedback = "";
    private Colony.Placement placement;
    private List<H2SaveRepository.SavedColony> saves = List.of();

    ColonyGame(Path directory) {
        this.directory = directory;
    }

    @Override
    public void create() {
        stage = new Stage(new FitViewport(1200, 720));
        art = new PixelArt();
        ui = new Theme(art);
        map = new MapPainter(art, ui.small);
        scenery = new MapPainter(art, ui.small);
        scenery.centerX = 34;
        scenery.centerY = 32;
        scenery.tile = 37;
        illustration = illustration();
        Gdx.input.setInputProcessor(new InputMultiplexer(stage, new Controls()));
        home();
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
                        Map.of(new Cell(40, 29), 7, new Cell(41, 29), 4),
                        java.util.Set.of(),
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
    }

    private void add(Table table, float x, float y, float w, float h) {
        table.setBounds(x, y, w, h);
        stage.addActor(table);
    }

    private Label paragraph(String text) {
        Label label = ui.label(text, ui.body, WHITE);
        label.setWrap(true);
        return label;
    }

    private void rule(Table table) {
        table.add(ui.panel("56705a")).height(1).growX().padTop(14).padBottom(14).row();
    }

    private void menuButton(Table table, String text, boolean primary, Runnable action) {
        table.add(ui.button(text, primary, action)).growX().height(43).padBottom(7).row();
    }

    private Table menuPanel(Screen next, String title) {
        begin(next);
        Table panel = ui.panel(DARK);
        panel.pad(38);
        panel.defaults().left().growX();
        add(panel, 0, 0, 430, 720);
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

    private void home() {
        world = null;
        view = null;
        dirty = false;
        Table panel = menuPanel(Screen.HOME, "Colony\nStories");
        try {
            saves = repository.colonies(directory);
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
                        WorldState colony =
                                WorldState.newColony(
                                        name.getText().strip(),
                                        Long.parseLong(seed.getText().strip()));
                        enter(colony, directory.resolve(UUID.randomUUID() + ".mv.db"), true);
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
            saves = repository.colonies(directory);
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

    private void load(H2SaveRepository.SavedColony entry) {
        try {
            var snapshot = repository.load(entry.file());
            if (snapshot.colony() == null)
                throw new SaveException("Esta partida es un escenario técnico.");
            enter(WorldState.restore(snapshot), entry.file(), false);
        } catch (SaveException | IllegalArgumentException error) {
            say(error.getMessage());
        }
    }

    private void enter(WorldState colony, Path file, boolean fresh) {
        world = colony;
        saveFile = file;
        dirty = fresh;
        paused = true;
        speed = 1;
        accumulator = 0;
        tool = Tool.INSPECT;
        personId = buildingId = 0;
        selected = hover = null;
        rotation = 0;
        grid = false;
        map.reset();
        feedback =
                fresh
                        ? "Marcá árboles, colocá un plano y pulsá Reanudar. Los colonos se reparten las tareas."
                        : "Partida recuperada en pausa.";
        refreshView();
        hud();
    }

    private void refreshView() {
        view = world.snapshot();
        if (screen == Screen.COLONY) updatePreview();
    }

    private void hud() {
        begin(Screen.COLONY);
        Table header = ui.panel(DARK);
        header.pad(11, 20, 11, 16);
        add(header, 0, MAP_TOP, 1200, 720 - MAP_TOP);
        header.add(new Image(art.emblem)).size(29, 38).padRight(12);
        Label colonyName = ui.label(view.name(), ui.heading, WHITE);
        colonyName.setEllipsis(true);
        header.add(colonyName).width(290).left();
        clock = ui.label("", ui.small, SOFT);
        header.add(clock).expandX().left().padLeft(12);
        play = ui.button("", true, this::togglePause);
        header.add(play).width(111).height(38).padRight(5);
        header.add(ui.button(speed + "×", false, this::cycleSpeed))
                .width(58)
                .height(38)
                .padRight(18);
        header.add(ui.button("Menú", false, () -> saveScreen(""))).width(89).height(38);

        Table side = ui.panel(PANEL);
        add(side, MAP_RIGHT, 0, 1200 - MAP_RIGHT, MAP_TOP);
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
        wood = ui.label("", ui.small, SOFT);
        side.add(wood).padTop(13).row();
        rule(side);
        inspector(side);
        side.add().expandY().row();
        message(side);

        Table bar = ui.panel(DARK);
        add(bar, 0, 0, MAP_RIGHT, MAP_BOTTOM);
        bar.pad(12);
        for (Tool item : Tool.values()) {
            String label =
                    switch (item) {
                        case INSPECT -> "Inspeccionar";
                        case CHOP -> "Marcar tala";
                        case STOCK -> "Dibujar acopio";
                        case BUILD -> "Construir";
                    };
            bar.add(ui.button(label, item == tool, () -> setTool(item)))
                    .growX()
                    .height(40)
                    .padRight(6);
        }
        bar.add(
                        ui.button(
                                "Grilla",
                                grid,
                                () -> {
                                    grid = !grid;
                                    hud();
                                }))
                .width(68)
                .height(40);
        updateHud();
    }

    private void inspector(Table side) {
        String title;
        if (tool == Tool.BUILD) title = "Construir";
        else if (tool == Tool.CHOP) title = "Tala de árboles";
        else if (tool == Tool.STOCK) title = "Acopio exterior";
        else if (personId != 0) title = currentPerson().name();
        else if (buildingId != 0) title = currentBuilding().type().label;
        else title = "Inspector";
        side.add(ui.label(title, ui.heading, WHITE)).padBottom(8).row();
        details = paragraph("");
        if (personId != 0) {
            // Keep role controls stationary when the colonist starts a different activity.
            details.setAlignment(Align.topLeft);
            side.add(details).height(92).row();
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
        } else if (personId != 0) {
            side.add(ui.label("Oficio asignado", ui.small, SOFT)).padTop(13).padBottom(3).row();
            for (Role role : Role.values()) {
                side.add(
                                ui.button(
                                        role.label,
                                        role == currentPerson().role(),
                                        () -> {
                                            if (world.colony().assign(personId, role)) changed();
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
                                        if (world.colony().cancel(buildingId)) {
                                            buildingId = 0;
                                            changed();
                                            feedback =
                                                    "Plano cancelado. La madera entregada quedó en"
                                                        + " el terreno.";
                                            hud();
                                        }
                                    }))
                    .height(36)
                    .padTop(12)
                    .row();
        }
    }

    private void updateHud() {
        clock.setText((paused ? "En pausa" : "En marcha") + "   ·   Tick " + view.tick());
        play.setText(paused ? "Reanudar" : "Pausar");
        int ground = view.colony().piles().values().stream().mapToInt(Integer::intValue).sum();
        int cargo = view.colony().colonists().stream().mapToInt(Colonist::cargo).sum();
        wood.setText("Madera en pilas  " + ground + "     En camino  " + cargo);
        details.setText(inspectorText());
        if (notice != null)
            notice.setText(
                    tool == Tool.BUILD && placement != null && !placement.valid()
                            ? placement.reason()
                            : feedback);
    }

    private String inspectorText() {
        if (tool == Tool.BUILD)
            return (blueprint == BuildingType.CABIN
                            ? "Refugio con dos plazas."
                            : "Las casillas interiores guardan madera.")
                    + "\nMadera necesaria: "
                    + blueprint.wood
                    + ".\nEl borde amarillo señala la entrada.";
        if (tool == Tool.CHOP)
            return "Hacé clic en un árbol o arrastrá para marcar varios. Cada árbol talado deja "
                    + TREE_WOOD
                    + " de madera.";
        if (tool == Tool.STOCK)
            return "Arrastrá sobre terreno libre. Cada casilla admite "
                    + STACK_LIMIT
                    + " de madera.";
        if (personId != 0) {
            Colonist p = currentPerson();
            return world.colony().activity(p)
                    + "\nCarga: "
                    + p.cargo()
                    + " / "
                    + CARRY_LIMIT
                    + " de madera";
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
            if (b.type() == BuildingType.CABIN) {
                long occupants =
                        view.colony().colonists().stream()
                                .filter(p -> inside.contains(p.position()))
                                .count();
                use = "Plazas ocupadas: " + occupants + " / 2";
            } else {
                int stored =
                        inside.stream()
                                .mapToInt(c -> view.colony().piles().getOrDefault(c, 0))
                                .sum();
                use = "Madera en depósito: " + stored + " / " + inside.size() * STACK_LIMIT;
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
            var tree = colony.trees().get(selected);
            if (tree != null)
                return "Árbol"
                        + (tree.marked() ? " marcado" : "")
                        + "\nTala: "
                        + tree.progress()
                        + " / "
                        + CHOP_TICKS;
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
                    + (colony.stockpiles().contains(selected) ? "\nZona de acopio" : "")
                    + "\nMadera: "
                    + colony.piles().getOrDefault(selected, 0);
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
        paused = !paused;
        accumulator = 0;
        updateHud();
    }

    private void cycleSpeed() {
        speed = speed == 4 ? 1 : speed * 2;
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
                        ? world.colony().preview(blueprint, hover, rotation)
                        : null;
    }

    private void say(String text) {
        feedback = text;
        if (notice != null) notice.setText(text);
    }

    private void saveScreen(String text) {
        paused = true;
        accumulator = 0;
        feedback = text;
        Table panel = menuPanel(Screen.SAVE, "Colonia en pausa");
        panel.add(paragraph(view.name() + "  ·  Tick " + view.tick())).padTop(12).row();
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
            repository.save(saveFile, view);
            dirty = false;
            return true;
        } catch (SaveException error) {
            say(error.getMessage());
            return false;
        }
    }

    private void leave(boolean quit) {
        if (!dirty) {
            finishExit(quit);
            return;
        }
        paused = true;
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
        if (!view.map().contains(to.x(), to.y())) return;
        Colony colony = world.colony();
        switch (tool) {
            case INSPECT -> {
                for (Colonist p : view.colony().colonists()) {
                    if (p.position().equals(to) && p.id() != personId) {
                        inspectPerson(p.id());
                        return;
                    }
                }
                personId = 0;
                selected = to;
                Building b = colony.buildingAt(to);
                buildingId = b == null ? 0 : b.id();
                feedback = "";
            }
            case BUILD -> {
                var check = colony.preview(blueprint, to, rotation);
                if (!check.valid()) {
                    say(check.reason());
                    return;
                }
                buildingId = colony.place(blueprint, to, rotation);
                selected = to;
                tool = Tool.INSPECT;
                changed();
                feedback = "Plano colocado.";
            }
            case CHOP, STOCK -> {
                int count = 0;
                for (int y = Math.max(0, Math.min(from.y(), to.y()));
                        y <= Math.max(from.y(), to.y()) && y < 64;
                        y++) {
                    for (int x = Math.max(0, Math.min(from.x(), to.x()));
                            x <= Math.max(from.x(), to.x()) && x < 64;
                            x++) {
                        Cell cell = new Cell(x, y);
                        boolean applied =
                                tool == Tool.CHOP
                                        ? colony.markTree(cell, true)
                                        : colony.addStockpile(cell);
                        if (applied) count++;
                    }
                }
                if (count > 0) changed();
                feedback =
                        tool == Tool.CHOP
                                ? "Árboles marcados: " + count
                                : "Casillas de acopio agregadas: " + count;
            }
        }
        hud();
    }

    private Vector2 pointer(int x, int y) {
        return stage.screenToStageCoordinates(new Vector2(x, y));
    }

    private boolean onMap(Vector2 p) {
        return p.x >= 0 && p.x < MAP_RIGHT && p.y >= MAP_BOTTOM && p.y < MAP_TOP;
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
            switch (key) {
                case Input.Keys.SPACE -> togglePause();
                case Input.Keys.R -> {
                    if (tool == Tool.BUILD) rotate();
                }
                case Input.Keys.NUM_1 -> setTool(Tool.INSPECT);
                case Input.Keys.NUM_2 -> setTool(Tool.CHOP);
                case Input.Keys.NUM_3 -> setTool(Tool.STOCK);
                case Input.Keys.NUM_4 -> setTool(Tool.BUILD);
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
        if (!paused) {
            accumulator += dt * 5 * speed;
            int ticks = (int) accumulator;
            if (ticks > 0) {
                boolean wasPlan = buildingId != 0 && !currentBuilding().complete();
                world.advanceTicks(ticks);
                accumulator -= ticks;
                changed();
                if (wasPlan && currentBuilding().complete()) hud();
            }
        }
        updateHud();
    }

    @Override
    public void render() {
        float dt = Math.min(.15f, Gdx.graphics.getDeltaTime());
        if (screen == Screen.COLONY) playFrame(dt);
        Gdx.gl.glClearColor(.13f, .19f, .16f, 1);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        stage.getViewport().apply();
        Batch batch = stage.getBatch();
        batch.setProjectionMatrix(stage.getCamera().combined);
        batch.begin();
        if (screen == Screen.COLONY) {
            map.draw(batch, view, false, grid, personId, selected);
            if (hover != null && tool == Tool.BUILD && placement != null)
                map.preview(batch, blueprint.layout(hover, rotation), placement);
            else if (hover != null && (tool == Tool.STOCK || tool == Tool.CHOP))
                map.selection(batch, dragStart == null ? hover : dragStart, hover);
        } else if (world != null) {
            scenery.draw(batch, view, true, false, 0, null);
        } else {
            scenery.draw(batch, illustration, true, false, 0, null);
        }
        batch.setColor(Color.WHITE);
        batch.end();
        stage.act(dt);
        stage.draw();
    }

    @Override
    public void resize(int width, int height) {
        stage.getViewport().update(width, height, true);
    }

    @Override
    public void dispose() {
        stage.dispose();
        ui.dispose();
        art.dispose();
    }
}
