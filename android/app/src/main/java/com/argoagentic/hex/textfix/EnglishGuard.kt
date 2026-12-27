package com.argoagentic.hex.textfix

import java.util.Locale

/** Keeps the English GEC model from changing meaning or voice: a substitution stays only when the new word is
 * close to the old one (a typo or inflection) or a common grammar pair; a sentence otherwise stays as written. */
internal object EnglishGuard {
    private val words = Regex("[\\p{L}\\p{N}']+")

    private val stopwords = setOf(
        "a", "an", "the", "to", "of", "in", "on", "at", "for", "with", "from", "by", "as",
        "and", "or", "but", "so", "that", "this", "these", "those", "it", "its", "it's",
        "i", "me", "my", "you", "your", "he", "him", "his", "she", "her", "they", "them", "their", "we", "us", "our",
        "is", "am", "are", "was", "were", "be", "been", "being", "have", "has", "had",
        "do", "does", "did", "will", "would", "can", "could", "should", "may", "might", "must",
        "not", "no", "there", "here", "than", "then", "too", "very", "much", "many",
    )

    private val grammarPairs = setOf(
        "was|were", "were|was", "is|are", "are|is", "am|is", "is|am", "has|have", "have|has",
        "do|does", "does|do", "go|goes", "goes|go", "a|an", "an|a", "much|many", "many|much",
        "less|fewer", "fewer|less", "me|i", "i|me", "he|him", "him|he", "she|her", "her|she",
        "they|them", "them|they", "we|us", "us|we", "your|you're", "you're|your", "its|it's", "it's|its",
        "their|they're", "they're|their", "there|their", "their|there", "then|than", "than|then",
        "to|too", "too|to", "loose|lose", "lose|loose", "affect|effect", "effect|affect",
        "of|have", "have|of", "could|can", "can|could", "would|will", "will|would",
    )

    fun guard(original: String, corrected: String): String {
        if (original == corrected) return original
        val separator = Regex("(?<=[.!?])\\s+")
        val originalSentences = original.split(separator)
        val correctedSentences = corrected.split(separator)
        if (originalSentences.size != correctedSentences.size) {
            return if (allowedSentence(original, corrected)) corrected else original
        }
        val out = ArrayList<String>(correctedSentences.size)
        for (i in originalSentences.indices) {
            out.add(if (allowedSentence(originalSentences[i], correctedSentences[i])) correctedSentences[i] else originalSentences[i])
        }
        return out.joinToString(" ")
    }

    private fun allowedSentence(original: String, corrected: String): Boolean {
        val a = words.findAll(original).map { it.value }.toList()
        val b = words.findAll(corrected).map { it.value }.toList()
        if (a.size == b.size) {
            for (i in a.indices) {
                if (!sameWord(a[i], b[i]) && !close(a[i], b[i])) return false
            }
            return true
        }
        // Word counts differ: align equal words with LCS; every paired change and every added or dropped word is checked.
        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (norm(a[i]) == norm(b[j])) 1 + dp[i + 1][j + 1] else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val left = ArrayList<String>()
        val right = ArrayList<String>()
        var i = 0
        var j = 0
        fun checkGap(): Boolean {
            val pairs = minOf(left.size, right.size)
            for (k in 0 until pairs) if (!close(left[k], right[k])) return false
            for (k in pairs until left.size) if (norm(left[k]) !in stopwords) return false
            for (k in pairs until right.size) if (norm(right[k]) !in stopwords) return false
            left.clear(); right.clear()
            return true
        }
        while (i < n || j < m) {
            if (i < n && j < m && norm(a[i]) == norm(b[j])) {
                if (!checkGap()) return false
                i++; j++
            } else if (j < m && (i == n || dp[i][j + 1] >= dp[i + 1][j])) {
                right.add(b[j]); j++
            } else {
                left.add(a[i]); i++
            }
        }
        return checkGap()
    }

    private fun norm(word: String) = word.lowercase(Locale.ROOT).replace("'", "").replace("’", "")
    private fun sameWord(a: String, b: String) = norm(a) == norm(b)
    private fun close(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x == y) return true
        if ("$x|$y" in grammarPairs) return true
        if (x.isEmpty() || y.isEmpty()) return false
        val max = maxOf(x.length, y.length)
        if (max <= 1) return true
        val limit = if (minOf(x.length, y.length) <= 4) 2 else 1
        return distance(x, y) <= limit
    }

    /** Damerau-Levenshtein distance: a swapped pair of letters counts as one typo ("recieve" -> "receive"). */
    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }
}
