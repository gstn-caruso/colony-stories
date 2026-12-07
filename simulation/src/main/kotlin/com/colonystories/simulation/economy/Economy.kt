package com.colonystories.simulation.economy

import com.colonystories.simulation.animals.EggNests
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.work.WorkReservations
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldCalendar.Day
import java.util.ArrayList
import java.util.Collections
import java.util.TreeMap
import kotlin.math.min

/** Physical resources, production and the space promised to active carriers. */
internal class Economy(
    state: ColonySnapshot,
    private val width: Int,
    private val height: Int,
    private val people: Collection<Colonist>, // Live ordered view of colonists and their current jobs.
    private val buildings: ColonyBuildings,
    private val catalog: ContentCatalog,
    private val reservations: WorkReservations,
    private val allocateStackId: () -> Long,
) : EggNests {
    private val trees: TreeMap<Cell, Tree>
    private val rocks: TreeMap<Cell, Rock>
    private val bushes: TreeMap<Cell, Bush>
    private val piles: TreeMap<Cell, ItemStack>
    private val stockpiles: TreeMap<Cell, Stockpile>
    private val foodPlots: TreeMap<Cell, FoodPlot>
    private val stockPriorities = TreeMap(state.stockPriorities)
    private val treeRule = catalog.deposits.getValue(ContentCatalog.Deposit.TREE)
    private val rockRule = catalog.deposits.getValue(ContentCatalog.Deposit.ROCK)
    private val view: View

    init {
        trees = TreeMap<Cell, Tree>(state.trees)
        rocks = TreeMap<Cell, Rock>(state.rocks)
        bushes = TreeMap<Cell, Bush>(state.bushes)
        piles = TreeMap<Cell, ItemStack>(state.piles)
        stockpiles = TreeMap<Cell, Stockpile>(state.stockpiles)
        foodPlots = TreeMap<Cell, FoodPlot>(state.foodPlots)
        view =
            Economy.View(
                Collections.unmodifiableMap<Cell, Tree>(trees),
                Collections.unmodifiableMap<Cell, Bush>(bushes),
                Collections.unmodifiableMap<Cell, ItemStack>(piles),
                Collections.unmodifiableMap<Cell, Stockpile>(stockpiles),
                Collections.unmodifiableMap<Cell, FoodPlot>(foodPlots),
                Collections.unmodifiableMap<Cell, Rock>(rocks),
                Collections.unmodifiableMap(stockPriorities),
            )
    }

    /** Read-only live economic state; ColonySnapshot supplies the immutable copy boundary. */
    data class View(
        val trees: Map<Cell, Tree>,
        val bushes: Map<Cell, Bush>,
        val piles: Map<Cell, ItemStack>,
        val stockpiles: Map<Cell, Stockpile>,
        val foodPlots: Map<Cell, FoodPlot>,
        val rocks: Map<Cell, Rock>,
        val stockPriorities: Map<Cell, StockPriority>,
    )

    fun view(): View {
        return view
    }

    fun hasTree(cell: Cell?): Boolean {
        return trees.containsKey(cell)
    }

    fun hasRock(cell: Cell?): Boolean {
        return rocks.containsKey(cell)
    }

    fun markRock(cell: Cell?, marked: Boolean): Boolean {
        val rock = rocks.get(cell)
        if (rock == null || rock.marked == marked) return false
        rocks.put(cell!!, Rock(marked, rock.progress))
        return true
    }

    fun hasBush(cell: Cell?): Boolean {
        return bushes.containsKey(cell)
    }

    fun hasPlot(cell: Cell?): Boolean {
        return foodPlots.containsKey(cell)
    }

    fun harvestProfession(cell: Cell?): Role = if (hasPlot(cell)) Role.FARM else Role.GATHER

    fun hasStockpile(cell: Cell?): Boolean {
        return stockpiles.containsKey(cell)
    }

    fun hasPile(cell: Cell?): Boolean {
        return piles.containsKey(cell)
    }

    fun plotAt(cell: Cell?): FoodPlot? {
        return foodPlots.get(cell)
    }

    fun markTree(cell: Cell, marked: Boolean): Boolean {
        val tree = trees.get(cell)
        if (tree == null || tree.marked == marked) return false
        trees.put(cell, Tree(marked, tree.progress))
        return true
    }

    fun markBush(cell: Cell, marked: Boolean): Boolean {
        val bush = bushes.get(cell)
        if (bush == null || bush.marked == marked) return false
        bushes.put(cell, Bush(marked, bush.units))
        return true
    }

    fun plant(cell: Cell, kind: FoodPlot.Kind, suitableGround: (Cell) -> Boolean): Boolean {

        if (
            kind == FoodPlot.Kind.COOP ||
                !suitableGround(cell) ||
                bushes.containsKey(cell) ||
                foodPlots.containsKey(cell) ||
                stockpiles.containsKey(cell) ||
                piles.containsKey(cell)
        )
            return false
        foodPlots.put(cell, FoodPlot.start(kind, catalog.crops.getValue(kind)))
        return true
    }

    fun removePlanting(cell: Cell?): Boolean {
        val plot = foodPlots.get(cell)
        if (plot == null || plot.kind == FoodPlot.Kind.COOP) return false
        foodPlots.remove(cell)
        return true
    }

    fun addStockpile(cell: Cell, filter: Stockpile, priority: StockPriority, accessibleGround: (Cell) -> Boolean): Boolean {

        if (
            !accessibleGround(cell) ||
                bushes.containsKey(cell) ||
                foodPlots.containsKey(cell) ||
                (stockpiles[cell] == filter && stockPriorities.getOrDefault(cell, StockPriority.NORMAL) == priority)
        )
            return false
        stockpiles[cell] = filter
        if (priority == StockPriority.NORMAL) stockPriorities.remove(cell) else stockPriorities[cell] = priority
        return true
    }

    fun removeStockpile(cell: Cell?): Boolean {
        stockPriorities.remove(cell)
        return stockpiles.remove(cell) != null
    }

    fun finishDay(
        day: Day,
        fertile: (Cell) -> Boolean,
        harvestExpired: (Cell) -> Unit,
    ) {
        for (entry in foodPlots.entries) {
            val cell = entry.key
            val plot = entry.value
            if (plot.kind == FoodPlot.Kind.COOP || !fertile(cell)) continue
            val next = plot.nextDay(day)
            entry.setValue(next)
            if (plot.units > 0 && next.units == 0) harvestExpired(cell)
        }
    }

    fun addCoop(nest: Cell) {
        foodPlots.put(nest, FoodPlot.start(FoodPlot.Kind.COOP, catalog.crops.getValue(FoodPlot.Kind.COOP)))
    }

    override fun nestHasSpace(cell: Cell): Boolean {
        val nest = foodPlots[cell] ?: return false
        return nest.kind == FoodPlot.Kind.COOP && nest.units < nest.definition.yield
    }

    override fun depositEgg(cell: Cell): Boolean {
        if (!nestHasSpace(cell)) return false
        val nest = foodPlots.getValue(cell)
        foodPlots[cell] = nest.copy(units = nest.units + 1)
        return true
    }

    fun removeCoop(nest: Cell?) {
        foodPlots.remove(nest)
    }

    /** Returns true only when felling removes the tree and changes navigation. */
    fun chop(cell: Cell, owner: Long): Boolean {
        val tree: Tree = trees.get(cell)!!
        if (tree.progress + 1 < treeRule.work) {
            trees.put(cell, Tree(tree.marked, tree.progress + 1))
            return false
        }
        if (storageSpace(cell, Resource.WOOD, owner) < treeRule.yield) return false
        trees.remove(cell)
        addUnits(cell, Resource.WOOD, treeRule.yield)
        return true
    }

    fun quarry(cell: Cell, owner: Long): Boolean {
        val rock: Rock = rocks.get(cell)!!
        if (rock.progress + 1 < rockRule.work) {
            rocks.put(cell, Rock(rock.marked, rock.progress + 1))
            return false
        }
        if (storageSpace(cell, Resource.STONE, owner) < rockRule.yield) return false
        rocks.remove(cell)
        addUnits(cell, Resource.STONE, rockRule.yield)
        return true
    }

    fun quarryJob(
        person: Colonist,
        access: (Cell) -> Int,
        site: Long,
        candidates: Iterable<Cell>,
    ): Job? {
        var best: Job? = null
        var nearest = Int.MAX_VALUE
        for (cell in candidates) {
            if (!canQuarry(person, cell, site)) continue
            for (adjacent in cell.neighbors()) {
                val distance = access(adjacent)
                if (distance >= 0 && distance < nearest && !reservedStand(person, adjacent)) {
                    best = Job(ColonySnapshot.Action.QUARRY, site, cell, adjacent, 0)
                    nearest = distance
                }
            }
        }
        return best
    }

    fun canQuarry(person: Colonist, cell: Cell, site: Long): Boolean {
        val rock = rocks.get(cell)
        return rock != null &&
            (rock.marked || site != 0L) &&
            storageSpace(cell, Resource.STONE, person.id) >= rockRule.yield &&
            people.none { other ->
                other.id != person.id &&
                    other.job.action == ColonySnapshot.Action.QUARRY &&
                    cell == other.job.source
            }
    }

    /** Returns the units gathered, or -1 if a full pile prevents work. */
    fun harvest(cell: Cell, owner: Long, clearPlot: Boolean, emergency: Boolean): Int {
        val units = harvestUnits(cell, clearPlot || emergency)
        if (storageSpace(cell, Resource.FOOD, owner) < units) return -1
        if (units > 0) addUnits(cell, Resource.FOOD, units)
        if (clearPlot) {
            bushes.remove(cell)
            removePlanting(cell)
        } else if (units > 0 && bushes.remove(cell) == null) {
            foodPlots.computeIfPresent(cell) { key: Cell?, plot: FoodPlot -> plot.afterHarvest() }
        }
        return units
    }

    fun deliver(cell: Cell, resource: Resource, units: Int, owner: Long, importedWood: Int = 0, stackId: Long = 0): Boolean {
        if (storageSpace(cell, resource, owner) < units) return false
        addUnits(cell, resource, units, importedWood, stackId)
        return true
    }

    fun meal(person: Colonist, access: (Cell) -> Int, includeReserved: Boolean = false): Cell? {
        var meal: Cell? = null
        var nearest = Int.MAX_VALUE
        for (entry in piles.entries) {
            if (entry.value.resource != Resource.FOOD) continue
            val cell = entry.key
            val distance = access(cell)
            if (distance in 0 until nearest &&
                (includeReserved || availableUnits(cell, Resource.FOOD, person.id) > 0)
            ) {
                meal = cell
                nearest = distance
            }
        }
        return meal
    }

    fun isOnlyFreeRation(meal: Cell, access: (Cell) -> Int): Boolean {
        if (availableUnits(meal, Resource.FOOD, 0) != 1 || access(meal) < 0) return false
        for (entry in piles.entries) {
            val cell = entry.key
            if (
                entry.value.resource == Resource.FOOD &&
                    (cell != meal) &&
                    access(cell) >= 0 &&
                    availableUnits(
                        cell,
                        Resource.FOOD,
                        0,
                    ) > 0
            )
                return false
        }
        return true
    }

    fun chopJob(
        person: Colonist,
        access: (Cell) -> Int,
        buildingId: Long,
        candidates: Iterable<Cell> = trees.keys,
    ): Job? {
        var target: Cell? = null
        var stand: Cell? = null
        var nearest = Int.MAX_VALUE
        for (tree in candidates) {
            if (!canFell(person, tree, buildingId)) continue
            for (adjacent in tree.neighbors()) {
                val distance = access(adjacent)
                if (distance >= 0 && distance < nearest && !reservedStand(person, adjacent)) {
                    target = tree
                    stand = adjacent
                    nearest = distance
                }
            }
        }
        return if (target == null) null
        else Job(ColonySnapshot.Action.CHOP, buildingId, target, stand, 0)
    }

    fun canFell(person: Colonist, cell: Cell, buildingId: Long): Boolean {
        val tree = trees.get(cell)
        if (tree == null || (!tree.marked && buildingId == 0L)) return false
        for (other in people) {
            if (
                other.id != person.id &&
                    other.job.action == ColonySnapshot.Action.CHOP &&
                    cell == other.job.source
            )
                return false
        }
        return storageSpace(cell, Resource.WOOD, person.id) >= treeRule.yield
    }

    fun reachableWood(access: (Cell) -> Int, fellerId: Long): Long {
        var wood: Long = 0
        for (entry in piles.entries) {
            if (entry.value.resource == Resource.WOOD && access(entry.key) >= 0)
                wood += entry.value.units.toLong()
        }
        for (person in people) {
            if (person.cargoType == Resource.WOOD && access(person.position) >= 0)
                wood += person.cargo.toLong()
            val job = person.job
            if (
                person.id != fellerId &&
                    job.action == ColonySnapshot.Action.CHOP &&
                    access(job.destinationCell) >= 0 &&
                    storageSpace(
                        job.sourceCell,
                        Resource.WOOD,
                        person.id,
                    ) >= treeRule.yield
            )
                wood += treeRule.yield.toLong()
        }
        return wood
    }

    fun harvestJob(
        person: Colonist,
        access: (Cell) -> Int,
        included: (Cell) -> Boolean,
        includeUnmarkedBushes: Boolean = false,
    ): Job? {
        var target: Cell? = null
        var nearest = Int.MAX_VALUE
        for (entry in bushes.entries) {
            val cell = entry.key
            val bush = entry.value
            if ((!bush.marked && !includeUnmarkedBushes) || !included(cell)) continue
            val distance = access(cell)
            if (
                distance >= 0 &&
                    distance < nearest &&
                    !reservedStand(
                        person,
                        cell,
                    ) &&
                    storageSpace(cell, Resource.FOOD, person.id) >= bush.units
            ) {
                target = cell
                nearest = distance
            }
        }
        for (entry in foodPlots.entries) {
            val cell = entry.key
            val units = entry.value.units
            val site = buildings.buildingAt(cell)
            if (units == 0 || !included(cell) || (site != null && buildings.isDismantling(site))) continue
            val distance = access(cell)
            if (
                distance >= 0 &&
                    (distance < nearest ||
                        (distance == nearest && (target == null || cell < target))) &&
                    !reservedStand(person, cell) &&
                    storageSpace(cell, Resource.FOOD, person.id) >= units
            ) {
                target = cell
                nearest = distance
            }
        }
        return if (target == null) null else Job(ColonySnapshot.Action.HARVEST, 0, null, target, 0)
    }

    fun canHarvest(
        person: Colonist,
        cell: Cell,
        clearPlot: Boolean,
        emergency: Boolean = false,
    ): Boolean {
        val units = harvestUnits(cell, clearPlot || emergency)
        val canClear = clearPlot && (bushes.containsKey(cell) || foodPlots.containsKey(cell))
        return (units > 0 || canClear) &&
            !reservedStand(person, cell) &&
            storageSpace(
                cell,
                Resource.FOOD,
                person.id,
            ) >= units
    }

    fun hasHarvestableFood(cell: Cell?): Boolean {
        val plot = foodPlots.get(cell)
        return bushes.containsKey(cell) || (plot != null && plot.units > 0)
    }

    private fun harvestUnits(cell: Cell?, clearPlot: Boolean): Int {
        val bush = bushes.get(cell)
        if (bush != null && (clearPlot || bush.marked)) return bush.units
        val plot = foodPlots.get(cell)
        return if (plot == null) 0 else plot.units
    }

    fun reservedStand(owner: Colonist, cell: Cell): Boolean {
        for (other in people) {
            if (
                other.id != owner.id &&
                    other.job.action != ColonySnapshot.Action.EAT &&
                    cell == other.job.destination
            )
                return true
        }
        return false
    }

    private fun storageRank(cell: Cell, resource: Resource?): Int {
        if (buildings.buildingAt(cell) != null) return if (buildings.isDepotStorage(cell)) DEPOT_RANK else 0
        val filter = stockpiles.get(cell)
        return if (filter != null && filter.accepts(resource)) stockPriorities.getOrDefault(cell, StockPriority.NORMAL).ordinal + 1 else 0
    }

    fun storageJob(person: Colonist, access: (Cell) -> Int): Job? {
        val destinations: MutableList<Cell> = ArrayList<Cell>()
        for (site in buildings.depots()) destinations.addAll(buildings.layout(site.id).inside)
        destinations.addAll(stockpiles.keys)
        var best: Job? = null
        var bestRank = 0
        var nearest = Int.MAX_VALUE
        for (cell in destinations) {
            if (access(cell) < 0) continue
            for (resource in Resource.entries) {
                val rank = storageRank(cell, resource)
                if (rank == 0 || rank < bestRank) continue
                val job =
                    transferJob(
                        person,
                        access,
                        cell,
                        0,
                        resource,
                        storageSpace(cell, resource, person.id),
                        rank,
                    )
                if (job == null) continue
                val distance =
                    access(
                        if (job.action == ColonySnapshot.Action.PICK_UP) job.sourceCell else cell
                    )
                if (rank > bestRank || distance < nearest) {
                    best = job
                    bestRank = rank
                    nearest = distance
                }
            }
        }
        return best
    }

    fun storageSpace(cell: Cell, resource: Resource?, owner: Long): Int {
        val pile = piles.get(cell)
        if (pile != null && pile.resource != resource) return 0
        val item = resource ?: return 0
        val capacity = catalog.items.getValue(item).stackLimit - (pile?.units ?: 0)
        return reservations.storageSpace(cell, resource, capacity, owner)
    }

    fun putDownCargo(person: Colonist, access: (Cell) -> Int): Job {
        val position = person.position
        val resource = person.cargoType
        if (canDrop(person, position) && access(position) >= 0) {
            return Job(ColonySnapshot.Action.DELIVER, 0, null, position, person.cargo, resource)
        }
        // A reassignment inside a full store must respect space promised to other carriers.
        var best: Cell? = null
        var nearest = Int.MAX_VALUE
        for (y in 0..<height) {
            for (x in 0..<width) {
                val cell = Cell(x, y)
                val distance = access(cell)
                if (distance >= 0 && distance < nearest && canDrop(person, cell)) {
                    best = cell
                    nearest = distance
                }
            }
        }
        return if (best == null) Job.IDLE
        else
            Job(
                ColonySnapshot.Action.DELIVER,
                0,
                null,
                best,
                person.cargo,
                resource,
            )
    }

    private fun canDrop(person: Colonist, cell: Cell): Boolean {
        return dropSpace(cell, person.cargoType, person.id) >= person.cargo
    }

    fun deliverySpace(cell: Cell, resource: Resource?, owner: Long): Int = dropSpace(cell, resource, owner)

    private fun dropSpace(cell: Cell, resource: Resource?, owner: Long): Int {
        val compatibleCell =
            storageRank(cell, resource) > 0 ||
                (buildings.buildingAt(cell) == null &&
                    !stockpiles.containsKey(cell) &&
                    !bushes.containsKey(cell) &&
                    !foodPlots.containsKey(cell))
        return if (compatibleCell) storageSpace(cell, resource, owner) else 0
    }

    fun clearPile(
        person: Colonist,
        access: (Cell) -> Int,
        source: Cell,
        stand: Cell?,
        site: Long,
        material: Resource?,
        needed: Int,
    ): Job? {
        val pile = piles.get(source)
        if (pile == null || access(source) < 0) return null
        val resource = pile.resource
        val units = min(catalog.items.getValue(resource).carryLimit, availableUnits(source, resource, person.id))
        if (units <= 0) return null
        if (resource == material && stand != null && needed > 0) {
            return Job(
                ColonySnapshot.Action.PICK_UP,
                site,
                source,
                stand,
                min(units, needed),
                resource,
            )
        }

        var destination: Cell? = null
        var nearest = Int.MAX_VALUE
        var amount = 0
        for (y in 0..<height) {
            for (x in 0..<width) {
                val cell = Cell(x, y)
                val distance = access(cell)
                if (distance < 0 || distance >= nearest) continue
                val space = dropSpace(cell, resource, person.id)
                if (space <= 0) continue
                destination = cell
                nearest = distance
                amount = min(units, space)
            }
        }
        return if (destination == null) null
        else
            Job(
                ColonySnapshot.Action.PICK_UP,
                0,
                source,
                destination,
                amount,
                resource,
            )
    }

    fun transferJob(
        person: Colonist,
        access: (Cell) -> Int,
        dest: Cell?,
        site: Long,
        resource: Resource?,
        requested: Int,
        rank: Int,
        sourceAllowed: (Cell) -> Boolean = { true },
    ): Job? {
        if (requested <= 0) return null
        if (person.cargo > 0) {
            return if (person.cargoType == resource)
                Job(
                    ColonySnapshot.Action.DELIVER,
                    site,
                    null,
                    dest,
                    min(requested, person.cargo),
                    resource,
                )
            else null
        }
        var nearest = Int.MAX_VALUE
        var best: Job? = null
        for (pile in piles.entries) {
            val cell = pile.key
            val distance = access(cell)
            if (
                pile.value.resource != resource ||
                    !sourceAllowed(cell) ||
                    distance < 0 ||
                    distance >= nearest ||
                    (site == 0L && cell == dest) ||
                    storageRank(
                        cell,
                        resource,
                    ) >= rank
            )
                continue
            val available = availableUnits(cell, resource, person.id)
            val units = min(catalog.items.getValue(pile.value.resource).carryLimit, min(requested, available))
            if (units > 0) {
                nearest = distance
                best = Job(ColonySnapshot.Action.PICK_UP, site, cell, dest, units, resource)
            }
        }
        return best
    }

    fun unreservedMaterialNeeded(site: ColonySnapshot.Building, owner: Long): Int =
        site.cost() - site.delivered - reservations.incoming(site.id, owner)

    fun hasTransferMaterials(person: Colonist, job: Job): Boolean = when (job.action) {
        ColonySnapshot.Action.PICK_UP -> person.cargo == 0 && availableUnits(job.sourceCell, job.resource, person.id) >= job.units
        ColonySnapshot.Action.DELIVER -> person.cargoType == job.resource && person.cargo >= job.units
        else -> error("La tarea no es un traslado")
    }

    fun bindAvailablePickup(owner: Long, job: Job, cell: Cell): Job? {
        val pile = piles[cell] ?: return null
        if (job.sourceStackId != 0L && job.sourceStackId != pile.id) return null
        if (availableUnits(cell, job.resource, owner) < job.units) return null
        return job.withSourceStack(pile.id)
    }

    fun availableUnits(cell: Cell, resource: Resource?, owner: Long): Int {
        val pile = piles.get(cell)
        if (pile == null || pile.resource != resource) return 0
        return reservations.available(cell, pile.id, pile.units, owner)
    }

    private fun addUnits(cell: Cell, resource: Resource, units: Int, importedWood: Int = 0, stackId: Long = 0) {
        val current = piles[cell]
        if (current == null) {
            piles[cell] = ItemStack(resource, units, importedWood, if (stackId == 0L) allocateStackId() else stackId)
        } else {
            check(current.resource == resource) { "Pilas incompatibles" }
            piles[cell] = current.copy(units = current.units + units, importedWood = current.importedWood + importedWood)
        }
    }

    fun takeUnits(cell: Cell, units: Int, carrying: Boolean): ItemStack {
        val pile = piles.getValue(cell)
        val remaining = pile.units - units
        val importedWood = min(pile.importedWood, units)
        if (remaining == 0) piles.remove(cell)
        else piles[cell] = pile.copy(units = remaining, importedWood = pile.importedWood - importedWood)
        return ItemStack(pile.resource, units, importedWood, if (remaining > 0 && carrying) allocateStackId() else pile.id)
    }

    fun isReturnGround(cell: Cell?, resource: Resource?): Boolean {
        val zone = stockpiles.get(cell)
        return !bushes.containsKey(cell) &&
            !foodPlots.containsKey(cell) &&
            (zone == null || zone.accepts(resource))
    }

    /**
     * Plans all outputs before depositing any. Existing compatible piles take priority over empty
     * cells.
     */
    fun planReturns(
        destinations: List<Cell>,
        products: Map<Resource, Int>,
        importedWood: Int = 0,
    ): Map<Cell, ItemStack>? {
        val drops: MutableMap<Cell, ItemStack> = TreeMap<Cell, ItemStack>()
        val ordered: MutableList<Cell> = ArrayList<Cell>(destinations)
        ordered.sortBy(::sharedReturnSpace)
        var importedRemaining = importedWood
        for (resource in Resource.entries) {
            var remaining: Int = products.getOrDefault(resource, 0)
            for (cell in ordered) {
                if (remaining == 0) break
                if (drops.containsKey(cell) || !isReturnGround(cell, resource)) continue
                val units = min(remaining, storageSpace(cell, resource, 0))
                if (units > 0) {
                    val imported = if (resource == Resource.WOOD) min(units, importedRemaining) else 0
                    drops[cell] = ItemStack(resource, units, imported)
                    importedRemaining -= imported
                    remaining -= units
                }
            }
            if (remaining > 0) return null
        }
        return drops
    }

    private fun sharedReturnSpace(cell: Cell): Boolean {
        val filter = stockpiles.get(cell)
        return !piles.containsKey(cell) &&
            (filter == null || filter == Stockpile.ANY) &&
            people.none { person: Colonist -> isStorageTransferTo(person.job, cell) }
    }

    fun depositReturns(drops: Map<Cell, ItemStack>, returnedKind: Resource? = null, stackId: Long = 0) {
        val lastPortion = if (stackId == 0L) null else drops.entries.lastOrNull { it.value.resource == returnedKind }?.key
        for ((cell, pile) in drops) {
            addUnits(cell, pile.resource, pile.units, pile.importedWood, if (cell == lastPortion) stackId else 0)
        }
    }

    companion object {
        const val TREE_WOOD: Int = 6
        const val CHOP_TICKS: Int = 12
        const val CARRY_LIMIT: Int = 4
        const val STACK_LIMIT: Int = 16
        const val DEPOT_RANK: Int = 4

        fun isStorageTransferTo(job: Job, cell: Cell): Boolean {
            return (job.action == ColonySnapshot.Action.PICK_UP ||
                job.action == ColonySnapshot.Action.DELIVER) &&
                job.buildingId == 0L &&
                cell == job.destination
        }
    }
}
