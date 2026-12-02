package com.colonystories.simulation;

import static com.colonystories.simulation.ColonySnapshot.*;

import com.colonystories.simulation.BuildingType.Layout;
import com.colonystories.simulation.ColonySnapshot.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Player designations and the physical work cycle. Only the simulation thread writes here. */
public final class Colony {
    private static final List<Role> CLAIM_ORDER = List.of(Role.GATHER, Role.HAUL, Role.FREE);
    private final WorldMap map;
    private final int width, height;
    private final LongSupplier allocateId;
    private final TreeMap<Cell, Tree> trees;
    private final TreeMap<Cell, Bush> bushes;
    private final TreeMap<Cell, ItemStack> piles;
    private final TreeMap<Cell, Stockpile> stockpiles;
    private final TreeMap<Cell, FoodPlot> foodPlots;
    private final TreeMap<Long, Building> buildings = new TreeMap<>();
    private final TreeMap<Long, Colonist> people = new TreeMap<>();
    private final Map<Long, Layout> layouts = new HashMap<>();
    private final Set<Cell> walls = new HashSet<>();
    private final Map<Cell, Routes> routes = new HashMap<>();

    Colony(WorldMap map, int width, int height, ColonySnapshot state, LongSupplier allocateId) {
        this.map = map;
        this.width = width;
        this.height = height;
        this.allocateId = allocateId;
        trees = new TreeMap<>(state.trees());
        bushes = new TreeMap<>(state.bushes());
        piles = new TreeMap<>(state.piles());
        stockpiles = new TreeMap<>(state.stockpiles());
        foodPlots = new TreeMap<>(state.foodPlots());
        for (Building site : state.buildings()) {
            buildings.put(site.id(), site);
            Layout layout = site.layout();
            layouts.put(site.id(), layout);
            if (site.complete()) walls.addAll(layout.walls());
        }
        for (Colonist person : state.colonists()) people.put(person.id(), person);
    }

    public ColonySnapshot snapshot() {
        return new ColonySnapshot(
                trees,
                bushes,
                piles,
                stockpiles,
                List.copyOf(buildings.values()),
                List.copyOf(people.values()),
                foodPlots);
    }

    public boolean assign(long id, Role role) {
        Colonist person = people.get(id);
        if (person == null || person.role() == role) return false;
        people.put(id, person.changeRole(role));
        return true;
    }

    public boolean markTree(Cell cell, boolean marked) {
        Tree tree = trees.get(cell);
        if (tree == null || tree.marked() == marked) return false;
        trees.put(cell, new Tree(marked, tree.progress()));
        if (!marked) cancelJobs(job -> job.action() == Action.CHOP && cell.equals(job.source()));
        return true;
    }

    public boolean markBush(Cell cell, boolean marked) {
        Bush bush = bushes.get(cell);
        if (bush == null || bush.marked() == marked) return false;
        bushes.put(cell, new Bush(marked, bush.units()));
        if (!marked) cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination()));
        return true;
    }

    public boolean plant(Cell cell, FoodPlot.Kind kind) {
        java.util.Objects.requireNonNull(kind);
        if (kind == FoodPlot.Kind.COOP || !fertile(cell) || !walkable(cell)
                || bushes.containsKey(cell) || foodPlots.containsKey(cell) || buildingAt(cell) != null
                || stockpiles.containsKey(cell) || piles.containsKey(cell)) return false;
        foodPlots.put(cell, FoodPlot.start(kind));
        cancelJobs(job -> isStorageTransferTo(job, cell));
        return true;
    }

    public boolean removePlanting(Cell cell) {
        FoodPlot plot = foodPlots.get(cell);
        if (plot == null || plot.kind() == FoodPlot.Kind.COOP) return false;
        foodPlots.remove(cell);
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
        java.util.Objects.requireNonNull(filter);
        if (!walkable(cell) || bushes.containsKey(cell) || foodPlots.containsKey(cell) || buildingAt(cell) != null
                || stockpiles.get(cell) == filter) return false;
        stockpiles.put(cell, filter);
        cancelJobs(job -> isStorageTransferTo(job, cell) && !filter.accepts(job.resource()));
        return true;
    }

    public boolean removeStockpile(Cell cell) {
        if (stockpiles.remove(cell) == null) return false;
        cancelJobs(job -> isStorageTransferTo(job, cell));
        return true;
    }

    private static boolean isStorageTransferTo(Job job, Cell cell) {
        return job.transfers() && job.buildingId() == 0 && cell.equals(job.destination());
    }

    private void cancelJobs(Predicate<Job> matches) {
        people.replaceAll(
                (id, person) -> {
                    if (matches.test(person.job())) return person.assign(Job.IDLE);
                    return matches.test(person.pausedJob()) ? person.clearPausedJob() : person;
                });
    }

    public Building buildingAt(Cell cell) {
        for (Building site : buildings.values()) {
            if (layouts.get(site.id()).footprint().contains(cell)) return site;
        }
        return null;
    }

    public record Placement(Cell problem, String reason) {
        public boolean valid() {
            return problem == null;
        }
    }

    public Placement preview(BuildingType type, Cell origin, int rotation) {
        Layout proposal = type.layout(origin, rotation);
        for (Cell cell : proposal.footprint()) {
            if (!map.contains(cell.x(), cell.y())) return new Placement(cell, "Fuera del mapa");
            if (!map.terrainAt(cell.x(), cell.y()).walkable())
                return new Placement(cell, "Hay agua");
            if (trees.containsKey(cell)) return new Placement(cell, "Primero talá el árbol");
            if (bushes.containsKey(cell)) return new Placement(cell, "Primero recolectá el arbusto");
            if (foodPlots.containsKey(cell)) return new Placement(cell, "Hay un cultivo");
            if (buildingAt(cell) != null) return new Placement(cell, "Hay otra obra o edificio");
            if (stockpiles.containsKey(cell) || piles.containsKey(cell))
                return new Placement(cell, "Hay un acopio o una pila de recursos");
            for (Colonist person : people.values()) {
                if (person.position().equals(cell)) return new Placement(cell, "Hay un colono");
            }
        }
        Set<Cell> plannedWalls = new HashSet<>(proposal.walls());
        for (Layout layout : layouts.values()) plannedWalls.addAll(layout.walls());
        Cell approach = proposal.approach();
        Routes future =
                new Routes(width, height, approach, c -> walkable(c) && !plannedWalls.contains(c));
        for (Colonist person : people.values()) {
            boolean canReach = future.distance(person.position()) >= 0;
            if (!canReach && plannedWalls.contains(person.position())) {
                // A colonist crossing an older blueprint can step off its future wall.
                canReach =
                        person.position().neighbors().stream()
                                .anyMatch(c -> future.distance(c) >= 0);
            }
            if (!canReach) return new Placement(approach, "Entrada inaccesible");
        }
        for (Layout layout : layouts.values()) {
            if (future.distance(layout.approach()) < 0
                    || proposal.footprint().contains(layout.approach())) {
                return new Placement(layout.approach(), "Bloquea otra entrada");
            }
            if (layout.footprint().contains(approach))
                return new Placement(approach, "Entrada ocupada");
        }
        return new Placement(null, "");
    }

    public long place(BuildingType type, Cell origin, int rotation) {
        Placement check = preview(type, origin, rotation);
        if (!check.valid()) throw new IllegalArgumentException(check.reason());
        long id = allocateId.getAsLong();
        Building site = new Building(id, type, origin, rotation, false, 0, 0, FULL_CONDITION);
        buildings.put(id, site);
        layouts.put(id, site.layout());
        // Cargo stays with its carrier when a new construction takes priority over storage.
        cancelJobs(job -> job.transfers() && job.buildingId() == 0
                && (job.resource() == Resource.WOOD || site.layout().footprint().contains(job.destination())));
        return id;
    }

    public boolean cancel(long id) {
        Building site = buildings.get(id);
        if (site == null || site.complete()) return false;
        Cell door = layouts.get(id).door();
        if (site.delivered() > 0 && !returnWood(door, site.delivered())) return false;
        buildings.remove(id);
        layouts.remove(id);
        cancelJobs(job -> job.buildingId() == id);
        return true;
    }

    private boolean returnWood(Cell door, int units) {
        if (storageSpace(door, Resource.WOOD, 0) >= units) {
            addUnits(door, Resource.WOOD, units);
            return true;
        }
        Routes access = routesFrom(door);
        Cell destination = null;
        int nearest = Integer.MAX_VALUE;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = new Cell(x, y);
                int distance = access.distance(cell);
                if (distance >= 0 && distance < nearest && buildingAt(cell) == null
                        && !bushes.containsKey(cell) && !stockpiles.containsKey(cell) && !foodPlots.containsKey(cell)
                        && storageSpace(cell, Resource.WOOD, 0) >= units) {
                    destination = cell;
                    nearest = distance;
                }
            }
        }
        if (destination == null) return false;
        addUnits(destination, Resource.WOOD, units);
        return true;
    }

    public boolean walkable(Cell cell) {
        return map.contains(cell.x(), cell.y())
                && map.terrainAt(cell.x(), cell.y()).walkable()
                && !trees.containsKey(cell)
                && !walls.contains(cell);
    }

    void navigationChanged() {
        routes.clear();
    }

    private Routes routesFrom(Cell cell) {
        if (routes.size() >= 24) routes.clear();
        return routes.computeIfAbsent(
                cell, start -> new Routes(width, height, start, this::walkable));
    }

    void finishDay(WorldCalendar.Day day) {
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            FoodPlot plot = entry.getValue();
            boolean pasture = plot.kind() == FoodPlot.Kind.COOP && coopHasPasture(cell);
            if (plot.kind() != FoodPlot.Kind.COOP && !fertile(cell)) continue;
            FoodPlot next = plot.nextDay(day, pasture);
            entry.setValue(next);
            if (plot.units() > 0 && next.units() == 0) {
                cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination()));
            }
        }
    }

    public boolean coopHasPasture(Cell nest) {
        Building coop = buildingAt(nest);
        if (coop == null || coop.type() != BuildingType.COOP || !coop.complete() || coop.condition() == 0) {
            return false;
        }
        Cell entry = layouts.get(coop.id()).approach();
        Routes access = routesFrom(entry);
        int grass = 0;
        for (int y = entry.y() - 2; y <= entry.y() + 2; y++) {
            for (int x = entry.x() - 2; x <= entry.x() + 2; x++) {
                Cell cell = new Cell(x, y);
                int distance = access.distance(cell);
                if (distance >= 0 && distance <= 2 && map.terrainAt(x, y) == Terrain.GRASS
                        && buildingAt(cell) == null && !foodPlots.containsKey(cell) && !stockpiles.containsKey(cell)
                        && ++grass == 2) return true;
            }
        }
        return false;
    }

    void tick() {
        wearOccupiedBuildings();
        people.replaceAll((id, person) -> seekFood(person.updateNeeds()));
        // Let specialists reserve work before generalists look for uncovered jobs.
        for (Role role : CLAIM_ORDER) {
            for (Colonist person : people.values()) {
                Action current = person.job().action();
                if (person.role() == role
                        && (current == Action.IDLE || current == Action.SHELTER)) {
                    people.put(person.id(), person.assign(chooseJob(person)));
                }
            }
        }
        people.replaceAll((id, person) -> execute(person));
    }

    private Colonist seekFood(Colonist person) {
        if (person.hunger() < HUNGER_CRITICAL || person.job().action() == Action.EAT) return person;
        Routes access = routesFrom(person.position());
        Cell meal = null;
        int nearest = Integer.MAX_VALUE;
        for (var entry : piles.entrySet()) {
            Cell cell = entry.getKey();
            int distance = access.distance(cell);
            if (entry.getValue().resource() == Resource.FOOD && distance >= 0 && distance < nearest
                    && availableUnits(cell, Resource.FOOD, person.id()) > 0) {
                meal = cell;
                nearest = distance;
            }
        }
        return meal == null ? person : person.seekMeal(meal);
    }

    private void wearOccupiedBuildings() {
        for (Building site : buildings.values()) {
            if (!site.complete() || site.condition() == 0) continue;
            int uses = 0;
            for (Colonist person : people.values()) {
                if (layouts.get(site.id()).footprint().contains(person.position())) uses++;
            }
            if (uses > 0) buildings.put(site.id(), site.wear(uses));
        }
    }

    private Job chooseJob(Colonist person) {
        Routes access = routesFrom(person.position());
        Job harvest = null;
        if (person.role() != Role.HAUL && person.cargo() == 0) {
            harvest = harvestJob(person, access);
            if (harvest != null && (person.role() == Role.GATHER || person.hunger() >= HUNGER_CRITICAL)) {
                return harvest;
            }
        }
        if (person.role() != Role.GATHER) {
            for (boolean repairs : List.of(true, false)) {
                for (Building site : buildings.values()) {
                    if (site.complete() != repairs || (repairs && !site.needsRepair())) continue;
                    Job job = siteJob(person, access, site);
                    if (job != null) return job;
                }
            }
        }
        Job chop = null;
        if (person.role() != Role.HAUL && person.cargo() == 0) {
            if (harvest != null) return harvest;
            chop = chopJob(person, access);
            if (chop != null
                    && (person.role() == Role.GATHER || anotherColonistIsHauling(person))) {
                return chop;
            }
        }
        if (person.role() != Role.GATHER) {
            Job store = storageJob(person, access);
            if (store != null) return store;
        }
        if (chop != null) return chop;

        Building underfoot = buildingAt(person.position());
        if (underfoot != null
                && !underfoot.complete()
                && layouts.get(underfoot.id()).walls().contains(person.position())) {
            return new Job(Action.MOVE, 0, null, layouts.get(underfoot.id()).door(), 0);
        }
        if (person.cargo() > 0) return putDownCargo(person, access);
        for (Building site : buildings.values()) {
            if (!site.complete() || site.type() != BuildingType.CABIN) continue;
            Cell stand = availableStand(person, access, site);
            if (stand != null) return new Job(Action.SHELTER, site.id(), null, stand, 0);
        }
        return Job.IDLE;
    }

    private boolean anotherColonistIsHauling(Colonist person) {
        for (Colonist other : people.values()) {
            if (other.id() != person.id() && other.job().transfers()) return true;
        }
        return false;
    }

    private Job chopJob(Colonist person, Routes access) {
        Cell target = null, stand = null;
        int nearest = Integer.MAX_VALUE;
        for (var entry : trees.entrySet()) {
            Cell tree = entry.getKey();
            if (!entry.getValue().marked()
                    || people.values().stream()
                            .anyMatch(
                                    p ->
                                            p.id() != person.id()
                                                    && p.job().action() == Action.CHOP
                                                    && tree.equals(p.job().source()))) continue;
            for (Cell adjacent : tree.neighbors()) {
                int distance = access.distance(adjacent);
                if (distance >= 0 && distance < nearest && !reservedStand(person, adjacent)) {
                    target = tree;
                    stand = adjacent;
                    nearest = distance;
                }
            }
        }
        return target == null ? null : new Job(Action.CHOP, 0, target, stand, 0);
    }

    private Job harvestJob(Colonist person, Routes access) {
        Cell target = null;
        int nearest = Integer.MAX_VALUE;
        for (var entry : bushes.entrySet()) {
            Cell cell = entry.getKey();
            Bush bush = entry.getValue();
            int distance = access.distance(cell);
            if (bush.marked() && distance >= 0 && distance < nearest && !reservedStand(person, cell)
                    && storageSpace(cell, Resource.FOOD, person.id()) >= bush.units()) {
                target = cell;
                nearest = distance;
            }
        }
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            int units = entry.getValue().units();
            if (units == 0) continue;
            int distance = access.distance(cell);
            if (distance >= 0 && (distance < nearest || (distance == nearest && cell.compareTo(target) < 0))
                    && !reservedStand(person, cell) && storageSpace(cell, Resource.FOOD, person.id()) >= units) {
                target = cell;
                nearest = distance;
            }
        }
        return target == null ? null : new Job(Action.HARVEST, 0, null, target, 0);
    }

    private int harvestUnits(Cell cell) {
        Bush bush = bushes.get(cell);
        if (bush != null && bush.marked()) return bush.units();
        FoodPlot plot = foodPlots.get(cell);
        return plot == null ? 0 : plot.units();
    }

    private Cell availableStand(Colonist person, Routes access, Building site) {
        Cell best = null;
        int nearest = Integer.MAX_VALUE;
        for (Cell cell : layouts.get(site.id()).inside()) {
            int distance = access.distance(cell);
            if (distance >= 0 && distance < nearest && !reservedStand(person, cell)) {
                best = cell;
                nearest = distance;
            }
        }
        return best;
    }

    private boolean reservedStand(Colonist owner, Cell cell) {
        for (Colonist other : people.values()) {
            if (other.id() != owner.id() && other.job().action() != Action.EAT
                    && cell.equals(other.job().destination())) return true;
        }
        return false;
    }

    private Job siteJob(Colonist person, Routes access, Building site) {
        Cell stand = availableStand(person, access, site);
        if (stand == null) return null;
        if (person.role() == Role.FREE && site.progress() < site.suppliedWork()) {
            return new Job(Action.WORK, site.id(), null, stand, 0);
        }
        int missing = site.cost() - site.delivered();
        for (Colonist other : people.values()) {
            if (other.id() != person.id() && other.job().buildingId() == site.id())
                missing -= other.job().units();
        }
        return transferJob(person, access, stand, site.id(), Resource.WOOD, missing, 3);
    }

    private int storageRank(Cell cell, Resource resource) {
        Building site = buildingAt(cell);
        if (site != null
                && site.complete()
                && site.type() == BuildingType.DEPOT
                && layouts.get(site.id()).inside().contains(cell)) return 2;
        Stockpile filter = stockpiles.get(cell);
        return filter != null && filter.accepts(resource) ? 1 : 0;
    }

    private Job storageJob(Colonist person, Routes access) {
        List<Cell> destinations = new ArrayList<>();
        for (Building site : buildings.values()) {
            if (site.complete() && site.type() == BuildingType.DEPOT)
                destinations.addAll(layouts.get(site.id()).inside());
        }
        destinations.addAll(stockpiles.keySet());
        for (Cell cell : destinations) {
            if (access.distance(cell) < 0) continue;
            for (Resource resource : Resource.values()) {
                int rank = storageRank(cell, resource);
                if (rank == 0) continue;
                Job job = transferJob(person, access, cell, 0, resource,
                        storageSpace(cell, resource, person.id()), rank);
                if (job != null) return job;
            }
        }
        return null;
    }

    private int storageSpace(Cell cell, Resource resource, long owner) {
        ItemStack pile = piles.get(cell);
        if (pile != null && pile.resource() != resource) return 0;
        int space = STACK_LIMIT - (pile == null ? 0 : pile.units());
        for (Colonist other : people.values()) {
            Job job = other.job();
            if (other.id() != owner && isStorageTransferTo(job, cell)) {
                if (job.resource() != resource) return 0;
                space -= job.units();
            }
        }
        return space;
    }

    private Job putDownCargo(Colonist person, Routes access) {
        Cell position = person.position();
        Resource resource = person.cargoType();
        if (canDrop(person, position) && access.distance(position) >= 0) {
            return new Job(Action.DELIVER, 0, null, position, person.cargo(), resource);
        }
        // A reassignment inside a full store must respect space promised to other carriers.
        Cell best = null;
        int nearest = Integer.MAX_VALUE;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = new Cell(x, y);
                int distance = access.distance(cell);
                if (distance >= 0 && distance < nearest && canDrop(person, cell)) {
                    best = cell;
                    nearest = distance;
                }
            }
        }
        return best == null ? Job.IDLE : new Job(Action.DELIVER, 0, null, best, person.cargo(), resource);
    }

    private boolean canDrop(Colonist person, Cell cell) {
        Resource resource = person.cargoType();
        boolean compatibleCell = storageRank(cell, resource) > 0
                || (buildingAt(cell) == null && !stockpiles.containsKey(cell) && !bushes.containsKey(cell)
                        && !foodPlots.containsKey(cell));
        return compatibleCell && storageSpace(cell, resource, person.id()) >= person.cargo();
    }

    private Job transferJob(
            Colonist person, Routes access, Cell dest, long site, Resource resource, int requested, int rank) {
        if (requested <= 0) return null;
        if (person.cargo() > 0) {
            return person.cargoType() == resource
                    ? new Job(Action.DELIVER, site, null, dest, Math.min(requested, person.cargo()), resource)
                    : null;
        }
        int nearest = Integer.MAX_VALUE;
        Job best = null;
        for (var pile : piles.entrySet()) {
            Cell cell = pile.getKey();
            int distance = access.distance(cell);
            if (pile.getValue().resource() != resource || distance < 0 || distance >= nearest
                    || cell.equals(dest) || storageRank(cell, resource) >= rank) continue;
            int available = availableUnits(cell, resource, person.id());
            int units = Math.min(CARRY_LIMIT, Math.min(requested, available));
            if (units > 0) {
                nearest = distance;
                best = new Job(Action.PICK_UP, site, cell, dest, units, resource);
            }
        }
        return best;
    }

    private int availableUnits(Cell cell, Resource resource, long owner) {
        ItemStack pile = piles.get(cell);
        if (pile == null || pile.resource() != resource) return 0;
        int available = pile.units();
        for (Colonist other : people.values()) {
            Job job = other.job();
            if (other.id() == owner || job.resource() != resource) continue;
            if ((job.action() == Action.PICK_UP || job.action() == Action.EAT)
                    && cell.equals(job.nextGoal())) available -= job.units();
        }
        return available;
    }

    private void addUnits(Cell cell, Resource resource, int units) {
        piles.merge(cell, new ItemStack(resource, units),
                (current, added) -> {
                    if (current.resource() != resource) throw new IllegalStateException("Pilas incompatibles");
                    return new ItemStack(resource, current.units() + added.units());
                });
    }

    private void removeUnits(Cell cell, int units) {
        ItemStack pile = piles.get(cell);
        int remaining = pile.units() - units;
        if (remaining == 0) piles.remove(cell);
        else piles.put(cell, new ItemStack(pile.resource(), remaining));
    }

    private Colonist execute(Colonist person) {
        Job job = person.job();
        if (job.action() == Action.IDLE) return person;
        if (!person.position().equals(job.nextGoal())) {
            Cell step = routesFrom(person.position()).step(job.nextGoal());
            if (step != null) return person.move(step);
            return person.assign(resumableWork(person));
        }
        return switch (job.action()) {
            case SHELTER -> person;
            case CHOP -> {
                Tree tree = trees.get(job.source());
                if (tree.progress() + 1 < CHOP_TICKS) {
                    trees.put(job.source(), new Tree(true, tree.progress() + 1));
                    yield person;
                }
                if (storageSpace(job.source(), Resource.WOOD, person.id()) < TREE_WOOD) yield person;
                trees.remove(job.source());
                addUnits(job.source(), Resource.WOOD, TREE_WOOD);
                navigationChanged();
                yield person.assign(Job.IDLE);
            }
            case HARVEST -> {
                Cell cell = job.destination();
                int units = harvestUnits(cell);
                if (units == 0) yield person.assign(Job.IDLE);
                if (storageSpace(cell, Resource.FOOD, person.id()) < units) yield person;
                addUnits(cell, Resource.FOOD, units);
                if (bushes.remove(cell) == null) foodPlots.computeIfPresent(cell, (key, plot) -> plot.afterHarvest());
                yield person.assign(Job.IDLE);
            }
            case PICK_UP -> {
                removeUnits(job.source(), job.units());
                yield person.carry(
                        job.resource(),
                        job.units(),
                        new Job(
                                Action.DELIVER,
                                job.buildingId(),
                                null,
                                job.destination(),
                                job.units(), job.resource()));
            }
            case DELIVER -> {
                if (job.buildingId() == 0) {
                    if (storageSpace(job.destination(), job.resource(), person.id()) < job.units())
                        yield person.assign(Job.IDLE);
                    addUnits(job.destination(), job.resource(), job.units());
                } else {
                    buildings.compute(job.buildingId(), (id, site) -> site.receive(job.units()));
                }
                yield person.carry(job.resource(), person.cargo() - job.units(), Job.IDLE);
            }
            case EAT -> {
                removeUnits(job.destination(), job.units());
                yield person.finishMeal(resumableWork(person));
            }
            case WORK -> work(person);
            case MOVE, IDLE -> person.assign(Job.IDLE);
        };
    }

    private Job resumableWork(Colonist person) {
        Job paused = person.pausedJob();
        return canResume(person, paused) ? paused : Job.IDLE;
    }

    private boolean canResume(Colonist person, Job job) {
        if (job.action() == Action.IDLE) return false;
        Routes access = routesFrom(person.position());
        if (access.distance(job.destination()) < 0) return false;
        Building site = buildings.get(job.buildingId());
        if (job.buildingId() != 0 && site == null) return false;
        return switch (job.action()) {
            case CHOP -> trees.containsKey(job.source()) && trees.get(job.source()).marked()
                    && !reservedStand(person, job.destination())
                    && people.values().stream().noneMatch(other -> other.job().action() == Action.CHOP
                            && job.source().equals(other.job().source()));
            case HARVEST -> harvestUnits(job.destination()) > 0
                    && !reservedStand(person, job.destination())
                    && storageSpace(job.destination(), Resource.FOOD, person.id())
                            >= harvestUnits(job.destination());
            case PICK_UP -> access.distance(job.source()) >= 0 && person.cargo() == 0
                    && availableUnits(job.source(), job.resource(), person.id()) >= job.units()
                    && hasDeliverySpace(person, job, site);
            case DELIVER -> person.cargoType() == job.resource() && person.cargo() >= job.units()
                    && hasDeliverySpace(person, job, site);
            case WORK -> site != null && site.progress() < site.suppliedWork()
                    && !reservedStand(person, job.destination());
            case SHELTER -> site != null && site.complete() && !reservedStand(person, job.destination());
            case MOVE -> true;
            case IDLE, EAT -> false;
        };
    }

    private boolean hasDeliverySpace(Colonist person, Job job, Building site) {
        if (site == null) return storageSpace(job.destination(), job.resource(), person.id()) >= job.units();
        int missing = site.cost() - site.delivered();
        for (Colonist other : people.values()) {
            if (other.id() != person.id() && other.job().buildingId() == site.id())
                missing -= other.job().units();
        }
        return missing >= job.units() && !reservedStand(person, job.destination());
    }

    private Colonist work(Colonist person) {
        Building site = buildings.get(person.job().buildingId());
        if (site.progress() >= site.suppliedWork()) return person.assign(Job.IDLE);
        if (!site.complete() && site.progress() + 1 == site.workNeeded()) {
            Layout layout = layouts.get(site.id());
            if (people.values().stream().anyMatch(p -> layout.walls().contains(p.position())))
                return person;
            walls.addAll(layout.walls());
            navigationChanged();
        }
        Building next = site.work();
        buildings.put(site.id(), next);
        if (!site.complete() && next.complete() && site.type() == BuildingType.COOP) {
            foodPlots.put(layouts.get(site.id()).inside().getFirst(), FoodPlot.start(FoodPlot.Kind.COOP));
        }
        return next.progress() >= next.suppliedWork() ? person.assign(Job.IDLE) : person;
    }

    public String activity(Colonist person) {
        Job job = person.job();
        Building site = buildings.get(job.buildingId());
        String target =
                site == null ? "acopio" : site.type().label.toLowerCase(java.util.Locale.ROOT);
        String activity = switch (job.action()) {
            case CHOP ->
                    person.position().equals(job.destination())
                            ? "Talando un árbol"
                            : "Caminando al árbol";
            case HARVEST -> {
                FoodPlot plot = foodPlots.get(job.destination());
                yield plot == null ? "Recolectando bayas" : switch (plot.kind()) {
                    case VEGETABLE -> "Cosechando lechuga";
                    case ORCHARD -> "Cosechando manzanas";
                    case COOP -> "Recogiendo huevos";
                };
            }
            case PICK_UP -> "Buscando " + job.units() + " de " + job.resource().label;
            case DELIVER -> "Llevando " + job.units() + " de " + job.resource().label + " · " + target;
            case EAT -> "Yendo a comer";
            case WORK -> (site.complete() ? "Reparando " : "Construyendo ") + target;
            case MOVE -> "Despejando la obra";
            case SHELTER ->
                    person.position().equals(job.destination())
                            ? "En la cabaña · " + waiting(person)
                            : "Volviendo a la cabaña";
            case IDLE -> waiting(person);
        };
        return person.hunger() >= HUNGER_CRITICAL && job.action() != Action.EAT
                ? activity + "\nSin comida accesible" : activity;
    }

    private String waiting(Colonist person) {
        if (person.role() == Role.GATHER) return "Espera un recurso marcado y accesible";
        for (Building site : buildings.values()) {
            if ((!site.complete() || site.needsRepair()) && site.cost() > site.delivered()) {
                int missing = site.cost() - site.delivered();
                return (missing == 1 ? "Falta " : "Faltan ") + missing + " de madera";
            }
        }
        return person.role() == Role.HAUL
                ? "Espera recursos o espacio de acopio"
                : "Espera una tarea disponible";
    }
}
