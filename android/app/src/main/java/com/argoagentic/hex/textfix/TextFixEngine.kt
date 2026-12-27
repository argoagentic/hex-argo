package com.argoagentic.hex.textfix

import java.io.File

/** Runs the downloaded model for [language], then keeps the result close to the person's own wording. */
internal object TextFixEngine {
    fun correct(language: FixLanguage, modelDir: File, text: String): String {
        val raw = when (language) {
            FixLanguage.Russian -> {
                val corrector = SageCorrector(modelDir)
                try { corrector.correct(text) } finally { corrector.close() }
            }
            FixLanguage.English -> {
                val corrector = EnglishCorrector(modelDir)
                try { corrector.correct(text) } finally { corrector.close() }
            }
        }
        val guarded = if (language == FixLanguage.English) EnglishGuard.guard(text, raw) else raw
        return HumanText.refine(text, guarded, language.code)
    }
}
