package com.cooler.overclock.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.rememberGlassShadowPainter
import com.cooler.overclock.ui.theme.glassPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import top.yukonga.miuix.kmp.basic.Text as MiuixText

// ---------------------------------------------------------------------------
// Semantic tone for every toast message (pure Kotlin, unit-testable)
// ---------------------------------------------------------------------------

enum class ToastTone { SUCCESS, WARNING, ERROR, INFO }

private val SuccessWords = listOf(
    "已连接", "已切换", "已是最新", "发现新版本", "已保存", "已应用", "成功", "已完成", "已更新",
)
private val WarningWords = listOf(
    "已断开", "超时", "请先", "需要蓝牙", "占位", "警告",
)
private val ErrorWords = listOf(
    "失败", "拒绝", "无效", "超出", "不支持", "未找到", "错误", "无法", "异常",
)

/**
 * Maps a toast message to its semantic tone. Negatives win over positives so
 * mixed messages like「已连接但读取失败」still read as errors; warnings come
 * before successes so「连接已断开」never looks like a successful connect.
 */
fun classifyToastTone(message: String): ToastTone {
    val text = message.trim()
    return when {
        ErrorWords.any { text.contains(it) } -> ToastTone.ERROR
        WarningWords.any { text.contains(it) } -> ToastTone.WARNING
        SuccessWords.any { text.contains(it) } -> ToastTone.SUCCESS
        else -> ToastTone.INFO
    }
}

const val TOAST_DURATION_SHORT_MS = 2200L
const val TOAST_DURATION_LONG_MS = 2800L
const val TOAST_SHORT_TEXT_MAX_CHARS = 18

/** Short messages linger 2.2 s; longer error/hint messages linger 2.8 s. */
fun toastDurationMs(message: String): Long =
    if (message.trim().length <= TOAST_SHORT_TEXT_MAX_CHARS) {
        TOAST_DURATION_SHORT_MS
    } else {
        TOAST_DURATION_LONG_MS
    }

private data class ToastItem(
    val id: Long,
    val message: String,
    val tone: ToastTone,
)

// ---------------------------------------------------------------------------
// Top-floating liquid-glass capsule toast host
// ---------------------------------------------------------------------------

/**
 * Hosts the app-wide liquid-glass toast capsule. Sits at the very top of
 * [com.cooler.overclock.ui.B9xApp], just below the floating top bar. The
 * container has no pointer input of its own, so touches outside the capsule
 * pass straight through to the page; tapping the capsule dismisses it early.
 *
 * Nothing is composed while idle, so no RenderTarget / bitmaps are held.
 */
@Composable
fun GlassToastHost(
    messages: Flow<String>,
    modifier: Modifier = Modifier,
) {
    var current by remember { mutableStateOf<ToastItem?>(null) }
    var nextId by remember { mutableLongStateOf(0L) }

    LaunchedEffect(messages) {
        messages.collect { raw ->
            if (raw.isNotBlank()) {
                nextId += 1
                current = ToastItem(
                    id = nextId,
                    message = raw.trim(),
                    tone = classifyToastTone(raw),
                )
            }
        }
    }

    val item = current
    // A new id cancels the previous delay and restarts the countdown.
    LaunchedEffect(item?.id) {
        if (item != null) {
            delay(toastDurationMs(item.message))
            if (current?.id == item.id) current = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 68.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                val enter = slideInVertically(
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 420f),
                    initialOffsetY = { -it - 24 },
                ) + scaleIn(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                    initialScale = 0.90f,
                ) + fadeIn(tween(150))
                val exit = slideOutVertically(
                    animationSpec = tween(180),
                    targetOffsetY = { -it - 16 },
                ) + scaleOut(
                    animationSpec = tween(180),
                    targetScale = 0.94f,
                ) + fadeOut(tween(160))
                enter togetherWith exit
            },
            contentKey = { it?.id },
            label = "glassToast",
        ) { target ->
            if (target != null) {
                GlassToastCapsule(
                    item = target,
                    onDismiss = { if (current?.id == target.id) current = null },
                )
            }
        }
    }
}

@Composable
private fun GlassToastCapsule(
    item: ToastItem,
    onDismiss: () -> Unit,
) {
    val palette = glassPalette()
    val shape = remember { SmoothCornerShape(999.dp) }
    // Clear, clean ice-crystal fills — opaque enough that page cards and text
    // underneath never ghost through the message.
    val fillBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0xF0132442), Color(0xE80A1529)))
        } else {
            Brush.verticalGradient(listOf(Color(0xF2FAFDFF), Color(0xEAF0F8FF)))
        }
    }
    val rimBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x1FFFFFFF)))
        } else {
            Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xB3FFFFFF)))
        }
    }
    val topHighlight = remember(palette.dark) {
        Brush.verticalGradient(
            0f to (if (palette.dark) Color(0x2EFFFFFF) else Color(0xD9FFFFFF)),
            0.45f to Color.Transparent,
            1f to Color.Transparent,
        )
    }
    val shadowPainter = rememberGlassShadowPainter(shape, blurRadius = 22.dp, offsetY = 8.dp)
    val toneColor = when (item.tone) {
        ToastTone.SUCCESS -> palette.success
        ToastTone.WARNING -> palette.warning
        ToastTone.ERROR -> palette.danger
        ToastTone.INFO -> palette.accent
    }

    Row(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .drawBehind {
                shadowPainter.draw(this, if (palette.dark) 0.50f else 0.20f)
                val fillPath = shape.pathFor(size, layoutDirection, this)
                drawPath(fillPath, fillBrush)
                drawPath(fillPath, topHighlight)
                val stroke = 1.dp.toPx()
                drawPath(
                    shape.insetPathFor(size, stroke * 0.5f, layoutDirection, this),
                    rimBrush,
                    style = Stroke(width = stroke),
                )
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToastBadge(tone = item.tone, color = toneColor)
        Spacer(Modifier.width(10.dp))
        MiuixText(
            text = item.message,
            color = palette.onGlass,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ToastBadge(
    tone: ToastTone,
    color: Color,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.40f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(color.copy(alpha = 0.38f), color.copy(alpha = 0f)),
                    )
                )
        )
        ToastGlyph(tone = tone, color = color, size = 13.dp)
    }
}

@Composable
private fun ToastGlyph(
    tone: ToastTone,
    color: Color,
    size: Dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.15f
        when (tone) {
            ToastTone.SUCCESS -> {
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.20f, h * 0.53f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.75f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.75f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.80f, h * 0.28f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }

            ToastTone.WARNING -> {
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.22f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.57f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = color,
                    radius = stroke * 0.62f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.78f),
                )
            }

            ToastTone.ERROR -> {
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.28f, h * 0.28f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.72f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.28f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.28f, h * 0.72f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }

            ToastTone.INFO -> {
                drawCircle(
                    color = color,
                    radius = stroke * 0.62f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.24f),
                )
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.44f),
                    end = androidx.compose.ui.geometry.Offset(w * 0.50f, h * 0.78f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
