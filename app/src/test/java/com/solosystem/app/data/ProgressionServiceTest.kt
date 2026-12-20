package com.solosystem.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressionServiceTest {

    private val clock = TestClock(2026, 12, 20) // a Sunday; the week (Sat start) is 2026-12-19 .. 2026-12-25
    private val solo = FakePrefs()
    private val waterPrefs = FakePrefs()
    private fun repo() = GameRepository(solo, clock.now)
    private fun service() = ProgressionService(repo(), WaterTracker(waterPrefs, clock.now))

    private fun completeDailyQuests() {
        val r = repo()
        r.checkNewDay()
        for (q in r.quests()) r.addProgress(q, q.target)
    }

    private fun reachWaterGoal(s: ProgressionService, target: Int = 2000): WaterLogResult {
        var last: WaterLogResult? = null
        repeat(target / 500) { last = s.addWater(500, target) }
        return last!!
    }

    // ---------------- water rewards ----------------

    @Test
    fun waterGoalRewardPaidExactlyOnceNoMatterWhatTheUserDoes() {
        val s = service()
        s.addWater(500, 2000); s.addWater(500, 2000); s.addWater(500, 2000)
        assertEquals(0, repo().xp())
        val reached = s.addWater(500, 2000)
        assertTrue(reached.reward!!.granted)
        assertEquals(ProgressionConfig.WATER_GOAL_XP, repo().xp())

        // undo right at the boundary drops today below the goal; re-reaching it must NOT pay a second time
        assertTrue(s.undoLastWater())
        assertFalse(s.waterToday(2000).goalMet)
        assertNull(s.addWater(500, 2000).reward)
        assertTrue(s.waterToday(2000).goalMet)
        assertEquals(ProgressionConfig.WATER_GOAL_XP, repo().xp())

        // keep drinking and double taps: still no more XP
        repeat(5) { assertNull(s.addWater(250, 2000).reward) }
        assertEquals(ProgressionConfig.WATER_GOAL_XP, repo().xp())

        // brand new service instance (screen rotation / restart)
        assertEquals(ProgressionConfig.WATER_GOAL_XP, service().let { it.reconcile(2000); repo().xp() })
    }

    @Test
    fun waterRewardIsPerDay() {
        val s = service()
        reachWaterGoal(s)
        clock.nextDay()
        repo().checkNewDay()
        reachWaterGoal(service())
        assertEquals(2 * ProgressionConfig.WATER_GOAL_XP, repo().xp())
    }

    @Test
    fun invalidWaterEntryNeverPaysAnything() {
        val s = service()
        assertNull(s.addWater(100000, 2000).reward)
        assertNull(s.addWater(-1, 2000).reward)
        assertEquals(0, repo().xp())
    }

    // ---------------- weekly quests ----------------

    @Test
    fun weeklyProgressComesFromHistoryAndCannotBeClaimedEarly() {
        val s = service()
        val before = s.weeklyQuests()
        assertEquals(3, before.size)
        assertTrue(before.all { it.progress == 0 && !it.completed && !it.claimable })
        val early = s.claimWeeklyQuest("w_workouts")
        assertEquals(ClaimStatus.NOT_COMPLETED, early.status)
        assertEquals(0, repo().xp())
        assertEquals(ClaimStatus.NOT_FOUND, s.claimWeeklyQuest("nope").status)
        assertEquals(ClaimStatus.NOT_FOUND, s.claimWeeklyQuest("").status)
    }

    @Test
    fun workoutQuestCompletesAfterFourDifferentDaysAndPaysOnce() {
        val days = listOf(Triple(2026, 12, 19), Triple(2026, 12, 20), Triple(2026, 12, 21), Triple(2026, 12, 22))
        for ((y, m, d) in days) {
            clock.set(y, m, d)
            completeDailyQuests()
        }
        val s = service()
        val q = s.weeklyQuests().first { it.def.id == "w_workouts" }
        assertEquals(4, q.progress)
        assertTrue(q.claimable)

        val xpBefore = repo().xp()
        val lvlBefore = repo().level()
        val claim = s.claimWeeklyQuest("w_workouts")
        assertTrue(claim.granted)
        assertEquals(q.rewardXp, claim.grant!!.amount)
        assertTrue(repo().xp() != xpBefore || repo().level() != lvlBefore)
        val afterFirst = Pair(repo().level(), repo().xp())

        repeat(5) { assertEquals(ClaimStatus.ALREADY_CLAIMED, s.claimWeeklyQuest("w_workouts").status) }
        assertEquals(afterFirst, Pair(repo().level(), repo().xp()))
        assertTrue(s.weeklyQuests().first { it.def.id == "w_workouts" }.claimed)
    }

    @Test
    fun repeatingTheSameDayDoesNotAdvanceWeeklyProgress() {
        completeDailyQuests()
        completeDailyQuests() // already done today; original guard blocks it
        val q = service().weeklyQuests().first { it.def.id == "w_workouts" }
        assertEquals(1, q.progress)
    }

    @Test
    fun hydrationAndConsistencyUseWaterAndWorkoutDays() {
        // 3 workout days + 3 different water days + 1 overlap  => active days = 5
        for (d in listOf(19, 20, 21)) { clock.set(2026, 12, d); completeDailyQuests() }
        for (d in listOf(21, 22, 23)) { clock.set(2026, 12, d); repo().checkNewDay(); reachWaterGoal(service()) }
        clock.set(2026, 12, 23)
        val list = service().weeklyQuests().associateBy { it.def.id }
        assertEquals(3, list["w_workouts"]!!.progress)
        assertEquals(3, list["w_hydration"]!!.progress)
        assertEquals(5, list["w_consistency"]!!.progress)
        assertFalse(list["w_consistency"]!!.completed)
    }

    @Test
    fun newWeekStartsFreshAndCanBeClaimedAgain() {
        for (d in listOf(19, 20, 21, 22)) { clock.set(2026, 12, d); completeDailyQuests() }
        assertTrue(service().claimWeeklyQuest("w_workouts").granted)
        clock.set(2026, 12, 26) // next week (Saturday)
        repo().checkNewDay()
        val q = service().weeklyQuests().first { it.def.id == "w_workouts" }
        assertEquals(0, q.progress)
        assertFalse(q.claimed)
        for (d in listOf(26, 27, 28, 29)) { clock.set(2026, 12, d); completeDailyQuests() }
        assertTrue(service().claimWeeklyQuest("w_workouts").granted)
    }

    @Test
    fun todaysCompletionCountsEvenWithoutAHistoryRecordFromBeforeTheUpdate() {
        // a player who finished today's quests on the OLD app version: done=true, but no done_days record
        solo.seed("done" to true, "date" to "2026-12-20", "level" to 3)
        val q = service().weeklyQuests().first { it.def.id == "w_workouts" }
        assertEquals(1, q.progress)
    }

    @Test
    fun staleDoneFlagFromYesterdayIsNotCountedAsToday() {
        solo.seed("done" to true, "date" to "2026-12-19")
        val q = service().weeklyQuests().first { it.def.id == "w_workouts" }
        assertEquals(0, q.progress)
    }

    // ---------------- streak milestones ----------------

    @Test
    fun existingStreakIsNotPaidRetroactivelyButNextMilestoneIs() {
        // player updating from the old app with a 20-day streak
        solo.seed("streak" to 20, "total" to 25, "level" to 5)
        val s = service()
        assertTrue(s.evaluateStreakMilestones().isEmpty())
        assertEquals(0, repo().xp())
        repeat(3) { assertTrue(s.evaluateStreakMilestones().isEmpty()) }

        // streak grows to 30 after the update => the 30-day milestone is paid exactly once
        solo.seed("streak" to 30, "total" to 35)
        val paid = s.evaluateStreakMilestones()
        assertEquals(1, paid.size)
        assertEquals(500, paid[0].amount)
        assertTrue(s.evaluateStreakMilestones().isEmpty())
    }

    @Test
    fun milestonesPayOncePerRunAndAgainAfterAStreakBreak() {
        val s = service()
        assertTrue(s.evaluateStreakMilestones().isEmpty()) // brand-new player: baseline recorded with nothing pre-existing
        solo.seed("streak" to 3, "total" to 3)
        val first = s.evaluateStreakMilestones()
        assertEquals(30, first.single().amount)
        assertTrue(s.evaluateStreakMilestones().isEmpty())

        solo.seed("streak" to 7, "total" to 7)
        assertEquals(listOf(100), s.evaluateStreakMilestones().map { it.amount })

        // streak broken (penalty), new run reaches 3 again => legitimately pays again
        solo.seed("streak" to 0)
        assertTrue(s.evaluateStreakMilestones().isEmpty())
        solo.seed("streak" to 3, "total" to 10)
        assertEquals(listOf(30), s.evaluateStreakMilestones().map { it.amount })
        assertTrue(s.evaluateStreakMilestones().isEmpty())
    }

    @Test
    fun reopeningOnLaterDaysOfTheSameRunNeverRePays() {
        val s = service()
        assertTrue(s.evaluateStreakMilestones().isEmpty()) // baseline for a brand-new player
        solo.seed("streak" to 3, "total" to 3)
        assertEquals(1, s.evaluateStreakMilestones().size)
        val xp = repo().xp()
        for (i in 1..4) { clock.nextDay(); assertTrue(s.evaluateStreakMilestones().isEmpty()) }
        assertEquals(xp, repo().xp())
    }

    @Test
    fun milestoneEarnedAfterUpdateIsPaidEvenIfFirstEvaluationRunsLate() {
        // update installed; player had no streak, completes 3 days, and only then is the first evaluate called
        for (d in listOf(19, 20, 21)) { clock.set(2026, 12, d); completeDailyQuests() }
        assertEquals(3, repo().streak())
        val paid = service().evaluateStreakMilestones()
        assertEquals(listOf(30), paid.map { it.amount })
    }

    // ---------------- reconcile ----------------

    @Test
    fun reconcileIsIdempotentAndRecoversAWaterRewardInterruptedByACrash() {
        // goal reached and stored, but the process died before XP was paid
        WaterTracker(waterPrefs, clock.now).apply { repeat(4) { add(500, 2000) } }
        val s = service()
        assertEquals(1, s.reconcile(2000).size)
        assertEquals(ProgressionConfig.WATER_GOAL_XP, repo().xp())
        repeat(3) { assertTrue(s.reconcile(2000).isEmpty()) }
        assertEquals(ProgressionConfig.WATER_GOAL_XP, repo().xp())
    }
}
