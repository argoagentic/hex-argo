package com.argoagentic.hex.textfix

import java.io.File
import java.text.Normalizer
import org.json.JSONObject

/** Pure Kotlin Unigram tokenizer for the English GEC T5 model (tokenizer.json from Unbabel/gec-t5_small). */
internal class EnglishTokenizer(file: File) {
    private val unkId = 2
    private val padId = 0
    private val eosId = 1
    private val scores: FloatArray
    private val tokens: Array<String?>
    private val ids = HashMap<String, Int>()
    private var maxTokenLength = 1

    init {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        val vocab = root.getJSONObject("model").getJSONArray("vocab")
        val size = vocab.length()
        val list = ArrayList<Pair<String, Double>>(size)
        for (i in 0 until size) {
            val entry = vocab.getJSONArray(i)
            list.add(entry.getString(0) to entry.getDouble(1))
        }
        tokens = arrayOfNulls(size)
        scores = FloatArray(size)
        for (i in 0 until size) {
            val (token, score) = list[i]
            tokens[i] = token
            scores[i] = score.toFloat()
            if (i >= 3 && !token.startsWith("<extra_id_") && token != "<pad>" && token != "</s>" && token != "<unk>") {
                ids[token] = i
                if (token.length > maxTokenLength) maxTokenLength = token.length
            }
        }
    }

    fun encode(text: String): IntArray {
        val out = ArrayList<Int>()
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        for (word in normalized.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            piece(piece = "\u2581$word", out = out)
        }
        out.add(eosId)
        return out.toIntArray()
    }

    private fun piece(piece: String, out: MutableList<Int>) {
        val n = piece.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(n + 1) { -1 }
        val prevId = IntArray(n + 1) { -1 }
        best[0] = 0.0
        for (i in 0 until n) {
            if (best[i] == Double.NEGATIVE_INFINITY) continue
            val limit = minOf(n, i + maxTokenLength)
            val sb = StringBuilder()
            var j = i
            while (j < limit) {
                sb.append(piece[j])
                j++
                val id = ids[sb.toString()]
                if (id != null) {
                    val candidate = best[i] + scores[id]
                    if (candidate > best[j]) {
                        best[j] = candidate; prev[j] = i; prevId[j] = id
                    }
                }
            }
            // A character the vocabulary does not cover still gets a path through <unk>.
            val fallback = best[i] - 100.0
            if (fallback > best[i + 1]) {
                best[i + 1] = fallback; prev[i + 1] = i; prevId[i + 1] = unkId
            }
        }
        if (best[n] == Double.NEGATIVE_INFINITY) {
            out.add(unkId)
            return
        }
        val reversed = ArrayList<Int>()
        var at = n
        while (at > 0) {
            reversed.add(prevId[at])
            at = prev[at]
        }
        for (i in reversed.indices.reversed()) out.add(reversed[i])
    }

    fun decode(ids: List<Int>): String {
        val sb = StringBuilder()
        for (id in ids) {
            if (id == padId || id == eosId || id == unkId) continue
            val token = tokens.getOrNull(id) ?: continue
            if (token.startsWith("<extra_id_") || token == "<pad>" || token == "</s>" || token == "<unk>") continue
            sb.append(token.replace('\u2581', ' '))
        }
        return sb.toString().trimStart(' ')
    }

    fun pad() = padId
    fun eos() = eosId
}
