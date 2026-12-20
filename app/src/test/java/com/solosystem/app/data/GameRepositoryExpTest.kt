package com.solosystem.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class GameRepositoryExpTest {

    private fun repo(prefs: FakePrefs = FakePrefs(), clock: TestClock = TestClock(2026, 12, 20)) =
        GameRepository(prefs, clock.now)

    @Test
    fun paysOnlyOncePerEventId() {
        val r = repo()
        val first = r.grantExp("water:2026-12-20", 25)
        assertTrue(first.granted)
        assertEquals(25, r.xp())
        repeat(5) {
            val again = r.grantExp("water:2026-12-20", 25)
            assertEquals(GrantStatus.ALREADY_CLAIMED, again.status)
        }
        assertEquals(25, r.xp())
    }

    @Test
    fun claimSurvivesNewRepositoryInstanceAndRestart() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 12, 20)
        assertTrue(GameRepository(prefs, clock.now).grantExp("e1", 10).granted)
        // "process restart": brand-new instance over the same stored data
        assertEquals(GrantStatus.ALREADY_CLAIMED, GameRepository(prefs, clock.now).grantExp("e1", 10).status)
        assertEquals(10, GameRepository(prefs, clock.now).xp())
    }

    @Test
    fun levelUpUsesSameRuleAsDailyReward() {
        val r = repo()
        // level 1 needs 100 xp; 250 xp = L1(100) + L2(200 needed, only 150 left) -> level 2, 150 xp, +3 points
        val g = r.grantExp("big", 250)
        assertTrue(g.leveledUp)
        assertEquals(2, g.newLevel)
        assertEquals(2, r.level())
        assertEquals(150, r.xp())
        assertEquals(3, r.points())
    }

    @Test
    fun multiLevelJump() {
        val r = repo()
        val g = r.grantExp("huge", 100 + 200 + 300 + 50) // levels 1,2,3 consumed -> level 4 with 50 xp
        assertEquals(4, g.newLevel)
        assertEquals(50, r.xp())
        assertEquals(9, r.points())
    }

    @Test
    fun rejectsInvalidInput() {
        val r = repo()
        assertEquals(GrantStatus.INVALID, r.grantExp("", 10).status)
        assertEquals(GrantStatus.INVALID, r.grantExp("   ", 10).status)
        assertEquals(GrantStatus.INVALID, r.grantExp("a|b", 10).status)
        assertEquals(GrantStatus.INVALID, r.grantExp("a\nb", 10).status)
        assertEquals(GrantStatus.INVALID, r.grantExp("ok", 0).status)
        assertEquals(GrantStatus.INVALID, r.grantExp("ok", -50).status)
        assertEquals(0, r.xp())
        assertFalse(r.isClaimed("ok"))
    }

    @Test
    fun clockRewindIsRefusedButSameDayAndForwardWork() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 12, 20)
        val r = GameRepository(prefs, clock.now)
        assertTrue(r.grantExp("a", 10).granted)
        assertTrue(r.grantExp("b", 10).granted)           // same day
        clock.set(2026, 12, 25)
        assertTrue(r.grantExp("c", 10).granted)           // forward
        clock.set(2026, 12, 10)                            // user rewinds the phone clock
        assertEquals(GrantStatus.CLOCK_BACKWARDS, r.grantExp("water:2026-12-10", 25).status)
        assertEquals(30, r.xp())
        clock.set(2026, 12, 25)                            // back to the latest day: works again
        assertTrue(r.grantExp("d", 10).granted)
    }

    @Test
    fun concurrentClaimsOfSameEventPayExactlyOnce() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 12, 20)
        val granted = AtomicInteger(0)
        val start = CountDownLatch(1)
        val threads = (1..12).map {
            Thread {
                start.await()
                // separate instances, like several Activities/screens sharing one file
                if (GameRepository(prefs, clock.now).grantExp("race", 40).granted) granted.incrementAndGet()
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, granted.get())
        assertEquals(40, GameRepository(prefs, clock.now).xp())
    }

    @Test
    fun corruptClaimDataDoesNotCrashAndStillDedupes() {
        val prefs = FakePrefs()
        prefs.seed("exp_claims" to "garbage\n|nodate\n2026-12-01|\n2026-12-19|good")
        val r = GameRepository(prefs, TestClock(2026, 12, 20).now)
        assertTrue(r.isClaimed("good"))
        assertEquals(GrantStatus.ALREADY_CLAIMED, r.grantExp("good", 10).status)
        assertTrue(r.grantExp("new", 10).granted)
    }

    @Test
    fun oldClaimsArePrunedAfterRetentionWindow() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 1, 1)
        val r = GameRepository(prefs, clock.now)
        assertTrue(r.grantExp("old", 10).granted)
        clock.set(2026, 12, 20) // > 200 days later
        assertTrue(r.grantExp("fresh", 10).granted)
        assertFalse(r.isClaimed("old"))
        assertTrue(r.isClaimed("fresh"))
    }

    // ---------------- backward compatibility of the original behaviour ----------------

    @Test
    fun legacyDataIsReadUnchangedAndOriginalKeysAreNotRenamed() {
        val prefs = FakePrefs()
        prefs.seed(
            "level" to 7, "xp" to 123, "points" to 4, "streak" to 9, "total" to 15,
            "done" to false, "date" to "2026-12-20", "p_pushup" to 20f, "str" to 14
        )
        val r = GameRepository(prefs, TestClock(2026, 12, 20).now)
        assertEquals(7, r.level())
        assertEquals(123, r.xp())
        assertEquals(4, r.points())
        assertEquals(9, r.streak())
        assertEquals(15, r.totalCompleted())
        assertEquals(20f, r.questProgress("pushup"), 0f)
        assertEquals(14, r.statValue("str"))
        assertEquals("D", r.rank())
        assertEquals(700, r.xpNeeded())
        assertEquals(120, r.dailyRewardXp())
    }

    @Test
    fun dailyQuestFlowStillRewardsOnceAndNowRecordsTheDay() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 12, 20)
        val r = GameRepository(prefs, clock.now)
        r.checkNewDay()
        val quests = r.quests()
        var result: CompletionResult? = null
        for (q in quests) result = r.addProgress(q, q.target)
        assertTrue(result != null && result.completedNow)
        assertEquals(60, result!!.rewardXp) // 50 + level1*10, unchanged formula
        assertEquals(60, r.xp())
        assertEquals(1, r.streak())
        assertEquals(1, r.totalCompleted())
        assertTrue(r.isDone())
        assertEquals(setOf("2026-12-20"), r.doneDays())
        // original guard: no further progress / double reward after completion
        assertEquals(null, r.addProgress(quests[0], 5f))
        assertEquals(60, r.xp())
    }

    @Test
    fun penaltyAndStreakResetStillWork() {
        val prefs = FakePrefs()
        val clock = TestClock(2026, 12, 20)
        val r = GameRepository(prefs, clock.now)
        r.checkNewDay()
        prefs.seed("xp" to 80, "streak" to 5)
        clock.set(2026, 12, 21) // yesterday's quests were NOT completed
        r.checkNewDay()
        assertTrue(r.hasPenalty())
        assertEquals(50, r.xp())
        assertEquals(0, r.streak())
    }
}
