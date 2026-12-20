package com.solosystem.app.data

import android.content.SharedPreferences
import java.util.Calendar

/** Minimal in-memory SharedPreferences for JVM unit tests (apply/commit are applied immediately and atomically). */
class FakePrefs : SharedPreferences {
    private val map = HashMap<String, Any?>()

    @Synchronized override fun getAll(): MutableMap<String, *> = HashMap(map)
    @Synchronized override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    @Synchronized override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    @Synchronized override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    @Synchronized override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    @Synchronized override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    @Synchronized override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    @Synchronized override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>()
        private val removed = HashSet<String>()
        private var clear = false
        override fun putString(k: String?, v: String?) = apply { pending[k!!] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { pending[k!!] = v?.toSet() }
        override fun putInt(k: String?, v: Int) = apply { pending[k!!] = v }
        override fun putLong(k: String?, v: Long) = apply { pending[k!!] = v }
        override fun putFloat(k: String?, v: Float) = apply { pending[k!!] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { pending[k!!] = v }
        override fun remove(k: String?) = apply { removed.add(k!!); pending.remove(k) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { flush(); return true }
        override fun apply() { flush() }
        private fun flush() = synchronized(this@FakePrefs) {
            if (clear) map.clear()
            removed.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }

    /** Test helper: seed raw values like an older app version would have stored them. */
    @Synchronized fun seed(vararg pairs: Pair<String, Any>) { pairs.forEach { map[it.first] = it.second } }
    @Synchronized fun raw(key: String): Any? = map[key]
}

/** Controllable clock for tests. Each date is set at 12:00 local time. */
class TestClock(year: Int, month: Int, day: Int) {
    var ms: Long = at(year, month, day)
    val now: () -> Long = { ms }
    fun set(year: Int, month: Int, day: Int) { ms = at(year, month, day) }
    fun nextDay() { ms += 24L * 60 * 60 * 1000 }
    private fun at(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0, 0) }.timeInMillis
}
