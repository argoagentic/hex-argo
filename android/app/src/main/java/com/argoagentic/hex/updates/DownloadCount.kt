package com.argoagentic.hex.updates

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The latest release APK's GitHub download count, cached for a day. The request carries no user data. */
internal object DownloadCount {
    private const val API = "https://api.github.com/repos/argoagentic/hex-argo/releases/latest"
    private const val DAY = 24 * 3_600_000L
    private val flow = MutableStateFlow<Long?>(null)
    val state = flow.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Hex ArgoA download count") }
    private val main = Handler(Looper.getMainLooper())
    /** Called on the main thread when a fresh count arrives, so the open statistics page can redraw. */
    @Volatile var listener: (() -> Unit)? = null
    private var loaded = false
    private var running = false

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

    @Synchronized fun ensure(context: Context) {
        val c = context.applicationContext
        if (!loaded) {
            loaded = true
            val saved = prefs(c).getLong("download_count", -1)
            if (saved >= 0) flow.value = saved
        }
        if (running) return
        if (System.currentTimeMillis() - prefs(c).getLong("download_checked", 0) < DAY) return
        running = true
        worker.execute {
            try {
                val http = URL(API).openConnection() as HttpsURLConnection
                http.connectTimeout = 15_000; http.readTimeout = 30_000
                http.setRequestProperty("User-Agent", "HexArgoAStats/1")
                http.setRequestProperty("Accept", "application/vnd.github+json")
                val text = http.inputStream.use { input ->
                    val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
                    while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 256 * 1024) break }
                    out.toString("UTF-8")
                }.also { http.disconnect() }
                val assets = JSONObject(text).optJSONArray("assets") ?: JSONArray()
                var total = 0L
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.startsWith("hex-argo-android-") && name.endsWith(".apk")) total += asset.optLong("download_count", 0)
                }
                if (total > 0 || assets.length() > 0) {
                    prefs(c).edit().putLong("download_count", total).putLong("download_checked", System.currentTimeMillis()).apply()
                    main.post { flow.value = total; listener?.invoke() }
                }
            } catch (_: Exception) {
                // Keep the cached value; a failed count check never interrupts the screen.
            } finally {
                synchronized(this) { running = false }
            }
        }
    }
}
