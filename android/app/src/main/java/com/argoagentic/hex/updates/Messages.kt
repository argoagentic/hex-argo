package com.argoagentic.hex.updates

import android.content.Context
import com.argoagentic.hex.BuildConfig
import com.argoagentic.hex.stats.MonthlyWords
import java.io.ByteArrayOutputStream
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

/** One message from message.json. [url] is the wrapped counter link (https://argoagentic.com/m/<id>). */
internal data class FeedMessage(
    val id: String, val text: String, val url: String,
    val words: List<String> = emptyList(), val from: String? = null, val to: String? = null,
    val minVersionCode: Int = 0, val lang: List<String> = emptyList(),
    val urls: Map<String, String> = emptyMap(),
) {
    /** Link for the device language: "ru" gets its own link, everyone else the default. */
    fun linkFor(language: String = Locale.getDefault().language): String {
        val code = language.lowercase(Locale.ROOT)
        return urls[code] ?: urls["default"] ?: url
    }
}

internal data class MessageFeed(val main: FeedMessage?, val context: List<FeedMessage>) {
    /** Main overrides everything inside its date/version/language limits; otherwise the best contextual message. */
    fun select(today: LocalDate, versionCode: Int, language: String, matches: (List<String>) -> Pair<Int, Int>): FeedMessage? {
        val lang = language.lowercase(Locale.ROOT)
        main?.let { if (fits(it, today, versionCode, lang)) return it }
        val candidates = context.mapIndexedNotNull { index, m ->
            if (!fits(m, today, versionCode, lang)) return@mapIndexedNotNull null
            val score = if (m.words.isEmpty()) 1 to 0 else matches(m.words)
            if (m.words.isNotEmpty() && score.first <= 0) return@mapIndexedNotNull null
            Triple(m, score, index)
        }
        return candidates.sortedWith(
            compareByDescending<Triple<FeedMessage, Pair<Int, Int>, Int>> { it.second.first }
                .thenByDescending { it.second.second }
                .thenBy { it.third }
        ).firstOrNull()?.first
    }

    private fun fits(m: FeedMessage, today: LocalDate, versionCode: Int, lang: String): Boolean {
        if (m.minVersionCode > versionCode) return false
        val start = m.from?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val end = m.to?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (start != null && today.isBefore(start)) return false
        if (end != null && today.isAfter(end)) return false
        if (m.lang.isNotEmpty() && lang !in m.lang.map { it.lowercase(Locale.ROOT) } && "*" !in m.lang) return false
        return true
    }

    companion object {
        private val ID_RE = Regex("^[a-z0-9_-]{1,64}$")

        private fun validUrl(value: String?): Boolean =
            value != null && value.length <= 500 && value.startsWith("https://")

        private fun message(o: JSONObject): FeedMessage? {
            val id = o.optString("id")
            val text = o.optString("text").trim()
            if (!ID_RE.matches(id) || text.isEmpty() || text.length > 300) return null
            val rawUrl = o.opt("url")
            val urls: Map<String, String>
            val url: String
            if (rawUrl is JSONObject) {
                val map = LinkedHashMap<String, String>()
                for (key in rawUrl.keys()) {
                    val value = rawUrl.optString(key).trim()
                    if (validUrl(value)) map[key.lowercase(Locale.ROOT)] = value
                }
                url = map["default"] ?: map.values.firstOrNull() ?: return null
                urls = map
            } else if (rawUrl is String) {
                val value = rawUrl.trim()
                if (!validUrl(value)) return null
                url = value; urls = emptyMap()
            } else return null
            val words = o.optJSONArray("words")?.let { a -> (0 until minOf(a.length(), 32)).mapNotNull { a.optString(it).trim().takeIf(String::isNotEmpty) } }.orEmpty()
            val lang = o.optJSONArray("lang")?.let { a -> (0 until minOf(a.length(), 16)).mapNotNull { a.optString(it).trim().lowercase(Locale.ROOT).takeIf(String::isNotEmpty) } }.orEmpty()
            return FeedMessage(id, text, url, words, o.optString("from").takeIf { it.isNotBlank() },
                o.optString("to").takeIf { it.isNotBlank() }, o.optInt("minVersionCode", 0), lang, urls)
        }

        fun parse(text: String): MessageFeed? = runCatching {
            val o = JSONObject(text)
            val main = o.optJSONObject("main")?.let(::message)
            val array = o.optJSONArray("context") ?: JSONArray()
            val context = (0 until minOf(array.length(), 50)).mapNotNull { array.optJSONObject(it)?.let(::message) }
            if (main == null && context.isEmpty()) null else MessageFeed(main, context)
        }.getOrNull()
    }
}

/** Fetches the latest release's message.json, caches it on the phone, schedules 1st and every 10th keyboard
 * launch per day and picks contextual messages by the local 30-day word statistics. */
internal object Messages {
    private const val URL = "https://github.com/argoagentic/hex-argo/releases/latest/download/message.json"
    private const val HOUR = 3_600_000L
    private const val REFRESH = 6 * HOUR
    private const val PREFS = "messages"

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Hex ArgoA messages") }
    @Volatile private var feed: MessageFeed? = null
    @Volatile private var loaded = false
    @Volatile private var running = false

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized private fun load(c: Context) {
        if (loaded) return
        loaded = true
        feed = prefs(c).getString("json", null)?.let(MessageFeed::parse)
    }

    fun ensure(context: Context, force: Boolean = false) {
        val c = context.applicationContext
        load(c)
        if (running) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs(c).getLong("checked", 0L) < REFRESH) return
        running = true
        worker.execute {
            try {
                val http = URL(URL).openConnection() as HttpsURLConnection
                http.connectTimeout = 15_000; http.readTimeout = 30_000
                http.instanceFollowRedirects = true
                http.useCaches = false
                http.setRequestProperty("User-Agent", "HexArgoAMessages/1")
                http.setRequestProperty("Accept", "application/json")
                val text = http.inputStream.use { input ->
                    val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 64 * 1024) break
                    }
                    out.toString("UTF-8")
                }
                http.disconnect()
                val parsed = MessageFeed.parse(text)
                if (parsed != null) {
                    prefs(c).edit().putString("json", text).putLong("checked", System.currentTimeMillis()).apply()
                    synchronized(this) { feed = parsed; loaded = true }
                }
            } catch (_: Exception) {
                // Keep the cached message; a failed refresh never interrupts the keyboard.
            } finally {
                running = false
            }
        }
    }

    fun current(context: Context): FeedMessage? {
        val c = context.applicationContext
        load(c)
        val f = feed ?: return null
        val language = Locale.getDefault().language
        return f.select(LocalDate.now(), BuildConfig.VERSION_CODE, language) { words -> MonthlyWords.matches(c, words) }
    }

    /** The 1st and every 10th keyboard launch of the day show a message. */
    internal fun scheduledLaunch(count: Int): Boolean = count == 1 || count % 10 == 0

    /** Counts a keyboard showing for today and returns a message on the 1st and every 10th launch. */
    fun onKeyboardOpened(context: Context, secure: Boolean): FeedMessage? {
        val c = context.applicationContext
        ensure(c)
        val p = prefs(c)
        val today = LocalDate.now().toString()
        val count = (if (p.getString("launch_day", null) == today) p.getInt("launch_count", 0) else 0) + 1
        p.edit().putString("launch_day", today).putInt("launch_count", count).apply()
        if (secure) return null
        if (!scheduledLaunch(count)) return null
        return current(c)
    }

    /** The `...` menu's Сообщение page shows the current message any day. */
    fun menuMessage(context: Context): FeedMessage? {
        ensure(context)
        return current(context)
    }
}
