package com.argoagentic.hex.textfix

import java.util.Locale

/** Keeps rewritten or generated text free of the English and Russian AI-writing tics: introduced em dashes,
 * stock transitions and inflated vocabulary. A word the original already used stays as the person wrote it. */
internal object HumanText {
    private val emDash = Regex("[\\s]*[—–]+[\\s]*")

    private val leadingEn = listOf(
        "in conclusion", "to sum up", "in summary", "overall", "ultimately",
        "it's worth noting that", "it is worth noting that",
        "it's important to note that", "it is important to note that",
    )
    private val leadingRu = listOf(
        "важно отметить", "стоит подчеркнуть", "необходимо понимать", "важно понимать",
        "в заключение", "подводя итог", "в целом", "таким образом",
        "в современном быстро меняющемся мире",
    )

    private val wordsEn = listOf(
        "delve into" to "look at", "delves into" to "looks at", "delve" to "dig",
        "crucial" to "important", "pivotal" to "central", "robust" to "solid",
        "seamless" to "smooth", "seamlessly" to "smoothly",
        "leverage" to "use", "leveraging" to "using",
        "foster" to "help", "fostering" to "helping",
        "landscape" to "field", "tapestry" to "mix", "testament to" to "sign of",
        "underscore" to "show", "underscores" to "shows", "showcase" to "show",
        "vibrant" to "lively", "meticulous" to "careful", "meticulously" to "carefully",
        "intricate" to "complex", "multifaceted" to "varied", "holistic" to "whole",
        "game-changer" to "big change", "game changer" to "big change", "paradigm shift" to "shift",
        "navigate" to "handle", "navigating" to "handling", "realm" to "area",
        "unlock" to "open", "unlocking" to "opening",
        "empower" to "help", "empowering" to "helping", "elevate" to "raise", "elevating" to "raising",
        "in today's fast-paced world" to "", "in the modern world" to "",
    )
    private val wordsRu = listOf(
        "важно отметить" to "", "стоит подчеркнуть" to "", "необходимо понимать" to "",
        "важно понимать" to "", "в современном быстро меняющемся мире" to "",
        "давайте рассмотрим" to "рассмотрим", "давайте погрузимся" to "перейдём к делу",
        "в заключение" to "", "подводя итог" to "",
        "играет ключевую роль" to "важен", "играют ключевую роль" to "важны",
        "ключевой" to "главный", "ключевая" to "главная", "ключевое" to "главное", "ключевые" to "главные",
        "поворотный" to "важный", "поворотная" to "важная", "поворотное" to "важное",
        "бесшовный" to "плавный", "бесшовная" to "плавная", "бесшовное" to "плавное", "бесшовные" to "плавные",
        "многоаспектный" to "сложный", "многоаспектная" to "сложная", "многоаспектное" to "сложное",
        "раскрыть потенциал" to "развить", "синергия" to "совместная работа",
        "является свидетельством" to "показывает",
    )

    fun refine(original: String, generated: String, language: String): String {
        if (generated.isBlank()) return generated
        val lang = language.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        var out = generated
        if ("**" !in original) out = out.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        if ("__" !in original) out = out.replace(Regex("__(.+?)__"), "$1")
        val originalDashes = Regex("[—–]").findAll(original).count()
        val generatedDashes = Regex("[—–]").findAll(out).count()
        if (generatedDashes > originalDashes) {
            if (originalDashes == 0) {
                out = emDash.replace(out, ", ")
            } else {
                var left = originalDashes
                out = Regex("[—–]").replace(out) { match ->
                    if (left > 0) { left--; match.value } else ","
                }
            }
        }
        out = removeLeadingFillers(out, original, if (lang == "ru") leadingRu else leadingEn)
        out = replaceIntroduced(out, original, if (lang == "ru") wordsRu else wordsEn)
        out = cleanup(out)
        return out
    }

    private fun removeLeadingFillers(text: String, original: String, phrases: List<String>): String {
        var out = text
        val lowerOriginal = original.lowercase(Locale.ROOT)
        for (phrase in phrases) {
            if (phrase in lowerOriginal) continue
            val pattern = Regex("(?iu)(^|(?<=[.!?]\\s)|(?<=\\n))\\s*(?:${Regex.escape(phrase)})(?:\\s*[,:;—–-]\\s*|\\s+)")
            out = pattern.replace(out, "$1")
        }
        return if (out != text) capitalizeStarts(out) else out
    }

    private fun replaceIntroduced(text: String, original: String, pairs: List<Pair<String, String>>): String {
        var out = text
        val lowerOriginal = original.lowercase(Locale.ROOT)
        for ((from, to) in pairs) {
            if (from.lowercase(Locale.ROOT) in lowerOriginal) continue
            val pattern = Regex("(?iu)(?<![\\p{L}\\p{N}])${Regex.escape(from)}(?![\\p{L}\\p{N}])")
            out = pattern.replace(out) { match ->
                if (to.isEmpty()) "" else adaptCase(match.value, to)
            }
        }
        return out
    }

    private fun adaptCase(source: String, replacement: String): String {
        if (replacement.isEmpty()) return replacement
        if (source.length > 1 && source == source.uppercase(Locale.ROOT)) return replacement.uppercase(Locale.ROOT)
        val first = source.firstOrNull()
        if (first != null && first.isUpperCase()) {
            return replacement.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        }
        return replacement
    }

    private fun cleanup(text: String): String = text
        .replace(Regex("[ \\t]+([,.;:!?])"), "$1")
        .replace(Regex(",\\s*([.!?;:])"), "$1")
        .replace(Regex("\\s{2,}"), " ")
        .replace(Regex(" +\n"), "\n")
        .lines().joinToString("\n") { it.trim() }.trim()

    private fun capitalizeStarts(text: String): String =
        Regex("(^|[.!?]\\s+|\\n)([a-z\\u0430-\\u044F\\u0451])").replace(text) { m ->
            m.groupValues[1] + m.groupValues[2].uppercase(Locale.ROOT)
        }
}
