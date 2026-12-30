package com.argoagentic.hex.keyboard

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayDecorTest {
    @Test fun garlandRunsFromDecember25ToJanuary8() {
        assertFalse(HolidayDecor.inSeason(LocalDate.of(2026, 12, 24)))
        assertTrue(HolidayDecor.inSeason(LocalDate.of(2026, 12, 25)))
        assertTrue(HolidayDecor.inSeason(LocalDate.of(2026, 12, 31)))
        assertTrue(HolidayDecor.inSeason(LocalDate.of(2027, 1, 1)))
        assertTrue(HolidayDecor.inSeason(LocalDate.of(2027, 1, 8)))
        assertFalse(HolidayDecor.inSeason(LocalDate.of(2027, 1, 9)))
        assertFalse(HolidayDecor.inSeason(LocalDate.of(2026, 11, 30)))
    }

    @Test fun snowRunsOncePerDayAndOnlyInSeason() {
        val day = LocalDate.of(2026, 12, 28)
        assertTrue(HolidayDecor.shouldSnow(day, null))
        assertTrue(HolidayDecor.shouldSnow(day, "2026-12-27"))
        assertFalse(HolidayDecor.shouldSnow(day, "2026-12-28"))
        assertFalse(HolidayDecor.shouldSnow(LocalDate.of(2026, 12, 24), null))
    }

    @Test fun cardShowsOnlyInSeasonAndNeverInPasswordFields() {
        assertTrue(HolidayDecor.showCard(LocalDate.of(2026, 12, 25), secure = false))
        assertTrue(HolidayDecor.showCard(LocalDate.of(2027, 1, 8), secure = false))
        assertFalse(HolidayDecor.showCard(LocalDate.of(2026, 12, 25), secure = true))
        assertFalse(HolidayDecor.showCard(LocalDate.of(2026, 12, 24), secure = false))
    }
}
