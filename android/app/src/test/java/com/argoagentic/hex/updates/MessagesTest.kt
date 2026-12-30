package com.argoagentic.hex.updates

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesTest {
    private fun m(id: String, words: List<String> = emptyList(), from: String? = null, to: String? = null,
                  min: Int = 0, lang: List<String> = emptyList()) =
        FeedMessage(id, "text $id", "https://argoagentic.com/m/$id", words, from, to, min, lang)

    @Test fun scheduleShowsOnFirstAndEveryTenthLaunch() {
        assertTrue(Messages.scheduledLaunch(1))
        assertFalse(Messages.scheduledLaunch(2))
        assertFalse(Messages.scheduledLaunch(9))
        assertTrue(Messages.scheduledLaunch(10))
        assertFalse(Messages.scheduledLaunch(19))
        assertTrue(Messages.scheduledLaunch(20))
    }

    @Test fun mainMessageOverridesEveryContextMessage() {
        val feed = MessageFeed(m("main"), listOf(m("ad", words = listOf("boosty"))))
        val picked = feed.select(LocalDate.of(2026, 12, 30), 21, "ru") { 99 to 99 }
        assertEquals("main", picked?.id)
    }

    @Test fun contextMessageChecksDateVersionLanguageAndMonthlyWords() {
        val feed = MessageFeed(null, listOf(m("ad", words = listOf("boosty", "донат"), from = "2026-12-30",
            to = "2027-01-31", min = 21, lang = listOf("ru"))))
        val today = LocalDate.of(2026, 12, 30)
        assertNull(feed.select(today, 20, "ru") { 1 to 1 })
        assertNull(feed.select(today, 21, "en") { 1 to 1 })
        assertNull(feed.select(today, 21, "ru") { 0 to 0 })
        assertNull(feed.select(LocalDate.of(2027, 2, 1), 21, "ru") { 1 to 1 })
        val picked = feed.select(today, 21, "ru") { 2 to 5 }
        assertEquals("ad", picked?.id)
    }

    @Test fun bestContextMessageWinsByDistinctMatchesThenOccurrences() {
        val feed = MessageFeed(null, listOf(m("one", words = listOf("a", "b")), m("two", words = listOf("a"))))
        val picked = feed.select(LocalDate.of(2026, 12, 30), 21, "ru") { words -> if (words.size == 2) 2 to 2 else 1 to 9 }
        assertEquals("one", picked?.id)
    }
}
