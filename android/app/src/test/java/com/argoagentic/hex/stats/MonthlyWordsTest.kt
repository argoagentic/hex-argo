package com.argoagentic.hex.stats

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonthlyWordsTest {
    @Test fun wordsAreNormalizedAndNumbersAndShortWordsAreDropped() {
        assertEquals("привет", MonthlyWords.normalize("Привет"))
        assertNull(MonthlyWords.normalize("я"))
        assertNull(MonthlyWords.normalize("123"))
        assertEquals(listOf("hello", "world", "hello"), MonthlyWords.extractWords("Hello, world! 42 hello"))
    }

    @Test fun monthKeepsThirtyDaysIncludingToday() {
        val today = LocalDate.of(2026, 12, 30)
        assertEquals("2026-12-01", MonthlyWords.cutoffDay(today))
    }

    @Test fun contextNextPrefersTheTypedPairsThenFrequentWords() {
        val pairs = mapOf(("hello" to "world") to 5, ("hello" to "there") to 2, ("other" to "thing") to 9)
        val words = mapOf("hello" to 10, "world" to 7, "friend" to 4, "there" to 2)
        assertEquals(listOf("world", "there", "friend"), MonthlyWords.rankNext("hello", pairs, words))
        assertEquals(listOf("hello", "world", "friend"), MonthlyWords.rankNext(null, pairs, words))
    }
}
