package com.colonystories.simulation;

import java.util.Collections;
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
        Map<Cell, FoodPlot> foodPlots) {
    public static final int TREE_WOOD = 6, CHOP_TICKS = 12, CARRY_LIMIT = 4, STACK_LIMIT = 16;
    public static final int FULL_CONDITION = 10_000, REPAIR_WOOD = 2, REPAIR_WORK = 16;
    public static final int HUNGER_CRITICAL = 360, MAX_HUNGER = 600, MAX_HEALTH = 100;

    public ColonySnapshot(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, List<Building> buildings, List<Colonist> colonists) {
        this(trees, bushes, piles, stockpiles, buildings, colonists, Map.of());
    }

    public ColonySnapshot {
        trees = Collections.unmodifiableMap(new TreeMap<>(trees));
        bushes = Collections.unmodifiableMap(new TreeMap<>(bushes));
        piles = Collections.unmodifiableMap(new TreeMap<>(piles));
        stockpiles = Collections.unmodifiableMap(new TreeMap<>(stockpiles));
        buildings = List.copyOf(buildings);
        colonists = List.copyOf(colonists);
        foodPlots = Collections.unmodifiableMap(new TreeMap<>(foodPlots));
    }

    public int unitsAt(Cell cell, Resource resource) {
        ItemStack pile = piles.get(cell);
        return pile != null && pile.resource() == resource ? pile.units() : 0;
    }

    /** Check cross-entity references once at the save/load boundary, outside the tick loop. */
    public void validate(MapSnapshot map, long nextId) {
        if (colonists.size() != 2) throw new IllegalArgumentException("Se esperaban dos colonos");
        Set<Long> ids = new HashSet<>();
        Set<Cell> occupied = new HashSet<>();
        Map<Long, Building> sites = new HashMap<>();
        Set<Cell> coops = new HashSet<>();
        for (Cell cell : trees.keySet()) checkCell(map, cell);
        for (Cell cell : bushes.keySet()) {
            checkCell(map, cell);
            if (trees.containsKey(cell)) throw new IllegalArgumentException("Arbusto superpuesto");
        }
        for (Cell cell : piles.keySet()) checkCell(map, cell);
        for (Cell cell : stockpiles.keySet()) checkCell(map, cell);
        for (Building site : buildings) {
            checkId(ids, site.id(), nextId);
            sites.put(site.id(), site);
            if (site.complete() && site.type() == BuildingType.COOP) coops.add(site.layout().inside().getFirst());
            for (Cell cell : site.layout().footprint()) {
                checkCell(map, cell);
                if (!occupied.add(cell))
                    throw new IllegalArgumentException("Edificios superpuestos");
            }
        }
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            checkCell(map, cell);
            FoodPlot plot = Objects.requireNonNull(entry.getValue());
            if (trees.containsKey(cell) || bushes.containsKey(cell) || stockpiles.containsKey(cell)
                    || (plot.kind() == FoodPlot.Kind.COOP ? !coops.remove(cell) : occupied.contains(cell))) {
                throw new IllegalArgumentException("Parcela superpuesta o gallinero inválido");
            }
        }
        if (!coops.isEmpty()) throw new IllegalArgumentException("Faltan los nidos del gallinero");

        Map<Cell, Integer> pickups = new HashMap<>();
        Map<Long, Integer> deliveries = new HashMap<>();
        Set<Cell> felling = new HashSet<>();
        Set<Cell> harvesting = new HashSet<>();
        for (Colonist person : colonists) {
            checkId(ids, person.id(), nextId);
            checkCell(map, person.position());
            Job job = person.job();
            checkJobCells(map, job);
            checkJobCells(map, person.pausedJob());
            if (job.buildingId() != 0
                    || job.action() == Action.WORK
                    || job.action() == Action.SHELTER) {
                Building target = sites.get(job.buildingId());
                if (target == null || !target.layout().inside().contains(job.destination())) {
                    throw new IllegalArgumentException("Destino de obra inválido");
                }
                int incoming = deliveries.merge(target.id(), job.units(), Integer::sum);
                if (incoming + target.delivered() > target.cost())
                    throw new IllegalArgumentException("Entrega duplicada");
            }
            switch (job.action()) {
                case CHOP -> {
                    Tree tree = trees.get(job.source());
                    if (tree == null || !tree.marked() || !felling.add(job.source())) {
                        throw new IllegalArgumentException("Reserva de tala inválida");
                    }
                }
                case HARVEST -> {
                    Bush bush = bushes.get(job.destination());
                    FoodPlot plot = foodPlots.get(job.destination());
                    boolean ready = (bush != null && bush.marked()) || (plot != null && plot.units() > 0);
                    if (!ready || !harvesting.add(job.destination())) {
                        throw new IllegalArgumentException("Reserva de recolección inválida");
                    }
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
                default -> {}
            }
        }
    }

    private static void checkJobCells(MapSnapshot map, Job job) {
        if (job.destination() != null) checkCell(map, job.destination());
        if (job.source() != null) checkCell(map, job.source());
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
        HAUL("Transporte");
        public final String label;

        Role(String label) {
            this.label = label;
        }
    }

    public record Tree(boolean marked, int progress) {
        public Tree {
            if (progress < 0 || progress >= CHOP_TICKS)
                throw new IllegalArgumentException("Tala inválida");
        }
    }

    public record Bush(boolean marked, int units) {
        public Bush {
            if (units <= 0 || units > STACK_LIMIT) throw new IllegalArgumentException("Arbusto inválido");
        }
    }

    public enum Resource {
        WOOD("madera"), FOOD("comida");

        public final String label;

        Resource(String label) {
            this.label = label;
        }
    }

    public enum Stockpile {
        ANY("Todo"), WOOD("Madera"), FOOD("Comida");

        public final String label;

        Stockpile(String label) {
            this.label = label;
        }

        public boolean accepts(Resource resource) {
            return this == ANY || (this == WOOD && resource == Resource.WOOD)
                    || (this == FOOD && resource == Resource.FOOD);
        }
    }

    public record ItemStack(Resource resource, int units) {
        public ItemStack {
            Objects.requireNonNull(resource);
            if (units <= 0) throw new IllegalArgumentException("Pila vacía");
        }
    }

    public enum Action {
        IDLE,
        CHOP,
        HARVEST,
        PICK_UP,
        DELIVER,
        EAT,
        WORK,
        SHELTER,
        MOVE
    }

    /**
     * destination is the reserved stand or storage cell. source is the tree or the reserved pile.
     */
    public record Job(Action action, long buildingId, Cell source, Cell destination, int units,
            Resource resource) {
        public static final Job IDLE = new Job(Action.IDLE, 0, null, null, 0);

        public Job(Action action, long buildingId, Cell source, Cell destination, int units) {
            this(action, buildingId, source, destination, units, units == 0 ? null : Resource.WOOD);
        }

        public Job {
            Objects.requireNonNull(action);
            boolean usesResource = action == Action.PICK_UP || action == Action.DELIVER || action == Action.EAT;
            boolean usesBuilding = action == Action.PICK_UP || action == Action.DELIVER
                    || action == Action.WORK || action == Action.SHELTER;
            if ((action == Action.IDLE) != (destination == null)
                    || ((action == Action.PICK_UP || action == Action.CHOP) != (source != null))
                    || buildingId < 0 || (!usesBuilding && buildingId != 0)
                    || (usesResource && buildingId != 0 && resource != Resource.WOOD)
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
    }

    public record Colonist(long id, String name, Cell position, Role role, Resource cargoType,
            int cargo, Job job, int hunger, int health, Job pausedJob) {
        public Colonist(long id, String name, Cell position, Role role, int cargo, Job job) {
            this(id, name, position, role, cargo == 0 ? null : Resource.WOOD, cargo, job, 0,
                    MAX_HEALTH, Job.IDLE);
        }

        public Colonist {
            Objects.requireNonNull(name);
            Objects.requireNonNull(position);
            Objects.requireNonNull(role);
            Objects.requireNonNull(job);
            Objects.requireNonNull(pausedJob);
            if (id < 1 || cargo < 0 || cargo > CARRY_LIMIT || (cargo == 0) != (cargoType == null)
                    || hunger < 0 || hunger > MAX_HUNGER || health < 0 || health > MAX_HEALTH
                    || pausedJob.action() == Action.EAT
                    || (job.action() != Action.EAT && pausedJob.action() != Action.IDLE)) {
                throw new IllegalArgumentException("Colono inválido");
            }
        }

        Colonist assign(Job next) {
            return new Colonist(id, name, position, role, cargoType, cargo, next, hunger, health, Job.IDLE);
        }

        Colonist move(Cell cell) {
            return new Colonist(id, name, cell, role, cargoType, cargo, job, hunger, health, pausedJob);
        }

        Colonist carry(Resource resource, int units, Job next) {
            return new Colonist(id, name, position, role, units == 0 ? null : resource, units,
                    next, hunger, health, Job.IDLE);
        }

        Colonist changeRole(Role next) {
            Job active = job.action() == Action.EAT ? job : Job.IDLE;
            return new Colonist(id, name, position, next, cargoType, cargo, active, hunger, health, Job.IDLE);
        }

        Colonist updateNeeds() {
            int nextHunger = Math.min(MAX_HUNGER, hunger + 1);
            int nextHealth = health;
            if (nextHunger == MAX_HUNGER) nextHealth = Math.max(0, health - 1);
            else if (nextHunger < HUNGER_CRITICAL) nextHealth = Math.min(MAX_HEALTH, health + 1);
            if (nextHunger == hunger && nextHealth == health) return this;
            return new Colonist(id, name, position, role, cargoType, cargo, job, nextHunger,
                    nextHealth, pausedJob);
        }

        Colonist seekMeal(Cell meal) {
            return new Colonist(id, name, position, role, cargoType, cargo,
                    new Job(Action.EAT, 0, null, meal, 1, Resource.FOOD), hunger, health, job);
        }

        Colonist finishMeal(Job next) {
            return new Colonist(id, name, position, role, cargoType, cargo, next, 0, health, Job.IDLE);
        }

        Colonist clearPausedJob() {
            return assign(job);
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
            int condition) {
        public Building {
            Objects.requireNonNull(type);
            Objects.requireNonNull(origin);
            int cost = complete ? REPAIR_WOOD : type.wood;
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
                    || condition > FULL_CONDITION) {
                throw new IllegalArgumentException("Edificio inválido");
            }
        }

        public BuildingType.Layout layout() {
            return type.layout(origin, rotation);
        }

        public boolean needsRepair() {
            return complete && condition < FULL_CONDITION * 3 / 4;
        }

        public int cost() {
            return complete ? REPAIR_WOOD : type.wood;
        }

        public int workNeeded() {
            return complete ? REPAIR_WORK : type.work;
        }

        public int suppliedWork() {
            return suppliedWork(type, complete, delivered);
        }

        private static int suppliedWork(BuildingType type, boolean complete, int delivered) {
            if (complete) return delivered == REPAIR_WOOD ? REPAIR_WORK : 0;
            return type.work * delivered / type.wood;
        }

        Building receive(int units) {
            return new Building(
                    id, type, origin, rotation, complete, delivered + units, progress, condition);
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
                    Math.max(0, condition - uses));
        }

        Building work() {
            if (progress + 1 == workNeeded()) {
                return new Building(id, type, origin, rotation, true, 0, 0, FULL_CONDITION);
            }
            return new Building(
                    id, type, origin, rotation, complete, delivered, progress + 1, condition);
        }
    }
}
