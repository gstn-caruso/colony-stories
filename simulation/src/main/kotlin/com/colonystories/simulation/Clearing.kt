package com.colonystories.simulation

import com.colonystories.economy.internal.Bush
import com.colonystories.economy.internal.ItemStack
import com.colonystories.economy.internal.Resource
import com.colonystories.economy.internal.Rock
import com.colonystories.economy.internal.Tree
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.Job
import java.util.ArrayList
import java.util.HashSet
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal object Clearing {
    private const val BUSH_RATIONS = 4
    private val STARTING_FORAGE = mapOf(
        Cell(29, 31) to Terrain.GRASS,
        Cell(30, 31) to Terrain.GRASS,
        Cell(33, 31) to Terrain.GRASS,
        Cell(34, 31) to Terrain.GRASS,
        Cell(30, 32) to Terrain.SOIL,
        Cell(34, 32) to Terrain.SOIL,
    )
    private val STARTING_BUSHES: List<Cell> =
        listOf(
            Cell(29, 27),
            Cell(31, 27),
            Cell(31, 26),
            Cell(32, 28),
            Cell(34, 28),
            Cell(34, 26),
        )

    fun generate(name: String, seed: Long): WorldSnapshot {
        val size = 64
        val map = WorldMap(size, size, Terrain.GRASS)
        val trees: MutableMap<Cell, Tree> = TreeMap<Cell, Tree>()
        val random = StatefulRandom(seed)
        val phase = random.nextInt(628) / 100.0
        for (y in 0..<size) {
            val river = 48 + 3 * sin(y * 0.16 + phase) + 2 * sin(y * 0.31)
            for (x in 0..<size) {
                val bank = abs(x - river)
                val clearing = ((x - 32) / 8.0).pow(2.0) + ((y - 32) / 6.0).pow(2.0)
                val meadow = clearing < 1.35
                var terrain = Terrain.GRASS
                if (bank < 2.0) terrain = Terrain.WATER
                else if (bank < 3.0) terrain = Terrain.SAND
                else if (meadow && sin(x * 0.41 + phase) + cos(y * 0.65) > 1.2)
                    terrain = Terrain.SOIL
                map.setTerrain(x, y, terrain)
                val density = 25 + 15 * sin(x * 0.45 + phase) * cos(y * 0.4)
                if (!meadow && bank > 3 && random.nextInt(100) < density) {
                    trees.put(Cell(x, y), Tree(false, 0))
                }
            }
        }
        for (tree in
            listOf(
                Cell(26, 32),
                Cell(26, 34),
                Cell(37, 36),
                Cell(39, 31),
                Cell(28, 28),
                Cell(33, 37),
            )) {
            trees.put(tree, Tree(false, 0))
        }
        STARTING_FORAGE.forEach { (cell, terrain) -> map.setTerrain(cell.x, cell.y, terrain) }
        val people: List<Colonist> =
            listOf(
                Colonist(1, "Alba", Cell(31, 32), ColonySnapshot.Role.FREE, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(33, 32), ColonySnapshot.Role.FREE, 0, Job.IDLE),
            )
        val bushes: MutableMap<Cell, Bush> = TreeMap<Cell, Bush>()
        for (cell in STARTING_BUSHES) bushes.put(cell, Bush(false, BUSH_RATIONS))
        val supplies = mapOf(Cell(32, 32) to ItemStack(Resource.FOOD, people.size))
        return WorldSnapshot(
                name,
                0,
                3,
                seed,
                random.state(),
                1,
                map.snapshot(),
                mutableListOf<ScheduledCommand>(),
                ColonySnapshot(
                    trees,
                    bushes,
                    supplies,
                    emptyMap(),
                    mutableListOf<Building>(),
                    people,
                ),
            )
            .let { world -> world.withStartingRocks(STARTING_FORAGE.keys) }
    }

    fun addStartingRocks(
        map: MapSnapshot,
        colony: ColonySnapshot,
        reservedGround: Set<Cell>,
    ): ColonySnapshot {
        val rocks: MutableMap<Cell, Rock> = TreeMap<Cell, Rock>(colony.rocks)
        val occupied: MutableSet<Cell> = HashSet<Cell>(colony.piles.keys)
        occupied.addAll(colony.stockpiles.keys)
        occupied.addAll(colony.bushes.keys)
        occupied.addAll(colony.foodPlots.keys)
        occupied.addAll(reservedGround)
        val blocked: MutableSet<Cell> = HashSet<Cell>()
        val bedFeet: MutableSet<Cell> = HashSet<Cell>()
        for (building in colony.buildings) {
            val layout = building.layout()
            occupied.addAll(layout.footprint)
            layout.approach?.let(occupied::add)
            if (building.complete) {
                blocked.addAll(layout.blocked)
                if (building.type == BuildingType.BED) bedFeet.add(layout.footprint.first())
            }
        }
        for (person in colony.colonists) {
            occupied.add(person.position)
            person.job.source?.let(occupied::add)
            person.job.destination?.let(occupied::add)
            person.pausedJob.source?.let(occupied::add)
            person.pausedJob.destination?.let(occupied::add)
        }
        val open = { cell: Cell ->
            map.contains(cell.x, cell.y) &&
                map.terrainAt(cell.x, cell.y).walkable() &&
                !colony.trees.containsKey(cell) &&
                !blocked.contains(cell) &&
                !rocks.containsKey(cell)
        }
        val candidates: MutableList<Cell> = ArrayList<Cell>()
        for (y in 0..<map.height) {
            for (x in 0..<map.width) {
                val cell = Cell(x, y)
                if (open(cell) && !occupied.contains(cell)) candidates.add(cell)
            }
        }
        val center = Cell(map.width / 2, map.height / 2)
        for (preferred in listOf(center.plus(-2, -6), center.plus(1, -6))) {
            if (rocks.size >= 2) break
            val settlers =
                colony.colonists.map { person: Colonist ->
                    val start = person.position
                    Routes.unweighted(
                        map.width,
                        map.height,
                        start,
                        { cell: Cell -> open(cell) || (cell == start && bedFeet.contains(start)) },
                    )
                }
            val rock =
                candidates
                    .asSequence()
                    .filter(open)
                    .filter { cell -> settlers.any { it.distance(cell) >= 0 } }
                    .sortedWith(compareBy<Cell> { it.distanceTo(preferred) }.thenBy { it })
                    .firstOrNull { preservesAccess(map, it, open) }
            if (rock != null) rocks.put(rock, Rock(false, 0))
        }
        return colony.withRocks(rocks)
    }

    private fun preservesAccess(map: MapSnapshot, rock: Cell, open: (Cell) -> Boolean): Boolean {
        val neighbors = rock.neighbors().filter(open)
        if (neighbors.isEmpty()) return false
        val after: Routes =
            Routes.unweighted(
                map.width,
                map.height,
                neighbors.first(),
                { cell: Cell -> cell != rock && open(cell) },
            )
        return neighbors.all { after.distance(it) >= 0 }
    }

    fun supplyLegacyColony(map: MapSnapshot, colony: ColonySnapshot): ColonySnapshot {
        val walls: MutableSet<Cell> = HashSet<Cell>()
        val occupied: MutableSet<Cell> = HashSet<Cell>(colony.piles.keys)
        occupied.addAll(colony.stockpiles.keys)
        for (building in colony.buildings) {
            val layout = building.layout()
            if (building.complete) walls.addAll(layout.walls)
            occupied.addAll(layout.footprint)
            layout.approach?.let(occupied::add)
        }
        for (person in colony.colonists) {
            if (person.job.destination != null) person.job.destination.let(occupied::add)
        }
        val camp: Cell = colony.colonists.first().position
        val access: Routes =
            Routes.unweighted(
                map.width,
                map.height,
                camp,
                { cell: Cell ->
                    map.contains(cell.x, cell.y) &&
                        map.terrainAt(cell.x, cell.y).walkable() &&
                        !walls.contains(cell) &&
                        !colony.trees.containsKey(cell)
                },
            )
        val clear: MutableList<Cell> = ArrayList<Cell>()
        for (y in 0..<map.height) {
            for (x in 0..<map.width) {
                val cell = Cell(x, y)
                if (!occupied.contains(cell) && access.distance(cell) >= 0) clear.add(cell)
            }
        }
        if (clear.isEmpty()) return colony
        clear.sortWith(compareBy(access::distance).thenBy { it })
        val supplies: Cell = clear.removeFirst()
        val piles: MutableMap<Cell, ItemStack> = TreeMap<Cell, ItemStack>(colony.piles)
        piles.put(supplies, ItemStack(Resource.FOOD, colony.colonists.size))
        val bushes: MutableMap<Cell, Bush> = TreeMap<Cell, Bush>()
        clear.sortBy { abs(access.distance(it) - 5) }
        clear.take(STARTING_BUSHES.size).forEach { cell: Cell ->
            bushes.put(cell, Bush(false, BUSH_RATIONS))
        }
        return ColonySnapshot(
            colony.trees,
            bushes,
            piles,
            colony.stockpiles,
            colony.buildings,
            colony.colonists,
            colony.foodPlots,
            colony.professionSlots,
            relationships = colony.relationships,
            lastConversation = colony.lastConversation,
        )
    }
}
