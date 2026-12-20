package com.solosystem.app.data

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class WaterStatus { OK, INVALID_AMOUNT, DAILY_MAX_REACHED }

data class WaterDay(val date: String, val ml: Int, val targetMl: Int) {
    val goalMet: Boolean get() = targetMl > 0 && ml >= targetMl
    val fraction: Float get() = if (targetMl <= 0) 0f else (ml.toFloat() / targetMl).coerceIn(0f, 1f)
}

data class WaterAddResult(val status: WaterStatus, val day: WaterDay) {
    val added: Boolean get() = status == WaterStatus.OK
}

/**
 * Daily water log. Stored in its OWN SharedPreferences file ("solo_water"), so it cannot interfere with the
 * existing "solo" player data. This class only tracks water; it never gives XP (see ProgressionService).
 */
class WaterTracker(
    private val prefs: SharedPreferences,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("solo_water", Context.MODE_PRIVATE)
    )

    private fun dateKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs()))

    fun today(defaultTargetMl: Int = ProgressionConfig.WATER_DEFAULT_TARGET_ML): WaterDay =
        readAll()[dateKey()] ?: WaterDay(dateKey(), 0, sanitizeTarget(defaultTargetMl))

    /**
     * Adds a drink to today. Rejects out-of-range amounts and anything that would push today's total above
     * the daily maximum (typing 9999 can't be used to fake a goal). [targetMl] is remembered for today.
     */
    fun add(ml: Int, targetMl: Int): WaterAddResult = synchronized(LOCK) {
        val date = dateKey()
        val all = readAll()
        val target = sanitizeTarget(targetMl)
        val current = all[date] ?: WaterDay(date, 0, target)
        if (ml < ProgressionConfig.WATER_MIN_ENTRY_ML || ml > ProgressionConfig.WATER_MAX_ENTRY_ML) {
            return WaterAddResult(WaterStatus.INVALID_AMOUNT, current)
        }
        if (current.ml + ml > ProgressionConfig.WATER_MAX_DAILY_ML) {
            return WaterAddResult(WaterStatus.DAILY_MAX_REACHED, current)
        }
        val updated = WaterDay(date, current.ml + ml, target)
        all[date] = updated
        prefs.edit()
            .putString(KEY_DAYS, encode(all))
            .putString(KEY_LAST, "$date:$ml")
            .apply()
        WaterAddResult(WaterStatus.OK, updated)
    }

    /**
     * Undoes the most recent add made TODAY (fix a mis-tap). Water totals go down, but an XP reward that was
     * already paid for today's goal is never paid twice and is not taken back.
     */
    fun undoLast(): Boolean = synchronized(LOCK) {
        val last = prefs.getString(KEY_LAST, "") ?: ""
        val i = last.indexOf(':')
        if (i <= 0) return false
        val date = last.substring(0, i)
        val ml = last.substring(i + 1).toIntOrNull() ?: return false
        val all = readAll()
        val d = all[date]
        if (date != dateKey() || d == null || ml <= 0 || d.ml < ml) return false
        all[date] = d.copy(ml = d.ml - ml)
        prefs.edit().putString(KEY_DAYS, encode(all)).remove(KEY_LAST).apply()
        true
    }

    /** Dates (yyyy-MM-dd) within [dates] on which the goal was reached. */
    fun goalMetDates(dates: Collection<String>): Set<String> {
        val all = readAll()
        return dates.filter { all[it]?.goalMet == true }.toSet()
    }

    // ---- storage: "date:ml:target;date:ml:target" ----

    private fun readAll(): MutableMap<String, WaterDay> {
        val out = java.util.TreeMap<String, WaterDay>()
        val raw = prefs.getString(KEY_DAYS, "") ?: ""
        for (entry in raw.split(';')) {
            val p = entry.split(':')
            if (p.size != 3) continue
            val ml = p[1].toIntOrNull() ?: continue
            val tg = p[2].toIntOrNull() ?: continue
            if (!DayLog.isValidDate(p[0]) || ml < 0 || tg <= 0) continue
            out[p[0]] = WaterDay(p[0], ml, tg)
        }
        return out
    }

    private fun encode(all: Map<String, WaterDay>): String =
        all.values.sortedBy { it.date }.takeLast(MAX_DAYS).joinToString(";") { "${it.date}:${it.ml}:${it.targetMl}" }

    private fun sanitizeTarget(t: Int): Int =
        if (t <= 0) ProgressionConfig.WATER_DEFAULT_TARGET_ML
        else t.coerceIn(ProgressionConfig.WATER_MIN_TARGET_ML, ProgressionConfig.WATER_MAX_TARGET_ML)

    companion object {
        private const val KEY_DAYS = "days"
        private const val KEY_LAST = "last"
        private const val MAX_DAYS = 120
        private val LOCK = Any()

        /** Daily goal for a body weight: 35 ml per kg (same rule as UserProfile.waterLiters()), clamped to a sane range. */
        fun targetMlForWeight(weightKg: Float): Int =
            if (weightKg <= 0f) ProgressionConfig.WATER_DEFAULT_TARGET_ML
            else (weightKg * ProgressionConfig.WATER_ML_PER_KG).roundToInt()
                .coerceIn(ProgressionConfig.WATER_MIN_TARGET_ML, ProgressionConfig.WATER_MAX_TARGET_ML)
    }
}
