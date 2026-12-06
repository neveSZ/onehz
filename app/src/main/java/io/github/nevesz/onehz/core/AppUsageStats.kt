package io.github.nevesz.onehz.core

import android.content.Context
import androidx.core.content.edit
import io.github.nevesz.onehz.core.prefs.PreferencesStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject

/** Local, event-driven foreground time attribution. No Usage Access permission is used. */
data class AppUsageBucket(val packageName: String, val durationMs: Long)

class AppUsageAccumulator {
    private val days = sortedMapOf<String, MutableMap<String, Long>>()
    private var lastPackage: String? = null
    private var lastAt = 0L
    private var cachedDayStart = Long.MIN_VALUE
    private var cachedDayEnd = Long.MIN_VALUE
    private var cachedDayKey = ""

    fun note(now: Long, packageName: String?) {
        if (lastPackage == packageName && lastAt > 0 && now >= lastAt) return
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
            ensureDayCache(cursor)
            val chunkEnd = minOf(end, cachedDayEnd)
            val bucket = days.getOrPut(cachedDayKey) { mutableMapOf() }
            bucket[packageName] = (bucket[packageName] ?: 0L) + (chunkEnd - cursor)
            cursor = chunkEnd
        }
    }

    private fun ensureDayCache(at: Long) {
        if (at in cachedDayStart until cachedDayEnd) return
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        cachedDayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        cachedDayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        cachedDayKey = date.toString()
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        fun startOfDay(at: Long): Long {
            val zone = ZoneId.systemDefault()
            return Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
                .atStartOfDay(zone).toInstant().toEpochMilli()
        }

        private fun parseDay(key: String): Long? = runCatching {
            LocalDate.parse(key).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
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

    @Synchronized
    fun noteForeground(context: Context, packageName: String) {
        load(context)
        val now = System.currentTimeMillis()
        accumulator.note(now, packageName)
        if (now - lastSavedAt >= SAVE_INTERVAL_MS) save(context, now)
    }

    @Synchronized
    fun flush(context: Context) {
        load(context)
        val now = System.currentTimeMillis()
        accumulator.flushTo(now)
        save(context, now)
    }

    @Synchronized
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
