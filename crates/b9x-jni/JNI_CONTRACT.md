# b9x-jni JNI 对接契约（`libb9x_core.so` / `com.cooler.overclock.core.B9xNativeCore`）

> 面向任务 #8（Kotlin/Android 壳层）。本库只做协议与会话，不持有任何 Android 对象；
> 所有设备写入都必须通过本契约给出的 11 个 JNI 函数，帧安全白名单与型号能力校验
> 全部在 Rust 侧（`b9x-protocol` + `b9x-jni`）完成，Kotlin 侧**不要**自行拼帧或改帧。

- 动态库：`libb9x_core.so`（`crate-type = ["cdylib", "rlib"]`，lib 名 `b9x_core`）。
- Kotlin：`System.loadLibrary("b9x_core")`。
- JNI 导出类：`com.cooler.overclock.core.B9xNativeCore`（`object` 或 `companion object` 均可，
  短名 JNI 绑定与静态/实例无关）。
- 支持 ABI：`arm64-v8a`（ELF64 AArch64）、`armeabi-v7a`（ELF32 ARM v7a），两者
  LOAD 段对齐均为 `0x4000`（16 KiB，满足 Android 15+ / targetSdk 35+）。
- 线程安全：内部为进程级 `Mutex<SessionManager>`，可在任意线程调用；但请不要在
  `onNotify`/`tickJson` 回调里做耗时操作（单次调用是毫秒级）。

---

## 1. Kotlin 声明与 JNI 函数签名

```kotlin
package com.cooler.overclock.core

object B9xNativeCore {
    init { System.loadLibrary("b9x_core") }

    external fun listAllModelsJson(): String
    external fun matchDeviceJson(btName: String, rssi: Int): String
    external fun createSession(modelCode: String, demoMode: Boolean): Long
    external fun destroySession(handle: Long)
    external fun setDemoModel(handle: Long, modelCode: String, powerTier: Int)
    external fun onConnected(handle: Long)
    external fun onDisconnected(handle: Long)
    external fun onNotify(handle: Long, bytes: ByteArray)
    external fun onWriteDone(handle: Long, status: Int)
    external fun sendActionJson(handle: Long, actionJson: String): String
    external fun tickJson(handle: Long, nowMs: Long): String
}
```

对应的 11 个导出符号（`llvm-readelf --dyn-syms` 已全部验证）：

| Kotlin 方法 | JNI 符号 | JNI 原型（Rust 侧） |
|---|---|---|
| `listAllModelsJson()` | `Java_com_cooler_overclock_core_B9xNativeCore_listAllModelsJson` | `(JClass) -> JString` |
| `matchDeviceJson(String, Int)` | `..._matchDeviceJson` | `(JClass, JString, jint) -> JString` |
| `createSession(String, Boolean)` | `..._createSession` | `(JClass, JString, jboolean) -> jlong` |
| `destroySession(Long)` | `..._destroySession` | `(JClass, jlong) -> void` |
| `setDemoModel(Long, String, Int)` | `..._setDemoModel` | `(JClass, jlong, JString, jint) -> void` |
| `onConnected(Long)` | `..._onConnected` | `(JClass, jlong) -> void` |
| `onDisconnected(Long)` | `..._onDisconnected` | `(JClass, jlong) -> void` |
| `onNotify(Long, ByteArray)` | `..._onNotify` | `(JClass, jlong, JByteArray) -> void` |
| `onWriteDone(Long, Int)` | `..._onWriteDone` | `(JClass, jlong, jint) -> void` |
| `sendActionJson(Long, String)` | `..._sendActionJson` | `(JClass, jlong, JString) -> JString` |
| `tickJson(Long, Long)` | `..._tickJson` | `(JClass, jlong, jlong) -> JString` |

说明：
- 若 Kotlin 声明为 `object` 的实例方法，JNI 第二个参数实际是 `jobject`；Rust 侧
  只接指针不使用，ABI 完全一致。
- JNI 内部错误/panic：workspace 根 `Cargo.toml` 的 release profile 为
  `panic = "abort"`，Rust 生产代码保证无可达 panic（主机单测覆盖全部契约路径），
  不会展开穿过 FFI 边界；正常业务错误一律以字符串返回，不抛异常。在调试/测试
  profile 下（unwind），panic 会被 `ThrowRuntimeExAndDefault` 转换为 Java
  `RuntimeException`。
- 句柄 `handle` 为 `i64 > 0`；无效/已销毁句柄：`destroySession`/`on*`/`setDemoModel`
  为无操作，`sendActionJson` 返回中文错误，`tickJson` 返回 `{"outboundHex":[],"snapshot":null}`。

---

## 2. 会话生命周期（Kotlin ↔ Rust 调用顺序）

```
createSession(modelCode, demoMode) -> handle
onConnected(handle)                     // GATT 就绪 / CCCD 已开（演示模式也调用）
loop 每 15ms（实际 Android 壳层即使用 15ms；20~50ms 亦可）:
    tickJson(handle, nowMs)             // 取 outboundHex 并推进状态机
    真实模式: 把 outboundHex 逐帧写入 FFE1
    GATT 回调: onNotify(handle, bytes)  // FFE4 通知原样传入（20 字节）
    GATT 回调: onWriteDone(handle, 0)   // 写成功传 0；失败传非 0 GATT status
sendActionJson(handle, actionJson) -> "" 或中文错误
onDisconnected(handle)                  // 链路断开
destroySession(handle)                  // 页面销毁
```

- **真实模式 `demoMode = false`**：`tickJson` 只把待发帧放入 `outboundHex`，不会自动
  视为写成功；Kotlin 必须把每帧写到 FFE1，并在 `onCharacteristicWrite` 里调用
  `onWriteDone(handle, status)`。串口队列 35 ms 间隔 / 100 ms 超时、多帧原子组
  重试都在 Rust 侧实现。
- **演示模式 `demoMode = true`**：每个会话同时持有 `B9xSession` + `b9x_protocol::Simulator`。
  `onConnected` 启动模拟器（把固件版本推送喂回会话）；`tickJson` 把队列里的 outbound
  帧送入模拟器并立即视为写成功，再把模拟器应答与 1 Hz 真实 `0x13` 状态帧（按当前
  型号布局解析）喂回 `B9xSession`。闭环完全真实：模式/预设/曲线/灯效/定时/冻结/
  温历史全部会体现在 snapshot 中。
  - `outboundHex` 在演示模式仍会返回（便于调试/日志），**Kotlin 不要写入 BLE**。
  - 演示模式下 Kotlin 无需调用 `onWriteDone`（调用了也是无害空操作）。
  - 演示会话默认供电档为 2（30 W），可用 `setDemoModel` 切换。
- `sendActionJson` 在未连接时返回 `"设备未连接"`；成功仅表示**已通过安全校验并进入
  队列**，实际帧在后续 `tickJson` 的 `outboundHex` 中出现。
- `onNotify` 传入原始通知字节（FFE4 的 20 字节；短帧也可以，解析失败会被静默忽略，
  不崩溃、不抛异常）。
- `tickJson` 的 `nowMs`：传入任意单调毫秒时钟（`SystemClock.elapsedRealtime()` 即可）。
  Rust 会在首次 tick（或 `setDemoModel` 重建后）以该值为原点把本地时间归零，
  因此 `nowMs` 很大（毫秒级 elapsed 甚至 epoch 毫秒）也没有性能问题。时钟回退会
  自动重新锚定，不会崩溃。
- `setDemoModel(handle, modelCode, powerTier)`：切换演示型号与供电档 `0=10W / 1=20W /
  2=30W`（其它值按 30W），立即重建 `B9xSession` + `Simulator`，保留连接状态（若切换
  前已连接，则重新排队该型号初始化序列并重放固件推送，本地时钟从 0 重新计时）；若
  `modelCode` 非法则无操作；若对真实会话调用会将其切换为演示会话。
- 断开/重连：`onDisconnected` 清空队列与每连接状态（status/led/curve/timed/tempHistory），
  保留 `firmware/mac/uuid`（与 `B9xSession` 行为一致）；再次 `onConnected` 重新发送
  该型号初始化序列。

---

## 3. 型号清单与扫描匹配

型号代码（`modelCode`，大小写不敏感解析；兼容官方 APK 的 `b5p` 别名，`b5p` → `b5pro`）：

| modelCode | 蓝牙广播名 `btName` | `displayName` | `shortName` | `family` |
|---|---|---|---|---|
| `b3` | `Flydigi Waspwing2 Pro` | 蜂翼 2 Pro | `B3` | `GroupA_B3` |
| `b5` | `Flydigi B5` | 飞智 B5 | `B5` | `GroupB_B5` |
| `b5pro` | `Flydigi B5Pro` | 飞智 B5 Pro | `B5 Pro` | `GroupB_B5` |
| `b5x` | `Flydigi B5X` | 飞智 B5X | `B5X` | `GroupB_B5` |
| `b6` | `Flydigi B6` | 飞智 B6 | `B6` | `GroupC_B6` |
| `b6x` | `Flydigi B6X` | 飞智 B6X | `B6X` | `GroupC_B6` |
| `b7` | `Flydigi B7` | 飞智 B7 | `B7` | `GroupD_B7` |
| `b7x` | `Flydigi B7X` | 飞智 B7X | `B7X` | `GroupD_B7` |
| `b8x` | `Flydigi B8X` | 飞智 B8X | `B8X` | `GroupE_B8_B9` |
| `b9x` | `Flydigi B9X` | 飞智 B9X | `B9X` | `GroupE_B8_B9` |

### `listAllModelsJson() -> String`

JSON 数组，固定 10 项（按上表顺序），每项：

```json
{"modelCode":"b9x","btName":"Flydigi B9X","displayName":"飞智 B9X","shortName":"B9X","family":"GroupE_B8_B9"}
```

### `matchDeviceJson(btName: String, rssi: Int) -> String`

- 对 10 个官方蓝牙名做**大小写不敏感精确匹配**，且要求 `rssi > -90`（严格大于；
  `-90` 及以下、未知名称均返回空串 `""`）。
- 命中返回与 `listAllModelsJson` 单项相同的对象 JSON：

```json
{"modelCode":"b9x","btName":"Flydigi B9X","displayName":"飞智 B9X","shortName":"B9X","family":"GroupE_B8_B9"}
```

### `createSession(modelCode: String, demoMode: Boolean) -> Long`

- 返回新句柄 `> 0`（进程内递增，从 1 开始）；`modelCode` 非法返回 `0`。
- 新建会话处于**未连接**状态；之后调用 `onConnected(handle)`。

---

## 4. `tickJson(handle, nowMs)` 返回契约

```json
{
  "outboundHex": ["A5A00000", "5100"],
  "snapshot": { ... }
}
```

- `outboundHex`：本次待写入 FFE1 的帧，**大写十六进制、无分隔符**（如 `A5A00000`）。
  每次最多 1 帧（35 ms 最小间隔；写完成回调或 100 ms 超时后才释放下一帧）。
  演示模式这些帧已喂给模拟器，Kotlin 不要重复写 BLE。
- `snapshot`：当前完整聚合状态（见 §5）。句柄无效时为 `null`。

### 4.1 `snapshot` 字段（顶层全部必有）

| 字段 | 类型 | 说明 |
|---|---|---|
| `modelCode` | string | 契约型号代码（`b5pro` / `b5x` 等，见 §3） |
| `shortName` | string | 短名：`B3` `B5` `B5 Pro` `B5X` `B6` `B6X` `B7` `B7X` `B8X` `B9X` |
| `displayName` | string | 中文产品名（如 `飞智 B9X`） |
| `variantName` | string | 变体名：`标准版` / B9X 昔涟 `B9X 昔涟定制款 吸风散热器` / EVA `B9X EVA 联名款` / 其它 `定制款 #N` / 联名款 `联名款 #N` |
| `demoMode` | bool | 是否演示闭环会话 |
| `connected` | bool | 链路是否已连接 |
| `firmware` | string | 固件版本（如 `0.3.0`；未收到为 `""`） |
| `mac` | string | 设备 MAC（`02:11:22:33:44:55`；未知 `""`） |
| `uuid` | string | 握手 10 字节十进制拼接 ID（未知 `""`） |
| `uuidBytes` | int[] | 握手 `A5 A0` 的 10 字节原始 UUID 字节（`[2..12]`，十进制拼接即 `uuid`）；未握手前为 `[]` |
| `hasStatus` | bool | 是否已收到并解析 `0x13` 状态帧 |
| `coldTempC` | number | 冷面温度 ℃（一位小数，如 `12.2`）；无状态 `0.0` |
| `hotTempC` | int | 热面温度 ℃（i8） |
| `fanRpm` | int | 实测风扇转速 RPM |
| `windSetpoint` | int | 风扇设定（RPM 或 B5 电压档 / B3 原始值） |
| `coldLevel` | int | 当前制冷设定（`cold_setpoint`） |
| `coldLevelOverclock` | int | 超频槽制冷档（B5/B5P/B5X status `[13]`、B6/B6X status `[13]`；其它型号或无状态为 `0`） |
| `windLevelOverclock` | int | 超频槽风扇设定（B5/B5P/B5X status `[12]`、B6/B6X `[12]*100+[19]`；其它型号或无状态为 `0`） |
| `coldOutput` | int | 实际制冷输出 |
| `coldIntensity` | string | 制冷强度中文标签：`弱` / `中` / `强` / `极强`；无状态 `""`（按型号阈值，见 `coldIntensityThresholds`） |
| `powerTier` | int | 供电档位原始码：`0`=10W，`1`=20W，`2`=30W；无状态 `0` |
| `powerTierMode` | string | 供电档上报方式：`none`（B3） / `overclockBool`（B5/B6 系） / `threeTier10_20_30W`（B7+） |
| `overclockUsable` | bool | 当前是否可超频（B5/B6 布尔；B7+ `powerTier != 0`；B3 `false`） |
| `runMode` | int | 运行模式原始码：`0` 智能 / `1` 手动·固定 / `2` 超频 / `3` 专家 / `4` 自由变频；无状态 `0` |
| `targetTemp` | int | 智能目标档位字节或专家目标温度（`0..20`） |
| `lightOn` | bool | 灯光总开关状态 |
| `ledEffect` | int | 当前灯效编号（如 `12`、`5`、`11`；无状态 `0`） |
| `ledEffectName` | string | 当前灯效中文名（如 `变频旋转`；未知/无状态 `""`） |
| `quickSwitchMode` | int | 快捷切换目标模式原始码（`0/1/4`；不支持型号通常 `0`） |
| `coldProtectionOn` | bool | 过冷保护开关（用户开关；冻结期间协议可能上报为 false） |
| `hotAlarm` | bool | 过热告警触发中 |
| `coldAlarm` | bool | 过冷告警触发中 |
| `freezeOn` | bool | 超频结冰体验（Freeze/OC）进行中 |
| `timedRunning` | bool | 定时关机运行中 |
| `timedRepeat` | bool | 定时间隔重复模式（`true` 重复 / `false` 单次） |
| `countdownRaw` | int | 定时倒计时原始值（分钟；`countdownInSeconds=true` 时为秒） |
| `countdownInSeconds` | bool | 倒计时是否为秒单位 |
| `ledConfig` | object \| null | 最近一次 `0x51` 回读的灯效配置；未读到为 `null` |
| `customCurve` | int[9] | 9 点自由变频曲线档位（`1..=8`）；未读到为 `[]`（仅 B9X 有） |
| `timedShutdown` | object \| null | 最近一次 `0x61` 回读的定时设置；未读到为 `null` |
| `tempHistory` | int[] | `0x40/41/42` 温度历史采样（i8 数值数组，未填充位为 0）；未请求/未完成前为 `[]`，完成后长度为设备在 `0x41` 中声明的任意样本数（如 180 / 540 / 1080） |
| `capabilities` | object | 当前型号（含固件门控）的完整能力矩阵，见 §5 |

`ledConfig` 对象：

```json
{
  "effect": 5,
  "effectName": "呼吸",
  "speed": 5,
  "speedLevel": "medium",
  "brightness": 80,
  "colorMode": 0,
  "colors": ["#3482FF", "#00C2FF"]
}
```

- `effect`：灯效编号；`effectName`：中文名。
- `speed`：协议速度字节；`speedLevel`：`slow` / `medium` / `fast` / `""`（无速度效果）。
- `brightness`：20–100；选择型灯效（`id=12` 变频旋转、`id=20` 赛博朋克）的零参数
  回传为 `0`。
- `colorMode`：仅律动（`id=19`）有意义：`1` 单色 / `2` 炫彩；其它效果 `0`。
- `colors`：`#RRGGBB` 大写数组（1–8 个）；选择型灯效零参数回传时可为 `[]`。

`timedShutdown` 对象：

```json
{ "repeat": false, "enabled": false, "minutes": 0, "hours": 0, "minute": 0 }
```

- `minutes` 为总分钟数（`hour*60+minute`），`hours` / `minute` 为拆分显示值。

---

## 5. `snapshot.capabilities` 完整能力矩阵（Kotlin 零硬编码）

`capabilities` 随型号 + 固件版本实时计算（例如 B8X 固件 `<0.3.1` 时 `supportsFreeze=false`，
`<0.5.0` 时灯效列表不含常亮）。所有字段始终存在，不支持时数值字段为 `null`、数组为空。

```json
{
  "modelCode": "b9x",
  "shortName": "B9X",
  "displayName": "飞智 B9X",
  "smartPresets": [
    {"index":0,"name":"静音","nameEn":"Silent","targetTemp":6,"wind":4000,"cold":145,"windOverclock":4000,"coldOverclock":145},
    {"index":1,"name":"极寒","nameEn":"Max","targetTemp":0,"wind":5500,"cold":175,"windOverclock":5500,"coldOverclock":175}
  ],
  "fixedPresets": [
    {"index":0,"name":"节能","nameEn":"Energy saving","cold":145,"wind":4000},
    {"index":1,"name":"强劲","nameEn":"Strong","cold":155,"wind":4500},
    {"index":2,"name":"极强","nameEn":"Max","cold":175,"wind":5700}
  ],
  "coldPresets": [145, 155, 175],
  "modeTabs": ["智能", "固定", "自由", "专家"],
  "modeTabRunModes": [0, 1, 4, 3],
  "fanMin": 4000,
  "fanMax": 5700,
  "fanStep": 100,
  "fanSlider": true,
  "fixedSupported": true,
  "voltageSemantics": false,
  "fixedIsOverclock": false,
  "supportsOverclockMode": true,
  "regularCold": 92,
  "overclockCold": null,
  "overclockWind": null,
  "overclockColdValues": [],
  "fixedDescription": "B9X 固定 mode 1 三档预设：145/4000、155/4500、175/5700（Flutter 两槽同值）",
  "expertTargetMin": 0,
  "expertTargetMax": 20,
  "expertWindMin": 4000,
  "expertWindMax": 5500,
  "expertColdMax": 184,
  "supportsSmart": true,
  "supportsCustomCurve": true,
  "customCurvePoints": 9,
  "supportsExpert": true,
  "supportsQuickSwitch": true,
  "supportsTimedShutdown": true,
  "supportsFreeze": true,
  "supportsProtectionSwitch": true,
  "supportsProtectionAlerts": true,
  "supportsLedSwitch": true,
  "supportsTempHistory": true,
  "supportsExperimentalMode": true,
  "supportsExperimentalSet": false,
  "powerTierMode": "threeTier10_20_30W",
  "ledCapability": "fullEffects",
  "ledConfigurable": true,
  "ledEditableColors": true,
  "ledSmartControlDynamic": true,
  "ledAlwaysOnMinFirmware": null,
  "ledEffectsForCurrentMode": [
    {"id":12,"name":"变频旋转","minColors":0,"maxColors":0,"supportsSpeed":false,"supportsColorMode":false,"editableColors":false},
    {"id":3,"name":"流光","minColors":1,"maxColors":1,"supportsSpeed":true,"supportsColorMode":false,"editableColors":false},
    {"id":6,"name":"渐变","minColors":2,"maxColors":8,"supportsSpeed":true,"supportsColorMode":false,"editableColors":true}
  ],
  "coldIntensityThresholds": {
    "weakMax": 145, "mediumMax": 155, "strongMax": 175,
    "weakInclusive": false, "mediumInclusive": false
  }
}
```

字段说明（按型号差异）：

- `smartPresets[]`：`index` 即 `setSmartPreset.index`；`name` 中文名 / `nameEn` 英文名；
  `targetTemp` / `wind` / `cold` 常规槽；`windOverclock` / `coldOverclock` 超频槽。
  B3 为空数组；B5/B5Pro/B5X 3 个；B6/B6X/B7/B7X/B9X 2 个；B8X 3 个。
- `fixedPresets[]`：`index` 即 `setFixedPreset.index`；`wind` 可为 `null`（B7 固定预设
  只切冷量，风速单独用滑块）。B5/B6 系为空；B7/B7X 4 个；B8X/B9X 3 个。
- `modeTabs`：模式页 Tab 文案（中文，可直接显示）：
  - B3：`["风扇"]`
  - B5/B5Pro/B5X：`["智能","手动","超频"]`
  - B6/B6X：`["智能","固定"]`
  - B7/B7X/B8X：`["智能","固定","专家"]`
  - B9X：`["智能","固定","自由","专家"]`
- `modeTabRunModes`：与 `modeTabs` 一一对应的运行模式原始码
  （B3 固定用 `[0]`；B6 固定/超频合并到 `1`；B9X 为 `[0,1,4,3]`）。
  `runMode` → Tab 索引映射：B3 恒 0；B5 系 `2→2` 其余非 Smart→1；B6 系 非 Smart→1；
  B7/B8X `0→0, 3→2, 其余→1`；B9X `0→0, 4→2, 3→3, 其余→1`。
- `fanMin` / `fanMax` / `fanStep`：风扇滑块范围与步进（B3 120–255/1，B5 57–115/1，
  B6/B7 4500–5500/100，B8X/B9X 4000–5700/100）。
- `fanSlider` / `fixedSupported` / `voltageSemantics` / `fixedIsOverclock` /
  `supportsOverclockMode`：固定模式描述（B5/B5Pro/B5X `voltageSemantics=true`，
  B6/B6X `fixedIsOverclock=true`，B3 `fixedSupported=false`）。
- `regularCold`：B8X/B9X 固定模式常规槽冷量（92）；其他为 `null`。
- `overclockCold` / `overclockWind`：B5（173/134）、B6（178/null）等默认超频值；其余 `null`。
- `overclockColdValues`：B5 `[134,153,173]`、B6 `[178,200]`，其余 `[]`。
- `expertTargetMin/Max`、`expertWindMin/Max`、`expertColdMax`：专家模式范围；
  不支持专家时为 `null`（`supportsExpert=false`）。
- `supports*`：全部为布尔，供 UI 动态显隐控件（B8X 的 `supportsFreeze` 等已固件门控）。
- `powerTierMode`：`none` / `overclockBool` / `threeTier10_20_30W`。
- `ledCapability`：`none` / `switchOnly` / `effectsNoColor` / `fullEffects`。
- `ledEditableColors`：是否允许编辑颜色（B6/B7 为 `false`，B6X/B7X/B8X/B9X 为 `true`）。
- `ledAlwaysOnMinFirmware`：B8X 为 `"0.5.0"`，其余 `null`。
- `ledEffectsForCurrentMode[]`：**按当前运行模式**返回（`0x0C` 变频旋转仅在智能/专家
  模式出现；B8X 常亮受固件门控）：
  - `id`：灯效编号（传给 `setLedConfig.effect` / `setLedEffectOnly.effect`）
  - `name`：中文名
  - `minColors` / `maxColors`：可编辑颜色数上下限；选择型灯效（`id=12` 变频旋转、
    `id=20` 赛博朋克）为 `0 / 0`（只能 `setLedEffectOnly`，不能 `setLedConfig`）
  - `supportsSpeed`：是否吃 `speed` 字段
  - `supportsColorMode`：是否吃 `colorMode` 字段（仅律动 `id=19` 为 true）
  - `editableColors`：是否允许用户改色（`false` 时 UI 不显示颜色编辑）
- `coldIntensityThresholds`：实际制冷输出（`coldOutput`）分级阈值
  （B8X/B9X：`<145` 弱、`<155` 中、`<175` 强、`>=175` 极强；其余型号 B7 阈值）。

---

## 6. `sendActionJson(handle, actionJson)` 动作契约

- 入参：JSON 对象字符串，必须含 `"type"`；字段名区分大小写。
- 返回：`""` 表示**已通过校验并入队**（帧会在后续 `tickJson.outboundHex` 中出现）；
  非空字符串为**中文错误原因**（如 `"设备未连接"`、`"缺少必需字段：index"`、
  `"操作被协议安全校验拒绝：..."`、`"灯效配置无效：..."` 等）。
- 所有动作都走 `b9x-protocol` 的模型白名单、按型号/固件能力校验与范围校验；
  Kotlin 不应绕过这些函数直接写帧。
- 若校验失败，不会向队列放入任何帧。

### 6.1 动作总表

| `type` | 字段 | 适用型号 / 说明 |
|---|---|---|
| `setSmartPreset` | `index: int` | 取 `capabilities.smartPresets[index]`；B3 不支持 |
| `setFixedPreset` | `index: int` | B8X/B9X 取 `fixedPresets`（3 档）；B7/B7X 取 `fixedPresets`（4 档，只设冷量）；B5/B6 系不支持 |
| `setFixedManual` | `cold: int`, `wind: int` | B9X/B8X：`20 01` 自定义固定（两槽同值）；B7/B7X：固定冷量预设+风速；B5/B5Pro/B5X：手动模式（`cold` 必须 115，`wind` 57–115）；B6/B6X：手动模式（`cold` 必须 125，`wind` 4500–5500）；B3 不支持 |
| `setB3Fan` | `level: int` | 仅 B3，120–255（`11 <level>`） |
| `setB5Manual` | `wind: int` | 仅 B5/B5Pro/B5X，`wind` 57–115（`22 73 <wind>`；制冷固定 115） |
| `setB5Overclock` | `cold?: int`（可选，缺省/`null` 用 `capabilities.overclockCold`，即 173） | 仅 B5/B5Pro/B5X（`23 AD 86` 或 `23 <cold> <wind>`；默认冷 173 / 风 134）；`cold` 必须在 `capabilities.overclockColdValues`（`[134,153,173]`）中，非法值返回中文错误 |
| `setB6Overclock` | `wind: int`, `overclock?: bool`（默认 `true`） | 仅 B6/B6X；`overclock=true` 发 `23`（`wind >= 5500` 用冷 200，否则 178），`overclock=false` 发 `22` 手动（冷 125）；`wind` 4500–5500 |
| `setCustomCurve` | `levels: int[9]` | 仅 B9X；9 个档位均在 `1..=8`（`20 04 <L1..L9>`，同时进入自由变频模式） |
| `setExpert` | `target: int`, `wind: int`, `cold?: int` | 仅 B7/B7X/B8X/B9X；范围取 `capabilities.expert*`。B9X `cold` 可自定义 `1..=184`（省略/等于 184 走标准专家帧，小于 184 发自定义冷上限）；B7/B7X `cold_max=199`、B8X `cold_max=175`（`cold` 若提供必须等于该值）；B7 `target` 6–16、`wind` 4500–5500；B8X `target` 1–20、`wind` 4000–5500；B9X `target` 0–20、`wind` 4000–5500 |
| `setQuickSwitch` | `mode: int` | 仅 B7/B7X/B8X/B9X；`mode` 只能为 `0`（智能）/ `1`（固定）/ `4`（自由）（`21 <mode>`）；B5/B6 的 `0x21` 是智能预设，禁止当快捷切换 |
| `setFreeze` | `enabled: bool` | 仅 B8X（固件 ≥0.3.1）/ B9X；开启前要求 `capabilities.supportsFreeze=true` 且最新状态为 30W（否则中文错误）；关闭始终允许（型号仍需支持） |
| `setLightPower` | `enabled: bool` | 全型号（`10 FF` / `10 00`） |
| `setLedConfig` | `effect: int`, `speed?: "slow"\|"medium"\|"fast"\|int`, `brightness: int`, `colors: string[]`, `colorMode?: int` | 仅 `ledCapability != switchOnly` 的型号；`effect` 必须在该型号/固件支持范围内；`colors` 为 `#RRGGBB` 字符串数组，数量需符合该灯效 `minColors..maxColors`；`brightness` 20–100；`speed` 省略时用该灯效默认中速（无速度灯效为 0）；**`colorMode` 仅律动（`id=19`）生效（1/2，默认 1），其它灯效一律按 0 写入（传入 1 也会被规范化为 0）**；成功入队 `0x50` 一或两帧 + `51 <effect>` 回读（原子组） |
| `setLedEffectOnly` | `effect: int` | 仅 `ledCapability != switchOnly` 的型号；校能力后入队原子组 `0x50 <effect> 00..00 <sum>` + 紧跟 `51 <effect>` 回读；选择型灯效（`id=12`、`id=20`）只能用本动作，赛博朋克官方同样只发 `50 14 00..00 64` + `51 14` |
| `setTimedShutdown` | `enabled: bool`, `repeat?: bool`（默认 `false`）, `minutes?: int`（默认 0） | 仅 B8X/B9X；`enabled=true` 时 `minutes` 需 `1..=1439`，`enabled=false` 允许任意 `0..=1439` |
| `setColdProtection` | `enabled: bool` | 仅 B6/B6X/B7/B7X/B8X/B9X（`32 00 01` / `32 00 00`）；B3/B5 系不支持 |
| `requestRefresh` | 无 | 全型号；入队握手 + 查询 MAC + 查询定时（`A5A00000`、`2400`、`61`） |
| `requestCurve` | 无 | 仅 B9X（`22 04`） |
| `requestTempHistory` | 无 | 全型号（`40 00`）；应答经 `onNotify`/模拟器喂回后体现在 `snapshot.tempHistory` |
| `requestLedSync` | 无 | 仅支持 `0x51` 的型号（B6 及以上）；入队 `51 00` |

### 6.2 示例

```json
{"type":"setSmartPreset","index":0}
{"type":"setFixedPreset","index":0}
{"type":"setFixedManual","cold":155,"wind":4500}
{"type":"setB3Fan","level":200}
{"type":"setB5Manual","wind":95}
{"type":"setB5Overclock"}
{"type":"setB6Overclock","wind":5500,"overclock":true}
{"type":"setCustomCurve","levels":[5,5,5,6,7,8,8,8,8]}
{"type":"setExpert","target":6,"wind":5000,"cold":184}
{"type":"setQuickSwitch","mode":1}
{"type":"setFreeze","enabled":true}
{"type":"setLightPower","enabled":true}
{"type":"setLedConfig","effect":5,"speed":"medium","brightness":80,"colors":["#3482FF","#00C2FF"],"colorMode":1}
{"type":"setLedEffectOnly","effect":12}
{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":90}
{"type":"setColdProtection","enabled":true}
{"type":"requestRefresh"}
{"type":"requestCurve"}
{"type":"requestTempHistory"}
{"type":"requestLedSync"}
```

### 6.3 常见拒绝原因（均为中文）

- `设备未连接`：会话尚未 `onConnected` 或已断开。
- `会话不存在`：句柄无效/已销毁。
- `动作 JSON 解析失败：...` / `动作 JSON 必须是一个对象` / `缺少操作类型字段：type`。
- `缺少必需字段：xxx` / `字段 xxx 必须是整数|布尔值...` / `字段 xxx 超出...范围`。
- `智能预设索引无效` / `没有索引为 N 的智能预设` / `不支持固定预设`。
- `曲线必须包含 9 个档位` / `曲线档位无效：...`。
- `专家目标温度 ... 超出范围 ...` / `专家风速上限 ... 超出范围 ...` / `专家制冷上限 ... 超出范围 ...`。
- `快捷切换模式值无效：...` / `当前型号或固件不支持超频结冰体验...` / `超频结冰体验需要 30W PD 供电...`。
- `未知的灯效编号` / `灯效配置无效：...` / `颜色格式无效：...` / `无效的速度档位：...`。
- `操作被协议安全校验拒绝：...`：`b9x-protocol` 的型号白名单/能力/值域最终校验失败（包括把
  B3/B5/B6 专用命令发到其它型号、B8X 旧固件 Freeze/常亮、定时超限等）。

---

## 7. 验证与产物

- Windows 主机单测：`cargo +stable-x86_64-pc-windows-gnu test -p b9x-jni`
  （覆盖 10 型号演示闭环、全部 20 种 actionJson、安全拒绝、snapshot/capabilities 完整性）。
- Android release 产物：
  - `target/aarch64-linux-android/release/libb9x_core.so`（arm64-v8a，LOAD align `0x4000`）
  - `target/armv7-linux-androideabi/release/libb9x_core.so`（armeabi-v7a，LOAD align `0x4000`）
- 两个 `.so` 的 `.dynsym` 均导出上表全部 11 个 `Java_com_cooler_overclock_core_B9xNativeCore_*`
  符号，无多余 Rust 导出符号（仅 JNI 导出 + libc 导入）。
- `build.rs` 在 Android 目标强制 `-Wl,-z,max-page-size=16384`，并用
  `-Wl,--undefined=<symbol>` 固定 11 个 JNI 符号，防止 release LTO / `--gc-sections` 裁剪。
