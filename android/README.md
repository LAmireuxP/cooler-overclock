# 散热超频 v1.0.0（Android 客户端）

基于小米 Miuix + 液态玻璃（Liquid Glass）+ 沉浸光感（AGSL）的安卓客户端，
包名 `com.cooler.overclock`，minSdk 26 / targetSdk 36，支持 arm64-v8a + armeabi-v7a。

## 技术栈

| 组件 | 版本 | 说明 |
|---|---|---|
| AGP / Gradle / Kotlin | 9.5.3 / 9.7.1 / 2.5.0 | `android.builtInKotlin=false` + `android.newDsl=false` 显式使用 Kotlin 插件 |
| Compose Multiplatform | 1.13.0 | `org.jetbrains.compose.*`（foundation / ui / runtime / animation） |
| compose-miuix-ui/miuix | `0.9.5-rc06` | `miuix-ui`、`miuix-icons-symbol`、`miuix-blur`（悬浮折射底栏捕获与 AGSL 折射） |
| AndroidLiquidGlass (backdrop) | `2.0.2` | 仅顶栏 `occludeBackdrop` 遮挡层使用 `rememberLayerBackdrop` / `layerBackdrop` / `drawBackdrop` |
| AndroidX | core-ktx 1.20.0、activity-compose 1.13.1、lifecycle 2.11.1 | compileSdk 37.2（`compileSdk = 37; compileSdkMinor = 2`） |
| 原生核心 | `libb9x_core.so` | 纯 Rust JNI 协议核心；Kotlin 侧 `com.cooler.overclock.core.B9xNativeCore` 声明 11 个 `@JvmStatic external fun` |

> 注意：JNI 导出符号由包名 + 类名决定。使用 `com.cooler.overclock.core.B9xNativeCore` 时，
> 需配套导出 `Java_com_cooler_overclock_core_B9xNativeCore_*` 符号的 `libb9x_core.so`。

## 架构

```
app/src/main/java/com/cooler/overclock/
├─ MainActivity.kt            全屏 edge-to-edge、回收态帧时钟（相位取模 + 单调 glassTick）、深浅主题、系统栏外观、
│                             前后台 LifecycleEventObserver 省电联动
├─ B9xViewModel.kt            AndroidViewModel（持有 Repository，页面销毁释放会话）
├─ core/
│  ├─ B9xNativeCore.kt        11 个 @JvmStatic external fun + 安全加载保护（绝不抛异常）
│  ├─ Models.kt               snapshot / capabilities / led / timed / tempHistory / uuidBytes JSON 解析、
│  │                          智能预设精确选中判定（isSmartPresetSelected）
│  ├─ B9xRepository.kt        会话生命周期（线程安全）、连接代次守卫、15 ms/500 ms tickJson 循环、演示闭环、扫描
│  ├─ LedSync.kt              灯光 0x51 回读同步策略（LedSyncPolicy）与节流（LedSyncThrottle）
│  ├─ TempHistoryRecorder.kt  实时温度环形缓冲（4200 点 ≈ 1 小时）、窗口过滤、设备历史映射、降采样
│  └─ UpdateChecker.kt        GitHub Releases 检查更新
├─ ble/BleCentral.kt          Android BLE GATT：空 Filter 扫描（scanLock 保护）、connectGatt(TRANSPORT_LE)、
│                             连接代次 gattGeneration、FFE0/FFE1/FFE4、CCCD（API 26–36 兼容）、WRITE_TYPE_DEFAULT
└─ ui/
   ├─ AppRoot.kt              双 Backdrop 分层（bgBackdrop 仅录极光供顶栏遮挡、dockBackdrop 录整页供底栏折射）、
   │                          路由过渡、IME 自动隐藏底栏、独立连接页/已连接页列表状态、遮罩与弹窗联动
   ├─ theme/Theme.kt          MiuixTheme 浅色「晴空冰晶」/ 深色「极夜黑冰」+ GlassPalette
   ├─ components/
   │  ├─ AmbientBackground.kt AGSL RuntimeShader 多光核流体背景（API 33+）+ Canvas 兜底（API 26–32）
   │  ├─ ColorWheelPicker.kt  离屏 HSV 色轮（按 sizePx 进程级缓存 + OOM 安全降级）与纯函数色值数学
   │  ├─ Common.kt            按压 spring + 触觉、GlassActionButton、流体分段器 GlassSegmentedControl
   │  ├─ CoolerHero.kt        立体散热器主视觉（金属冷环/惯性涡轮扇叶/霜晶脉动/滚字温度/弹性 RPM）
   │  ├─ CoolerIcons.kt       矢量图标
   │  ├─ DockMotion.kt        底栏 6 弹簧解析（closed-form）跟手物理：位移/按压/横向/纵向/滑块/速度
   │  ├─ EmptyState.kt        未连接空态卡片（扫描 / 离线演示）
   │  ├─ Glass.kt             liquidGlass Modifier（vibrancy + blur + lens + 高光描边，按 API 降级）
   │  ├─ GlassTopBar.kt       顶部液态玻璃胶囊栏（扫描 / 返回 / 主题切换）
   │  ├─ GlassBottomNav.kt    悬浮折射液态玻璃底栏（miuix-blur 整页单次捕获 + 20 行 AGSL 折射 + ⌀78dp 按压放大圆透镜）
   │  ├─ GlassToast.kt        顶部液态玻璃 Toast 胶囊
   │  ├─ Overlays.kt          扫描底栏 GlassBottomSheet、GlassDialogHost、7s 倒计时弹窗、不可取消告警弹窗
   │  ├─ Turbine.kt           惯性涡轮 / 光环绘制（原地复用 33 色缓冲）
   │  ├─ TurbineLed.kt        32 灯珠 LED 引擎（11 种灯效、告警与安全帧）
   │  └─ liquidglass/         SmoothCornerShape（iOS G2 连续曲率平滑圆角 + smoothSurface）、
   │                          LiquidGlassEffect（GlassShadowPainter 半分辨率缓存位图阴影）、
   │                          LiquidGlassModel（几何常量）
   └─ screens/                Home / Modes / Led / Timer / Protection / Stats / Settings / About
app/src/test/java/com/cooler/overclock/
├─ core/                     ModelsTest、LedSyncTest、TempHistoryRecorderTest
├─ ui/components/            ColorWheelTest、GlassToastTest、TurbineLedTest、liquidglass/*
└─ ui/screens/               LedEditorVisibilityTest、LedEffectOrderTest、TimerScreenTest
```

## 页面与功能

- **首页**：Hero 散热器仪表卡、一级超频控制卡、快捷预设、功能入口；冷启动落地连接页。
- **散热模式**：按型号能力动态渲染智能 / 固定 / 超频 / 自由曲线（9 点可拖动）/ 专家模式与快捷切换。
- **灯光**：总开关、按当前模式动态灯效、速度、亮度、1–8 色 RGB 调色、律动单色/炫彩。
- **定时关机**：倒计时、HH:MM 选择、仅本次/重复。
- **保护机制**：过冷保护开关、过热硬件守护说明、全局不可取消告警弹窗。
- **降温统计**：实时指标 + 180/540/1080 温度历史渐变面积折线图。
- **设备与设置**：设备信息、可折叠硬件序列号（10 字节分段展示）、跟随系统/浅色/深色、全系 10 型号离线演示与供电档切换、
  液态玻璃「扫描附近散热器」底栏。

## 构建

依赖本机已安装的 Android SDK（platform 37.2 / build-tools 37.0.0）与 JDK 17+。

```bash
cd android
./gradlew :app:compileDebugKotlin --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleRelease --console=plain
# 产物：app/build/outputs/apk/release/app-release.apk
```

### 签名（零密钥仓库）

`app/build.gradle.kts` 不包含任何密钥路径或密码。发布签名优先读取环境变量：

| 环境变量 | 说明 |
|---|---|
| `SIGNING_STORE_FILE` | keystore 文件路径 |
| `SIGNING_STORE_PASSWORD` | keystore 密码 |
| `SIGNING_KEY_ALIAS` | 密钥别名 |
| `SIGNING_KEY_PASSWORD` | 密钥密码 |

四项均设置时使用该发布签名；未设置时自动回退到 Android 标准 debug 签名配置，开箱即可编译。

### 原生库

- 将 `libb9x_core.so` 放入 `app/src/main/jniLibs/arm64-v8a/` 与 `armeabi-v7a/`（16 KiB 页对齐）。
- 若 `.so` 暂缺，应用仍可编译/启动，`B9xNativeCore.loadError` 记录原因，首页进入本地离线占位演示。
