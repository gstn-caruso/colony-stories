package com.colonystories.economy.internal;

import com.colonystories.simulation.Cell;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.WorldCalendar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Physical resources, production and the space promised to active carriers. */
public final class Economy {
    public static final int TREE_WOOD = 6, CHOP_TICKS = 12, CARRY_LIMIT = 4, STACK_LIMIT = 16;

    private final int width, height;
    private final TreeMap<Cell, Tree> trees;
    private final TreeMap<Cell, Rock> rocks;
    private final TreeMap<Cell, Bush> bushes;
    private final TreeMap<Cell, ItemStack> piles;
    private final TreeMap<Cell, Stockpile> stockpiles;
    private final TreeMap<Cell, FoodPlot> foodPlots;
    // Live ordered views keep reservations in step with Colony's sequential job updates.
    private final Collection<Colonist> people;
    private final Collection<Building> buildings;
    private final Function<Cell, Building> buildingAt;
    private final Function<Building, List<Cell>> interiorCells;
    private final Predicate<Building> dismantling;
    private final View view;

    public Economy(ColonySnapshot state, int width, int height, Collection<Colonist> people,
            Collection<Building> buildings, Function<Cell, Building> buildingAt,
            Function<Building, List<Cell>> interiorCells, Predicate<Building> dismantling) {
        this.width = width;
        this.height = height;
        this.people = people;
        this.buildings = buildings;
        this.buildingAt = buildingAt;
        this.interiorCells = interiorCells;
        this.dismantling = dismantling;
        trees = new TreeMap<>(state.trees());
        rocks = new TreeMap<>(state.rocks());
        bushes = new TreeMap<>(state.bushes());
        piles = new TreeMap<>(state.piles());
        stockpiles = new TreeMap<>(state.stockpiles());
        foodPlots = new TreeMap<>(state.foodPlots());
        view = new View(Collections.unmodifiableMap(trees), Collections.unmodifiableMap(bushes),
                Collections.unmodifiableMap(piles), Collections.unmodifiableMap(stockpiles),
                Collections.unmodifiableMap(foodPlots), Collections.unmodifiableMap(rocks));
    }

    /** Read-only live economic state; ColonySnapshot supplies the immutable copy boundary. */
    public record View(Map<Cell, Tree> trees, Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, Map<Cell, FoodPlot> foodPlots, Map<Cell, Rock> rocks) {}

    public View view() {
        return view;
    }

    public boolean hasTree(Cell cell) {
        return trees.containsKey(cell);
    }

    public boolean hasRock(Cell cell) {
        return rocks.containsKey(cell);
    }

    public boolean markRock(Cell cell, boolean marked) {
        Rock rock = rocks.get(cell);
        if (rock == null || rock.marked() == marked) return false;
        rocks.put(cell, new Rock(marked, rock.progress()));
        return true;
    }

    public boolean hasBush(Cell cell) {
        return bushes.containsKey(cell);
    }

    public boolean hasPlot(Cell cell) {
        return foodPlots.containsKey(cell);
    }

    public boolean hasStockpile(Cell cell) {
        return stockpiles.containsKey(cell);
    }

    public boolean hasPile(Cell cell) {
        return piles.containsKey(cell);
    }

    public FoodPlot plotAt(Cell cell) {
        return foodPlots.get(cell);
    }

    public boolean markTree(Cell cell, boolean marked) {
        Tree tree = trees.get(cell);
        if (tree == null || tree.marked() == marked) return false;
        trees.put(cell, new Tree(marked, tree.progress()));
        return true;
    }

    public boolean markBush(Cell cell, boolean marked) {
        Bush bush = bushes.get(cell);
        if (bush == null || bush.marked() == marked) return false;
        bushes.put(cell, new Bush(marked, bush.units()));
        return true;
    }

    public boolean plant(Cell cell, FoodPlot.Kind kind, Predicate<Cell> suitableGround) {
        java.util.Objects.requireNonNull(kind);
        if (kind == FoodPlot.Kind.COOP || !suitableGround.test(cell) || bushes.containsKey(cell)
                || foodPlots.containsKey(cell) || stockpiles.containsKey(cell) || piles.containsKey(cell)) return false;
        foodPlots.put(cell, FoodPlot.start(kind));
        return true;
    }

    public boolean removePlanting(Cell cell) {
        FoodPlot plot = foodPlots.get(cell);
        if (plot == null || plot.kind() == FoodPlot.Kind.COOP) return false;
        foodPlots.remove(cell);
        return true;
    }

    public boolean addStockpile(Cell cell, Stockpile filter, Predicate<Cell> accessibleGround) {
        java.util.Objects.requireNonNull(filter);
        if (!accessibleGround.test(cell) || bushes.containsKey(cell) || foodPlots.containsKey(cell)
                || stockpiles.get(cell) == filter) return false;
        stockpiles.put(cell, filter);
        return true;
    }

    public boolean removeStockpile(Cell cell) {
        return stockpiles.remove(cell) != null;
    }

    public static boolean isStorageTransferTo(Job job, Cell cell) {
        return (job.action() == Action.PICK_UP || job.action() == Action.DELIVER)
                && job.buildingId() == 0 && cell.equals(job.destination());
    }

    public void finishDay(WorldCalendar.Day day, Predicate<Cell> fertile,
            Predicate<Cell> pasture, Consumer<Cell> harvestExpired) {
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            FoodPlot plot = entry.getValue();
            boolean hasPasture = plot.kind() == FoodPlot.Kind.COOP && pasture.test(cell);
            if (plot.kind() != FoodPlot.Kind.COOP && !fertile.test(cell)) continue;
            FoodPlot next = plot.nextDay(day, hasPasture);
            entry.setValue(next);
            if (plot.units() > 0 && next.units() == 0) harvestExpired.accept(cell);
        }
    }

    public void addCoop(Cell nest) {
        foodPlots.put(nest, FoodPlot.start(FoodPlot.Kind.COOP));
    }

    public void removeCoop(Cell nest) {
        foodPlots.remove(nest);
    }

    /** Returns true only when felling removes the tree and changes navigation. */
    public boolean chop(Cell cell, long owner) {
        Tree tree = trees.get(cell);
        if (tree.progress() + 1 < CHOP_TICKS) {
            trees.put(cell, new Tree(tree.marked(), tree.progress() + 1));
            return false;
        }
        if (storageSpace(cell, Resource.WOOD, owner) < TREE_WOOD) return false;
        trees.remove(cell);
        addUnits(cell, Resource.WOOD, TREE_WOOD);
        return true;
    }

    public boolean quarry(Cell cell, long owner) {
        Rock rock = rocks.get(cell);
        if (rock.progress() + 1 < Rock.WORK) {
            rocks.put(cell, new Rock(rock.marked(), rock.progress() + 1));
            return false;
        }
        if (storageSpace(cell, Resource.STONE, owner) < Rock.YIELD) return false;
        rocks.remove(cell);
        addUnits(cell, Resource.STONE, Rock.YIELD);
        return true;
    }

    public Job quarryJob(Colonist person, ToIntFunction<Cell> access, long site, Iterable<Cell> candidates) {
        Job best = null;
        int nearest = Integer.MAX_VALUE;
        for (Cell cell : candidates) {
            if (!canQuarry(person, cell, site)) continue;
            for (Cell adjacent : cell.neighbors()) {
                int distance = access.applyAsInt(adjacent);
                if (distance >= 0 && distance < nearest && !reservedStand(person, adjacent)) {
                    best = new Job(Action.QUARRY, site, cell, adjacent, 0);
                    nearest = distance;
                }
            }
        }
        return best;
    }

    public boolean canQuarry(Colonist person, Cell cell, long site) {
        Rock rock = rocks.get(cell);
        return rock != null && (rock.marked() || site != 0)
                && storageSpace(cell, Resource.STONE, person.id()) >= Rock.YIELD
                && people.stream().noneMatch(other -> other.id() != person.id()
                        && other.job().action() == Action.QUARRY && cell.equals(other.job().source()));
    }

    /** Returns the units gathered, or -1 if a full pile prevents work. */
    public int harvest(Cell cell, long owner, boolean clearPlot, boolean emergency) {
        int units = harvestUnits(cell, clearPlot || emergency);
        if (storageSpace(cell, Resource.FOOD, owner) < units) return -1;
        if (units > 0) addUnits(cell, Resource.FOOD, units);
        if (clearPlot) {
            bushes.remove(cell);
            removePlanting(cell);
        } else if (units > 0 && bushes.remove(cell) == null) {
            foodPlots.computeIfPresent(cell, (key, plot) -> plot.afterHarvest());
        }
        return units;
    }

    public boolean deliver(Cell cell, Resource resource, int units, long owner) {
        if (storageSpace(cell, resource, owner) < units) return false;
        addUnits(cell, resource, units);
        return true;
    }

    public Cell meal(Colonist person, ToIntFunction<Cell> access) {
        Cell meal = null;
        int nearest = Integer.MAX_VALUE;
        for (var entry : piles.entrySet()) {
            Cell cell = entry.getKey();
            int distance = access.applyAsInt(cell);
            if (entry.getValue().resource() == Resource.FOOD && distance >= 0 && distance < nearest
                    && availableUnits(cell, Resource.FOOD, person.id()) > 0) {
                meal = cell;
                nearest = distance;
            }
        }
        return meal;
    }

    public boolean isOnlyFreeRation(Cell meal, ToIntFunction<Cell> access) {
        if (availableUnits(meal, Resource.FOOD, 0) != 1 || access.applyAsInt(meal) < 0) return false;
        for (var entry : piles.entrySet()) {
            Cell cell = entry.getKey();
            if (entry.getValue().resource() == Resource.FOOD && !cell.equals(meal)
                    && access.applyAsInt(cell) >= 0 && availableUnits(cell, Resource.FOOD, 0) > 0) return false;
        }
        return true;
    }

    public Job chopJob(Colonist person, ToIntFunction<Cell> access, long buildingId) {
        return chopJob(person, access, buildingId, trees.keySet());
    }

    public Job chopJob(Colonist person, ToIntFunction<Cell> access, long buildingId, Iterable<Cell> candidates) {
        Cell target = null, stand = null;
        int nearest = Integer.MAX_VALUE;
        for (Cell tree : candidates) {
            if (!canFell(person, tree, buildingId)) continue;
            for (Cell adjacent : tree.neighbors()) {
                int distance = access.applyAsInt(adjacent);
                if (distance >= 0 && distance < nearest && !reservedStand(person, adjacent)) {
                    target = tree;
                    stand = adjacent;
                    nearest = distance;
                }
            }
        }
        return target == null ? null : new Job(Action.CHOP, buildingId, target, stand, 0);
    }

    public boolean canFell(Colonist person, Cell cell, long buildingId) {
        Tree tree = trees.get(cell);
        if (tree == null || (!tree.marked() && buildingId == 0)) return false;
        for (Colonist other : people) {
            if (other.id() != person.id() && other.job().action() == Action.CHOP
                    && cell.equals(other.job().source())) return false;
        }
        return storageSpace(cell, Resource.WOOD, person.id()) >= TREE_WOOD;
    }

    public long reachableWood(ToIntFunction<Cell> access, long fellerId) {
        long wood = 0;
        for (var entry : piles.entrySet()) {
            if (entry.getValue().resource() == Resource.WOOD && access.applyAsInt(entry.getKey()) >= 0)
                wood += entry.getValue().units();
        }
        for (Colonist person : people) {
            if (person.cargoType() == Resource.WOOD && access.applyAsInt(person.position()) >= 0)
                wood += person.cargo();
            Job job = person.job();
            if (person.id() != fellerId && job.action() == Action.CHOP
                    && access.applyAsInt(job.destination()) >= 0
                    && storageSpace(job.source(), Resource.WOOD, person.id()) >= TREE_WOOD)
                wood += TREE_WOOD;
        }
        return wood;
    }

    public Job harvestJob(Colonist person, ToIntFunction<Cell> access, Predicate<Cell> included) {
        Cell target = null;
        int nearest = Integer.MAX_VALUE;
        for (var entry : bushes.entrySet()) {
            Cell cell = entry.getKey();
            Bush bush = entry.getValue();
            int distance = access.applyAsInt(cell);
            if (bush.marked() && included.test(cell) && distance >= 0 && distance < nearest && !reservedStand(person, cell)
                    && storageSpace(cell, Resource.FOOD, person.id()) >= bush.units()) {
                target = cell;
                nearest = distance;
            }
        }
        for (var entry : foodPlots.entrySet()) {
            Cell cell = entry.getKey();
            int units = entry.getValue().units();
            Building site = buildingAt.apply(cell);
            if (units == 0 || !included.test(cell) || (site != null && dismantling.test(site))) continue;
            int distance = access.applyAsInt(cell);
            if (distance >= 0 && (distance < nearest || (distance == nearest && cell.compareTo(target) < 0))
                    && !reservedStand(person, cell) && storageSpace(cell, Resource.FOOD, person.id()) >= units) {
                target = cell;
                nearest = distance;
            }
        }
        return target == null ? null : new Job(Action.HARVEST, 0, null, target, 0);
    }

    public boolean canHarvest(Colonist person, Cell cell, boolean clearPlot) {
        return canHarvest(person, cell, clearPlot, false);
    }

    public boolean canHarvest(Colonist person, Cell cell, boolean clearPlot, boolean emergency) {
        int units = harvestUnits(cell, clearPlot || emergency);
        boolean canClear = clearPlot && (bushes.containsKey(cell) || foodPlots.containsKey(cell));
        return (units > 0 || canClear) && !reservedStand(person, cell)
                && storageSpace(cell, Resource.FOOD, person.id()) >= units;
    }

    public boolean hasHarvestableFood(Cell cell) {
        FoodPlot plot = foodPlots.get(cell);
        return bushes.containsKey(cell) || (plot != null && plot.units() > 0);
    }

    private int harvestUnits(Cell cell, boolean clearPlot) {
        Bush bush = bushes.get(cell);
        if (bush != null && (clearPlot || bush.marked())) return bush.units();
        FoodPlot plot = foodPlots.get(cell);
        return plot == null ? 0 : plot.units();
    }

    public boolean reservedStand(Colonist owner, Cell cell) {
        for (Colonist other : people) {
            if (other.id() != owner.id() && other.job().action() != Action.EAT
                    && cell.equals(other.job().destination())) return true;
        }
        return false;
    }

    private int storageRank(Cell cell, Resource resource) {
        Building site = buildingAt.apply(cell);
        if (site != null) {
            return site.complete() && site.type() == BuildingType.DEPOT && !dismantling.test(site)
                    && interiorCells.apply(site).contains(cell) ? 2 : 0;
        }
        Stockpile filter = stockpiles.get(cell);
        return filter != null && filter.accepts(resource) ? 1 : 0;
    }

    public Job storageJob(Colonist person, ToIntFunction<Cell> access) {
        List<Cell> destinations = new ArrayList<>();
        for (Building site : buildings) {
            if (site.complete() && site.type() == BuildingType.DEPOT && !dismantling.test(site))
                destinations.addAll(interiorCells.apply(site));
        }
        destinations.addAll(stockpiles.keySet());
        Job best = null;
        int bestRank = 0;
        int nearest = Integer.MAX_VALUE;
        for (Cell cell : destinations) {
            if (access.applyAsInt(cell) < 0) continue;
            for (Resource resource : Resource.values()) {
                int rank = storageRank(cell, resource);
                if (rank == 0 || rank < bestRank) continue;
                Job job = transferJob(person, access, cell, 0, resource,
                        storageSpace(cell, resource, person.id()), rank);
                if (job == null) continue;
                int distance = access.applyAsInt(job.action() == Action.PICK_UP ? job.source() : cell);
                if (rank > bestRank || distance < nearest) {
                    best = job;
                    bestRank = rank;
                    nearest = distance;
                }
            }
        }
        return best;
    }

    public int storageSpace(Cell cell, Resource resource, long owner) {
        ItemStack pile = piles.get(cell);
        if (pile != null && pile.resource() != resource) return 0;
        int space = STACK_LIMIT - (pile == null ? 0 : pile.units());
        for (Colonist other : people) {
            Job job = other.job();
            if (other.id() != owner && isStorageTransferTo(job, cell)) {
                if (job.resource() != resource) return 0;
                space -= job.units();
            }
        }
        return space;
    }

    public Job putDownCargo(Colonist person, ToIntFunction<Cell> access) {
        Cell position = person.position();
        Resource resource = person.cargoType();
        if (canDrop(person, position) && access.applyAsInt(position) >= 0) {
            return new Job(Action.DELIVER, 0, null, position, person.cargo(), resource);
        }
        // A reassignment inside a full store must respect space promised to other carriers.
        Cell best = null;
        int nearest = Integer.MAX_VALUE;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = new Cell(x, y);
                int distance = access.applyAsInt(cell);
                if (distance >= 0 && distance < nearest && canDrop(person, cell)) {
                    best = cell;
                    nearest = distance;
                }
            }
        }
        return best == null ? Job.IDLE : new Job(Action.DELIVER, 0, null, best, person.cargo(), resource);
    }

    private boolean canDrop(Colonist person, Cell cell) {
        return dropSpace(cell, person.cargoType(), person.id()) >= person.cargo();
    }

    private int dropSpace(Cell cell, Resource resource, long owner) {
        boolean compatibleCell = storageRank(cell, resource) > 0
                || (buildingAt.apply(cell) == null && !stockpiles.containsKey(cell) && !bushes.containsKey(cell)
                        && !foodPlots.containsKey(cell));
        return compatibleCell ? storageSpace(cell, resource, owner) : 0;
    }

    public Job clearPile(Colonist person, ToIntFunction<Cell> access, Cell source, Cell stand,
            long site, Resource material, int needed) {
        ItemStack pile = piles.get(source);
        if (pile == null || access.applyAsInt(source) < 0) return null;
        Resource resource = pile.resource();
        int units = Math.min(CARRY_LIMIT, availableUnits(source, resource, person.id()));
        if (units <= 0) return null;
        if (resource == material && stand != null && needed > 0) {
            return new Job(Action.PICK_UP, site, source, stand, Math.min(units, needed), resource);
        }

        Cell destination = null;
        int nearest = Integer.MAX_VALUE, amount = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = new Cell(x, y);
                int distance = access.applyAsInt(cell);
                if (distance < 0 || distance >= nearest) continue;
                int space = dropSpace(cell, resource, person.id());
                if (space <= 0) continue;
                destination = cell;
                nearest = distance;
                amount = Math.min(units, space);
            }
        }
        return destination == null ? null : new Job(Action.PICK_UP, 0, source, destination, amount, resource);
    }

    public Job transferJob(
            Colonist person, ToIntFunction<Cell> access, Cell dest, long site, Resource resource, int requested, int rank) {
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
            int distance = access.applyAsInt(cell);
            if (pile.getValue().resource() != resource || distance < 0 || distance >= nearest
                    || (site == 0 && cell.equals(dest)) || storageRank(cell, resource) >= rank) continue;
            int available = availableUnits(cell, resource, person.id());
            int units = Math.min(CARRY_LIMIT, Math.min(requested, available));
            if (units > 0) {
                nearest = distance;
                best = new Job(Action.PICK_UP, site, cell, dest, units, resource);
            }
        }
        return best;
    }

    public int availableUnits(Cell cell, Resource resource, long owner) {
        ItemStack pile = piles.get(cell);
        if (pile == null || pile.resource() != resource) return 0;
        int available = pile.units();
        for (Colonist other : people) {
            Job job = other.job();
            if (other.id() == owner || job.resource() != resource) continue;
            if ((job.action() == Action.PICK_UP || job.action() == Action.EAT)
                    && cell.equals(job.action() == Action.PICK_UP ? job.source() : job.destination())) available -= job.units();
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

    public void removeUnits(Cell cell, int units) {
        ItemStack pile = piles.get(cell);
        int remaining = pile.units() - units;
        if (remaining == 0) piles.remove(cell);
        else piles.put(cell, new ItemStack(pile.resource(), remaining));
    }

    public boolean isReturnGround(Cell cell, Resource resource) {
        Stockpile zone = stockpiles.get(cell);
        return !bushes.containsKey(cell) && !foodPlots.containsKey(cell)
                && (zone == null || zone.accepts(resource));
    }

    /** Plans all outputs before depositing any. Existing compatible piles take priority over empty cells. */
    public Map<Cell, ItemStack> planReturns(List<Cell> destinations, Map<Resource, Integer> products) {
        Map<Cell, ItemStack> drops = new TreeMap<>();
        List<Cell> ordered = new ArrayList<>(destinations);
        ordered.sort(Comparator.comparing(this::sharedReturnSpace));
        for (Resource resource : Resource.values()) {
            int remaining = products.getOrDefault(resource, 0);
            for (Cell cell : ordered) {
                if (remaining == 0) break;
                if (drops.containsKey(cell) || !isReturnGround(cell, resource)) continue;
                int units = Math.min(remaining, storageSpace(cell, resource, 0));
                if (units > 0) {
                    drops.put(cell, new ItemStack(resource, units));
                    remaining -= units;
                }
            }
            if (remaining > 0) return null;
        }
        return drops;
    }

    private boolean sharedReturnSpace(Cell cell) {
        Stockpile filter = stockpiles.get(cell);
        return !piles.containsKey(cell) && (filter == null || filter == Stockpile.ANY)
                && people.stream().noneMatch(person -> isStorageTransferTo(person.job(), cell));
    }

    public void depositReturns(Map<Cell, ItemStack> drops) {
        drops.forEach((cell, pile) -> addUnits(cell, pile.resource(), pile.units()));
    }
}
