# 飞智 B9X 蓝牙协议规范

> 来源：飞智游戏厅 7.2.11.2（`com.fdg.flashplay.farsee`）只读反编译。
> 下文简写 `…/WaspWingDataInteractionController.java` 等均指反编译源码中的对应文件。
> 标注：**[APK]** = 反编译代码直接确认；**[抓包]** = 第三方公开抓包（app 7.2.10.5 / fw 0.3.0）交叉确认；
> **[推断]** = 由代码/抓包推测，未在真机验证。

## 1. 传输层（GATT）

| 项 | 值 | 来源 |
|---|---|---|
| 广播名 | `Flydigi B9X`（完整名；扫描响应里） | `BluetoothName.java`、[抓包] |
| 广播服务 | 16-bit Service UUID `0xFFE0`（partial） | [抓包] |
| 扫描过滤（App） | 名称精确等于白名单之一（B9X = `Flydigi B9X`）且 RSSI > -90 dBm | `WaspWingManager.java:167-174` |
| Service UUID | `0000ffe0-0000-1000-8000-00805f9b34fb` | `WaspWingDataInteractionController.java:33-35` |
| Write 特征 | `0000ffe1-0000-1000-8000-00805f9b34fb` | 同上 `:36-38` |
| Read/Notify 特征 | `0000ffe4-0000-1000-8000-00805f9b34fb` | 同上 `:39-41` |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb`，写 `01 00`（Notification） | 同上 `:30-32`、`m0.java:532-538` |
| 连接方式 | BLE `connectGatt(..., autoConnect=false, transport=2, phy=3)`；不配对/不加密（SMP `Pairing Not Supported`） | `m0.java:337`、[抓包] |
| 写入 | FFE1，`setWriteType(1)`（WRITE_TYPE_DEFAULT，带响应）；连续包最小间隔约 30 ms（不足补到 35 ms）；`writeCharacteristic()` 返回 false 时最多重试 11 次 | `m0.java:641-671` |
| 命令队列 | 串行队列；每包 100 ms 超时后发下一包（回调模式可重试 3 次，默认队列包不重试） | `m0.java:243-258, 650-671`、`AbstractDataInteractionController.java:110-159` |
| 通知缓冲 | 每次通知固定 20 字节，有效长度之后是上一次缓冲区残留，**不能假设补位为 0** | [抓包] |
| 状态推送 | 0x13 状态帧约 1 Hz 自动推送，无需请求 | [抓包] |
| 设备名白名单 | `Flydigi B9X`、`Flydigi B8X`、`Flydigi B7X`、`Flydigi B7`、`Flydigi B6X`、`Flydigi B6`、`Flydigi B5X`→b5p、`Flydigi B5Pro`、`Flydigi B5`、`Flydigi Waspwing2 Pro` | `BluetoothName.java` |

B9X 的 `deviceCode = "b9x"`。

## 2. 连接后初始化时序

APK 的 **自动初始化（[抓包] 实际 App 顺序，fw 0.3.0）**：

```
1. 连接 GATT → discoverServices → 对 FFE4 写 CCCD = 01 00
2. ← 设备主动推送：ASCII "0.3.0" + 0x00 + 残留补位（20 字节）
3. → A5 A0 00 00                                  （握手；APK 收到固件包后若 UUID 为空会发）
4. ← A5 A0 19 30 F0 F1 F2 F3 F4 55 44 33 22 11 02 00 00 00 00 03
5. ← 0x13 状态帧，此后约 1 秒 1 帧持续推送
6. → 51 00                                        （查询当前 LED 效果及配置）
7. → 22 04                                        （查询自定义曲线 9 档）
8. → 24 00                                        （查询 MAC）
9. → 61                                           （查询定时关机设置）
10.→ 52 00                                        （查询实验模式；B9X fw 0.3.0 无响应）
```

Android SDK 内部还有 `openReadNotification()` → 发送 `[0x13]`，但当前官方 App 抓包中**没有**发送它，
设备不请求也会推状态帧（[抓包]）。Rust 端不要依赖它。

## 3. 帧格式约定

- 没有统一的帧头/长度/全局校验；**第 0 字节即命令字**，后续字节为参数。
- 命令写入 FFE1（1~20 字节），通知从 FFE4 读出（设备固定发 20 字节，前面是有效数据）。
- 唯一带校验和的是 LED 20 字节配置帧 `0x50`：`frame[19] = sum(frame[0..18]) & 0xFF`（`ib/b.java`）。
- 多字节整数：状态帧里的风扇值/转速/制冷值/定时倒计时均为**大端**（高位在前）。
- 所有值为无符号字节，另有说明的除外。

## 4. 命令总表

| opcode | 方向 | 长度 | 含义 | 抓包见过 |
|---|---|---|---|---|
| `0x13` | 设备→主机 | 20 | 状态帧（1 Hz） | ✔ |
| `0x20` | 主机→设备 | 9 或 11 | 设置散热模式/预设/自定义曲线 | ✔ |
| `0x21` | 主机→设备 | 2 | 设置快捷切换（长按电源键切换目标模式） | ✔ |
| `0x22` | 主机→设备 | 2 | 读取模式参数（目前用于读自定义曲线 `22 04`） | ✔ |
| `0x24` | 主机→设备 | 2 | 读取 MAC（`24 00`） | ✔ |
| `0x26` | 主机→设备 | 4 | 超频体验 / Freeze（OC Experience）开关（**必须 4 字节**） | ✔ |
| `0x40` | 主机→设备 | 2 | 读取温度历史（`40 00`） | ✘（旧 UI） |
| `0x41` `0x42` | 设备→主机 | — | 温度历史长度 / 传输完成 | ✘ |
| `0x50` | 主机→设备 | 20 | 写 LED 效果配置（1~2 帧） | ✔ |
| `0x51` | 双向 | 2 / 20 | 主机查询 `51 <effect|00>`；设备回 LED 配置 | ✔ |
| `0x60` | 主机→设备 | 5 | 设置定时关机 | ✔ |
| `0x61` | 双向 | 1 / 20 | 主机查询定时设置；设备回 `0x61` 设置帧 | ✔ |
| `0xA5` | 双向 | 4 / 20 | 握手：`A5 A0 00 00` → 设备身份（UUID 十进制串 + MAC） | ✔ |
| `0x10` | 主机→设备 | 2 | 灯光总开关 `10 FF` 开 / `10 00` 关 | ✔ |
| `0x52` | 双向 | 2~4 / 3+ | 实验模式（专家模式）开关/查询 | 仅查询 `52 00` ✔，无响应 |
| `0x11` `0x12` | 主机→设备 | 2 | 旧接口：设置风扇档/制冷档（B9X 当前 App 不用） | ✘ |
| `0x25` `0x30` `0x32` `0x33` `0x34` `0xFF` | 主机→设备 | 变长 | SDK 中遗留/未用接口，见 §5.14 | ✘ |

## 5. 逐条协议

### 5.1 状态帧 `0x13`（20 字节）

APK 解析：`…/WaspWingDataInteractionController.java:328-474`（B9X 走 B7/B7X/B8X/B9X 公共分支，`:352-409`）。
示例（[抓包] fw 0.3.0）：

```
13 00 02 91 28 00 06 08 04 2A 2D C9 25 32 FF 0C 01 03 00 00
```

| 偏移 | APK 字段 | 类型 | 含义 |
|---|---|---|---|
| 0 | — | u8 | `0x13` |
| 1 | `ipType` | u8 | 产品版本/定制款编号。0 = 标准；资源里存在 10（昔涟定制款）、11（EVA 联名款）变体（`device_bg_b9x_10/11`、`device_name_b9x_10/11`）。[抓包] 标准机为 0 |
| 2 高 4 位 | `runMode` | 0–4 | `0` 智能变频 Smart；`1` 手动/固定功率 Fixed；`2` 超频（旧）；`3` 智能变频·专家模式 Experimental Smart；`4` 自由变频 Custom |
| 2 低 4 位 | `overClockUsableLevel` | 0–2 | 供电能力等级：`0` 10W（不支持超频）、`1` 20W、`2` 30W（`B9DetailFragment.java:931-932`） |
| 3 | `coldLevel` | u8 | 当前生效的制冷设定值（当前 App 预设：145/155/175；旧 SDK 另有 92 作为低功耗常规槽；OC 期间实际输出见 [10]；Custom 模式抓包为 160） |
| 4 | `windLevel` 高字节 | u8 | 风扇设定值 = `[4]*100 + [5]`（单位 rpm，范围 4000–5700） |
| 5 | `windLevel` 低字节 | u8 | 0–99 |
| 6 | `targetTemperature` | u8 | Smart 子预设：`0x00` = 极寒(max)，`0x06` = 静音(silent)；其他模式为 0。旧“专家模式”下为目标温度（0–20 ℃） |
| 7 | `temperature` | **i8** | 冷面温度整数部分（有符号，见下方换算） |
| 8 | `temperatureDecimal` | u8 | 冷面温度小数部分（0.1 ℃ 的一位，0–9） |
| 9 | `hotSurfaceTemperature` | i8 | 热面温度，整数 ℃ |
| 10 | `coldRunLevel` | u8 | 制冷片**实际输出**（随设定波动；OC 时固定 184=0xB8）。App 的“制冷片强度 弱/中/强/极强”按阈值 `<145 / <155 / <175 / ≥175` 分档（`StatisticsActivity.java:69-70`、[抓包]） |
| 11 | `windRunLevel` | u8 | 风扇驱动指令（PWM duty 0–255；约 1 单位≈30 rpm，[抓包]） |
| 12 | `speed` 高字节 | u8 | 实测风扇转速 RPM = `[12]*100 + [13]` |
| 13 | `speed` 低字节 | u8 | 0–99 |
| 14 | `lightState` | u8 | `0xFF` = 灯亮；其他 = 灯灭 |
| 15 | `ledType` | u8 | 当前 LED 效果编号（见 §5.8） |
| 16 | `quickSwitchRunMode` | u8 | 长按电源键切换的目标模式（0/1/4；模型默认 -1） |
| 17 | `flags` | 位域 | 见下表 |
| 18 | `timeCountdown` 高字节 | u8 | 定时关机剩余值 = `[18]<<8 + [19]`。正常为剩余**分钟**（[抓包] 120→117 每分钟递减）；bit6 置位时的单位/显示逻辑见下 |
| 19 | `timeCountdown` 低字节 | u8 | — |

**`[17]` 位域（APK 命名）：**

| 位 | 掩码 | APK 字段 | 含义 |
|---|---|---|---|
| 0 | 0x01 | `coldProtection` | 过冷保护**用户开关**（1=开）。抓包示例 0x03 时为 1 |
| 1 | 0x02 | `runningInMaxLevel` | APK 名“以最大档运行”。语义未在 UI 使用/未确认（抓包常态 0x03 时为 1），**仅供参考，勿依赖** |
| 2 | 0x04 | `timedShutdownMode` | 定时模式：1=重复，0=仅本次（与 0x61 响应的 [1] 同义） |
| 3 | 0x08 | `timedShutdownRunning` | 定时关机正在运行 |
| 4 | 0x10 | `hotProtectionEnabled` | **过热保护已触发/告警中**（不是“允许开关”，此功能不可关闭） |
| 5 | 0x20 | `coldProtectionEnabled` | **过冷保护已触发/告警中** |
| 6 | 0x40 | `timedCountdownInMinute` | 倒计时显示标志。APK 旧 UI 逻辑：为 1 时显示 `timeCountdown % 60` 秒数；为 0 时把 `timeCountdown` 当分钟显示 `小时/分钟`（`B9DetailFragment.java:389-405`）。[推断] 剩余不足 1 分钟时设备置该位并改报秒数（未抓包验证） |
| 7 | 0x80 | `freezeModeEnabled` | 超频体验（OC Experience / Freeze）进行中（[抓包] 0x83） |

**冷面温度换算（重要）：**

```
hi = i8(frame[7])              # Java 侧按有符号 byte
dec = frame[8]                 # 0..9，取绝对值的小数位
if hi >= 0: temp = hi + dec/10.0
else:       temp = hi - dec/10.0
```

等价于 `|hi| + dec/10` 再加符号（`hi >= 0x80` 为负）。
[抓包] 验证：`[7][8] = FB 01` → -5.1 ℃；`F8 04` → -8.4 ℃；`F7 01` → -9.1 ℃；`06 01` → 6.1 ℃。
注意不要用 `hi + dec/10` 直接算负数（会得到 -4.9 之类的错误值）。

**示例帧解码**（上面的 20 字节）：

`runMode=0 智能变频, 供电等级=2(30W), 冷设定=145, 风扇设定=4000, 子预设=6(静音), 冷面 8.4℃, 热面 42℃,
实际制冷输出=45(弱), 风扇驱动=201, 实际转速=3750 RPM, 灯亮, LED=0x0C(变频旋转), 快捷切换=1(Fixed), 保护开/bit1=1, 定时未开`

### 5.2 散热模式设置 `0x20`

APK：`…/WaspWingDataInteractionController.java:803-902`；Flutter 参数映射：`WaspwingMethodHandler.java:641-675`。

Kotlin 签名：`setRunMode(mode, targetTemperature, windLevel, coldLevel, windLevelOverclock, coldLevelOverclock, modeCustom, customModeLevel[])`。

#### A. B9X 普通模式（mode = 0 / 1 / 2 / 3）：9 字节

```
[0] 0x20
[1] mode
[2] coldLevelOverclock      (u8)
[3] windLevelOverclock / 100
[4] windLevelOverclock % 100
[5] targetTemperature       (u8)
[6] coldLevel               (u8)
[7] windLevel / 100
[8] windLevel % 100
```

即 4 个设定字段：`target`、`cold`、`wind`；每类各有两个槽位（常规槽 `coldLevel/windLevel`
与超频槽 `coldLevelOverclock/windLevelOverclock`），设备根据供电/超频条件选用其一，
状态帧回报当前生效值。

- **当前官方 App（Flutter，抓包确认）** 两个槽位写相同值。
- 旧 Java UI（`b9/RunModeItem.java`）写“常规槽 92/4000 + 超频槽 = 预设值”。
  Rust 端建议直接采用抓包确认的“两槽同值”，见 `capabilities.md` 的预设表。
- 设置 mode 本身而不改参数时，App 会把值清零：
  - 切到 Fixed：`20 01 00 00 00 00 00 00 00`
  - 切到 Smart：`20 00 00 00 00 06 00 00 00`（x=6 静音）
  - 切到 Custom：`20 04 00×9`（见下）

#### B. B9X 自定义曲线（mode = 4，自由变频）：11 字节

```
[0] 0x20  [1] 0x04  [2..10] L1..L9
```

- 9 个温度点固定为 `-12, -9, -6, -3, 0, 3, 6, 9, 12 ℃`（`CustomModeCurveEditActivity.java:55`）。
- `Li` = 该温度下的制冷档位，范围 1–8（抓包 App 实际只用 1–8；旧代码允许到 9）。
- 旧 UI 默认曲线：`[2,2,2,2,8,8,8,8,9]`；抓包设备回读示例 `[5,5,5,6,7,8,8,8,8]`。
- 无独立“保存”命令：每拖一次滑块就发整条 11 字节帧；App 的“保存”= 再发 `22 04` 读回。
- Custom 模式状态帧 [3..5] 抓包固定为 `a0 2d 00`（160 / 4500）。

#### C. 常用预设帧（[抓包] 官方 App 实发，已核对 APK 算法）

| 模式 / 预设 | 帧（十六进制） | 制冷 | 风扇 | 备注 |
|---|---|---|---|---|
| Smart · 静音 Silent | `20 00 91 28 00 06 91 28 00` | 145 | 4000 | target=6 |
| Smart · 极寒 Max | `20 00 AF 37 00 00 AF 37 00` | 175 | 5500 | target=0 |
| Fixed · 节能 Energy saving | `20 01 91 28 00 00 91 28 00` | 145 | 4000 | |
| Fixed · 强劲 Strong | `20 01 9B 2D 00 00 9B 2D 00` | 155 | 4500 | 需 ≥20W |
| Fixed · 极强 Max | `20 01 AF 39 00 00 AF 39 00` | 175 | 5700 | 需 ≥30W |

> 旧 UI 另发 `20 01 91 28 00 00 5C 28 00`（常规槽 92/4000）等；当前 Flutter App 抓包未出现 0x5C(92)。

#### D. 专家模式 / 实验模式（mode = 3）

- 旧 UI `b9/RunModeItem.java:41,73,313,327`：mode=3 时 targetTemperature 可调 0–20 ℃，
  `windLevelOverclock` 为风扇上限（滑块 4000–5500，步进 100），`coldLevelOverclock` 固定 184（`od/n.java:16`），
  普通槽写 0；帧形如 `20 03 B8 <wH> <wL> <target> 00 00 00`。
- 另有 `0x52` 实验模式协议（见 §5.13，抓包无响应）。

### 5.3 读取模式参数 `0x22`

- 主机：`22 04` → 设备：`22 04 <L1>…<L9>`（20 字节缓冲，前 11 字节有效；`…/WaspWingDataInteractionController.java:476-482`）。
- [抓包] 连接后 App 会发 `22 04`；自定义曲线模式切换/改变后也会重读。
- 状态帧里 runMode 变为 4 或自定义曲线数组为空时，APK 也会自动发 `22 04`（`:404-406`）。

### 5.4 快捷切换（长按电源键）`0x21`

- 主机：`21 <mode>`（2 字节），mode 同 0x20（0 Smart / 1 Fixed / 4 Custom）。
- [抓包] App 改变主模式时自动把 quick switch 设为“上一个模式”：Smart→Custom 发 `21 00`；Custom→Smart 发 `21 04`；Fixed→Smart 发 `21 01`。
- 当前模式不可作为快捷切换目标（UI 置灰）；状态帧 [16] 回报当前值。
- 物理操作：长按电源键在当前模式与快捷切换模式之间切换（翻译文案 `device_waspwing_run_mode_quick_switch_desc`）。

### 5.5 超频体验 / Freeze（OC Experience）`0x26`

- 开：`26 01 00 00`；关：`26 00 00 00`（固定 4 字节）。
- 仅当状态帧 `overClockUsableLevel == 2`（30W / PD 12V/15V）时 UI 允许开启（`B9DetailFragment.java:253-272`、
  翻译 `device_waspwing_freeze_mode_unusable`）。
- 开启期间：状态帧 [17] bit7 = 1，实际制冷输出 [10] = 184 (0xB8) 固定；关闭过冷保护；
  断连后设备自动结束（[抓包]）。UI 有 7 秒安全倒计时后才允许点“开始体验”（`FreezeModeAlertDialog.java`）。
- 关闭后 [10] 会短暂降到很低（[抓包] 观察为 0x01 数秒），属正常回温。

### 5.6 定时关机 `0x60` / `0x61`

**设置（主机→设备，5 字节）：**

```
[0] 0x60  [1] repeat(0=仅本次, 1=重复)  [2] enable(0/1)  [3] minutes_hi  [4] minutes_lo
minutes = hour*60 + minute   (16 位大端；App 时间选择器 0–23 时 / 0–59 分)
```

- [抓包] `60 00 01 00 3E` = 仅一次、开、62 分钟；`60 01 01 00 3E` = 重复、开、62 分钟；
  关闭 `60 01 00 00 3E`（保留上次分钟数，repeat 位原样）。设备只验证过 ≤255 分钟；APK 代码明确是 16 位大端，理论上支持到 1439 分钟。

**查询（`0x61`，1 字节）响应（至少 5 字节有效）：**

```
[0] 0x61  [1] repeat(0/1)  [2] enable(0/1)  [3] minutes_hi  [4] minutes_lo
```

- 关闭定时后 [1] 可能读回 0（[抓包]）。
- 状态帧 [17] bit2/bit3、[18][19] 同步反映：运行中 [18][19] 为**剩余分钟**（抓包 120→117 每分钟减 1；关闭为 0）。
- 开启定时后设备会自动切到“定时灯效”（翻译 `device_waspwing_time_countdown_led_mode_enabled`；可能对应 LED 类型 2/9，未单独抓包确认）。
- 定时倒计时归零 → 散热器关机。

### 5.7 灯光总开关 `0x10`

- 开：`10 FF`；关：`10 00`（2 字节）。
- 状态帧 [14] 为 `0xFF` 表示亮。旧 LedActivity 关灯只发 `10 00`；开灯发 `10 FF` 后再查 `51 00`。
- 旧/Flutter 桥还暴露 `updateLed(status, ledMode, speed, red, green, blue)`：
  `status=1` 时发 `10 FF <ledMode> <speed> <r> <g> <b>`；否则 `10 00`（B9X 当前 App 未使用，属旧接口）。

### 5.8 LED 效果配置 `0x50` / 查询 `0x51`

APK：`…/WaspWingDataInteractionController.java:505-557`（解析）、`:655-657`（查询）、`:695-780`（写）、`ib/b.java`（校验和）。

#### 写入格式（每条 20 字节，1–2 条 + 1 条查询）

```
[0]  0x50
[1]  effect (ledType)
[2]  speed          速度值；无速度的效果为 0
[3]  ncolors        颜色总数 1..8
[4]  pkt            1 = 第一帧，2 = 第二帧（只有 >4 色时才有第二帧）
[5..16] RRGGBB × 4  本帧携带的颜色（最多 4 个；未用位置 0）
[17] brightness     亮度 20..100 (0x14..0x64)
[18] colorMode      仅 effect=0x13 (Rhythm/律动) 用：1=单色，2=炫彩；其他效果为 0
[19] checksum       = sum([0..18]) & 0xFF
```

- 颜色 > 4 个时：帧1 `pkt=1` 放第 1–4 色，帧2 `pkt=2` 放第 5–n 色（两帧的 [1][2][3][17] 相同；[18] 两帧相同规则）。
- 帧写完后紧跟一条 2 字节 `51 <effect>` 读回当前效果配置。
- **只切换效果**（不改参数）时发 `50 <effect> 00…00 <sum>`（[1]=effect，其余 0，[19]=按公式算），再发 `51 <effect>`。
- 颜色为 24-bit RGB 原值，不按亮度缩放（[抓包]）。

**赛博朋克 `0x14` / 20 的官方行为（APK 7.2.x 反编译实证）：**

- `LedActivity.w4()` 按 `ledType` 控制控件显隐：`areaLight`（亮度滑块）在 `ledType == 12 || ledType == 20`
  时隐藏；`areaSpeed`（速度滑块）在 `ledType ∈ {17, 11, 12, 19, 20}` 时隐藏；颜色区
  `areaColors` / `ColorPickerView` 在 `ledType == 20` 时隐藏。因此赛博朋克在官方 App 中
  **没有亮度、速度、颜色控件**，只剩灯效选择器与灯光总开关。
- 在灯效选择器点选赛博朋克时，`LedActivity$d.onItemSelected` 调
  `WaspWingManager.setLedColor$default(effect, mask=0x1e)`，默认参数为
  `period(speed)=0`、`colors=null`、`light(brightness)=0`、`isColorful=false`；
  `WaspWingDataInteractionController.setLedColor` 生成 20 字节帧
  `50 14 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 64`
  （`[19] = (0x50 + 0x14) & 0xFF = 0x64`，由 `ib/b.a` 逐字节求和写入最后一字节），
  然后追加 2 字节 `51 14` 回读，作为同一个命令组下发。
- 赛博朋克是固件内置的赛博故障闪烁动画；固件对 `51 14` 的回读可能返回
  `51 14 00…00`（`ncolors=0`、`pkt=0`、`brightness=0`）。主机解析 `0x51` 时必须兼容
  选择型灯效（`0x0C` / `0x14`）的这类零参数回传，不能静默丢弃；
  离线模拟器的演示默认色使用霓虹青 / 品红 / 紫
  `#00E5FF` / `#FF2E97` / `#7A5CFF`。

#### 查询与响应

- 主机 `51 <effect>`；`51 00` = 查询当前效果。
- 设备回 1 或 2 帧 20 字节，布局同上（[19] 为 0，[18] 为 1/2 颜色模式）：
  - 帧内 `[4]` 必须为 1 或 2；`[4]==1` 时重置颜色列表，`[3]` 为该帧颜色计数（最多取 4）；`[4]==2` 时追加 `[3]-4` 个颜色（从 [5] 开始）。
  - 解析字段：`ledType=[1], period(speed)=[2], ncolors=[3], colors=RGB([5..]), brightness=[17], isColorful=([18]==2)`。

#### 效果清单（B9X，APK `LedActivity.java:1378-1500` + 翻译 + [抓包]）

| effect (hex / dec) | 名称（中文 / EN） | 可改色数 | 速度值 慢/中/快（当前 Flutter App 抓包） | 备注 |
|---|---|---|---|---|
| `0x0C` / 12 | 变频旋转 / Smart Control | 不可改 | 无（0） | 仅在 Smart(0)/专家(3) 模式的列表出现；随制冷功率自动变色变速 |
| `0x03` / 3 | 流光 / Flow | 不可改（固定） | 6 / 4 / 2 | |
| `0x06` / 6 | 渐变 / Gradient | 2–8 | 10 / 8 / 6 | |
| `0x05` / 5 | 呼吸 / Breathing | 2–8 | 8 / 5 / 3 | |
| `0x04` / 4 | 切换 / Cutover | 2–8 | 8 / 5 / 3 | |
| `0x0B` / 11 | 常亮 / Always on | 1（固定） | 无（0） | 默认白色 `#FFFFFF` |
| `0x10` / 16 | 多色旋转 / Multi-color Rotation | 3（旧代码上限 3；[抓包] 2–8） | 8 / 5 / 3 | 旧代码该效果最多 3 色 |
| `0x11` / 17 | 跳动 / Pulsating (throb) | 2（固定，不可增删） | 无（0） | |
| `0x13` / 19 | 律动 / Rhythm | 1（不可增删） | 无（0） | colorMode 1 单色 / 2 炫彩 |
| `0x14` / 20 | 赛博朋克 / Cyberpunk | 不可改（内置故障闪烁） | 无（0） | 官方只发选择帧 `50 14 00..00 64` + `51 14`，无亮度/速度/颜色参数 |
| `0x15` / 21 | 碰撞 / Collision | 2–8 | 3 / 5 / 8 | 大小方向与其他效果相反 |

> 速度方向说明：上表“慢/中/快”取自官方 App（Flutter）抓包记录，
> 规律是**数值越小越快**（碰撞相反）。旧 Java `LedActivity` 的 `f16970v` 表为
> `{03:[2,4,6], 04:[3,5,8], 05:[3,5,8], 06:[6,8,10], 10:[3,5,8], 15:[8,5,3]}` 并按滑块 0/1/2 直接取值，
> 取值集合完全相同、顺序相反（旧 UI 对 B9X 已不是主路径）。Rust 端 UI 建议直接按“慢/中/快 → 数值”显式映射。

**默认配色（旧 UI Reset 用，`LedActivity.java:238`）：**

- 8 色：`#FF0000, #FF6A00, #FFFF00, #00FF00, #00FFFF, #0000FF, #9A00FF, #FF0080`
- 3 色（多色旋转）：`#FF0000, #FF6A00, #FFFF00`
- 常亮默认 1 色 `#FFFFFF`；律动默认 8 色；颜色最少 2 个（可改色效果，删除被 UI 阻止）。

**其他 LED 类型（SDK 枚举 `LedType.java`，B9X 选择器未列出）：**
`0` OFF、`1` STARTING、`2` SHUTDOWN、`7` BLINKING、`8` TWO_STARTING、`9` TWO_SHUTDOWN、`10` BLACK、`22` THEME（主题灯效，Flutter 翻译有文案，未在 B9X 抓包出现）。

**存储与快捷行为：**

- LED 效果按当前散热模式分别存储（Smart / Fixed / Custom / 专家各自一份）（[抓包]、翻译 `device_waspwing_led_hint`）。
- 快速连按电源键 2 次按顺序切换灯光效果（翻译 `device_waspwing_led_quick_switch`）。
- 切换模式或效果变化后 App 会发 `51 00` 重新同步。

### 5.9 握手与设备身份 `0xA5`

- 主机：`A5 A0 00 00`（4 字节）。APK 收到固件版本包后，若 UUID 为空自动发送；UI 也有“刷新设备信息”会发。
- 设备响应（20 字节）示例：

```
A5 A0 19 30 F0 F1 F2 F3 F4 55 44 33 22 11 02 00 00 00 00 03
```

| 偏移 | 含义 |
|---|---|
| 0–1 | `A5 A0` |
| 2–11 | 10 字节设备标识。APK 将每字节转无符号十进制并**直接拼接成字符串**（不是分隔格式）：`19 30 F0 F1 F2 F3 F4 55 44 33` → `"2548240241242243244856851"`（按格式换算校验）。前 7 字节 `19 30 F0 F1 F2 F3 F4` 疑似产品 ID（19 3x 为系列，B9X=30；BS3 Pro=31） |
| 9–14 | 6 字节 MAC 逆序（`55 44 33 22 11 02` → `02:11:22:33:44:55`，示例地址） |
| 15–19 | 填充/其他（可能含状态字节 0x03） |

- APK 收到 `A5 A0` 响应后立即发 `51 00` 查 LED（`…:609-634`）。

### 5.10 固件版本推送

- 连接并开启通知后设备主动推送（无需请求）：ASCII 版本字符串，例如 `30 2E 33 2E 30 00 …` = `"0.3.0"` + `\0` + 残留补位（[抓包]）。
- APK 解析规则（`…:583-607`）：通知首字节**不是**任何已知 opcode 且不是 `0xA5` 时，若长度 > 5，
  把全部字节当字符拼接后取前 5 个字符作为固件版本；随后 1 秒后发 `52 00`，并（UUID 为空时）发 `A5 A0 00 00`。
- Linux/BlueZ 注意：该包在 CCCD Write Response 之前到达，BlueZ 可能把订阅完成前的通知丢弃（[抓包]）；Rust 端若需要固件版本，可连接后主动再发一次握手/或允许首包丢失。

### 5.11 MAC 查询 `0x24`

- 主机 `24 00` → 设备回（至少 7 字节）`24 <mac5> <mac4> <mac3> <mac2> <mac1> <mac0>`（逆序）。
- APK：`value[6], [5], [4], [3], [2], [1]` 用 `:` 拼接 → 正常 MAC（`…:483-486`）。
- [抓包] `24 55 44 33 22 11 02` → `02:11:22:33:44:55`（示例地址）。

### 5.12 温度历史（统计曲线）`0x40` / `0x41` / `0x42`

APK：`…:68-77, 487-504, 667-669`（旧 UI 在 B6 统计页使用；B9X Flutter 统计页也可能复用）：

1. 主机 `40 00` 请求。
2. 设备回 `41 <hundreds> <ones>`：样本总数 = `[1]*100 + [2]`（如 180 → `41 01 50`）；APK 据此分配 `tempHistories` 数组。
3. 设备回若干 `40 <page> <18 字节>`：每页 18 个样本，写入 `page*18 + (i-2)` 位置。样本为有符号 byte，即整数 ℃。
4. 设备回 `42`：传输结束，APK 回调 `onTempHistoryUpdate(tempHistories)`。
5. 旧 UI 提供 180 / 540 / 1080 三档显示窗口，图表取最近 N 个样本。

### 5.13 实验模式 / 专家模式 `0x52`

- 查询：`52 00`（2 字节）。B9X fw 0.3.0 抓包**无响应**；[抓包] 连接后 App 仍会发一次。
- 设置：`52 01 <cold> <wind/100>`（4 字节），关闭时 `<cold>`、`<wind/100>` 为 0。
  旧 UI 开启用 `setExperimentalRunMode(true, 230, 5700)` → `52 01 E6 39`。
- 响应（若设备支持）：首字节 `0x52`，`value[2]` 为状态值；APK 认为 `value[2]==230 && value[3]==57` 表示开启
  （`…:558-569`）。B9X 当前是否使用 0x20 mode=3 而非 0x52 尚待真机确认。

### 5.14 SDK 中其余命令（遗留/未在官方当前 App 抓包出现）

| 命令 | 帧 | APK 位置 | 说明 / 风险 |
|---|---|---|---|
| 打开读通知 | `13` | `…:637-639` | 当前 App 不发送；设备自动推状态 |
| 重置 Flash | `FF 0A` | `…:671-673` | 危险，勿调用 |
| 设置制冷档 | `12 <v>` | `…:675-677` | 旧 B3/B5 接口 |
| 设置风扇档 | `11 <v>` | `…:918-920` | 旧接口 |
| 关/开冷端 | `26 <on?0:1>`（2 字节） | `…:207-209` | **与 0x26 Freeze 冲突，禁止使用**：`offOnCold(false)` 发出的 `26 01` 是 Freeze 开启帧的前缀 |
| 关/开风扇 | `25 <on?0:1>` | `…:211-213` | 旧接口，抓包未出现 |
| 总写模式参数 | `34 <v0> <v1> … 00` | `…:904-916` | 末字节补 0；语义未知 |
| 设置最大制冷/风扇上限 | `33 <cold20W> <cold30W> <cold> <wind20W> <wind30W> <windNormal>` | `…:790-792`、`WaspwingMethodHandler.java:342-359` | Flutter 桥暴露；含义为按供电档限制制冷/风扇上限（对应翻译“制冷片强度上限/风扇转速上限”）。抓包未出现 |
| 温度保护开关 | `32 00 <on>` / `32 01 <on>` | `…:215-226` | 00=过冷保护(low)，01=过热保护(high)；值 1=开启（由旧“过冷保护”开关 checked 状态推断）。抓包未出现 |
| 写设备 ID | `30 <id>` | `…:950-952` | 语义未知 |
| 旧版关灯/开灯带参 | `10 FF <ledMode> <speed> <r> <g> <b>` | `…:931-937` | Flutter 桥 `updateLed` |

> 安全提醒（[抓包] 仓库实测警告）：部分飞智固件在收到未知 opcode 时可能复位甚至擦除固件。
> Rust 实现应严格限制为**官方 App 抓包出现过的 12 类命令**（`10/20/21/22/24/26/50/51/52/60/61/A5`），
> 其余只在明确需要且已在小范围测试时使用。

## 6. 解析与同步建议（Rust）

1. 通知到达：先看 `frame[0]`：
   - `0x13`：状态帧，至少 20 字节。
   - `0x22`/`0x24`/`0x41`/`0x42`/`0x51`/`0x52`/`0x61`/`0xA5`：按上述表解析，只用各自有效偏移，忽略尾部残留。
   - 其他且 `len>5`：固件版本 ASCII，取前 5 个字符。
2. 命令发送：单写者串行队列，任意两帧间隔 ≥30 ms（APK 实际补到 35 ms）；优先 `write with response`；单命令 100 ms 无回调可继续下一帧（B9X 状态 1 Hz 推送是独立通道）。
3. 状态同步：连接后无需主动请求状态，等首帧 0x13；收到后补发 `51 00`、`22 04`、`24 00`、`61`（以及握手 `A5 A0 00 00`，因为固件版本推送可能早于订阅完成而丢失，握手响应里也含 MAC）。
4. 设备切换模式或 LED 效果后，状态帧中 `runMode`/`ledType` 变化时发 `51 00` 刷新 LED 配置；`runMode` 变为 4 或曲线未加载时发 `22 04`。
5. 两帧 LED 配置（>4 色）必须**连续写入**，中间不要插入其他命令（同一写队列顺序即可）；第二帧失败时重发整套，避免设备半更新。
6. 温度用 §5.1 的负数公式；定时剩余分钟按 u16 大端（`[18]<<8 | [19]`）。
7. 设备可能推送定时帧 `0x61` 与握手帧 `0xA5`；状态帧本身也带 LED 类型/定时信息，可作为主数据源。

## 7. 尚未确认 / 未抓包项

- 状态帧 [17] bit1 `runningInMaxLevel` 的真实含义（抓包常态为 1，UI/Flutter 事件均未使用）。
- 状态帧 [17] bit6 `timedCountdownInMinute` 与 [18][19] 在“剩余不足 1 分钟”时的单位切换行为。
- 定时关机分钟数 >255 的高位字节（代码为 16 位大端，但抓包只用了 ≤255）。
- `0x52` 实验模式在 B9X 上是否生效（抓包无响应）。
- 专家模式 mode=3 的完整参数语义、`setMaxColdLevel(0x33)`、`setRunModeParamAll(0x34)`、`writeDeviceId(0x30)`、`0x32` 保护开关方向（均只在 SDK/桥代码中出现，官方 App 抓包未见）。
- 状态帧 [1] `ipType` 除 0/10/11 外是否还有其他取值。
- `0x24` 与 `0xA5` 响应中 MAC 在 [9..14] 与 [10..15] 的差异：按 APK 代码与抓包实例，`A5 A0` 帧前 2 字节为头，随后 10 字节标识（[2..11]）后紧接 6 字节逆序 MAC（[9..14]）；实现时以实际抓包帧为准（示例已验证）。

## 8. 版本对照核验（7.2.10.7 vs 7.2.11.2）

对 7.2.10.7 与 7.2.11.2 两个版本的官方游戏厅安装包做了只读反编译核验：

| 项 | 7.2.10.7 | 7.2.11.2 |
|---|---|---|
| 包名 | `com.fdg.flashplay.farsee` | `com.fdg.flashplay.farsee` |
| versionName | `7.2.10.7` | `7.2.11.2` |
| versionCode | `2026051821` | `2026101314` |

**核对方式**：`aapt2 dump badging` 取包信息；两包 `classes*.dex` 用同一版 jadx 1.5.1 反编译后，对
`com/flydigi/sdk/waspwing`、`com/flydigi/device_manager/ui/detail/waspwing`（含 `b9/`、`led/`、`runmode/`）、
`com/flydigi/sdk/bluetooth` 及 `ib/`、`wu/l`、`od/n` 做去除混淆字段编号后的逐行语义 diff，并人工复核常量取值。

**核对结果：B9X 蓝牙协议常量完全一致，无任何协议行为差异。**

| 核对项 | 结果 |
|---|---|
| GATT UUID（FFE0/FFE1/FFE4/2902） | 一致（`WaspWingDataInteractionController` 语义 diff = 0） |
| 全部 opcode 与命令字节（10/11/12/13/20/21/22/24/25/26/30/32/33/34/40/41/42/50/51/52/60/61/A5/FF0A） | 一致；`wu.l` 常量表值 16/32/48/64/80/96 一致，`oe.a` 常量一致 |
| 状态帧 `0x13` 解析偏移与位域（[1]–[19]、[17] 各位） | 一致（解析方法语义 diff = 0） |
| `WaspWingInfo` 全部常量、`RunMode`/`LedType`/`OverclockLevel`/`IpType`/`DeviceCode`/`BluetoothName` | 一致（仅见下方 LedType 一处新增枚举） |
| 预设参数（Smart 静音/极寒、Fixed 节能/强劲/极强、专家模式 184、默认曲线 `[2,2,2,2,8,8,8,8,9]`、温度点 `-12..12`） | 一致（`b9/RunModeItem`、`CustomModeCurveEditActivity` 语义 diff = 0；`od.n` 常量 0/179/181/184/178 一致） |
| LED 效果表（11 种效果的顺序/编号/控速/控色）、速度表 `f16970v`、默认调色板、20 字节帧布局与校验和 `ib/b.a` | 一致（`LedActivity` 全部语义 diff = 0，static 初始化块逐字节相同） |
| 定时关机 / 保护 / 超频体验 / 温度历史 / Flutter 桥参数映射 | 一致（`TimedShutdownActivity`、`StatisticsActivity`、`ProtectionActivity`、`WaspwingMethodHandler` 语义 diff = 0） |
| `assets/flutter_assets/packages/waspwing/` 与 `assets/flutter_assets/assets/` 资源（翻译、图片等，共 79 项） | 逐文件 SHA-256 全部一致 |
| Flutter Dart 侧（`libapp.so`） | 二进制哈希不同（Flutter 引擎 `libflutter.so` 11,037,032→11,317,712 字节，属引擎版本变化重构快照）；但 37 个 `package:waspwing/...` 源路径集合一致、waspwing 相关可读符号集合一致（仅私有哈希后缀不同）、`zh.json` 等资源逐文件一致，未见 B9X 能力/预设/灯效项增删 |

**发现的唯一 WaspWing 常量差异（非协议差异）**：

- `com/flydigi/sdk/waspwing/LedType.java`：7.2.11.2 比 7.2.10.7 **新增** `public static final int LED_TYPE_THEME = 22;`。
  7.2.10.7 的 `LedType` 没有该常量；两版本 B9X 的 Java LED 选择器列表（`LedActivity.y4`，11 种效果）均未引用它，
  也不参与任何帧格式/长度/校验，故不影响本协议文档的全部内容。

**其他非协议差异**：`R.java` 资源 ID 变化、若干接口名 `InterfaceC0423a → C0424a`、dex/混淆编号整体 ±3 的偏移
（例如 `f60925s`→`f60928s`、`f46979t`→`f46982t`，取值相同）。这些均不影响协议。

**结论**：7.2.10.7 与 7.2.11.2 协议核对一致，本文档对两个版本均适用；B9X 协议帧、偏移、预设、LED 表完全一致（两者仅有非协议差异，见上）。
