package com.cooler.overclock.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.ble.Permissions
import com.cooler.overclock.core.ThemeMode
import com.cooler.overclock.ui.components.AlarmDialog
import com.cooler.overclock.ui.components.AmbientBackground
import com.cooler.overclock.ui.components.AmbientPalette
import com.cooler.overclock.ui.components.FreezeConfirmDialog
import com.cooler.overclock.ui.components.GlassBottomNav
import com.cooler.overclock.ui.components.GlassBottomSheet
import com.cooler.overclock.ui.components.GlassTopBar
import com.cooler.overclock.ui.components.GlassToastHost
import com.cooler.overclock.ui.components.ScanSheetContent
import com.cooler.overclock.ui.components.ambientFor
import com.cooler.overclock.ui.components.dockGap
import com.cooler.overclock.ui.components.glassAvailable
import com.cooler.overclock.ui.components.overlayScrimColor
import com.cooler.overclock.ui.components.rememberGlassBackdrop
import com.cooler.overclock.ui.screens.AboutScreen
import com.cooler.overclock.ui.screens.HomeScreen
import com.cooler.overclock.ui.screens.LedScreen
import com.cooler.overclock.ui.screens.ModesScreen
import com.cooler.overclock.ui.screens.ProtectionScreen
import com.cooler.overclock.ui.screens.SettingsScreen
import com.cooler.overclock.ui.screens.StatsScreen
import com.cooler.overclock.ui.screens.TimerScreen
import com.kyant.backdrop.backdrops.layerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop as dockLayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberDockLayerBackdrop

private val TabRoutes = setOf("home", "modes", "led", "stats", "settings")

private val RouteOrder = mapOf(
    "home" to 0,
    "modes" to 1,
    "led" to 2,
    "stats" to 3,
    "settings" to 4,
    "timer" to 5,
    "protection" to 6,
    "about" to 7,
)

private fun titleFor(route: String): String = when (route) {
    "home" -> "散热超频"
    "modes" -> "散热模式"
    "led" -> "灯光效果"
    "stats" -> "降温统计"
    "settings" -> "设备与设置"
    "timer" -> "定时关机"
    "protection" -> "保护机制"
    "about" -> "关于"
    else -> "散热超频"
}

@Composable
fun B9xApp(
    vm: B9xViewModel,
    dark: Boolean,
    phase: () -> Float,
    glassRefresh: () -> Int,
) {
    val snapshot by vm.snapshot.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val linkState by vm.linkState.collectAsState()

    // ---- animated ambient light profile (600-800 ms blend between states) ----
    val target = remember(snapshot, dark) { ambientFor(snapshot, dark) }
    val baseTop by animateColorAsState(target.baseTop, tween(720), label = "ambBaseTop")
    val baseBottom by animateColorAsState(target.baseBottom, tween(720), label = "ambBaseBottom")
    val glow1 by animateColorAsState(target.glow1, tween(720), label = "ambGlow1")
    val glow2 by animateColorAsState(target.glow2, tween(720), label = "ambGlow2")
    val glow3 by animateColorAsState(target.glow3, tween(720), label = "ambGlow3")
    val energy by animateFloatAsState(target.energy, tween(720), label = "ambEnergy")
    val alarmAmount by animateFloatAsState(target.alarm, tween(520), label = "ambAlarm")
    val ambient = AmbientPalette(
        dark = target.dark,
        baseTop = baseTop,
        baseBottom = baseBottom,
        glow1 = glow1,
        glow2 = glow2,
        glow3 = glow3,
        energy = energy,
        alarm = alarmAmount,
    )

    // Two independent backdrop layers avoid a self-referencing RenderNode cycle:
    //  - bgBackdrop records ONLY the ambient background; screen cards and the
    //    top bar sample it.
    //  - dockBackdrop (miuix-blur) records the ambient background plus the
    //    rendered screens once per frame; the Eclipse dock pill and its pressed
    //    refraction lens both sample that single capture.
    val bgBackdrop = rememberGlassBackdrop()
    val dockBackdrop =
        if (glassAvailable) {
            rememberDockLayerBackdrop(
                backgroundColor = if (dark) Color(0xFF070D1A) else Color(0xFFEAF6FF),
            )
        } else {
            null
        }
    val contentBackdrop =
        if (dockBackdrop != null) Modifier.dockLayerBackdrop(dockBackdrop) else Modifier
    // Glass chrome (top bar) re-samples the backdrop on the quantised ambient
    // tick; page content glass (cards, buttons, sheets) re-records with bgBackdrop.
    val barRefresh = glassRefresh
    val staticRefresh: () -> Int = remember { { 0 } }
    val homeConnectedListState = rememberLazyListState()
    val homeDisconnectedListState = rememberLazyListState()

    var route by rememberSaveable { mutableStateOf("home") }
    var backTarget by rememberSaveable { mutableStateOf("home") }
    var showScanSheet by rememberSaveable { mutableStateOf(false) }
    var showFreezeDialog by remember { mutableStateOf(false) }
    var pendingScanSheet by remember { mutableStateOf(false) }
    var pendingInlineScan by remember { mutableStateOf(false) }

    // A dropped connection clears the snapshot: never leave the freeze dialog
    // floating over the disconnect landing page.
    LaunchedEffect(snapshot == null) {
        if (snapshot == null) showFreezeDialog = false
    }

    val alarmVisible = snapshot?.isAlarm == true
    val overlayActive = showScanSheet || showFreezeDialog || alarmVisible
    // 0 = no overlay, 1 = overlay fully dimmed. The dim layer covers the whole
    // screen (top bar + bottom nav included) so the floating sheet / dialog is
    // the only readable layer; the page underneath is never scaled (scaling
    // exposed the black window as a 90-degree frame around the screen).
    val scrimAmount by animateFloatAsState(
        targetValue = if (overlayActive) 1f else 0f,
        animationSpec = tween(260),
        label = "scrim",
    )
    val scrimColor = overlayScrimColor(dark)

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.values.all { it } && vm.hasBlePermissions()
        if (granted) {
            if (pendingScanSheet) {
                pendingScanSheet = false
                showScanSheet = true
            }
            if (pendingInlineScan) {
                pendingInlineScan = false
                vm.startScan()
            }
        } else {
            pendingScanSheet = false
            pendingInlineScan = false
            vm.toast("需要蓝牙权限才能扫描附近散热器")
        }
    }
    // Top bar / sub-pages: permission -> bottom scan sheet.
    val requestScan: () -> Unit = {
        if (vm.hasBlePermissions()) {
            showScanSheet = true
        } else {
            pendingScanSheet = true
            permissionLauncher.launch(Permissions.required())
        }
    }
    // Home connect landing page: permission -> start scanning inline on the page.
    val requestInlineScan: () -> Unit = {
        if (vm.hasBlePermissions()) {
            vm.startScan()
        } else {
            pendingInlineScan = true
            permissionLauncher.launch(Permissions.required())
        }
    }

    val isTab = route in TabRoutes
    val selectedTab = if (isTab) route else backTarget.takeIf { it in TabRoutes } ?: "home"

    BackHandler(enabled = alarmVisible || showScanSheet || showFreezeDialog || route != "home") {
        when {
            // Global alarm dialog is deliberately non-cancellable: swallow Back.
            alarmVisible -> Unit
            showScanSheet -> showScanSheet = false
            showFreezeDialog -> showFreezeDialog = false
            route !in TabRoutes -> {
                val targetTab = backTarget.takeIf { it in TabRoutes } ?: "home"
                route = targetTab
                backTarget = targetTab
            }
            route != "home" -> {
                route = "home"
                backTarget = "home"
            }
        }
    }

    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.getTop(density)
    val navBottom = WindowInsets.navigationBars.getBottom(density)
    // Top bar geometry: status bar + 4 dp vertical padding + 52 dp bar =
    // statusTop + 56 dp; 12 dp of breathing room before the first card now
    // that each page has no duplicate title row under the bar.
    val topInset = with(density) { statusTop.toDp() } + 68.dp
    // Eclipse dock reserve: nav bar inset + 64 dp pill + dockGap() + 10 dp.
    val bottomInset = with(density) { navBottom.toDp() } + 64.dp + dockGap() + 10.dp
    val typing = WindowInsets.isImeVisible

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Opaque theme-matched backdrop so no animation frame can ever
            // expose the pure-black window behind the Compose root.
            .background(if (dark) Color(0xFF070D1A) else Color(0xFFEAF6FF)),
    ) {
        // ---- content layer recorded into the dockBackdrop capture ----
        // Deliberately NOT scaled when an overlay opens: the ambient background
        // and page stay 100% edge-to-edge (no black ring, no square corners).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .then(contentBackdrop),
        ) {
            // bgBackdrop records ONLY the ambient background; screens sample it
            // and never write into their own backdrop layer.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(bgBackdrop),
            ) {
                AmbientBackground(
                    palette = ambient,
                    phase = phase,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            AnimatedContent(
                targetState = route,
                transitionSpec = {
                    val forward = (RouteOrder[targetState] ?: 0) >= (RouteOrder[initialState] ?: 0)
                    // Default visibility threshold: a zero threshold never lets
                    // the exit spring settle, so the out-going page stayed
                    // composed (and visible without its fade) forever.
                    val slideSpec = spring<IntOffset>(
                        dampingRatio = 0.86f,
                        stiffness = 360f,
                    )
                    val enter = slideInHorizontally(slideSpec) { full ->
                        if (forward) full / 5 else -full / 5
                    } + fadeIn(tween(240)) + scaleIn(
                        animationSpec = spring(dampingRatio = 0.80f, stiffness = 300f),
                        initialScale = 0.96f,
                    )
                    val exit = slideOutHorizontally(slideSpec) { full ->
                        if (forward) -full / 8 else full / 8
                    } + fadeOut(tween(180))
                    enter togetherWith exit
                },
                label = "routeTransition",
            ) { r ->
                when (r) {
                    "home" -> HomeScreen(
                        vm = vm,
                        snapshot = snapshot,
                        linkState = linkState,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        phase = phase,
                        connectedListState = homeConnectedListState,
                        disconnectedListState = homeDisconnectedListState,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onInlineScan = requestInlineScan,
                        onNavigate = { dest ->
                            if (dest in TabRoutes) {
                                route = dest
                                backTarget = dest
                            } else {
                                if (route in TabRoutes) backTarget = route
                                route = dest
                            }
                        },
                        onRequestFreeze = { showFreezeDialog = true },
                    )

                    "modes" -> ModesScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onStartDemo = { vm.startDemo(vm.demoModel.value, vm.demoTier.value) },
                    )

                    "led" -> LedScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onStartDemo = { vm.startDemo(vm.demoModel.value, vm.demoTier.value) },
                    )

                    "stats" -> StatsScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onStartDemo = { vm.startDemo(vm.demoModel.value, vm.demoTier.value) },
                    )

                    "settings" -> SettingsScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onOpenAbout = {
                            if (route in TabRoutes) backTarget = route
                            route = "about"
                        },
                    )

                    "timer" -> TimerScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onStartDemo = { vm.startDemo(vm.demoModel.value, vm.demoTier.value) },
                    )

                    "protection" -> ProtectionScreen(
                        vm = vm,
                        snapshot = snapshot,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                        onOpenScan = requestScan,
                        onStartDemo = { vm.startDemo(vm.demoModel.value, vm.demoTier.value) },
                    )

                    "about" -> AboutScreen(
                        vm = vm,
                        backdrop = bgBackdrop,
                        refresh = staticRefresh,
                        contentTop = topInset,
                        contentBottom = bottomInset,
                    )
                }
            }
        }

        // ---- floating chrome (fixed full-screen; never scaled with overlays) ----
        Box(modifier = Modifier.fillMaxSize()) {
            GlassTopBar(
                title = titleFor(route),
                showBack = route !in TabRoutes,
                onBack = {
                    route = backTarget
                    if (backTarget !in TabRoutes) backTarget = "home"
                },
                backdrop = bgBackdrop,
                refresh = barRefresh,
                onScan = if (route == "home" && snapshot == null) requestInlineScan else requestScan,
                onToggleTheme = {
                    vm.setThemeMode(
                        when (themeMode) {
                            ThemeMode.SYSTEM -> if (dark) ThemeMode.LIGHT else ThemeMode.DARK
                            ThemeMode.LIGHT -> ThemeMode.DARK
                            ThemeMode.DARK -> ThemeMode.LIGHT
                        }
                    )
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            // Eclipse hides the dock entirely while the IME is up (dockVisible).
            if (!typing) {
                GlassBottomNav(
                    selectedRoute = selectedTab,
                    onSelect = { dest ->
                        backTarget = dest
                        route = dest
                    },
                    backdrop = dockBackdrop,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // ---- scrim (full-screen soft dim, intercepts touches while active) ----
        if (scrimAmount > 0.01f) {
            val scrimInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = scrimColor.alpha * scrimAmount))
                    .then(
                        if (overlayActive) {
                            Modifier.clickable(
                                interactionSource = scrimInteraction,
                                indication = null,
                            ) {
                                // Tapping the dimmed area dismisses the scan sheet and
                                // swallows taps for the non-cancellable alarm dialog.
                                if (showScanSheet) showScanSheet = false
                            }
                        } else {
                            // Fade-out frames are visual only: never swallow taps
                            // once the overlay has been dismissed.
                            Modifier
                        }
                    ),
            )
        }

        // ---- scan bottom sheet ----
        GlassBottomSheet(visible = showScanSheet) {
            ScanSheetContent(
                vm = vm,
                onConnectedNavigate = {
                    showScanSheet = false
                    route = "home"
                    backTarget = "home"
                },
                onClose = { showScanSheet = false },
            )
        }

        // ---- 7 s freeze safety dialog ----
        FreezeConfirmDialog(
            show = showFreezeDialog,
            snapshotPowerTier = snapshot?.powerTier ?: 0,
            onDismiss = { showFreezeDialog = false },
            onConfirm = {
                vm.action("setFreeze") { put("enabled", true) }
            },
        )

        // ---- global non-cancellable alarm dialog ----
        AlarmDialog(
            show = alarmVisible,
            hot = snapshot?.hotAlarm == true,
        )

        // ---- top-floating liquid-glass toast capsule (topmost layer) ----
        GlassToastHost(messages = vm.messages)
    }
}
