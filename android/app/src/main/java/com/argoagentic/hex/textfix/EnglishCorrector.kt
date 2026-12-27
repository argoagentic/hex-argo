package com.argoagentic.hex.textfix

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Greedy ONNX Runtime runner for the English GEC T5 ONNX int8 model (Unbabel/gec-t5_small). */
internal class EnglishCorrector(modelDir: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = EnglishTokenizer(File(modelDir, "tokenizer/tokenizer.json"))
    private val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
    private val encoder = env.createSession(File(modelDir, "int8/encoder_model.onnx").absolutePath, options)
    private val decoder = env.createSession(File(modelDir, "int8/decoder_model.onnx").absolutePath, options)
    private val decoderPast = env.createSession(File(modelDir, "int8/decoder_with_past_model.onnx").absolutePath, options)

    fun correct(text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return text
        val leading = text.takeWhile { it.isWhitespace() }
        val trailing = text.takeLastWhile { it.isWhitespace() }
        val result = clean.split("\n").joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) "" else chunks(trimmed).joinToString(" ") { chunk ->
                val fixed = run(chunk).trim()
                fixed.ifEmpty { chunk }
            }
        }
        return leading + result.trim() + trailing
    }

    private fun chunks(line: String, limit: Int = 700): List<String> {
        if (line.length <= limit) return listOf(line)
        val sentences = Regex("(?<=[.!?])\\s+").split(line)
        val result = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                result.add(current.toString())
                current.setLength(0)
            }
        }
        for (sentence in sentences) {
            var piece = sentence
            while (piece.length > limit) {
                flush()
                result.add(piece.substring(0, limit))
                piece = piece.substring(limit)
            }
            when {
                current.isEmpty() -> current.append(piece)
                current.length + 1 + piece.length <= limit -> current.append(' ').append(piece)
                else -> { flush(); current.append(piece) }
            }
        }
        flush()
        return result
    }

    private fun run(text: String): String {
        val ids = tokenizer.encode(text).take(480)
        if (ids.isEmpty()) return text
        val seq = ids.size.toLong()
        val inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(ids.map { it.toLong() }.toLongArray()), longArrayOf(1, seq))
        val attn = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), longArrayOf(1, seq))
        val encResult = encoder.run(mapOf("input_ids" to inputIds, "attention_mask" to attn))
        var firstResult: OrtSession.Result? = null
        var previousResult: OrtSession.Result? = null
        var past: HashMap<String, OnnxTensor>? = null
        try {
            val hidden = encResult.get(0) as OnnxTensor
            val out = ArrayList<Int>()
            var next = tokenizer.pad()
            val maxNew = minOf(512, maxOf(16, ids.size * 2 + 8))
            for (step in 0 until maxNew) {
                val decTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(next.toLong())), longArrayOf(1, 1))
                val feed = HashMap<String, OnnxTensor>()
                feed["encoder_attention_mask"] = attn
                feed["input_ids"] = decTensor
                feed["encoder_hidden_states"] = hidden
                past?.let { feed.putAll(it) }
                val result = if (step == 0) decoder.run(feed) else decoderPast.run(feed)
                decTensor.close()
                val logits = result.get(0) as OnnxTensor
                val row = logits.floatBuffer
                var best = 0
                var bestValue = Float.NEGATIVE_INFINITY
                for (i in 0 until row.limit()) {
                    val value = row.get(i)
                    if (value > bestValue) {
                        bestValue = value
                        best = i
                    }
                }
                val nextPast = HashMap<String, OnnxTensor>()
                if (step == 0) {
                    for (entry in result) {
                        if (!entry.key.startsWith("present.")) continue
                        val value = entry.value as? OnnxTensor ?: continue
                        nextPast[entry.key.replace("present.", "past_key_values.")] = value
                    }
                    firstResult = result
                } else {
                    past?.forEach { (key, value) -> if (".encoder." in key) nextPast[key] = value }
                    for (entry in result) {
                        if (!entry.key.startsWith("present.")) continue
                        if (".decoder." !in entry.key) continue
                        val value = entry.value as? OnnxTensor ?: continue
                        nextPast[entry.key.replace("present.", "past_key_values.")] = value
                    }
                    previousResult?.close()
                    previousResult = result
                }
                past = nextPast
                if (best == tokenizer.eos()) break
                out.add(best)
                next = best
            }
            return tokenizer.decode(out)
        } finally {
            previousResult?.close()
            firstResult?.close()
            encResult.close()
            inputIds.close()
            attn.close()
        }
    }

    override fun close() {
        try { encoder.close() } catch (_: Exception) {}
        try { decoder.close() } catch (_: Exception) {}
        try { decoderPast.close() } catch (_: Exception) {}
        try { options.close() } catch (_: Exception) {}
    }
}
