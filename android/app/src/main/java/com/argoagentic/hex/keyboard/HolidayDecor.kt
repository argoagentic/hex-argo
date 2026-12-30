package com.argoagentic.hex.keyboard

import java.time.LocalDate

/** New Year keyboard decoration: a garland from 25 December to 8 January and one short snowfall per day. */
internal object HolidayDecor {
    fun inSeason(date: LocalDate = LocalDate.now()): Boolean {
        val month = date.monthValue
        val day = date.dayOfMonth
        return month == 12 && day >= 25 || month == 1 && day <= 8
    }

    fun shouldSnow(date: LocalDate, lastSnowDate: String?): Boolean =
        inSeason(date) && lastSnowDate != date.toString()

    /** The New Year card shows in the menu during the season, never in a password field. */
    fun showCard(date: LocalDate = LocalDate.now(), secure: Boolean): Boolean = inSeason(date) && !secure
}
