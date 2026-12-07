package com.colonystories.desktop.art

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class SettlerDressTest {
    @Test
    fun portraitsChangeOnTheBirthdayAndKeepTheUniformAtEveryAdultAge() {
        val birthdays = listOf(0, 1, 3, 6, 10, 13, 16, 18, 35, 50, 65, 75, 85)
        for (age in 0..90) {
            val expected = birthdays.last { it <= age }
            assertEquals(SettlerDress(expected, false), SettlerDress.forAge(age, false))
            assertEquals(SettlerDress(expected, age >= 18), SettlerDress.forAge(age, true))
        }
    }
}
