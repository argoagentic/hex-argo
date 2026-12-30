package com.argoagentic.hex.stats

import android.content.Context

internal data class UsageStats(
    val keyboardOpens: Long,
    val manualChars: Long,
    val manualWords: Long,
    val manualActiveMs: Long,
    val voiceChars: Long,
    val voiceWords: Long,
    val voiceCount: Long,
    val voiceMs: Long,
    val textChecks: Long,
    val fixes: Long,
    val updateDownloads: Long,
) {
    val personalSpeedKnown get() = manualChars >= 100 && manualActiveMs >= 5000
    /** Characters per minute on the phone, or the rough default when there is too little typing data. */
    val manualCharsPerMinute get() = if (personalSpeedKnown) manualChars * 60_000.0 / manualActiveMs else 150.0
    val savedMs get() = maxOf(0.0, voiceChars / manualCharsPerMinute * 60_000.0 - voiceMs)
}

/** Local keyboard counters only: numbers and durations, never text, clipboard content or field names. */
internal object KeyboardStats {
    private const val PREFS = "keyboard_stats"
    private const val KEY_OPENS = "keyboard_opens"
    private const val KEY_MANUAL_CHARS = "manual_chars"
    private const val KEY_MANUAL_WORDS = "manual_words"
    private const val KEY_MANUAL_MS = "manual_ms"
    private const val KEY_VOICE_CHARS = "voice_chars"
    private const val KEY_VOICE_WORDS = "voice_words"
    private const val KEY_VOICE_COUNT = "voice_count"
    private const val KEY_VOICE_MS = "voice_ms"
    private const val KEY_TEXT_CHECKS = "text_checks"
    private const val KEY_FIXES = "fixes"
    private const val KEY_UPDATE_DOWNLOADS = "update_downloads"
    private const val PAUSE_MS = 5000L

    private var loaded = false
    private var contextRef: Context? = null
    private var pendingWord = false
    private var lastManualAt = -1L
    private var dirty = 0
    private var lastSave = 0L
    private var opens = 0L
    private var manualChars = 0L
    private var manualWords = 0L
    private var manualActiveMs = 0L
    private var voiceChars = 0L
    private var voiceWords = 0L
    private var voiceCount = 0L
    private var voiceMs = 0L
    private var textChecks = 0L
    private var fixes = 0L
    private var updateDownloads = 0L

    @Synchronized private fun load(context: Context) {
        val c = context.applicationContext
        contextRef = c
        if (loaded) return
        loaded = true
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        opens = p.getLong(KEY_OPENS, 0)
        manualChars = p.getLong(KEY_MANUAL_CHARS, 0)
        manualWords = p.getLong(KEY_MANUAL_WORDS, 0)
        manualActiveMs = p.getLong(KEY_MANUAL_MS, 0)
        voiceChars = p.getLong(KEY_VOICE_CHARS, 0)
        voiceWords = p.getLong(KEY_VOICE_WORDS, 0)
        voiceCount = p.getLong(KEY_VOICE_COUNT, 0)
        voiceMs = p.getLong(KEY_VOICE_MS, 0)
        textChecks = p.getLong(KEY_TEXT_CHECKS, 0)
        fixes = p.getLong(KEY_FIXES, 0)
        updateDownloads = p.getLong(KEY_UPDATE_DOWNLOADS, 0)
    }

    private fun saveIfNeeded(context: Context, force: Boolean = false) {
        dirty++
        val now = System.currentTimeMillis()
        if (!force && dirty < 20 && now - lastSave < 2000) return
        val c = context.applicationContext
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_OPENS, opens)
            .putLong(KEY_MANUAL_CHARS, manualChars)
            .putLong(KEY_MANUAL_WORDS, manualWords)
            .putLong(KEY_MANUAL_MS, manualActiveMs)
            .putLong(KEY_VOICE_CHARS, voiceChars)
            .putLong(KEY_VOICE_WORDS, voiceWords)
            .putLong(KEY_VOICE_COUNT, voiceCount)
            .putLong(KEY_VOICE_MS, voiceMs)
            .putLong(KEY_TEXT_CHECKS, textChecks)
            .putLong(KEY_FIXES, fixes)
            .putLong(KEY_UPDATE_DOWNLOADS, updateDownloads)
            .apply()
        dirty = 0
        lastSave = now
    }

    @Synchronized fun flush(context: Context) {
        if (!loaded) return
        saveIfNeeded(context, force = true)
    }

    @Synchronized fun keyboardOpened(context: Context) {
        load(context); opens++; saveIfNeeded(context)
    }

    /** Active typing time between two manual keys; pauses longer than five seconds do not count. */
    internal fun activeGapMs(lastAt: Long, now: Long): Long =
        if (lastAt >= 0 && now >= lastAt && now - lastAt <= PAUSE_MS) now - lastAt else 0L

    @Synchronized fun recordManual(context: Context, text: String, now: Long) {
        load(context)
        manualActiveMs += activeGapMs(lastManualAt, now)
        lastManualAt = now
        for (ch in text) {
            manualChars++
            if (ch.isLetterOrDigit() || ch == '\'' || ch == '’') pendingWord = true
            else if (pendingWord) { manualWords++; pendingWord = false }
        }
        saveIfNeeded(context)
    }

    @Synchronized fun recordManualCount(context: Context, chars: Int, words: Int, now: Long) {
        load(context)
        manualActiveMs += activeGapMs(lastManualAt, now)
        lastManualAt = now
        if (chars > 0) { manualChars += chars; pendingWord = true }
        if (words > 0) { manualWords += words; pendingWord = false }
        saveIfNeeded(context)
    }

    @Synchronized fun recordVoice(context: Context, text: String, durationMs: Long) {
        load(context)
        voiceCount++
        voiceChars += text.length
        voiceWords += Regex("\\S+").findAll(text).count()
        voiceMs += durationMs.coerceAtLeast(0)
        saveIfNeeded(context, force = true)
    }

    @Synchronized fun textChecked(context: Context) { load(context); textChecks++; saveIfNeeded(context) }
    @Synchronized fun fixApplied(context: Context) { load(context); fixes++; saveIfNeeded(context) }
    @Synchronized fun updateDownloaded(context: Context) { load(context); updateDownloads++; saveIfNeeded(context, force = true) }

    @Synchronized fun summary(context: Context): UsageStats {
        load(context)
        return UsageStats(opens, manualChars, manualWords, manualActiveMs, voiceChars, voiceWords, voiceCount, voiceMs,
            textChecks, fixes, updateDownloads)
    }

    @Synchronized fun reset(context: Context) {
        val c = context.applicationContext
        loaded = true; contextRef = c
        opens = 0; manualChars = 0; manualWords = 0; manualActiveMs = 0
        voiceChars = 0; voiceWords = 0; voiceCount = 0; voiceMs = 0
        textChecks = 0; fixes = 0; updateDownloads = 0
        pendingWord = false; lastManualAt = -1; dirty = 0; lastSave = 0
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
