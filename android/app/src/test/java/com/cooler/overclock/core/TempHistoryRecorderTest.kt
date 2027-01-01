package com.cooler.overclock.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TempHistoryRecorderTest {

    private fun snapshot(
        hasStatus: Boolean = true,
        coldTempC: Double = 12.5,
        hotTempC: Int = 33,
    ) = Snapshot(hasStatus = hasStatus, coldTempC = coldTempC, hotTempC = hotTempC)

    // ------------------------------------------------------------------
    // TempHistoryRecorder
    // ------------------------------------------------------------------

    @Test
    fun `ignores snapshots without a status frame`() {
        val recorder = TempHistoryRecorder()
        assertNull(recorder.record(snapshot(hasStatus = false), nowWallMs = 1_000L))
        assertEquals(0, recorder.size)

        val first = recorder.record(snapshot(coldTempC = 11.4, hotTempC = 30), nowWallMs = 1_000L)
        assertNotNull(first)
        assertEquals(1, first!!.size)
        assertEquals(TempSample(1_000L, 11.4f, 30), first[0])
    }

    @Test
    fun `throttles to one sample per interval and returns immutable snapshots`() {
        val recorder = TempHistoryRecorder(minIntervalMs = 900L)
        val a = recorder.record(snapshot(coldTempC = 10.0), nowWallMs = 1_000L)
        assertEquals(1, a!!.size)
        assertNull(recorder.record(snapshot(coldTempC = 10.1), nowWallMs = 1_500L))
        assertNull(recorder.record(snapshot(coldTempC = 10.2), nowWallMs = 1_899L))
        val b = recorder.record(snapshot(coldTempC = 10.3), nowWallMs = 1_900L)
        assertEquals(listOf(1_000L, 1_900L), b!!.map { it.timestampMs })
        // Previously returned list must not be mutated by later records.
        assertEquals(1, a.size)
        assertEquals(1_000L, a[0].timestampMs)
    }

    @Test
    fun `evicts oldest samples beyond maxSamples`() {
        val recorder = TempHistoryRecorder(maxSamples = 3, minIntervalMs = 0L)
        recorder.record(snapshot(coldTempC = 1.0), 1_000L)
        recorder.record(snapshot(coldTempC = 2.0), 2_000L)
        recorder.record(snapshot(coldTempC = 3.0), 3_000L)
        val list = recorder.record(snapshot(coldTempC = 4.0), 4_000L)!!
        assertEquals(3, list.size)
        assertEquals(listOf(2_000L, 3_000L, 4_000L), list.map { it.timestampMs })
        assertEquals(listOf(2.0f, 3.0f, 4.0f), list.map { it.coldTempC })
        assertEquals(3, recorder.size)
    }

    @Test
    fun `default capacity keeps one hour of 1 Hz samples`() {
        val recorder = TempHistoryRecorder(minIntervalMs = 0L)
        for (i in 0..3599) {
            recorder.record(snapshot(coldTempC = 5.0), i * 1_000L)
        }
        val latest = recorder.record(snapshot(coldTempC = 5.0), 3_600_000L)!!
        assertEquals(3601, latest.size)
        assertEquals(0L, latest.first().timestampMs)
        assertEquals(3_600_000L, latest.last().timestampMs)
    }

    @Test
    fun `default 4200 capacity keeps a full hour at 900 ms minimum interval`() {
        val recorder = TempHistoryRecorder()
        // 0 .. 3_600_000 ms inclusive at 900 ms spacing => 4001 samples.
        var last: List<TempSample>? = null
        for (i in 0..4000) {
            last = recorder.record(snapshot(coldTempC = 6.0), i * 900L)
        }
        assertEquals(4001, last!!.size)
        assertEquals(0L, last.first().timestampMs)
        assertEquals(3_600_000L, last.last().timestampMs)
    }

    @Test
    fun `default capacity is 4200 samples`() {
        val recorder = TempHistoryRecorder(minIntervalMs = 0L)
        var last: List<TempSample>? = null
        for (i in 0..4299) last = recorder.record(snapshot(), i * 1_000L)
        assertEquals(4200, last!!.size)
        assertEquals(100_000L, last.first().timestampMs)
        assertEquals(4_299_000L, last.last().timestampMs)
    }

    @Test
    fun `clear empties the buffer and resets the throttle`() {
        val recorder = TempHistoryRecorder(minIntervalMs = 1_000L)
        recorder.record(snapshot(), 5_000L)
        assertEquals(1, recorder.size)
        assertEquals(emptyList<TempSample>(), recorder.clear())
        assertEquals(0, recorder.size)
        // An earlier timestamp is accepted again after clear().
        val fresh = recorder.record(snapshot(coldTempC = 7.7), 4_000L)
        assertEquals(1, fresh!!.size)
        assertEquals(4_000L, fresh[0].timestampMs)
    }

    @Test
    fun `handles wall clock rollback by resetting the timeline`() {
        val recorder = TempHistoryRecorder(minIntervalMs = 900L)
        recorder.record(snapshot(coldTempC = 10.0), 10_000L)
        recorder.record(snapshot(coldTempC = 9.0), 11_000L)
        assertEquals(2, recorder.size)

        // Clock moved backwards: old future-dated samples are dropped and the
        // new sample starts a fresh, monotonic timeline.
        val reset = recorder.record(snapshot(coldTempC = 8.5), 9_000L)
        assertNotNull(reset)
        assertEquals(1, reset!!.size)
        assertEquals(9_000L, reset[0].timestampMs)
        assertEquals(1, recorder.size)
        // Normal throttle resumes from the new epoch.
        assertNull(recorder.record(snapshot(coldTempC = 8.4), 9_500L))
        val next = recorder.record(snapshot(coldTempC = 8.3), 9_900L)!!
        assertEquals(listOf(9_000L, 9_900L), next.map { it.timestampMs })
    }

    // ------------------------------------------------------------------
    // Window filtering
    // ------------------------------------------------------------------

    private fun sample(ts: Long, cold: Float = 10f) = TempSample(ts, cold, 0)

    @Test
    fun `filterSamplesByWindow handles empty and single point`() {
        assertEquals(emptyList<TempSample>(), filterSamplesByWindow(emptyList(), 60_000L))
        val single = listOf(sample(10_000L, 12.3f))
        assertEquals(single, filterSamplesByWindow(single, 60_000L))
        assertEquals(single, filterSamplesByWindow(single, 0L))
    }

    @Test
    fun `filterSamplesByWindow keeps only samples inside the sliding window`() {
        val samples = listOf(
            sample(0L),
            sample(1_000L),
            sample(2_000L),
            sample(3_000L),
            sample(4_000L),
            sample(5_000L),
        )
        assertEquals(
            listOf(3_000L, 4_000L, 5_000L),
            filterSamplesByWindow(samples, 2_000L).map { it.timestampMs },
        )
        assertEquals(
            listOf(4_000L, 5_000L),
            filterSamplesByWindow(samples, 1_500L).map { it.timestampMs },
        )
    }

    @Test
    fun `filterSamplesByWindow always keeps the newest sample when window is narrower than a sample`() {
        val samples = listOf(sample(0L), sample(10_000L, 9.9f))
        val out = filterSamplesByWindow(samples, 500L)
        assertEquals(1, out.size)
        assertEquals(10_000L, out[0].timestampMs)
        assertEquals(9.9f, out[0].coldTempC)
    }

    // ------------------------------------------------------------------
    // Device history mapping
    // ------------------------------------------------------------------

    @Test
    fun `buildDeviceHistorySamples maps values onto one second timestamps ending now`() {
        val out = buildDeviceHistorySamples(listOf(10, 11, 12), fetchedAtMs = 100_000L)
        assertEquals(listOf(98_000L, 99_000L, 100_000L), out.map { it.timestampMs })
        assertEquals(listOf(10f, 11f, 12f), out.map { it.coldTempC })
        assertTrue(out.all { it.hotTempC == 0 })
    }

    @Test
    fun `buildDeviceHistorySamples respects custom interval and empty list`() {
        assertEquals(emptyList<TempSample>(), buildDeviceHistorySamples(emptyList(), 100_000L))
        val out = buildDeviceHistorySamples(listOf(-5, -4), fetchedAtMs = 10_000L, intervalMs = 2_000L)
        assertEquals(listOf(8_000L, 10_000L), out.map { it.timestampMs })
        assertEquals(listOf(-5f, -4f), out.map { it.coldTempC })
    }

    // ------------------------------------------------------------------
    // Time ticks / labels / duration
    // ------------------------------------------------------------------

    @Test
    fun `computeTimeTicks spreads four ticks evenly`() {
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L), computeTimeTicks(0L, 3_000L))
        assertEquals(
            listOf(1_000L, 1_500L, 2_000L, 2_500L, 3_000L),
            computeTimeTicks(1_000L, 3_000L, count = 5),
        )
        assertEquals(listOf(100L), computeTimeTicks(100L, 900L, count = 1))
        assertEquals(emptyList<Long>(), computeTimeTicks(0L, 1_000L, count = 0))
    }

    @Test
    fun `computeTimeTicks handles degenerate single point range`() {
        val ticks = computeTimeTicks(5_000L, 5_000L, count = 4)
        assertEquals(4, ticks.size)
        assertTrue(ticks.all { it == 5_000L })
        val reversed = computeTimeTicks(9_000L, 1_000L, count = 4)
        assertEquals(4, reversed.size)
        assertTrue(reversed.all { it == 9_000L })
    }

    @Test
    fun `formatTimeAxisLabel switches precision at ten minutes`() {
        val utc = TimeZone.getTimeZone("UTC")
        val utc8 = TimeZone.getTimeZone("GMT+08:00")
        // 01:48:24 UTC
        val ts = 3_600_000L + 48 * 60_000L + 24_000L
        assertEquals("01:48:24", formatTimeAxisLabel(ts, 60_000L, utc))
        assertEquals("01:48:24", formatTimeAxisLabel(ts, 10 * 60_000L - 1L, utc))
        assertEquals("01:48:24", formatTimeAxisLabel(ts, 9 * 60_000L, utc))
        assertEquals("01:48", formatTimeAxisLabel(ts, 10 * 60_000L, utc))
        assertEquals("01:48", formatTimeAxisLabel(ts, 3_600_000L, utc))
        // Fixed +08:00 zone avoids host timezone drift.
        assertEquals("09:48:24", formatTimeAxisLabel(ts, 30_000L, utc8))
        assertEquals("09:48", formatTimeAxisLabel(ts, 20 * 60_000L, utc8))
        // Zero padding.
        assertEquals("00:00:05", formatTimeAxisLabel(5_000L, 1_000L, utc))
        assertEquals("08:00:05", formatTimeAxisLabel(5_000L, 1_000L, utc8))
        assertEquals("00:00", formatTimeAxisLabel(0L, 600_000L, utc))
    }

    @Test
    fun `formatDurationLabel renders human readable durations`() {
        assertEquals("0 秒", formatDurationLabel(0))
        assertEquals("0 秒", formatDurationLabel(-5))
        assertEquals("42 秒", formatDurationLabel(42))
        assertEquals("59 秒", formatDurationLabel(59))
        assertEquals("1 分", formatDurationLabel(60))
        assertEquals("3 分 15 秒", formatDurationLabel(195))
        assertEquals("3 分 05 秒", formatDurationLabel(185))
        assertEquals("1 小时", formatDurationLabel(3600))
        assertEquals("1 小时 02 分", formatDurationLabel(3720))
        assertEquals("2 小时 30 分", formatDurationLabel(9000))
    }

    // ------------------------------------------------------------------
    // Downsampling
    // ------------------------------------------------------------------

    @Test
    fun `downsampleForChart returns input unchanged when under budget`() {
        val samples = (0 until 50).map { sample(it * 1_000L, it.toFloat()) }
        val out = downsampleForChart(samples, maxPoints = 240)
        assertEquals(samples, out)
    }

    @Test
    fun `downsampleForChart keeps endpoints and bucket extremes within budget`() {
        val samples = (0 until 1000).map { i ->
            val v = when {
                i == 500 -> 88f // global max
                i == 250 -> -12f // global min
                else -> (i % 7).toFloat()
            }
            sample(i * 1_000L, v)
        }
        val out = downsampleForChart(samples, maxPoints = 20)
        assertTrue("size ${out.size}", out.size <= 20)
        assertEquals(samples.first(), out.first())
        assertEquals(samples.last(), out.last())
        assertTrue("keeps global max", out.any { it.coldTempC == 88f })
        assertTrue("keeps global min", out.any { it.coldTempC == -12f })
        // Strictly chronological, no duplicates.
        for (i in 1 until out.size) {
            assertTrue(out[i].timestampMs > out[i - 1].timestampMs)
        }
    }

    @Test
    fun `downsampleForChart preserves per-bucket extrema`() {
        // 10 samples -> maxPoints 6 => 2 buckets over 8 interior samples.
        val values = floatArrayOf(
            1f, 5f, 2f, 9f, 3f, // first + bucket 0 interior (5,2,9,3)
            -4f, 6f, 0f, 7f, 4f, // bucket 1 interior (-4,6,0,7) + last
        )
        val samples = values.mapIndexed { i, v -> sample(i * 1_000L, v) }
        val out = downsampleForChart(samples, maxPoints = 6)
        assertTrue(out.size <= 6)
        assertEquals(1f, out.first().coldTempC)
        assertEquals(4f, out.last().coldTempC)
        assertEquals(9f, out[2].coldTempC)
        assertTrue(out.any { it.coldTempC == 2f })
        assertTrue(out.any { it.coldTempC == -4f })
        assertTrue(out.any { it.coldTempC == 7f })
    }

    @Test
    fun `downsampleForChart handles tiny budgets`() {
        val samples = (0 until 10).map { sample(it * 1_000L, it.toFloat()) }
        assertEquals(emptyList<TempSample>(), downsampleForChart(samples, maxPoints = 0))
        assertEquals(listOf(samples.first()), downsampleForChart(samples, maxPoints = 1))
        assertEquals(listOf(samples.first(), samples.last()), downsampleForChart(samples, maxPoints = 2))
        assertEquals(listOf(samples.first()), downsampleForChart(listOf(samples.first()), maxPoints = 2))
    }

    @Test
    fun `downsampleForChart maxPoints 3 never overflows to four points`() {
        val values = floatArrayOf(1f, 2f, 3f, 10f, 4f, 5f, 6f, 7f, 8f, 9f)
        val samples = values.mapIndexed { i, v -> sample(i * 1_000L, v) }
        val out = downsampleForChart(samples, maxPoints = 3)
        assertEquals(3, out.size)
        assertEquals(samples.first(), out.first())
        assertEquals(samples.last(), out.last())
        // The single interior point is the strongest deviation from the endpoint midpoint.
        assertEquals(10f, out[1].coldTempC)
        // Also check odd/even budgets stay within maxPoints on a longer series.
        val many = (0 until 500).map { i -> sample(i * 1_000L, (i % 11).toFloat()) }
        for (maxPoints in 3..12) {
            val reduced = downsampleForChart(many, maxPoints = maxPoints)
            assertTrue("maxPoints=$maxPoints size=${reduced.size}", reduced.size <= maxPoints)
            assertTrue(reduced.size >= 2)
            assertEquals(many.first(), reduced.first())
            assertEquals(many.last(), reduced.last())
        }
    }

    @Test
    fun `window enums expose the expected labels and durations`() {
        assertEquals(listOf("1 分钟", "5 分钟", "15 分钟", "1 小时"), LiveTimeWindow.entries.map { it.label })
        assertEquals(
            listOf(60_000L, 300_000L, 900_000L, 3_600_000L),
            LiveTimeWindow.entries.map { it.durationMs },
        )
        assertEquals(listOf("3 分钟", "9 分钟", "18 分钟"), DeviceTimeWindow.entries.map { it.label })
        assertEquals(listOf(180, 540, 1080), DeviceTimeWindow.entries.map { it.maxPoints })
    }
}
