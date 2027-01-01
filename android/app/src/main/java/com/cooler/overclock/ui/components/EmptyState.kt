package com.cooler.overclock.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan

/**
 * Shared liquid-glass empty state shown by pages that need a live snapshot
 * (modes / LED / timer / protection) when no device is connected yet.
 */
@Composable
fun EmptyDeviceState(
    screenTitle: String,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    contentTop: Dp,
    contentBottom: Dp,
    onOpenScan: () -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = glassPalette()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            refresh = refresh,
            cornerRadius = 28.dp,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 26.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    GIcon(MiuixIcons.Symbol.CoolingFan, palette.accent, size = 30.dp)
                }
                Spacer(Modifier.height(14.dp))
                MiuixText(
                    text = "尚未连接散热器",
                    color = palette.onGlass,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                MiuixText(
                    text = "扫描附近的飞智散热器即可使用「$screenTitle」全部功能；也可以先进入离线演示模式，体验全系 10 款型号的完整闭环。",
                    color = palette.onGlassSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassActionButton(
                        text = "扫描附近散热器",
                        onClick = onOpenScan,
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                    )
                    GlassActionButton(
                        text = "离线演示",
                        onClick = onStartDemo,
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.accentSecondary,
                    )
                }
            }
        }
    }
}
