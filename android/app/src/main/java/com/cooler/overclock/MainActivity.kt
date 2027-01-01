package com.cooler.overclock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.cooler.overclock.core.ThemeMode
import com.cooler.overclock.ui.B9xApp
import com.cooler.overclock.ui.theme.B9xTheme

class MainActivity : ComponentActivity() {

    private val vm: B9xViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Drive the repository's background power policy off ON_START / ON_STOP.
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setForeground(true)
                Lifecycle.Event.ON_STOP -> vm.setForeground(false)
                else -> Unit
            }
        })
        setContent {
            val themeMode by vm.themeMode.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // Ambient / glass clock, tied to RESUMED so it idles with zero work
            // in the background.
            //
            // Measured on the 2K 120 Hz panel: throttling the aurora to 30/60
            // fps made frame pacing *worse* — with sparse idle frames the GPU
            // governor fell to its 210 MHz floor, so each drawn frame took
            // 11–13 ms GPU time and almost every one was janky. Keeping the
            // ambient published at the display cadence keeps the clocks
            // boosted; the per-frame cost was cut elsewhere instead (uniform
            // pre-computation, 1/4-res aurora capture, no per-card RenderEffect
            // layers, cached shadows, no RRect-path masks).
            // Gestures, scrolling and spring animations stay on Compose's own
            // 120 Hz frame clock with zero throttling.
            val phase = remember { mutableFloatStateOf(0f) }
            // Monotonic publish counter: independent of the wrapping phase so
            // glass surfaces still refresh after phase wraps every 24h.
            val glassTick = remember { mutableIntStateOf(0) }
            val lifecycleOwner = LocalLifecycleOwner.current
            LaunchedEffect(lifecycleOwner) {
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    var last = 0L
                    var accumulated = 0f
                    while (true) {
                        withFrameNanos { t ->
                            if (last != 0L) {
                                val dt = ((t - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                                accumulated += dt
                                if (accumulated >= AMBIENT_FRAME_SECONDS) {
                                    phase.floatValue =
                                        (phase.floatValue + accumulated) % PHASE_PERIOD_SECONDS
                                    accumulated = 0f
                                    glassTick.intValue += 1
                                }
                            }
                            last = t
                        }
                    }
                }
            }

            val view = LocalView.current
            SideEffect {
                if (!view.isInEditMode) {
                    val window = window
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
            }

            B9xTheme(dark = dark) {
                B9xApp(
                    vm = vm,
                    dark = dark,
                    phase = { phase.floatValue },
                    glassRefresh = { glassTick.intValue },
                )
            }
        }
    }

    private companion object {
        /**
         * Ambient aurora publish interval. 0 publishes on every vsync (see the
         * clock comment above: lower cadences lost the GPU DVFS boost).
         */
        const val AMBIENT_FRAME_SECONDS = 0f

        /** Phase wraps once a day so a long-running process never loses float precision. */
        const val PHASE_PERIOD_SECONDS = 86_400f
    }
}
