package com.colonystories.simulation.world.generation

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.navigation.Routes
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.StatefulRandom
import com.colonystories.simulation.world.WorldSnapshot
import java.util.ArrayList
import java.util.HashSet
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Genera el terreno y las provisiones iniciales a partir de la semilla y la plantilla de escenario. */
internal object Clearing {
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

    private val ADDITIONAL_NAMES =
        listOf("Clara", "Darío", "Elena", "Félix", "Greta", "Hugo", "Inés", "Julián", "Lara", "Mateo")

    fun generate(
        name: String, seed: Long, catalog: ContentCatalog, scenario: ContentCatalog.ScenarioDefinition,
    ): WorldSnapshot {
        val centerX = scenario.width / 2
        val centerY = scenario.height / 2
        val offsetX = centerX - 32
        val offsetY = centerY - 32
        val population = scenario.population
        val bushRations = catalog.deposits.getValue(ContentCatalog.Deposit.BUSH).yield
        val map = WorldMap(scenario.width, scenario.height, Terrain.GRASS)
        val trees: MutableMap<Cell, Tree> = TreeMap<Cell, Tree>()
        val random = StatefulRandom(seed)
        val phase = random.nextInt(628) / 100.0
        for (y in 0..<scenario.height) {
            val river = centerX + 16 + 3 * sin(y * 0.16 + phase) + 2 * sin(y * 0.31)
            for (x in 0..<scenario.width) {
                val bank = abs(x - river)
                val clearing = ((x - centerX) / 8.0).pow(2.0) + ((y - centerY) / 6.0).pow(2.0)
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
            trees[tree.plus(offsetX, offsetY)] = Tree(false, 0)
        }
        val forage = STARTING_FORAGE.mapKeys { (cell, _) -> cell.plus(offsetX, offsetY) }
        forage.forEach { (cell, terrain) -> map.setTerrain(cell.x, cell.y, terrain) }

        val bushes = TreeMap<Cell, Bush>()
        for (cell in STARTING_BUSHES) bushes[cell.plus(offsetX, offsetY)] = Bush(false, bushRations)
        if (scenario.extraBushRadius > 0) {
            for (dx in -scenario.extraBushRadius..scenario.extraBushRadius) {
                val cell = Cell(centerX + dx, centerY - 4)
                if (cell !in trees) bushes[cell] = Bush(false, bushRations)
            }
        }

        val camp = Cell(centerX, centerY)
        val stackLimit = catalog.items.getValue(Resource.FOOD).stackLimit
        val supplies = (1..scenario.rations).chunked(stackLimit).mapIndexed { index, rations ->
            camp.plus(index / 4, index % 4) to ItemStack(Resource.FOOD, rations.size)
        }.toMap()
        val positions = mutableListOf(camp.plus(-1, 0), camp.plus(1, 0)).apply {
            removeAll(supplies.keys)
        }
        if (population > positions.size) {
            val occupied = positions.toSet() + supplies.keys + forage.keys + bushes.keys + trees.keys
            val available = buildList {
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val cell = camp.plus(dx, dy)
                        if (cell !in occupied && catalog.terrain.getValue(map.terrainAt(cell.x, cell.y)) > 0) add(cell)
                    }
                }
            }.sortedWith(compareBy<Cell> { if (it.y - centerY in -3..3) 0 else 1 }.thenBy(camp::distanceTo).thenBy { it })
            positions.addAll(available.take(population - positions.size))
        }
        val names = listOf("Alba", "Bruno") + ADDITIONAL_NAMES
        val people = positions.mapIndexed { index, position ->
            val nameOfColonist = names.getOrElse(index) { "Colono ${index + 1}" }
            Colonist(index + 1L, nameOfColonist, position, ColonySnapshot.Role.FREE, 0, Job.IDLE)
        }
        return WorldSnapshot(
                name,
                0,
                people.size + 1L,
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
                catalog,
            )
            .withStartingRocks(forage.keys)
    }

    fun addStartingRocks(
        map: MapSnapshot,
        colony: ColonySnapshot,
        reservedGround: Set<Cell>,
        catalog: ContentCatalog,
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
                catalog.terrain.getValue(map.terrainAt(cell.x, cell.y)) > 0 &&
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

}
