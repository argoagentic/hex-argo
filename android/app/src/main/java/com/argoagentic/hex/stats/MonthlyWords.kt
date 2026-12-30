package com.argoagentic.hex.stats

import android.content.Context
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Local 30-day statistics of typed and dictated words and word pairs. Used to rank suggestions, highlight
 * frequent words and pick contextual messages. Password and no-learning fields never reach this store. */
internal object MonthlyWords {
    private const val KEEP_DAYS = 30
    private const val FREQUENT_MIN = 3
    private const val MAX_WORDS_DAY = 4000
    private const val MAX_PAIRS_DAY = 6000
    private const val FILE = "monthly-words.tsv"

    private var loaded = false
    private var app: Context? = null
    private val wordDays = HashMap<String, HashMap<String, Int>>()
    private val pairDays = HashMap<String, HashMap<String, Int>>()
    private var wordTotals = HashMap<String, Int>()
    private var pairTotals = HashMap<Pair<String, String>, Int>()
    private var pending = StringBuilder()
    private var previous: String? = null
    private var lastDay = ""
    private var dirty = false
    private var changes = 0
    private var lastSave = 0L

    private fun file(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)

    /** The oldest day kept: 30 days including today. */
    internal fun cutoffDay(today: LocalDate): String = today.minusDays((KEEP_DAYS - 1).toLong()).toString()

    @Synchronized private fun load(context: Context) {
        val c = context.applicationContext
        app = c
        if (loaded) return
        loaded = true
        val f = file(c)
        if (!f.isFile) return
        runCatching {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 4 && p[1] == "w") {
                    val day = p[0]; val word = p[2]; val count = p[3].toIntOrNull() ?: return@forEachLine
                    wordDays.getOrPut(day) { HashMap() }.merge(word, count, Int::plus)
                } else if (p.size >= 5 && p[1] == "p") {
                    val day = p[0]; val prev = p[2]; val next = p[3]; val count = p[4].toIntOrNull() ?: return@forEachLine
                    pairDays.getOrPut(day) { HashMap() }.merge("$prev\t$next", count, Int::plus)
                }
            }
        }
        rebuildTotals()
    }

    private fun rebuildTotals() {
        wordTotals = HashMap()
        pairTotals = HashMap()
        for (map in wordDays.values) for ((k, v) in map) wordTotals.merge(k, v, Int::plus)
        for (map in pairDays.values) for ((k, v) in map) {
            val i = k.indexOf('\t')
            if (i > 0) pairTotals.merge(k.substring(0, i) to k.substring(i + 1), v, Int::plus)
        }
    }

    @Synchronized private fun pruneIfNeeded(today: LocalDate) {
        val todayText = today.toString()
        if (lastDay == todayText) return
        lastDay = todayText
        val cutoff = cutoffDay(today)
        val oldWords = wordDays.keys.filter { it < cutoff }
        val oldPairs = pairDays.keys.filter { it < cutoff }
        if (oldWords.isNotEmpty() || oldPairs.isNotEmpty()) {
            oldWords.forEach(wordDays::remove)
            oldPairs.forEach(pairDays::remove)
            rebuildTotals()
            dirty = true
        }
    }

    private fun forEachWord(text: String, each: (String) -> Unit) {
        var token = StringBuilder()
        fun flush() {
            if (token.isEmpty()) return
            val word = normalize(token.toString())
            token = StringBuilder()
            if (word != null) each(word)
        }
        for (ch in text) {
            if (ch.isLetterOrDigit() || ch == '\'' || ch == '’') token.append(ch)
            else flush()
        }
        flush()
    }

    /** Lowercase word of two or more letters and no digits, or null. */
    internal fun normalize(raw: String): String? {
        val word = raw.lowercase(Locale.ROOT).replace('’', '\'')
        return word.takeIf { it.length >= 2 && it.any(Char::isLetter) && it.all { c -> c.isLetter() || c == '\'' } }
    }

    /** Words extracted from a phrase, in order. */
    internal fun extractWords(text: String): List<String> {
        val out = ArrayList<String>()
        forEachWord(text) { out.add(it) }
        return out
    }

    private fun addWord(day: String, word: String) {
        val map = wordDays.getOrPut(day) { HashMap() }
        if (!map.containsKey(word) && map.size >= MAX_WORDS_DAY) return
        map.merge(word, 1, Int::plus)
        wordTotals.merge(word, 1, Int::plus)
        val p = previous
        if (p != null && p != word) {
            val pairs = pairDays.getOrPut(day) { HashMap() }
            val key = "$p\t$word"
            if (pairs.containsKey(key) || pairs.size < MAX_PAIRS_DAY) {
                pairs.merge(key, 1, Int::plus)
                pairTotals.merge(p to word, 1, Int::plus)
            }
        }
        previous = word
        dirty = true; changes++
    }

    private fun process(text: String, day: String, streaming: Boolean) {
        for (ch in text) {
            if (ch.isLetterOrDigit() || ch == '\'' || ch == '’') {
                pending.append(ch)
            } else {
                commitPending(day)
                if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') previous = null
            }
        }
        if (!streaming) commitPending(day)
    }

    private fun commitPending(day: String) {
        if (pending.isEmpty()) return
        val word = normalize(pending.toString())
        pending = StringBuilder()
        if (word != null) addWord(day, word)
    }

    private fun saveIfNeeded(context: Context, force: Boolean = false) {
        if (!dirty) return
        val now = System.currentTimeMillis()
        if (!force && changes < 15 && now - lastSave < 2500) return
        save(context)
    }

    private fun save(context: Context) {
        val c = context.applicationContext
        val out = StringBuilder()
        for ((day, map) in wordDays) for ((word, count) in map) out.append(day).append("\tw\t").append(word).append('\t').append(count).append('\n')
        for ((day, map) in pairDays) for ((key, count) in map) out.append(day).append("\tp\t").append(key).append('\t').append(count).append('\n')
        runCatching {
            val f = file(c)
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(out.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.writeText(out.toString(), Charsets.UTF_8); tmp.delete() }
        }
        dirty = false; changes = 0; lastSave = System.currentTimeMillis()
    }

    /** Streamed typing: letters accumulate until a separator completes a word. */
    @Synchronized fun recordTyping(context: Context, text: String) {
        if (text.isEmpty()) return
        load(context); val today = LocalDate.now(); pruneIfNeeded(today)
        process(text, today.toString(), streaming = true)
        saveIfNeeded(context)
    }

    /** A completed word or phrase: a swipe word, a picked suggestion or a dictation. */
    @Synchronized fun recordPhrase(context: Context, text: String) {
        if (text.isBlank()) return
        load(context); val today = LocalDate.now(); pruneIfNeeded(today)
        pending = StringBuilder(); previous = null
        process(text, today.toString(), streaming = false)
        previous = null
        saveIfNeeded(context, force = true)
    }

    @Synchronized fun flush(context: Context) {
        if (!loaded) return
        saveIfNeeded(context, force = true)
    }

    @Synchronized fun reset(context: Context) {
        val c = context.applicationContext
        app = c; loaded = true
        wordDays.clear(); pairDays.clear(); wordTotals.clear(); pairTotals.clear()
        pending = StringBuilder(); previous = null; lastDay = ""
        dirty = false; changes = 0; lastSave = 0L
        runCatching { file(c).delete() }
    }

    /** A word seen at least three times in the last 30 days; short service words are not highlighted. */
    @Synchronized fun isFrequent(context: Context, raw: String): Boolean {
        val word = normalize(raw.trim()) ?: return false
        if (word.length < 3) return false
        load(context); pruneIfNeeded(LocalDate.now())
        return (wordTotals[word] ?: 0) >= FREQUENT_MIN
    }

    /** How many message keywords appear in the monthly words: distinct matches and total occurrences. */
    @Synchronized fun matches(context: Context, words: List<String>): Pair<Int, Int> {
        if (words.isEmpty()) return 1 to 0
        load(context); pruneIfNeeded(LocalDate.now())
        var distinct = 0; var total = 0
        for (raw in words) {
            val word = normalize(raw.trim()) ?: continue
            val count = wordTotals[word] ?: 0
            if (count > 0) { distinct++; total += count }
        }
        return distinct to total
    }

    /** Next-word candidates from the last typed word's stored pairs, then the most frequent monthly words. */
    internal fun rankNext(prev1: String?, pairs: Map<Pair<String, String>, Int>, words: Map<String, Int>,
                          limit: Int = 3): List<String> {
        val out = ArrayList<String>()
        val first = prev1?.let(::normalize)
        if (first != null) {
            pairs.entries.filter { it.key.first == first }.sortedByDescending { it.value }
                .forEach { if (out.size < limit && it.key.second != first && out.none { w -> w == it.key.second }) out.add(it.key.second) }
        }
        words.entries.sortedByDescending { it.value }.forEach {
            if (out.size < limit && it.key != first && it.key != prev1 && out.none { w -> w == it.key }) out.add(it.key)
        }
        return out
    }

    @Synchronized fun contextNext(context: Context, before: String): List<String> {
        load(context); pruneIfNeeded(LocalDate.now())
        val words = extractWords(before)
        val prev = words.lastOrNull()
        return rankNext(prev, pairTotals, wordTotals)
    }
}
