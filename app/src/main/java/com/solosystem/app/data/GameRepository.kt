package com.solosystem.app.data

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Quest(
    val key: String,
    val title: String,
    val unit: String,
    val target: Float,
    val step: Float
)

data class AttributeItem(
    val key: String,
    val code: String,
    val titleFa: String
)

data class CompletionResult(
    val completedNow: Boolean,
    val leveledUp: Boolean,
    val newLevel: Int,
    val rewardXp: Int
)

enum class GrantStatus {
    /** XP was added. */
    GRANTED,

    /** This eventId was already paid out once; nothing changed. */
    ALREADY_CLAIMED,

    /** Device date is earlier than the latest date a reward was paid on (clock rewound); nothing changed. */
    CLOCK_BACKWARDS,

    /** Bad eventId or non-positive amount; nothing changed. */
    INVALID
}

data class ExpGrant(
    val status: GrantStatus,
    val eventId: String,
    val amount: Int,
    val leveledUp: Boolean,
    val newLevel: Int
) {
    val granted: Boolean get() = status == GrantStatus.GRANTED
}

/**
 * Preserves all original SharedPreferences ("solo") keys, formulas, and daily reset behavior
 * so existing player progress is never lost or altered across updates or theme changes.
 */
class GameRepository(
    private val prefs: SharedPreferences,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    /** Original constructor, unchanged for callers: same "solo" SharedPreferences file as before. */
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("solo", Context.MODE_PRIVATE)
    )

    val attributes: List<AttributeItem> = listOf(
        AttributeItem("str", "STR", "قدرت"),
        AttributeItem("agi", "AGI", "چابکی"),
        AttributeItem("vit", "VIT", "جان"),
        AttributeItem("end", "END", "استقامت")
    )

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs()))

    fun level(): Int = prefs.getInt("level", 1)
    fun xp(): Int = prefs.getInt("xp", 0)
    fun xpNeeded(l: Int = level()): Int = 100 * l
    fun points(): Int = prefs.getInt("points", 0)
    fun streak(): Int = prefs.getInt("streak", 0)
    fun totalCompleted(): Int = prefs.getInt("total", 0)
    fun isDone(): Boolean = prefs.getBoolean("done", false)
    fun hasPenalty(): Boolean = prefs.getBoolean("penalty", false)
    fun dailyRewardXp(): Int = 50 + level() * 10

    fun statValue(key: String): Int = prefs.getInt(key, 10)
    fun questProgress(key: String): Float = prefs.getFloat("p_$key", 0f)

    fun rank(): String {
        val l = level()
        return when {
            l < 5 -> "E"
            l < 10 -> "D"
            l < 20 -> "C"
            l < 30 -> "B"
            l < 45 -> "A"
            else -> "S"
        }
    }

    fun quests(): List<Quest> {
        val l = level()
        val reps = minOf(100, 10 + l * 3).toFloat()
        val km = minOf(10f, Math.round((1f + l * 0.3f) * 2) / 2f)
        return listOf(
            Quest("pushup", "شنا", "بار", reps, 5f),
            Quest("situp", "دراز و نشست", "بار", reps, 5f),
            Quest("squat", "اسکات", "بار", reps, 5f),
            Quest("run", "دویدن", "کیلومتر", km, 0.5f)
        )
    }

    fun checkNewDay() {
        val t = today()
        val last = prefs.getString("date", "") ?: ""
        if (last == t) return
        val editor = prefs.edit()
        var penalty = false
        if (last.isNotEmpty() && !isDone()) {
            penalty = true
            editor.putInt("xp", maxOf(0, xp() - 30))
            editor.putInt("streak", 0)
        }
        for (k in listOf("pushup", "situp", "squat", "run")) {
            editor.putFloat("p_$k", 0f)
        }
        editor.putBoolean("done", false)
        editor.putBoolean("penalty", penalty)
        editor.putString("date", t)
        editor.apply()
    }

    fun addProgress(quest: Quest, amount: Float): CompletionResult? {
        if (isDone()) return null
        val cur = questProgress(quest.key)
        prefs.edit().putFloat("p_${quest.key}", minOf(quest.target, cur + amount)).apply()
        return checkCompletion()
    }

    private fun checkCompletion(): CompletionResult? {
        if (isDone()) return null
        val allDone = quests().all { questProgress(it.key) >= it.target }
        if (!allDone) return null

        val reward = dailyRewardXp()
        val editor = prefs.edit()
        editor.putBoolean("done", true)
        editor.putInt("streak", streak() + 1)
        editor.putInt("total", totalCompleted() + 1)
        editor.putString(KEY_DONE_DAYS, DayLog.withDate(prefs.getString(KEY_DONE_DAYS, ""), today()))

        var x = xp() + reward
        var l = level()
        var p = points()
        var leveled = false
        while (x >= xpNeeded(l)) {
            x -= xpNeeded(l)
            l++
            p += 3
            leveled = true
        }
        editor.putInt("xp", x).putInt("level", l).putInt("points", p).apply()
        return CompletionResult(
            completedNow = true,
            leveledUp = leveled,
            newLevel = l,
            rewardXp = reward
        )
    }

    // ---------- Progression extensions (additive; none of the original keys above are altered) ----------

    /** Dates (yyyy-MM-dd) on which all daily quests were completed, recorded since this feature shipped. */
    fun doneDays(): Set<String> = DayLog.parseDates(prefs.getString(KEY_DONE_DAYS, ""))

    /** True only if the stored "done" flag belongs to today (guards against reading yesterday's flag before checkNewDay()). */
    fun isDoneToday(): Boolean = isDone() && prefs.getString("date", "") == today()

    /** Has [eventId] ever been paid out (or silently registered)? */
    fun isClaimed(eventId: String): Boolean = synchronized(LOCK) {
        readClaims().any { it.second == eventId }
    }

    /**
     * Pays [amount] XP for [eventId] AT MOST ONCE, ever. This is the single door for all new XP sources.
     *
     * - The claim record, XP, level and skill points are written in ONE SharedPreferences edit, so a crash
     *   cannot leave "XP paid but not recorded" (re-payable) or "recorded but not paid".
     * - Level-up uses exactly the same rule as the daily quest reward (xpNeeded(level), +3 points per level).
     * - Not paid when the device date is earlier than the latest date a reward was paid on (clock rewind).
     * - eventId must be non-blank and contain neither '|' nor a newline.
     */
    fun grantExp(eventId: String, amount: Int): ExpGrant = synchronized(LOCK) {
        val lvl = level()
        if (amount <= 0 || eventId.isBlank() || eventId.contains('|') || eventId.contains('\n')) {
            return ExpGrant(GrantStatus.INVALID, eventId, 0, false, lvl)
        }
        val t = today()
        val maxDate = prefs.getString(KEY_EXP_MAXDATE, "") ?: ""
        if (maxDate.isNotEmpty() && t < maxDate) {
            return ExpGrant(GrantStatus.CLOCK_BACKWARDS, eventId, 0, false, lvl)
        }
        val claims = readClaims()
        if (claims.any { it.second == eventId }) {
            return ExpGrant(GrantStatus.ALREADY_CLAIMED, eventId, 0, false, lvl)
        }

        var x = xp() + amount
        var l = lvl
        var p = points()
        var leveled = false
        while (x >= xpNeeded(l)) {
            x -= xpNeeded(l)
            l++
            p += 3
            leveled = true
        }
        prefs.edit()
            .putInt("xp", x)
            .putInt("level", l)
            .putInt("points", p)
            .putString(KEY_EXP_CLAIMS, writeClaims(claims + (t to eventId), t))
            .putString(KEY_EXP_MAXDATE, if (t > maxDate) t else maxDate)
            .apply()
        ExpGrant(GrantStatus.GRANTED, eventId, amount, leveled, l)
    }

    /** Records [eventIds] as claimed WITHOUT paying XP (used to avoid a surprise windfall for pre-existing progress). */
    fun claimWithoutReward(eventIds: Collection<String>) = synchronized(LOCK) {
        val claims = readClaims()
        val known = claims.map { it.second }.toHashSet()
        val fresh = eventIds.filter { it.isNotBlank() && !it.contains('|') && !it.contains('\n') && it !in known }
        if (fresh.isEmpty()) return@synchronized
        val t = today()
        prefs.edit().putString(KEY_EXP_CLAIMS, writeClaims(claims + fresh.map { t to it }, t)).apply()
    }

    /** Claim records are stored as "yyyy-MM-dd|eventId" lines. Malformed lines are ignored, never fatal. */
    private fun readClaims(): List<Pair<String, String>> {
        val raw = prefs.getString(KEY_EXP_CLAIMS, "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val i = line.indexOf('|')
            if (i <= 0 || i == line.length - 1) null else line.substring(0, i) to line.substring(i + 1)
        }
    }

    private fun writeClaims(claims: List<Pair<String, String>>, today: String): String {
        val cutoff = DayLog.addDays(today, -ProgressionConfig.CLAIM_RETENTION_DAYS)
        return claims.filter { it.first >= cutoff }.joinToString("\n") { "${it.first}|${it.second}" }
    }

    fun addStat(key: String): Boolean {
        if (points() <= 0) return false
        prefs.edit()
            .putInt(key, statValue(key) + 1)
            .putInt("points", points() - 1)
            .apply()
        return true
    }

    companion object {
        /** New keys (additive): old app versions simply ignore them. */
        private const val KEY_DONE_DAYS = "done_days"
        private const val KEY_EXP_CLAIMS = "exp_claims"
        private const val KEY_EXP_MAXDATE = "exp_maxdate"

        /** One process-wide lock, because several GameRepository instances share the same SharedPreferences file. */
        private val LOCK = Any()

        fun formatNumber(v: Float): String =
            if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.1f", v)
    }
}
