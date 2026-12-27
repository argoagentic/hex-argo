package com.argoagentic.hex.textfix

import android.content.Context
import com.argoagentic.hex.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The language whose spelling check runs: Russian on the Russian keyboard, English on the English one. */
enum class FixLanguage(val code: String, val dirName: String) {
    Russian("ru", "text-model"),
    English("en", "text-model-en");

    companion object {
        fun forText(text: String, fallback: FixLanguage = Russian): FixLanguage {
            if (text.any { it in '\u0400'..'\u04FF' }) return Russian
            if (text.any { it in 'A'..'Z' || it in 'a'..'z' || it in '\u00C0'..'\u024F' }) return English
            return fallback
        }

        fun forLayout(code: String?, text: String): FixLanguage = when (code?.substringBefore('-')?.lowercase()) {
            "ru" -> Russian
            "en" -> English
            else -> forText(text)
        }
    }
}

internal object TextFixStore {
    const val RU_URL = "https://github.com/argoagentic/hex-argo/releases/latest/download/text-model-ru-int8.zip"
    const val RU_SHA256 = "0b8fc977033a9136e4366f1ded97960b6355e6da1b0a1aa81784b150d5954f5e"
    const val EN_URL = "https://github.com/argoagentic/hex-argo/releases/latest/download/text-model-en-int8.zip"
    const val EN_SHA256 = "84d1734784836123276fb6de8c58523b21180d3fc90b328f577490e5e054001b"

    sealed interface State {
        data object Available : State
        data object Ready : State
        data class Loading(val percent: Int) : State
        data object Failed : State
    }

    private class Model(
        val language: FixLanguage,
        val cacheName: String,
        val url: String,
        val sha256: String,
        val megabytes: Int,
        val required: List<String>,
        val maxZipBytes: Long,
    ) {
        val state = MutableStateFlow<State>(State.Available)
        @Volatile var running = false
        @Volatile var generation = 0
    }

    private val russian = Model(
        FixLanguage.Russian, "text-model-ru.zip", RU_URL, RU_SHA256, 135,
        listOf(
            "tokenizer/vocab.json", "tokenizer/merges.txt", "tokenizer/added_tokens.json", "tokenizer/tokenizer.json",
            "int8/encoder_model_int8.onnx", "int8/decoder_model_int8.onnx", "int8/decoder_with_past_model_int8.onnx",
        ),
        200L * 1024 * 1024,
    )
    private val english = Model(
        FixLanguage.English, "text-model-en.zip", EN_URL, EN_SHA256, 91,
        listOf(
            "tokenizer/tokenizer.json", "tokenizer/config.json",
            "int8/encoder_model.onnx", "int8/decoder_model.onnx", "int8/decoder_with_past_model.onnx",
        ),
        160L * 1024 * 1024,
    )

    private fun model(language: FixLanguage) = if (language == FixLanguage.Russian) russian else english
    fun megabytes(language: FixLanguage) = model(language).megabytes
    fun state(language: FixLanguage): StateFlow<State> = model(language).state.asStateFlow()
    fun dir(context: Context, language: FixLanguage): File = File(context.filesDir, language.dirName)

    fun ready(context: Context, language: FixLanguage): Boolean {
        val base = dir(context, language)
        return model(language).required.all { File(base, it).let { f -> f.isFile && f.length() > 0 } }
    }

    fun refresh(context: Context) {
        for (m in listOf(russian, english)) {
            if (m.running) continue
            if (ready(context, m.language)) m.state.value = State.Ready
            else if (m.state.value is State.Ready) m.state.value = State.Available
        }
    }

    /** Downloads and unpacks [language]'s model in the background. [onProgress] and [onDone] run off the main thread. */
    fun download(context: Context, language: FixLanguage, onProgress: (Int) -> Unit = {}, onDone: (Throwable?) -> Unit = {}) {
        val m = model(language)
        val app = context.applicationContext
        synchronized(m) {
            if (ready(app, language)) {
                m.state.value = State.Ready
                onProgress(100); onDone(null)
                return
            }
            if (m.running) return
            m.running = true
            m.state.value = State.Loading(0)
            val generation = ++m.generation
            Thread({
                var failure: Throwable? = null
                try {
                    downloadBlocking(app, m) { percent ->
                        if (m.generation == generation) {
                            m.state.value = State.Loading(percent)
                            onProgress(percent)
                        }
                    }
                    if (m.generation == generation) m.state.value = State.Ready
                } catch (e: Exception) {
                    failure = e
                    if (m.generation == generation) m.state.value = State.Failed
                } finally {
                    synchronized(m) { if (m.generation == generation) m.running = false }
                }
                onDone(failure)
            }, "hex-text-model-${language.code}").start()
        }
    }

    fun delete(context: Context, language: FixLanguage) {
        val m = model(language)
        synchronized(m) {
            m.generation++
            m.running = false
            dir(context, language).deleteRecursively()
            m.state.value = State.Available
        }
    }

    private fun downloadBlocking(context: Context, m: Model, onProgress: (Int) -> Unit) {
        val cache = File(context.cacheDir, m.cacheName)
        cache.delete()
        val connection = (URL(m.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode !in 200..299) error(context.getString(R.string.text_fix_error))
            val total = connection.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            connection.inputStream.use { input ->
                cache.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        done += count
                        if (done > m.maxZipBytes) error(context.getString(R.string.text_fix_error))
                        if (total > 0) {
                            val percent = ((done * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha != m.sha256) error(context.getString(R.string.text_fix_error))
            unzip(context, cache, m.language)
            onProgress(100)
        } finally {
            connection.disconnect()
            cache.delete()
        }
    }

    private fun unzip(context: Context, zip: File, language: FixLanguage) {
        val target = dir(context, language)
        val temp = File(context.filesDir, "${language.dirName}.tmp")
        val old = File(context.filesDir, "${language.dirName}.old")
        temp.deleteRecursively()
        old.deleteRecursively()
        temp.mkdirs()
        try {
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory) continue
                    val out = File(temp, name)
                    val canonical = out.canonicalFile
                    if (!canonical.path.startsWith(temp.canonicalPath + File.separator)) error("bad archive path")
                    canonical.parentFile?.mkdirs()
                    canonical.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (target.exists()) target.renameTo(old)
            if (!temp.renameTo(target)) {
                target.deleteRecursively()
                if (!temp.renameTo(target)) error("could not rename model folder")
            }
            old.deleteRecursively()
        } catch (e: Exception) {
            temp.deleteRecursively()
            if (old.exists() && !target.exists()) old.renameTo(target)
            throw e
        }
    }
}
