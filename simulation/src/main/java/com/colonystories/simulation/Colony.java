package com.colonystories.simulation;

import com.colonystories.economy.internal.Economy;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import static com.colonystories.economy.internal.Economy.*;

import static com.colonystories.simulation.ColonySnapshot.*;

import com.colonystories.simulation.BuildingType.Layout;
import com.colonystories.simulation.ColonySnapshot.*;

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
    private final Economy economy;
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
        economy = new Economy(state, width, height, people.values(), buildings.values(),
                this::buildingAt, site -> layouts.get(site.id()).inside());
        for (Building site : state.buildings()) {
            buildings.put(site.id(), site);
            Layout layout = site.layout();
            layouts.put(site.id(), layout);
            if (site.complete()) walls.addAll(layout.walls());
        }
        for (Colonist person : state.colonists()) people.put(person.id(), person);
    }

    public ColonySnapshot snapshot() {
        Economy.View resources = economy.view();
        return new ColonySnapshot(resources.trees(), resources.bushes(), resources.piles(),
                resources.stockpiles(), List.copyOf(buildings.values()), List.copyOf(people.values()),
                resources.foodPlots());
    }

    public boolean assign(long id, Role role) {
        Colonist person = people.get(id);
        if (person == null || person.role() == role) return false;
        people.put(id, person.changeRole(role));
        return true;
    }

    public boolean markTree(Cell cell, boolean marked) {
        if (!economy.markTree(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.CHOP && cell.equals(job.source()));
        return true;
    }

    public boolean markBush(Cell cell, boolean marked) {
        if (!economy.markBush(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination()));
        return true;
    }

    public boolean plant(Cell cell, FoodPlot.Kind kind) {
        if (!economy.plant(cell, kind, c -> fertile(c) && walkable(c) && buildingAt(c) == null)) return false;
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
            if (economy.hasTree(cell)) return new Placement(cell, "Primero talá el árbol");
            if (economy.hasBush(cell)) return new Placement(cell, "Primero recolectá el arbusto");
            if (economy.hasPlot(cell)) return new Placement(cell, "Hay un cultivo");
            if (buildingAt(cell) != null) return new Placement(cell, "Hay otra obra o edificio");
            if (economy.hasStockpile(cell) || economy.hasPile(cell))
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
        if (site.delivered() > 0 && !economy.returnWood(door, site.delivered(), () -> routesFrom(door)::distance)) return false;
        buildings.remove(id);
        layouts.remove(id);
        cancelJobs(job -> job.buildingId() == id);
        return true;
    }

    public boolean walkable(Cell cell) {
        return map.contains(cell.x(), cell.y())
                && map.terrainAt(cell.x(), cell.y()).walkable()
                && !economy.hasTree(cell)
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
        economy.finishDay(day, this::fertile, this::coopHasPasture,
                cell -> cancelJobs(job -> job.action() == Action.HARVEST && cell.equals(job.destination())));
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
                        && buildingAt(cell) == null && !economy.hasPlot(cell) && !economy.hasStockpile(cell)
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
        Cell meal = economy.meal(person, routesFrom(person.position())::distance);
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
            harvest = economy.harvestJob(person, access::distance);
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
            chop = economy.chopJob(person, access::distance);
            if (chop != null
                    && (person.role() == Role.GATHER || anotherColonistIsHauling(person))) {
                return chop;
            }
        }
        if (person.role() != Role.GATHER) {
            Job store = economy.storageJob(person, access::distance);
            if (store != null) return store;
        }
        if (chop != null) return chop;

        Building underfoot = buildingAt(person.position());
        if (underfoot != null
                && !underfoot.complete()
                && layouts.get(underfoot.id()).walls().contains(person.position())) {
            return new Job(Action.MOVE, 0, null, layouts.get(underfoot.id()).door(), 0);
        }
        if (person.cargo() > 0) return economy.putDownCargo(person, access::distance);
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

    private Cell availableStand(Colonist person, Routes access, Building site) {
        Cell best = null;
        int nearest = Integer.MAX_VALUE;
        for (Cell cell : layouts.get(site.id()).inside()) {
            int distance = access.distance(cell);
            if (distance >= 0 && distance < nearest && !economy.reservedStand(person, cell)) {
                best = cell;
                nearest = distance;
            }
        }
        return best;
    }

    private Job siteJob(Colonist person, Routes access, Building site) {
        Cell stand = availableStand(person, access, site);
        if (stand == null) return null;
        if (person.role() == Role.FREE && site.progress() < site.suppliedWork()) {
            return new Job(Action.WORK, site.id(), null, stand, 0);
        }
        return economy.transferJob(person, access::distance, stand, site.id(), Resource.WOOD,
                unreservedWoodNeeded(person, site), 3);
    }

    private int unreservedWoodNeeded(Colonist person, Building site) {
        int missing = site.cost() - site.delivered();
        for (Colonist other : people.values()) {
            if (other.id() != person.id() && other.job().buildingId() == site.id())
                missing -= other.job().units();
        }
        return missing;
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
                if (!economy.chop(job.source(), person.id())) yield person;
                navigationChanged();
                yield person.assign(Job.IDLE);
            }
            case HARVEST -> economy.harvest(job.destination(), person.id()) ? person.assign(Job.IDLE) : person;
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
                                job.units(), job.resource()));
            }
            case DELIVER -> {
                if (job.buildingId() == 0) {
                    if (!economy.deliver(job.destination(), job.resource(), job.units(), person.id()))
                        yield person.assign(Job.IDLE);
                } else {
                    buildings.compute(job.buildingId(), (id, site) -> site.receive(job.units()));
                }
                yield person.carry(job.resource(), person.cargo() - job.units(), Job.IDLE);
            }
            case EAT -> {
                economy.removeUnits(job.destination(), job.units());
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
            case CHOP -> economy.hasMarkedTree(job.source())
                    && !economy.reservedStand(person, job.destination())
                    && people.values().stream().noneMatch(other -> other.job().action() == Action.CHOP
                            && job.source().equals(other.job().source()));
            case HARVEST -> economy.harvestUnits(job.destination()) > 0
                    && !economy.reservedStand(person, job.destination())
                    && economy.storageSpace(job.destination(), Resource.FOOD, person.id())
                            >= economy.harvestUnits(job.destination());
            case PICK_UP -> access.distance(job.source()) >= 0 && person.cargo() == 0
                    && economy.availableUnits(job.source(), job.resource(), person.id()) >= job.units()
                    && hasDeliverySpace(person, job, site);
            case DELIVER -> person.cargoType() == job.resource() && person.cargo() >= job.units()
                    && hasDeliverySpace(person, job, site);
            case WORK -> site != null && site.progress() < site.suppliedWork()
                    && !economy.reservedStand(person, job.destination());
            case SHELTER -> site != null && site.complete() && !economy.reservedStand(person, job.destination());
            case MOVE -> true;
            case IDLE, EAT -> false;
        };
    }

    private boolean hasDeliverySpace(Colonist person, Job job, Building site) {
        if (site == null) return economy.storageSpace(job.destination(), job.resource(), person.id()) >= job.units();
        return unreservedWoodNeeded(person, site) >= job.units()
                && !economy.reservedStand(person, job.destination());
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
            economy.addCoop(layouts.get(site.id()).inside().getFirst());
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
                FoodPlot plot = economy.plotAt(job.destination());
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
