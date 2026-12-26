package com.argoagentic.hex.textfix

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** Pure Kotlin byte-level BPE tokenizer for ai-forever/sage-fredt5-distilled-95m. */
internal class SageTokenizer(folder: File) {
    private val vocab = HashMap<String, Int>()
    private val inverse = HashMap<Int, String>()
    private val merges = HashMap<String, Int>()
    private val byteEncoder = HashMap<Int, Char>()
    private val byteDecoder = HashMap<Char, Int>()
    private val lmId: Int
    private val padId: Int
    private val eosId: Int
    private val unkId: Int

    init {
        val root = JSONObject(File(folder, "vocab.json").readText(Charsets.UTF_8))
        for (key in root.keys()) {
            val id = root.getInt(key)
            vocab[key] = id
            inverse[id] = key
        }
        File(folder, "merges.txt").forEachLine { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                val at = trimmed.indexOf(' ')
                if (at > 0) merges[trimmed] = merges.size
            }
        }
        val added = JSONObject(File(folder, "added_tokens.json").readText(Charsets.UTF_8))
        lmId = added.optInt("<LM>", 50357)
        padId = vocab["<pad>"] ?: 0
        eosId = vocab["</s>"] ?: 2
        unkId = vocab["<unk>"] ?: 3

        val bs = ArrayList<Int>()
        for (b in '!'.code..'~'.code) bs.add(b)
        for (b in 0xA1..0xAC) bs.add(b)
        for (b in 0xAE..0xFF) bs.add(b)
        val cs = ArrayList(bs)
        var n = 0
        for (b in 0..255) {
            if (b !in bs) {
                bs.add(b)
                cs.add(256 + n)
                n++
            }
        }
        for (i in bs.indices) {
            byteEncoder[bs[i]] = cs[i].toChar()
            byteDecoder[cs[i].toChar()] = bs[i]
        }
    }

    fun encode(text: String): List<Int> {
        val ids = ArrayList<Int>()
        ids.add(lmId)
        for (match in PATTERN.findAll(text)) {
            val encoded = StringBuilder()
            for (byte in match.value.toByteArray(Charsets.UTF_8)) {
                byteEncoder[byte.toInt() and 0xFF]?.let { encoded.append(it) }
            }
            for (piece in bpe(encoded.toString())) {
                ids.add(vocab[piece] ?: unkId)
            }
        }
        return ids
    }

    private fun bpe(token: String): List<String> {
        if (token.length <= 1) return listOf(token)
        var word = token.map { it.toString() }.toMutableList()
        while (word.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestKey: String? = null
            for (i in 0 until word.size - 1) {
                val key = word[i] + " " + word[i + 1]
                val rank = merges[key]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestKey = key
                }
            }
            if (bestKey == null) break
            val parts = bestKey.split(" ")
            val left = parts[0]
            val right = parts[1]
            val merged = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == left && word[i + 1] == right) {
                    merged.add(left + right)
                    i += 2
                } else {
                    merged.add(word[i])
                    i++
                }
            }
            word = merged
            if (word.size == 1) break
        }
        return word
    }

    fun decode(ids: List<Int>): String {
        val bytes = ByteArrayOutputStream()
        for (id in ids) {
            if (id == padId || id == eosId) continue
            val piece = inverse[id] ?: continue
            for (ch in piece) {
                val value = byteDecoder[ch]
                if (value != null) bytes.write(value)
            }
        }
        return bytes.toString("UTF-8")
    }

    fun pad(): Int = padId
    fun eos(): Int = eosId

    private companion object {
        val PATTERN = Regex("""'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+""")
    }
}
