package com.colonystories.simulation;

import java.time.LocalDate;
import java.time.LocalTime;

/** Calendario y clima templado austral. La semilla y la fecha bastan para reproducirlo. */
public final class WorldCalendar {
    public static final int TICKS_PER_DAY = 120;
    private static final int START_TICK_OF_DAY = TICKS_PER_DAY / 3;
    private static final int MINUTES_PER_DAY = 24 * 60;
    private static final LocalDate START_DATE = LocalDate.of(1, 9, 1);
    private static final double LATITUDE = StrictMath.toRadians(-37.24);

    // Normales mensuales aproximadas de Tandil Aero (SMN, 1991–2020).
    private static final int[] LOW = {13, 13, 11, 7, 5, 2, 1, 2, 4, 7, 9, 12};
    private static final int[] HIGH = {28, 27, 25, 21, 17, 13, 13, 15, 17, 20, 23, 27};
    private static final int[] WET_CHANCE = {25, 25, 25, 24, 19, 18, 20, 17, 23, 28, 29, 23};
    private static final int[] RAIN_ON_WET_DAY = {14, 14, 12, 13, 9, 9, 7, 11, 9, 10, 11, 10};

    private WorldCalendar() {}

    public enum Season {
        SPRING("Primavera"), SUMMER("Verano"), AUTUMN("Otoño"), WINTER("Invierno");

        public final String label;

        Season(String label) {
            this.label = label;
        }
    }

    public record Day(LocalDate date, Season season, int low, int high, int rainMm,
            int sunriseMinute, int sunsetMinute) {
        public int daylightMinutes() {
            return sunsetMinute - sunriseMinute;
        }

        public int meanTemperature() {
            return (low + high) / 2;
        }
    }

    public record Reading(Day day, LocalTime time) {
        private int minute() {
            return time.getHour() * 60 + time.getMinute();
        }

        public boolean isDaylight() {
            return minute() >= day.sunriseMinute() && minute() < day.sunsetMinute();
        }

        public double daylight() {
            int minutesFromEdge = Math.min(minute() - day.sunriseMinute(), day.sunsetMinute() - minute());
            return Math.clamp((minutesFromEdge + 35) / 95.0, 0, 1);
        }

        public int temperature() {
            // La mínima cae cerca del amanecer. La máxima llega a media tarde.
            int peak = 15 * 60;
            int daylightRise = peak - day.sunriseMinute();
            int elapsed = Math.floorMod(minute() - day.sunriseMinute(), MINUTES_PER_DAY);
            double warming = elapsed <= daylightRise ? (double) elapsed / daylightRise
                    : (double) (MINUTES_PER_DAY - elapsed) / (MINUTES_PER_DAY - daylightRise);
            return (int) Math.round(day.low() + (day.high() - day.low()) * warming);
        }
    }

    public static Reading at(long tick, long seed) {
        int minute = tickOfDay(tick) * MINUTES_PER_DAY / TICKS_PER_DAY;
        return new Reading(day(dayIndex(tick), seed), LocalTime.of(minute / 60, minute % 60));
    }

    static long dayIndex(long tick) {
        return tick / TICKS_PER_DAY + (tick % TICKS_PER_DAY + START_TICK_OF_DAY) / TICKS_PER_DAY;
    }

    private static int tickOfDay(long tick) {
        return (int) (tick % TICKS_PER_DAY + START_TICK_OF_DAY) % TICKS_PER_DAY;
    }

    static Day day(long index, long seed) {
        LocalDate date = START_DATE.plusDays(index);
        int month = date.getMonthValue();
        Season season = switch (month) {
            case 12, 1, 2 -> Season.SUMMER;
            case 3, 4, 5 -> Season.AUTUMN;
            case 6, 7, 8 -> Season.WINTER;
            default -> Season.SPRING;
        };
        StatefulRandom front = new StatefulRandom(seed ^ (Math.floorDiv(index, 4) * 0x9E3779B97F4A7C15L));
        StatefulRandom daily = new StatefulRandom(~seed ^ (index * 0xBF58476D1CE4E5B9L));
        int temperatureAnomaly = front.nextInt(13) - 6;
        int wetChance = monthly(WET_CHANCE, date) + front.nextInt(33) - 16;
        int rain = daily.nextInt(100) < wetChance ? 1 + daily.nextInt(2 * monthly(RAIN_ON_WET_DAY, date)) : 0;
        int low = monthly(LOW, date) + temperatureAnomaly + daily.nextInt(7) - 3;
        int high = monthly(HIGH, date) + temperatureAnomaly + daily.nextInt(7) - 3;
        if (rain > 0) {
            low++;
            high -= 2;
        }
        // Día solar local. La declinación cambia con la inclinación de la Tierra a lo largo del año.
        double angle = 2 * StrictMath.PI * (date.getDayOfYear() + 10) / date.lengthOfYear();
        double declination = StrictMath.toRadians(-23.44) * StrictMath.cos(angle);
        double horizon = StrictMath.toRadians(-0.833);
        double hourAngle = StrictMath.acos((StrictMath.sin(horizon)
                - StrictMath.sin(LATITUDE) * StrictMath.sin(declination))
                / (StrictMath.cos(LATITUDE) * StrictMath.cos(declination)));
        int halfDay = (int) Math.round(720 * hourAngle / StrictMath.PI);
        return new Day(date, season, low, Math.max(low + 2, high), rain, 720 - halfDay, 720 + halfDay);
    }

    private static int monthly(int[] values, LocalDate date) {
        int month = date.getMonthValue() - 1;
        int offset = date.getDayOfMonth() - 15;
        int adjacent = Math.floorMod(month + Integer.signum(offset), values.length);
        return (int) Math.round(values[month] + (values[adjacent] - values[month]) * Math.abs(offset) / 31.0);
    }
}
