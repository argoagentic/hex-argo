package com.argoagentic.hex.stats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardStatsTest {
    private fun stats(
        manualChars: Long = 0, manualWords: Long = 0, manualActiveMs: Long = 0,
        voiceChars: Long = 0, voiceWords: Long = 0, voiceCount: Long = 0, voiceMs: Long = 0,
    ) = UsageStats(keyboardOpens = 3, manualChars = manualChars, manualWords = manualWords, manualActiveMs = manualActiveMs,
        voiceChars = voiceChars, voiceWords = voiceWords, voiceCount = voiceCount, voiceMs = voiceMs,
        textChecks = 0, fixes = 0, updateDownloads = 0)

    @Test fun littleTypingUsesTheDefaultSpeedAndMarksTheEstimate() {
        val little = stats(manualChars = 99, manualActiveMs = 60_000)
        assertFalse(little.personalSpeedKnown)
        assertEquals(150.0, little.manualCharsPerMinute, 0.001)
        val enoughChars = stats(manualChars = 100, manualActiveMs = 4_999)
        assertFalse(enoughChars.personalSpeedKnown)
        val enough = stats(manualChars = 100, manualActiveMs = 5_000)
        assertTrue(enough.personalSpeedKnown)
        assertEquals(1200.0, enough.manualCharsPerMinute, 0.001)
    }

    @Test fun savedTimeComparesTypingAtThePersonalSpeedWithVoiceTime() {
        // 120 chars/min means 60 chars take 30 s; a 10 s dictation saves 20 s.
        val s = stats(manualChars = 600, manualActiveMs = 300_000, voiceChars = 60, voiceMs = 10_000)
        assertEquals(20_000.0, s.savedMs, 0.001)
    }

    @Test fun slowDictationNeverShowsNegativeSavings() {
        val s = stats(manualChars = 600, manualActiveMs = 300_000, voiceChars = 10, voiceMs = 60_000)
        assertEquals(0.0, s.savedMs, 0.001)
    }

    @Test fun pausesLongerThanFiveSecondsDoNotCountAsTypingTime() {
        assertEquals(1_000L, KeyboardStats.activeGapMs(10_000, 11_000))
        assertEquals(5_000L, KeyboardStats.activeGapMs(10_000, 15_000))
        assertEquals(0L, KeyboardStats.activeGapMs(10_000, 15_001))
        assertEquals(0L, KeyboardStats.activeGapMs(-1, 20_000))
        assertEquals(0L, KeyboardStats.activeGapMs(20_000, 10_000))
    }

    @Test fun statisticsStorageKeepsOnlyNumbersNeverText() {
        val source = listOf(File("src/main/java/com/argoagentic/hex/stats/KeyboardStats.kt")).first { it.isFile }.readText()
        assertFalse(source.contains("putString"))
        assertFalse(source.contains("putStringSet"))
        assertTrue(source.contains("putLong"))
    }
}
