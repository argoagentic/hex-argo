package com.argoagentic.hex.updates

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argoagentic.hex.BuildConfig
import com.argoagentic.hex.Card
import com.argoagentic.hex.Entry
import com.argoagentic.hex.Label
import com.argoagentic.hex.R
import com.argoagentic.hex.Rule
import com.argoagentic.hex.Toggle
import com.argoagentic.hex.keyboard.StripNotice
import com.argoagentic.hex.speech.unmeteredNetwork
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** One published Hex ArgoA build, as update.json describes it. */
internal data class Release(val code: Long, val name: String, val version: String, val url: String, val size: Long,
                            val sha256: String, val minSdk: Int, val date: String, val notes: List<String>) {
    fun json(): String = JSONObject().put("versionCode", code).put("versionName", name).put("version", version)
        .put("minSdk", minSdk).put("published", date).put("notes", JSONArray(notes))
        .put("apk", JSONObject().put("url", url).put("size", size).put("sha256", sha256)).toString()
    companion object {
        fun parse(text: String, channel: String): Release? = runCatching {
            val o = JSONObject(text)
            val apk = o.getJSONObject("apk")
            val notes = o.optJSONArray("notes")
            Release(o.getLong("versionCode"), o.getString("versionName"), o.optString("version", o.getString("versionName")),
                apk.getString("url"), apk.getLong("size"), apk.getString("sha256").lowercase(), o.optInt("minSdk", 31),
                o.optString("published"), List(minOf(notes?.length() ?: 0, 8)) { notes!!.getString(it).take(200) })
        }.getOrNull()?.takeIf {
            it.code > 0 && it.size in 1..400_000_000 && it.sha256.matches(Regex("[0-9a-f]{64}")) && releaseFile(it.url, channel)
        }
    }
}

/** The GitHub channel and in-app APK installer. It checks the channel on app start, from the keyboard once a day and
 * when the Hex menu opens; it downloads only after the person accepts, verifies size, SHA-256, package, version and
 * signature, then asks Android's own installer to confirm the update. */
internal object Updates {
    enum class Problem { Connection, Server, Space, Checksum, BadApk, Signature, Install }
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object Current : State
        data class CheckFailed(val problem: Problem) : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data class Ready(val release: Release) : State
        data class Installing(val release: Release) : State
        data class Failed(val release: Release, val problem: Problem) : State
    }

    class Failure(val problem: Problem) : Exception()

    const val ACTION_INSTALL_STATUS = "com.argoagentic.hex.action.UPDATE_INSTALL_STATUS"
    const val EXTRA_SESSION = "com.argoagentic.hex.extra.UPDATE_SESSION"
    const val CHANNEL = BuildConfig.UPDATE_CHANNEL

    private val flow = MutableStateFlow<State>(State.Idle)
    val state = flow.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Hex ArgoA updates") }
    private val main = Handler(Looper.getMainLooper())
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private const val MENU_CHECK = 60_000L
    private const val APK_DIR = "updates"
    private var loaded = false
    private var checking = false
    private var checkedThisRun = false
    private var appContext: Context? = null
    private var keyboard: ((StripNotice?) -> Unit)? = null
    private var openMenu: (() -> Unit)? = null
    private var menuListener: (() -> Unit)? = null
    private var downloadThread: Thread? = null
    @Volatile private var downloadGeneration = 0
    @Volatile private var cancelDownload = false

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private fun automatic(c: Context) = prefs(c).getBoolean("automatic", true)
    private fun installed(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0)
    private fun updatesDir(c: Context) = File(c.noBackupFilesDir, APK_DIR)
    private fun apkFile(c: Context, release: Release) = File(updatesDir(c), "hex-argo-${release.version}-${release.code}.apk")

    private fun emit(next: State) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            flow.value = next
            menuListener?.invoke()
            appContext?.let { keyboard?.invoke(notice(it)) }
        } else main.post { emit(next) }
    }

    fun setMenuListener(listener: (() -> Unit)?) { menuListener = listener }

    @Synchronized private fun load(c: Context) {
        appContext = c.applicationContext
        if (loaded) return
        loaded = true
        val saved = prefs(c).getString("release", null)?.let { Release.parse(it, CHANNEL) }
        if (saved != null && saved.code > installed(c).longVersionCode) {
            val file = apkFile(c, saved)
            flow.value = if (file.isFile && file.length() == saved.size) State.Ready(saved) else State.Available(saved)
        } else {
            prefs(c).edit().remove("release").apply()
        }
        val info = installed(c)
        if (!prefs(c).contains("notifiedVersion")) prefs(c).edit().putLong("notifiedVersion", info.longVersionCode).apply()
        cleanupOld(c, saved)
    }

    private fun cleanupOld(c: Context, keep: Release?) {
        val current = keep ?: (flow.value as? State.Ready)?.release ?: (flow.value as? State.Available)?.release
        val keepName = current?.let { apkFile(c, it).name }
        updatesDir(c).listFiles()?.forEach { file ->
            if (keepName == null || (file.name != keepName && file.name != "$keepName.part")) file.delete()
        }
    }

    fun appOpened(context: Context) {
        val c = context.applicationContext
        load(c)
        if (automatic(c) && (!checkedThisRun || System.currentTimeMillis() - prefs(c).getLong("checked", 0) > HOUR)) {
            check(c, false)
        }
    }

    fun menuOpened(context: Context) {
        val c = context.applicationContext
        load(c)
        if (automatic(c) && System.currentTimeMillis() - prefs(c).getLong("checked", 0) >= MENU_CHECK &&
            flow.value !is State.Downloading && flow.value !is State.Installing) {
            check(c, false)
        }
    }

    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit, openMenu: () -> Unit = {}) {
        val c = context.applicationContext
        appContext = c
        if (secure) { keyboard = null; this.openMenu = null; show(null); return }
        load(c)
        keyboard = show
        this.openMenu = openMenu
        show(notice(c))
        if (automatic(c) && System.currentTimeMillis() - prefs(c).getLong("checked", 0) >= DAY) check(c, false)
    }

    private fun notice(c: Context): StripNotice? {
        val info = installed(c)
        val notified = prefs(c).getLong("notifiedVersion", info.longVersionCode)
        if (notified < info.longVersionCode) {
            prefs(c).edit().putLong("notifiedVersion", info.longVersionCode).apply()
            val dismiss = { prefs(c).edit().putLong("stripDismissed", 0).apply() }
            return StripNotice(c.getString(R.string.updates_updated, info.versionName.orEmpty()), c.getString(R.string.updates_strip_dismiss),
                tap = { openMenu?.invoke() }, dismiss = dismiss)
        }
        val release = when (val s = flow.value) {
            is State.Available -> s.release
            is State.Ready -> s.release
            else -> return null
        }
        if (prefs(c).getLong("stripDismissed", 0) >= release.code) return null
        val text = if (flow.value is State.Ready) c.getString(R.string.updates_strip_ready, release.version)
            else c.getString(R.string.updates_strip, release.version)
        val dismiss = { prefs(c).edit().putLong("stripDismissed", release.code).apply() }
        return StripNotice(text, c.getString(R.string.updates_strip_dismiss), tap = { dismiss(); openMenu?.invoke() }, dismiss = dismiss)
    }

    fun checkNow(context: Context) {
        val c = context.applicationContext
        load(c)
        check(c, true)
    }

    private fun check(c: Context, manual: Boolean) {
        synchronized(this) {
            if (checking) return
            checking = true
        }
        if (manual) emit(State.Checking)
        worker.execute {
            val outcome = try { Result.success(latest(c)) } catch (e: Failure) { Result.failure(e) }
            prefs(c).edit().putLong("checked", System.currentTimeMillis()).apply()
            main.post {
                checking = false; checkedThisRun = true
                val r = outcome.getOrNull()
                val current = flow.value
                val busy = current is State.Downloading || current is State.Ready || current is State.Installing
                when {
                    r != null && r.code > installed(c).longVersionCode && r.minSdk <= Build.VERSION.SDK_INT -> {
                        if (!busy || current.releaseCode() != r.code) {
                            prefs(c).edit().putString("release", r.json()).apply()
                            emit(State.Available(r))
                        }
                    }
                    r != null -> {
                        if (!busy) {
                            prefs(c).edit().remove("release").apply()
                            emit(State.Current)
                        }
                    }
                    manual || current is State.Checking ->
                        emit(State.CheckFailed((outcome.exceptionOrNull() as? Failure)?.problem ?: Problem.Server))
                }
            }
        }
    }

    private fun State.releaseCode(): Long? = when (this) {
        is State.Available -> release.code
        is State.Downloading -> release.code
        is State.Ready -> release.code
        is State.Installing -> release.code
        is State.Failed -> release.code
        else -> null
    }

    private fun latest(c: Context): Release {
        val text = try {
            val http = open(URL(CHANNEL), 0) ?: throw Failure(Problem.Server)
            http.use { conn -> conn.inputStream.use { it.readLimited(64 * 1024) } }
        } catch (e: IOException) { throw Failure(Problem.Connection) }
        return Release.parse(text, CHANNEL) ?: throw Failure(Problem.Server)
    }

    private fun open(start: URL, from: Long): HttpsURLConnection? {
        var target = start
        repeat(6) {
            if (!allowed(target)) throw Failure(Problem.Server)
            val http = target.openConnection() as HttpsURLConnection
            try {
                http.instanceFollowRedirects = false
                http.connectTimeout = 15_000; http.readTimeout = 60_000
                http.useCaches = false
                http.setRequestProperty("User-Agent", "HexArgoAUpdater/1")
                http.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) http.setRequestProperty("Range", "bytes=$from-")
                when (http.responseCode) {
                    200, 206 -> return http
                    416 -> { http.disconnect(); return null }
                    301, 302, 303, 307, 308 -> target = URL(target, http.getHeaderField("Location") ?: throw Failure(Problem.Server))
                    else -> throw Failure(Problem.Server)
                }
            } catch (e: IOException) { http.disconnect(); throw Failure(Problem.Connection)
            } catch (e: Failure) { http.disconnect(); throw e }
            http.disconnect()
        }
        throw Failure(Problem.Server)
    }

    private fun InputStream.readLimited(limit: Int): String {
        val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer); if (n < 0) break
            out.write(buffer, 0, n); if (out.size() > limit) throw Failure(Problem.Server)
        }
        return out.toString("UTF-8")
    }

    fun isMetered(context: Context) = unmeteredNetwork(context.applicationContext) == false
    fun canInstall(context: Context) = context.applicationContext.packageManager.canRequestPackageInstalls()
    fun hasFile(context: Context, release: Release) = apkFile(context.applicationContext, release).isFile

    fun openInstallPermission(context: Context) {
        val c = context.applicationContext
        try {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {}
    }

    fun download(context: Context, allowMobile: Boolean = false) {
        val c = context.applicationContext
        val release = when (val s = flow.value) {
            is State.Available -> s.release
            is State.Failed -> s.release
            else -> return
        }
        if (isMetered(c) && !allowMobile) return
        if (downloadThread?.isAlive == true) return
        cancelDownload = false
        val generation = ++downloadGeneration
        emit(State.Downloading(release, 0))
        downloadThread = Thread({ runDownload(c, release, generation) }, "Hex ArgoA update download").apply { start() }
    }

    fun cancelDownload(context: Context) {
        cancelDownload = true
        downloadThread?.interrupt()
    }

    private fun runDownload(c: Context, release: Release, generation: Int) {
        val dir = updatesDir(c)
        dir.mkdirs()
        val target = apkFile(c, release)
        val part = File(dir, "${target.name}.part")
        try {
            if (dir.usableSpace < release.size + 8_000_000) { emit(State.Failed(release, Problem.Space)); return }
            if (target.isFile && target.length() == release.size) {
                if (sha256(target) == release.sha256 && verifyApk(c, target, release)) { emit(State.Ready(release)); return }
                target.delete()
            }
            var offset = if (part.isFile && part.length() in 1..release.size) part.length() else 0L
            if (offset == release.size) offset = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            if (offset > 0) part.inputStream().use { pump(it) { b, n -> digest.update(b, 0, n) } }
            var http = open(URL(release.url), offset)
            if (http != null && http.responseCode == 200 && offset > 0) {
                http.disconnect(); offset = 0L; digest.reset(); part.delete()
                http = open(URL(release.url), 0)
            }
            if (http == null) throw Failure(Problem.Server)
            http.use { conn ->
                if (conn.responseCode !in 200..206) throw Failure(Problem.Server)
                conn.inputStream.use { input ->
                    FileOutputStream(part, offset > 0).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var total = offset
                        var lastPercent = -1
                        while (true) {
                            if (cancelDownload || downloadGeneration != generation) throw Cancelled()
                            val n = input.read(buffer); if (n < 0) break
                            total += n
                            if (total > release.size) throw Failure(Problem.Server)
                            output.write(buffer, 0, n); digest.update(buffer, 0, n)
                            val percent = (total * 100 / release.size).toInt().coerceIn(0, 99)
                            if (percent != lastPercent) { lastPercent = percent; emit(State.Downloading(release, percent)) }
                        }
                        output.fd.sync()
                        if (total < release.size) throw Failure(Problem.Server)
                    }
                }
            }
            if (cancelDownload || downloadGeneration != generation) throw Cancelled()
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha != release.sha256) { target.delete(); part.delete(); emit(State.Failed(release, Problem.Checksum)); return }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) { part.delete(); emit(State.Failed(release, Problem.Server)); return }
            if (!verifyApk(c, target, release)) { target.delete(); emit(State.Failed(release, Problem.Signature)); return }
            emit(State.Ready(release))
        } catch (e: Cancelled) {
            part.delete()
            main.post { if (downloadGeneration == generation) emit(State.Available(release)) }
        } catch (e: Failure) {
            main.post { emit(State.Failed(release, e.problem)) }
        } catch (e: IOException) {
            if (cancelDownload || downloadGeneration != generation) {
                part.delete()
                main.post { if (downloadGeneration == generation) emit(State.Available(release)) }
            } else {
                main.post { emit(State.Failed(release, if (dir.usableSpace < 8_000_000) Problem.Space else Problem.Connection)) }
            }
        } catch (e: Exception) {
            main.post { emit(State.Failed(release, Problem.Server)) }
        }
    }

    private class Cancelled : Exception()

    private fun pump(input: InputStream, each: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(128 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; each(buffer, n) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyApk(c: Context, file: File, release: Release): Boolean {
        val pm = c.packageManager
        @Suppress("DEPRECATION")
        val archive = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
        if (archive.packageName != c.packageName) return false
        if (archive.longVersionCode != release.code) return false
        val installed = pm.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val archiveSigners = signerDigests(archive)
        val installedSigners = signerDigests(installed)
        return archiveSigners.isNotEmpty() && archiveSigners == installedSigners
    }

    private fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val signers = if (signing.hasMultipleSigners()) signing.apkContentsSigners
            else signing.signingCertificateHistory ?: signing.apkContentsSigners
        return signers.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun install(context: Context) {
        val c = context.applicationContext
        val release = (flow.value as? State.Ready)?.release ?: return
        if (!canInstall(c)) { openInstallPermission(c); return }
        val file = apkFile(c, release)
        if (!file.isFile || file.length() != release.size) {
            emit(State.Failed(release, Problem.BadApk)); return
        }
        emit(State.Installing(release))
        Thread({
            try {
                if (sha256(file) != release.sha256 || !verifyApk(c, file, release)) {
                    main.post { emit(State.Failed(release, Problem.Signature)) }; return@Thread
                }
                val installer = c.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setSize(file.length())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
                val sessionId = installer.createSession(params)
                val session = installer.openSession(sessionId)
                try {
                    session.openWrite("base.apk", 0, file.length()).use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                        session.fsync(output)
                    }
                    val intent = Intent(c, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                        .putExtra(EXTRA_SESSION, sessionId)
                    val pending = PendingIntent.getBroadcast(c, sessionId, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    session.commit(pending.intentSender)
                } finally {
                    session.close()
                }
            } catch (e: Exception) {
                main.post { emit(State.Failed(release, Problem.Install)) }
            }
        }, "Hex ArgoA update install").start()
    }

    fun onInstallStatus(context: Context, sessionId: Int, status: Int, intent: Intent) {
        val c = context.applicationContext
        val release = (flow.value as? State.Installing)?.release ?: (flow.value as? State.Ready)?.release ?: return
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
                if (confirm != null) try {
                    c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) { emit(State.Failed(release, Problem.Install)) }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                apkFile(c, release).delete(); File(updatesDir(c), "${apkFile(c, release).name}.part").delete()
                prefs(c).edit().remove("release").apply()
                emit(State.Current)
            }
            else -> emit(State.Failed(release, Problem.Install))
        }
    }

    @Composable fun HomeCard() {
        val c = LocalContext.current
        val s = state.collectAsState().value
        val release = when (s) {
            is State.Available -> s.release
            is State.Downloading -> s.release
            is State.Ready -> s.release
            is State.Installing -> s.release
            is State.Failed -> s.release
            else -> return
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(stringResource(R.string.updates_available, release.version), weight = FontWeight.SemiBold, lines = 2)
                Label(Formatter.formatShortFileSize(c, release.size), muted = true, size = 14)
                release.notes.forEach { Label(it, size = 14, lines = 4) }
                when (s) {
                    is State.Available -> {
                        if (isMetered(c)) Primary(stringResource(R.string.updates_mobile)) { download(c, allowMobile = true) }
                        else Primary(stringResource(R.string.updates_update)) { download(c) }
                    }
                    is State.Downloading -> {
                        Label(stringResource(R.string.updates_downloading, s.percent), size = 14)
                        OutlinedAction(stringResource(R.string.updates_cancel)) { cancelDownload(c) }
                    }
                    is State.Ready -> {
                        if (!canInstall(c)) Primary(stringResource(R.string.updates_permission)) { openInstallPermission(c) }
                        else Primary(stringResource(R.string.updates_install)) { install(c) }
                        Label(stringResource(R.string.updates_install_note), muted = true, size = 13, lines = 4)
                    }
                    is State.Installing -> Label(stringResource(R.string.updates_installing), size = 14)
                    is State.Failed -> {
                        Label(stringResource(R.string.updates_failed), size = 14)
                        if (hasFile(c, release)) Primary(stringResource(R.string.updates_install)) { install(c) }
                        else Primary(stringResource(R.string.updates_retry)) { download(c, allowMobile = true) }
                    }
                    else -> Unit
                }
            }
        }
    }

    @Composable fun SettingsCard() {
        val c = LocalContext.current
        val s = state.collectAsState().value
        var auto by remember { mutableStateOf(automatic(c)) }
        val info = remember { installed(c) }
        Card {
            Toggle(stringResource(R.string.updates_auto), stringResource(R.string.updates_auto_detail), auto) {
                auto = it; prefs(c).edit().putBoolean("automatic", it).apply()
            }
            Rule()
            Entry(stringResource(R.string.updates_check_now),
                stringResource(R.string.updates_installed, info.versionName.orEmpty().substringBefore("-preview."), info.longVersionCode),
                when (s) {
                    State.Checking -> stringResource(R.string.updates_checking)
                    State.Current -> stringResource(R.string.updates_current)
                    is State.CheckFailed -> stringResource(R.string.updates_check_failed)
                    State.Idle -> ""
                    is State.Available, is State.Downloading, is State.Ready, is State.Installing, is State.Failed ->
                        stringResource(R.string.updates_ready)
                }, { checkNow(c) })
        }
    }

    @Composable private fun Primary(text: String, onClick: () -> Unit) {
        Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(colorResource(R.color.ink))
            .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Label(text, inverted = true, weight = FontWeight.SemiBold)
        }
    }

    @Composable private fun OutlinedAction(text: String, onClick: () -> Unit) {
        Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Label(text, weight = FontWeight.Medium)
        }
    }
}

private val hosts = setOf("github.com", "raw.githubusercontent.com", "objects.githubusercontent.com",
    "release-assets.githubusercontent.com", "github-releases.githubusercontent.com")
private fun allowed(url: URL) = url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) && url.host.lowercase() in hosts

private fun releaseFile(address: String, channel: String) = runCatching {
    val url = URL(address)
    val repo = Regex("/([^/]+/[^/]+)/").find(urlPath(channel))!!.groupValues[1]
    url.protocol == "https" && url.host.lowercase() == "github.com" && url.port in listOf(-1, 443) &&
        url.userInfo == null && url.query == null && url.ref == null &&
        Regex("/" + Regex.escape(repo) + "/releases/download/[A-Za-z0-9][\\w.-]*/[A-Za-z0-9][\\w.-]*\\.apk").matches(url.path)
}.getOrDefault(false)

private fun urlPath(address: String) = URL(address).path

private inline fun <T : HttpURLConnection, R> T.use(block: (T) -> R): R = try { block(this) } finally { disconnect() }
