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
import java.util.Comparator;
import java.util.EnumMap;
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
    private final WorldMap map;
    private final int width, height;
    private final long seed;
    private final LongSupplier allocateId;
    private final Economy economy;
    private final TreeMap<Long, Building> buildings = new TreeMap<>();
    private final TreeMap<Long, Colonist> people = new TreeMap<>();
    private final Map<Role, Integer> professionSlots = new EnumMap<>(Role.class);
    private final Map<Long, Layout> layouts = new HashMap<>();
    private final Set<Cell> walls = new HashSet<>();
    private final Map<Cell, Routes> routes = new HashMap<>();

    Colony(WorldMap map, int width, int height, long seed, ColonySnapshot state, LongSupplier allocateId) {
        this.map = map;
        this.width = width;
        this.height = height;
        this.seed = seed;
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
        professionSlots.putAll(state.professionSlots());
    }

    public ColonySnapshot snapshot() {
        Economy.View resources = economy.view();
        return new ColonySnapshot(resources.trees(), resources.bushes(), resources.piles(),
                resources.stockpiles(), List.copyOf(buildings.values()), List.copyOf(people.values()),
                resources.foodPlots(), professionSlots);
    }

    public boolean assign(long id, Role role) {
        Colonist person = people.get(id);
        if (!professionSlots.isEmpty() || person == null || person.role() == role) return false;
        people.put(id, person.changeRole(role));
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

    private record WorkChoice(Job job, Role profession, int interest, int experience, int distance) {
        private static final Comparator<WorkChoice> ORDER = Comparator.comparingInt(WorkChoice::interest).reversed()
                .thenComparing(Comparator.comparingInt(WorkChoice::experience).reversed())
                .thenComparingInt(WorkChoice::distance);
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

    void tick(long tick) {
        wearOccupiedBuildings();
        people.replaceAll((id, person) -> person.updateNeeds(tick, seed));
        for (Colonist person : people.values()) seekFood(person, tick);
        people.replaceAll((id, person) -> stepAside(seekRest(person)));
        for (Role role : Role.PROFESSIONS) claimWork(role);
        claimWork(Role.FREE);
        people.replaceAll((id, person) -> execute(person));
    }

    private void claimWork(Role role) {
        for (Colonist person : people.values()) {
            Action current = person.job().action();
            if (person.role() != role || (current != Action.IDLE && current != Action.SHELTER)) continue;
            Job job = chooseWork(person);
            if (job == null) job = idleJob(person);
            if (!job.equals(person.job())) people.put(person.id(), person.assign(job));
        }
    }

    private void seekFood(Colonist person, long tick) {
        if (!needsMeal(person)) return;
        Routes access = routesFrom(person.position());
        Cell meal = economy.meal(person, access::distance);
        if (meal == null) return;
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
        RationDecision decision = RationDecision.evaluate(tick, seed, person, other, meal);
        person = person.withScarcity(person.scarcity().withDecision(decision));
        people.put(person.id(), person);
        reserveMeal(decision.status() == RationDecision.Status.PENDING ? other : person, meal);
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
        if (hasFoodPickup(person)) return null;
        for (Colonist other : people.tailMap(person.id(), false).values()) {
            if (needsMeal(other) && !hasFoodPickup(other)
                    && economy.isOnlyFreeRation(meal, access::distance)
                    && economy.isOnlyFreeRation(meal, routesFrom(other.position())::distance)) return other;
        }
        return null;
    }

    private static boolean needsMeal(Colonist person) {
        return person.hunger() >= HUNGER_CRITICAL && person.job().action() != Action.EAT;
    }

    private static boolean hasFoodPickup(Colonist person) {
        return person.job().action() == Action.PICK_UP && person.job().resource() == Resource.FOOD;
    }

    private void reserveMeal(Colonist person, Cell meal) {
        people.put(person.id(), person.pauseFor(new Job(Action.EAT, 0, null, meal, 1, Resource.FOOD)));
    }

    private Colonist seekRest(Colonist person) {
        if (person.inBed() && walkable(person.position())) {
            return person.withFatigue(Math.max(0, person.fatigue() - REST_RECOVERY));
        }
        person = person.withFatigue(Math.min(MAX_FATIGUE, person.fatigue() + 1));
        if (person.fatigue() < FATIGUE_REST_THRESHOLD || person.job().action().interruptsWork()) return person;
        Job rest = restJob(person);
        return rest == null ? person : person.pauseFor(rest);
    }

    private Job restJob(Colonist person) {
        Routes access = routesFrom(person.position());
        Job best = null;
        for (Building site : buildings.values()) {
            if (!site.complete() || site.type() != BuildingType.CABIN) continue;
            Cell bed = availableStand(person, access, site);
            if (bed != null) best = closer(best, new Job(Action.REST, site.id(), null, bed, 0), access);
        }
        return best;
    }

    private Colonist stepAside(Colonist person) {
        if (person.job().action().interruptsWork() || person.job().action() == Action.MOVE) return person;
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

    private Job chooseWork(Colonist person) {
        Routes access = routesFrom(person.position());
        Role own = person.role();
        Job ownWork = own == Role.FREE ? null : availableWork(person, own, access);
        Map<Role, ProfessionInterest> interests = person.professionInterests(seed);
        int boldness = person.boldness(seed);
        int requiredGap = boldness <= 1 ? 3 : boldness == 2 ? 2 : 1;
        int minimumToDeviate = ownWork == null ? 0 : interests.get(own).ordinal() + requiredGap;

        WorkChoice best = null;
        for (Role profession : Role.PROFESSIONS) {
            int interest = interests.get(profession).ordinal();
            if (profession != own && interest < minimumToDeviate) continue;
            Job job = profession == own ? ownWork : availableWork(person, profession, access);
            if (job == null) continue;
            var candidate = new WorkChoice(job, profession, interest, person.experienceIn(profession),
                    access.distance(job.nextGoal()));
            if (best == null || WorkChoice.ORDER.compare(candidate, best) < 0) best = candidate;
        }
        if (best == null) return null;
        JobReason reason;
        if (own == Role.FREE) reason = JobReason.AVAILABLE_WORK;
        else if (best.profession() == own) reason = JobReason.OWN_PROFESSION;
        else reason = ownWork == null ? JobReason.HELPING : JobReason.PREFERRED_WORK;
        return best.job().withReason(reason);
    }

    private Job availableWork(Colonist person, Role profession, Routes access) {
        if (person.cargo() > 0 && profession != Role.HAUL && profession != Role.BUILD) return null;
        Job best = switch (profession) {
            case GATHER, FARM -> economy.harvestJob(person, access::distance, cell -> harvestProfession(cell) == profession);
            case LUMBER -> economy.chopJob(person, access::distance, 0);
            case HAUL -> economy.storageJob(person, access::distance);
            case BUILD, FREE -> null;
        };
        Job siteWork = null;
        Job repairWork = null;
        for (Building site : buildings.values()) {
            if (site.complete() && !site.needsRepair()) continue;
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
                && layouts.get(underfoot.id()).walls().contains(person.position())) {
            return new Job(Action.MOVE, 0, null, layouts.get(underfoot.id()).door(), 0);
        }
        if (person.cargo() > 0) {
            Job drop = economy.putDownCargo(person, access::distance);
            return drop.action() == Action.IDLE ? drop : drop.withReason(JobReason.SECURE_CARGO);
        }
        for (Building site : buildings.values()) {
            if (!site.complete() || site.type() != BuildingType.CABIN) continue;
            Cell stand = availableStand(person, access, site);
            if (stand != null) return new Job(Action.SHELTER, site.id(), null, stand, 0);
        }
        return Job.IDLE;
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

    private Job clearanceJob(Colonist person, Routes access, Building site, Role profession) {
        Layout layout = layouts.get(site.id());
        if (profession == Role.LUMBER) {
            List<Cell> treeCells = new ArrayList<>(layout.footprint());
            treeCells.add(layout.approach());
            return economy.chopJob(person, access::distance, site.id(), treeCells);
        }
        Job best = null;
        if (profession == Role.HAUL) {
            Cell stand = availableStand(person, access, site);
            int woodNeeded = unreservedWoodNeeded(person, site);
            for (Cell cell : layout.footprint()) {
                best = closer(best, economy.clearPile(person, access::distance, cell, stand, site.id(), woodNeeded), access);
            }
        } else {
            for (Cell cell : layout.footprint()) {
                if (harvestProfession(cell) == profession && access.distance(cell) >= 0
                        && economy.canHarvest(person, cell, true)) {
                    best = closer(best, new Job(Action.HARVEST, site.id(), null, cell, 0), access);
                }
            }
        }
        return best;
    }

    private Job siteJob(Colonist person, Routes access, Building site, Role profession) {
        Cell stand = availableStand(person, access, site);
        if (stand == null) return null;
        if (profession == Role.HAUL) {
            return economy.transferJob(person, access::distance, stand, site.id(), Resource.WOOD,
                    unreservedWoodNeeded(person, site), 3);
        }
        boolean ready = site.progress() < site.suppliedWork()
                && (site.progress() + 1 < site.workNeeded() || !siteNeedsClearing(site.id()));
        return ready ? new Job(Action.WORK, site.id(), null, stand, 0) : null;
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
        Routes access = routesFrom(person.position());
        if (!reachable(job, access)) {
            if (job.action() == Action.EAT) person = resolveSharing(person, false);
            if (job.action().interruptsWork()) return resumePausedJob(person, access);
            return person.assign(Job.IDLE).learnFrom(job, seed, -1);
        }
        if (job.action() == Action.CHOP && job.buildingId() != 0
                && !needsConstructionFelling(person, job, access)) {
            return person.assign(Job.IDLE);
        }
        if (!person.position().equals(job.nextGoal())) {
            return person.move(access.step(job.nextGoal()));
        }
        return switch (job.action()) {
            case SHELTER -> person;
            case REST -> person.fatigue() == 0 ? resumePausedJob(person, access) : person;
            case CHOP -> {
                if (!economy.chop(job.source(), person.id())) yield person;
                navigationChanged();
                yield person.assign(Job.IDLE).gainExperience(Role.LUMBER, TREE_WOOD).learnFrom(job, seed, 1);
            }
            case HARVEST -> {
                Role profession = harvestProfession(job.destination());
                int units = economy.harvest(job.destination(), person.id(), job.buildingId() != 0);
                if (units < 0) yield person;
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
                yield resumePausedJob(resolveSharing(person.finishMeal(), true), access);
            }
            case WORK -> work(person);
            case MOVE, IDLE -> person.assign(Job.IDLE);
        };
    }

    private Colonist resolveSharing(Colonist eater, boolean ate) {
        for (Colonist giver : people.values()) {
            RationDecision decision = giver.scarcity().lastDecision();
            if (decision != null && decision.status() == RationDecision.Status.PENDING
                    && decision.otherId() == eater.id() && decision.ration().equals(eater.job().destination())) {
                Colonist resolved = giver.withScarcity(giver.scarcity().withDecision(decision.resolveShare(ate)));
                people.put(giver.id(), ate ? resolved.learnFromSharing(seed) : resolved);
                return ate ? eater.withScarcity(eater.scarcity().receiveShare(giver.id())) : eater;
            }
        }
        return eater;
    }

    private static boolean reachable(Job job, Routes access) {
        return access.distance(job.destination()) >= 0
                && (job.action() != Action.PICK_UP || access.distance(job.source()) >= 0);
    }

    private Colonist resumePausedJob(Colonist person, Routes access) {
        Job paused = person.pausedJob();
        Job next = Job.IDLE;
        if (canReserveAgain(person, paused)) {
            if (!reachable(paused, access)) {
                person = person.learnFrom(paused, seed, -1);
            } else if (paused.action() != Action.CHOP || paused.buildingId() == 0
                    || needsConstructionFelling(person, paused, access)) {
                next = paused;
            }
        }
        return person.assign(next);
    }

    private boolean canReserveAgain(Colonist person, Job job) {
        Building site = buildings.get(job.buildingId());
        if (job.buildingId() != 0 && site == null) return false;
        return switch (job.action()) {
            case CHOP -> economy.canFell(person, job.source(), job.buildingId())
                    && !economy.reservedStand(person, job.destination());
            case HARVEST -> economy.canHarvest(person, job.destination(), site != null);
            case PICK_UP -> person.cargo() == 0
                    && economy.availableUnits(job.source(), job.resource(), person.id()) >= job.units()
                    && hasDeliverySpace(person, job, site);
            case DELIVER -> person.cargoType() == job.resource() && person.cargo() >= job.units()
                    && hasDeliverySpace(person, job, site);
            case WORK -> site != null && site.progress() < site.suppliedWork()
                    && !economy.reservedStand(person, job.destination());
            case SHELTER -> site != null && site.complete() && !economy.reservedStand(person, job.destination());
            case MOVE -> true;
            case IDLE, EAT, REST -> false;
        };
    }

    private boolean hasDeliverySpace(Colonist person, Job job, Building site) {
        if (site == null) return economy.storageSpace(job.destination(), job.resource(), person.id()) >= job.units();
        return (!site.complete() || site.needsRepair())
                && unreservedWoodNeeded(person, site) >= job.units()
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
        Colonist experienced = person.gainExperience(Role.BUILD, 1);
        return next.progress() >= next.suppliedWork()
                ? experienced.assign(Job.IDLE).learnFrom(person.job(), seed, 1) : experienced;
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
            case PICK_UP -> "Buscando " + job.units() + " de " + job.resource().label;
            case DELIVER -> "Llevando " + job.units() + " de " + job.resource().label + " · " + target;
            case EAT -> "Yendo a comer";
            case REST -> person.inBed() ? "Durmiendo" : "Yendo a dormir";
            case WORK -> (site.complete() ? "Reparando " : "Construyendo ") + target;
            case MOVE -> "Despejando la obra";
            case SHELTER ->
                    person.position().equals(job.destination())
                            ? "En la cabaña · " + waiting(person)
                            : "Volviendo a la cabaña";
            case IDLE -> waiting(person);
        };
        boolean lacksFood = person.hunger() >= HUNGER_CRITICAL && job.action() != Action.EAT;
        boolean lacksBed = person.fatigue() >= FATIGUE_REST_THRESHOLD && !job.action().interruptsWork()
                && restJob(person) == null;
        return new Activity(activity, choiceReason(job), lacksFood, lacksBed);
    }

    private String choiceReason(Job job) {
        String verb = switch (job.action()) {
            case CHOP -> "talar";
            case HARVEST -> harvestProfession(job.destination()) == Role.FARM ? "cosechar" : "recolectar";
            case PICK_UP, DELIVER -> "transportar";
            case WORK -> buildings.get(job.buildingId()).complete() ? "reparar" : "construir";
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
        };
    }

    private String waiting(Colonist person) {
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
