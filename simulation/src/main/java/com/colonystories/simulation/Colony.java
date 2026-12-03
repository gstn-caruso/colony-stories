package com.colonystories.simulation;

import com.colonystories.economy.internal.Economy;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import static com.colonystories.economy.internal.Economy.*;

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
        if (!marked) cancelJobs(job -> job.action() == Action.CHOP
                && job.buildingId() == 0 && cell.equals(job.source()));
        return true;
    }

    public boolean markBush(Cell cell, boolean marked) {
        if (!economy.markBush(cell, marked)) return false;
        if (!marked) cancelJobs(job -> job.action() == Action.HARVEST
                && job.buildingId() == 0 && cell.equals(job.destination()));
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
            if (buildingAt(cell) != null) return new Placement(cell, "Hay otra obra o edificio");
        }
        Set<Cell> plannedWalls = new HashSet<>(proposal.walls());
        for (Layout layout : layouts.values()) plannedWalls.addAll(layout.walls());
        Cell approach = proposal.approach();
        Set<Cell> clearedGround = new HashSet<>(proposal.footprint());
        clearedGround.add(approach);
        for (Building site : buildings.values()) {
            if (site.complete()) continue;
            Layout layout = layouts.get(site.id());
            clearedGround.addAll(layout.footprint());
            clearedGround.add(layout.approach());
        }
        Predicate<Cell> openAfterClearing = cell -> map.contains(cell.x(), cell.y())
                && map.terrainAt(cell.x(), cell.y()).walkable() && !walls.contains(cell)
                && (clearedGround.contains(cell) || !economy.hasTree(cell));
        Routes future =
                new Routes(width, height, approach, c -> openAfterClearing.test(c) && !plannedWalls.contains(c));
        Routes beforeWalls = null;
        for (Colonist person : people.values()) {
            boolean canReach = future.distance(person.position()) >= 0;
            if (!canReach && plannedWalls.contains(person.position()) && !walls.contains(person.position())) {
                if (beforeWalls == null) beforeWalls = new Routes(width, height, approach, openAfterClearing);
                canReach = future.distance(approach) >= 0 && beforeWalls.distance(person.position()) >= 0;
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
        Layout layout = site.layout();
        buildings.put(id, site);
        layouts.put(id, layout);
        // Cargo stays with its carrier when a new construction takes priority over storage.
        cancelJobs(job -> job.transfers() && job.buildingId() == 0
                && (job.resource() == Resource.WOOD || layout.footprint().contains(job.destination())));
        return id;
    }

    public boolean cancel(long id) {
        Building site = buildings.get(id);
        if (site == null || site.complete()) return false;
        Layout layout = layouts.get(id);
        if (site.delivered() > 0) {
            Cell drop = walkable(layout.door()) ? layout.door()
                    : layout.inside().stream().filter(this::walkable).findFirst().orElse(null);
            if (drop == null || !economy.returnWood(drop, site.delivered(), () -> routesFrom(drop)::distance)) return false;
        }
        buildings.remove(id);
        layouts.remove(id);
        cancelJobs(job -> job.buildingId() == id || (job.action() == Action.PICK_UP && job.buildingId() == 0
                && layout.footprint().contains(job.source())));
        return true;
    }

    public boolean siteNeedsClearing(long id) {
        Building site = buildings.get(id);
        if (site == null || site.complete()) return false;
        Layout layout = layouts.get(id);
        if (economy.hasTree(layout.approach())) return true;
        for (Cell cell : layout.footprint()) {
            if (economy.hasTree(cell) || economy.hasBush(cell) || economy.hasPlot(cell) || economy.hasPile(cell))
                return true;
        }
        return false;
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
        people.replaceAll((id, person) -> stepAside(seekFood(person.updateNeeds())));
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

    private Colonist stepAside(Colonist person) {
        if (person.job().action() == Action.EAT || person.job().action() == Action.MOVE) return person;
        Building site = buildingAt(person.position());
        if (site == null || site.complete() || site.progress() + 1 < site.workNeeded()
                || siteNeedsClearing(site.id())) return person;
        Layout layout = layouts.get(site.id());
        if (!layout.walls().contains(person.position())) return person;
        if (routesFrom(person.position()).distance(layout.approach()) < 0) return person;
        return person.assign(new Job(Action.MOVE, 0, null, layout.approach(), 0));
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
        if (person.cargo() == 0) {
            for (Building site : buildings.values()) {
                if (site.complete()) continue;
                Job clearance = clearanceJob(person, access, site);
                if (clearance != null) return clearance;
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
            chop = economy.chopJob(person, access::distance, 0);
            if (chop != null && (person.role() == Role.GATHER || anotherColonistIsHauling(person))) return chop;
            long construction = constructionNeedingWood(person, access);
            if (construction != 0) {
                if (chop != null) return chop;
                chop = economy.chopJob(person, access::distance, construction);
                if (chop != null) return chop;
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

    private Job clearanceJob(Colonist person, Routes access, Building site) {
        Layout layout = layouts.get(site.id());
        if (person.role() != Role.HAUL) {
            List<Cell> treeCells = new ArrayList<>(layout.footprint());
            treeCells.add(layout.approach());
            Job chop = economy.chopJob(person, access::distance, site.id(), treeCells);
            if (chop != null) return chop;
            for (Cell cell : layout.footprint()) {
                if (access.distance(cell) >= 0 && economy.canHarvest(person, cell, true))
                    return new Job(Action.HARVEST, site.id(), null, cell, 0);
            }
        }
        if (person.role() != Role.GATHER) {
            Cell stand = availableStand(person, access, site);
            int woodNeeded = unreservedWoodNeeded(person, site);
            for (Cell cell : layout.footprint()) {
                Job haul = economy.clearPile(person, access::distance, cell, stand, site.id(), woodNeeded);
                if (haul != null) return haul;
            }
        }
        return null;
    }

    private Job siteJob(Colonist person, Routes access, Building site) {
        Cell stand = availableStand(person, access, site);
        if (stand == null) return null;
        if (person.role() == Role.FREE && site.progress() < site.suppliedWork()
                && (site.progress() + 1 < site.workNeeded() || !siteNeedsClearing(site.id()))) {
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

    private long constructionNeedingWood(Colonist person, Routes access) {
        long supply = -1;
        for (Building site : buildings.values()) {
            if (site.complete() || site.delivered() == site.cost()
                    || access.distance(layouts.get(site.id()).approach()) < 0) continue;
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

    private Colonist execute(Colonist person) {
        Job job = person.job();
        if (job.action() == Action.IDLE) return person;
        if (job.action() == Action.CHOP && job.buildingId() != 0
                && !needsConstructionFelling(person, job, routesFrom(person.position()))) {
            return person.assign(Job.IDLE);
        }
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
            case HARVEST -> economy.harvest(job.destination(), person.id(), job.buildingId() != 0)
                    ? person.assign(Job.IDLE) : person;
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
            case CHOP -> economy.canFell(person, job.source(), job.buildingId())
                    && !economy.reservedStand(person, job.destination())
                    && (site == null || needsConstructionFelling(person, job, access));
            case HARVEST -> economy.canHarvest(person, job.destination(), site != null);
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

    private boolean needsConstructionFelling(Colonist person, Job job, Routes access) {
        Building site = buildings.get(job.buildingId());
        return site != null && !site.complete() && (layouts.get(site.id()).needsTreeCleared(job.source())
                || constructionNeedingWood(person, access) != 0);
    }

    private Colonist work(Colonist person) {
        Building site = buildings.get(person.job().buildingId());
        if (site.progress() >= site.suppliedWork()) return person.assign(Job.IDLE);
        if (!site.complete() && site.progress() + 1 == site.workNeeded()) {
            Layout layout = layouts.get(site.id());
            if (siteNeedsClearing(site.id())) return person.assign(Job.IDLE);
            if (people.values().stream().anyMatch(p -> layout.walls().contains(p.position())))
                return person;
            layout.footprint().forEach(economy::removeStockpile);
            walls.addAll(layout.walls());
            navigationChanged();
        }
        Building next = site.work();
        buildings.put(site.id(), next);
        if (!site.complete() && next.complete()) {
            cancelJobs(job -> (job.action() == Action.CHOP || job.action() == Action.HARVEST)
                    && job.buildingId() == site.id());
            if (site.type() == BuildingType.COOP) economy.addCoop(layouts.get(site.id()).inside().getFirst());
        }
        return next.progress() >= next.suppliedWork() ? person.assign(Job.IDLE) : person;
    }

    public String activity(Colonist person) {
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
        if (person.role() == Role.GATHER) return "Espera una tarea de recolección accesible";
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
