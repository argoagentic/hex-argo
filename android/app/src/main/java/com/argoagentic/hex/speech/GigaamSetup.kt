package com.argoagentic.hex.speech

import android.content.Context

/** A pending question after an app update: the phone's recommended model differs from the chosen one. */
internal data class GigaamUpgrade(val recommended: GigaamModel, val selected: GigaamModel)

/** First-install download and the once-per-update model question for GigaAM v4. */
internal object GigaamSetup {
    private const val PREFS = "gigaam_setup"
    private const val FIRST_DONE = "first_done"
    private const val VERSION = "version"

    private fun versionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** Runs when the app opens. A fresh install downloads and activates the recommended model; an update asks
     * when the chosen model differs (null otherwise). */
    @Synchronized fun opened(context: Context, speech: SpeechPreferences): GigaamUpgrade? {
        val c = context.applicationContext
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = versionCode(c)
        val recommended = GigaamModel.recommended(c)
        val firstDone = prefs.getBoolean(FIRST_DONE, false)
        if (!firstDone) {
            val existing = c.getSharedPreferences("setup", Context.MODE_PRIVATE).all.isNotEmpty() ||
                c.getSharedPreferences("speech", Context.MODE_PRIVATE).all.isNotEmpty()
            prefs.edit().putBoolean(FIRST_DONE, true).apply()
            if (!existing) {
                prefs.edit().putLong(VERSION, code).apply()
                speech.gigaamModel = recommended
                recommended.model.download(c)
                return null
            }
            // An install from before this feature: treat it as an update.
            if (speech.gigaamModel != recommended) return GigaamUpgrade(recommended, speech.gigaamModel)
            prefs.edit().putLong(VERSION, code).apply()
            return null
        }
        if (prefs.getLong(VERSION, 0L) == code) return null
        if (speech.gigaamModel != recommended) return GigaamUpgrade(recommended, speech.gigaamModel)
        prefs.edit().putLong(VERSION, code).apply()
        return null
    }

    /** Yes: activate the recommended model, remove every other GigaAM model and download it if needed. */
    @Synchronized fun accept(context: Context, speech: SpeechPreferences, upgrade: GigaamUpgrade) {
        val c = context.applicationContext
        speech.gigaamModel = upgrade.recommended
        GigaamModel.entries.filter { it != upgrade.recommended }.forEach { it.model.delete(c) }
        upgrade.recommended.model.download(c)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(FIRST_DONE, true).putLong(VERSION, versionCode(c)).apply()
    }

    /** No: keep the chosen model and ask again on the next app update. */
    @Synchronized fun decline(context: Context, upgrade: GigaamUpgrade) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(FIRST_DONE, true).putLong(VERSION, versionCode(context)).apply()
    }
}
