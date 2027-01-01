# 飞智散热器全系协议与能力矩阵（APK 7.2.11.2 只读提取）

> 分析对象：飞智游戏厅 7.2.11.2（`com.fdg.flashplay.farsee`）只读反编译源码。
> 本文只做只读提取，不修改任何源码；B9X 的完整协议细节见 [protocol.md](protocol.md)，B9X 能力见 [capabilities.md](capabilities.md)。
> 源码路径均相对于反编译源码根目录，下文简写：

| 简写 | 文件 |
|---|---|
| `CTRL` | `com/flydigi/sdk/waspwing/WaspWingDataInteractionController.java` |
| `MGR` | `com/flydigi/sdk/waspwing/WaspWingManager.java` |
| `INFO` | `com/flydigi/sdk/waspwing/WaspWingInfo.java` |
| `NAME` | `com/flydigi/sdk/waspwing/BluetoothName.java` |
| `CODE` | `com/flydigi/sdk/waspwing/DeviceCode.java` |
| `M0` | `com/flydigi/sdk/bluetooth/m0.java` |
| `WU` / `ODN` | `wu/l.java` / `od/n.java` |
| `IB` / `IBC` | `ib/b.java` / `ib/c.java` |
| `DF` | `com/flydigi/device_manager/ui/detail/waspwing/DetailFragment.java`（B3/B5/B5P） |
| `WSS` | `com/flydigi/device_manager/ui/detail/waspwing/WindSpeedSwitchItem.java` |
| `B6F/B7F/B8F/B9F` | `.../waspwing/b6/B6DetailFragment.java` 等 |
| `B6R/B7R/B8R/B9R` | `.../waspwing/b6/RunModeItem.java` 等 |
| `LED` | `.../waspwing/led/LedActivity.java` |
| `RMS` | `.../waspwing/runmode/RunModeSelectionActivity.java` |
| `STAT` | `.../waspwing/statistics/StatisticsActivity.java` |
| `MH` | `com/flydigi/sdk/waspwing/flutter/WaspwingMethodHandler.java` |
| `DACT` | `com/flydigi/device_manager/ui/detail/DetailActivity.java` |

---

## 1. 型号清单（APK 实际支持的散热器）

### 1.1 蓝牙名 / deviceCode / GATT / UI 入口

`BluetoothName.BLUETOOTH_NAME_LIST`（`NAME:41`）共 10 个蓝牙名；`DeviceCode.getDeviceCodeFromBtName`（`CODE:43-69`）映射为 9 个 deviceCode（`B5Pro`、`B5X` 共用 `b5p`）：

| # | 产品显示名 | 精确蓝牙广播名 | deviceCode | GATT UUID | 旧 UI 入口（`DACT:133`） | 状态帧解析分支（`CTRL`） |
|---|---|---|---|---|---|---|
| 1 | 蜂翼 2 Pro（B3） | `Flydigi Waspwing2 Pro`（`NAME:10`） | `b3`（`CODE:10`, 映射 `:49`） | FFE0/FFE1/FFE4 | `DetailFragment` | B3（`:339-350`） |
| 2 | B5 | `Flydigi B5`（`NAME:13`） | `b5`（`CODE:13`, 映射 `:53`） | FFE0/FFE1/FFE4 | `DetailFragment` | B5/B5P（`:352-356`, `:438-466`） |
| 3 | B5Pro（B5 Pro） | `Flydigi B5Pro`（`NAME:16`） | `b5p`（`CODE:16`, 映射 `:51`） | FFE0/FFE1/FFE4 | `DetailFragment` | B5/B5P（`:352-356`, `:438-466`） |
| 4 | B5X | `Flydigi B5X`（`NAME:19`） | `b5p`（映射 `:59`） | FFE0/FFE1/FFE4 | `DetailFragment` | B5/B5P（同上） |
| 5 | B6 | `Flydigi B6`（`NAME:22`） | `b6`（`CODE:19`, 映射 `:55`） | FFE0/FFE1/FFE4 | `b6.B6DetailFragment` | B6/B6X（`:357-361`, `:412-435`） |
| 6 | B6X（含航海王/崩坏3联名） | `Flydigi B6X`（`NAME:25`） | `b6x`（`CODE:22`, 映射 `:61`） | FFE0/FFE1/FFE4 | `b6.B6DetailFragment` | B6/B6X（同上） |
| 7 | B7 | `Flydigi B7`（`NAME:28`） | `b7`（`CODE:25`, 映射 `:57`） | FFE0/FFE1/FFE4 | `b7.B7DetailFragment` | B7/B7X/B8X/B9X（`:362-370`, `:371-409`） |
| 8 | B7X（崩坏3/EVA/镜流/甘雨联名） | `Flydigi B7X`（`NAME:31`） | `b7x`（`CODE:28`, 映射 `:63`） | FFE0/FFE1/FFE4 | `b7.B7DetailFragment` | B7/B7X/B8X/B9X（同上） |
| 9 | B8X（含 EVA/丹恒·饮月/PANDAER 联名） | `Flydigi B8X`（`NAME:34`） | `b8x`（`CODE:31`, 映射 `:65`） | FFE0/FFE1/FFE4 | `b8.B8DetailFragment` | B7/B7X/B8X/B9X（同上） |
| 10 | B9X（含昔涟/EVA 联名） | `Flydigi B9X`（`NAME:37`） | `b9x`（`CODE:34`, 映射 `:67`） | FFE0/FFE1/FFE4 | `WaspwingDetailFragment`（Flutter `/waspwing/detail`） | B7/B7X/B8X/B9X（同上） |

- **所有型号 GATT 完全一致**：`CTRL` 构造函数（`:26-44`）无条件固定 Service `0000ffe0-…`、Write `0000ffe1-…`、Read/Notify `0000ffe4-…`、CCCD `00002902-…`，**没有任何按型号切换的特例**；`M0:497-540` 统一在服务发现后对 FFE4 写 CCCD `01 00`，`M0:592-674` 统一写 FFE1。扫描只按蓝牙名白名单 + RSSI > -90 过滤（`MGR:13`, `:159-178`），App 不按 Service UUID 过滤。
- 产品文案/联名变体：`res/values-zh/strings.xml:717-731`（`device_name_b3/b6x/b7x/b8x/b9x_*`）；`assets/flutter_assets/packages/waspwing/assets/translations/zh.json` 中的 `device_name_*`、`device_slogan_*`。
- 变体编号来自状态帧 [1] `ipType`（`CTRL:371-372`、`:412`）：B9X 为 0 标准 / 10 昔涟定制款 / 11 EVA 联名款；B6X/B7X/B8X 另有 ipType 联名款式（对应资源 `device_bg_b6x_*/b7x_*/b8x_*/b9x_*`）。

### 1.2 APK 中**不存在**的型号（明确排除）

对整包 APK（5 个 dex、所有 `.so`、`resources.arsc`、全部 `assets/` 包括 flutter_assets 翻译/图片）做原始字符串检索，**均未出现**：

- `B6 Lite` / `B6Lite` / `b6lite` / `b6_lite`；`BS1`、`BS2`、`BS3`、`BS2 Pro`、`BS3 Pro`、`Flydigi BS*`；
- `Flydigi B8`、`Flydigi B9`（非 X）、`B8 Pro`、`B9 Pro`：仅有 `Flydigi B8X`、`Flydigi B9X`（见 `NAME:34,37`）。
- `assets/product_list.json`（`assets/flutter_assets/assets/product_list.json`，旧版 `version:0`）与 `assets/product_list.json`（`version:134`）只列手柄/键鼠/耳机（黄蜂、Wee、八爪鱼、木蝎、银狐等），**完全不包含任何散热器型号**，不是散热器清单来源。
- 结论：本 APK 的飞智**散热器**支持面就是上表 10 个蓝牙名 / 9 个 deviceCode；BS1/BS2/BS3/BS3 Pro 属飞智 PC 空间站另一条产品线/另一套协议（本 APK 无 `FEE7/FEA1/FEA2` 等），B6 Lite、B8、B9 不在本版本支持范围。`DeviceCode.DEVICE_CODE_ALL = "all"`（`CODE:7`）只是未匹配时的兜底值。

---

## 2. `0x13` 状态帧：按型号群组的分支解析

入口 `CTRL:328-474`；第 0 字节 `0x13`（=19）进入（`CTRL:337-339`）。设备通知固定 20 字节，尾部为残留（见 protocol.md），各分支只读自己用到的下标。

### 2.1 群组 A：B3（`b3`）— `CTRL:339-350`

| 偏移 | 字段 | 解析 | 含义 |
|---|---|---|---|
| [0] | opcode | `== 0x13` | 状态帧 |
| [1] | 温度符号 | `value[1] == 0` → 负；否则正 | 符号标志 |
| [2] | `temperature` | `value[1]==0 ? -value[2] : value[2]` | 冷面温度整数（**无小数位**，`temperatureDecimal` 保持 0） |
| [6] | `windLevel` | `value[6] & 0xFF` | 风扇档位（0–255 原始值） |
| [7] | `coldLevel` | `value[7] & 0xFF` | 制冷档位（0–255 原始值） |
| [8] | `lightState` | `value[8] == 1` | 灯亮（注意是 `==1`，不是 `==0xFF`） |

- 固定 `runMode = 1`（`:349`）；不解析 ipType/目标温/转速/保护/LED 类型等；有效长度 ≥ 9。
- 旧 UI（`DF:176-247`）只用 `getReadableTemperature()`（`INFO:596-601`，`"%d.%d"`，小数固定 0）和 windLevel；无模式、无 LED 效果页、无保护/定时/快捷切换。

### 2.2 群组 B：B5 / B5P / B5X（`b5`、`b5p`）— `CTRL:352-356` + `:438-466`

| 偏移 | 字段 | 解析 | 含义 |
|---|---|---|---|
| [1] | 温度符号 | `value[1] == 0` → 负 | 符号标志 |
| [2] | `temperature` | `value[1]==0 ? -value[2] : value[2]` | 冷面温度整数 |
| [3] | `temperatureDecimal` | `value[3] & 0xFF` | 小数位（0.1℃，与整数组合方式见 §2.6） |
| [4] | `runMode` | `value[4] & 0xFF` | 0 Smart / 1 手动 / 2 超频 |
| [5] | `overClockUsable` | `(value[5] & 0xFF) == 0xFF` | 是否可超频（布尔，无 10/20/30W 分档） |
| [6] | `windLevel` | `value[6] & 0xFF` | 风扇档（常规档） |
| [7] | `coldLevel` | `value[7] & 0xFF` | 制冷档（常规档） |
| [8] | `lightState` | `(value[8] & 0xFF) == 0xFF` | 灯亮 |
| [9] | `targetTemperature` | `value[9] & 0xFF` | 智能模式目标温档（18/16） |
| [10][11] | `speed` | **小端** `((value[11]&0xFF)<<8) + (value[10]&0xFF)` | 转速（需 len > 10，`CTRL:451-453`） |
| [12] | `windLevelOverclock` | `value[12] & 0xFF` | 超频风扇档（需 len > 12，`:454-456`） |
| [13] | `coldLevelOverclock` | `value[13] & 0xFF` | 超频制冷档（需 len > 13，`:457-459`） |
| [14] | `windRunLevel` | `value[14] & 0xFF` | 风扇实际输出（需 len > 14，`:460-462`） |
| [15] | `coldRunLevel` | `value[15] & 0xFF` | 制冷实际输出（需 len > 15，`:463-465`） |

- 有效长度：基础 10 字节（[0]–[9]）；扩展字段按 `len > 10/12/13/14/15` 条件解析（`CTRL:451-465`）。
- 档位换算（`INFO:582-585`, `:604-607`）：B5 系列是电压语义档位——`getReadableCold`：`0→"--", 19→1.5V, 38→2.0V, 57→2.5V, 77→3.0V, 95→3.5V, 115→4.0V, 134→4.5V, 153→5.0V, 173→5.5V`；`getReadableWind`：`57→2.5V, 77→3.0V, 95→3.5V, 115→4.0V, 134→4.5V`；其他数值原样显示。

### 2.3 群组 C：B6 / B6X（`b6`、`b6x`）— `CTRL:357-361` + `:412-435`

| 偏移 | 字段 | 解析 | 含义 |
|---|---|---|---|
| [1] | `ipType` | `value[1] & 0xFF` | 变体/联名编号 |
| [2] | `temperature` | `value[2]`（Java 有符号 byte） | 冷面温度整数 |
| [3] | `temperatureDecimal` | `value[3] & 0xFF` | 小数位 |
| [4] | `runMode` 原始值 | `v = value[4] & 0xFF`；若 `v==3` → `modeCustom=1` 且 `runMode=0`，否则 `runMode=v` | 0 Smart / 1 手动 / 2 固定功率(超频)；`3` 被折叠成“Smart + modeCustom=1”（`:414-421`） |
| [5] | `overClockUsable` | `(value[5] & 0xFF) == 0xFF` | 是否可超频（布尔） |
| [6] + [18] | `windLevel` | `value[6]*100 + (value[18] & 0xFF)` | 常规风扇设定（4500–5500） |
| [7] | `coldLevel` | `value[7] & 0xFF` | 常规制冷设定（125） |
| [8] | `lightState` | `(value[8] & 0xFF) == 0xFF` | 灯亮 |
| [9] | `targetTemperature` | `value[9] & 0xFF` | Smart 子预设：12=静音 / 8=极寒 |
| [11] + [10] | `speed` | `value[11]*100 + (value[10] & 0xFF)` | 实测风扇转速（高位在 [11]，低位在 [10]，**字节顺序特殊** `:427`） |
| [12] + [19] | `windLevelOverclock` | `value[12]*100 + (value[19] & 0xFF)` | 超频风扇设定（低位在 [19]，`:428`） |
| [13] | `coldLevelOverclock` | `value[13] & 0xFF` | 超频制冷设定（178 / 200） |
| [14] | `windRunLevel` | `value[14] & 0xFF` | 风扇实际输出 |
| [15] | `coldRunLevel` | `value[15] & 0xFF` | 制冷实际输出 |
| [16] | `hotSurfaceTemperature` | `value[16]` | 热面温度（i8，℃） |
| [17] 低 4 位 | `coldProtection` | `(value[17] & 0x0F) == 1` | 过冷保护用户开关（1=开） |
| [17] 高 4 位 | 保护告警 | `((value[17]&0xFF)>>4) == 1` → `hotProtectionEnabled=true`；`== 2` → `coldProtectionEnabled=true` | 高半字节为保护告警枚举：1=过热告警，2=过冷告警（`CTRL:433-435`） |

- **必须按 20 字节解析**（用到 [18]、[19]）；无 ledType / quickSwitch / 定时 / 冻结字段（LED 类型通过 `51` 查询获得，`B6F:352` 在 `ledData==null` 时 `requestLedColor(0)`）。
- 旧 UI 的 B6 状态 UI 不显示热面数值（`STAT:44-49` 只对 B8X/B9X 显示过热/正常，其余显示 `hotSurfaceTemperature` ℃）；B6 状态日志显示 `runMode 2 → 固定功率`（`B6F:897-902`）。

### 2.4 群组 D：B7 / B7X（`b7`、`b7x`）— `CTRL:362-370` + `:371-409`（公共分支的子集）

B7/B7X 与 B8X/B9X 共用 `:371-409` 的 20 字节布局；区别在于 **`:393-400` 的定时/冻结/bit1/timeCountdown 块只在 B8X/B9X 执行**：

| 偏移 | 字段 | 解析 |
|---|---|---|
| [1] | `ipType` | `value[1] & 0xFF` |
| [2] 高 4 位 | `runMode` | `(value[2] & 0xFF) >> 4`（0 Smart / 1 固定 / 2 / 3 专家） |
| [2] 低 4 位 | `overClockUsableLevel` | `value[2] & 0x0F`；`overClockUsable = level != 0`（0/1/2） |
| [3] | `coldLevel` | `value[3] & 0xFF`（**当前生效值**；104/149/155/199） |
| [4][5] | `windLevel` | `value[4]*100 + (value[5] & 0xFF)`（当前生效值 4500–5500） |
| [6] | `targetTemperature` | `value[6] & 0xFF`（Smart: 10/6；专家模式 6–16） |
| [7] | `temperature` | 有符号 byte（冷面温度整数） |
| [8] | `temperatureDecimal` | `value[8] & 0xFF` |
| [9] | `hotSurfaceTemperature` | `value[9]`（i8，℃） |
| [10] | `coldRunLevel` | `value[10] & 0xFF`（实际制冷输出） |
| [11] | `windRunLevel` | `value[11] & 0xFF`（风扇驱动/输出） |
| [12][13] | `speed` | `value[12]*100 + (value[13] & 0xFF)`（实测 RPM） |
| [14] | `lightState` | `(value[14] & 0xFF) == 0xFF` |
| [15] | `ledType` | `value[15] & 0xFF` |
| [16] | `quickSwitchRunMode` | `value[16] & 0xFF` |
| [17] bit0 | `coldProtection` | `(value[17] & 1) == 1` |
| [17] bit4 | `hotProtectionEnabled` | `((value[17] >> 4) & 1) == 1`（过热告警触发） |
| [17] bit5 | `coldProtectionEnabled` | `((value[17] >> 5) & 1) == 1`（过冷告警触发） |
| [17] bit1/2/3/6/7, [18][19] | 定时/冻结/bit1 | **B7/B7X 不解析**（保持默认；最小有效长度 18 字节） |

- 与 B8X/B9X 的分支判断：`CTRL:393` `if (deviceCode == "b8x" || deviceCode == "b9x") { ... }`。
- 旧 UI 的 `getColdLevel()` / `getWindLevel()` 直接取当前生效值；`coldLevelOverclock`/`windLevelOverclock` 在该分支**不会被状态帧写入**（仍为默认 0），不要用 `getRealColdLevel()`（`INFO:609-611`）判断 B7+ 的当前值。

### 2.5 群组 E：B8X / B9X（`b8x`、`b9x`）— `CTRL:362-370` + `:371-409`

字段与 §2.4 完全相同，另加 `:393-400`：

| 偏移 | 字段 | 解析 | 含义 |
|---|---|---|---|
| [17] bit1 | `runningInMaxLevel` | `((value[17] >> 1) & 1) == 1` | “以最大档运行”（语义未明，B9X 抓包常态为 1） |
| [17] bit2 | `timedShutdownMode` | `((value[17] >> 2) & 1) == 1` | 0=仅本次，1=重复 |
| [17] bit3 | `timedShutdownRunning` | `((value[17] >> 3) & 1) == 1` | 定时关机运行中 |
| [17] bit6 | `timedCountdownInMinute` | `((value[17] >> 6) & 1) == 1` | 倒计时显示模式标志 |
| [17] bit7 | `freezeModeEnabled` | `((value[17] >> 7) & 1) == 1` | 超频体验（Freeze/OC）进行中 |
| [18][19] | `timeCountdown` | `((value[18]&0xFF) << 8) + (value[19]&0xFF)` | 定时剩余（大端；正常为剩余分钟） |

- 20 字节完整；B9X 另可携带 B9X 特有的 `runModeCustomLevels`（由 `22 04` 单独读取，不在 0x13 内）。
- 解析后公共处理（`CTRL:401-409`）：若 `runMode` 或 `ledType` 变化 → 发 `51 00` 刷新 LED；若 `runMode` 变化且（B9X 且新模式为 4 或自定义档位为空）→ 自动发 `22 04` 读曲线。

### 2.6 温度与档位换算汇总

| 群组 | 温度符号/负数规则 | 小数位 | 旧 UI 显示 | 制冷/风扇档位体系 | 低档/中档/高档映射 |
|---|---|---|---|---|---|
| B3 | `[1]==0` → `-value[2]` | 无 | `"%d.%d"`（`.0`） | 原始 0–255；UI 滑块风扇 120–255（`WSS:199-232`）；冷量仅 SDK 0x12（clamp 120–255，`MGR:663-678`） | 无（数值直接） |
| B5/B5P | `[1]==0` → 负 | `[3]` | `"%d.%d"` | 电压档（§2.2；`INFO:582-585,604-607`）；风扇 57–115 手动，77/95/115/134 智能/超频；制冷 115 常值，超频 134/153/173 | 档位直接对应 `x.xV` |
| B6/B6X | `[2]` 有符号 + `[3]` 小数 | `[3]` | `"%d.%d"` | 制冷 125（常规）/178·200（超频）；风扇 4500–5500；目标温 8/12 | 数值直接 |
| B7/B7X | `[7]` 有符号 + `[8]` 小数 | `[8]` | `"%d.%d"` | 制冷 104/149/155/199；风扇 4500–5500；目标温 6–16 | 弱/中/强/极强阈值见 `STAT:69-70`（非 B8X/B9X 分支：`≤104/≤149/<190/≥190`） |
| B8X/B9X | `[7]` 有符号 + `[8]` 小数（负数：`hi<0 ? hi - dec/10 : hi + dec/10`，见 protocol.md） | `[8]` | `"%d.%d"` | 制冷 92/145/155/175（B9X 专家 184，B8X 专家 175）；风扇 4000–5700；目标温 B8X 0/2/6，B9X 0/6 | 弱/中/强/极强阈值：`<145 / <155 / <175 / ≥175`（`STAT:69-70`） |

- 温度格式化统一是 `String.format("%d.%d", temperature, temperatureDecimal)`（`INFO:596-601`），因此负数（如 `FB 01`）显示/解析为 `-5.1`，Rust 端换算须按 §protocol.md 的符号规则。
- 供电档位换算：B5/B5P、B6/B6X 仅 `overClockUsable` 布尔；B7/B7X/B8X/B9X 的 `overClockUsableLevel` 在日志中映射为 `0→"10w", 1→"20w", 2→"30w"`（`B8F:934-935`、`B9F:931-932`）。

---

## 3. 模式设置命令

### 3.1 新协议 `0x20`（仅 B7 / B7X / B8X / B9X；B9X 自定义模式 11 字节）

`CTRL:803-843`（对应 smali `WaspWingDataInteractionController.smali` 的 `setRunMode` 中 `v7 = 0x9 / 0xb` 分支）：

```
B7/B7X/B8X/B9X 普通模式（mode=0/1/2/3，9 字节）：
[0] 0x20
[1] mode
[2] coldLevelOverclock
[3] windLevelOverclock / 100
[4] windLevelOverclock % 100
[5] targetTemperature
[6] coldLevel
[7] windLevel / 100
[8] windLevel % 100

B9X && mode == 4（自由变频/曲线，11 字节）：
[0] 0x20  [1] 0x04  [2..10] L1..L9（9 个温度点 -12..12℃，档位 1–9，当前 App 抓包为 1–8）
```

- 参数顺序由 Kotlin 签名 `setRunMode(mode, targetTemperature, windLevel, coldLevel, windLevelOverclock, coldLevelOverclock, modeCustom, customModeLevel[])` 决定（`CTRL:803`；Flutter 参数映射 `MH:641-675`）。
- B9X 自定义曲线 `CTRL:821-834`；其他 B7/B7X/B8X/B9X 走 9 字节 `CTRL:835-843`（smali 已复核逐字节顺序；`B9X && mode==4` 才走 11 字节）。
- 模式 `2`（固定/超频）对 B7/B8/B9 也可用；模式 `3` 为专家模式（`B7R`/`B8R`/`B9R`）；非 B9X 或 mode 非 4 时没有 11 字节分支。

### 3.2 旧协议 `0x21` / `0x22` / `0x23`（B3 / B5 / B5P / B6 / B6X）

`CTRL:843-900` + smali `setRunMode`（`WaspWingDataInteractionController.smali:3929-4548`）。首字节按 mode 选择：`mode 0→0x21`、`mode 1→0x22`、`mode 2→0x23`，**mode 3/4 直接 return 不发送**（smali `:4245-4270`）。

| 型号群 | mode | 长度 | 字节布局 |
|---|---|---|---|
| **B3 / B5 / B5P**（B3 实际 UI 不走 setRunMode） | 0 Smart | 6 | `21 <targetTemp> <coldLevel> <windLevel> <coldLevelOverclock> <windLevelOverclock>` |
| 同上 | 1 手动 | 3 | `22 <coldLevel> <windLevel>` |
| 同上 | 2 超频 | 3 | `23 <coldLevelOverclock> <windLevelOverclock>` |
| **B6 / B6X** | 0 Smart | 9 | `21 <targetTemp> <coldLevel> <windLevel/100> <coldLevelOverclock> <windLevelOverclock/100> <windLevel%100> <windLevelOverclock%100> <modeCustom>`（注意 [4] 是 coldOC、[6] 是 wind 低位，与 0x20 排布不同；smali `:4440-4480`） |
| 同上 | 1 手动 | 4 | `22 <coldLevel> <windLevel/100> <windLevel%100>` |
| 同上 | 2 固定/超频 | 4 | `23 <coldLevelOverclock> <windLevelOverclock/100> <windLevelOverclock%100>` |

（smali 关键分支：长度选择 `:3974-4055`；首字节与 `[1]`：`:4230-4299`；mode2 `:4301-4327`；mode1 `:4330-4340`；mode0 B6/B3 差异 `:4343-4460`。）

**因此：B5/B5P/B6/B6X 的 `0x21` 是“Smart 模式设置”，不是快捷切换；快捷切换 `0x21 <mode>` 只用于 B7/B7X/B8X/B9X（见 §3.4）。**

### 3.3 旧接口 `0x11` / `0x12`

- `setSpeedLevel(v)` → `11 <v>`（`CTRL:918-920`）；`setColdLevel(v)` → `12 <v>`（`CTRL:675-677`）。
- B3 专用范围钳制：`MGR:663-678` / `MGR:757-772`——当 `deviceCode=="b3"` 且 `ib.a.a()` 为 false（正常模式，调试开关默认 false，`ib/a.java`）时，`v < 120 → 120`、`v > 255 → 255`。
- 当前 Java UI 中只有 **B3 风扇滑块**直接调 `setSpeedLevel`（`WSS:150-152`，滑块 120–255，`WSS:199-232`）；`setColdLevel` 无 Java UI 调用者，仅 Flutter 桥暴露（`MH:396-408`、`MH:730-739`）。
- B3 旧 UI 无 `setRunMode` 调用；其余型号用 `setRunMode`（§3.1/§3.2）。

### 3.4 快捷切换 `0x21 <mode>`（2 字节，仅 B7 / B7X / B8X / B9X）

- `CTRL:794-796`（`setQuickSwitchRunMode`）；参数 mode 同 0x20（0/1/4 等）。
- UI 可见性：`RMS:343-345`（B7/B7X/B8X/B9X 显示 quick switch 区域；B7 还要求 `quickSwitchRunMode != -1`）、`RMS:313`（说明文案）、`RMS:335-337`（B9X 自定义快捷项）；`LED:1185`（LED 页双击切换提示仅 B7/B7X/B8X/B9X）。B6/B6X/B5/B5P/B3 无此 UI。
- 行为：切换模式后 App 自动把 quick switch 设为上一模式（`B7F`/`B8F`/`B9F` 回调，参见 `B8F:519-526`、`B9F` 对应 `b9/B9DetailFragment.java` 的 `b3` 回调 `:508-524`）。

### 3.5 各型号模式与预设参数（源码实际发送值）

说明：下表为旧 Java UI / SDK 代码里的 `setRunMode` 实参；B9X 新版 Flutter UI 抓包帧见 protocol.md §5.2（两槽同值），B9X 旧 Java 代码保留到下面作对照。

#### B3（无模式）
- 无模式选择（`DF:176-247`、布局 `device_fragment_detail_waspwing.xml` 只有 wind + light + temp）。风扇滑块 120–255，发 `11 <fan>`（`WSS:150-152,199-232`）。冷量仅 SDK `12`。

#### B5 / B5P
`WSS:154-195,326-650`、`INFO:626-635`：

| 项 | 值 | 帧（旧 `0x21/0x22/0x23`） |
|---|---|---|
| Smart 静音（位置 0，目标温 18） | target 18, wind 77, cold 115, windOC 77, coldOC 134（`WSS:176-194`、`INFO:628`） | `21 12 73 4D 86 4D` |
| Smart 标准（位置 1，目标温 16） | target 16, wind 95, cold 115, windOC 95, coldOC 153（`INFO:631`） | `21 10 73 5F 99 5F` |
| Smart 极寒（位置 2，目标温 16） | target 16, wind 115, cold 115, windOC 134, coldOC 173（`INFO:634`） | `21 10 73 73 AD 86` |
| 手动 mode 1 | 风扇滑块 57–115，冷量固定 115（`WSS:154-173,560-572,644`；点击切换 `WSS:55`） | `22 73 <wind>` |
| 超频 mode 2 | windOC 134，coldOC 173（`WSS:78`，点击切换；仅 `overClockUsable` 时可用 `WSS:530-536`） | `23 AD 86` |

#### B6 / B6X
`B6R:34,43,54,60-80`：

| 项 | 值 | 帧 |
|---|---|---|
| Smart 静音（按钮 `e`，target 12） | target 12, wind 4500, cold 125, windOC 5000, coldOC 178（`B6R:43`） | `21 0C 7D 2D B2 32 00 00 00` |
| Smart 极寒（按钮 `f`，target 8） | target 8, wind 4500, cold 125, windOC 5500, coldOC 178（`B6R:54`） | `21 08 7D 2D B2 37 00 00 00` |
| 固定/超频 mode 2（滑块 4500–5500，`device_widget_run_mode_item_b6.xml:17`） | coldOC = 200（`overClockUsable && 滑块到最大值`）否则 178；windOC = 滑块值（`B6R:34`）；target 沿用当前 | `23 <coldOC> <windOC/100> <windOC%100>` |
| mode 1（SDK 可发） | 旧 4 字节布局 | `22 <cold> <wind/100> <wind%100>` |
| 实验模式 `0x52` | `setExperimentalRunMode(true, 230, 5700)`（`INFO:29-30`、`ExperimentalRunModeActivity.java:85`）；入口在旧 B6 详情当前被隐藏（`B6F:340-342`），SDK/桥仍可调用 | `52 01 E6 39` / 关闭 `52 00 00 00` |

#### B7 / B7X
`B7R:115,148,165,187,201,212,82,99,132,316,65,319-385`：

| 项 | 值 | 帧 |
|---|---|---|
| Smart 静音（按钮 `t`，target 10） | target 10, wind 4500, cold 104, windOC 4500, coldOC 155（`B7R:201`） | `20 00 9B 2D 00 0A 68 2D 00` |
| Smart 极寒（按钮 `u`，target 6） | target 6, wind 5500, cold 104, windOC 5500, coldOC 155（`B7R:212`，`WIND_LEVEL_MAX=5500` `INFO:41`） | `20 00 9B 37 00 06 68 37 00` |
| 固定 mode 1 冷量预设 | 104(节能) / 149(标准) / 155(强劲) / 199(极强)（`B7R:115,148,165,187`；`INFO:7,10,13,16`），按下发 `cold=coldOC=val`，target/wind 置 0 | `20 01 <val> 00 00 00 <val> 00 00` |
| 固定 mode 1 风扇调节 | 滑块/+−，4500–5500 步进 100（`device_widget_run_mode_item_b7.xml:52`、`B7R:82,99,132`），发 `wind=windOC=val` | `20 01 00 <w/100> <w%100> 00 00 <w/100> <w%100>` |
| 专家 mode 3 目标温 | 6–16（`B7R:59-66,310-317`，按钮边界）；发 target（`B7R:65,316`） | `20 03 00 00 00 <target> 00 00 00` |
| 专家 mode 3 风速上限 | 滑块 4500–5500 步进 100（布局同上）；发 wind=windOC（`B7R:132`） | `20 03 00 <w/100> <w%100> 00 00 <w/100> <w%100>` |
| 模式切换 | 非 0 模式共用 `areaExperimentalSmart`，target 区仅 mode 3 显示（`B7R:327-333`） | — |

#### B8X
`B8R:118,143,157,168,357,373,270,286,302,326,376-471`：

| 项 | 值 | 帧 |
|---|---|---|
| Smart 静音（按钮 `o`，target 6） | target 6, wind 4000, cold 92, windOC 4000, coldOC 145（`B8R:157`） | `20 00 91 28 00 06 5C 28 00` |
| Smart 标准（按钮 `p`，target 2） | target 2, wind 4000, cold 92, windOC 4500, coldOC 155（`B8R:168`；仅 `overClockUsable` 可选 `B8R:404-425`） | `20 00 9B 2D 00 02 5C 28 00` |
| Smart 极寒（按钮 `n`，target 0） | target 0, wind 4000, cold 92, windOC 5700, coldOC 175（`B8R:143`） | `20 00 AF 39 00 00 5C 28 00` |
| 固定 mode 1 冷量预设 | 145/4000（`B8R:357`）、155/4500（`:373`）、175/5700（`:143`）；常规槽固定 4000/92 | `20 01 91 28 00 00 5C 28 00` / `20 01 9B 2D 00 00 5C 28 00` / `20 01 AF 39 00 00 5C 28 00` |
| 固定 mode 1 风速微调 | `windOC ± step`（`B8R:270,326`；风量标签 `B8R:398-402`） | — |
| 专家 mode 3 | target 1–20（`B8R:282-302`）；风速上限 4000–5500（`B8R:455-466`）；冷量上限固定 175（`B8R:41,73,286,302`）；冷量按钮仅 mode 1 显示（`B8R:392-394`） | `20 03 AF <w/100> <w%100> <target> 00 00 00` |

#### B9X
旧 Java UI 代码（当前 App 已路由到 Flutter；数值见 `B9R`、`B9F`；Flutter 实测帧见 protocol.md）：

| 项 | 旧代码值 | 旧帧 |
|---|---|---|
| Smart 静音 | target 6, 4000, 92, 4000, 145（`B9R:327`） | `20 00 91 28 00 06 5C 28 00`（Flutter 实发 `20 00 91 28 00 06 91 28 00`） |
| Smart 极寒 | target 0, 4000, 92, 5500, 175（`B9R:338`） | `20 00 AF 37 00 00 5C 28 00`（Flutter 实发 `20 00 AF 37 00 00 AF 37 00`） |
| 固定 mode 1 预设 | 145/4000、155/4500、175/5700（`B9R:245,261,313`） | `20 01 91 28 00 00 5C 28 00` 等（Flutter 两槽同值：`20 01 91 28 00 00 91 28 00` 等） |
| 专家 mode 3 | target 0–20（`B9R:452-473`）；风速上限 4000–5500（`B9R:634-647`）；冷量上限 184（`ODN:16`、`B9R:45,77,107,215`） | `20 03 B8 <w/100> <w%100> <target> 00 00 00` |
| 自定义 mode 4 | 9 点曲线，温度点 `-12,-9,-6,-3,0,3,6,9,12`，默认 `[2,2,2,2,8,8,8,8,9]`，范围 1–9（`CustomModeCurveEditActivity.java:20,102-103`）；`requestRunModeParams(4)` 读回 `22 04` | `20 04 L1..L9`（11 字节） |
| 模式切换回调 | `B9F:508-524`（setRunMode + quick switch） | — |

---

## 4. LED 协议（新 `0x50/0x51` vs 旧 `0x10`）

### 4.1 新协议 `0x50` / `0x51`（B6、B6X、B7、B7X、B8X、B9X）

- 写入/解析实现在 `CTRL:505-557, 655-657, 695-780`，校验和 `IB:6-29`（`[19]=sum([0..18])&0xFF`），与型号无关；完整 20 字节帧布局、分两帧（>4 色）、`51 <effect>` 回读、速度/颜色/亮度的效果约束见 [protocol.md §5.8](protocol.md)。
- LED 配置页 `LedActivity` 仅从这 6 个型号的详情页打开：`B6F:249`、`B7F:256`、`B8F:284`、`B9F:284`（B3/B5/B5P 的 `DF` 无 `LedActivity` 入口）。

**各型号支持的效果清单**（`LED.y4:1378-1502`，`i10` 参数为当前 `runMode`）：

| 型号 | 效果清单（dec；`12` 仅 `runMode==0 || runMode==3` 时加入） | 源码行 |
|---|---|---|
| B6 / B7 | `3(流光), 5(呼吸), 11(常亮)` + `12(变频旋转，Smart/专家)` | `LED:1460-1480` |
| B6X / B7X | `3(流光), 5(呼吸), 6(渐变), 4(切换)` + `12` | `LED:1482-1500` |
| B8X | `3, 5, 6, 4, 16(多色旋转), 17(跳动)` + `12`；另 `11(常亮)` 仅当固件 `>= 0.5.0`（`IBC:50-77`，`LED:1450-1458`） | `LED:1423-1458` |
| B9X | `3, 5, 6, 4, 16, 17, 11, 19(律动), 20(赛博朋克), 21(碰撞)` + `12` | `LED:1383-1421` |
| B3 / B5 / B5P | 无 LED 配置页，仅灯光总开关 `10 FF/00`（`DF:261-267`、布局 `device_fragment_detail_waspwing.xml` 的 `action_led_switch`） | `DF:261-267` |

- 效果常量定义：`LedType.java:7-25`（0 OFF、1 STARTING、2 SHUTDOWN、3 RAINBOW、4 CORONA、5 BREATH、6 GRADUAL、7 BLINKING、8 TWO_STARTING、9 TWO_SHUTDOWN、10 BLACK、11 LONG、12 RAINBOW_SMART、16 ROTATION_MULTIPLE_COLOR、17 THROB、19 RHYTHM、20 CYBERPUNK、21 COLLISION、22 THEME）。
- **色数 / 亮度 / 速度**（全型号共享 UI 规则）：
  - 亮度滑块 `20–100`（`device_activity_waspwing_led.xml:36`）；速度滑块 `0–2`（三级，`:30`）。
  - 可编辑颜色数：一般 `2–8`（默认 8 色板 `LED:239`；最少 2 色由删除校验阻止 `LED:342-344`；最多 8 色时隐藏“添加” `LED:1102-1109`）；`16` 多色旋转旧代码最多 **3 色**（`LED:1091-1100`，3 色板 `LED:240`）；`17/11/19` 固定不可增删（`LED:1080-1089`）；`3/12/20` 不支持改色（`LED:722-787`）。
  - 速度值表（`LED:236-245`，旧 Java 按滑块 0/1/2 = 慢/中/快 取值）：`3:[2,4,6], 4:[3,5,8], 5:[3,5,8], 6:[6,8,10], 16:[3,5,8], 21:[8,5,3]`；当前 Flutter 抓包方向相反（`3:[6,4,2]...`，见 protocol.md §5.8 说明）。无速度效果：`11, 17, 19, 20, 12`。
  - **B6 特例**：`LED:604-667` 对 `deviceCode=="b6"` 隐藏颜色选择器/恢复默认/颜色列表与说明（B6 仅有效果+速度/亮度，不能改色）；B7/B7X/B8X/B9X 可改色。B8X 且 `ipType==3` 时常亮默认色为 `#FFE01C`，其余为白色 `#FFFFFF`（`LED:499`）。
  - 快捷提示：双击电源键循环切换灯效的提示只对 B7/B7X/B8X/B9X 显示（`LED:1185`）；`12` 智能灯效在 B9X 页有独立说明（`LED:659-691`）。
  - 每个模式独立存储灯效（`LED:566-568` 模式变化重算列表；重进/模式变化时重查 `51 00`）。

### 4.2 旧协议 `0x10`

- 灯光开/关：`10 FF` / `10 00`（`CTRL:782-788`、`:931-937`）；全型号通用（B3/B5/B5P 在 `DF:261-267`；B6+ 在 `LED:391-396`）。
- 旧带参写：`updateLed(status, ledMode, speed, r, g, b)` → `status==1` 时 `10 FF <ledMode> <speed> <r> <g> <b>`，否则 `10 00`（`CTRL:931-937`；Flutter 桥 `MH:290-310`）。Java UI 无调用者，仅桥暴露。

---

## 5. 全型号能力矩阵（CoolerCapabilities）

### 5.1 模式 / 预设 / 范围

| 能力 | B3 | B5 / B5P | B6 | B6X | B7 | B7X | B8X | B9X |
|---|---|---|---|---|---|---|---|---|
| 模式设置 opcode | `0x11` 风扇（+SDK `0x12`） | 旧 `21/22/23` | 旧 `21/22/23` | 同 B6 | 新 `0x20`(9B) | 同 B7 | 新 `0x20`(9B) | 新 `0x20`(9B) + `20 04`(11B) |
| Smart | 无 | ✔ 3 档（静音18/标准16/极寒16） | ✔ 2 档（静音12/极寒8） | 同 B6 | ✔ 2 档（静音10/极寒6） | 同 B7 | ✔ 3 档（静音6/标准2/极寒0） | ✔ 2 档（静音6/极寒0） |
| Fixed（手动/固定） | 无 | ✔ mode 1（冷115，风57–115） | ✔ mode 2（风4500–5500） | 同 B6 | ✔ mode 1（冷预设+风4500–5500） | 同 B7 | ✔ mode 1（3 预设） | ✔ mode 1（3 预设） |
| Overclock（mode 2） | 无 | ✔（风134/冷173） | ✔（=固定/超频，冷178/200） | 同 B6 | 支持 opcode（UI 无独立项） | 同 B7 | 支持 opcode（UI 无独立项） | 支持 opcode（UI 无独立项） |
| Custom 曲线（mode 4） | ✘ | ✘ | ✘ | ✘ | ✘ | ✘ | ✘ | ✔（`RMS:327-329`、`CTRL:821-834`） |
| Expert 专家模式（mode 3） | ✘ | ✘ | ✘（另有 `0x52` 实验模式，UI 入口隐藏 `B6F:340-342`） | 同 B6 | ✔（target 6–16，风上限 4500–5500，冷预设 104/149/155/199） | ✔ 同 B7 | ✔（target 1–20，风上限 4000–5500，冷上限 175） | ✔（target 0–20，风上限 4000–5500，冷上限 184） |
| 风扇数值范围 | 120–255（滑块，`WSS:199-232`） | 手动 57–115；智能 77/95/115；超频 134 | 4500–5500 | 同 B6 | 4500–5500 | 同 B7 | 4000–5700（专家上限 4000–5500） | 4000–5700（专家上限 4000–5500） |
| 制冷预设值 | 仅 SDk 120–255 | 115；超频 134/153/173 | 125；超频 178/200 | 同 B6 | 104/149/155/199 | 同 B7 | 92/145/155/175（专家 175） | 92/145/155/175（专家 184） |
| 供电档位 | 无 | 布尔 `overClockUsable`（`CTRL:446`） | 布尔（`CTRL:422`） | 同 B6 | 3 级 `0/1/2` = 10W/20W/30W（`CTRL:372-376`） | 同 B7 | 同 B7 | 同 B7 |

> 模式入口来源：`RMS:319-321`（experimental smart 仅 B7/B7X/B8X）、`RMS:327-329`（custom 仅 B9X）、`RMS:90`（B6/B6X 手动按钮映射到 mode 2，其他型号映射 mode 1）；B9X 当前 Flutter UI 的专家/自定义模式另有 Dart 能力类（`WaspWingB9Capability`），旧 Java UI 的 `B9R`/`RMS` 也保留全部逻辑。

### 5.2 特性开关

| 特性 | B3 | B5 / B5P | B6 | B6X | B7 | B7X | B8X | B9X |
|---|---|---|---|---|---|---|---|---|
| 灯光总开关 `0x10` | ✔ `DF:261-267` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| LED 效果配置 `0x50/51` | ✘（无入口） | ✘（无入口） | ✔（无改色） | ✔（可改色） | ✔ | ✔ | ✔（+常亮需 fw≥0.5.0） | ✔（11 种） |
| 快捷切换 `0x21`（长按电源） | ✘ | ✘（注：0x21 是 Smart 帧） | ✘（注：0x21 是 Smart 帧） | ✘ | ✔ `RMS:343-345` | ✔ | ✔ | ✔ |
| 定时关机 `0x60/0x61` | ✘ | ✘ | ✘ | ✘ | ✘ | ✘ | ✔ `B8F:274-279`、`B8F:384-...` | ✔ `B9F:274-279`、`B9F:384-...` |
| 超频体验 `0x26`（Freeze） | ✘ | ✘ | ✘ | ✘ | ✘ | ✘ | ✔（fw≥0.3.1 显示 `B8F:350-356`；需 level==2 `B8F:253-272`） | ✔（显示 `B9F:351-359`；需 level==2 `B9F:253-272`） |
| 保护机制 `0x32` | ✘ | ✘ | ✔（开关显示于非 Smart `B6F:240-243`） | 同 B6 | ✔（非 Smart `B7F:247-250`） | 同 B7 | ✔（仅 Fixed `B8F:247-250`） | ✔（仅 Fixed `B9F:247-250`） |
| 温度历史 `0x40/41/42` | SDK ✔* | SDK ✔* | SDK ✔* | 同 B6 | SDK ✔* | SDK ✔* | SDK ✔* | SDK ✔*（Flutter 桥 `MH:693-695`） |
| 实验模式 `0x52` | ✘ | ✘ | SDK ✔（UI 入口隐藏 `B6F:340-342`） | 同 B6 | 仅查询（控制器固件后发 `52 00`） | 同 B7 | 仅查询 | 仅查询（抓包无响应） |
| 温度历史 UI | — | — | 遗留控件 `b6/u.java`（未挂布局） | — | — | — | — | Flutter 统计页/桥 |

\* `0x40` 历史命令在 `CTRL:667-669` 无条件实现，`0x41/0x40(@)/0x42` 解析在 `CTRL:487-504`，**控制器层不做型号分支**；Java 侧唯一调用者是 `b6/u.java:40,61,111`（该自定义控件未出现在任何当前布局 XML），Flutter 桥 `MH:693-695` 也暴露 `requestTempHistory`。

### 5.3 安全命令白名单（建议）

**全型号通用基础命令**：`10 00/FF`（灯）、`A5 A0 00 00`（握手）、`24 00`（MAC）、`61`（定时查询）、`52 00`（实验模式查询，控制器连接后自动发）。`FF 0A`（resetFlash，`CTRL:671-673`）禁止调用。

| 型号 | 推荐白名单（仅官方 App/UI 实际路径） | 勿用 / 需注意 |
|---|---|---|
| B3 | `10`, `11`（120–255）, `12`（SDK 仅桥；120–255），+ 通用 | 不要发 `0x20`/`0x21..23` 模式帧（B3 无模式 UI；旧 SDK 虽会发 `21/22/23` 但未验证） |
| B5 / B5P | `10`, `21`（Smart 6B）, `22`（手动 3B）, `23`（超频 3B），+ 通用 | `0x21` 不是快捷切换；勿发 `0x50/51`（无 LED 页）、`0x26`、`0x60` |
| B6 / B6X | `10`, `21`（Smart 9B）, `22`（手动 4B）, `23`（固定 4B）, `50/51`（LED；B6 不能改色）, `32`（保护）, `52 01/00`（实验，可选）, `40/41/42`，+ 通用 | `0x21` 不是快捷切换；勿发 `0x26`、`0x60`、`20`（B6 走旧 `21..23`） |
| B7 / B7X | `10`, `20`(9B), `21 mode`(快捷切换 2B), `50/51`, `32`, + 通用 | 勿发 `20 04`、`22 04`、`0x26`、`0x60` |
| B8X | `10`, `20`(9B), `21 mode`(快捷切换), `50/51`, `32`, `26 01/00 00 00`（fw≥0.3.1 且 level==2）, `60/61`, + 通用 | 勿发 `20 04`/`22 04`；`0x26` 必须 4 字节 |
| B9X | `10`, `20`(9B；mode 4 用 11B), `21 mode`, `22 04`, `26 01/00 00 00`, `50/51`, `32`, `60/61`, `40 00`（可选），+ 通用 | 桥独有 `0x30/0x33/0x34` 不在官方 App 抓包白名单，第一版勿用 |

**全局危险项**：2 字节的 `0x26 <0/1>`（`offOnCold` `CTRL:207-209`，`26 01` 是 Freeze 开启帧前缀，含义冲突）；`0x25`（`offOnWind` `CTRL:211-213`）；`FF 0A`；对非 B3 型号发 `0x11/0x12` 旧档位命令（SDK 可发但 UI 不用）；`0x32` 的方向未在抓包验证。

---

## 6. 其他协议点（全型号共用）

- `0x24 00` MAC 查询、`A5 A0 00 00` 握手及 UUID 十进制拼接、固件版本推送解析见 [protocol.md §5.9–5.11](protocol.md)，`CTRL:197-199, 583-634`，无型号分支。
- `0x50/0x51` 的 20 字节帧、`ib/b` 校验和、两帧拆分、`51` 回读解析：`CTRL:505-557, 695-780`、`IB:6-29`，无型号分支。
- `0x52` 实验模式：`CTRL:181-183, 558-569, 684-693`。
- `0x60/0x61` 定时：`CTRL:641-643, 939-948`（帧 `60 <mode> <enable> <min_hi> <min_lo>`；响应 [1] mode/[2] running/[3..4] 分钟，大端；`CTRL:570-581`）。
- `0x26` Freeze：`CTRL:166-168`（`26 01 00 00` / `26 00 00 00`）。
- `0x32` 保护：`CTRL:215-226`（`32 00 <on>` 过冷 / `32 01 <on>` 过热）。
- `0x33/0x34/0x30`、`updateLed`、`setMaxColdLevel(0x33)` 参数等仅 Flutter 桥暴露（`MH:342-359, 290-310, 431-441, 512-527`），无 Java UI 调用、官方抓包未见。
- 控制器队列/写入：所有型号统一通过 `M0`（`M0:592-674` 写 FFE1、`M0:497-540` 通知/发现），`CTRL:26-44` 固定 UUID。

## 7. 未确认项（型号级）

- 除 B9X（官方抓包 + 本文 APK）外，B3/B5/B5P/B6/B6X/B7/B7X/B8X 无真机抓包对照；其能力/预设均来自旧 Java UI 与 SDK 代码，固件版本差异（如 B8X 的 fw≥0.3.1 Freeze、fw≥0.5.0 常亮；B7/B8 的 `0x20` 零值字段“保持原值”假设）需真机确认。
- B6/B6X 的 `0x52` 实验模式入口在当前 UI 被隐藏；B7/B8/B9 的 `0x52 00` 由控制器自动发但无 UI 功能。
- `0x40` 温度历史没有当前布局挂载，UI 支持度未知（SDK 全型号可用）。
- `0x11/0x12` 对非 B3 型号的语义（旧电压档/新强度档）不同，未在 UI 使用。
- B7/B7X 状态分支未解析定时/冻结位；B8X/B9X 才解析（`CTRL:393-400`）。
- B9X Flutter 侧能力/预设（`libapp.so` AOT 常量）以抓包为准；旧 Java 代码中 B9X 两槽不同值 vs Flutter 两槽同值的差异已在 §3.5 标注。
