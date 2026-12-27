package com.argoagentic.hex.textfix

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFixRulesTest {
    @Test fun introducedEmDashBecomesAComma() {
        assertEquals("Hello, world", HumanText.refine("Hello world", "Hello — world", "en"))
        assertEquals("Привет, мир", HumanText.refine("Привет мир", "Привет — мир", "ru"))
    }

    @Test fun introducedAiPhrasesAndInflatedWordsAreRemoved() {
        assertEquals("This is a test.", HumanText.refine("This is a test.", "In conclusion, this is a test.", "en"))
        assertEquals("This is important.", HumanText.refine("This is fine.", "This is crucial.", "en"))
        assertEquals("Это тест.", HumanText.refine("Это тест.", "Важно отметить, это тест.", "ru"))
        assertEquals("Привет, мир", HumanText.refine("Привет мир", "Привет — мир", "ru"))
    }

    @Test fun wordsTheOriginalUsedStay() {
        assertEquals("This is crucial.", HumanText.refine("This is crucial.", "This is crucial.", "en"))
        assertEquals("Это ключевой момент.", HumanText.refine("Это ключевой момент.", "Это ключевой момент.", "ru"))
    }

    @Test fun englishGuardKeepsCloseCorrections() {
        assertEquals("I have an apple.", EnglishGuard.guard("i has a apple", "I have an apple."))
        assertEquals("She doesn't like apples.", EnglishGuard.guard("She dont like apples.", "She doesn't like apples."))
        assertEquals("This sentence has a typo.", EnglishGuard.guard("This sentense has a typo.", "This sentence has a typo."))
    }

    @Test fun englishGuardRejectsMeaningChanges() {
        assertEquals("can you fix this speling please", EnglishGuard.guard("can you fix this speling please", "Can you fix this problem please?"))
        assertEquals("I beleive you", EnglishGuard.guard("I beleive you", "I receive you"))
    }
}
