package com.argoagentic.hex.speech

import android.app.ActivityManager
import android.content.Context

/** GigaAM v4 quantization choices: one model at a time for Russian dictation. */
internal enum class GigaamModel(val key: String, val model: ModelStore) {
    Full("f16", ModelStore.russianF16),
    Q8("q8_0", ModelStore.russian),
    Q6("q6_k", ModelStore.russianQ6),
    Q5("q5_k_m", ModelStore.russianQ5),
    Q4("q4_k_m", ModelStore.russianQ4);

    companion object {
        /** Android reports less RAM than the marketing size: a 2 GB phone shows about 1.8 GiB, 4 GB about 3.6,
         * 6 GB about 5.6 and 8 GB about 7.4. Thresholds sit below those values with a small tolerance. */
        private const val GIB = 1024.0 * 1024.0 * 1024.0
        private const val FULL_GIB = 6.8
        private const val Q8_GIB = 4.8
        private const val Q6_GIB = 2.8

        fun matching(key: String?): GigaamModel = entries.firstOrNull { it.key == key } ?: Q8

        /** The model that fits this phone's RAM: 8 GB and up F16, 6 GB Q8_0, 4 GB Q6_K, 2 GB Q4_K_M. */
        fun recommendedForRamBytes(totalRamBytes: Long): GigaamModel {
            val gib = totalRamBytes.coerceAtLeast(0L) / GIB
            return when {
                gib >= FULL_GIB -> Full
                gib >= Q8_GIB -> Q8
                gib >= Q6_GIB -> Q6
                else -> Q4
            }
        }

        fun recommended(context: Context): GigaamModel {
            val manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val info = ActivityManager.MemoryInfo()
            manager?.getMemoryInfo(info)
            val ram = info.totalMem.takeIf { it > 0L } ?: (2L * (1L shl 30))
            return recommendedForRamBytes(ram)
        }
    }
}
