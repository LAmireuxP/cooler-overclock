package com.cooler.overclock.ui.components

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.ui.theme.glassPalette
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.backdropTextureOrigin
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan
import top.yukonga.miuix.kmp.icon.symbol.DigitalStatistics
import top.yukonga.miuix.kmp.icon.symbol.Flashlight
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.material.internal.InternalGraphicsResourceApi
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol

data class NavItem(val route: String, val label: String, val icon: VariableSymbol)

val BottomNavItems = listOf(
    NavItem("home", "首页", MiuixIcons.Symbol.HomeScreen),
    NavItem("modes", "模式", MiuixIcons.Symbol.CoolingFan),
    NavItem("led", "灯光", MiuixIcons.Symbol.Flashlight),
    NavItem("stats", "统计", MiuixIcons.Symbol.DigitalStatistics),
    NavItem("settings", "设置", MiuixIcons.Symbol.Settings),
)

@Composable
internal fun dockGap(): Dp =
    if (WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() > 0.dp) 8.dp
    else 28.dp

internal val glassAvailable
    get() = Build.VERSION.SDK_INT >= 33 && isRuntimeShaderSupported()

private const val REFRACTION =
    """
uniform shader scene;
uniform float2 extent;
uniform float2 origin;
uniform float2 optics;
uniform float depth;
half4 main(float2 xy) {
    float2 p=xy-origin-extent*0.5;
    float radius=min(extent.x,extent.y)*0.5;
    float2 delta=p-clamp(p,-extent*0.5+radius,extent*0.5-radius);
    float d=length(delta);
    if (radius-d >= optics.x) return scene.eval(xy);
    float edge=clamp(1.0-(radius-d)/max(optics.x,0.001),0.0,1.0);
    float2 normal=delta/max(d,0.001);
    if (depth>0.5) { normal+=p/max(length(p),0.001); normal/=max(length(normal),0.001); }
    float bend=(1.0-sqrt(max(0.0,1.0-edge*edge)))*optics.y;
    half4 src=scene.eval(xy-normal*bend);
    float shine=edge*edge*edge*(0.05+0.21*max(0.0,dot(normal,float2(-0.6,-0.8))));
    return half4(mix(src.rgb,half3(src.a),half(shine)),src.a);
}
"""

@OptIn(InternalGraphicsResourceApi::class)
private fun BackdropEffectScope.refract(lens: Boolean) {
    if (lens) downscaleFactor = if (density >= 2f) 2f else 1f
    val scale = downscaleFactor.coerceAtLeast(1f)
    val inset = backdropTextureOrigin
    val w = size.width / scale
    val h = size.height / scale
    val u = density / scale
    runtimeShaderEffect(if (lens) "EclipseLens" else "EclipseBar", REFRACTION, "scene") {
        setFloatUniform("extent", w, h)
        setFloatUniform("origin", inset.x, inset.y)
        setFloatUniform("optics", (if (lens) 10f else 24f) * u, (if (lens) 14f else 24f) * u)
        setFloatUniform("depth", if (lens) 1f else 0f)
    }
}

private class DockFrame(motion: DockMotion) {
    var runner: Job? = null

    var press by mutableFloatStateOf(motion.press.value)
        private set

    var lensVisible by mutableStateOf(motion.press.value > .001f)
        private set

    var shift by mutableFloatStateOf(motion.shift.value)
        private set

    var geometry by mutableIntStateOf(0)
        private set

    private var center = motion.center.value
    private var horizontal = motion.horizontal.value
    private var vertical = motion.vertical.value
    private var speed = motion.speed.value
    private var rect = motion.useRectClip

    fun publish(motion: DockMotion) {
        press = motion.press.value
        lensVisible = motion.press.value > .001f
        shift = motion.shift.value
        if (
            center == motion.center.value &&
                horizontal == motion.horizontal.value &&
                vertical == motion.vertical.value &&
                speed == motion.speed.value &&
                rect == motion.useRectClip
        )
            return
        center = motion.center.value
        horizontal = motion.horizontal.value
        vertical = motion.vertical.value
        speed = motion.speed.value
        rect = motion.useRectClip
        geometry++
    }
}

private class DockClip {
    private val path = Path()
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var lastWidth = Float.NaN
    private var lastRadius = Float.NaN

    fun outline(x: Float, y: Float, width: Float, radius: Float): Path {
        if (x != lastX || y != lastY || width != lastWidth || radius != lastRadius) {
            path.rewind()
            path.addRoundRect(
                RoundRect(
                    x - width / 2,
                    y - radius,
                    x + width / 2,
                    y + radius,
                    CornerRadius(radius),
                )
            )
            lastX = x
            lastY = y
            lastWidth = width
            lastRadius = radius
        }
        return path
    }
}

/**
 * Eclipse-Thermal style floating glass dock (1:1 port of its `Dock`).
 *
 * The outer pill and the pressed circular lens share one backdrop capture and
 * one 20-line AGSL refraction shader; both sample the page content recorded by
 * `Modifier.layerBackdrop` on the content layer. Everything that changes per
 * frame is read inside draw / graphicsLayer lambdas, so a scrub only
 * invalidates drawing (never recomposes) and the closed-form [DockMotion]
 * springs keep the motion identical at 60-144 Hz.
 *
 * @param backdrop page-content capture; `null` (API < 33) degrades to the solid
 *   tinted pill with the primary-tinted idle indicator.
 */
@Composable
fun GlassBottomNav(
    selectedRoute: String,
    onSelect: (String) -> Unit,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier,
) {
    val palette = glassPalette()
    val dark = palette.dark
    val liquid = backdrop != null
    val shape = CircleShape
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val page = BottomNavItems.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)
    val latestPage by rememberUpdatedState(page)
    val latestSelect by rememberUpdatedState(onSelect)
    val haptic = LocalHapticFeedback.current
    val motion = remember(BottomNavItems.size) { DockMotion(page, BottomNavItems.size) }
    val scope = key(motion) { rememberCoroutineScope() }
    val scale = scope.coroutineContext[MotionDurationScale]
    val visual = remember(motion) { DockFrame(motion) }
    fun select(index: Int) {
        val target = index.coerceIn(0, BottomNavItems.lastIndex)
        if (target != latestPage) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestSelect(BottomNavItems[target].route)
        }
    }
    val surfaceBase = if (dark) Color(0xFF1C1C1E) else Color.White
    val tint =
        surfaceBase.copy(
            alpha = if (backdrop == null) 1f else if (dark) .48f else .40f
        )
    val frame =
        Modifier.padding(horizontal = 28.dp)
            .padding(bottom = dockGap())
            .widthIn(max = 76.dp * BottomNavItems.size + 8.dp)
            .shadow(
                9.dp,
                shape,
                clip = false,
                ambientColor = Color.Black.copy(.24f),
                spotColor = Color.Black.copy(.24f),
            )
    val glass =
        if (backdrop == null) Modifier.background(tint, shape)
        else
            Modifier.drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    blur(4.dp.toPx())
                    noiseCoefficient = 0f
                    refract(false)
                },
                onDrawSurface = { drawRect(tint) },
            )
    val edge =
        if (liquid)
            Modifier.border(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(if (dark) .32f else .76f),
                        Color.White.copy(.035f),
                        Color.White.copy(if (dark) .15f else .34f),
                    )
                ),
                shape,
            )
        else Modifier
    fun wake() {
        if (visual.runner?.isActive == true) return
        visual.runner =
            scope.launch {
                var previous = 0L
                do {
                    val now = withFrameNanos { it }
                    val seconds =
                        if (previous == 0L) 1f / 120f
                        else ((now - previous) / 1e9f).coerceIn(.001f, .06f)
                    previous = now
                    val factor = scale?.scaleFactor ?: 1f
                    val more = motion.tick(if (factor == 0f) 1f else seconds / factor)
                    visual.publish(motion)
                } while (more)
            }
    }
    LaunchedEffect(motion, page) {
        if (!motion.held && motion.target != page.toFloat()) {
            motion.settle(page)
            wake()
        }
    }
    val gesture =
        Modifier.pointerInput(motion, rtl) {
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    if (currentEvent.changes.size != 1) {
                        currentEvent.changes.forEach { it.consume() }
                        return@awaitEachGesture
                    }
                    val slot = size.width.coerceAtLeast(1).toFloat() / motion.count
                    val index = (down.position.x / slot).toInt().coerceIn(0, BottomNavItems.lastIndex)
                    val sign = if (rtl) -1f else 1f
                    motion.down(if (rtl) BottomNavItems.lastIndex - index else index)
                    wake()
                    var active = false
                    var commit = false
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val change = e.changes.singleOrNull()
                        if (change == null || change.id != down.id) {
                            e.changes.forEach { it.consume() }
                            break
                        }
                        if (change.isConsumed) break
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (
                            !active &&
                                abs(dy) > viewConfiguration.touchSlop &&
                                abs(dy) > abs(dx)
                        ) {
                            change.consume()
                            break
                        }
                        if (
                            !active &&
                                abs(dx) > viewConfiguration.touchSlop * .55f &&
                                abs(dx) > abs(dy)
                        )
                            active = true
                        if (active) change.consume()
                        else if (change.pressed) {
                            awaitPointerEvent(PointerEventPass.Final)
                            if (change.isConsumed) break
                        }
                        val end = size.width.toFloat()
                        val delta =
                            change.position.x.coerceIn(0f, end) -
                                change.previousPosition.x.coerceIn(0f, end)
                        if (delta != 0f) {
                            motion.dragBy(delta * sign / slot)
                            wake()
                        }
                        if (!change.pressed) {
                            commit = active
                            break
                        }
                    }
                    val dest = motion.target.roundToInt().coerceIn(0, BottomNavItems.lastIndex)
                    motion.settle(latestPage)
                    wake()
                    if (commit && dest != latestPage) select(dest)
                }
            } finally {
                if (motion.held) {
                    motion.settle(latestPage)
                    wake()
                }
            }
        }
    val idle =
        if (backdrop != null) (if (dark) Color.White else Color.Black).copy(.1f)
        else palette.accent.copy(.15f)
    val lens = remember { DockClip() }
    val accentInk = palette.accent
    val normalInk = if (dark) Color.White else Color(0xFF171719)
    val lensRim =
        remember(dark) {
            Brush.linearGradient(
                listOf(
                    Color.White.copy(if (dark) .48f else .94f),
                    Color.White.copy(.10f),
                    Color.White.copy(.52f),
                )
            )
        }
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .then(frame)
            .fillMaxWidth()
            .height(64.dp),
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    val s =
                        1f +
                            visual.press * 16.dp.toPx() / size.width.coerceAtLeast(1f)
                    scaleX = s
                    scaleY = s
                    translationX = 4.dp.toPx() * visual.shift * if (rtl) -1f else 1f
                }
                .then(glass)
                .then(edge)
                .clip(shape)
        )
        Box(Modifier.fillMaxSize().padding(4.dp).then(gesture)) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    translationX = 4.dp.toPx() * visual.shift * if (rtl) -1f else 1f
                }
            ) {
                if (liquid) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(1f / BottomNavItems.size)
                            .align(Alignment.CenterStart)
                            .graphicsLayer {
                                visual.geometry
                                val offset =
                                    motion.center.value.coerceIn(0f, BottomNavItems.lastIndex.toFloat())
                                translationX = offset * size.width * if (rtl) -1f else 1f
                                scaleX = motion.lensWidth(true)
                                scaleY = motion.lensHeight(true)
                                alpha = visual.press.coerceIn(0f, 1f)
                                this.shape = CircleShape
                                shadowElevation = 8.dp.toPx() * alpha
                            }
                            .drawWithContent {
                                if (visual.lensVisible) {
                                    visual.geometry
                                    visual.shift
                                    drawContent()
                                }
                            }
                            .drawBackdrop(
                                backdrop = backdrop,
                                shape = { CircleShape },
                                effects = { refract(true) },
                                onDrawSurface = {
                                    drawRect(tint)
                                    drawRect(accentInk.copy(.045f))
                                },
                            )
                            .border(.85.dp, lensRim, CircleShape)
                    )
                }
                Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                    val p = if (liquid) visual.press.coerceIn(0f, 1f) else 0f
                    if (p == 1f) return@Canvas
                    visual.geometry
                    val w = size.width / BottomNavItems.size * motion.lensWidth(liquid)
                    val h = size.height * motion.lensHeight(liquid)
                    val origin =
                        Offset(size.width * motion.fraction(rtl) - w / 2, (size.height - h) / 2)
                    drawRoundRect(
                        idle.copy(alpha = idle.alpha * if (liquid) 1f - p else 1f),
                        origin,
                        Size(w, h),
                        CornerRadius(h / 2),
                    )
                }
                @Composable
                fun tabs(accent: Boolean) {
                    val color = if (accent) accentInk else normalInk
                    Row(
                        Modifier.fillMaxSize()
                            .then(
                                if (accent) Modifier.clearAndSetSemantics {}
                                else Modifier.selectableGroup()
                            )
                            .drawWithContent {
                                visual.geometry
                                val width = size.width / BottomNavItems.size * motion.lensWidth(liquid)
                                val x = size.width * motion.fraction(rtl)
                                if (motion.useRectClip) {
                                    clipRect(
                                        left = x - width / 2,
                                        right = x + width / 2,
                                        clipOp = if (accent) ClipOp.Intersect else ClipOp.Difference,
                                    ) {
                                        this@drawWithContent.drawContent()
                                    }
                                    return@drawWithContent
                                }
                                val halfH = size.height * motion.lensHeight(liquid) / 2
                                clipPath(
                                    lens.outline(x, size.height / 2, width, halfH),
                                    if (accent) ClipOp.Intersect else ClipOp.Difference,
                                ) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                    ) {
                        BottomNavItems.forEachIndexed { i, item ->
                            val touch =
                                if (accent) Modifier
                                else
                                    Modifier.selectable(
                                        page == i,
                                        role = Role.Tab,
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { if (i != latestPage) select(i) },
                                    )
                            Column(
                                Modifier.weight(1f).fillMaxHeight().then(touch).graphicsLayer {
                                    if (accent) {
                                        val s = 1f + visual.press * if (liquid) .20f else .055f
                                        scaleX = s
                                        scaleY = s
                                    }
                                },
                                verticalArrangement =
                                    Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                GIcon(
                                    symbol = item.icon,
                                    tint = color,
                                    size = 24.dp,
                                    weight = SymbolWeights.Demibold,
                                )
                                MiuixText(
                                    text = item.label,
                                    color = color,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                tabs(false)
                tabs(true)
            }
        }
    }
}
