package io.github.nevesz.onehz.core

import android.content.Context
import androidx.core.content.edit
import io.github.nevesz.onehz.core.prefs.PreferencesStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Local, event-driven foreground time attribution. No Usage Access permission is used. */
data class AppUsageBucket(val packageName: String, val durationMs: Long)

class AppUsageAccumulator {
    private val days = sortedMapOf<String, MutableMap<String, Long>>()
    private var lastPackage: String? = null
    private var lastAt = 0L

    fun note(now: Long, packageName: String?) {
        if (lastPackage != null && lastAt > 0 && now > lastAt) {
            addSpan(lastAt, now, lastPackage!!)
        }
        lastAt = now
        lastPackage = packageName
    }

    fun flushTo(now: Long) {
        val current = lastPackage ?: return
        if (lastAt > 0 && now > lastAt) addSpan(lastAt, now, current)
        lastAt = now
    }

    fun summary(now: Long, daysBack: Int): List<AppUsageBucket> {
        flushTo(now)
        val start = startOfDay(now - (daysBack - 1).coerceAtLeast(0) * DAY_MS)
        val totals = mutableMapOf<String, Long>()
        days.forEach { (key, buckets) ->
            val dayStart = parseDay(key) ?: return@forEach
            if (dayStart + DAY_MS <= start) return@forEach
            buckets.forEach { (pkg, duration) ->
                totals[pkg] = (totals[pkg] ?: 0L) + duration
            }
        }
        return totals.map { AppUsageBucket(it.key, it.value) }
            .sortedByDescending { it.durationMs }
    }

    fun prune(now: Long, keepDays: Int = 30) {
        val cutoff = startOfDay(now - keepDays * DAY_MS)
        days.keys.removeAll { (parseDay(it) ?: 0L) < cutoff }
    }

    fun encode(): String = JSONObject().apply {
        days.forEach { (key, buckets) ->
            put(key, JSONObject().apply {
                buckets.forEach { (pkg, duration) -> put(pkg, duration) }
            })
        }
    }.toString()

    fun decode(raw: String?) {
        days.clear()
        if (raw.isNullOrBlank()) return
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        root.keys().forEach { key ->
            val value = root.optJSONObject(key) ?: return@forEach
            val buckets = mutableMapOf<String, Long>()
            value.keys().forEach { pkg -> buckets[pkg] = value.optLong(pkg) }
            days[key] = buckets
        }
    }

    private fun addSpan(start: Long, end: Long, packageName: String) {
        var cursor = start
        while (cursor < end) {
            val chunkEnd = minOf(end, startOfDay(cursor) + DAY_MS)
            val bucket = days.getOrPut(dayKey(cursor)) { mutableMapOf() }
            bucket[packageName] = (bucket[packageName] ?: 0L) + (chunkEnd - cursor)
            cursor = chunkEnd
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        private val DAY_FORMAT = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        fun startOfDay(at: Long): Long = Calendar.getInstance().apply {
            timeInMillis = at
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        private fun dayKey(at: Long): String = DAY_FORMAT.format(Date(at))
        private fun parseDay(key: String): Long? =
            runCatching { DAY_FORMAT.parse(key)?.time }.getOrNull()
    }
}

object AppUsage {
    private const val KEY = "app_usage_days"
    private const val SAVE_INTERVAL_MS = 30_000L

    private var loaded = false
    private var lastSavedAt = 0L
    private var accumulator = AppUsageAccumulator()

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        accumulator.decode(PreferencesStore.get(context).getString(KEY, null))
    }

    fun noteForeground(context: Context, packageName: String) {
        load(context)
        accumulator.note(System.currentTimeMillis(), packageName)
        val now = System.currentTimeMillis()
        if (now - lastSavedAt >= SAVE_INTERVAL_MS) save(context, now)
    }

    fun flush(context: Context) {
        load(context)
        accumulator.flushTo(System.currentTimeMillis())
        save(context, System.currentTimeMillis())
    }

    fun summary(context: Context, days: Int): List<AppUsageBucket> {
        load(context)
        val now = System.currentTimeMillis()
        accumulator.prune(now)
        return accumulator.summary(now, days)
    }

    private fun save(context: Context, now: Long) {
        accumulator.prune(now)
        PreferencesStore.get(context).edit { putString(KEY, accumulator.encode()) }
        lastSavedAt = now
    }
}
