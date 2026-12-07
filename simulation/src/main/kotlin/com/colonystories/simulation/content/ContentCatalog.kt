package com.colonystories.simulation.content

import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.map.Terrain
import java.util.Map.copyOf as immutableMap

/** Rules and starting conditions captured with each world. IDs are the stable domain enum names. */
class ContentCatalog(
    terrain: Map<Terrain, Int>,
    buildings: Map<BuildingType, BuildingDefinition>,
    deposits: Map<Deposit, DepositDefinition>,
    crops: Map<FoodPlot.Kind, CropDefinition>,
    items: Map<Resource, ItemDefinition>,
    professions: Map<Role, String>,
    val hens: HenDefinition,
    scenarios: Map<Scenario, ScenarioDefinition>,
) {
    val terrain: Map<Terrain, Int> = definitions("catalog_terrain", Terrain.entries, terrain) { id, ticks ->
        if (id == Terrain.WATER) ticks == -1 else ticks in 1..Terrain.MAX_MOVEMENT_TICKS
    }
    val buildings: Map<BuildingType, BuildingDefinition> =
        definitions("catalog_buildings", BuildingType.entries, buildings) { id, rule ->
            val validUnits = if (id == BuildingType.DIRT_FLOOR) rule.units == 0 else rule.units in 1..Economy.STACK_LIMIT
            rule.label.isNotBlank() && validUnits && rule.work in 2..10_000 &&
                if (id == BuildingType.FAMILY_HOME || id == BuildingType.SCHOOL) rule.width == id.width && rule.height == id.height
                else if (id.hasRoof()) rule.width in 3..16 && rule.height in 3..16
                else rule.width == id.width && rule.height == id.height
        }
    val deposits: Map<Deposit, DepositDefinition> =
        definitions("catalog_resources", Deposit.entries, deposits) { id, rule ->
            rule.work in (if (id == Deposit.BUSH) 0..0 else 1..10_000) &&
                rule.yield in 1..Economy.STACK_LIMIT
        }
    val crops: Map<FoodPlot.Kind, CropDefinition> =
        definitions("catalog_crops", FoodPlot.Kind.entries, crops) { id, rule ->
            rule.label.isNotBlank() && rule.moisture in 0..50 && rule.growth in 1..10_000 &&
                rule.yield in 1..Economy.STACK_LIMIT &&
                (id != FoodPlot.Kind.COOP || rule.growth == HenSnapshot.EGG_PROGRESS)
        }
    val items: Map<Resource, ItemDefinition> =
        definitions("catalog_items", Resource.entries, items) { _, rule ->
            rule.label.isNotBlank() && rule.stackLimit in Economy.CARRY_LIMIT..Economy.STACK_LIMIT &&
                rule.carryLimit in 1..Economy.CARRY_LIMIT
        }
    val professions: Map<Role, String> =
        definitions("catalog_professions", Role.entries, professions) { _, label -> label.isNotBlank() }
    val scenarios: Map<Scenario, ScenarioDefinition> =
        definitions("catalog_scenarios", Scenario.entries, scenarios) { id, rule ->
            if (id == Scenario.TECHNICAL) {
                rule.width in 1..512 && rule.height in 1..512 && rule.population == 0 &&
                    rule.rations == 0 && rule.extraBushRadius == 0
            } else {
                rule.width in 48..512 && rule.height in 48..512 && rule.population in 2..32 &&
                    rule.rations in 1..(32 * this.items.getValue(Resource.FOOD).stackLimit) &&
                    rule.extraBushRadius in 0..4
            }
        }

    init {
        val coop = this.buildings.getValue(BuildingType.COOP)
        require(hens.perCoop in 1..(coop.width - 2) * (coop.height - 2) && hens.startHunger in 0..100) {
            "Definición inválida en catalog_species, ID HEN"
        }
        for ((id, rule) in this.deposits) {
            require(rule.yield <= this.items.getValue(id.item).stackLimit) {
                "Definición inválida en catalog_resources, ID $id"
            }
        }
        for ((id, rule) in this.crops) {
            require(rule.yield <= this.items.getValue(Resource.FOOD).stackLimit) {
                "Definición inválida en catalog_crops, ID $id"
            }
        }
        require(TradePartner.entries.all { it.terms.wood <= this.items.getValue(Resource.WOOD).stackLimit }) {
            "Definición inválida en catalog_items, ID WOOD"
        }
    }

    enum class Deposit(val item: Resource) { TREE(Resource.WOOD), ROCK(Resource.STONE), BUSH(Resource.FOOD) }
    enum class Scenario { TECHNICAL, CLEARING, EXPANDED }

    data class BuildingDefinition(
        val label: String, val width: Int, val height: Int, val material: Resource, val units: Int, val work: Int,
    ) {
        val salvage: Int get() = (units + 1) / 2
        val dismantleWork: Int get() = work / 2
    }
    data class DepositDefinition(val work: Int, val yield: Int)
    data class CropDefinition(val label: String, val growth: Int, val moisture: Int, val yield: Int)
    data class ItemDefinition(val label: String, val stackLimit: Int, val carryLimit: Int)
    data class HenDefinition(val perCoop: Int, val startHunger: Int)
    data class ScenarioDefinition(
        val width: Int, val height: Int, val population: Int, val rations: Int, val extraBushRadius: Int,
    )

    override fun equals(other: Any?): Boolean =
        other is ContentCatalog && terrain == other.terrain && buildings == other.buildings &&
            deposits == other.deposits && crops == other.crops && items == other.items &&
            professions == other.professions && hens == other.hens && scenarios == other.scenarios

    override fun hashCode(): Int = listOf(terrain, buildings, deposits, crops, items, professions, hens, scenarios).hashCode()

    companion object {
        private fun <K : Enum<K>, V> definitions(
            table: String, ids: List<K>, rows: Map<K, V>, valid: (K, V) -> Boolean,
        ): Map<K, V> {
            for (id in ids) {
                require(rows[id]?.let { valid(id, it) } == true) { "Definición inválida en $table, ID $id" }
            }
            return immutableMap(rows)
        }

        /** Defaults for isolated simulation use without a repository. The game loads content-v1.sql. */
        val STANDARD by lazy {
            ContentCatalog(
                Terrain.entries.associateWith(Terrain::movementTicks),
                BuildingType.entries.associateWith(BuildingType::definition),
                mapOf(
                    Deposit.TREE to DepositDefinition(Economy.CHOP_TICKS, Economy.TREE_WOOD),
                    Deposit.ROCK to DepositDefinition(Rock.WORK, Rock.YIELD),
                    Deposit.BUSH to DepositDefinition(0, 4),
                ),
                mapOf(
                    FoodPlot.Kind.VEGETABLE to CropDefinition(FoodPlot.Kind.VEGETABLE.label, 18, 32, 6),
                    FoodPlot.Kind.ORCHARD to CropDefinition(FoodPlot.Kind.ORCHARD.label, 270, 32, 8),
                    FoodPlot.Kind.COOP to CropDefinition(FoodPlot.Kind.COOP.label, 4, 32, 6),
                ),
                Resource.entries.associateWith { ItemDefinition(it.label, Economy.STACK_LIMIT, Economy.CARRY_LIMIT) },
                Role.entries.associateWith { it.label },
                HenDefinition(HenSnapshot.HENS_PER_COOP, 26),
                mapOf(
                    Scenario.TECHNICAL to ScenarioDefinition(16, 16, 0, 0, 0),
                    Scenario.CLEARING to ScenarioDefinition(64, 64, 2, 2, 0),
                    Scenario.EXPANDED to ScenarioDefinition(128, 128, 12, 12, 4),
                ),
            )
        }
    }
}
