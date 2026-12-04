package com.colonystories.simulation;

import com.colonystories.economy.internal.Economy;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Rock;
import com.colonystories.economy.internal.Stockpile;
import static com.colonystories.economy.internal.Economy.*;

import static com.colonystories.simulation.ColonySnapshot.*;

import com.colonystories.simulation.BuildingType.Layout;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.MindState.Decision;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToLongFunction;
import java.util.function.Predicate;

/** Player designations and the physical work cycle. Only the simulation thread writes here. */
public final class Colony {
    private static final int MAX_EMERGENCY_TRAVEL = 20;
    private final WorldMap map;
    private final int width, height;
    private final long seed;
    private final IntToLongFunction reserveIds;
    private final Economy economy;
    private final TreeMap<Long, Building> buildings = new TreeMap<>();
    private final TreeMap<Long, Colonist> people = new TreeMap<>();
    private final Map<Role, Integer> professionSlots = new EnumMap<>(Role.class);
    private final Map<Long, Layout> layouts = new HashMap<>();
    private final Map<Cell, Long> buildingIds = new HashMap<>();
    private final Map<Cell, Long> floorIds = new HashMap<>();
    private final Map<Long, DoorState> doors = new TreeMap<>();
    private final Map<Long, Integer> dismantling = new TreeMap<>();
    private final List<PendingReturn> pendingReturns = new ArrayList<>();
    private final Set<Long> doorsUsedThisTick = new HashSet<>();
    private final Set<Cell> blocked = new HashSet<>();
    private final Map<Cell, Routes> routes = new HashMap<>();
    private final Map<Long, Navigator> navigators = new TreeMap<>();
    private Rooms rooms;

    Colony(WorldMap map, int width, int height, long seed, ColonySnapshot state, IntToLongFunction reserveIds) {
        this.map = map;
        this.width = width;
        this.height = height;
        this.seed = seed;
        this.reserveIds = reserveIds;
        economy = new Economy(state, width, height, people.values(), buildings.values(),
                this::buildingAt, site -> layouts.get(site.id()).inside(), this::isDismantling);
        for (Building site : state.buildings()) {
            addBuilding(site);
            if (site.complete()) blocked.addAll(layouts.get(site.id()).blocked());
        }
        for (Colonist person : state.colonists()) {
            people.put(person.id(), person);
            navigators.put(person.id(), new Navigator(state.navigation().get(person.id())));
        }
        professionSlots.putAll(state.professionSlots());
        doors.putAll(state.doors());
        dismantling.putAll(state.dismantling());
        pendingReturns.addAll(state.pendingReturns());
    }

    public ColonySnapshot snapshot() {
        Economy.View resources = economy.view();
        Map<Long, NavigationSnapshot> navigation = new TreeMap<>();
        navigators.forEach((id, navigator) -> {
            NavigationSnapshot state = navigator.snapshot();
            if (state != null) navigation.put(id, state);
        });
        return new ColonySnapshot(resources.trees(), resources.bushes(), resources.piles(),
                resources.stockpiles(), List.copyOf(buildings.values()), List.copyOf(people.values()),
                resources.foodPlots(), professionSlots, resources.rocks(), doors, dismantling, pendingReturns, navigation);
    }

    private Colonist updateJob(Colonist previous, Colonist next) {
        if (!previous.job().equals(next.job())) navigators.get(previous.id()).clear();
        MindState mind = next.mind();
        if (mind.duty().postponed().action() != Action.IDLE
                && (!mind.duty().matches(next.job()) && !mind.duty().matches(next.pausedJob()))) {
            mind = mind.abandonWork();
        }
        if (previous.job().action() == Action.REST && next.job().action() != Action.REST
                && mind.duty().resting()) {
            mind = mind.leaveRest(false);
        }
        if (hasEmergencyHarvest(previous) && !hasEmergencyHarvest(next) && mind.ration() == previous.mind().ration()) {
            mind = mind.note(Decision.RATION, "Se canceló la recolección de emergencia.");
        }
        if (hasChosenWork(previous) && !hasChosenWork(next) && mind.work() == previous.mind().work()) {
            mind = mind.note(Decision.WORK, "Dejó el trabajo sin terminar.");
        }
        if (mind.dynamics().substitutionTarget() != null && !mind.isSubstitute(next.job())
                && !mind.isSubstitute(next.pausedJob())) {
            mind = mind.abandonSubstitution();
        }
        return next.withMind(mind);
    }

    private static boolean hasChosenWork(Colonist person) {
        return person.job().reason().chosenWork() || person.pausedJob().reason().chosenWork();
    }

    public boolean assign(long id, Role role) {
        Colonist person = people.get(id);
        if (!professionSlots.isEmpty() || person == null || person.role() == role) return false;
        people.put(id, updateJob(person, person.changeRole(role)));
        return true;
    }

    public boolean setProfessionSlots(Role role, int slots) {
        if (role == null || role == Role.FREE || slots < 0) throw new IllegalArgumentException("Cupo de oficio inválido");
        if (professionSlots.isEmpty()) {
            // Start from the existing assignments when a player edits the first quota in an older save.
            if (slots == occupiedSlots(role)) return false;
            for (Colonist person : people.values()) {
                if (person.role() != Role.FREE) professionSlots.merge(person.role(), 1, Integer::sum);
            }
        } else if (slots == professionSlots.getOrDefault(role, 0)) {
            return false;
        }
        if (slots == 0) professionSlots.remove(role);
        else professionSlots.put(role, slots);

        people.values().stream().filter(person -> person.role() == role)
                .sorted(Comparator.comparingLong((Colonist person) -> professionFit(person, role)).reversed())
                .skip(slots).toList()
                .forEach(person -> people.put(person.id(), person.takeProfession(Role.FREE)));
        fillProfessionVacancies();
        return true;
    }

    private long occupiedSlots(Role role) {
        return people.values().stream().filter(person -> person.role() == role).count();
    }

    private long professionFit(Colonist person, Role role) {
        ProfessionInterest interest = person.professionInterests(seed).get(role);
        return interest.ordinal() + (long) person.levelIn(role);
    }

    private record ProfessionCandidate(Colonist person, Role role, long fit, int distance) {
        boolean comesBefore(ProfessionCandidate other) {
            return other == null || fit > other.fit || (fit == other.fit && distance < other.distance);
        }
    }

    private record WorkChoice(Job job, Role profession, int interest, int duty, int hunger, int substitution,
            int experience, int distance) {
        private static final Comparator<WorkChoice> ORDER = Comparator.comparingInt(WorkChoice::score).reversed()
                .thenComparing(Comparator.comparingInt(WorkChoice::experience).reversed())
                .thenComparingInt(WorkChoice::distance);

        int score() {
            return interest + duty + hunger + substitution;
        }

        String label() {
            String action = job.action() == Action.HARVEST ? " · Comida" : "";
            return profession.label + action + " (" + job.nextGoal().x() + ", " + job.nextGoal().y() + ")";
        }
    }

    private void fillProfessionVacancies() {
        while (true) {
            ProfessionCandidate best = null;
            for (var entry : professionSlots.entrySet()) {
                Role role = entry.getKey();
                if (occupiedSlots(role) >= entry.getValue()) continue;
                for (Colonist person : people.values()) {
                    if (person.role() != Role.FREE) continue;
                    Routes access = routesFrom(person.position());
                    Job work = availableWork(person, role, access);
                    int distance = work == null ? Integer.MAX_VALUE : access.distance(work.nextGoal());
                    var candidate = new ProfessionCandidate(person, role, professionFit(person, role), distance);
                    if (candidate.comesBefore(best)) best = candidate;
                }
            }
            if (best == null) return;
            people.put(best.person().id(), best.person().takeProfession(best.role()));
        }
    }

    public boolean markTree(Cell cell, boolean marked) {
        if (!economy.markTree(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.CHOP
                && job.buildingId() == 0 && cell.equals(job.source()));
        return true;
    }

    public boolean markBush(Cell cell, boolean marked) {
        if (!economy.markBush(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.HARVEST
                && job.reason() != JobReason.EMERGENCY_HARVEST && job.buildingId() == 0 && cell.equals(job.destination()));
        return true;
    }

    public boolean markRock(Cell cell, boolean marked) {
        if (!economy.markRock(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.QUARRY
                && job.buildingId() == 0 && cell.equals(job.source()));
        return true;
    }

    public String rockBlockage(Cell cell) {
        if (!economy.hasRock(cell)) return "";
        if (economy.storageSpace(cell, Resource.STONE, 0) < Rock.YIELD)
            return "Falta espacio para dejar la piedra";
        if (!anyoneCanReach(cell.neighbors())) return "No hay acceso a la roca";
        return "";
    }

    public boolean plant(Cell cell, FoodPlot.Kind kind) {
        if (!economy.plant(cell, kind, c -> fertile(c) && walkable(c)
                && buildingAt(c) == null && floorAt(c) == null)) return false;
        cancelJobs(job -> isStorageTransferTo(job, cell));
        return true;
    }

    public boolean removePlanting(Cell cell) {
        if (!economy.removePlanting(cell)) return false;
        cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination()));
        return true;
    }

    private boolean fertile(Cell cell) {
        if (!map.contains(cell.x(), cell.y())) return false;
        Terrain terrain = map.terrainAt(cell.x(), cell.y());
        return terrain == Terrain.SOIL || terrain == Terrain.GRASS;
    }

    public boolean addStockpile(Cell cell) {
        return addStockpile(cell, Stockpile.WOOD);
    }

    public boolean addStockpile(Cell cell, Stockpile filter) {
        if (!economy.addStockpile(cell, filter, c -> walkable(c) && buildingAt(c) == null)) return false;
        cancelJobs(job -> isStorageTransferTo(job, cell) && !filter.accepts(job.resource()));
        return true;
    }

    public boolean removeStockpile(Cell cell) {
        if (!economy.removeStockpile(cell)) return false;
        cancelJobs(job -> isStorageTransferTo(job, cell));
        return true;
    }

    private void cancelJobs(Predicate<Job> matches) {
        people.replaceAll(
                (id, person) -> {
                    if (matches.test(person.job())) return updateJob(person, person.assign(Job.IDLE));
                    if (matches.test(person.pausedJob())) return updateJob(person, person.clearPausedJob());
                    return person;
                });
    }

    public Building buildingAt(Cell cell) {
        Long id = buildingIds.get(cell);
        return id == null ? null : buildings.get(id);
    }

    public Building floorAt(Cell cell) {
        Long id = floorIds.get(cell);
        return id == null ? null : buildings.get(id);
    }

    private Map<Cell, Long> occupancy(BuildingType type) {
        return type.isFloor() ? floorIds : buildingIds;
    }

    private void addBuilding(Building site) {
        Layout layout = site.layout();
        buildings.put(site.id(), site);
        layouts.put(site.id(), layout);
        for (Cell cell : layout.footprint()) occupancy(site.type()).put(cell, site.id());
    }

    public record Placement(Cell problem, String reason) {
        public boolean valid() {
            return problem == null;
        }
    }

    public Placement preview(BuildingType type, Cell origin, int rotation) {
        Layout proposal = type.layout(origin, rotation);
        Placement ground = previewGround(type, proposal.footprint());
        if (!ground.valid()) return ground;
        if (type.isFloor()) return previewFloor(origin);
        List<Cell> entries = entrances(proposal);
        Cell approach = proposal.approach();
        List<Cell> doorSides = type == BuildingType.DOOR ? doorSides(origin, rotation) : List.of();
        return previewAccess(proposal.footprint(), proposal.blocked(), entries,
                approach == null ? origin : approach, approach, doorSides);
    }

    public Placement previewRoom(RoomPlan room, Cell door) {
        if (!map.contains(room.min().x(), room.min().y())) return new Placement(room.min(), "Fuera del mapa");
        if (!map.contains(room.max().x(), room.max().y())) return new Placement(room.max(), "Fuera del mapa");
        if (room.max().x() - room.min().x() < 2 || room.max().y() - room.min().y() < 2)
            return new Placement(room.min(), "Dibujá al menos 3 × 3 casillas");
        List<Cell> perimeter = room.perimeter();
        Placement ground = previewGround(BuildingType.WALL, perimeter);
        if (!ground.valid() || door == null) return ground;
        int rotation = room.doorRotation(door);
        if (rotation < 0) return new Placement(door, "Elegí un lado del cuarto entre las esquinas");
        List<Cell> walls = perimeter.stream().filter(cell -> !cell.equals(door)).toList();
        return previewAccess(perimeter, walls, List.of(door), door, null, doorSides(door, rotation));
    }

    private static List<Cell> doorSides(Cell door, int rotation) {
        int dx = rotation % 2, dy = 1 - dx;
        return List.of(door.plus(dx, dy), door.plus(-dx, -dy));
    }

    public record Trace(List<Cell> cells, int cost, Placement placement) {
        public Trace {
            cells = List.copyOf(cells);
        }
    }

    public enum TraceShape {
        LINE, AREA, FILL;

        public static TraceShape defaultFor(BuildingType type) {
            return type.isFloor() ? AREA : LINE;
        }
    }

    public Trace previewTrace(BuildingType type, Cell from, Cell to) {
        return previewTrace(type, from, to, TraceShape.defaultFor(type));
    }

    public Trace previewTrace(BuildingType type, Cell from, Cell to, TraceShape shape) {
        if (!type.isFloor() && (type != BuildingType.WALL || shape != TraceShape.LINE))
            throw new IllegalArgumentException("Trazado inválido");
        if (!contains(from)) return new Trace(List.of(), 0, new Placement(from, "Fuera del mapa"));
        if (!contains(to)) return new Trace(List.of(), 0, new Placement(to, "Fuera del mapa"));
        if (shape == TraceShape.FILL && !openForFloorFill(to)) {
            String reason = previewGround(type, List.of(to)).reason();
            if (reason.isEmpty()) reason = "Elegí suelo libre para rellenar";
            return new Trace(List.of(), 0, new Placement(to, reason));
        }
        List<Cell> cells = switch (shape) {
            case LINE -> lineCells(type, from, to);
            case AREA -> areaCells(from, to);
            case FILL -> fillCells(to);
        };
        Placement placement = new Placement(null, "");
        if (!cells.isEmpty()) placement = type.isFloor() ? previewFloorTrace(cells) : previewWallTrace(cells);
        return new Trace(cells, cells.size() * type.materialUnits, placement);
    }

    private List<Cell> lineCells(BuildingType type, Cell from, Cell to) {
        int horizontal = Math.abs(to.x() - from.x());
        int vertical = Math.abs(to.y() - from.y());
        Cell end = horizontal >= vertical ? new Cell(to.x(), from.y()) : new Cell(from.x(), to.y());
        int dx = Integer.compare(end.x(), from.x()), dy = Integer.compare(end.y(), from.y());
        Building anchor = type.isFloor() ? floorAt(from) : buildingAt(from);
        boolean reuseAnchor = anchor != null && anchor.type() == type && !isDismantling(anchor);
        List<Cell> cells = new ArrayList<>();
        if (!reuseAnchor) cells.add(from);
        Cell cell = from;
        while (!cell.equals(end)) {
            cell = cell.plus(dx, dy);
            cells.add(cell);
        }
        return cells;
    }

    private static List<Cell> areaCells(Cell from, Cell to) {
        List<Cell> cells = new ArrayList<>();
        RoomPlan area = new RoomPlan(from, to);
        for (int y = area.min().y(); y <= area.max().y(); y++) {
            for (int x = area.min().x(); x <= area.max().x(); x++) cells.add(new Cell(x, y));
        }
        return cells;
    }

    private List<Cell> fillCells(Cell start) {
        List<Cell> cells = new ArrayList<>();
        Set<Cell> visited = new HashSet<>();
        ArrayDeque<Cell> pending = new ArrayDeque<>();
        visited.add(start);
        pending.add(start);
        while (!pending.isEmpty()) {
            Cell cell = pending.removeFirst();
            cells.add(cell);
            for (Cell neighbor : cell.neighbors()) {
                if (visited.add(neighbor) && openForFloorFill(neighbor)) pending.addLast(neighbor);
            }
        }
        return cells;
    }

    private boolean openForFloorFill(Cell cell) {
        if (!contains(cell) || !map.terrainAt(cell.x(), cell.y()).walkable() || floorAt(cell) != null) return false;
        Building structure = buildingAt(cell);
        if (structure == null) return true;
        Layout layout = layouts.get(structure.id());
        return !layout.walls().contains(cell) && !cell.equals(layout.door());
    }

    private Placement previewFloorTrace(List<Cell> cells) {
        for (Cell cell : cells) {
            Placement ground = previewGround(BuildingType.WOOD_FLOOR, List.of(cell));
            if (!ground.valid()) return ground;
            Placement access = previewFloor(cell);
            if (!access.valid()) return access;
        }
        return new Placement(null, "");
    }

    private Placement previewFloor(Cell cell) {
        Building structure = buildingAt(cell);
        if (economy.hasPlot(cell) && structure == null) return new Placement(cell, "Hay un cultivo");
        if (!anyoneCanReach(BuildingType.WOOD_FLOOR.layout(cell, 0).workStands()))
            return new Placement(cell, "No hay acceso al piso");
        return new Placement(null, "");
    }

    private Placement previewWallTrace(List<Cell> cells) {
        Placement ground = previewGround(BuildingType.WALL, cells);
        if (!ground.valid()) return ground;
        Placement access = wallAccess(cells);
        if (access.valid()) return access;
        for (int length = 1; length <= cells.size(); length++) {
            Placement prefix = wallAccess(cells.subList(0, length));
            if (!prefix.valid()) return new Placement(cells.get(length - 1), prefix.reason());
        }
        return access;
    }

    private Placement wallAccess(List<Cell> cells) {
        List<Cell> entries = cells.stream().flatMap(cell -> cell.neighbors().stream()).distinct().toList();
        return previewAccess(cells, cells, entries, cells.getFirst(), null, List.of());
    }

    private boolean contains(Cell cell) {
        return map.contains(cell.x(), cell.y());
    }

    private Placement previewGround(BuildingType type, List<Cell> footprint) {
        for (Cell cell : footprint) {
            if (!map.contains(cell.x(), cell.y())) return new Placement(cell, "Fuera del mapa");
            if (!map.terrainAt(cell.x(), cell.y()).walkable())
                return new Placement(cell, "Hay agua");
            Building onLayer = type.isFloor() ? floorAt(cell) : buildingAt(cell);
            Building otherLayer = type.isFloor() ? buildingAt(cell) : floorAt(cell);
            if (onLayer != null || hasActiveWork(otherLayer)) return new Placement(cell, "Hay otra obra o edificio");
        }
        return new Placement(null, "");
    }

    private static List<Cell> entrances(Layout layout) {
        if (layout.approach() != null) return List.of(layout.approach());
        if (layout.door() != null) return List.of(layout.door());
        if (layout.footprint().size() > 1) return bedEntrances(layout);
        return layout.workStands();
    }

    private Placement previewAccess(List<Cell> footprint, List<Cell> newBlocked, List<Cell> entries,
            Cell focus, Cell approach, List<Cell> doorSides) {
        Set<Cell> plannedBlocked = new HashSet<>(newBlocked);
        for (Layout layout : layouts.values()) plannedBlocked.addAll(layout.blocked());
        Set<Cell> clearedGround = new HashSet<>(footprint);
        if (approach != null) clearedGround.add(approach);
        for (Building site : buildings.values()) {
            if (site.complete()) continue;
            Layout layout = layouts.get(site.id());
            clearedGround.addAll(layout.footprint());
            if (layout.approach() != null) clearedGround.add(layout.approach());
        }
        Predicate<Cell> openAfterClearing = cell -> map.contains(cell.x(), cell.y())
                && map.terrainAt(cell.x(), cell.y()).walkable() && !blocked.contains(cell)
                && (clearedGround.contains(cell) || (!economy.hasTree(cell) && !economy.hasRock(cell)));
        Predicate<Cell> open = cell -> openAfterClearing.test(cell) && !plannedBlocked.contains(cell);
        Cell entry = entries.stream().filter(open).findFirst().orElse(null);
        if (entry == null) return new Placement(focus, "Entrada inaccesible");
        Routes future = Routes.unweighted(width, height, entry, open);
        for (Cell side : doorSides) {
            if (future.distance(side) < 0) return new Placement(side, "Dejá paso a ambos lados de la puerta");
        }
        for (Cell wall : newBlocked) {
            if (wall.neighbors().stream().noneMatch(cell -> future.distance(cell) >= 0))
                return new Placement(wall, "Dejá paso junto a cada pieza");
        }
        Routes beforeWalls = null;
        for (Colonist person : people.values()) {
            boolean canReach = future.distance(person.position()) >= 0;
            if (!canReach && plannedBlocked.contains(person.position())) {
                if (isBedFoot(person.position())) {
                    canReach = person.position().neighbors().stream().anyMatch(cell -> future.distance(cell) >= 0);
                } else if (!blocked.contains(person.position())) {
                    if (beforeWalls == null) beforeWalls = Routes.unweighted(width, height, entry, openAfterClearing);
                    canReach = beforeWalls.distance(person.position()) >= 0;
                }
            }
            if (!canReach) return new Placement(focus, "Entrada inaccesible");
        }
        for (Building site : buildings.values()) {
            if (site.complete() && site.type().isFloor()) continue;
            Layout layout = layouts.get(site.id());
            if ((layout.approach() != null && footprint.contains(layout.approach()))
                    || entrances(layout).stream().noneMatch(cell -> future.distance(cell) >= 0))
                return new Placement(layout.footprint().getFirst(), "Bloquea otra entrada");
            if (approach != null && layout.footprint().contains(approach))
                return new Placement(approach, "Entrada ocupada");
        }
        return new Placement(null, "");
    }

    public long place(BuildingType type, Cell origin, int rotation) {
        Placement check = preview(type, origin, rotation);
        if (!check.valid()) throw new IllegalArgumentException(check.reason());
        long id = reserveIds.applyAsLong(1);
        addPlan(id, type, origin, rotation);
        reprioritizeDeliveries(type, layouts.get(id).footprint());
        return id;
    }

    public long placeRoom(RoomPlan room, Cell door) {
        if (door == null) throw new IllegalArgumentException("Elegí dónde va la puerta");
        Placement check = previewRoom(room, door);
        if (!check.valid()) throw new IllegalArgumentException(check.reason());
        List<Cell> perimeter = room.perimeter();
        long id = reserveIds.applyAsLong(perimeter.size());
        for (Cell cell : perimeter) {
            if (!cell.equals(door)) addPlan(id++, BuildingType.WALL, cell, 0);
        }
        addPlan(id, BuildingType.DOOR, door, room.doorRotation(door));
        reprioritizeDeliveries(BuildingType.WALL, perimeter);
        return id;
    }

    public List<Long> placeTrace(BuildingType type, Cell from, Cell to) {
        return placeTrace(type, from, to, TraceShape.defaultFor(type));
    }

    public List<Long> placeTrace(BuildingType type, Cell from, Cell to, TraceShape shape) {
        Trace trace = previewTrace(type, from, to, shape);
        if (!trace.placement().valid()) throw new IllegalArgumentException(trace.placement().reason());
        if (trace.cells().isEmpty()) return List.of();
        long id = reserveIds.applyAsLong(trace.cells().size());
        List<Long> ids = new ArrayList<>(trace.cells().size());
        for (Cell cell : trace.cells()) {
            addPlan(id, type, cell, 0);
            ids.add(id++);
        }
        reprioritizeDeliveries(type, trace.cells());
        return List.copyOf(ids);
    }

    private void addPlan(long id, BuildingType type, Cell origin, int rotation) {
        Building site = new Building(id, type, origin, rotation, false, 0, 0, FULL_CONDITION);
        addBuilding(site);
    }

    private void reprioritizeDeliveries(BuildingType type, List<Cell> footprint) {
        // Cargo stays with its carrier when a new construction takes priority over storage.
        cancelJobs(job -> job.transfers() && job.buildingId() == 0
                && (job.resource() == type.material || (!type.isFloor() && footprint.contains(job.destination()))));
    }

    public boolean cancel(long id) {
        Building site = buildings.get(id);
        if (site == null || site.complete()) return false;
        Layout layout = layouts.get(id);
        removeBuilding(site);
        cancelJobs(job -> job.buildingId() == id);
        if (site.delivered() > 0) {
            Cell anchor = layout.door() == null ? site.origin() : layout.door();
            PendingReturn pending = new PendingReturn(anchor, site.material(), site.delivered());
            if (!tryReturn(pending)) pendingReturns.add(pending);
        }
        return true;
    }

    private void removeBuilding(Building site) {
        long id = site.id();
        Layout layout = layouts.remove(id);
        buildings.remove(id);
        layout.footprint().forEach(occupancy(site.type())::remove);
        doors.remove(id);
        dismantling.remove(id);
        if (site.complete()) {
            blocked.removeAll(layout.blocked());
            if (site.type() == BuildingType.COOP) economy.removeCoop(layout.inside().getFirst());
            if (!layout.walls().isEmpty() || layout.door() != null) rooms = null;
            if (!site.type().isFloor()) navigationChanged();
        }
    }

    private boolean tryReturn(PendingReturn pending) {
        Cell anchor = pending.anchor();
        List<Cell> starts = new ArrayList<>();
        starts.add(anchor);
        starts.addAll(anchor.neighbors());
        Map<Resource, Integer> products = Map.of(pending.material(), pending.units());
        List<Routes> attempted = new ArrayList<>();
        for (Cell start : starts) {
            if (!routePassable(start) || !anyoneCanReach(List.of(start))
                    || attempted.stream().anyMatch(route -> route.distance(start) >= 0)) continue;
            if (start.equals(anchor) && buildingAt(anchor) == null && !hasActiveWork(floorAt(anchor))
                    && economy.isReturnGround(anchor, pending.material())
                    && economy.deliver(anchor, pending.material(), pending.units(), 0)) return true;
            Map<Cell, ItemStack> drops = planReturns(start, List.of(), products);
            if (drops != null) {
                economy.depositReturns(drops);
                return true;
            }
            attempted.add(routesFrom(start));
        }
        return false;
    }

    private Map<Cell, ItemStack> planReturns(Cell start, List<Cell> excluded, Map<Resource, Integer> products) {
        Routes access = routesFrom(start);
        List<Cell> candidates = new ArrayList<>();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = new Cell(x, y);
                Building floor = floorAt(cell);
                if (access.distance(cell) >= 0 && !excluded.contains(cell) && buildingAt(cell) == null
                        && !hasActiveWork(floor)) candidates.add(cell);
            }
        }
        candidates.sort(Comparator.comparingInt(access::distance));
        return economy.planReturns(candidates, products);
    }

    private boolean isDismantling(Building site) {
        return dismantling.containsKey(site.id());
    }

    private boolean hasActiveWork(Building site) {
        return site != null && (!site.complete() || isDismantling(site) || site.delivered() > 0
                || people.values().stream().anyMatch(person -> {
                    Job job = person.job();
                    return job.buildingId() == site.id() && (job.transfers() || job.action() == Action.WORK);
                }));
    }

    private boolean hasOtherLayerWork(Building site) {
        return layouts.get(site.id()).footprint().stream()
                .map(cell -> site.type().isFloor() ? buildingAt(cell) : floorAt(cell)).anyMatch(this::hasActiveWork);
    }

    public boolean designateDismantling(long id) {
        Building site = buildings.get(id);
        if (site == null || !site.complete() || isDismantling(site) || hasOtherLayerWork(site)) return false;
        dismantling.put(id, 0);
        Layout layout = layouts.get(id);
        Cell nest = site.type() == BuildingType.COOP ? layout.inside().getFirst() : null;
        cancelJobs(job -> job.buildingId() == id
                || (job.action() == Action.HARVEST && job.destination().equals(nest))
                || (site.type() == BuildingType.DEPOT && job.transfers() && job.buildingId() == 0
                        && layout.inside().contains(job.destination())));
        return true;
    }

    public boolean cancelDismantling(long id) {
        if (dismantling.remove(id) == null) return false;
        cancelJobs(job -> job.action() == Action.DISMANTLE && job.buildingId() == id);
        return true;
    }

    public boolean setDoorOpen(long id, boolean open) {
        DoorState current = doors.get(id);
        if (current == null) return false;
        Cell door = layouts.get(id).door();
        DoorState next = open ? DoorState.HELD_OPEN : occupied(door) ? DoorState.CLOSING : DoorState.CLOSED;
        if (next == current) return false;
        doors.put(id, next);
        if (next.open() != current.open()) doorPassageChanged(door, next.open(), null);
        return true;
    }

    private boolean occupied(Cell cell) {
        return people.values().stream().anyMatch(person -> person.position().equals(cell));
    }

    private Building doorwayAt(Cell cell) {
        Building site = buildingAt(cell);
        return site != null && doors.containsKey(site.id()) && cell.equals(layouts.get(site.id()).door()) ? site : null;
    }

    private Colonist move(Colonist person, Navigator navigator) {
        Cell next = navigator.nextStep();
        Building doorway = doorwayAt(next);
        if (doorway != null) doorsUsedThisTick.add(doorway.id());
        if (doorway != null && doors.get(doorway.id()) == DoorState.CLOSED) {
            doors.put(doorway.id(), DoorState.AUTO_OPEN);
            // Opening the first door on the chosen path can only improve that path for its opener.
            doorPassageChanged(next, true, navigator);
            return person;
        }
        Cell arrived = navigator.walk(map.terrainAt(next.x(), next.y()).movementTicks());
        return arrived == null ? person : person.move(arrived);
    }

    public boolean siteNeedsClearing(long id) {
        Building site = buildings.get(id);
        if (site == null || site.complete()) return false;
        Layout layout = layouts.get(id);
        if (layout.approach() != null && (economy.hasTree(layout.approach()) || economy.hasRock(layout.approach()))) return true;
        for (Cell cell : layout.footprint()) {
            if (economy.hasTree(cell) || economy.hasRock(cell) || economy.hasBush(cell)
                    || (!site.type().isFloor() && (economy.hasPlot(cell) || economy.hasPile(cell))))
                return true;
        }
        return false;
    }

    public String siteBlockage(long id) {
        Building site = buildings.get(id);
        if (site == null) return "";
        Layout layout = layouts.get(id);
        if (isDismantling(site)) {
            List<Cell> stands = dismantlingStands(layout);
            if (!anyoneCanReach(stands)) return "No hay acceso para desmontar";
            if (dismantling.get(id) < site.type().dismantleWork()) return "";
            if (layout.footprint().stream().anyMatch(this::occupied)) return "Espera que los ocupantes salgan";
            if (!hasSalvageSpace(site, stands)) return "Falta espacio accesible para dejar los materiales";
            return "";
        }
        if (site.complete() && !site.needsRepair()) return "";
        if (!anyoneCanReach(layout.workStands())) return "No hay acceso a la obra";
        if (siteNeedsClearing(id)) {
            List<Cell> cells = new ArrayList<>(layout.footprint());
            if (layout.approach() != null) cells.add(layout.approach());
            for (Cell cell : cells) {
                if (!economy.hasRock(cell)) continue;
                String blockage = rockBlockage(cell);
                if (!blockage.isEmpty()) return blockage;
            }
            if (cells.stream().anyMatch(economy::hasRock)) return "Hay que extraer la piedra";
            if (cells.stream().anyMatch(economy::hasTree)) return "Hay que talar los árboles de la obra";
            if (cells.stream().anyMatch(economy::hasPile)) return "Hay que retirar las pilas de la obra";
            return "Hay que despejar la vegetación de la obra";
        }
        if (!site.complete() && site.progress() + 1 == site.workNeeded()
                && people.values().stream().anyMatch(person -> mustVacate(layout, person.position())))
            return "Espera que los ocupantes salgan";
        if (hasOtherLayerWork(site)) return "Hay otra obra activa en la misma casilla";
        if (site.delivered() < site.cost()) {
            int reserved = site.cost() - site.delivered()
                    - people.values().stream().filter(person -> person.job().buildingId() == site.id())
                            .mapToInt(person -> person.job().units()).sum();
            return reserved > 0 ? "Falta " + site.material().label : "Espera la entrega de " + site.material().label;
        }
        return "";
    }

    public boolean walkable(Cell cell) {
        return movementTicks(cell, false) >= 0;
    }

    private boolean routePassable(Cell cell) {
        return movementTicks(cell, true) >= 0;
    }

    private int movementTicks(Cell cell, boolean canOpenDoors) {
        if (!contains(cell) || blocked.contains(cell) || economy.hasTree(cell) || economy.hasRock(cell)) return -1;
        int terrainTicks = map.terrainAt(cell.x(), cell.y()).movementTicks();
        if (terrainTicks < 0) return -1;
        Building doorway = doorwayAt(cell);
        if (doorway == null || doors.get(doorway.id()).open()) return terrainTicks;
        return canOpenDoors ? terrainTicks + 1 : -1;
    }

    void navigationChanged() {
        routes.clear();
        navigators.values().forEach(Navigator::invalidate);
    }

    private void doorPassageChanged(Cell door, boolean opened, Navigator opener) {
        routes.clear();
        for (Navigator navigator : navigators.values()) {
            if (navigator != opener) navigator.doorChanged(door, opened);
        }
    }

    private Routes routesFrom(Cell cell) {
        if (routes.size() >= 24) routes.clear();
        return routes.computeIfAbsent(
                cell, start -> {
                    boolean leavingBed = isBedFoot(start);
                    return new Routes(width, height, start, candidate -> leavingBed && candidate.equals(start)
                            ? 1 : movementTicks(candidate, true));
                });
    }

    private boolean anyoneCanReach(List<Cell> cells) {
        return people.values().stream().anyMatch(person ->
                cells.stream().anyMatch(cell -> routesFrom(person.position()).distance(cell) >= 0));
    }

    private boolean isBedFoot(Cell cell) {
        Building site = buildingAt(cell);
        return site != null && site.complete() && site.type() == BuildingType.BED
                && layouts.get(site.id()).footprint().getFirst().equals(cell);
    }

    public int roomSize(Cell cell) {
        if (rooms == null) {
            rooms = new Rooms(width, height, buildings.values().stream().filter(Building::complete)
                    .map(site -> layouts.get(site.id())).toList());
        }
        return rooms.sizeAt(cell);
    }

    public boolean assignBedOwner(long bedId, long ownerId) {
        Building bed = buildings.get(bedId);
        if (bed == null || bed.type() != BuildingType.BED || !bed.complete() || isDismantling(bed)
                || bed.ownerId() == ownerId) return false;
        if (ownerId != 0 && !people.containsKey(ownerId)) throw new IllegalArgumentException("Colono desconocido");
        buildings.put(bedId, bed.withOwner(ownerId));
        if (ownerId != 0) {
            people.replaceAll((id, person) -> person.job().action() == Action.REST && person.job().buildingId() == bedId
                    && id != ownerId ? updateJob(person, resumePausedJob(person)) : person);
        }
        return true;
    }

    void finishDay(WorldCalendar.Day day) {
        economy.finishDay(day, this::fertile, this::coopHasPasture,
                cell -> cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination())));
    }

    public boolean coopHasPasture(Cell nest) {
        Building coop = buildingAt(nest);
        if (coop == null || coop.type() != BuildingType.COOP || !coop.complete() || isDismantling(coop)
                || coop.condition() == 0) {
            return false;
        }
        Cell entry = layouts.get(coop.id()).approach();
        if (!routePassable(entry)) return false;
        Set<Cell> nearby = new HashSet<>();
        nearby.add(entry);
        for (Cell neighbor : entry.neighbors()) {
            if (!routePassable(neighbor)) continue;
            nearby.add(neighbor);
            for (Cell cell : neighbor.neighbors()) {
                if (routePassable(cell)) nearby.add(cell);
            }
        }
        int grass = 0;
        for (Cell cell : nearby) {
            if (map.terrainAt(cell.x(), cell.y()) == Terrain.GRASS && buildingAt(cell) == null
                    && !economy.hasPlot(cell) && !economy.hasStockpile(cell) && ++grass == 2) return true;
        }
        return false;
    }

    void tick(long tick) {
        doorsUsedThisTick.clear();
        pendingReturns.removeIf(this::tryReturn);
        wearOccupiedBuildings();
        people.replaceAll((id, person) -> observeFood(person.updateNeeds(tick, seed), tick));
        for (Colonist person : people.values()) seekFood(person, tick);
        people.replaceAll((id, person) -> updateJob(person, stepAside(seekRest(person, tick))));
        for (Role role : Role.PROFESSIONS) claimWork(role, tick);
        claimWork(Role.FREE, tick);
        people.replaceAll((id, person) -> updateJob(person, execute(person, tick)));
        doors.replaceAll((id, state) -> {
            if ((state != DoorState.AUTO_OPEN && state != DoorState.CLOSING)
                    || doorsUsedThisTick.contains(id) || occupied(layouts.get(id).door())) return state;
            doorPassageChanged(layouts.get(id).door(), false, null);
            return DoorState.CLOSED;
        });
    }

    private Colonist observeFood(Colonist person, long tick) {
        Cell position = person.position();
        int radius = MindState.PERCEPTION_RADIUS;
        var visible = new ArrayList<Cell>();
        for (int dy = -radius; dy <= radius; dy++) {
            int rowRadius = radius - Math.abs(dy);
            for (int dx = -rowRadius; dx <= rowRadius; dx++) {
                Cell cell = position.plus(dx, dy);
                if (economy.hasHarvestableFood(cell)) visible.add(cell);
            }
        }
        visible.sort(Comparator.comparingInt(position::distanceTo).thenComparing(Comparator.naturalOrder()));
        List<Cell> closest = visible.subList(0, Math.min(visible.size(), MindState.FOOD_MEMORY_LIMIT));
        return person.withMind(person.mind().observeFood(closest, position, tick));
    }

    private void claimWork(Role role, long tick) {
        for (Colonist person : people.values()) {
            Action current = person.job().action();
            if (person.role() != role || (current != Action.IDLE && current != Action.SHELTER)) continue;
            Colonist next = chooseWork(person, tick);
            if (next != person) people.put(person.id(), updateJob(person, next));
        }
    }

    private void seekFood(Colonist person, long tick) {
        if (!needsMeal(person)) return;
        Routes access = routesFrom(person.position());
        Cell meal = economy.meal(person, access::distance);
        if (meal == null) return;
        if (hasEmergencyHarvest(person)) {
            Colonist next = person.job().reason() == JobReason.EMERGENCY_HARVEST
                    ? person.assign(Job.IDLE) : person.clearPausedJob();
            person = updateJob(person, next.withMind(next.mind().note(Decision.RATION,
                    "Interrumpió la recolección porque encontró una ración disponible.")));
            people.put(person.id(), person);
        }
        Colonist other = rationRival(person, meal, access);
        if (other == null) {
            reserveMeal(person, meal);
            return;
        }

        // The existing order opens the first dispute. Give the next turn to the other colonist.
        if (lastResolvedDispute(person) > lastResolvedDispute(other)) {
            Colonist first = person;
            person = other;
            other = first;
        }
        FoodAlternative alternative = foodAlternative(person);
        var evaluation = RationDecision.evaluate(tick, seed, person, other, meal, alternative.cell(),
                alternative.travelTicks(), alternative.unavailable());
        RationDecision decision = evaluation.decision();
        MindState mind = person.mind().withTrace(Decision.RATION, evaluation.trace());
        if (evaluation.repression()) mind = mind.withRepressedWish(tick);
        if (decision.status() == RationDecision.Status.KEPT) mind = mind.reserveOwnRation(tick);
        Colonist next = person.withScarcity(person.scarcity().withDecision(decision)).withMind(mind);
        if (evaluation.harvest()) {
            next = next.assign(new Job(Action.HARVEST, 0, null, alternative.cell(), 0)
                    .withReason(JobReason.EMERGENCY_HARVEST));
        }
        next = updateJob(person, next);
        people.put(person.id(), next);
        reserveMeal(decision.status() == RationDecision.Status.PENDING ? other : next, meal);
    }

    private record FoodAlternative(Cell cell, int travelTicks, String unavailable) {
        FoodAlternative(String unavailable) {
            this(null, -1, unavailable);
        }
    }

    private FoodAlternative foodAlternative(Colonist person) {
        if (person.hunger() >= RationDecision.KEEP_HUNGER) return new FoodAlternative("Hambre demasiado alta");
        if (person.cargo() > 0) return new FoodAlternative("Necesita dejar la carga");
        if (person.job().action().interruptsWork() || person.job().action() == Action.MOVE) {
            return new FoodAlternative("No puede cambiar la tarea actual");
        }
        Routes access = routesFrom(person.position());
        Cell closest = null;
        int travelTicks = Integer.MAX_VALUE;
        for (var observation : person.mind().food()) {
            Cell cell = observation.cell();
            int distance = access.distance(cell);
            if (distance < 0 || distance > MAX_EMERGENCY_TRAVEL || person.hunger() + distance >= RationDecision.KEEP_HUNGER
                    || !canHarvestInEmergency(person, cell)) continue;
            if (distance < travelTicks || (distance == travelTicks && cell.compareTo(closest) < 0)) {
                closest = cell;
                travelTicks = distance;
            }
        }
        if (closest == null) return new FoodAlternative(person.mind().food().isEmpty() ? "Sin una fuente conocida"
                : "Fuentes conocidas agotadas, reservadas, sin espacio o fuera de alcance (hasta 20 ticks)");
        return new FoodAlternative(closest, travelTicks, "");
    }

    private boolean canHarvestInEmergency(Colonist person, Cell cell) {
        return !dismantlingAt(cell) && economy.canHarvest(person, cell, false, true);
    }

    private static boolean hasEmergencyHarvest(Colonist person) {
        return person.job().reason() == JobReason.EMERGENCY_HARVEST
                || person.pausedJob().reason() == JobReason.EMERGENCY_HARVEST;
    }

    private static long lastResolvedDispute(Colonist person) {
        RationDecision decision = person.scarcity().lastDecision();
        if (decision == null) return 0;
        return switch (decision.status()) {
            case KEPT, SHARED -> decision.tick();
            case PENDING, CANCELLED -> 0;
        };
    }

    private Colonist rationRival(Colonist person, Cell meal, Routes access) {
        if (hasFoodPickup(person) || hasPendingShare(person)) return null;
        for (Colonist other : people.tailMap(person.id(), false).values()) {
            if (needsMeal(other) && !hasFoodPickup(other) && !hasPendingShare(other) && !hasEmergencyHarvest(other)
                    && economy.isOnlyFreeRation(meal, access::distance)
                    && economy.isOnlyFreeRation(meal, routesFrom(other.position())::distance)) return other;
        }
        return null;
    }

    private static boolean hasPendingShare(Colonist person) {
        RationDecision decision = person.scarcity().lastDecision();
        return decision != null && decision.status() == RationDecision.Status.PENDING;
    }

    private static boolean needsMeal(Colonist person) {
        return person.hunger() >= HUNGER_CRITICAL && person.job().action() != Action.EAT;
    }

    private static boolean hasFoodPickup(Colonist person) {
        return person.job().action() == Action.PICK_UP && person.job().resource() == Resource.FOOD;
    }

    private void reserveMeal(Colonist person, Cell meal) {
        people.put(person.id(), updateJob(person,
                person.pauseFor(new Job(Action.EAT, 0, null, meal, 1, Resource.FOOD))));
    }

    private Colonist seekRest(Colonist person, long tick) {
        if (person.inBed() && canRestAt(person, buildings.get(person.job().buildingId()))) {
            if (!person.mind().duty().resting()) {
                Job paused = person.pausedJob();
                boolean leftWork = person.mind().duty().matches(paused) && canReserveAgain(person, paused)
                        && reachable(paused, routesFrom(person.position()));
                person = person.withMind(person.mind().beginRest(leftWork, tick));
            }
            return person.withFatigue(Math.max(0, person.fatigue() - REST_RECOVERY));
        }
        person = person.withFatigue(Math.min(MAX_FATIGUE, person.fatigue() + 1));
        if (person.fatigue() < FATIGUE_REST_THRESHOLD || person.job().action().interruptsWork()) return person;
        Job rest = restJob(person);
        boolean emergency = person.job().reason() == JobReason.EMERGENCY_HARVEST;
        Job current = person.job();
        boolean dutyWork = current.reason() == JobReason.OWN_PROFESSION && canReserveAgain(person, current)
                && reachable(current, routesFrom(person.position()));
        int duty = person.effectiveDuty(seed, tick);
        int threshold = emergency ? MAX_FATIGUE : FATIGUE_REST_THRESHOLD + (dutyWork ? 5 * duty : 0);
        boolean canRest = rest != null && person.fatigue() >= threshold;
        String choices = emergency ? "Recolección de emergencia · límite " + MAX_FATIGUE
                : "Umbral " + threshold + " = " + FATIGUE_REST_THRESHOLD
                        + (dutyWork ? " + 5 × " + duty + " por la exigencia del ideal del oficio" : "");
        if (rest == null) choices += "\nDescansar · sin cama libre y accesible";
        else choices += "\nDescansar en " + rest.destination().x() + ", " + rest.destination().y();
        String outcome = canRest ? "Reservó una plaza para descansar."
                : rest == null ? "Siguió despierto." : "Postergó el descanso para seguir trabajando.";
        MindState mind = person.mind().withTrace(Decision.REST,
                new MindState.Trace(tick, "Cansancio " + person.fatigue(), "",
                        "Ello · exigencia de aliviar la tensión\nSuperyó · ideal del oficio " + person.duty(seed)
                                + " + culpa inconsciente " + person.mind().dutyGuilt(tick),
                        choices, outcome));
        if (rest != null && dutyWork) mind = mind.postpone(current);
        person = person.withMind(mind);
        return canRest ? person.pauseFor(rest) : person;
    }

    private Job restJob(Colonist person) {
        Routes access = routesFrom(person.position());
        Job best = null;
        int nearest = Integer.MAX_VALUE;
        boolean preferred = false;
        for (Building site : buildings.values()) {
            if (!canRestAt(person, site)) continue;
            Layout layout = layouts.get(site.id());
            boolean owned = site.ownerId() == person.id();
            if (!owned && preferred) continue;
            Cell bed = site.type() == BuildingType.BED ? layout.footprint().getFirst()
                    : availableStand(person, access, layout.inside().stream()
                            .filter(cell -> !dismantlingAt(cell)).toList());
            if (bed == null || economy.reservedStand(person, bed)) continue;
            int distance = access.distance(bed);
            if (distance < 0 && site.type() == BuildingType.BED) {
                Cell entrance = restEntrance(access, layout);
                if (entrance != null) distance = access.distance(entrance) + map.terrainAt(bed.x(), bed.y()).movementTicks();
            }
            if (distance >= 0 && ((owned && !preferred) || distance < nearest)) {
                best = new Job(Action.REST, site.id(), null, bed, 0);
                nearest = distance;
                preferred = owned;
            }
        }
        return best;
    }

    private boolean canRestAt(Colonist person, Building site) {
        if (site == null || !site.complete() || isDismantling(site)) return false;
        if (site.type() == BuildingType.CABIN) return true;
        if (site.type() != BuildingType.BED || (site.ownerId() != 0 && site.ownerId() != person.id())) return false;
        Cell foot = layouts.get(site.id()).footprint().getFirst();
        return map.terrainAt(foot.x(), foot.y()).walkable() && !dismantlingAt(foot) && roomSize(foot) > 0;
    }

    private static List<Cell> bedEntrances(Layout layout) {
        return layout.footprint().getFirst().neighbors().stream()
                .filter(cell -> !layout.footprint().contains(cell)).toList();
    }

    private static Cell restEntrance(Routes access, Layout layout) {
        return bedEntrances(layout).stream().filter(cell -> access.distance(cell) >= 0)
                .min(Comparator.comparingInt(access::distance)).orElse(null);
    }

    private Colonist stepAside(Colonist person) {
        if (dismantlingAt(person.position()) && person.job().action() != Action.MOVE
                && person.job().action() != Action.EAT) {
            Building site = buildingAt(person.position());
            if (site == null || !isDismantling(site)) site = floorAt(person.position());
            Layout layout = layouts.get(site.id());
            Cell exit = availableStand(person, routesFrom(person.position()), dismantlingStands(layout));
            if (exit != null) return person.assign(new Job(Action.MOVE, 0, null, exit, 0));
        }
        if (person.job().action().interruptsWork() || person.job().action() == Action.MOVE) return person;
        Building site = buildingAt(person.position());
        if (site == null || site.complete() || site.progress() + 1 < site.workNeeded()
                || siteNeedsClearing(site.id())) return person;
        Layout layout = layouts.get(site.id());
        if (!mustVacate(layout, person.position())) return person;
        Cell exit = constructionExit(person, layout, routesFrom(person.position()));
        return exit == null ? person : person.assign(new Job(Action.MOVE, 0, null, exit, 0));
    }

    private void wearOccupiedBuildings() {
        for (Building site : buildings.values()) {
            if (!site.complete() || site.condition() == 0 || site.type().isFloor()) continue;
            int uses = 0;
            for (Colonist person : people.values()) {
                if (layouts.get(site.id()).footprint().contains(person.position())) uses++;
            }
            if (uses > 0) buildings.put(site.id(), site.wear(uses));
        }
    }

    private Colonist chooseWork(Colonist person, long tick) {
        Routes access = routesFrom(person.position());
        Role own = person.role();
        Map<Role, ProfessionInterest> interests = person.professionInterests(seed);
        int boldness = person.boldness(seed);
        int requiredGap = boldness <= 1 ? 3 : boldness == 2 ? 2 : 1;
        boolean hungry = person.hunger() >= HUNGER_CRITICAL / 2;
        boolean repressed = person.mind().dynamics().isRepressed(tick);
        Cell meal = hungry || repressed ? economy.meal(person, access::distance) : null;
        boolean lacksMeal = hungry && meal == null;
        boolean returns = repressed && (meal == null || economy.isOnlyFreeRation(meal, access::distance));
        int duty = Math.min(2, person.effectiveDuty(seed, tick));
        var candidates = new ArrayList<WorkChoice>();
        int ownScore = -1;
        for (Role profession : Role.PROFESSIONS) {
            Job job = availableWork(person, profession, access);
            int dutyBonus = profession == own ? duty : 0;
            WorkChoice choice = workChoice(person, access, interests, profession, job, lacksMeal, returns, dutyBonus);
            if (choice != null) {
                candidates.add(choice);
                if (profession == own) ownScore = choice.score();
            }
            if ((lacksMeal || returns) && person.cargo() == 0 && (profession == Role.GATHER || profession == Role.FARM)) {
                Job harvest = economy.harvestJob(person, access::distance, cell -> harvestProfession(cell) == profession);
                if (harvest != null && !harvest.equals(job)) {
                    WorkChoice food = workChoice(person, access, interests, profession, harvest, lacksMeal, returns,
                            dutyBonus);
                    candidates.add(food);
                    if (profession == own) ownScore = Math.max(ownScore, food.score());
                }
            }
        }

        int minimumToDeviate = ownScore < 0 ? 0 : ownScore + requiredGap;
        WorkChoice best = null;
        var scores = new ArrayList<String>();
        for (WorkChoice candidate : candidates) {
            boolean eligible = candidate.profession() == own || candidate.score() >= minimumToDeviate;
            scores.add(candidate.label() + " · " + candidate.score() + " = interés " + candidate.interest()
                    + " + ideal del oficio " + candidate.duty() + " + presión por comer " + candidate.hunger()
                    + (candidate.substitution() > 0 ? " + retorno de lo reprimido " + candidate.substitution() : "")
                    + " · " + candidate.experience() + " XP · ruta " + candidate.distance()
                    + (eligible ? "" : " · no supera el umbral para cambiar de oficio"));
            if (!eligible) continue;
            if (best == null || WorkChoice.ORDER.compare(candidate, best) < 0) best = candidate;
        }
        if (best == null) {
            Job idle = idleJob(person);
            return idle.equals(person.job()) ? person : person.assign(idle);
        }
        JobReason reason;
        if (own == Role.FREE) reason = JobReason.AVAILABLE_WORK;
        else if (best.profession() == own) reason = JobReason.OWN_PROFESSION;
        else reason = ownScore < 0 ? JobReason.HELPING : JobReason.PREFERRED_WORK;
        String unconscious = (lacksMeal ? "Ello · exigencia de satisfacción alimentaria\n" : "")
                + "Superyó · ideal del oficio " + person.duty(seed)
                + " + culpa inconsciente " + person.mind().dutyGuilt(tick) + " · bonificación máxima 2";
        if (returns) unconscious += "\nRetorno de lo reprimido · el deseo de guardar comida para sí favorece "
                + "recolectar para la colonia ante la escasez";
        MindState.Trace decision = new MindState.Trace(tick, "Hambre " + person.hunger()
                + (lacksMeal ? " · buscó una ración y no encontró" : ""), "",
                unconscious,
                String.join("\n", scores) + "\nOsadía " + boldness + " · umbral para otro oficio " + minimumToDeviate
                        + "\nDesempate · experiencia, distancia, orden de oficio",
                "Eligió " + best.label() + ".");
        MindState mind = person.mind().withTrace(Decision.WORK, decision);
        if (best.substitution() > 0) mind = mind.pursueSubstitution(best.job().destination());
        return person.assign(best.job().withReason(reason)).withMind(mind);
    }

    private static WorkChoice workChoice(Colonist person, Routes access, Map<Role, ProfessionInterest> interests,
            Role profession, Job job, boolean lacksMeal, boolean returns, int duty) {
        if (job == null) return null;
        int hunger = lacksMeal && job.action() == Action.HARVEST ? 1 : 0;
        int substitution = returns && job.action() == Action.HARVEST && job.buildingId() == 0 ? 2 : 0;
        return new WorkChoice(job, profession, interests.get(profession).ordinal(), duty, hunger, substitution,
                person.experienceIn(profession), access.distance(job.nextGoal()));
    }

    private Job availableWork(Colonist person, Role profession, Routes access) {
        if (person.cargo() > 0 && profession != Role.HAUL && profession != Role.BUILD) return null;
        Job best = switch (profession) {
            case GATHER -> closer(economy.harvestJob(person, access::distance, cell -> harvestProfession(cell) == profession),
                    economy.quarryJob(person, access::distance, 0, economy.view().rocks().keySet()), access);
            case FARM -> economy.harvestJob(person, access::distance, cell -> harvestProfession(cell) == profession);
            case LUMBER -> economy.chopJob(person, access::distance, 0);
            case HAUL -> economy.storageJob(person, access::distance);
            case BUILD, FREE -> null;
        };
        Job siteWork = null;
        Job repairWork = null;
        for (Building site : buildings.values()) {
            if (isDismantling(site)) {
                if (profession == Role.BUILD && person.cargo() == 0)
                    siteWork = closer(siteWork, dismantleJob(person, access, site), access);
                continue;
            }
            if (site.complete() && (!site.needsRepair() || hasOtherLayerWork(site))) continue;
            Job candidate = null;
            if (!site.complete() && person.cargo() == 0 && profession != Role.BUILD) {
                candidate = clearanceJob(person, access, site, profession);
            }
            if (profession == Role.HAUL || profession == Role.BUILD) {
                candidate = closer(candidate, siteJob(person, access, site, profession), access);
            }
            if (site.complete()) repairWork = closer(repairWork, candidate, access);
            else siteWork = closer(siteWork, candidate, access);
        }
        siteWork = closer(repairWork, siteWork, access);
        best = closer(siteWork, best, access);
        if (best == null && profession == Role.LUMBER) {
            long site = constructionNeedingWood(person, access);
            if (site != 0) return economy.chopJob(person, access::distance, site);
        }
        return best;
    }

    private static Job closer(Job best, Job candidate, Routes access) {
        if (candidate == null) return best;
        if (best == null || access.distance(candidate.nextGoal()) < access.distance(best.nextGoal())) return candidate;
        return best;
    }

    private Role harvestProfession(Cell cell) {
        return economy.hasPlot(cell) ? Role.FARM : Role.GATHER;
    }

    private Job idleJob(Colonist person) {
        Routes access = routesFrom(person.position());
        Building underfoot = buildingAt(person.position());
        if (underfoot != null
                && !underfoot.complete()
                && layouts.get(underfoot.id()).blocked().contains(person.position())) {
            Layout layout = layouts.get(underfoot.id());
            Cell exit = layout.door() == null ? constructionExit(person, layout, access) : layout.door();
            if (exit != null) return new Job(Action.MOVE, 0, null, exit, 0);
        }
        if (person.cargo() > 0) {
            Job drop = economy.putDownCargo(person, access::distance);
            return drop.action() == Action.IDLE ? drop : drop.withReason(JobReason.SECURE_CARGO);
        }
        for (Building site : buildings.values()) {
            if (!site.complete() || site.type() != BuildingType.CABIN || isDismantling(site)) continue;
            Cell stand = availableStand(person, access,
                    layouts.get(site.id()).inside().stream().filter(cell -> !dismantlingAt(cell)).toList());
            if (stand != null) return new Job(Action.SHELTER, site.id(), null, stand, 0);
        }
        return Job.IDLE;
    }

    private Cell constructionExit(Colonist person, Layout layout, Routes access) {
        Cell approach = layout.approach();
        if (approach != null) return access.distance(approach) < 0 ? null : approach;
        return constructionStand(person, access, layout);
    }

    private Cell constructionStand(Colonist person, Routes access, Layout layout) {
        if (layout.approach() != null) return availableStand(person, access, layout.workStands());
        List<Cell> stableStands = layout.workStands().stream().filter(cell -> {
            Building neighbor = buildingAt(cell);
            return neighbor == null || !layouts.get(neighbor.id()).blocked().contains(cell);
        }).toList();
        Cell stand = availableStand(person, access, stableStands);
        return stand != null ? stand : availableStand(person, access, layout.workStands());
    }

    private Cell availableStand(Colonist person, Routes access, List<Cell> stands) {
        Cell best = null;
        int nearest = Integer.MAX_VALUE;
        for (Cell cell : stands) {
            int distance = access.distance(cell);
            if (distance >= 0 && distance < nearest && !economy.reservedStand(person, cell)) {
                best = cell;
                nearest = distance;
            }
        }
        return best;
    }

    private Job clearanceJob(Colonist person, Routes access, Building site, Role profession) {
        Layout layout = layouts.get(site.id());
        if (profession == Role.LUMBER) {
            List<Cell> treeCells = new ArrayList<>(layout.footprint());
            if (layout.approach() != null) treeCells.add(layout.approach());
            return economy.chopJob(person, access::distance, site.id(), treeCells);
        }
        Job best = null;
        if (profession == Role.GATHER) {
            List<Cell> rockCells = new ArrayList<>(layout.footprint());
            if (layout.approach() != null) rockCells.add(layout.approach());
            best = economy.quarryJob(person, access::distance, site.id(), rockCells);
        }
        if (profession == Role.HAUL && !site.type().isFloor()) {
            Cell stand = constructionStand(person, access, layout);
            int needed = unreservedMaterialNeeded(person, site);
            for (Cell cell : layout.footprint()) {
                best = closer(best, economy.clearPile(person, access::distance, cell, stand,
                        site.id(), site.material(), needed), access);
            }
        } else {
            for (Cell cell : layout.footprint()) {
                if ((!site.type().isFloor() || economy.hasBush(cell)) && harvestProfession(cell) == profession
                        && access.distance(cell) >= 0
                        && economy.canHarvest(person, cell, true)) {
                    best = closer(best, new Job(Action.HARVEST, site.id(), null, cell, 0), access);
                }
            }
        }
        return best;
    }

    private Job siteJob(Colonist person, Routes access, Building site, Role profession) {
        Cell stand = constructionStand(person, access, layouts.get(site.id()));
        if (stand == null) return null;
        if (profession == Role.HAUL) {
            return economy.transferJob(person, access::distance, stand, site.id(), site.material(),
                    unreservedMaterialNeeded(person, site), 3);
        }
        boolean ready = site.progress() < site.suppliedWork()
                && (site.progress() + 1 < site.workNeeded() || !siteNeedsClearing(site.id()));
        return ready ? new Job(Action.WORK, site.id(), null, stand, 0) : null;
    }

    private int unreservedMaterialNeeded(Colonist person, Building site) {
        int missing = site.cost() - site.delivered();
        for (Colonist other : people.values()) {
            if (other.id() != person.id() && other.job().buildingId() == site.id())
                missing -= other.job().units();
        }
        return missing;
    }

    private long constructionNeedingWood(Colonist person, Routes access) {
        long supply = -1;
        for (Building site : buildings.values()) {
            Layout layout = layouts.get(site.id());
            if (site.complete() || site.material() != Resource.WOOD || site.delivered() == site.cost()
                    || entrances(layout).stream().noneMatch(cell -> access.distance(cell) >= 0)) continue;
            if (supply < 0) supply = reachableConstructionWood(person, access);
            int missing = site.cost() - site.delivered();
            if (supply < missing) return site.id();
            supply -= missing;
        }
        return 0;
    }

    private long reachableConstructionWood(Colonist person, Routes access) {
        long supply = economy.reachableWood(access::distance, person.id());
        // Construction deliveries are already counted in their pile or carrier. Repairs use separate wood.
        for (Colonist worker : people.values()) {
            Job job = worker.job();
            Building target = buildings.get(job.buildingId());
            if (job.transfers() && target != null && target.complete()
                    && access.distance(job.action() == Action.PICK_UP ? job.source() : worker.position()) >= 0) {
                supply -= job.units();
            }
        }
        return supply;
    }

    private boolean dismantlingAt(Cell cell) {
        Long structure = buildingIds.get(cell);
        Long floor = floorIds.get(cell);
        return (structure != null && dismantling.containsKey(structure))
                || (floor != null && dismantling.containsKey(floor));
    }

    private List<Cell> dismantlingStands(Layout layout) {
        return layout.outsideStands().stream().filter(cell -> !dismantlingAt(cell)).toList();
    }

    private Job dismantleJob(Colonist person, Routes access, Building site) {
        Layout layout = layouts.get(site.id());
        Cell stand = availableStand(person, access, dismantlingStands(layout));
        if (stand == null) return null;
        if (dismantling.get(site.id()) == site.type().dismantleWork()
                && (layout.footprint().stream().anyMatch(this::occupied) || salvageDrops(site, stand) == null)) return null;
        return new Job(Action.DISMANTLE, site.id(), null, stand, 0);
    }

    private Map<Cell, ItemStack> salvageDrops(Building site, Cell stand) {
        Layout layout = layouts.get(site.id());
        Map<Resource, Integer> products = new EnumMap<>(Resource.class);
        products.put(site.type().material, site.type().salvageUnits());
        if (site.delivered() > 0) products.merge(site.material(), site.delivered(), Integer::sum);
        if (site.type() == BuildingType.COOP)
            products.put(Resource.FOOD, economy.plotAt(layout.inside().getFirst()).units());
        return planReturns(stand, layout.footprint(), products);
    }

    private boolean hasSalvageSpace(Building site, List<Cell> stands) {
        List<Cell> checked = new ArrayList<>();
        for (Colonist person : people.values()) {
            Routes access = routesFrom(person.position());
            if (checked.stream().anyMatch(cell -> access.distance(cell) >= 0)) continue;
            Cell stand = stands.stream().filter(cell -> access.distance(cell) >= 0).findFirst().orElse(null);
            if (stand == null) continue;
            if (salvageDrops(site, stand) != null) return true;
            checked.add(stand);
        }
        return false;
    }

    private Colonist execute(Colonist person, long tick) {
        Job job = person.job();
        boolean emergency = job.reason() == JobReason.EMERGENCY_HARVEST;
        if (emergency && (person.hunger() >= RationDecision.KEEP_HUNGER
                || !canHarvestInEmergency(person, job.destination()))) {
            return person.assign(Job.IDLE).withMind(person.mind().note(Decision.RATION,
                    "Abandonó la recolección por hambre extrema o porque la fuente dejó de estar disponible."));
        }
        Cell start = person.position();
        boolean leavingBed = isBedFoot(start);
        Navigator navigator = navigators.get(person.id());
        Cell goal = job.nextGoal();
        if (job.action() == Action.IDLE) {
            if (!leavingBed) return person;
            goal = restEntrance(routesFrom(start), layouts.get(buildingAt(start).id()));
            if (goal == null) {
                navigator.clear();
                return person;
            }
        }
        Building bed = job.action() == Action.REST ? buildings.get(job.buildingId()) : null;
        if (job.action() == Action.REST && !canRestAt(person, bed)) return resumePausedJob(person);
        boolean enteringBed = bed != null && bed.type() == BuildingType.BED;
        if (job.action() == Action.PICK_UP && !routePassable(job.destination())) return failRoute(person);
        if (!start.equals(goal)) {
            Cell destination = goal;
            Navigator.Result result = navigator.find(start, destination, cell -> {
                if (enteringBed && cell.equals(destination)) return map.terrainAt(cell.x(), cell.y()).movementTicks();
                if (leavingBed && cell.equals(start)) return 1;
                return movementTicks(cell, true);
            });
            if (result == Navigator.Result.PENDING) return person;
            if (result == Navigator.Result.UNREACHABLE) return failRoute(person);
        } else if (!enteringBed && !leavingBed && !routePassable(start)) {
            return failRoute(person);
        }
        if (job.action() == Action.PICK_UP && routesFrom(job.source()).distance(job.destination()) < 0) {
            return failRoute(person);
        }
        if (job.action() == Action.CHOP && job.buildingId() != 0
                && !needsConstructionFelling(person, job, routesFrom(start))) {
            return person.assign(Job.IDLE);
        }
        if (!start.equals(goal)) return move(person, navigator);
        return switch (job.action()) {
            case SHELTER -> person;
            case REST -> person.fatigue() == 0
                    ? resumePausedJob(person.withMind(person.mind().leaveRest(true))) : person;
            case CHOP -> {
                if (!economy.chop(job.source(), person.id())) yield person;
                navigationChanged();
                yield person.assign(Job.IDLE).gainExperience(Role.LUMBER, TREE_WOOD).learnFrom(job, seed, 1);
            }
            case QUARRY -> {
                if (!economy.quarry(job.source(), person.id())) yield person;
                navigationChanged();
                yield person.assign(Job.IDLE).gainExperience(Role.GATHER, Rock.YIELD).learnFrom(job, seed, 1);
            }
            case HARVEST -> {
                Role profession = harvestProfession(job.destination());
                int units = economy.harvest(job.destination(), person.id(), job.buildingId() != 0, emergency);
                if (units < 0) yield person;
                if (emergency) {
                    person = person.withMind(person.mind().note(Decision.RATION, "Recolectó " + units + " raciones."));
                } else if (units > 0) {
                    person = person.withMind(person.mind().finishSubstitution(job.destination()));
                }
                yield person.assign(Job.IDLE).gainExperience(profession, units).learnFrom(job, seed, 1);
            }
            case PICK_UP -> {
                economy.removeUnits(job.source(), job.units());
                yield person.carry(
                        job.resource(),
                        job.units(),
                        new Job(
                                Action.DELIVER,
                                job.buildingId(),
                                null,
                                job.destination(),
                                job.units(), job.resource(), job.reason()));
            }
            case DELIVER -> {
                if (job.buildingId() == 0) {
                    if (!economy.deliver(job.destination(), job.resource(), job.units(), person.id()))
                        yield person.assign(Job.IDLE);
                } else {
                    buildings.compute(job.buildingId(), (id, site) -> site.receive(job.units()));
                }
                yield person.carry(job.resource(), person.cargo() - job.units(), Job.IDLE)
                        .gainExperience(Role.HAUL, job.units()).learnFrom(job, seed, 1);
            }
            case EAT -> {
                economy.removeUnits(job.destination(), job.units());
                yield resumePausedJob(resolveSharing(person, true, tick).finishMeal());
            }
            case WORK -> work(person);
            case DISMANTLE -> dismantle(person);
            case MOVE, IDLE -> person.assign(Job.IDLE);
        };
    }

    private Colonist failRoute(Colonist person) {
        Job job = person.job();
        if (job.action() == Action.EAT) person = resolveSharing(person, false, 0);
        if (job.reason() == JobReason.EMERGENCY_HARVEST) {
            person = person.withMind(person.mind().note(Decision.RATION, "Perdió la ruta a la fuente de comida."));
        }
        if (job.action() == Action.REST && !person.mind().duty().resting()) {
            person = person.withMind(person.mind().note(Decision.REST, "Perdió la ruta a la plaza de descanso."));
        }
        if (job.action().interruptsWork()) return resumePausedJob(person);
        return person.assign(Job.IDLE).learnFrom(job, seed, -1);
    }

    private Colonist resolveSharing(Colonist eater, boolean ate, long tick) {
        if (eater.mind().keptMealTick() != 0) {
            RationDecision own = eater.scarcity().lastDecision();
            Colonist other = people.get(own.otherId());
            boolean otherHungrier = other.hunger() > eater.hunger();
            eater = eater.withMind(eater.mind().settleOwnRation(ate, otherHungrier, tick));
        }
        for (Colonist giver : people.values()) {
            RationDecision decision = giver.scarcity().lastDecision();
            if (decision != null && decision.status() == RationDecision.Status.PENDING
                    && decision.otherId() == eater.id() && decision.ration().equals(eater.job().destination())) {
                Colonist resolved = giver.withScarcity(giver.scarcity().withDecision(decision.resolveShare(ate)))
                        .withMind(giver.mind().resolveShare(ate));
                people.put(giver.id(), ate ? resolved.learnFromSharing(seed) : resolved);
                return ate ? eater.receiveShare(giver.id(), seed, tick) : eater;
            }
        }
        return eater;
    }

    private static boolean reachable(Job job, Routes access) {
        return access.distance(job.destination()) >= 0
                && (job.action() != Action.PICK_UP || access.distance(job.source()) >= 0);
    }

    private Colonist resumePausedJob(Colonist person) {
        Job paused = person.pausedJob();
        Job next = Job.IDLE;
        if (canReserveAgain(person, paused)) {
            Routes access = routesFrom(person.position());
            if (!reachable(paused, access)) {
                person = person.learnFrom(paused, seed, -1);
            } else if (paused.action() != Action.CHOP || paused.buildingId() == 0
                    || needsConstructionFelling(person, paused, access)) {
                next = paused;
            }
        }
        if (paused.reason() == JobReason.EMERGENCY_HARVEST && next.action() == Action.IDLE) {
            person = person.withMind(person.mind().note(Decision.RATION,
                    "No pudo retomar la recolección de emergencia."));
        }
        return person.assign(next);
    }

    private boolean canReserveAgain(Colonist person, Job job) {
        Building site = buildings.get(job.buildingId());
        if (job.buildingId() != 0 && site == null) return false;
        return switch (job.action()) {
            case CHOP -> economy.canFell(person, job.source(), job.buildingId())
                    && !economy.reservedStand(person, job.destination());
            case QUARRY -> economy.canQuarry(person, job.source(), job.buildingId())
                    && !economy.reservedStand(person, job.destination());
            case HARVEST -> job.reason() == JobReason.EMERGENCY_HARVEST
                    ? person.hunger() >= HUNGER_CRITICAL && person.hunger() < RationDecision.KEEP_HUNGER
                            && canHarvestInEmergency(person, job.destination())
                    : economy.canHarvest(person, job.destination(), site != null);
            case PICK_UP -> person.cargo() == 0
                    && economy.availableUnits(job.source(), job.resource(), person.id()) >= job.units()
                    && hasDeliverySpace(person, job, site);
            case DELIVER -> person.cargoType() == job.resource() && person.cargo() >= job.units()
                    && hasDeliverySpace(person, job, site);
            case WORK -> site != null && !isDismantling(site) && !hasOtherLayerWork(site)
                    && site.progress() < site.suppliedWork()
                    && !economy.reservedStand(person, job.destination());
            case DISMANTLE -> site != null && isDismantling(site) && dismantlingStands(layouts.get(site.id()))
                    .contains(job.destination()) && !economy.reservedStand(person, job.destination());
            case SHELTER -> site != null && site.complete() && !isDismantling(site)
                    && !economy.reservedStand(person, job.destination());
            case MOVE -> true;
            case IDLE, EAT, REST -> false;
        };
    }

    private boolean hasDeliverySpace(Colonist person, Job job, Building site) {
        if (site == null) return economy.storageSpace(job.destination(), job.resource(), person.id()) >= job.units();
        return (!site.complete() || site.needsRepair()) && !isDismantling(site) && !hasOtherLayerWork(site)
                && job.resource() == site.material() && unreservedMaterialNeeded(person, site) >= job.units()
                && !economy.reservedStand(person, job.destination());
    }

    private boolean needsConstructionFelling(Colonist person, Job job, Routes access) {
        Building site = buildings.get(job.buildingId());
        return site != null && !site.complete() && (layouts.get(site.id()).needsClearingAt(job.source())
                || constructionNeedingWood(person, access) != 0);
    }

    private Colonist work(Colonist person) {
        Building site = buildings.get(person.job().buildingId());
        if (site.progress() >= site.suppliedWork()) return person.assign(Job.IDLE);
        if (!site.complete() && site.progress() + 1 == site.workNeeded()) {
            Layout layout = layouts.get(site.id());
            if (siteNeedsClearing(site.id())) return person.assign(Job.IDLE);
            if (people.values().stream().anyMatch(p -> mustVacate(layout, p.position())))
                return person;
            if (!site.type().isFloor()) layout.footprint().forEach(economy::removeStockpile);
            blocked.addAll(layout.blocked());
            if (!layout.walls().isEmpty() || layout.door() != null) rooms = null;
            if (!site.type().isFloor()) navigationChanged();
        }
        Building next = site.work();
        buildings.put(site.id(), next);
        if (!site.complete() && next.complete()) {
            cancelJobs(job -> (job.action() == Action.CHOP || job.action() == Action.HARVEST || job.action() == Action.QUARRY)
                    && job.buildingId() == site.id());
            if (site.layout().door() != null) doors.put(site.id(), DoorState.CLOSED);
            if (site.type() == BuildingType.COOP) economy.addCoop(layouts.get(site.id()).inside().getFirst());
        }
        Colonist experienced = person.gainExperience(Role.BUILD, 1);
        return next.progress() >= next.suppliedWork()
                ? experienced.assign(Job.IDLE).learnFrom(person.job(), seed, 1) : experienced;
    }

    private static boolean mustVacate(Layout layout, Cell cell) {
        return layout.blocked().contains(cell) || cell.equals(layout.door());
    }

    private Colonist dismantle(Colonist person) {
        Job work = person.job();
        Building site = buildings.get(work.buildingId());
        int progress = dismantling.get(site.id());
        if (progress < site.type().dismantleWork()) {
            dismantling.put(site.id(), ++progress);
            person = person.gainExperience(Role.BUILD, 1);
            if (progress < site.type().dismantleWork()) return person;
        }
        if (layouts.get(site.id()).footprint().stream().anyMatch(this::occupied)) return person.assign(Job.IDLE);
        Map<Cell, ItemStack> drops = salvageDrops(site, person.position());
        if (drops == null) return person.assign(Job.IDLE);
        cancelJobs(job -> job.buildingId() == site.id());
        economy.depositReturns(drops);
        removeBuilding(site);
        return person.assign(Job.IDLE).learnFrom(work, seed, 1);
    }

    public record Activity(String description, String reason, boolean lacksFood, boolean lacksBed) {}

    public String activity(Colonist person) {
        Activity activity = activityDetails(person);
        String description = activity.description();
        if (!activity.reason().isEmpty()) description += "\n" + activity.reason();
        if (activity.lacksFood()) description += "\nSin comida accesible";
        if (activity.lacksBed()) description += "\nSin cama accesible";
        return description;
    }

    public Activity activityDetails(Colonist person) {
        Job job = person.job();
        Building site = buildings.get(job.buildingId());
        String target =
                site == null ? "acopio" : site.type().label.toLowerCase(java.util.Locale.ROOT);
        String activity = switch (job.action()) {
            case CHOP -> person.position().equals(job.destination())
                    ? (site == null ? "Talando un árbol" : "Talando para la obra")
                    : (site == null ? "Caminando al árbol" : "Buscando madera para la obra");
            case HARVEST -> {
                if (site != null) yield "Despejando cultivos y arbustos de la obra";
                FoodPlot plot = economy.plotAt(job.destination());
                yield plot == null ? "Recolectando bayas" : switch (plot.kind()) {
                    case VEGETABLE -> "Cosechando lechuga";
                    case ORCHARD -> "Cosechando manzanas";
                    case COOP -> "Recogiendo huevos";
                };
            }
            case QUARRY -> person.position().equals(job.destination()) ? "Extrayendo piedra" : "Caminando a la roca";
            case PICK_UP -> "Buscando " + job.units() + " de " + job.resource().label;
            case DELIVER -> "Llevando " + job.units() + " de " + job.resource().label + " · " + target;
            case EAT -> "Yendo a comer";
            case REST -> person.inBed() ? "Durmiendo" : "Yendo a dormir";
            case WORK -> (site.complete() ? "Reparando " : "Construyendo ") + target;
            case DISMANTLE -> "Desmontando " + target;
            case MOVE -> "Despejando la obra";
            case SHELTER ->
                    person.position().equals(job.destination())
                            ? "En la cabaña · " + waiting(person)
                            : "Volviendo a la cabaña";
            case IDLE -> waiting(person);
        };
        boolean lacksFood = person.hunger() >= HUNGER_CRITICAL && job.action() != Action.EAT
                && job.reason() != JobReason.EMERGENCY_HARVEST;
        boolean lacksBed = person.fatigue() >= FATIGUE_REST_THRESHOLD && !job.action().interruptsWork()
                && restJob(person) == null;
        return new Activity(activity, choiceReason(job), lacksFood, lacksBed);
    }

    private String choiceReason(Job job) {
        String verb = switch (job.action()) {
            case CHOP -> "talar";
            case HARVEST -> harvestProfession(job.destination()) == Role.FARM ? "cosechar" : "recolectar";
            case QUARRY -> "extraer piedra";
            case PICK_UP, DELIVER -> "transportar";
            case WORK -> buildings.get(job.buildingId()).complete() ? "reparar" : "construir";
            case DISMANTLE -> "desmontar";
            default -> "";
        };
        return switch (job.reason()) {
            case NONE, FATIGUE -> "";
            case ONGOING_WORK -> "Continúa el trabajo en curso";
            case OWN_PROFESSION -> "Eligió " + verb + " porque es su oficio";
            case PREFERRED_WORK -> "Prefirió " + verb + " porque le atraía más";
            case HELPING -> "Eligió " + verb + " al no encontrar trabajo de su oficio";
            case AVAILABLE_WORK -> "Eligió " + verb + " entre los trabajos disponibles";
            case CRITICAL_HUNGER -> "Necesita comer";
            case CLEAR_PATH -> "Deja paso para terminar la obra";
            case SHELTER -> "Busca refugio mientras espera trabajo";
            case SECURE_CARGO -> "Busca un lugar donde dejar su carga";
            case EMERGENCY_HARVEST -> "Cedió la última ración y busca otra fuente de comida";
        };
    }

    private String waiting(Colonist person) {
        for (Building site : buildings.values()) {
            if (!isDismantling(site) && (!site.complete() || site.needsRepair()) && site.cost() > site.delivered()) {
                int missing = site.cost() - site.delivered();
                return (missing == 1 ? "Falta " : "Faltan ") + missing + " de " + site.material().label;
            }
        }
        return person.role() == Role.HAUL
                ? "Espera recursos o espacio de acopio"
                : "Espera una tarea disponible";
    }
}
