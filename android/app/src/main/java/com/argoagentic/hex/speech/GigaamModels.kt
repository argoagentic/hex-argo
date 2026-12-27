package com.argoagentic.hex.speech

/** GigaAM v4 quantization choices: one model at a time for Russian dictation. */
internal enum class GigaamModel(val key: String, val model: ModelStore) {
    Full("f16", ModelStore.russianF16),
    Q8("q8_0", ModelStore.russian),
    Q6("q6_k", ModelStore.russianQ6),
    Q5("q5_k_m", ModelStore.russianQ5),
    Q4("q4_k_m", ModelStore.russianQ4);

    companion object {
        fun matching(key: String?): GigaamModel = entries.firstOrNull { it.key == key } ?: Q8
    }
}
