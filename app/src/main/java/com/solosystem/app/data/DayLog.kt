package com.solosystem.app.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Small, dependency-free helpers for "yyyy-MM-dd" date strings (the same format GameRepository.today()
 * already uses) and for storing short date histories as a single comma separated string.
 *
 * Everything here is tolerant of corrupt input: bad tokens are ignored, never thrown.
 */
object DayLog {
    private const val DATE_PATTERN = "yyyy-MM-dd"
    private const val MAX_STORED_DAYS = 120

    private fun fmt() = SimpleDateFormat(DATE_PATTERN, Locale.US).apply { isLenient = false }

    fun isValidDate(s: String): Boolean = parse(s) != null

    private fun parse(s: String): Calendar? = try {
        val f = fmt()
        val d = f.parse(s)
        // Strict: re-format and compare, because SimpleDateFormat silently ignores trailing text.
        if (d == null || f.format(d) != s) null else Calendar.getInstance().apply { time = d }
    } catch (e: Exception) {
        null
    }

    fun addDays(date: String, days: Int): String {
        val cal = parse(date) ?: return date
        cal.add(Calendar.DAY_OF_YEAR, days)
        return fmt().format(cal.time)
    }

    /** First day of the week that contains [date]. [firstDayOfWeek] is a java.util.Calendar constant. */
    fun weekStart(date: String, firstDayOfWeek: Int): String {
        val cal = parse(date) ?: return date
        val diff = (cal.get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, -diff)
        return fmt().format(cal.time)
    }

    /** The 7 dates (inclusive) of the week that contains [date], oldest first. */
    fun weekDates(date: String, firstDayOfWeek: Int): List<String> {
        val start = weekStart(date, firstDayOfWeek)
        return (0..6).map { addDays(start, it) }
    }

    // ---- compact set-of-dates storage ("2026-12-19,2026-12-20") ----

    fun parseDates(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() && isValidDate(it) }.toSortedSet()
    }

    /** Returns [raw] with [date] added, de-duplicated, sorted and limited to the most recent days. */
    fun withDate(raw: String?, date: String): String {
        val all = parseDates(raw).toMutableSet()
        if (isValidDate(date)) all.add(date)
        return all.toSortedSet().toList().takeLast(MAX_STORED_DAYS).joinToString(",")
    }
}
