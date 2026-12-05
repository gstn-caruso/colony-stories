package com.colonystories.economy

import com.colonystories.UseCase
import com.colonystories.UseCases
import com.colonystories.economy.internal.Economy
import com.colonystories.economy.internal.FoodPlot
import com.colonystories.economy.internal.Resource
import com.colonystories.economy.internal.Rock as DomainRock
import com.colonystories.economy.internal.Stockpile
import com.colonystories.simulation.Cell
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.WorldCalendar.Season
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState

/** Read-only economic contracts built from the session's already captured snapshot. */
object ReadEconomy : UseCase<WorldSnapshot, ReadEconomy.View> {
    val READ = UseCases.Key<WorldSnapshot, View>("economy.read")
    val HAS_PASTURE = UseCases.Key<PastureRequest, Boolean>("economy.hasPasture")
    val ROCK_BLOCKAGE = UseCases.Key<RockRequest, String>("economy.rockBlockage")

    data class PastureRequest(val world: WorldState, val nest: Cell)

    data class RockRequest(val world: WorldState, val cell: Cell)

    fun register(useCases: UseCases) {
        useCases.register(READ, this)
        useCases.register(HAS_PASTURE) { it.world.colony().coopHasPasture(it.nest) }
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
        val moisturePercent: Int,
        val status: String,
    )

    data class Cargo(val resource: Goods?, val units: Int)

    override fun execute(input: WorldSnapshot): View =
        View(checkNotNull(input.colony), input.calendar().day.season)

    private fun Resource.goods(): Goods =
        when (this) {
            Resource.WOOD -> Goods.WOOD
            Resource.FOOD -> Goods.FOOD
            Resource.STONE -> Goods.STONE
        }

    class View
    internal constructor(private val snapshot: ColonySnapshot, private val season: Season) {
        val wood = total(Resource.WOOD)
        val food = total(Resource.FOOD)
        val stone = total(Resource.STONE)
        val carried = snapshot.colonists.sumOf { it.cargo }
        private val cargo =
            snapshot.colonists.associate { it.id to Cargo(it.cargoType?.goods(), it.cargo) }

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
                Plot(kind, it.units, it.moisturePercent(), it.status(season))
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
            get() = Economy.STACK_LIMIT

        val carryLimit
            get() = Economy.CARRY_LIMIT

        val chopTicks
            get() = Economy.CHOP_TICKS

        val treeWood
            get() = Economy.TREE_WOOD

        val quarryWork
            get() = DomainRock.WORK

        val rockStone
            get() = DomainRock.YIELD

        val hensPerCoop
            get() = FoodPlot.HENS_PER_COOP
    }
}
