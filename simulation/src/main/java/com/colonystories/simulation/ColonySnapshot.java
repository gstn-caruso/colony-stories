package com.colonystories.simulation;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Rock;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.Tree;
import static com.colonystories.economy.internal.Economy.*;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public record ColonySnapshot(
        Map<Cell, Tree> trees,
        Map<Cell, Bush> bushes,
        Map<Cell, ItemStack> piles,
        Map<Cell, Stockpile> stockpiles,
        List<Building> buildings,
        List<Colonist> colonists,
        Map<Cell, FoodPlot> foodPlots,
        Map<Role, Integer> professionSlots,
        Map<Cell, Rock> rocks,
        Map<Long, DoorState> doors,
        Map<Long, Integer> dismantling,
        List<PendingReturn> pendingReturns,
        Map<Long, NavigationSnapshot> navigation) {
    public static final int FULL_CONDITION = 10_000, REPAIR_WOOD = 2, REPAIR_WORK = 16;
    public static final int HUNGER_CRITICAL = 360, MAX_HUNGER = 600, MAX_HEALTH = 100;
    public static final int FATIGUE_REST_THRESHOLD = 90, MAX_FATIGUE = 120, REST_RECOVERY = 6;

    public ColonySnapshot(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, List<Building> buildings, List<Colonist> colonists) {
        this(trees, bushes, piles, stockpiles, buildings, colonists, Map.of());
    }

    public ColonySnapshot(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, List<Building> buildings, List<Colonist> colonists,
            Map<Cell, FoodPlot> foodPlots) {
        this(trees, bushes, piles, stockpiles, buildings, colonists, foodPlots, Map.of());
    }

    public ColonySnapshot(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, List<Building> buildings, List<Colonist> colonists,
            Map<Cell, FoodPlot> foodPlots, Map<Role, Integer> professionSlots) {
        this(trees, bushes, piles, stockpiles, buildings, colonists, foodPlots, professionSlots,
                Map.of(), legacyDoors(buildings), Map.of(), List.of());
    }

    public ColonySnapshot(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, List<Building> buildings, List<Colonist> colonists,
            Map<Cell, FoodPlot> foodPlots, Map<Role, Integer> professionSlots, Map<Cell, Rock> rocks,
            Map<Long, DoorState> doors, Map<Long, Integer> dismantling, List<PendingReturn> pendingReturns) {
        this(trees, bushes, piles, stockpiles, buildings, colonists, foodPlots, professionSlots,
                rocks, doors, dismantling, pendingReturns, Map.of());
    }

    private static Map<Long, DoorState> legacyDoors(List<Building> buildings) {
        Map<Long, DoorState> doors = new TreeMap<>();
        for (Building site : buildings) {
            if (site.complete() && site.layout().door() != null) doors.put(site.id(), DoorState.HELD_OPEN);
        }
        return doors;
    }

    public ColonySnapshot {
        trees = Collections.unmodifiableMap(new TreeMap<>(trees));
        bushes = Collections.unmodifiableMap(new TreeMap<>(bushes));
        piles = Collections.unmodifiableMap(new TreeMap<>(piles));
        stockpiles = Collections.unmodifiableMap(new TreeMap<>(stockpiles));
        buildings = List.copyOf(buildings);
        colonists = List.copyOf(colonists);
        foodPlots = Collections.unmodifiableMap(new TreeMap<>(foodPlots));
        professionSlots = Map.copyOf(professionSlots);
        rocks = Collections.unmodifiableMap(new TreeMap<>(rocks));
        doors = Collections.unmodifiableMap(new TreeMap<>(doors));
        dismantling = Collections.unmodifiableMap(new TreeMap<>(dismantling));
        pendingReturns = List.copyOf(pendingReturns);
        navigation = Map.copyOf(navigation);
        validateProfessionCounts(professionSlots);
        if (!professionSlots.isEmpty()) {
            for (Role role : Role.PROFESSIONS) {
                int occupied = occupiedSlots(colonists, role);
                if (occupied > professionSlots.getOrDefault(role, 0)) {
                    throw new IllegalArgumentException("Hay más colonos que puestos de " + role.label);
                }
            }
        }
    }

    public int occupiedSlots(Role role) {
        return occupiedSlots(colonists, role);
    }

    public int slots(Role role) {
        return professionSlots.isEmpty() ? occupiedSlots(role) : professionSlots.getOrDefault(role, 0);
    }

    private static int occupiedSlots(List<Colonist> colonists, Role role) {
        return (int) colonists.stream().filter(person -> person.role() == role).count();
    }

    private static void validateProfessionCounts(Map<Role, Integer> counts) {
        for (var entry : counts.entrySet()) {
            if (entry.getKey() == Role.FREE || entry.getValue() <= 0) {
                throw new IllegalArgumentException("Cantidad inválida para el oficio " + entry.getKey().label);
            }
        }
    }

    public int unitsAt(Cell cell, Resource resource) {
        ItemStack pile = piles.get(cell);
        return pile != null && pile.resource() == resource ? pile.units() : 0;
    }

    /** Check cross-entity references once at the save/load boundary, outside the tick loop. */
    public void validate(MapSnapshot map, long nextId, long tick) {
        if (colonists.size() != 2) throw new IllegalArgumentException("Se esperaban dos colonos");
        Set<Long> ids = new HashSet<>();
        Set<Cell> occupied = new HashSet<>();
        Set<Cell> floors = new HashSet<>();
        Set<Cell> activeWorks = new HashSet<>();
        Set<Cell> finishedFootprints = new HashSet<>();
        Map<Long, Building> sites = new HashMap<>();
        Set<Cell> coops = new HashSet<>();
        for (Cell cell : trees.keySet()) checkCell(map, cell);
        for (Cell cell : bushes.keySet()) {
            checkCell(map, cell);
            if (trees.containsKey(cell)) throw new IllegalArgumentException("Arbusto superpuesto");
        }
        for (Cell cell : piles.keySet()) checkCell(map, cell);
        for (Cell cell : stockpiles.keySet()) checkCell(map, cell);
        for (Cell cell : rocks.keySet()) {
            checkCell(map, cell);
            if (trees.containsKey(cell) || bushes.containsKey(cell) || stockpiles.containsKey(cell)
                    || foodPlots.containsKey(cell)) throw new IllegalArgumentException("Roca superpuesta");
        }
        for (PendingReturn pending : pendingReturns) checkCell(map, pending.anchor());
        Set<Long> doorIds = new HashSet<>();
        for (Building site : buildings) {
            checkId(ids, site.id(), nextId);
            sites.put(site.id(), site);
            if (site.complete() && site.layout().door() != null) doorIds.add(site.id());
            Integer dismantleProgress = dismantling.get(site.id());
            if (dismantleProgress != null && (!site.complete() || dismantleProgress < 0
                    || dismantleProgress > site.type().dismantleWork())) {
                throw new IllegalArgumentException("Desmontaje inválido");
            }
            if (site.complete() && site.type() == BuildingType.COOP) coops.add(site.layout().inside().getFirst());
            for (Cell cell : site.layout().footprint()) {
                checkCell(map, cell);
                if (!(site.type().isFloor() ? floors : occupied).add(cell))
                    throw new IllegalArgumentException("Edificios superpuestos");
                if (site.complete() && !site.type().isFloor()) finishedFootprints.add(cell);
                if ((!site.complete() || dismantleProgress != null || site.delivered() > 0)
                        && !activeWorks.add(cell)) throw new IllegalArgumentException("Obras superpuestas");
                if (site.complete() && rocks.containsKey(cell)) throw new IllegalArgumentException("Roca superpuesta");
            }
        }
        if (!doorIds.equals(doors.keySet()) || !sites.keySet().containsAll(dismantling.keySet()))
            throw new IllegalArgumentException("Puerta o desmontaje sin edificio");
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            checkCell(map, cell);
            FoodPlot plot = Objects.requireNonNull(entry.getValue());
            if (trees.containsKey(cell) || bushes.containsKey(cell) || stockpiles.containsKey(cell)
                    || (plot.kind() == FoodPlot.Kind.COOP ? !coops.remove(cell) : finishedFootprints.contains(cell))) {
                throw new IllegalArgumentException("Parcela superpuesta o gallinero inválido");
            }
        }
        if (!coops.isEmpty()) throw new IllegalArgumentException("Faltan los nidos del gallinero");

        Map<Cell, Integer> pickups = new HashMap<>();
        Map<Long, Integer> deliveries = new HashMap<>();
        Set<Cell> felling = new HashSet<>();
        Set<Cell> harvesting = new HashSet<>();
        Set<Cell> quarrying = new HashSet<>();
        Map<Cell, Action> reservedStands = new HashMap<>();
        Map<Long, Colonist> peopleById = new HashMap<>();
        for (Colonist person : colonists) {
            checkId(ids, person.id(), nextId);
            peopleById.put(person.id(), person);
            checkCell(map, person.position());
            Job job = person.job();
            checkJobCells(map, job);
            checkJobCells(map, person.pausedJob());
            // Storage jobs can share a destination. A bed needs an exclusive reservation.
            if (job.action() != Action.IDLE && job.action() != Action.EAT) {
                Action other = reservedStands.putIfAbsent(job.destination(), job.action());
                if (other != null && (other == Action.REST || job.action() == Action.REST)) {
                    throw new IllegalArgumentException("Plaza de descanso reservada dos veces");
                }
            }
            if ((job.transfers() && job.buildingId() != 0) || job.action() == Action.WORK
                    || job.action() == Action.SHELTER || job.action() == Action.DISMANTLE) {
                Building target = sites.get(job.buildingId());
                if (target == null) throw new IllegalArgumentException("Destino de obra inválido");
                List<Cell> stands = switch (job.action()) {
                    case SHELTER -> target.layout().inside();
                    case DISMANTLE -> target.layout().outsideStands();
                    default -> target.layout().workStands();
                };
                if (!stands.contains(job.destination())) {
                    throw new IllegalArgumentException("Destino de obra inválido");
                }
                int incoming = deliveries.merge(target.id(), job.units(), Integer::sum);
                if (incoming + target.delivered() > target.cost()
                        || (job.transfers() && job.resource() != target.material())
                        || ((job.action() == Action.DISMANTLE) != dismantling.containsKey(target.id())))
                    throw new IllegalArgumentException("Entrega duplicada");
            }
            switch (job.action()) {
                case CHOP -> {
                    Tree tree = trees.get(job.source());
                    Building construction = sites.get(job.buildingId());
                    if (tree == null || !felling.add(job.source())
                            || (job.buildingId() == 0 ? !tree.marked()
                                    : construction == null || construction.complete())) {
                        throw new IllegalArgumentException("Reserva de tala inválida");
                    }
                }
                case HARVEST -> {
                    Bush bush = bushes.get(job.destination());
                    FoodPlot plot = foodPlots.get(job.destination());
                    Building construction = sites.get(job.buildingId());
                    boolean ready = job.buildingId() == 0
                            ? (bush != null && (bush.marked() || job.reason() == JobReason.EMERGENCY_HARVEST))
                                    || (plot != null && plot.units() > 0)
                            : construction != null && !construction.complete()
                                    && construction.layout().footprint().contains(job.destination())
                                    && (bush != null || plot != null);
                    if (!ready || !harvesting.add(job.destination())) {
                        throw new IllegalArgumentException("Reserva de recolección inválida");
                    }
                }
                case QUARRY -> {
                    Rock rock = rocks.get(job.source());
                    Building site = sites.get(job.buildingId());
                    boolean designated = job.buildingId() == 0 ? rock != null && rock.marked()
                            : site != null && !site.complete() && site.layout().needsClearingAt(job.source());
                    if (rock == null || !designated || !quarrying.add(job.source())
                            || !job.source().neighbors().contains(job.destination()))
                        throw new IllegalArgumentException("Reserva de extracción inválida");
                }
                case PICK_UP -> {
                    int reserved = pickups.merge(job.source(), job.units(), Integer::sum);
                    if (person.cargo() != 0 || reserved > unitsAt(job.source(), job.resource())) {
                        throw new IllegalArgumentException("La pila no cubre la reserva");
                    }
                }
                case DELIVER -> {
                    if (job.units() > person.cargo() || job.resource() != person.cargoType())
                        throw new IllegalArgumentException("Entrega sin carga");
                }
                case EAT -> {
                    int reserved = pickups.merge(job.destination(), job.units(), Integer::sum);
                    if (reserved > unitsAt(job.destination(), Resource.FOOD)) {
                        throw new IllegalArgumentException("La pila no cubre la reserva de comida");
                    }
                }
                case REST -> {
                    Building bed = sites.get(job.buildingId());
                    if (bed == null || !bed.complete() || !validRestDestination(bed, person, job.destination())) {
                        throw new IllegalArgumentException("Plaza de descanso inválida");
                    }
                }
                default -> {}
            }
        }
        for (Colonist person : colonists) {
            validateScarcity(person, peopleById, map, tick);
            validateMind(person, peopleById, map, tick);
        }
        for (var entry : navigation.entrySet()) validateNavigation(peopleById.get(entry.getKey()), entry.getValue(), map);
        for (Building site : buildings) {
            if (site.ownerId() != 0 && !peopleById.containsKey(site.ownerId())) {
                throw new IllegalArgumentException("Dueño de cama desconocido");
            }
        }
    }

    private static void validateNavigation(Colonist person, NavigationSnapshot state, MapSnapshot map) {
        if (person == null || (person.job().action() != Action.IDLE && !state.goal().equals(person.job().nextGoal()))
                || state.goal().equals(person.position())) {
            throw new IllegalArgumentException("Destino de navegación inválido");
        }
        checkCell(map, state.goal());
        Cell previous = person.position();
        Set<Cell> steps = new HashSet<>();
        steps.add(previous);
        for (Cell step : state.route()) {
            checkCell(map, step);
            if (step.distanceTo(previous) != 1 || !steps.add(step)) {
                throw new IllegalArgumentException("Paso de navegación inválido");
            }
            previous = step;
        }
        if (state.search().isEmpty()) return;
        var origin = state.search().getFirst();
        if (!origin.cell().equals(person.position()) || origin.previous() != null || !origin.explored()
                || state.search().stream().allMatch(NavigationSnapshot.Visit::explored)) {
            throw new IllegalArgumentException("Búsqueda de navegación inválida");
        }
        Map<Cell, NavigationSnapshot.Visit> visits = new HashMap<>();
        for (var visit : state.search()) {
            checkCell(map, visit.cell());
            if (visits.put(visit.cell(), visit) != null || (visit.explored() && visit.cell().equals(state.goal()))) {
                throw new IllegalArgumentException("Visita de navegación duplicada o terminada");
            }
        }
        for (var visit : state.search().subList(1, state.search().size())) {
            var parent = visits.get(visit.previous());
            if (parent == null || !parent.explored() || visit.cell().distanceTo(parent.cell()) != 1
                    || visit.ticks() <= parent.ticks() || visit.ticks() - parent.ticks() > 3) {
                throw new IllegalArgumentException("Origen de visita de navegación inválido");
            }
        }
    }

    private static boolean validRestDestination(Building bed, Colonist person, Cell destination) {
        return switch (bed.type()) {
            case CABIN -> bed.layout().inside().contains(destination);
            case BED -> (bed.ownerId() == 0 || bed.ownerId() == person.id())
                    && bed.layout().footprint().getFirst().equals(destination);
            default -> false;
        };
    }

    private static void validateScarcity(Colonist person, Map<Long, Colonist> people, MapSnapshot map, long tick) {
        ScarcityMemory memory = person.scarcity();
        if (!memory.maximumHungerTicks().isEmpty() && memory.maximumHungerTicks().getLast() > tick) {
            throw new IllegalArgumentException("Recuerdo de hambre posterior a la partida");
        }
        for (long giver : memory.sharesReceived().keySet()) {
            if (giver == person.id() || !people.containsKey(giver)) {
                throw new IllegalArgumentException("Donante de ración inválido");
            }
        }
        RationDecision decision = memory.lastDecision();
        if (decision == null) return;
        checkCell(map, decision.ration());
        Colonist other = people.get(decision.otherId());
        if (decision.tick() > tick || other == null || other.id() == person.id()) {
            throw new IllegalArgumentException("Decisión sobre la última ración inválida");
        }
        if (decision.status() == RationDecision.Status.PENDING
                && (other.job().action() != Action.EAT || !other.job().destination().equals(decision.ration()))) {
            throw new IllegalArgumentException("Cesión pendiente sin reserva de comida");
        }
    }

    private static void checkJobCells(MapSnapshot map, Job job) {
        if (job.destination() != null) checkCell(map, job.destination());
        if (job.source() != null) checkCell(map, job.source());
    }

    private static void validateMind(Colonist person, Map<Long, Colonist> people, MapSnapshot map, long tick) {
        MindState mind = person.mind();
        for (var memory : mind.food()) {
            checkCell(map, memory.cell());
            if (memory.seenTick() > tick) throw new IllegalArgumentException("Recuerdo posterior a la partida");
        }
        checkJobCells(map, mind.duty().postponed());
        var dynamics = mind.dynamics();
        if (dynamics.substitutionTarget() != null) {
            checkCell(map, dynamics.substitutionTarget());
            if (!mind.isSubstitute(person.job()) && !mind.isSubstitute(person.pausedJob())) {
                throw new IllegalArgumentException("Formación sustitutiva sin trabajo asociado");
            }
        }
        long figure = dynamics.identificationFigure();
        RationDecision meal = person.scarcity().lastDecision();
        if (mind.solidarityGuiltTick() > tick || mind.duty().guiltTick() > tick
                || dynamics.repressionTick() > tick || dynamics.identificationTick() > tick
                || (figure > 0 && (figure == person.id() || !people.containsKey(figure)
                        || person.scarcity().sharesReceived().getOrDefault(figure, 0) < 2))
                || after(mind.ration(), tick) || after(mind.work(), tick) || after(mind.rest(), tick)
                || (mind.keptMealTick() != 0 && (meal == null || meal.status() != RationDecision.Status.KEPT
                        || meal.tick() != mind.keptMealTick() || person.job().action() != Action.EAT
                        || !meal.ration().equals(person.job().destination())))
                || (mind.duty().resting() && !person.inBed())) {
            throw new IllegalArgumentException("Estado mental incompatible con la partida");
        }
    }

    private static boolean after(MindState.Trace trace, long tick) {
        return trace != null && trace.tick() > tick;
    }

    private static void checkCell(MapSnapshot map, Cell cell) {
        if (!map.contains(cell.x(), cell.y()))
            throw new IllegalArgumentException("Entidad fuera del mapa");
    }

    private static void checkId(Set<Long> ids, long id, long nextId) {
        if (id >= nextId || !ids.add(id))
            throw new IllegalArgumentException("ID de entidad inconsistente");
    }

    public enum Role {
        FREE("Sin oficio fijo"),
        GATHER("Recolección"),
        HAUL("Transporte"),
        LUMBER("Tala"),
        FARM("Agricultura"),
        BUILD("Construcción");

        public static final List<Role> PROFESSIONS = List.of(GATHER, LUMBER, FARM, HAUL, BUILD);
        public final String label;

        Role(String label) {
            this.label = label;
        }
    }

    public enum ProfessionInterest {
        DISLIKES("No le gusta"),
        INDIFFERENT("Le da igual"),
        LIKES("Le gusta"),
        PASSIONATE("Le apasiona");

        public final String label;

        ProfessionInterest(String label) {
            this.label = label;
        }

        private static ProfessionInterest fromRoll(int roll) {
            if (roll < 18) return DISLIKES;
            if (roll < 50) return INDIFFERENT;
            if (roll < 90) return LIKES;
            return PASSIONATE;
        }
    }

    public enum Action {
        IDLE,
        CHOP,
        HARVEST,
        PICK_UP,
        DELIVER,
        EAT,
        REST,
        WORK,
        SHELTER,
        MOVE,
        QUARRY,
        DISMANTLE;

        boolean interruptsWork() {
            return this == EAT || this == REST;
        }
    }

    public enum JobReason {
        NONE,
        ONGOING_WORK,
        OWN_PROFESSION,
        PREFERRED_WORK,
        HELPING,
        AVAILABLE_WORK,
        CRITICAL_HUNGER,
        FATIGUE,
        CLEAR_PATH,
        SHELTER,
        SECURE_CARGO,
        EMERGENCY_HARVEST;

        boolean outsideProfession() {
            return this == PREFERRED_WORK || this == HELPING;
        }

        boolean chosenWork() {
            return this == OWN_PROFESSION || this == AVAILABLE_WORK || outsideProfession();
        }
    }

    /**
     * destination is the reserved stand, bed or storage cell. source is the tree or the reserved pile.
     * A felling or harvest job can reference the construction that requested the work.
     */
    public record Job(Action action, long buildingId, Cell source, Cell destination, int units,
            Resource resource, JobReason reason) {
        public static final Job IDLE = new Job(Action.IDLE, 0, null, null, 0);

        public Job(Action action, long buildingId, Cell source, Cell destination, int units) {
            this(action, buildingId, source, destination, units, units == 0 ? null : Resource.WOOD);
        }

        public Job(Action action, long buildingId, Cell source, Cell destination, int units, Resource resource) {
            this(action, buildingId, source, destination, units, resource, switch (action) {
                case IDLE -> JobReason.NONE;
                case EAT -> JobReason.CRITICAL_HUNGER;
                case REST -> JobReason.FATIGUE;
                case MOVE -> JobReason.CLEAR_PATH;
                case SHELTER -> JobReason.SHELTER;
                default -> JobReason.ONGOING_WORK;
            });
        }

        public Job {
            Objects.requireNonNull(action);
            Objects.requireNonNull(reason);
            boolean usesResource = action == Action.PICK_UP || action == Action.DELIVER || action == Action.EAT;
            boolean usesBuilding = action == Action.CHOP || action == Action.HARVEST || action == Action.PICK_UP
                    || action == Action.DELIVER || action == Action.WORK || action == Action.SHELTER
                    || action == Action.REST || action == Action.QUARRY || action == Action.DISMANTLE;
            if ((action == Action.IDLE) != (destination == null)
                    || (action == Action.IDLE) != (reason == JobReason.NONE)
                    || (reason == JobReason.EMERGENCY_HARVEST && (action != Action.HARVEST || buildingId != 0))
                    || ((action == Action.PICK_UP || action == Action.CHOP || action == Action.QUARRY) != (source != null))
                    || buildingId < 0 || (!usesBuilding && buildingId != 0)
                    || ((action == Action.REST || action == Action.DISMANTLE) && buildingId == 0)
                    || units < 0
                    || units > CARRY_LIMIT
                    || usesResource != (units > 0)
                    || usesResource != (resource != null)
                    || (action == Action.EAT && (units != 1 || resource != Resource.FOOD))) {
                throw new IllegalArgumentException("Reserva inválida");
            }
        }

        Cell nextGoal() {
            return action == Action.PICK_UP ? source : destination;
        }

        boolean transfers() {
            return action == Action.PICK_UP || action == Action.DELIVER;
        }

        Job withReason(JobReason choice) {
            return new Job(action, buildingId, source, destination, units, resource, choice);
        }
    }

    public record Colonist(long id, String name, Cell position, Role role, Resource cargoType,
            int cargo, Job job, int hunger, int health, Job pausedJob, Map<Role, Integer> experience,
            int boldnessAdjustment, int fatigue, ScarcityMemory scarcity, MindState mind) {
        private static final int EXPERIENCE_PER_LEVEL = 20;

        public Colonist(long id, String name, Cell position, Role role, int cargo, Job job) {
            this(id, name, position, role, cargo == 0 ? null : Resource.WOOD, cargo, job, 0,
                    MAX_HEALTH, Job.IDLE);
        }

        public Colonist(long id, String name, Cell position, Role role, Resource cargoType, int cargo,
                Job job, int hunger, int health, Job pausedJob) {
            this(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, Map.of());
        }

        public Colonist(long id, String name, Cell position, Role role, Resource cargoType, int cargo,
                Job job, int hunger, int health, Job pausedJob, Map<Role, Integer> experience) {
            this(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience, 0);
        }

        public Colonist(long id, String name, Cell position, Role role, Resource cargoType, int cargo,
                Job job, int hunger, int health, Job pausedJob, Map<Role, Integer> experience, int boldnessAdjustment) {
            this(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, 0);
        }

        public Colonist(long id, String name, Cell position, Role role, Resource cargoType, int cargo,
                Job job, int hunger, int health, Job pausedJob, Map<Role, Integer> experience, int boldnessAdjustment,
                int fatigue) {
            this(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, ScarcityMemory.EMPTY);
        }

        public Colonist(long id, String name, Cell position, Role role, Resource cargoType, int cargo,
                Job job, int hunger, int health, Job pausedJob, Map<Role, Integer> experience, int boldnessAdjustment,
                int fatigue, ScarcityMemory scarcity) {
            this(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, scarcity, MindState.EMPTY);
        }

        public Colonist {
            Objects.requireNonNull(name);
            Objects.requireNonNull(position);
            Objects.requireNonNull(role);
            Objects.requireNonNull(job);
            Objects.requireNonNull(pausedJob);
            Objects.requireNonNull(scarcity);
            Objects.requireNonNull(mind);
            experience = Map.copyOf(experience);
            validateProfessionCounts(experience);
            if (id < 1 || cargo < 0 || cargo > CARRY_LIMIT || (cargo == 0) != (cargoType == null)
                    || hunger < 0 || hunger > MAX_HUNGER || health < 0 || health > MAX_HEALTH
                    || fatigue < 0 || fatigue > MAX_FATIGUE
                    || boldnessAdjustment < -3 || boldnessAdjustment > 3
                    || pausedJob.action().interruptsWork()
                    || (!job.action().interruptsWork() && pausedJob.action() != Action.IDLE)) {
                throw new IllegalArgumentException("Colono inválido");
            }
        }

        public Map<Role, ProfessionInterest> professionInterests(long seed) {
            Map<Role, ProfessionInterest> interests = new EnumMap<>(Role.class);
            StatefulRandom random = new StatefulRandom(seed ^ id);
            for (Role profession : Role.PROFESSIONS) {
                interests.put(profession, ProfessionInterest.fromRoll(random.nextInt(100)));
            }
            return Map.copyOf(interests);
        }

        public int experienceIn(Role profession) {
            return experience.getOrDefault(profession, 0);
        }

        public int levelIn(Role profession) {
            return 1 + experienceIn(profession) / EXPERIENCE_PER_LEVEL;
        }

        private int initialBoldness(long seed) {
            // A separate roll keeps existing interests and the world's random sequence unchanged.
            return 1 + new StatefulRandom(seed ^ id ^ 0xD1B54A32D192ED03L).nextInt(3);
        }

        public int boldness(long seed) {
            return Math.clamp(initialBoldness(seed) + boldnessAdjustment, 0, 4);
        }

        public int sharingPredisposition(long seed) {
            return 1 + new StatefulRandom(seed ^ id ^ 0xA0761D6478BD642FL).nextInt(2);
        }

        public int generosity(long seed) {
            return Math.clamp(sharingPredisposition(seed) + scarcity.generosityAdjustment(), 0, 4);
        }

        private int initialDuty(long seed) {
            return 1 + new StatefulRandom(seed ^ id ^ 0x4CF5AD432745937FL).nextInt(2);
        }

        public int duty(long seed) {
            return Math.min(3, initialDuty(seed) + mind.duty().gains());
        }

        int effectiveDuty(long seed, long tick) {
            return Math.min(3, duty(seed) + mind.dutyGuilt(tick));
        }

        private int adjustedGenerosity(long seed, int change) {
            int initial = sharingPredisposition(seed);
            int current = Math.clamp(initial + scarcity.generosityAdjustment(), 0, 4);
            return Math.clamp(current + change, 0, 4) - initial;
        }

        Colonist learnFromSharing(long seed) {
            ScarcityMemory memory = scarcity.withGenerosityAdjustment(adjustedGenerosity(seed, 1));
            return memory == scarcity ? this : withScarcity(memory);
        }

        Colonist receiveShare(long giver, long seed, long tick) {
            ScarcityMemory memory = scarcity.receiveShare(giver);
            if (mind.dynamics().identificationFigure() == 0 && memory.sharesReceived().get(giver) >= 2) {
                memory = memory.withGenerosityAdjustment(adjustedGenerosity(seed, 1));
                return withScarcity(memory).withMind(mind.withIdentification(giver, tick));
            }
            return withScarcity(memory);
        }

        Colonist learnFrom(Job intention, long seed, int change) {
            MindState updatedMind = change > 0 ? mind.completeWork(intention, initialDuty(seed)) : mind;
            if (intention.reason().chosenWork()) {
                updatedMind = updatedMind.note(MindState.Decision.WORK,
                        change > 0 ? "Completó el trabajo." : "Perdió la ruta al trabajo.");
            }
            if (!intention.reason().outsideProfession()) return withMind(updatedMind);
            int initial = initialBoldness(seed);
            int next = Math.clamp(boldness(seed) + change, 0, 4) - initial;
            if (next == boldnessAdjustment) return withMind(updatedMind);
            return new Colonist(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob,
                    experience, next, fatigue, scarcity, updatedMind);
        }

        Colonist gainExperience(Role profession, int points) {
            if (points == 0) return this;
            Map<Role, Integer> next = new EnumMap<>(Role.class);
            next.putAll(experience);
            next.put(profession, (int) Math.min(Integer.MAX_VALUE, (long) experienceIn(profession) + points));
            return new Colonist(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, next,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist assign(Job next) {
            return new Colonist(id, name, position, role, cargoType, cargo, next, hunger, health, Job.IDLE, experience,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist move(Cell cell) {
            return new Colonist(id, name, cell, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist carry(Resource resource, int units, Job next) {
            return new Colonist(id, name, position, role, units == 0 ? null : resource, units,
                    next, hunger, health, Job.IDLE, experience, boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist changeRole(Role next) {
            Job active = job.action().interruptsWork() ? job : Job.IDLE;
            return new Colonist(id, name, position, next, cargoType, cargo, active, hunger, health, Job.IDLE, experience,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist takeProfession(Role next) {
            return new Colonist(id, name, position, next, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist updateNeeds(long tick, long seed) {
            int nextHunger = Math.min(MAX_HUNGER, hunger + 1);
            int nextHealth = health;
            if (nextHunger == MAX_HUNGER) nextHealth = Math.max(0, health - 1);
            else if (nextHunger < HUNGER_CRITICAL) nextHealth = Math.min(MAX_HEALTH, health + 1);
            if (nextHunger == hunger && nextHealth == health) return this;
            ScarcityMemory memory = hunger < MAX_HUNGER && nextHunger == MAX_HUNGER
                    ? scarcity.rememberHunger(tick).withGenerosityAdjustment(adjustedGenerosity(seed, -1)) : scarcity;
            return new Colonist(id, name, position, role, cargoType, cargo, job, nextHunger,
                    nextHealth, pausedJob, experience, boldnessAdjustment, fatigue, memory, mind);
        }

        boolean inBed() {
            return job.action() == Action.REST && position.equals(job.destination());
        }

        Colonist withFatigue(int next) {
            if (next == fatigue) return this;
            return new Colonist(id, name, position, role, cargoType, cargo,
                    job, hunger, health, pausedJob, experience, boldnessAdjustment, next, scarcity, mind);
        }

        Colonist pauseFor(Job interruption) {
            Job previous = job.action().interruptsWork() ? pausedJob : job;
            return new Colonist(id, name, position, role, cargoType, cargo, interruption, hunger, health, previous,
                    experience, boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist finishMeal() {
            return new Colonist(id, name, position, role, cargoType, cargo, job, 0, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, scarcity, mind);
        }

        Colonist withScarcity(ScarcityMemory memory) {
            return new Colonist(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, memory, mind);
        }

        Colonist withMind(MindState next) {
            if (next == mind) return this;
            return new Colonist(id, name, position, role, cargoType, cargo, job, hunger, health, pausedJob, experience,
                    boldnessAdjustment, fatigue, scarcity, next);
        }

        Colonist clearPausedJob() {
            return assign(job);
        }
    }

    public enum DoorState {
        CLOSED, AUTO_OPEN, HELD_OPEN, CLOSING;

        public boolean open() {
            return this != CLOSED;
        }
    }

    public record PendingReturn(Cell anchor, Resource material, int units) {
        public PendingReturn {
            Objects.requireNonNull(anchor);
            Objects.requireNonNull(material);
            if (units <= 0 || units > STACK_LIMIT) throw new IllegalArgumentException("Devolución inválida");
        }
    }

    public record Building(
            long id,
            BuildingType type,
            Cell origin,
            int rotation,
            boolean complete,
            int delivered,
            int progress,
            int condition,
            long ownerId) {
        public Building(long id, BuildingType type, Cell origin, int rotation, boolean complete,
                int delivered, int progress, int condition) {
            this(id, type, origin, rotation, complete, delivered, progress, condition, 0);
        }

        public Building {
            Objects.requireNonNull(type);
            Objects.requireNonNull(origin);
            int cost = complete ? (type.isFloor() ? 0 : REPAIR_WOOD) : type.materialUnits;
            int work = complete ? REPAIR_WORK : type.work;
            if (id < 1
                    || rotation < 0
                    || rotation > 3
                    || delivered < 0
                    || delivered > cost
                    || progress < 0
                    || progress >= work
                    || progress > suppliedWork(type, complete, delivered)
                    || condition < 0
                    || condition > FULL_CONDITION
                    || ownerId < 0
                    || (ownerId != 0 && (type != BuildingType.BED || !complete))) {
                throw new IllegalArgumentException("Edificio inválido");
            }
        }

        public BuildingType.Layout layout() {
            return type.layout(origin, rotation);
        }

        public boolean needsRepair() {
            return complete && !type.isFloor() && condition < FULL_CONDITION * 3 / 4;
        }

        public int cost() {
            return complete ? (type.isFloor() ? 0 : REPAIR_WOOD) : type.materialUnits;
        }

        public Resource material() {
            return complete && !type.isFloor() ? Resource.WOOD : type.material;
        }

        public int workNeeded() {
            return complete ? REPAIR_WORK : type.work;
        }

        public int suppliedWork() {
            return suppliedWork(type, complete, delivered);
        }

        private static int suppliedWork(BuildingType type, boolean complete, int delivered) {
            if (complete) return delivered == REPAIR_WOOD ? REPAIR_WORK : 0;
            return type.work * delivered / type.materialUnits;
        }

        Building receive(int units) {
            return new Building(
                    id, type, origin, rotation, complete, delivered + units, progress, condition, ownerId);
        }

        Building wear(int uses) {
            return new Building(
                    id,
                    type,
                    origin,
                    rotation,
                    true,
                    delivered,
                    progress,
                    Math.max(0, condition - uses),
                    ownerId);
        }

        Building work() {
            if (progress + 1 == workNeeded()) {
                return new Building(id, type, origin, rotation, true, 0, 0, FULL_CONDITION, ownerId);
            }
            return new Building(
                    id, type, origin, rotation, complete, delivered, progress + 1, condition, ownerId);
        }

        Building withOwner(long ownerId) {
            return new Building(id, type, origin, rotation, complete, delivered, progress, condition, ownerId);
        }
    }
}
