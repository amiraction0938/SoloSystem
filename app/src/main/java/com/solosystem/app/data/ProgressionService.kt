package com.solosystem.app.data

import android.content.Context

data class WeeklyQuestStatus(
    val def: WeeklyQuestDef,
    val weekStart: String,
    val progress: Int,
    val completed: Boolean,
    val claimed: Boolean,
    val rewardXp: Int
) {
    val target: Int get() = def.target
    val fraction: Float get() = if (def.target <= 0) 0f else (progress.toFloat() / def.target).coerceIn(0f, 1f)
    val claimable: Boolean get() = completed && !claimed
}

enum class ClaimStatus { GRANTED, NOT_FOUND, NOT_COMPLETED, ALREADY_CLAIMED, CLOCK_BACKWARDS }

data class ClaimResult(val status: ClaimStatus, val grant: ExpGrant?) {
    val granted: Boolean get() = status == ClaimStatus.GRANTED
}

data class WaterLogResult(val water: WaterAddResult, val reward: ExpGrant?)

/**
 * The only place that decides WHEN new XP is paid. Every payout goes through GameRepository.grantExp with a
 * deterministic event id, so repeating any action (tapping twice, reopening the app, rotating the screen,
 * undoing and re-adding water, re-claiming a quest) can never pay twice:
 *
 *   water goal ........ "water:<date>"                  once per calendar day
 *   weekly quest ...... "wq:<weekStart>:<questId>"      once per quest per week
 *   streak milestone .. "streak:<n>:run<runId>"         once per milestone per streak run
 *
 * Progress is always derived from stored history (done days, water log); callers can't pass in a progress number.
 */
class ProgressionService(
    private val repo: GameRepository,
    private val water: WaterTracker
) {
    constructor(context: Context) : this(GameRepository(context), WaterTracker(context))

    // ---------------- Water ----------------

    fun waterToday(targetMl: Int): WaterDay = water.today(targetMl)

    /** Logs a drink and, the first time today's goal is reached, pays [ProgressionConfig.WATER_GOAL_XP] once. */
    fun addWater(ml: Int, targetMl: Int): WaterLogResult {
        val result = water.add(ml, targetMl)
        return WaterLogResult(result, rewardWaterGoalIfMet(result.day))
    }

    /** Fixes a mis-tap. Never refunds or re-pays XP. */
    fun undoLastWater(): Boolean = water.undoLast()

    private fun rewardWaterGoalIfMet(day: WaterDay): ExpGrant? {
        if (!day.goalMet) return null
        val g = repo.grantExp("water:${day.date}", ProgressionConfig.WATER_GOAL_XP)
        return if (g.status == GrantStatus.ALREADY_CLAIMED) null else g
    }

    // ---------------- Weekly quests ----------------

    fun weeklyQuests(): List<WeeklyQuestStatus> {
        val today = repo.today()
        val dates = DayLog.weekDates(today, ProgressionConfig.FIRST_DAY_OF_WEEK)
        val weekStart = dates.first()
        val workoutDays = (repo.doneDays() + if (repo.isDoneToday()) setOf(today) else emptySet()).filter { it in dates }.toSet()
        val waterDays = water.goalMetDates(dates)
        val level = repo.level()

        return ProgressionConfig.WEEKLY_QUESTS.map { def ->
            val raw = when (def.metric) {
                WeeklyMetric.WORKOUT_DAYS -> workoutDays.size
                WeeklyMetric.WATER_GOAL_DAYS -> waterDays.size
                WeeklyMetric.ACTIVE_DAYS -> (workoutDays + waterDays).size
            }
            WeeklyQuestStatus(
                def = def,
                weekStart = weekStart,
                progress = minOf(raw, def.target),
                completed = raw >= def.target,
                claimed = repo.isClaimed(weeklyEventId(weekStart, def.id)),
                rewardXp = def.rewardXp(level)
            )
        }
    }

    /**
     * Claim button. Re-checks completion from stored history at the moment of the claim, then pays once per
     * quest per week. Returns NOT_COMPLETED / ALREADY_CLAIMED without changing anything otherwise.
     */
    fun claimWeeklyQuest(questId: String): ClaimResult {
        val status = weeklyQuests().firstOrNull { it.def.id == questId }
            ?: return ClaimResult(ClaimStatus.NOT_FOUND, null)
        if (!status.completed) return ClaimResult(ClaimStatus.NOT_COMPLETED, null)
        val grant = repo.grantExp(weeklyEventId(status.weekStart, questId), status.rewardXp)
        val mapped = when (grant.status) {
            GrantStatus.GRANTED -> ClaimStatus.GRANTED
            GrantStatus.ALREADY_CLAIMED -> ClaimStatus.ALREADY_CLAIMED
            GrantStatus.CLOCK_BACKWARDS -> ClaimStatus.CLOCK_BACKWARDS
            GrantStatus.INVALID -> ClaimStatus.NOT_FOUND
        }
        return ClaimResult(mapped, grant)
    }

    private fun weeklyEventId(weekStart: String, questId: String) = "wq:$weekStart:$questId"

    // ---------------- Streak milestones ----------------

    /**
     * Pays any streak milestone reached in the CURRENT streak run that hasn't been paid. Safe to call as often
     * as you like (app start, after each daily completion).
     *
     * A "run" is identified by (totalCompleted - streak), which stays constant while a streak continues and
     * changes when a missed day resets it, so reopening the app on later days of the same run never re-pays.
     *
     * First call ever: milestones that belonged to the streak BEFORE this feature existed are recorded as
     * claimed without XP, so updating the app doesn't hand out a surprise lump sum. "Before" is measured from
     * the done-days history (streak days not covered by recorded days), not from when this method first runs,
     * so a milestone genuinely earned after the update is still paid even if this runs late.
     */
    fun evaluateStreakMilestones(): List<ExpGrant> {
        val streak = repo.streak()
        val run = (repo.totalCompleted() - streak).coerceAtLeast(0)

        if (!repo.isClaimed(STREAK_BASELINE_ID)) {
            val preExisting = if (streak > 0) (streak - recordedStreakDays(streak)).coerceAtLeast(0) else 0
            repo.claimWithoutReward(
                ProgressionConfig.STREAK_MILESTONES.keys.filter { it <= preExisting }.map { streakEventId(it, run) } +
                    STREAK_BASELINE_ID
            )
        }
        if (streak <= 0) return emptyList()

        val paid = ArrayList<ExpGrant>()
        for ((milestone, xp) in ProgressionConfig.STREAK_MILESTONES) {
            if (streak < milestone) continue
            val g = repo.grantExp(streakEventId(milestone, run), xp)
            if (g.granted) paid.add(g)
        }
        return paid
    }

    /** How many of the current streak's days are covered by recorded done days (consecutive, newest first). */
    private fun recordedStreakDays(streak: Int): Int {
        val days = repo.doneDays().toSortedSet().toList().asReversed()
        if (days.isEmpty()) return 0
        var count = 1
        for (i in 1 until days.size) {
            if (DayLog.addDays(days[i], 1) != days[i - 1]) break
            count++
        }
        return minOf(count, streak)
    }

    private fun streakEventId(milestone: Int, run: Int) = "streak:$milestone:run$run"

    /** Idempotent catch-up for app start: retries a water reward interrupted by a crash, and streak milestones. */
    fun reconcile(waterTargetMl: Int): List<ExpGrant> {
        val out = ArrayList<ExpGrant>()
        rewardWaterGoalIfMet(water.today(waterTargetMl))?.takeIf { it.granted }?.let { out.add(it) }
        out.addAll(evaluateStreakMilestones())
        return out
    }

    private companion object {
        const val STREAK_BASELINE_ID = "sys:streak_baseline_v1"
    }
}
