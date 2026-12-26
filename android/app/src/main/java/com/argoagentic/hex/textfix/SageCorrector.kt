package com.argoagentic.hex.textfix

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Greedy ONNX Runtime runner for the local sage-fredt5 ONNX int8 model. */
internal class SageCorrector(modelDir: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = SageTokenizer(File(modelDir, "tokenizer"))
    private val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
    private val encoder = env.createSession(File(modelDir, "int8/encoder_model_int8.onnx").absolutePath, options)
    private val decoder = env.createSession(File(modelDir, "int8/decoder_model_int8.onnx").absolutePath, options)
    private val decoderPast = env.createSession(File(modelDir, "int8/decoder_with_past_model_int8.onnx").absolutePath, options)

    fun correct(text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return text
        val leading = text.takeWhile { it.isWhitespace() }
        val trailing = text.takeLastWhile { it.isWhitespace() }
        val result = clean.split("\n").joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) "" else chunks(trimmed).joinToString(" ") { run(it) }
        }
        return leading + result.trim() + trailing
    }

    private fun chunks(line: String, limit: Int = 700): List<String> {
        if (line.length <= limit) return listOf(line)
        val sentences = Regex("(?<=[.!?…])\\s+").split(line)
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
        val seq = ids.size.toLong()
        val inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(ids.map { it.toLong() }.toLongArray()), longArrayOf(1, seq))
        val attn = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), longArrayOf(1, seq))
        val encResult = encoder.run(mapOf("input_ids" to inputIds, "attention_mask" to attn))
        var firstResult: OrtSession.Result? = null
        var previousResult: OrtSession.Result? = null
        try {
            val hidden = encResult.get(0) as OnnxTensor
            val past = HashMap<String, OnnxTensor>()
            val out = ArrayList<Int>()
            var next = tokenizer.pad()
            val maxNew = maxOf(8, (ids.size * 1.5).toInt() + 4)
            for (step in 0 until maxNew) {
                val decTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(next.toLong())), longArrayOf(1, 1))
                val feed = HashMap<String, OnnxTensor>()
                feed["encoder_attention_mask"] = attn
                feed["input_ids"] = decTensor
                feed["encoder_hidden_states"] = hidden
                if (step != 0) feed.putAll(past)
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
                val names = HashMap<String, OnnxTensor>()
                for (entry in result) {
                    val value = entry.value
                    if (value is OnnxTensor) names[entry.key] = value
                }
                if (step == 0) firstResult = result else {
                    previousResult?.close()
                    previousResult = result
                }
                if (best == tokenizer.eos()) break
                out.add(best)
                if (step == 0) {
                    for (k in 0..7) {
                        for (part in listOf("decoder.key", "decoder.value", "encoder.key", "encoder.value")) {
                            names["present.$k.$part"]?.let { past["past_key_values.$k.$part"] = it }
                        }
                    }
                } else {
                    for (k in 0..7) {
                        for (part in listOf("decoder.key", "decoder.value")) {
                            names["present.$k.$part"]?.let { past["past_key_values.$k.$part"] = it }
                        }
                    }
                }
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
