package com.solosystem.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterTrackerTest {

    private val clock = TestClock(2026, 12, 20)
    private val prefs = FakePrefs()
    private fun tracker() = WaterTracker(prefs, clock.now)

    @Test
    fun addsAndReportsGoal() {
        val w = tracker()
        assertEquals(0, w.today(2000).ml)
        assertTrue(w.add(500, 2000).added)
        assertEquals(500, w.today(2000).ml)
        assertFalse(w.today(2000).goalMet)
        repeat(3) { w.add(500, 2000) }
        assertTrue(w.today(2000).goalMet)
        assertEquals(1f, w.today(2000).fraction, 0f)
    }

    @Test
    fun rejectsOutOfRangeEntries() {
        val w = tracker()
        assertEquals(WaterStatus.INVALID_AMOUNT, w.add(0, 2000).status)
        assertEquals(WaterStatus.INVALID_AMOUNT, w.add(-250, 2000).status)
        assertEquals(WaterStatus.INVALID_AMOUNT, w.add(49, 2000).status)
        assertEquals(WaterStatus.INVALID_AMOUNT, w.add(1001, 2000).status)
        assertEquals(WaterStatus.INVALID_AMOUNT, w.add(Int.MAX_VALUE, 2000).status)
        assertEquals(0, w.today(2000).ml)
    }

    @Test
    fun dailyMaximumCannotBeExceeded() {
        val w = tracker()
        repeat(8) { assertTrue(w.add(1000, 2000).added) }
        assertEquals(WaterStatus.DAILY_MAX_REACHED, w.add(50, 2000).status)
        assertEquals(8000, w.today(2000).ml)
    }

    @Test
    fun undoOnlyRevertsLastAddOfToday() {
        val w = tracker()
        assertFalse(w.undoLast())
        w.add(250, 2000); w.add(500, 2000)
        assertTrue(w.undoLast())
        assertEquals(250, w.today(2000).ml)
        assertFalse(w.undoLast()) // only one level of undo
        w.add(300, 2000)
        clock.nextDay()
        assertFalse(w.undoLast()) // yesterday's drink can't be edited
        assertEquals(0, w.today(2000).ml)
    }

    @Test
    fun daysAreSeparateAndPersist() {
        tracker().add(1000, 2000)
        clock.nextDay()
        tracker().add(600, 2000)
        assertEquals(600, tracker().today(2000).ml)
        val met = tracker().goalMetDates(listOf("2026-12-20", "2026-12-21"))
        assertTrue(met.isEmpty())
    }

    @Test
    fun targetIsSanitised() {
        val w = tracker()
        assertEquals(2000, w.add(250, 0).day.targetMl)
        assertEquals(1500, w.add(250, 100).day.targetMl)
        assertEquals(5000, w.add(250, 99999).day.targetMl)
    }

    @Test
    fun targetForWeightMatchesProfileRuleAndIsClamped() {
        assertEquals(2000, WaterTracker.targetMlForWeight(0f))
        assertEquals(2450, WaterTracker.targetMlForWeight(70f)) // 70 * 35
        assertEquals(1500, WaterTracker.targetMlForWeight(30f))
        assertEquals(5000, WaterTracker.targetMlForWeight(300f))
    }

    @Test
    fun corruptStorageIsIgnoredNotFatal() {
        prefs.seed("days" to "junk;2026-12-19:abc:2000;2026-12-18:500:2000;;:::;2026-12-17:-5:2000", "last" to "zz")
        val w = tracker()
        assertEquals(0, w.today(2000).ml)
        assertFalse(w.undoLast()) // garbage "last" marker: refused, no crash
        assertTrue(w.add(250, 2000).added)
        assertTrue(w.undoLast())
        // the one valid old entry survived; the bad ones were skipped
        assertTrue(w.goalMetDates(listOf("2026-12-18")).isEmpty())
        assertEquals(500, WaterTracker(prefs, clock.now).let { t -> clock.set(2026, 12, 18); t.today(2000).ml })
    }
}
