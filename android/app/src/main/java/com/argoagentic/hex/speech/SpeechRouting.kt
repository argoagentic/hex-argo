package com.argoagentic.hex.speech

/** The model a dictation runs on: today's ([Standard]), Labs › Faster English dictation's ([English]), or GigaAM v4
 * for Russian ([Russian]). */
internal enum class Engine { Standard, English, Russian }

/** Faster English dictation takes English, and only English, decided from the options captured when the dictation
 * started, so changing the language before it finishes doesn't move it. Paste in English (translating Spanish) stays
 * with today's model: the faster one only writes the English it hears. So does Automatic choosing among several
 * languages (Labs › Automatic listens for the language): which one was spoken is known only once today's model heard it.
 * GigaAM v4 takes Russian (and English words it hears) when its model is downloaded and the dictation is Russian. */
internal fun engineFor(options: SpeechOptions): Engine = when {
    options.fastEnglish && options.spoken == DictationLanguage.English && !options.translate && options.candidates.size <= 1 ->
        Engine.English
    options.gigaam && options.spoken == DictationLanguage.Russian && !options.translate && options.candidates.size <= 1 ->
        Engine.Russian
    else -> Engine.Standard
}

/** Why the faster model couldn't run: no verified file (missing, or failing its SHA-256), Android short of memory for
 * it (before loading it, or its load ran out), or a load that failed otherwise. */
internal enum class Unready { NoFile, LowMemory, LoadFailed }

/** What the faster model did with a dictation. */
internal sealed interface EnglishResult {
    data class Text(val text: String) : EnglishResult
    data class Unavailable(val why: Unready) : EnglishResult
    /** It ran and failed, or the person discarded the dictation while it ran. */
    data object Failed : EnglishResult
}

/** The model that wrote a dictation, for Labs › Diagnostics' last dictation: today's, the faster English one, GigaAM v4,
 * or today's after one of those couldn't run ([Unready] says why) or failed. */
internal enum class RanOn { Standard, Faster, Gigaam, NoFile, LowMemory, LoadFailed, FasterFailed, GigaamNoFile, GigaamLowMemory, GigaamLoadFailed, GigaamFailed }

/** What Labs › Automatic listens for the language chose for a dictation among [candidates] (the keyboard's language first):
 * the one it was written in ([chosen], an index), each candidate's probability among them and the choice's microseconds.
 * [probabilities] is null when there was one candidate, so nothing was chosen. */
internal class LanguageChoice(val candidates: List<DictationLanguage>, val chosen: Int, val probabilities: List<Double>?,
                              val micros: Long = 0) {
    val language get() = candidates[chosen]
}

/** A dictation's text (null when it failed), the model that wrote it and, with Labs › Automatic listens for the language,
 * what it chose. */
internal data class Decoded(val text: String?, val ran: RanOn = RanOn.Standard, val choice: LanguageChoice? = null) {
    /** A shortage of memory sent it to today's model. */
    val lowMemory get() = ran == RanOn.LowMemory || ran == RanOn.GigaamLowMemory
}

/** Runs the faster model on [pcm] when [engine] says so. When it can't, or it fails, the same audio goes to today's
 * model, so nothing said is lost; only a dictation the person discarded ([abandoned]) is not tried again. */
internal fun transcribe(engine: Engine, pcm: ShortArray, count: Int, abandoned: () -> Boolean,
                        english: (ShortArray, Int) -> EnglishResult, standard: (ShortArray, Int) -> String?,
                        russian: ((ShortArray, Int) -> EnglishResult)? = null): Decoded {
    if (engine == Engine.Standard) return Decoded(standard(pcm, count))
    if (engine == Engine.Russian) {
        val result = russian?.invoke(pcm, count) ?: EnglishResult.Unavailable(Unready.NoFile)
        return when (result) {
            is EnglishResult.Text -> Decoded(result.text, RanOn.Gigaam)
            is EnglishResult.Unavailable -> Decoded(standard(pcm, count), when (result.why) {
                Unready.NoFile -> RanOn.GigaamNoFile
                Unready.LowMemory -> RanOn.GigaamLowMemory
                Unready.LoadFailed -> RanOn.GigaamLoadFailed
            })
            EnglishResult.Failed -> if (abandoned()) Decoded(null, RanOn.Gigaam) else Decoded(standard(pcm, count), RanOn.GigaamFailed)
        }
    }
    return when (val result = english(pcm, count)) {
        is EnglishResult.Text -> Decoded(result.text, RanOn.Faster)
        is EnglishResult.Unavailable -> Decoded(standard(pcm, count), when (result.why) {
            Unready.NoFile -> RanOn.NoFile
            Unready.LowMemory -> RanOn.LowMemory
            Unready.LoadFailed -> RanOn.LoadFailed
        })
        EnglishResult.Failed -> if (abandoned()) Decoded(null, RanOn.Faster) else Decoded(standard(pcm, count), RanOn.FasterFailed)
    }
}

/** Custom vocabulary for today's model: Whisper's initial prompt, as it has always been. The faster model takes the
 * terms themselves. */
internal fun whisperPrompt(vocabulary: List<String>) = vocabulary.takeIf { it.isNotEmpty() }?.joinToString(", ")

/** A dictation shows one note. The 1-minute stop ([recording]) explains words that are missing, so it wins. */
internal fun dictationNote(recording: String?, engine: String?) = recording ?: engine
