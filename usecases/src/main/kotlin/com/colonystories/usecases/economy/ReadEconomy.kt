package com.colonystories.usecases.economy

import com.colonystories.usecases.UseCase
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldCalendar.Season
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

/** Read-only economic contracts built from the session's already captured snapshot. */
object ReadEconomy : UseCase<WorldSnapshot, ReadEconomy.View> {
    val READ = UseCases.Key<WorldSnapshot, View>("economy.read")
    val FORAGE = UseCases.Key<ForageRequest, Int>("economy.forage")
    val ROCK_BLOCKAGE = UseCases.Key<RockRequest, String>("economy.rockBlockage")

    data class ForageRequest(val world: WorldState, val cell: Cell)

    data class RockRequest(val world: WorldState, val cell: Cell)

    fun register(useCases: UseCases) {
        useCases.register(READ, this)
        useCases.register(FORAGE) { it.world.colony().forageAt(it.cell) }
        useCases.register(ROCK_BLOCKAGE) { it.world.colony().rockBlockage(it.cell) }
    }

    enum class Goods(val label: String) {
        WOOD("madera"),
        FOOD("comida"),
        STONE("piedra"),
    }

    enum class PlotKind(val label: String) {
        VEGETABLE("Huerta de lechuga"),
        ORCHARD("Manzano injertado"),
        COOP("Gallinero"),
    }

    data class Tree(val marked: Boolean, val progress: Int)

    data class Bush(val marked: Boolean, val units: Int)

    data class Rock(val marked: Boolean, val progress: Int)

    data class Pile(val resource: Goods, val units: Int)

    data class Plot(
        val kind: PlotKind,
        val units: Int,
        val capacity: Int,
        val moisturePercent: Int,
        val status: String,
    )

    data class Cargo(val resource: Goods?, val units: Int)

    override fun execute(input: WorldSnapshot): View =
        View(checkNotNull(input.colony), input.calendar().day.season, input.catalog)

    private fun Resource.goods(): Goods =
        when (this) {
            Resource.WOOD -> Goods.WOOD
            Resource.FOOD -> Goods.FOOD
            Resource.STONE -> Goods.STONE
        }

    class View
    internal constructor(private val snapshot: ColonySnapshot, private val season: Season, private val catalog: ContentCatalog) {
        val wood = total(Resource.WOOD)
        val food = total(Resource.FOOD)
        val stone = total(Resource.STONE)
        val carried = snapshot.colonists.sumOf { it.cargo }
        private val cargo =
            snapshot.colonists.associate { it.id to Cargo(it.cargoType?.goods(), it.cargo) }

        fun woodShortfall(): Long {
            val needed = snapshot.buildings.sumOf { building ->
                if (building.id in snapshot.dismantling || building.material() != Resource.WOOD ||
                    (building.complete && !building.needsRepair())
                ) 0L else (building.cost() - building.delivered).toLong()
            }
            val inTransit = snapshot.colonists.sumOf { if (it.cargoType == Resource.WOOD) it.cargo.toLong() else 0L }
            return (needed - wood - inTransit).coerceAtLeast(0)
        }

        private fun total(resource: Resource): Int =
            snapshot.piles.values.sumOf {
                if (it.resource == resource) it.units else 0
            }

        fun treeAt(cell: Cell): Tree? = snapshot.trees[cell]?.let { Tree(it.marked, it.progress) }

        fun bushAt(cell: Cell): Bush? = snapshot.bushes[cell]?.let { Bush(it.marked, it.units) }

        fun rockAt(cell: Cell): Rock? = snapshot.rocks[cell]?.let { Rock(it.marked, it.progress) }

        fun plotAt(cell: Cell): Plot? =
            snapshot.foodPlots[cell]?.let {
                val kind =
                    when (it.kind) {
                        FoodPlot.Kind.VEGETABLE -> PlotKind.VEGETABLE
                        FoodPlot.Kind.ORCHARD -> PlotKind.ORCHARD
                        FoodPlot.Kind.COOP -> PlotKind.COOP
                    }
                Plot(kind, it.units, it.definition.yield, it.moisturePercent(), it.status(season))
            }

        fun pileAt(cell: Cell): Pile? =
            snapshot.piles[cell]?.let { Pile(it.resource.goods(), it.units) }

        fun stockpileAt(cell: Cell): Designations.StockFilter? =
            when (snapshot.stockpiles[cell]) {
                Stockpile.ANY -> Designations.StockFilter.ANY
                Stockpile.WOOD -> Designations.StockFilter.WOOD
                Stockpile.FOOD -> Designations.StockFilter.FOOD
                Stockpile.STONE -> Designations.StockFilter.STONE
                null -> null
            }

        fun stockPriorityAt(cell: Cell): StockPriority = snapshot.stockPriority(cell)

        fun cargo(personId: Long): Cargo = cargo.getValue(personId)

        fun unitsAt(cell: Cell, goods: Goods): Int =
            snapshot.unitsAt(
                cell,
                when (goods) {
                    Goods.WOOD -> Resource.WOOD
                    Goods.FOOD -> Resource.FOOD
                    Goods.STONE -> Resource.STONE
                },
            )

        val stackLimit
            get() = catalog.items.values.maxOf { it.stackLimit }

        val carryLimit
            get() = catalog.items.values.maxOf { it.carryLimit }

        val chopTicks
            get() = catalog.deposits.getValue(ContentCatalog.Deposit.TREE).work

        val treeWood
            get() = catalog.deposits.getValue(ContentCatalog.Deposit.TREE).yield

        val quarryWork
            get() = catalog.deposits.getValue(ContentCatalog.Deposit.ROCK).work

        val rockStone
            get() = catalog.deposits.getValue(ContentCatalog.Deposit.ROCK).yield

    }
}
