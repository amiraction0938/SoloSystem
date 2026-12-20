package com.solosystem.app.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun newerPatchMinorMajor() {
        assertTrue(VersionComparator.isNewer("1.0.1", "1.0.0"))
        assertTrue(VersionComparator.isNewer("1.1.0", "1.0.9"))
        assertTrue(VersionComparator.isNewer("2.0.0", "1.99.99"))
    }

    @Test
    fun equalOrOlderIsNotNewer() {
        assertFalse(VersionComparator.isNewer("1.0.0", "1.0.0"))
        assertFalse(VersionComparator.isNewer("1.0.0", "1.0.1"))
        assertFalse(VersionComparator.isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun leadingVAndDifferentLengthsAreHandled() {
        assertTrue(VersionComparator.isNewer("v1.2", "1.1.9"))
        assertFalse(VersionComparator.isNewer("v1.2", "1.2.0"))
        assertTrue(VersionComparator.isNewer("v1.2.1", "1.2"))
    }

    @Test
    fun numericNotLexicographicComparison() {
        assertTrue(VersionComparator.isNewer("1.10.0", "1.9.0"))
        assertFalse(VersionComparator.isNewer("1.9.0", "1.10.0"))
    }

    @Test
    fun garbageNeverCrashes() {
        assertEquals(listOf(0), VersionComparator.parts("abc"))
        assertFalse(VersionComparator.isNewer("", ""))
    }
}
