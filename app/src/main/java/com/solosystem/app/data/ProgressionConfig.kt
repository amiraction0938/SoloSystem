package com.solosystem.app.data

import java.util.Calendar

enum class Difficulty { EASY, NORMAL, HARD }

/** What a weekly quest counts. Every metric is derived from stored history, never from a caller-supplied number. */
enum class WeeklyMetric {
    /** Days this week on which ALL daily quests were completed. */
    WORKOUT_DAYS,

    /** Days this week on which the water goal was reached. */
    WATER_GOAL_DAYS,

    /** Days this week with any verified activity (daily quests completed OR water goal reached). */
    ACTIVE_DAYS
}

data class WeeklyQuestDef(
    val id: String,
    val titleFa: String,
    val descriptionFa: String,
    val difficulty: Difficulty,
    val metric: WeeklyMetric,
    val target: Int,
    val baseXp: Int,
    val xpPerLevel: Int
) {
    /** Reward scales with the player's level, like GameRepository.dailyRewardXp(). */
    fun rewardXp(level: Int): Int = baseXp + xpPerLevel * level.coerceAtLeast(1)
}

/**
 * All balance knobs for the progression extensions live here so they can be tuned in one place.
 * Changing a value never touches stored data: it only changes future rewards/targets.
 */
object ProgressionConfig {

    /** Iran's week starts on Saturday. Use Calendar.MONDAY etc. to change. */
    const val FIRST_DAY_OF_WEEK = Calendar.SATURDAY

    // ---- Water ----
    const val WATER_GOAL_XP = 25
    const val WATER_MIN_ENTRY_ML = 50
    const val WATER_MAX_ENTRY_ML = 1000
    const val WATER_MAX_DAILY_ML = 8000

    /** Same 35 ml/kg rule UserProfile.waterLiters() already shows, kept inside a sane range. */
    const val WATER_ML_PER_KG = 35
    const val WATER_DEFAULT_TARGET_ML = 2000
    const val WATER_MIN_TARGET_ML = 1500
    const val WATER_MAX_TARGET_ML = 5000

    // ---- Streak milestones: streak length -> one-time XP per streak run ----
    val STREAK_MILESTONES: Map<Int, Int> = linkedMapOf(
        3 to 30,
        7 to 100,
        14 to 200,
        30 to 500,
        60 to 1000,
        100 to 2000
    )

    // ---- Weekly quests ----
    val WEEKLY_QUESTS: List<WeeklyQuestDef> = listOf(
        WeeklyQuestDef(
            id = "w_workouts",
            titleFa = "۴ تمرین در هفته",
            descriptionFa = "در ۴ روز این هفته همهٔ مأموریت‌های روزانه را کامل کن.",
            difficulty = Difficulty.NORMAL,
            metric = WeeklyMetric.WORKOUT_DAYS,
            target = 4,
            baseXp = 100,
            xpPerLevel = 10
        ),
        WeeklyQuestDef(
            id = "w_hydration",
            titleFa = "۵ روز آب کافی",
            descriptionFa = "در ۵ روز این هفته به هدف آب روزانه برس.",
            difficulty = Difficulty.EASY,
            metric = WeeklyMetric.WATER_GOAL_DAYS,
            target = 5,
            baseXp = 60,
            xpPerLevel = 5
        ),
        WeeklyQuestDef(
            id = "w_consistency",
            titleFa = "۶ روز پیوستگی",
            descriptionFa = "در ۶ روز این هفته فعال باش (مأموریت روزانه یا هدف آب).",
            difficulty = Difficulty.HARD,
            metric = WeeklyMetric.ACTIVE_DAYS,
            target = 6,
            baseXp = 120,
            xpPerLevel = 10
        )
    )

    // ---- Anti-abuse bookkeeping ----
    /** Reward claims older than this are forgotten (keeps storage small). Far longer than any claim window. */
    const val CLAIM_RETENTION_DAYS = 200
}
