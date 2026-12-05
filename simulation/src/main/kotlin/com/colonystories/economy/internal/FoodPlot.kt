package com.colonystories.economy.internal

import com.colonystories.simulation.WorldCalendar.Day
import com.colonystories.simulation.WorldCalendar.Season
import kotlin.math.max
import kotlin.math.min

/** Producción pendiente en una parcela o en el nido de un gallinero. */
data class FoodPlot(val kind: Kind, val growth: Int, val moisture: Int, val units: Int) {
    enum class Kind(val label: String) {
        VEGETABLE("Huerta de lechuga"),
        ORCHARD("Manzano injertado"),
        COOP("Gallinero"),
    }

    fun afterHarvest(): FoodPlot {
        return FoodPlot(kind, if (kind == Kind.VEGETABLE) 0 else growth, moisture, 0)
    }

    fun nextDay(day: Day, pasture: Boolean): FoodPlot {
        var evaporation = max(2, day.high / 5) + (if (day.daylightMinutes() > 800) 1 else 0)
        if (kind == Kind.ORCHARD) evaporation = max(2, evaporation - 2)
        val water = (moisture + day.rainMm - evaporation).coerceIn(0, MAX_MOISTURE)
        return when (kind) {
            Kind.VEGETABLE -> growVegetables(day, water)
            Kind.ORCHARD -> growFruit(day, water)
            Kind.COOP -> layEggs(day, water, pasture)
        }
    }

    private fun growVegetables(day: Day, water: Int): FoodPlot {
        if (day.low < -5) return FoodPlot(kind, max(0, growth - 3), water, 0)
        if (units > 0) return FoodPlot(kind, growth, water, units)
        val mean = day.meanTemperature()
        val gain =
            if (water < 7 || mean < 6 || day.high >= 32) 0
            else (if (mean >= 12 && mean <= 20) 4 else 2)
        val progress = min(VEGETABLE_GROWTH, growth + gain)
        return FoodPlot(
            kind,
            progress,
            water,
            if (progress == VEGETABLE_GROWTH) LETTUCE_YIELD else 0,
        )
    }

    private fun growFruit(day: Day, water: Int): FoodPlot {
        if (day.season == Season.WINTER) return FoodPlot(kind, 0, water, 0)
        if (growth == FRUIT_SET) return FoodPlot(kind, growth, water, units)
        if (day.season == Season.AUTUMN) {
            return if (growth == ORCHARD_GROWTH) FoodPlot(kind, FRUIT_SET, water, APPLE_YIELD)
            else FoodPlot(kind, growth, water, 0)
        }
        var gain = if (water < 5) 0 else (day.meanTemperature() - 5).coerceIn(0, 12)
        if (day.season == Season.SPRING && day.low < -1) gain = -12
        val progress = (growth + gain).coerceIn(0, ORCHARD_GROWTH)
        return FoodPlot(kind, progress, water, 0)
    }

    private fun layEggs(day: Day, water: Int, pasture: Boolean): FoodPlot {
        if (!pasture || water < 5 || day.low < -4 || day.high > 34 || units >= NEST_CAPACITY)
            return FoodPlot(
                kind,
                growth,
                water,
                units,
            )
        val light = day.daylightMinutes()
        val gain = if (light >= 810) 4 else if (light >= 720) 2 else if (light >= 690) 1 else 0
        val progress = growth + gain
        return FoodPlot(
            kind,
            progress % EGG_PROGRESS,
            water,
            min(NEST_CAPACITY, units + progress / EGG_PROGRESS * HENS_PER_COOP),
        )
    }

    fun status(season: Season): String {
        if (units > 0)
            return when (kind) {
                Kind.VEGETABLE -> "Lechuga lista para cosechar"
                Kind.ORCHARD -> "Manzanas listas para cosechar"
                Kind.COOP -> "Huevos en el nido"
            }
        return when (kind) {
            Kind.VEGETABLE -> "Crecimiento " + growth * 100 / VEGETABLE_GROWTH + " %"
            Kind.ORCHARD ->
                when (season) {
                    Season.WINTER -> "Reposo invernal"
                    Season.SPRING -> "Brotación y floración"
                    Season.SUMMER -> "Maduración " + growth * 100 / ORCHARD_GROWTH + " %"
                    Season.AUTUMN ->
                        if (growth == FRUIT_SET) "Cosechado esta temporada"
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

    init {

        val growthLimit: Int =
            when (kind) {
                Kind.VEGETABLE -> VEGETABLE_GROWTH
                Kind.ORCHARD -> FRUIT_SET
                Kind.COOP -> EGG_PROGRESS - 1
            }
        val validYield =
            when (kind) {
                Kind.VEGETABLE -> units == (if (growth == VEGETABLE_GROWTH) LETTUCE_YIELD else 0)
                Kind.ORCHARD -> units == 0 || (growth == FRUIT_SET && units == APPLE_YIELD)
                Kind.COOP -> units >= 0 && units <= NEST_CAPACITY && units % HENS_PER_COOP == 0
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
        private const val VEGETABLE_GROWTH = 18
        private const val ORCHARD_GROWTH = 270
        private val FRUIT_SET: Int = ORCHARD_GROWTH + 1
        private const val EGG_PROGRESS = 4
        private const val LETTUCE_YIELD = 6
        private const val APPLE_YIELD = 8
        private const val NEST_CAPACITY = 6
        const val HENS_PER_COOP: Int = 2

        fun start(kind: Kind): FoodPlot {
            return FoodPlot(kind, 0, 32, 0)
        }
    }
}
