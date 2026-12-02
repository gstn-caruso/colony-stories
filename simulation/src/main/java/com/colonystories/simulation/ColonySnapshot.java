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
        Map<Cell, Integer> piles,
        Set<Cell> stockpiles,
        List<Building> buildings,
        List<Colonist> colonists) {
    public static final int TREE_WOOD = 6, CHOP_TICKS = 12, CARRY_LIMIT = 4, STACK_LIMIT = 16;
    public static final int FULL_CONDITION = 10_000, REPAIR_WOOD = 2, REPAIR_WORK = 16;

    public ColonySnapshot {
        trees = Collections.unmodifiableMap(new TreeMap<>(trees));
        piles = Collections.unmodifiableMap(new TreeMap<>(piles));
        stockpiles = Collections.unmodifiableSet(new TreeSet<>(stockpiles));
        buildings = List.copyOf(buildings);
        colonists = List.copyOf(colonists);
        if (piles.values().stream().anyMatch(n -> n <= 0))
            throw new IllegalArgumentException("Pila vacía");
    }

    /** Check cross-entity references once at the save/load boundary, outside the tick loop. */
    public void validate(MapSnapshot map, long nextId) {
        if (colonists.size() != 2) throw new IllegalArgumentException("Se esperaban dos colonos");
        Set<Long> ids = new HashSet<>();
        Set<Cell> occupied = new HashSet<>();
        Map<Long, Building> sites = new HashMap<>();
        for (Cell cell : trees.keySet()) checkCell(map, cell);
        for (Cell cell : piles.keySet()) checkCell(map, cell);
        for (Cell cell : stockpiles) checkCell(map, cell);
        for (Building site : buildings) {
            checkId(ids, site.id(), nextId);
            sites.put(site.id(), site);
            for (Cell cell : site.layout().footprint()) {
                checkCell(map, cell);
                if (!occupied.add(cell))
                    throw new IllegalArgumentException("Edificios superpuestos");
            }
        }

        Map<Cell, Integer> pickups = new HashMap<>();
        Map<Long, Integer> deliveries = new HashMap<>();
        Set<Cell> felling = new HashSet<>();
        for (Colonist person : colonists) {
            checkId(ids, person.id(), nextId);
            checkCell(map, person.position());
            Job job = person.job();
            if (job.destination() != null) checkCell(map, job.destination());
            if (job.source() != null) checkCell(map, job.source());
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
                case PICK_UP -> {
                    int reserved = pickups.merge(job.source(), job.units(), Integer::sum);
                    if (person.cargo() != 0 || reserved > piles.getOrDefault(job.source(), 0)) {
                        throw new IllegalArgumentException("La pila no cubre la reserva");
                    }
                }
                case DELIVER -> {
                    if (job.units() > person.cargo())
                        throw new IllegalArgumentException("Entrega sin carga");
                }
                default -> {}
            }
        }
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

    public enum Action {
        IDLE,
        CHOP,
        PICK_UP,
        DELIVER,
        WORK,
        SHELTER,
        MOVE
    }

    /**
     * destination is the reserved stand or storage cell. source is the tree or the reserved pile.
     */
    public record Job(Action action, long buildingId, Cell source, Cell destination, int units) {
        public static final Job IDLE = new Job(Action.IDLE, 0, null, null, 0);

        public Job {
            Objects.requireNonNull(action);
            if ((action == Action.IDLE) != (destination == null)
                    || ((action == Action.PICK_UP || action == Action.CHOP) != (source != null))
                    || units < 0
                    || units > CARRY_LIMIT
                    || ((action == Action.PICK_UP || action == Action.DELIVER) != (units > 0))) {
                throw new IllegalArgumentException("Reserva inválida");
            }
        }

        Cell nextGoal() {
            return action == Action.PICK_UP ? source : destination;
        }
    }

    public record Colonist(long id, String name, Cell position, Role role, int cargo, Job job) {
        public Colonist {
            Objects.requireNonNull(name);
            Objects.requireNonNull(position);
            Objects.requireNonNull(role);
            Objects.requireNonNull(job);
            if (id < 1 || cargo < 0 || cargo > CARRY_LIMIT)
                throw new IllegalArgumentException("Colono inválido");
        }

        Colonist assign(Job next) {
            return new Colonist(id, name, position, role, cargo, next);
        }

        Colonist move(Cell cell) {
            return new Colonist(id, name, cell, role, cargo, job);
        }

        Colonist carry(int wood, Job next) {
            return new Colonist(id, name, position, role, wood, next);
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
