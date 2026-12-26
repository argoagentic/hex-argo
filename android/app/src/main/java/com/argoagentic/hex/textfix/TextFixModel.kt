package com.argoagentic.hex.textfix

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal object TextFixStore {
    const val MODEL_URL = "https://github.com/argoagentic/hex-argo/releases/latest/download/text-model-ru-int8.zip"
    const val MODEL_SHA256 = "0b8fc977033a9136e4366f1ded97960b6355e6da1b0a1aa81784b150d5954f5e"
    private const val MAX_ZIP_BYTES = 200L * 1024 * 1024

    fun dir(context: Context): File = File(context.filesDir, "text-model")

    fun ready(context: Context): Boolean {
        val base = dir(context)
        val required = listOf(
            "tokenizer/vocab.json", "tokenizer/merges.txt", "tokenizer/added_tokens.json", "tokenizer/tokenizer.json",
            "int8/encoder_model_int8.onnx", "int8/decoder_model_int8.onnx", "int8/decoder_with_past_model_int8.onnx",
        )
        return required.all { File(base, it).let { f -> f.isFile && f.length() > 0 } }
    }

    fun download(context: Context, onProgress: (Int) -> Unit) {
        val cache = File(context.cacheDir, "text-model.zip")
        cache.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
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
                        if (done > MAX_ZIP_BYTES) error("Модель больше ожидаемого размера")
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
            if (sha != MODEL_SHA256) error("Контрольная сумма модели не совпала")
            unzip(cache, context)
            onProgress(100)
        } finally {
            connection.disconnect()
            cache.delete()
        }
    }

    private fun unzip(zip: File, context: Context) {
        val target = dir(context)
        val temp = File(context.filesDir, "text-model.tmp")
        val old = File(context.filesDir, "text-model.old")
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
                    if (!canonical.path.startsWith(temp.canonicalPath + File.separator)) error("Некорректный архив модели")
                    canonical.parentFile?.mkdirs()
                    canonical.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (target.exists()) target.renameTo(old)
            if (!temp.renameTo(target)) {
                target.deleteRecursively()
                if (!temp.renameTo(target)) error("Не удалось сохранить модель")
            }
            old.deleteRecursively()
        } catch (e: Exception) {
            temp.deleteRecursively()
            if (old.exists() && !target.exists()) old.renameTo(target)
            throw e
        }
    }
}
