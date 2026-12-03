package com.colonystories.economy.internal;

import com.colonystories.simulation.WorldCalendar.Day;
import com.colonystories.simulation.WorldCalendar.Season;

import java.util.Objects;

/** Producción pendiente en una parcela o en el nido de un gallinero. */
public record FoodPlot(Kind kind, int growth, int moisture, int units) {
    private static final int MAX_MOISTURE = 50;
    private static final int VEGETABLE_GROWTH = 18;
    private static final int ORCHARD_GROWTH = 270;
    private static final int FRUIT_SET = ORCHARD_GROWTH + 1;
    private static final int EGG_PROGRESS = 4;
    private static final int LETTUCE_YIELD = 6;
    private static final int APPLE_YIELD = 8;
    private static final int NEST_CAPACITY = 6;
    public static final int HENS_PER_COOP = 2;

    public enum Kind {
        VEGETABLE("Huerta de lechuga"), ORCHARD("Manzano injertado"), COOP("Gallinero");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public FoodPlot {
        Objects.requireNonNull(kind);
        int growthLimit = switch (kind) {
            case VEGETABLE -> VEGETABLE_GROWTH;
            case ORCHARD -> FRUIT_SET;
            case COOP -> EGG_PROGRESS - 1;
        };
        boolean validYield = switch (kind) {
            case VEGETABLE -> units == (growth == VEGETABLE_GROWTH ? LETTUCE_YIELD : 0);
            case ORCHARD -> units == 0 || (growth == FRUIT_SET && units == APPLE_YIELD);
            case COOP -> units >= 0 && units <= NEST_CAPACITY && units % HENS_PER_COOP == 0;
        };
        if (growth < 0 || growth > growthLimit || moisture < 0 || moisture > MAX_MOISTURE || !validYield) {
            throw new IllegalArgumentException("Producción de comida inválida");
        }
    }

    public static FoodPlot start(Kind kind) {
        return new FoodPlot(kind, 0, 32, 0);
    }

    public FoodPlot afterHarvest() {
        return new FoodPlot(kind, kind == Kind.VEGETABLE ? 0 : growth, moisture, 0);
    }

    public FoodPlot nextDay(Day day, boolean pasture) {
        int evaporation = Math.max(2, day.high() / 5) + (day.daylightMinutes() > 800 ? 1 : 0);
        if (kind == Kind.ORCHARD) evaporation = Math.max(2, evaporation - 2);
        int water = Math.clamp(moisture + day.rainMm() - evaporation, 0, MAX_MOISTURE);
        return switch (kind) {
            case VEGETABLE -> growVegetables(day, water);
            case ORCHARD -> growFruit(day, water);
            case COOP -> layEggs(day, water, pasture);
        };
    }

    private FoodPlot growVegetables(Day day, int water) {
        if (day.low() < -5) return new FoodPlot(kind, Math.max(0, growth - 3), water, 0);
        if (units > 0) return new FoodPlot(kind, growth, water, units);
        int mean = day.meanTemperature();
        int gain = water < 7 || mean < 6 || day.high() >= 32 ? 0 : (mean >= 12 && mean <= 20 ? 4 : 2);
        int progress = Math.min(VEGETABLE_GROWTH, growth + gain);
        return new FoodPlot(kind, progress, water, progress == VEGETABLE_GROWTH ? LETTUCE_YIELD : 0);
    }

    private FoodPlot growFruit(Day day, int water) {
        if (day.season() == Season.WINTER) return new FoodPlot(kind, 0, water, 0);
        if (growth == FRUIT_SET) return new FoodPlot(kind, growth, water, units);
        if (day.season() == Season.AUTUMN) {
            return growth == ORCHARD_GROWTH ? new FoodPlot(kind, FRUIT_SET, water, APPLE_YIELD)
                    : new FoodPlot(kind, growth, water, 0);
        }
        int gain = water < 5 ? 0 : Math.clamp(day.meanTemperature() - 5, 0, 12);
        if (day.season() == Season.SPRING && day.low() < -1) gain = -12;
        int progress = Math.clamp(growth + gain, 0, ORCHARD_GROWTH);
        return new FoodPlot(kind, progress, water, 0);
    }

    private FoodPlot layEggs(Day day, int water, boolean pasture) {
        if (!pasture || water < 5 || day.low() < -4 || day.high() > 34 || units >= NEST_CAPACITY)
            return new FoodPlot(kind, growth, water, units);
        int light = day.daylightMinutes();
        int gain = light >= 810 ? 4 : light >= 720 ? 2 : light >= 690 ? 1 : 0;
        int progress = growth + gain;
        return new FoodPlot(kind, progress % EGG_PROGRESS, water,
                Math.min(NEST_CAPACITY, units + progress / EGG_PROGRESS * HENS_PER_COOP));
    }

    public String status(Season season) {
        if (units > 0) return switch (kind) {
            case VEGETABLE -> "Lechuga lista para cosechar";
            case ORCHARD -> "Manzanas listas para cosechar";
            case COOP -> "Huevos en el nido";
        };
        return switch (kind) {
            case VEGETABLE -> "Crecimiento " + growth * 100 / VEGETABLE_GROWTH + " %";
            case ORCHARD -> switch (season) {
                case WINTER -> "Reposo invernal";
                case SPRING -> "Brotación y floración";
                case SUMMER -> "Maduración " + growth * 100 / ORCHARD_GROWTH + " %";
                case AUTUMN -> growth == FRUIT_SET ? "Cosechado esta temporada" : "Fin de la temporada";
            };
            case COOP -> season == Season.WINTER ? "Postura baja por días cortos" : "Esperando la próxima puesta";
        };
    }

    public int moisturePercent() {
        return moisture * 100 / MAX_MOISTURE;
    }
}
