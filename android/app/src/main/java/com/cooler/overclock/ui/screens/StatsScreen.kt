package com.cooler.overclock.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.DeviceTimeWindow
import com.cooler.overclock.core.LiveTimeWindow
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.TempSample
import com.cooler.overclock.core.buildDeviceHistorySamples
import com.cooler.overclock.core.computeTimeTicks
import com.cooler.overclock.core.downsampleForChart
import com.cooler.overclock.core.filterSamplesByWindow
import com.cooler.overclock.core.formatDurationLabel
import com.cooler.overclock.core.formatTimeAxisLabel
import com.cooler.overclock.core.modeLabel
import com.cooler.overclock.ui.components.GlassActionButton
import com.cooler.overclock.ui.components.GlassSegmentedControl
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text as MiuixText

private enum class HistorySource { LIVE, DEVICE }

@Composable
fun StatsScreen(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    contentTop: Dp,
    contentBottom: Dp,
    onOpenScan: () -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = glassPalette()
    if (snapshot == null) {
        com.cooler.overclock.ui.components.EmptyDeviceState(
            screenTitle = "降温统计",
            backdrop = backdrop,
            refresh = refresh,
            contentTop = contentTop,
            contentBottom = contentBottom,
            onOpenScan = onOpenScan,
            onStartDemo = onStartDemo,
        )
        return
    }
    val s: Snapshot = snapshot
    val caps = s.capabilities

    val liveSamples by vm.liveTempHistory.collectAsState()
    val deviceFetchedAt by vm.deviceTempHistoryFetchedAtMs.collectAsState()

    var source by remember { mutableStateOf(HistorySource.LIVE) }
    var liveWindow by remember { mutableStateOf(LiveTimeWindow.MIN_5) }
    var deviceWindow by remember { mutableStateOf(DeviceTimeWindow.MIN_3) }
    var requestedDeviceHistoryAtMs by remember { mutableStateOf<Long?>(null) }
    var selectedTs by remember { mutableStateOf<Long?>(null) }

    val deviceSamples = remember(s.tempHistory, deviceFetchedAt) {
        if (s.tempHistory.isEmpty()) emptyList()
        else buildDeviceHistorySamples(
            values = s.tempHistory,
            fetchedAtMs = if (deviceFetchedAt > 0L) deviceFetchedAt else System.currentTimeMillis(),
        )
    }
    val hasDeviceHistory = s.tempHistory.isNotEmpty() && deviceFetchedAt > 0L

    // A freshly requested device history auto-switches the view once a new
    // batch has landed (the fetched-at timestamp differs from the one captured
    // when the user tapped the button).
    LaunchedEffect(hasDeviceHistory, deviceFetchedAt, requestedDeviceHistoryAtMs) {
        if (requestedDeviceHistoryAtMs != null &&
            hasDeviceHistory &&
            deviceFetchedAt != requestedDeviceHistoryAtMs
        ) {
            source = HistorySource.DEVICE
            selectedTs = null
            requestedDeviceHistoryAtMs = null
        }
    }
    // A refresh request that never lands a new batch is recycled after 8 s so
    // the "正在读取设备历史…" state can never hang forever.
    LaunchedEffect(requestedDeviceHistoryAtMs) {
        if (requestedDeviceHistoryAtMs != null) {
            delay(8_000L)
            if (requestedDeviceHistoryAtMs != null) {
                requestedDeviceHistoryAtMs = null
                vm.toast("读取设备历史超时，请重试")
            }
        }
    }
    // Only fall back to LIVE when no refresh is in flight: during 0x41 -> []
    // -> 0x42 the history is briefly empty but the user should stay on DEVICE.
    LaunchedEffect(hasDeviceHistory, requestedDeviceHistoryAtMs) {
        if (!hasDeviceHistory && requestedDeviceHistoryAtMs == null) source = HistorySource.LIVE
    }
    LaunchedEffect(source, liveWindow, deviceWindow) {
        selectedTs = null
    }

    val windowMs = if (source == HistorySource.DEVICE) {
        deviceWindow.maxPoints * 1000L
    } else {
        liveWindow.durationMs
    }
    val rawSamples = if (source == HistorySource.DEVICE) deviceSamples else liveSamples
    val windowed = remember(rawSamples, windowMs) { filterSamplesByWindow(rawSamples, windowMs) }
    val chartSamples = remember(windowed) { downsampleForChart(windowed) }
    val visibleRange = remember(windowed, windowMs) { computeChartRange(windowed, windowMs) }
    val visibleSpan = (visibleRange.second - visibleRange.first).coerceAtLeast(1L)
    val selectedSample = remember(chartSamples, selectedTs) {
        selectedTs?.let { ts -> chartSamples.minByOrNull { abs(it.timestampMs - ts) } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- realtime status ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText("实时状态", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (s.hasStatus) TagChip("1 Hz 实时", palette.success) else TagChip("等待状态帧", palette.warning)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCell(
                    label = "冷面温度",
                    value = if (s.hasStatus) "${s.coldTempText}°C" else "--.-°C",
                    accent = palette.accent,
                    modifier = Modifier.weight(1f),
                )
                StatCell(
                    label = "热面温度",
                    value = if (s.hasStatus) {
                        if (s.hotAlarm) "过热" else "${s.hotTempC}°C"
                    } else "--",
                    accent = if (s.hotAlarm) palette.danger else palette.accentSecondary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCell(
                    label = "风扇实测",
                    value = if (s.hasStatus) "${s.fanRpm} RPM" else "-- RPM",
                    accent = palette.accentSecondary,
                    modifier = Modifier.weight(1f),
                )
                StatCell(
                    label = "制冷强度",
                    value = if (s.hasStatus) {
                        when {
                            s.freezeOn -> "超频"
                            else -> s.coldIntensity.ifEmpty { "—" }
                        }
                    } else "--",
                    accent = palette.accent,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            InfoLine("实际制冷输出", "${s.coldOutput} / 255", palette)
            InfoLine("当前模式", s.modeLabel(), palette)
            InfoLine("灯效", if (s.lightOn) s.ledEffectName.ifEmpty { "未知" } else "已关闭", palette)
            InfoLine("供电档位", s.powerTierLabel.ifEmpty { "—" }, palette)
            InfoLine(
                "定时关机",
                if (s.timedRunning) "${s.countdownMinutes} 分钟后" else "未开启",
                palette,
            )
        }

        // ---- temperature history ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("温度历史曲线", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText(
                        text = when (source) {
                            HistorySource.LIVE -> if (liveSamples.isEmpty()) {
                                "连接后自动按秒记录"
                            } else {
                                val first = liveSamples.first().timestampMs
                                val last = liveSamples.last().timestampMs
                                val span = (last - first).coerceAtLeast(0L)
                                val dur = formatDurationLabel((span / 1000L).toInt())
                                "已记录 $dur · ${formatTimeAxisLabel(first, span)} – ${formatTimeAxisLabel(last, span)}"
                            }
                            HistorySource.DEVICE -> if (deviceSamples.isEmpty()) {
                                "尚未读取设备历史"
                            } else {
                                "设备板载采样 · 按 1 秒/点推算时间 · ${deviceSamples.size} 点"
                            }
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                if (caps.supportsTempHistory) {
                    GlassActionButton(
                        text = if (s.tempHistory.isEmpty()) "读取设备历史" else "重新读取",
                        onClick = {
                            vm.action("requestTempHistory")
                            requestedDeviceHistoryAtMs = deviceFetchedAt
                            selectedTs = null
                        },
                        backdrop = backdrop,
                        refresh = refresh,
                        compact = true,
                    )
                }
            }

            if (hasDeviceHistory) {
                Spacer(Modifier.height(10.dp))
                GlassSegmentedControl(
                    options = listOf("实时曲线", "设备历史"),
                    selectedIndex = if (source == HistorySource.LIVE) 0 else 1,
                    onSelect = { index ->
                        source = if (index == 0) HistorySource.LIVE else HistorySource.DEVICE
                        if (index == 0) requestedDeviceHistoryAtMs = null
                        selectedTs = null
                    },
                    backdrop = backdrop,
                    refresh = refresh,
                    accent = palette.accent,
                    height = 34.dp,
                )
            }

            Spacer(Modifier.height(10.dp))
            if (source == HistorySource.LIVE) {
                GlassSegmentedControl(
                    options = LiveTimeWindow.entries.map { it.label },
                    selectedIndex = LiveTimeWindow.entries.indexOf(liveWindow),
                    onSelect = { liveWindow = LiveTimeWindow.entries[it] },
                    backdrop = backdrop,
                    refresh = refresh,
                    accent = palette.accentSecondary,
                )
            } else {
                GlassSegmentedControl(
                    options = DeviceTimeWindow.entries.map { it.label },
                    selectedIndex = DeviceTimeWindow.entries.indexOf(deviceWindow),
                    onSelect = { deviceWindow = DeviceTimeWindow.entries[it] },
                    backdrop = backdrop,
                    refresh = refresh,
                    accent = palette.accentSecondary,
                )
            }
            Spacer(Modifier.height(12.dp))

            if (windowed.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MiuixText(
                        text = when {
                            source == HistorySource.LIVE -> "暂无实时温度记录"
                            requestedDeviceHistoryAtMs != null -> "正在读取设备历史…"
                            else -> "暂无温度历史"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    MiuixText(
                        text = when {
                            source == HistorySource.LIVE && !s.hasStatus -> "等待散热器状态帧，收到后自动开始按秒记录"
                            source == HistorySource.LIVE -> "保持连接几秒后，这里会出现带真实时间刻度的曲线"
                            requestedDeviceHistoryAtMs != null -> "等待散热器返回板载温度采样"
                            caps.supportsTempHistory -> "点击右上角「读取设备历史」从散热器读取温度采样"
                            else -> "此型号不支持温度历史"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 11.sp,
                    )
                }
            } else {
                // ---- reading bar (selected point or latest) ----
                val readingSample = selectedSample ?: chartSamples.last()
                val readingPrefix = if (selectedSample != null) "选中" else "最新"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MiuixText(
                        text = "$readingPrefix ${formatTimeAxisLabel(readingSample.timestampMs, visibleSpan)} · " +
                            "冷面 ${fmtTemp(readingSample.coldTempC)}°C",
                        color = palette.onGlass,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    if (selectedSample != null) {
                        Spacer(Modifier.width(6.dp))
                        GlassActionButton(
                            text = "返回最新",
                            onClick = { selectedTs = null },
                            backdrop = backdrop,
                            refresh = refresh,
                            compact = true,
                            accent = palette.accent,
                        )
                    }
                    if (source == HistorySource.LIVE && liveSamples.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        GlassActionButton(
                            text = "清空",
                            onClick = {
                                vm.clearLiveTempHistory()
                                selectedTs = null
                            },
                            backdrop = backdrop,
                            refresh = refresh,
                            compact = true,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                TempTimeChart(
                    samples = chartSamples,
                    windowMs = windowMs,
                    palette = palette,
                    selectedTimestamp = selectedSample?.timestampMs,
                    onSelect = { sample -> selectedTs = sample?.timestampMs },
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                )
                Spacer(Modifier.height(10.dp))
                val minV = windowed.minOf { it.coldTempC }
                val maxV = windowed.maxOf { it.coldTempC }
                val avgV = windowed.sumOf { it.coldTempC.toDouble() } / windowed.size
                val curV = windowed.last().coldTempC
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MiniStat("最低", "${fmtTemp(minV)}°C", palette.accentSecondary)
                    MiniStat("最高", "${fmtTemp(maxV)}°C", palette.danger)
                    MiniStat("平均", "${fmtTemp(avgV.toFloat())}°C", palette.accent)
                    MiniStat("当前", "${fmtTemp(curV)}°C", palette.onGlass)
                }
                Spacer(Modifier.height(8.dp))
                MiuixText(
                    text = if (source == HistorySource.DEVICE) {
                        "设备板载采样 · 按 1 秒/点推算时间（横轴为推算时间刻度）"
                    } else {
                        "横轴为真实时间 · 点击或水平拖动曲线可查看某一时刻温度"
                    },
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

private fun fmtTemp(value: Float): String = String.format(Locale.US, "%.1f", value)

/**
 * Visible time span of the chart: slide `[latest - window, latest]` once the
 * recording is longer than the window, otherwise stretch the actual recorded
 * span `[first, last]` with a 1 second minimum so we never divide by zero.
 */
private fun computeChartRange(samples: List<TempSample>, windowMs: Long): Pair<Long, Long> {
    if (samples.isEmpty()) {
        val now = System.currentTimeMillis()
        return now to now + 1000L
    }
    val first = samples.first().timestampMs
    val last = samples.last().timestampMs
    val win = windowMs.coerceAtLeast(0L)
    val span = last - first
    if (win > 0L && span >= win) {
        return (last - win) to last
    }
    if (span < 1000L) {
        val pad = (1000L - span) / 2L
        return (first - pad) to (last + pad)
    }
    return first to last
}

private fun pickNearestSample(
    samples: List<TempSample>,
    range: Pair<Long, Long>,
    xPx: Float,
    widthPx: Float,
    padLeftPx: Float,
    padRightPx: Float,
): TempSample? {
    if (samples.isEmpty()) return null
    val chartW = (widthPx - padLeftPx - padRightPx).coerceAtLeast(1f)
    val frac = ((xPx - padLeftPx) / chartW).coerceIn(0f, 1f)
    val start = range.first
    val end = range.second
    val targetTs = start + ((end - start).toDouble() * frac).toLong()
    return samples.minByOrNull { abs(it.timestampMs - targetTs) }
}

@Composable
private fun StatCell(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val palette = glassPalette()
    Column(
        modifier = modifier
            .padding(2.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        MiuixText(label, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        MiuixText(
            text = value,
            color = palette.onGlass,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String, palette: GlassPalette) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        MiuixText(label, color = palette.onGlassSecondary, fontSize = 12.sp)
        MiuixText(value, color = palette.onGlass, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color) {
    val palette = glassPalette()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        MiuixText(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        MiuixText(label, color = palette.onGlassSecondary, fontSize = 10.sp)
    }
}

/**
 * Real-time-axis temperature chart. Every Paint / Path / Brush / Stroke is
 * hoisted out of the draw callback so 120 Hz redraws allocate nothing per
 * frame; axis labels are precomputed outside the canvas.
 */
@Composable
private fun TempTimeChart(
    samples: List<TempSample>,
    windowMs: Long,
    palette: GlassPalette,
    selectedTimestamp: Long?,
    onSelect: (TempSample?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (samples.isEmpty()) return
    val accent = palette.accent
    val accent2 = palette.accentSecondary

    val range = remember(samples, windowMs) { computeChartRange(samples, windowMs) }
    val tStart = range.first
    val tEnd = range.second
    val spanMs = (tEnd - tStart).coerceAtLeast(1L)

    val ticks = remember(tStart, tEnd) { computeTimeTicks(tStart, tEnd, 4) }
    val tickLabels = remember(ticks, spanMs) { ticks.map { formatTimeAxisLabel(it, spanMs) } }

    val bounds = remember(samples) {
        var minV = samples.minOf { it.coldTempC }
        var maxV = samples.maxOf { it.coldTempC }
        if (maxV - minV < 4f) {
            val mid = (maxV + minV) / 2f
            minV = mid - 2f
            maxV = mid + 2f
        }
        val padV = (maxV - minV) * 0.12f
        floatArrayOf(minV - padV, maxV + padV)
    }
    val lo = bounds[0]
    val hi = bounds[1]
    val yLabels = remember(lo, hi) {
        val useDecimal = (hi - lo) < 8f
        (0..3).map { g ->
            val v = hi - (hi - lo) * g / 3f
            if (useDecimal) String.format(Locale.US, "%.1f°", v) else "${v.roundToInt()}°"
        }
    }
    val selectedSample = remember(samples, selectedTimestamp) {
        selectedTimestamp?.let { ts -> samples.minByOrNull { abs(it.timestampMs - ts) } }
    }

    // Hoisted out of the draw callback: zero Paint/Path allocation per frame.
    val gridPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.RIGHT
        }
    }
    val xLeftPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.LEFT
        }
    }
    val xCenterPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val xRightPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.RIGHT
        }
    }
    val line = remember { Path() }
    val fill = remember { Path() }
    val lineStroke = LocalDensity.current.let { density ->
        remember(density) {
            with(density) { Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round) }
        }
    }
    val gridColor = remember(palette.onGlass) { palette.onGlass.copy(alpha = 0.08f) }
    val gridStrong = remember(palette.onGlass) { palette.onGlass.copy(alpha = 0.14f) }
    val labelColor = remember(palette.onGlassSecondary) { palette.onGlassSecondary.copy(alpha = 0.85f).toArgb() }
    val fillBrush = remember(accent, accent2) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.45f), accent2.copy(alpha = 0.04f)))
    }
    val lineBrush = remember(accent, accent2) { Brush.horizontalGradient(listOf(accent2, accent)) }
    val refLineColor = remember(palette.onGlass) { palette.onGlass.copy(alpha = 0.22f) }
    val crosshairColor = remember(palette.onGlassSecondary) { palette.onGlassSecondary.copy(alpha = 0.55f) }

    // Gesture closures read the latest values without restarting pointer input.
    val latestSamples by rememberUpdatedState(samples)
    val latestRange by rememberUpdatedState(range)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestSelected by rememberUpdatedState(selectedSample)

    val gestureModifier = Modifier
        .pointerInput(Unit) {
            val padL = 34.dp.toPx()
            val padR = 8.dp.toPx()
            val hitSlop = 24.dp.toPx()
            detectTapGestures { offset ->
                val picked = pickNearestSample(
                    samples = latestSamples,
                    range = latestRange,
                    xPx = offset.x,
                    widthPx = size.width.toFloat(),
                    padLeftPx = padL,
                    padRightPx = padR,
                )
                val sel = latestSelected
                if (sel != null && picked != null) {
                    val chartW = (size.width - padL - padR).coerceAtLeast(1f)
                    val selX = padL + chartW * ((sel.timestampMs - latestRange.first).toFloat() /
                        (latestRange.second - latestRange.first).coerceAtLeast(1L))
                    // Tapping right on the already-selected marker cancels the selection.
                    if (abs(offset.x - selX) <= hitSlop) {
                        latestOnSelect(null)
                        return@detectTapGestures
                    }
                }
                latestOnSelect(picked)
            }
        }
        .pointerInput(Unit) {
            val padL = 34.dp.toPx()
            val padR = 8.dp.toPx()
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    latestOnSelect(
                        pickNearestSample(
                            samples = latestSamples,
                            range = latestRange,
                            xPx = offset.x,
                            widthPx = size.width.toFloat(),
                            padLeftPx = padL,
                            padRightPx = padR,
                        )
                    )
                },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    latestOnSelect(
                        pickNearestSample(
                            samples = latestSamples,
                            range = latestRange,
                            xPx = change.position.x,
                            widthPx = size.width.toFloat(),
                            padLeftPx = padL,
                            padRightPx = padR,
                        )
                    )
                },
            )
        }

    Canvas(modifier = modifier.then(gestureModifier)) {
        val padL = 34.dp.toPx()
        val padR = 8.dp.toPx()
        val padT = 10.dp.toPx()
        val padB = 22.dp.toPx()
        val w = size.width - padL - padR
        val h = size.height - padT - padB
        if (w <= 0f || h <= 0f) return@Canvas

        // Horizontal grid + °C labels.
        gridPaint.color = labelColor
        gridPaint.textSize = 9.dp.toPx()
        for (g in 0..3) {
            val y = padT + h * g / 3f
            drawLine(
                color = gridColor,
                start = Offset(padL, y),
                end = Offset(padL + w, y),
                strokeWidth = 1.dp.toPx(),
            )
            drawContext.canvas.nativeCanvas.drawText(
                yLabels[g],
                padL - 5.dp.toPx(),
                y + 3.dp.toPx(),
                gridPaint,
            )
        }

        // Vertical time grid + labels.
        val tickCount = ticks.size
        val lastTickIdx = (tickCount - 1).coerceAtLeast(1)
        if (tickCount > 0) {
            xLeftPaint.color = labelColor
            xLeftPaint.textSize = 9.dp.toPx()
            xCenterPaint.color = labelColor
            xCenterPaint.textSize = 9.dp.toPx()
            xRightPaint.color = labelColor
            xRightPaint.textSize = 9.dp.toPx()
            val baselineY = size.height - 4.dp.toPx()
            for (i in 0 until tickCount) {
                val tx = padL + w * i / lastTickIdx
                drawLine(
                    color = if (i == 0 || i == tickCount - 1) gridColor else gridStrong,
                    start = Offset(tx, padT),
                    end = Offset(tx, padT + h),
                    strokeWidth = 1.dp.toPx(),
                )
                val paint = when {
                    tickCount == 1 || i == 0 -> xLeftPaint
                    i == tickCount - 1 -> xRightPaint
                    else -> xCenterPaint
                }
                drawContext.canvas.nativeCanvas.drawText(tickLabels[i], tx, baselineY, paint)
            }
        }

        val plotBottom = padT + h
        if (samples.size == 1) {
            // Single-point guard: reference line + marker, never divide by zero.
            val only = samples[0]
            val x = padL + w * ((only.timestampMs - tStart).toFloat() / spanMs.toFloat())
            val y = padT + h * (1f - ((only.coldTempC - lo) / (hi - lo)))
            drawLine(
                color = refLineColor,
                start = Offset(padL, y),
                end = Offset(padL + w, y),
                strokeWidth = 1.dp.toPx(),
            )
            drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(x, y))
            drawCircle(color = accent, radius = 3.2.dp.toPx(), center = Offset(x, y))
        } else {
            line.reset()
            fill.reset()
            samples.forEachIndexed { i, sample ->
                val x = padL + w * ((sample.timestampMs - tStart).toFloat() / spanMs.toFloat())
                val y = padT + h * (1f - ((sample.coldTempC - lo) / (hi - lo)))
                if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            fill.addPath(line)
            fill.lineTo(padL + w * ((samples.last().timestampMs - tStart).toFloat() / spanMs.toFloat()), plotBottom)
            fill.lineTo(padL + w * ((samples.first().timestampMs - tStart).toFloat() / spanMs.toFloat()), plotBottom)
            fill.close()
            drawPath(path = fill, brush = fillBrush)
            drawPath(path = line, brush = lineBrush, style = lineStroke)

            // Latest point marker.
            val lastSample = samples.last()
            val lx = padL + w * ((lastSample.timestampMs - tStart).toFloat() / spanMs.toFloat())
            val ly = padT + h * (1f - ((lastSample.coldTempC - lo) / (hi - lo)))
            drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(lx, ly))
            drawCircle(color = accent, radius = 3.2.dp.toPx(), center = Offset(lx, ly))
        }

        // Crosshair + highlighted point for the tapped / dragged sample.
        val sel = selectedSample
        if (sel != null) {
            val sx = padL + w * ((sel.timestampMs - tStart).toFloat() / spanMs.toFloat())
            val sy = padT + h * (1f - ((sel.coldTempC - lo) / (hi - lo)))
            drawLine(
                color = crosshairColor,
                start = Offset(sx, padT),
                end = Offset(sx, plotBottom),
                strokeWidth = 1.dp.toPx(),
            )
            drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(sx, sy))
            drawCircle(color = accent2, radius = 3.6.dp.toPx(), center = Offset(sx, sy))
        }
    }
}
