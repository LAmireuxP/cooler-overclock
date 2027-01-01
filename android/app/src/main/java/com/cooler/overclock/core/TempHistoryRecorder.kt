package com.cooler.overclock.core

import java.util.TimeZone
import kotlin.math.abs

/** One timestamped cold/hot temperature sample. */
data class TempSample(
    val timestampMs: Long,
    val coldTempC: Float,
    val hotTempC: Int,
)

/** Time windows offered for the live (1 Hz) temperature curve. */
enum class LiveTimeWindow(val label: String, val durationMs: Long) {
    MIN_1("1 分钟", 60_000L),
    MIN_5("5 分钟", 300_000L),
    MIN_15("15 分钟", 900_000L),
    HOUR_1("1 小时", 3_600_000L),
}

/** Time windows offered for on-board `0x40` history (1 sample per second). */
enum class DeviceTimeWindow(val label: String, val maxPoints: Int) {
    MIN_3("3 分钟", 180),
    MIN_9("9 分钟", 540),
    MIN_18("18 分钟", 1080),
}

/**
 * Thread-safe, allocation-light ring of timestamped temperature samples.
 *
 * Records at most one sample per [minIntervalMs] (default 900 ms, i.e. ~1 Hz
 * on a 1 Hz status feed) and keeps the newest [maxSamples] entries.
 */
class TempHistoryRecorder(
    private val maxSamples: Int = 4200,
    private val minIntervalMs: Long = 900L,
) {
    private val lock = Any()
    private val samples = ArrayDeque<TempSample>()
    private var lastTs: Long = Long.MIN_VALUE

    init {
        require(maxSamples > 0) { "maxSamples must be positive" }
        require(minIntervalMs >= 0L) { "minIntervalMs must be >= 0" }
    }

    /**
     * Record [snapshot] when it carries a status frame.
     *
     * Returns the new immutable snapshot list when a sample was appended, or
     * `null` when the call was skipped (no status, throttled, or clock rollback
     * was handled by resetting the timeline).
     */
    fun record(
        snapshot: Snapshot,
        nowWallMs: Long = System.currentTimeMillis(),
    ): List<TempSample>? {
        if (!snapshot.hasStatus) return null
        synchronized(lock) {
            if (lastTs != Long.MIN_VALUE) {
                if (nowWallMs < lastTs) {
                    // Wall clock moved backwards: drop the old (future-dated)
                    // timeline so the new curve stays strictly monotonic.
                    samples.clear()
                } else if (nowWallMs - lastTs < minIntervalMs) {
                    return null
                }
            }
            samples.addLast(
                TempSample(
                    timestampMs = nowWallMs,
                    coldTempC = snapshot.coldTempC.toFloat(),
                    hotTempC = snapshot.hotTempC,
                )
            )
            while (samples.size > maxSamples) {
                samples.removeFirst()
            }
            lastTs = nowWallMs
            return ArrayList(samples)
        }
    }

    /** Drop every buffered sample and return the new (empty) snapshot. */
    fun clear(): List<TempSample> {
        synchronized(lock) {
            samples.clear()
            lastTs = Long.MIN_VALUE
        }
        return emptyList()
    }

    /** Number of buffered samples (test / diagnostic helper). */
    val size: Int
        get() = synchronized(lock) { samples.size }
}

/**
 * Keep every sample inside `[latestTs - windowMs, latestTs]`.
 *
 * When the window is narrower than the sampling interval but the input is
 * non-empty, the newest sample is preserved so the chart still has a point.
 */
fun filterSamplesByWindow(samples: List<TempSample>, windowMs: Long): List<TempSample> {
    if (samples.isEmpty()) return emptyList()
    val safeWindow = windowMs.coerceAtLeast(0L)
    val latestTs = samples.maxOf { it.timestampMs }
    val startTs = latestTs - safeWindow
    val filtered = samples.filter { it.timestampMs in startTs..latestTs }
    if (filtered.isNotEmpty()) return filtered
    return listOf(samples.maxByOrNull { it.timestampMs }!!)
}

/**
 * Map the on-board `0x40` integer history onto wall-clock timestamps ending at
 * [fetchedAtMs], assuming [intervalMs] (1 s) between adjacent samples.
 */
fun buildDeviceHistorySamples(
    values: List<Int>,
    fetchedAtMs: Long,
    intervalMs: Long = 1000L,
): List<TempSample> {
    if (values.isEmpty()) return emptyList()
    val lastIndex = values.lastIndex
    return values.mapIndexed { i, v ->
        TempSample(
            timestampMs = fetchedAtMs - (lastIndex - i).toLong() * intervalMs,
            coldTempC = v.toFloat(),
            hotTempC = 0,
        )
    }
}

/** Uniformly spaced timestamps from [startMs] to [endMs] inclusive. */
fun computeTimeTicks(startMs: Long, endMs: Long, count: Int = 4): List<Long> {
    if (count <= 0) return emptyList()
    if (count == 1) return listOf(startMs)
    if (startMs >= endMs) return List(count) { startMs }
    val span = endMs - startMs
    val last = (count - 1).toLong()
    return List(count) { i ->
        startMs + (span * i.toLong()) / last
    }
}

/**
 * Pure-integer time axis label, safe to call inside draw code (no
 * `SimpleDateFormat` allocation). `HH:mm:ss` for spans under 10 minutes,
 * `HH:mm` otherwise, in 24-hour local/requested time zone.
 */
fun formatTimeAxisLabel(
    epochMs: Long,
    spanMs: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val offset = timeZone.getOffset(epochMs).toLong()
    val localMs = epochMs + offset
    val totalSeconds = Math.floorDiv(localMs, 1000L)
    val secondOfDay = Math.floorMod(totalSeconds, 86_400L).toInt()
    val h = secondOfDay / 3600
    val m = (secondOfDay % 3600) / 60
    val s = secondOfDay % 60
    return if (spanMs < 10 * 60_000L) {
        buildString(8) {
            append2(h)
            append(':')
            append2(m)
            append(':')
            append2(s)
        }
    } else {
        buildString(5) {
            append2(h)
            append(':')
            append2(m)
        }
    }
}

private fun StringBuilder.append2(value: Int) {
    if (value < 10) append('0')
    append(value)
}

/** Human readable duration, e.g. `42 秒`, `3 分 15 秒`, `1 小时 02 分`. */
fun formatDurationLabel(durationSec: Int): String {
    val total = durationSec.coerceAtLeast(0)
    return when {
        total < 60 -> "$total 秒"
        total < 3600 -> {
            val minutes = total / 60
            val seconds = total % 60
            if (seconds == 0) "$minutes 分"
            else "$minutes 分 ${seconds.toString().padStart(2, '0')} 秒"
        }
        else -> {
            val hours = total / 3600
            val minutes = (total % 3600) / 60
            if (minutes == 0) "$hours 小时"
            else "$hours 小时 ${minutes.toString().padStart(2, '0')} 分"
        }
    }
}

/**
 * Reduce [samples] to at most [maxPoints] while keeping the first and last
 * samples and each bucket's min/max extremes. Order is preserved so the chart
 * polyline stays chronological.
 */
fun downsampleForChart(samples: List<TempSample>, maxPoints: Int = 240): List<TempSample> {
    val n = samples.size
    if (maxPoints <= 0) return emptyList()
    if (n <= maxPoints) return samples
    if (maxPoints == 1) return listOf(samples.first())
    if (maxPoints == 2) return listOf(samples.first(), samples.last())
    if (maxPoints == 3) {
        // Only one interior point fits: keep the sample that deviates most from
        // the endpoint midpoint so a 3-point budget can never overflow to 4.
        val mid = (samples.first().coldTempC + samples.last().coldTempC) / 2f
        val bestIdx = (1 until n - 1).maxByOrNull { abs(samples[it].coldTempC - mid) }!!
        return listOf(samples.first(), samples[bestIdx], samples.last())
    }

    val out = ArrayList<TempSample>(maxPoints)
    out.add(samples.first())

    val interiorCount = n - 2
    val budget = maxPoints - 2
    val bucketCount = (budget / 2).coerceAtLeast(1).coerceAtMost(interiorCount)
    for (b in 0 until bucketCount) {
        val start = 1 + (b.toLong() * interiorCount / bucketCount).toInt()
        val endExclusive = 1 + ((b + 1).toLong() * interiorCount / bucketCount).toInt()
        if (start >= endExclusive) continue
        var minIdx = start
        var maxIdx = start
        var minVal = samples[start].coldTempC
        var maxVal = samples[start].coldTempC
        for (i in start + 1 until endExclusive) {
            val v = samples[i].coldTempC
            if (v < minVal) {
                minVal = v
                minIdx = i
            }
            if (v > maxVal) {
                maxVal = v
                maxIdx = i
            }
        }
        if (minIdx == maxIdx) {
            out.add(samples[minIdx])
        } else if (minIdx < maxIdx) {
            out.add(samples[minIdx])
            out.add(samples[maxIdx])
        } else {
            out.add(samples[maxIdx])
            out.add(samples[minIdx])
        }
    }
    out.add(samples.last())
    return out
}
