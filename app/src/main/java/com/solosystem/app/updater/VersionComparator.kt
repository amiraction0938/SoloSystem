package com.solosystem.app.updater

/** Pure (Android-free) version helpers so they can be unit tested on the JVM. */
object VersionComparator {

    fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").split(".", "-").map {
            it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0
        }

    /** True when [remote] is strictly newer than [local] (e.g. "v1.2.0" vs "1.1.9"). */
    fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
