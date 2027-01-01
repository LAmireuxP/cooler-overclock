# 飞智 B9X 硬件能力与功能清单

> 与 `protocol.md` 配套。标注同上：**[APK]** 反编译确认；**[抓包]** 官方 App 抓包交叉确认；**[推断]**。

## 1. 设备识别

| 项 | 值 |
|---|---|
| 产品名 | 飞智 B9X 吸风散热器 / Flydigi B9X（翻译 slogan：“吸风强散热，智能稳控温”） |
| 蓝牙名 | `Flydigi B9X`（设备名精确匹配） |
| App 设备码 | `b9x` |
| GATT | 服务 `FFE0`，写 `FFE1`，通知/读 `FFE4` |
| 变体（状态帧 [1] `ipType`） | `0` 标准 B9X；`10` B9X 昔涟定制款 吸风散热器；`11` B9X EVA 联名款（APK 资源 `device_name_b9x_10/11`、`device_bg_b9x_10/11`、`device_ic_b9x_10/11`） |
| 固件升级 | SDK 支持 WCH OTA（`checkOtaReady` / `startWchUpgrade`，固件 `.bin`/`.zip` 内 `.bin`）；当前 App 走 Flutter `waspwing_firmware_upgrade` 通道。第一版 Rust 控制软件可不做 OTA |

## 2. 硬件能力（由协议/常量/抓包归纳）

| 能力 | 参数 | 依据 |
|---|---|---|
| 制冷 | 半导体制冷片（TEC）+ 吸风式风扇散热 |
| 供电 / 超频能力 | 状态帧 [2] 低 4 位：`0`=10W 档（不支持超频）、`1`=20W 档、`2`=30W 档 | [APK] `B9DetailFragment.java:931-932`；[抓包] |
| 最大输入功率 | 30W；PD 12V/15V 30W+ 可开“超频体验/结冰”；20W+ 开启强劲；18W+ 支持极寒档超频 | [APK] 文案 `device_waspwing_freeze_mode_unusable`、`cold_level_strong*_alert` |
| 制冷设定值（cold level） | 当前 App 预设：`145`(标准/节能)、`155`(强劲)、`175`(极强)；旧 SDK 另有 `92`(低功耗常规槽)、`184`(专家/超频满功率)；自定义曲线档位 `1–8`（旧代码允许 1–9）。范围 0–255 | [APK] `WaspWingInfo.java:7-22`、[抓包] |
| 制冷实际输出 | 状态帧 [10]，0–255；弱 `<145`、中 `<155`、强 `<175`、极强 `≥175`；OC 时固定 `184` | [APK] `StatisticsActivity.java:69-70`；[抓包] |
| 风扇设定值 | 4000–5700（状态帧 [4]*100+[5]）；常量：`WIND_LEVEL_MIN_B9X=4000`，`WIND_LEVEL_MAX_B9X=4500`（额定），`WIND_LEVEL_MAX_OVERCLOCK_B9X=5700`，`WIND_LEVEL_MAX=5500`（Smart 极寒预设） | [APK] `WaspWingInfo.java:41-48`、`RunModeItem.java`；[抓包] |
| 风扇实测 | 状态帧 [12]*100+[13] RPM（抓包观察 3750、3930、5250 等）；[11] 为风扇驱动指令 0–255（1 单位≈30 rpm） | [抓包] |
| 冷面测温 | 有符号 0.1 ℃ 精度（[7] 整数 + [8] 小数，负数特殊换算）；OC 可到约 -9 ℃ | [APK] + [抓包] |
| 热面测温 | 状态帧 [9] 整数 ℃（App B9X 统计页显示 正常/过热 而不是数值）；OC 时从 34→45 ℃ 上升 | [APK] `StatisticsActivity.java:44-47`；[抓包] |
| 保护机制 | ① 过热保护：硬件强制、不可关闭；风道堵住时停机 + LED 闪烁告警；② 过冷保护：可配置（默认开），防止空载冷凝，触发自动断电；③ 超频体验期间临时关闭过冷保护 | [APK] 翻译、`ProtectionActivity.java`、`B9DetailFragment.java:368-380` |
| 灯光 | 可寻址灯环；11 种效果（见 §3.5）；亮度 20–100；每效果支持速度/颜色子集；每种散热模式独立保存一套灯效 | [APK] `LedActivity.java`；[抓包] |
| 定时关机 | 仅本次 / 重复；时间点 HH:MM，设备按剩余分钟倒计时；最多代码支持 1439 分钟（抓包验证 ≤255） | [APK] `TimedShutdownActivity.java`、`…:939-948`；[抓包] |
| 温度历史 | 设备保存温度采样（整数 ℃，一次读取 180/540/1080 点窗口） | [APK] `b6/u.java` |
| 记忆/状态 | 设备保存当前模式与各模式预设、各模式 LED 配置、快捷切换目标、定时设置；断电/断连后保留 | [APK] + [抓包] |
| 交互按键 | 电源键：短按开机/恢复保护；长按 = 当前模式 ↔ 快捷切换模式；快速连按 2 次 = 按顺序切换灯效 | [APK] 翻译；[抓包] |
| 配网/配对 | 不需要绑定；不支持 SMP 配对，明文 GATT | [抓包] |
| 设备身份 | 固件版本 ASCII；10 字节产品/UUID 标识；MAC 地址；ipType 变体号 | [APK] + [抓包] |

## 3. 功能清单（按 App 页面/模块）

App 架构：Flutter 新 UI（`assets/flutter_assets/packages/waspwing`）+ Java SDK
（`com.flydigi.sdk.waspwing`，经 `com.flydigi.waspwing/method` 及 8 个事件通道与 Dart 通信）。
B9X 在 `DetailActivity` 中进入 Flutter 详情页 `/waspwing/detail`（`deviceCode=b9x, ipType, autoConnect`）。

### 3.1 扫描 / 连接 / 连接状态

- 扫描：按名称白名单过滤 + RSSI > -90；找到匹配 `b9x` 的设备后停止扫描并连接（`WaspwingScanHandler.java:97-120`）。
- 自动重连入口：`autoConnect` 参数；连接后自动初始化（§protocol 第 2 节）。
- 连接事件字段（Flutter `ConnectionEventHandler`）：`isConnected, overClockUsable, overClockUsableLevel, deviceName, address, deviceCode, firmwareVersion, uuid, ipType`。
- 刷新设备信息：发 `24 00`（读 MAC）+ `61`（读定时设置）。

### 3.2 散热模式（核心）

| 模式（状态值） | 中文 UI | 子选项 / 可调项 | 发出命令 |
|---|---|---|---|
| Smart `0` | 智能变频 | ① 极寒 (Max)：target=0，制冷 175 / 风扇 5500（抓包帧 `20 00 AF 37 00 00 AF 37 00`）② 静音 (Silent)：target=6，制冷 145 / 风扇 4000（`20 00 91 28 00 06 91 28 00`）。文案：18W+ 充电器极寒档可超频智能变频；防止冷凝水 | `0x20` |
| Fixed `1` | 手动调节 / 固定功率 | ① 节能：145 / 4000（`20 01 91 28 00 00 91 28 00`）② 强劲：155 / 4500（`20 01 9B 2D 00 00 9B 2D 00`，需 20W+）③ 极强：175 / 5700（`20 01 AF 39 00 00 AF 39 00`，需 30W+） | `0x20` |
| Custom `4` | 自由变频 | 9 点温度→档位曲线（-12,-9,-6,-3,0,3,6,9,12 ℃；档位 1–8）；按钮“曲线设置/点击编辑”；说明：输入功率 <20W / 20W / ≥30W 时最高支持 3 / 6 / 9 级强度；状态帧 [3..5] 固定显示 160/4500 | `20 04` + 9 档字节；读回 `22 04` |
| Expert `3` | 智能变频丨专家模式 | 可改各项参数：目标温度 0–20 ℃、风扇上限 4000–5500（旧 UI 步进 100）、制冷强度上限（默认 184）；另见 0x52 实验模式接口（抓包无响应） | `0x20` mode=3（旧 UI 路径）/ `0x52` |

- B9X 的 Smart 只有“极寒 / 静音”两档（旧 B9 UI 两个按钮；抓包只出现 target=0/6）。
  通用翻译里的三档文案（极寒/标准/静音）对应其他型号（如 B8X），B9X 当前 App 未暴露“标准”档。
- 快捷切换（Quick switch）：`0x21 <mode>`；UI 禁止选择当前模式；App 切换主模式时自动把快捷切换设为上一模式；
  状态帧 [16] 显示当前值；长按电源键生效。
- 切模式只发模式、参数全 0 时设备沿用该模式已保存参数（Smart 必须带 target 子预设 x=6/0）。
- 旧 UI 的“两套槽位”细节见 `protocol.md §5.2`；Rust 端按抓包帧（两槽同值）即可。

### 3.3 超频体验（OC Experience / Freeze）

- 入口：详情页开关（B9X 旧 UI `actionFreezeMode`）；需 `overClockUsableLevel == 2`（30W PD 12V/15V），否则提示不可用。
- 开启：`26 01 00 00`；关闭：`26 00 00 00`；UI 有 7 秒倒计时防误触；警告文案：持续最高功率且关闭过冷保护，勿长时间使用；干燥时可在冷面滴少量水便于结冰。
- 状态：状态帧 [17] bit7 = 1，[10] 固定 184（0xB8）；断开连接设备自动退出。
- 冷却后退出瞬间 [10] 降至 ~1，属回温。

### 3.4 定时关机（Timed Shutdown）

- 页面：开关 + 时间选择器（HH:MM）+ 模式“仅本次/重复”。
- 命令：`60 <repeat> <enable> <min_hi> <min_lo>`；查询 `61`。
- 状态：状态帧 [17] bit2/bit3 + [18][19] 剩余分钟；开启定时会自动切“定时灯效”（翻译提示）。
- 服务端限制：抓包验证 ≤255 分钟；APK 实际支持 16 位（最高 1439 分钟）。

### 3.5 灯光（LED）

- 总开关：`10 FF` / `10 00`；状态帧 [14]。
- 11 种效果与参数约束见 `protocol.md §5.8`：
  变频旋转(0x0C, 仅 Smart/专家)、流光(0x03)、渐变(0x06)、呼吸(0x05)、切换(0x04)、常亮(0x0B)、
  多色旋转(0x10)、跳动(0x11)、律动(0x13)、赛博朋克(0x14)、碰撞(0x15)。
- 可调项：速度（慢/中/快，按效果子集）、亮度 20–100、颜色列表（1–8；多色旋转旧 UI 上限 3；常亮固定 1；跳动固定 2；律动 1 + 单色/炫彩）；重置默认色。
- 每模式独立存储；快速连按电源两次按顺序切换灯效。
- 实现要点：20 字节帧 + 校验和；>4 色拆两帧；写后 `51 <effect>` 读回；只切效果用 `50 <effect> 00…00`。
- 说明：旧 Java `LedActivity` 列表里 `0x0C` 只在 Smart/专家模式出现；其他模式列表为其后 10 种。Flutter UI 可能按 capability 做同样限制。

### 3.6 保护机制

- 过冷保护（可开关）：旧 UI 开关的 checked 取状态帧 [17] bit0；切换发 `32 00 <0|1>`（推断 1=开）。
- 过热保护（强制开启，不能关闭）：告警时 [17] bit4=1；过冷触发时 [17] bit5=1；App 弹不可取消的告警对话框
  （“已进入过热/过冷保护状态，轻按电源键即可恢复”）。
- 文案：过热原因是进/出风口（正面金属网孔）被堵；红色/蓝色灯闪烁示警；恢复方式轻按电源键。

### 3.7 状态监控 / 运行统计

- 实时：冷面温度（0.1 ℃）、热面温度/过热状态、制冷片实际输出（弱/中/强/极强）、风扇实际 RPM、风扇驱动、电源/超频能力（10W/20W/30W）、当前模式与快捷切换、灯效、定时剩余。
- “降温状态”页（`StatisticsActivity`）：冷面温度、过热/正常、风速（RPM）、制冷等级（按 [10] 分档）。
- 温度历史曲线：`40 00` 读取（`41` 长度、`40` 分页 18 字节、`42` 完成），显示最近 180/540/1080 点。
- Flutter 事件通道字段（可供 Rust 参考数据模型）：
  - connection: `isConnected, overClockUsable, overClockUsableLevel, deviceName, address, deviceCode, firmwareVersion, uuid, ipType`
  - temperature: `temperature, temperatureDecimal, targetTemperature, hotSurfaceTemperature, windRunLevel, coldRunLevel, timeCountdown, speed`
  - fan: `windLevel, coldLevel, windLevelOverclock, coldLevelOverclock, runMode, quickSwitchRunMode, modeCustom, runModeCustomLevels`
  - led: `lightState, ledType, ledData{ledType, period, colors, light, isColorful}`
  - protection: `coldProtection, hotProtection, coldProtectionEnabled, hotProtectionEnabled`
  - special: `isExperimentalRunModeOn, experimentalRunModeValue, freezeModeEnabled`
  - timedShutdown: `timedShutdownMode, timedShutdownRunning, timedCountdownInMinute, timedShutdownTime`
  - scan event: `state`（0..6：开始/发现/连接中/已连接/失败/蓝牙拒绝等）

### 3.8 其他 App 功能（非 B9X 协议核心）

- 固件升级（WCH OTA，`com.flydigi.waspwing/firmware_upgrade` 进度/结果事件）。
- 设备外观/联名款（ipType 对应图片/名称）。
- 常见问题、社区、账号、统计埋点等属于游戏厅 App 业务功能，与本控制软件无关。

## 4. B9X 与其他 waspwing 散热器的关系

同一 SDK 支持：B3(`waspwing2 pro`)、B5、B5P/B5X、B6、B6X、B7、B7X、B8X、B9X；
共享 `FFE0/FFE1/FFE4`、0x13 状态帧、0x20/0x21/0x24/0x50/0x51/0x60/0x61 等帧结构。
B9X 专属/关键差异：

- 状态帧走 B7/B7X/B8X/B9X 公共解析分支（20 字节，含定时、OC 标志、快捷切换）。
- 智能变频只有 2 个子预设（静音 target=6 / 极寒 target=0）；固定功率 3 个预设（145/155/175）。
- 支持自定义曲线（mode 4，9 点）与专家模式（mode 3）。
- 支持超频体验/Freeze（0x26 四字节）。
- 支持定时关机（0x60/0x61）与定时灯效提示。
- 11 种 LED 效果；亮度 20–100；颜色最多 8（多色旋转旧 UI 为 3）。
- 状态 [2] 低 4 位为供电/超频等级（0/1/2 → 10W/20W/30W），B8X 同；状态 [10] 为实际制冷输出（B8X/B9X 同）。

## 5. 给 Rust 重设计的具体建议

### 5.1 安全命令白名单（第一版只做这些）

`10, 20, 21, 22, 24, 26(必须 4 字节), 50, 51, 52(可省), 60, 61, A5` —— 均已由官方 App 抓包证明。
**不要**发送 `0x25/0x30/0x32/0x33/0x34/0x11/0x12/0xFF` 以及 2 字节的 `0x26`（可能被设备当未知/错误帧导致复位）。

### 5.2 数据模型（建议）

```rust
enum RunMode { Smart = 0, Fixed = 1, Overclock = 2, Expert = 3, Custom = 4 }

struct Status {
    ip_type: u8,
    run_mode: RunMode,
    power_tier: u8,            // 0=10W, 1=20W, 2=30W
    cold_setpoint: u8,
    wind_setpoint: u16,        // rpm
    target_temp: u8,           // smart sub-preset 0/6; expert target
    cold_temp_c: f32,          // 处理负数：i8 - dec/10 或 i8 + dec/10
    hot_temp_c: i8,
    cold_output: u8,           // 实际制冷强度
    wind_duty: u8,
    fan_rpm: u16,
    light_on: bool,
    led_effect: u8,
    quick_switch: u8,
    cold_protection_on: bool,  // bit0
    hot_alarm: bool,           // bit4
    cold_alarm: bool,          // bit5
    timed_running: bool,       // bit3
    timed_repeat: bool,        // bit2
    freeze_on: bool,           // bit7
    countdown_raw: u16,        // 剩余分钟（或 bit6 置位时的秒数）
}
```

其他常驻状态：`LedSettings{effect, speed, colors: Vec<Rgb>, brightness, color_mode}`、
`Curve([u8; 9])`、`TimedShutdown{repeat, enabled, minutes}`、`Identity{uuid: String, mac: String, firmware: String, ip_type: u8}`。

### 5.3 交互/可靠性要点

- 扫描：按名称 `Flydigi B9X`（或广播含 0xFFE0）过滤；连接不配对。
- 连接后：订阅 FFE4 通知 → 等首帧（固件版本可能紧随订阅到达）→ 发 `A5 A0 00 00` 握手 → 发 `51 00`、`22 04`、`24 00`、`61`（可并行排队，间隔 30ms）。
- 写队列：串行、单写者、≥30ms 间隔、100ms 超时放行；FFE1 优先 Write Request；若平台回报不支持再换 Write Command。
- 设备响应有 20 字节补位残留：所有解析按表偏移，绝不拷贝整包当字符串（固件版本除外，仅取前 5 字符）。
- 状态 1 Hz 主动推送，无需轮询；UI 直接由状态驱动，命令下发后等待下一次状态确认（约 1s），乐观更新需标注。
- 温度负数换算用 `i8` 符号位判断：`if hi < 0 { hi as f32 - dec as f32 / 10.0 } else { hi as f32 + dec as f32 / 10.0 }`。
- 定时关机：设置后发 `61` 或等状态；剩余分钟取 `[18]<<8 | [19]`；关闭时保留上次分钟数。
- LED：两帧（>4 色）连续写；每帧重新计算校验和；写后 `51 <effect>` 读回；切换模式/灯效后主动 `51 00` 同步。
- 超频体验：开启前弹出警示并二次确认（30W 条件检查 `power_tier == 2`）；退出时发 `26 00 00 00`；断连后设备会自动退出。
- 设备变体：`ip_type` 仅影响显示名称/配图（0 标准 / 10 昔涟 / 11 EVA），不影响协议。

### 5.4 UI 信息架构建议（可以完全覆盖 App 能力）

1. 设备页：连接状态、冷面/热面温度、实时转速、当前模式与预设、供电档位（10W/20W/30W）、快捷切换、定时剩余、告警状态。
2. 模式：Smart（静音/极寒）、Fixed（节能/强劲/极强）、Custom 曲线编辑器（9 点滑块）、专家模式（目标温度/风扇上限/制冷上限）、快捷切换设置。
3. 超频体验：带警示语和 30W 条件检查的开关 + 倒计时。
4. 灯光：开关、效果选择、速度（按效果动态显示）、亮度、颜色编辑（含多色、律动单色/炫彩）、恢复默认。
5. 定时关机：时间选择、重复/仅本次、剩余倒计时。
6. 保护：过冷保护开关（过热保护只读说明）。
7. 统计：温度历史曲线（180/540/1080 点）；实时制冷强度/风速。
8. 设备信息：型号/变体、MAC、固件版本、UUID（可折叠展示）、固件升级（可选后续做）。
