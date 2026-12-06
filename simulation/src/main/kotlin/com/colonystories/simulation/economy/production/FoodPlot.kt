package com.colonystories.simulation.economy.production

import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.world.WorldCalendar.Day
import com.colonystories.simulation.world.WorldCalendar.Season
import kotlin.math.max
import kotlin.math.min

/** Producción pendiente en una parcela o en el nido de un gallinero. */
data class FoodPlot(
    val kind: Kind,
    val growth: Int,
    val moisture: Int,
    val units: Int,
    val definition: ContentCatalog.CropDefinition = ContentCatalog.STANDARD.crops.getValue(kind),
) {
    enum class Kind(val label: String) {
        VEGETABLE("Huerta de lechuga"),
        ORCHARD("Manzano injertado"),
        COOP("Gallinero"),
    }

    fun afterHarvest(): FoodPlot {
        return copy(growth = if (kind == Kind.VEGETABLE) 0 else growth, units = 0)
    }

    fun nextDay(day: Day): FoodPlot {
        var evaporation = max(2, day.high / 5) + (if (day.daylightMinutes() > 800) 1 else 0)
        if (kind == Kind.ORCHARD) evaporation = max(2, evaporation - 2)
        val water = (moisture + day.rainMm - evaporation).coerceIn(0, MAX_MOISTURE)
        return when (kind) {
            Kind.VEGETABLE -> growVegetables(day, water)
            Kind.ORCHARD -> growFruit(day, water)
            Kind.COOP -> this
        }
    }

    private fun growVegetables(day: Day, water: Int): FoodPlot {
        if (day.low < -5) return copy(growth = max(0, growth - 3), moisture = water, units = 0)
        if (units > 0) return copy(moisture = water)
        val mean = day.meanTemperature()
        val gain =
            if (water < 7 || mean < 6 || day.high >= 32) 0
            else (if (mean >= 12 && mean <= 20) 4 else 2)
        val progress = min(definition.growth, growth + gain)
        return copy(growth = progress, moisture = water, units = if (progress == definition.growth) definition.yield else 0)
    }

    private fun growFruit(day: Day, water: Int): FoodPlot {
        if (day.season == Season.WINTER) return copy(growth = 0, moisture = water, units = 0)
        if (growth == fruitSet) return FoodPlot(kind, growth, water, units)
        if (day.season == Season.AUTUMN) {
            return if (growth == definition.growth) copy(growth = fruitSet, moisture = water, units = definition.yield)
            else copy(moisture = water, units = 0)
        }
        var gain = if (water < 5) 0 else (day.meanTemperature() - 5).coerceIn(0, 12)
        if (day.season == Season.SPRING && day.low < -1) gain = -12
        val progress = (growth + gain).coerceIn(0, definition.growth)
        return copy(growth = progress, moisture = water, units = 0)
    }

    fun status(season: Season): String {
        if (units > 0)
            return when (kind) {
                Kind.VEGETABLE -> "Lechuga lista para cosechar"
                Kind.ORCHARD -> "Manzanas listas para cosechar"
                Kind.COOP -> "Huevos en el nido"
            }
        return when (kind) {
            Kind.VEGETABLE -> "Crecimiento " + growth * 100 / definition.growth + " %"
            Kind.ORCHARD ->
                when (season) {
                    Season.WINTER -> "Reposo invernal"
                    Season.SPRING -> "Brotación y floración"
                    Season.SUMMER -> "Maduración " + growth * 100 / definition.growth + " %"
                    Season.AUTUMN ->
                        if (growth == fruitSet) "Cosechado esta temporada"
                        else "Fin de la temporada"
                }

            Kind.COOP ->
                if (season == Season.WINTER) "Postura baja por días cortos"
                else "Esperando la próxima puesta"
        }
    }

    fun moisturePercent(): Int {
        return moisture * 100 / MAX_MOISTURE
    }

    private val fruitSet: Int get() = definition.growth + 1

    init {

        val growthLimit: Int =
            when (kind) {
                Kind.VEGETABLE -> definition.growth
                Kind.ORCHARD -> fruitSet
                Kind.COOP -> definition.growth - 1
            }
        val validYield =
            when (kind) {
                Kind.VEGETABLE -> units == (if (growth == definition.growth) definition.yield else 0)
                Kind.ORCHARD -> units == 0 || (growth == fruitSet && units == definition.yield)
                Kind.COOP -> units in 0..definition.yield
            }
        require(
            !(growth < 0 ||
                growth > growthLimit ||
                moisture < 0 ||
                moisture > MAX_MOISTURE ||
                !validYield)
        ) {
            "Producción de comida inválida"
        }
    }

    companion object {
        private const val MAX_MOISTURE = 50
        const val NEST_CAPACITY = 6

        fun start(kind: Kind, definition: ContentCatalog.CropDefinition = ContentCatalog.STANDARD.crops.getValue(kind)): FoodPlot {
            return FoodPlot(kind, 0, definition.moisture, 0, definition)
        }
    }
}
