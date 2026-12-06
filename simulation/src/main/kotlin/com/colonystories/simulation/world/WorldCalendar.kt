package com.colonystories.simulation.world

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Calendario y clima templado austral. La semilla y la fecha bastan para reproducirlo. */
object WorldCalendar {
    const val TICKS_PER_DAY: Int = 120
    private const val START_TICK_OF_DAY = TICKS_PER_DAY / 3
    private const val MINUTES_PER_DAY = 24 * 60
    private val START_DATE: LocalDate = LocalDate.of(1, 9, 1)
    private val LATITUDE = StrictMath.toRadians(-37.24)

    // Normales mensuales aproximadas de Tandil Aero (SMN, 1991–2020).
    private val LOW = intArrayOf(13, 13, 11, 7, 5, 2, 1, 2, 4, 7, 9, 12)
    private val HIGH = intArrayOf(28, 27, 25, 21, 17, 13, 13, 15, 17, 20, 23, 27)
    private val WET_CHANCE = intArrayOf(25, 25, 25, 24, 19, 18, 20, 17, 23, 28, 29, 23)
    private val RAIN_ON_WET_DAY = intArrayOf(14, 14, 12, 13, 9, 9, 7, 11, 9, 10, 11, 10)

    fun at(tick: Long, seed: Long): Reading {
        return Reading(day(dayIndex(tick), seed), time(tick))
    }

    fun dayIndex(tick: Long): Long {
        return tick / TICKS_PER_DAY + (tick % TICKS_PER_DAY + START_TICK_OF_DAY) / TICKS_PER_DAY
    }

    private fun tickOfDay(tick: Long): Int {
        return (tick % TICKS_PER_DAY + START_TICK_OF_DAY).toInt() % TICKS_PER_DAY
    }

    fun date(tick: Long): LocalDate = START_DATE.plusDays(dayIndex(tick))

    fun time(tick: Long): LocalTime {
        val minute = tickOfDay(tick) * MINUTES_PER_DAY / TICKS_PER_DAY
        return LocalTime.of(minute / 60, minute % 60)
    }

    fun day(index: Long, seed: Long): Day {
        val date = START_DATE.plusDays(index)
        val month = date.getMonthValue()
        val season =
            when (month) {
                12,
                1,
                2 -> Season.SUMMER
                3,
                4,
                5 -> Season.AUTUMN
                6,
                7,
                8 -> Season.WINTER
                else -> Season.SPRING
            }
        val front = StatefulRandom(seed xor (Math.floorDiv(index, 4) * -0x61c8864680b583ebL))
        val daily = StatefulRandom(seed.inv() xor (index * -0x40a7b892e31b1a47L))
        val temperatureAnomaly = front.nextInt(13) - 6
        val wetChance = monthly(WET_CHANCE, date) + front.nextInt(33) - 16
        val rain =
            if (daily.nextInt(100) < wetChance)
                1 + daily.nextInt(2 * monthly(RAIN_ON_WET_DAY, date))
            else 0
        var low = monthly(LOW, date) + temperatureAnomaly + daily.nextInt(7) - 3
        var high = monthly(HIGH, date) + temperatureAnomaly + daily.nextInt(7) - 3
        if (rain > 0) {
            low++
            high -= 2
        }
        // Día solar local. La declinación cambia con la inclinación de la Tierra a lo largo del
        // año.
        val angle = 2 * StrictMath.PI * (date.getDayOfYear() + 10) / date.lengthOfYear()
        val declination = StrictMath.toRadians(-23.44) * StrictMath.cos(angle)
        val horizon = StrictMath.toRadians(-0.833)
        val hourAngle =
            StrictMath.acos(
                (StrictMath.sin(horizon) - StrictMath.sin(LATITUDE) * StrictMath.sin(declination)) /
                    (StrictMath.cos(LATITUDE) * StrictMath.cos(declination))
            )
        val halfDay = Math.round(720 * hourAngle / StrictMath.PI).toInt()
        return Day(date, season, low, max(low + 2, high), rain, 720 - halfDay, 720 + halfDay)
    }

    private fun monthly(values: IntArray, date: LocalDate): Int {
        val month = date.getMonthValue() - 1
        val offset = date.getDayOfMonth() - 15
        val adjacent = Math.floorMod(month + Integer.signum(offset), values.size)
        return Math.round(values[month] + (values[adjacent] - values[month]) * abs(offset) / 31.0)
            .toInt()
    }

    enum class Season(val label: String) {
        SPRING("Primavera"),
        SUMMER("Verano"),
        AUTUMN("Otoño"),
        WINTER("Invierno"),
    }

    data class Day(
        val date: LocalDate,
        val season: Season,
        val low: Int,
        val high: Int,
        val rainMm: Int,
        val sunriseMinute: Int,
        val sunsetMinute: Int,
    ) {
        fun daylightMinutes(): Int {
            return sunsetMinute - sunriseMinute
        }

        fun meanTemperature(): Int {
            return (low + high) / 2
        }
    }

    data class Reading(val day: Day, val time: LocalTime) {
        private fun minute(): Int {
            return time.getHour() * 60 + time.getMinute()
        }

        val isDaylight: Boolean
            get() = minute() >= day.sunriseMinute && minute() < day.sunsetMinute

        fun daylight(): Double {
            val minutesFromEdge = min(minute() - day.sunriseMinute, day.sunsetMinute - minute())
            return Math.clamp((minutesFromEdge + 35) / 95.0, 0.0, 1.0)
        }

        fun temperature(): Int {
            // La mínima cae cerca del amanecer. La máxima llega a media tarde.
            val peak = 15 * 60
            val daylightRise = peak - day.sunriseMinute
            val elapsed = Math.floorMod(minute() - day.sunriseMinute, MINUTES_PER_DAY)
            val warming =
                if (elapsed <= daylightRise) elapsed.toDouble() / daylightRise
                else (MINUTES_PER_DAY - elapsed).toDouble() / (MINUTES_PER_DAY - daylightRise)
            return Math.round(day.low + (day.high - day.low) * warming).toInt()
        }
    }
}
