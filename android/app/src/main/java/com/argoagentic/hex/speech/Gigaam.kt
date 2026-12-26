package com.argoagentic.hex.speech

/** GigaAM v4 Russian dictation: ai-sage's GigaAM v4 e2e RNN-T through transcribe.cpp, in libhexenglish.so, which is
 * loaded the first time this is used, so never while the Russian model isn't downloaded. */
internal object Gigaam {
    init { System.loadLibrary("hexenglish") }
    /** A session, or 0 when it failed ([outOfMemory] says whether memory was why). */
    external fun load(file: String, threads: Int): Long
    external fun outOfMemory(): Boolean
    external fun free(handle: Long)
    /** UTF-8 text, or null when it failed or [abort] stopped it. */
    external fun decode(handle: Long, pcm: ShortArray, count: Int, job: Long): ByteArray?
    external fun abort(job: Long)
}
