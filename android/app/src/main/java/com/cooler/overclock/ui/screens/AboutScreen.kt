package com.cooler.overclock.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.R
import com.cooler.overclock.core.APP_VERSION
import com.cooler.overclock.core.PROJECT_ISSUES_URL
import com.cooler.overclock.core.PROJECT_URL
import com.cooler.overclock.core.UpdateChannel
import com.cooler.overclock.ui.components.GIcon
import com.cooler.overclock.ui.components.GlassActionButton
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.LiquidGlassPill
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.components.liquidGlass
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.components.pressFeedback
import com.cooler.overclock.ui.components.rememberHaptic
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Feedback2
import top.yukonga.miuix.kmp.icon.symbol.OpenWithOtherApp
import top.yukonga.miuix.kmp.icon.symbol.Update

private fun openBrowser(context: Context, url: String, onUnavailable: () -> Unit) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Throwable) {
        onUnavailable()
    }
}

/**
 * 关于页：仿照 FlClash 关于页的居中徽章布局 —— 应用徽章、标题、版本胶囊、
 * MIT 字样、简介、居中检查更新按钮与结果卡片，下方「更新」「更多」分组液态玻璃卡片。
 */
@Composable
fun AboutScreen(
    vm: B9xViewModel,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    contentTop: Dp,
    contentBottom: Dp,
) {
    val palette = glassPalette()
    val context = LocalContext.current
    val autoCheck by vm.autoCheckUpdate.collectAsState()
    val channel by vm.updateChannel.collectAsState()
    val updateState by vm.updateState.collectAsState()
    val checking = updateState.checking
    val result = updateState.result

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- centered app badge + title + version / license + intro ----
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .size(88.dp)
                .liquidGlass(
                    backdrop = backdrop,
                    cornerRadius = 26.dp,
                    refresh = refresh,
                    shadowAlpha = 0.18f,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.mipmap.ic_launcher),
                contentDescription = "散热超频",
                modifier = Modifier.size(66.dp),
            )
        }
        MiuixText(
            text = "散热超频",
            color = palette.onGlass,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        )
        val versionBadgeBrush = remember(palette.accent, palette.accentSecondary) {
            Brush.horizontalGradient(listOf(palette.accent, palette.accentSecondary))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .smoothSurface(
                        shape = remember { SmoothCornerShape(999.dp) },
                        fillBrush = versionBadgeBrush,
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                MiuixText(
                    text = "v$APP_VERSION",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            MiuixText(
                text = "MIT",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp,
                maxLines = 1,
            )
        }
        MiuixText(
            text = "基于纯 Rust 协议内核的飞智全系散热器控制器，简洁易用，开源无广告。",
            color = palette.onGlassSecondary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )

        // ---- centered check-update button with rotating / loading state ----
        LiquidGlassPill(
            backdrop = backdrop,
            modifier = Modifier
                .width(176.dp)
                .height(44.dp),
            cornerRadius = 22.dp,
            refresh = refresh,
            tintTop = palette.accent.copy(alpha = 0.90f),
            tintBottom = palette.accent.copy(alpha = 0.64f),
            shadowAlpha = 0.12f,
            onClick = { if (!checking) vm.checkUpdate() },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                UpdateSpinIcon(checking = checking)
                Spacer(Modifier.width(7.dp))
                MiuixText(
                    text = if (checking) "检查中…" else "检查更新",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        // ---- result card (checking / up-to-date / update found / friendly error) ----
        if (checking || result != null) {
            LiquidGlassCard(
                backdrop = backdrop,
                refresh = refresh,
                cornerRadius = 28.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                animateSize = true,
            ) {
                when {
                    checking -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MiuixText(
                                text = "正在检查更新…",
                                color = palette.onGlassSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    result?.error != null -> {
                        Row(verticalAlignment = Alignment.Top) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(palette.danger)
                            )
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                MiuixText(
                                    text = "检查更新失败",
                                    color = palette.onGlass,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(3.dp))
                                MiuixText(
                                    text = result.error,
                                    color = palette.danger,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                    }

                    result != null && result.hasUpdate -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TagChip("发现新版本", palette.success, filled = true)
                            Spacer(Modifier.width(8.dp))
                            MiuixText(
                                text = "v${result.latestVersion}",
                                color = palette.onGlass,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(6.dp))
                            if (result.prerelease) TagChip("测试版", palette.warning)
                        }
                        Spacer(Modifier.height(6.dp))
                        MiuixText(
                            text = "当前版本 v${result.currentVersion} · 渠道 ${result.channel.label}",
                            color = palette.onGlassSecondary,
                            fontSize = 11.sp,
                        )
                        if (result.releaseNotes.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            MiuixText(
                                text = result.releaseNotes.trim().take(320),
                                color = palette.onGlassSecondary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                maxLines = 7,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        GlassActionButton(
                            text = "前往 GitHub 下载",
                            onClick = {
                                openBrowser(context, result.releaseUrl) {
                                    vm.toast("未找到可用的浏览器")
                                }
                            },
                            backdrop = backdrop,
                            refresh = refresh,
                            modifier = Modifier.fillMaxWidth(),
                            accent = palette.accent,
                        )
                    }

                    result != null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TagChip("已是最新", palette.success, filled = true)
                            Spacer(Modifier.width(8.dp))
                            MiuixText(
                                text = "当前 v${result.currentVersion} 已是最新版本",
                                color = palette.onGlass,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        MiuixText(
                            text = "已通过 GitHub 检查 ${result.channel.label} 渠道（最新 v${result.latestVersion}）",
                            color = palette.onGlassSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        // ---- "更新" group ----
        GroupCard(title = "更新", backdrop = backdrop, refresh = refresh) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    MiuixText(
                        text = "自动检查更新",
                        color = palette.onGlass,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    MiuixText(
                        text = "冷启动时在后台静默检查一次",
                        color = palette.onGlassSecondary,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = autoCheck,
                    onCheckedChange = { vm.setAutoCheckUpdate(it) },
                )
            }
            CardDivider(palette)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    MiuixText(
                        text = "更新渠道",
                        color = palette.onGlass,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    MiuixText(
                        text = if (channel == UpdateChannel.STABLE) {
                            "正式版 · 仅稳定发布版本"
                        } else {
                            "测试版 · 包含预发布版本"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                ChannelToggle(
                    channel = channel,
                    palette = palette,
                    onSelect = { vm.setUpdateChannel(it) },
                )
            }
        }

        // ---- "更多" group ----
        GroupCard(title = "更多", backdrop = backdrop, refresh = refresh) {
            AboutLinkRow(
                palette = palette,
                icon = {
                    Box(
                        modifier = Modifier.size(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        MiuixText(
                            text = "</>",
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                },
                title = "项目",
                subtitle = PROJECT_URL.removePrefix("https://"),
                onClick = {
                    openBrowser(context, PROJECT_URL) {
                        vm.toast("未找到可用的浏览器")
                    }
                },
            )
            CardDivider(palette)
            AboutLinkRow(
                palette = palette,
                icon = { GIcon(MiuixIcons.Symbol.Feedback2, palette.accent, size = 22.dp) },
                title = "问题反馈",
                subtitle = PROJECT_ISSUES_URL.removePrefix("https://"),
                onClick = {
                    openBrowser(context, PROJECT_ISSUES_URL) {
                        vm.toast("未找到可用的浏览器")
                    }
                },
            )
        }

        Spacer(Modifier.height(2.dp))
        MiuixText(
            text = "散热超频 · v$APP_VERSION · MIT License",
            color = palette.onGlassSecondary.copy(alpha = 0.7f),
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun UpdateSpinIcon(checking: Boolean) {
    val angle = if (checking) {
        val rotation = rememberInfiniteTransition(label = "updateSpin")
        val spin by rotation.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "updateSpinAngle",
        )
        spin
    } else {
        0f
    }
    GIcon(
        symbol = MiuixIcons.Symbol.Update,
        tint = Color.White,
        size = 17.dp,
        modifier = Modifier.graphicsLayer { rotationZ = angle },
    )
}

@Composable
private fun GroupCard(
    title: String,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    palette: GlassPalette = glassPalette(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        MiuixText(
            text = title,
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 10.dp, bottom = 6.dp),
        )
        LiquidGlassCard(
            backdrop = backdrop,
            refresh = refresh,
            cornerRadius = 28.dp,
            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
            content = content,
        )
    }
}

@Composable
private fun CardDivider(palette: GlassPalette) {
    Spacer(
        Modifier
            .padding(horizontal = 14.dp)
            .height(1.dp)
            .fillMaxWidth()
            .background(palette.onGlass.copy(alpha = 0.07f))
    )
}

@Composable
private fun ChannelToggle(
    channel: UpdateChannel,
    palette: GlassPalette,
    onSelect: (UpdateChannel) -> Unit,
) {
    val haptic = rememberHaptic()
    Row(
        modifier = Modifier
            .smoothSurface(
                shape = remember { SmoothCornerShape(999.dp) },
                fill = palette.subtleFill,
                borderWidth = 1.dp,
                borderColor = palette.subtleBorder,
            )
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UpdateChannel.entries.forEach { option ->
            val selected = option == channel
            Box(
                modifier = Modifier
                    .smoothSurface(
                        shape = remember { SmoothCornerShape(999.dp) },
                        fill = if (selected) palette.accent else Color.Transparent,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!selected) {
                            haptic()
                            onSelect(option)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                MiuixText(
                    text = option.label,
                    color = if (selected) Color.White else palette.onGlassSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AboutLinkRow(
    palette: GlassPalette,
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(interaction, pressedScale = 0.975f)
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MiuixText(
                text = title,
                color = palette.onGlass,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            MiuixText(
                text = subtitle,
                color = palette.onGlassSecondary,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        GIcon(
            symbol = MiuixIcons.Symbol.OpenWithOtherApp,
            tint = palette.onGlassSecondary.copy(alpha = 0.65f),
            size = 16.dp,
        )
    }
}
