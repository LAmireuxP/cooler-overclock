package com.cooler.overclock.core

import android.content.Context
import android.os.SystemClock
import com.cooler.overclock.ble.BleCentral
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class LinkState { DISCONNECTED, CONNECTING, CONNECTED, DEMO }

/**
 * Single source of truth for the app: owns the native session handle, the
 * 15 ms tick loop driving `tickJson`, the Android BLE transport glue and the
 * observable UI state (snapshot / scan results / theme / messages).
 */
class B9xRepository(context: Context) {

    private val appContext = context.applicationContext
    private val ble = BleCentral(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = appContext.getSharedPreferences("b9x_prefs", Context.MODE_PRIVATE)

    @Volatile
    private var handle: Long = 0L

    /** Generation of the BLE connection that owns [handle]; 0 when not a BLE link. */
    @Volatile
    private var activeBleGeneration: Long = 0L

    @Volatile
    private var closed: Boolean = false

    /** True while the activity is started; background throttles/pauses the tick loop. */
    @Volatile
    private var foreground: Boolean = true

    /** Conflated wake signal so actions / resuming foreground skip the background wait. */
    private val tickWake = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var tickJob: Job? = null

    @Volatile
    private var scanTimeoutJob: Job? = null

    @Volatile
    private var connectTimeoutJob: Job? = null

    @Volatile
    private var updateJob: Job? = null

    @Volatile
    private var lastSnapshotJson: String? = null

    @Volatile
    private var lastRawTickJson: String? = null

    /** Serialises session lifecycle transitions across UI thread, tick thread and BLE binder callbacks. */
    private val sessionLock = Any()

    val snapshot: MutableStateFlow<Snapshot?> = MutableStateFlow(null)
    val models: MutableStateFlow<List<ModelInfo>> = MutableStateFlow(emptyList())
    val scanned: MutableStateFlow<List<ScannedDevice>> = MutableStateFlow(emptyList())
    val scanning: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val scanError: MutableStateFlow<String?> = MutableStateFlow(null)
    val linkState: MutableStateFlow<LinkState> = MutableStateFlow(LinkState.DISCONNECTED)
    val connectingMac: MutableStateFlow<String?> = MutableStateFlow(null)
    val demoModel: MutableStateFlow<String> = MutableStateFlow(prefs.getString("demo_model", "b9x") ?: "b9x")
    val demoTier: MutableStateFlow<Int> = MutableStateFlow(prefs.getInt("demo_tier", 2).coerceIn(0, 2))
    val themeMode: MutableStateFlow<ThemeMode> = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString("theme_mode", "SYSTEM") ?: "SYSTEM") }
            .getOrDefault(ThemeMode.SYSTEM)
    )
    val autoCheckUpdate: MutableStateFlow<Boolean> = MutableStateFlow(prefs.getBoolean("auto_check_update", true))
    val updateChannel: MutableStateFlow<UpdateChannel> = MutableStateFlow(
        UpdateChannel.fromPref(prefs.getString("update_channel", UpdateChannel.STABLE.prefValue))
    )
    val updateState: MutableStateFlow<UpdateState> = MutableStateFlow(UpdateState())
    val messages: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16)

    /** Timestamped live cold/hot temperature samples, recorded at ~1 Hz. */
    val liveTempHistory: MutableStateFlow<List<TempSample>> = MutableStateFlow(emptyList())

    /** Wall-clock time the current on-board `0x40` history was assigned, 0 when none. */
    val deviceTempHistoryFetchedAtMs: MutableStateFlow<Long> = MutableStateFlow(0L)

    /** True when the native core could not be loaded (UI falls back to a local demo state). */
    val nativeUnavailable: Boolean get() = !B9xNativeCore.isAvailable

    private val scannedByMac = ConcurrentHashMap<String, ScannedDevice>()

    private val ledSyncThrottle = LedSyncThrottle()

    private val tempRecorder = TempHistoryRecorder()

    @Volatile
    private var lastDeviceTempHistory: List<Int> = emptyList()

    private val bleListener = object : BleCentral.Listener {
        override fun onScanningChanged(scanning: Boolean, error: String?) {
            this@B9xRepository.scanning.value = scanning
            scanError.value = error
            if (!scanning) {
                scanTimeoutJob?.cancel()
                scanTimeoutJob = null
            }
        }

        override fun onDeviceFound(mac: String, advertisedName: String, rssi: Int) {
            val model = parseMatchDevice(B9xNativeCore.Safe.matchDeviceJson(advertisedName, rssi))
            if (model == null) {
                // Some phones report the name only after a later advertisement; ignore silently.
                return
            }
            val existing = scannedByMac[mac]
            if (existing == null || rssi > existing.rssi || existing.advertisedName != advertisedName) {
                scannedByMac[mac] = ScannedDevice(model, mac, rssi, advertisedName)
                scanned.value = scannedByMac.values.sortedWith(
                    compareByDescending<ScannedDevice> { it.rssi }.thenBy { it.model.displayName }
                )
            }
        }

        override fun onGattConnecting(mac: String) {
            connectingMac.value = mac
        }

        override fun onGattReady(generation: Long) {
            synchronized(sessionLock) {
                cancelConnectTimeout()
                val h = handle
                if (generation != activeBleGeneration ||
                    linkState.value != LinkState.CONNECTING ||
                    h <= 0L
                ) return
                linkState.value = LinkState.CONNECTED
                connectingMac.value = null
                B9xNativeCore.Safe.onConnected(h)
                startTick(h)
                toast("散热器已连接")
            }
        }

        override fun onGattDisconnected(generation: Long, reportedError: Boolean) {
            synchronized(sessionLock) {
                cancelConnectTimeout()
                if (generation != activeBleGeneration) return
                val state = linkState.value
                if (state != LinkState.CONNECTED && state != LinkState.CONNECTING) return
                val wasConnecting = state == LinkState.CONNECTING
                activeBleGeneration = 0L
                linkState.value = LinkState.DISCONNECTED
                connectingMac.value = null
                teardownSession()
                // failAndDisconnect / status-carrying disconnects already pushed a
                // specific onError toast; only show the generic one when silent.
                if (!reportedError) {
                    toast(if (wasConnecting) "连接散热器失败" else "连接已断开")
                }
            }
        }

        override fun onNotifyData(generation: Long, bytes: ByteArray) {
            if (generation != activeBleGeneration) return
            val h = handle
            val state = linkState.value
            // Accept notifications while CONNECTING too: coolers push their ASCII
            // firmware version immediately after CCCD enable, often before
            // onDescriptorWrite triggers onGattReady().
            if (h > 0L && (state == LinkState.CONNECTED || state == LinkState.CONNECTING)) {
                B9xNativeCore.Safe.onNotify(h, bytes)
            }
        }

        override fun onWriteComplete(generation: Long, status: Int) {
            if (generation != activeBleGeneration) return
            val h = handle
            if (h > 0L && linkState.value == LinkState.CONNECTED) {
                B9xNativeCore.Safe.onWriteDone(h, status)
            }
        }

        override fun onError(message: String) {
            // Connection / GATT errors are toasts only; scanError is reserved
            // for scan failures so the landing page never shows a connect error
            // in the scan-status line.
            toast(message)
        }
    }

    init {
        val loaded = parseModels(B9xNativeCore.Safe.listAllModelsJson())
        models.value = if (loaded.isNotEmpty()) loaded else FALLBACK_MODELS
        ble.listener = bleListener
        // Cold start always lands on the dedicated "connect device" page:
        // snapshot stays null and linkState stays DISCONNECTED until the user
        // scans a real cooler or explicitly opts into offline demo mode.
        snapshot.value = null
        linkState.value = LinkState.DISCONNECTED
        // Silent one-shot update check on cold start when enabled.
        if (autoCheckUpdate.value) {
            checkUpdate(silent = true)
        }
    }

    fun toast(message: String) {
        if (message.isNotBlank()) messages.tryEmit(message)
    }

    // ------------------------------------------------------------------
    // Theme
    // ------------------------------------------------------------------

    fun setThemeMode(mode: ThemeMode) {
        themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    // ------------------------------------------------------------------
    // Update checking (GitHub Releases API, zero third-party dependencies)
    // ------------------------------------------------------------------

    fun setAutoCheckUpdate(enabled: Boolean) {
        autoCheckUpdate.value = enabled
        prefs.edit().putBoolean("auto_check_update", enabled).apply()
    }

    fun setUpdateChannel(channel: UpdateChannel) {
        val changed = updateChannel.value != channel
        updateChannel.value = channel
        prefs.edit().putString("update_channel", channel.prefValue).apply()
        if (changed) {
            checkUpdate(silent = false, force = true)
        }
    }

    fun checkUpdate(silent: Boolean = false, force: Boolean = false) {
        if (!force && updateJob?.isActive == true) return
        updateJob?.cancel()
        val channel = updateChannel.value
        val previous = updateState.value.result
        updateState.value = updateState.value.copy(checking = true)
        updateJob = scope.launch {
            val result = UpdateChecker.checkForUpdate(channel, APP_VERSION)
            if (!isActive) return@launch
            // Keep cold-start silent network failures out of the UI so opening
            // the About page offline never displays an unprompted red error card.
            val nextResult = if (silent && result.error != null) previous else result
            updateState.value = UpdateState(checking = false, result = nextResult)
            if (!silent) {
                when {
                    result.error != null -> toast(result.error)
                    result.hasUpdate -> toast("发现新版本 ${result.latestDisplay}")
                    else -> toast("已是最新版本 v$APP_VERSION")
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Tick loop (Rust state machine + outbound frames)
    // ------------------------------------------------------------------

    private fun isDemoLink(): Boolean =
        linkState.value == LinkState.DEMO || snapshot.value?.demoMode == true

    private fun startTick(h: Long) {
        tickJob?.cancel()
        lastSnapshotJson = null
        lastRawTickJson = null
        tickJob = scope.launch {
            while (isActive) {
                if (synchronized(sessionLock) { handle != h }) break

                // Background demo sessions pause polling entirely: wake every
                // 500 ms to re-check the foreground flag (setForeground(true)
                // wakes immediately through tickWake).
                if (!foreground && isDemoLink()) {
                    withTimeoutOrNull(BG_TICK_MS) { tickWake.receive() }
                    continue
                }

                val raw = B9xNativeCore.Safe.tickJson(h, SystemClock.elapsedRealtime())
                if (synchronized(sessionLock) { handle != h }) break

                // Steady state: the native frame is byte-identical, so skip
                // JSONObject + Snapshot construction entirely (zero allocation).
                val tick = if (isNewTickJson(raw, lastRawTickJson)) {
                    parseRawTickResult(raw).also { parsed ->
                        lastRawTickJson = nextCachedRawTickJson(raw, parsed.outboundHex.isNotEmpty())
                    }
                } else {
                    null
                }

                var hasOutbound = false
                if (tick != null) {
                    val snapJson = tick.snapshotJson
                    val snapshotChanged = snapJson != null && snapJson != lastSnapshotJson
                    if (snapshotChanged) {
                        lastSnapshotJson = snapJson
                        tick.snapshotObject?.let { obj ->
                            val s = parseSnapshot(obj)
                            // Re-check under sessionLock so a cancelled tick can
                            // never write a stale snapshot after stopTick().
                            val accepted = synchronized(sessionLock) {
                                if (handle != h || !isActive) {
                                    false
                                } else {
                                    snapshot.value = s
                                    if (s.demoMode) linkState.value = LinkState.DEMO
                                    syncLedConfigIfNeeded(s)
                                    val history = s.tempHistory
                                    if (history.isEmpty()) {
                                        // 0x41 cleared the on-board history: forget the
                                        // previous batch but keep the old timestamp so a
                                        // failed refresh never looks like a completed one.
                                        lastDeviceTempHistory = emptyList()
                                    } else if (history != lastDeviceTempHistory ||
                                        deviceTempHistoryFetchedAtMs.value == 0L
                                    ) {
                                        lastDeviceTempHistory = history
                                        deviceTempHistoryFetchedAtMs.value = System.currentTimeMillis()
                                    }
                                    true
                                }
                            }
                            if (!accepted) break
                        }
                    }
                    if (tick.outboundHex.isNotEmpty()) {
                        hasOutbound = true
                        for (hex in tick.outboundHex) {
                            val canWrite = synchronized(sessionLock) {
                                handle == h && isActive &&
                                    linkState.value == LinkState.CONNECTED &&
                                    snapshot.value?.demoMode != true
                            }
                            if (!canWrite) break
                            val ok = ble.write(hexToBytes(hex))
                            if (!ok) B9xNativeCore.Safe.onWriteDone(h, 1)
                        }
                    }
                }

                // Record at ~1 Hz from the cached snapshot: steady temperature
                // keeps the curve alive without re-parsing JSON.
                synchronized(sessionLock) {
                    if (handle == h && isActive) {
                        snapshot.value?.let { s ->
                            tempRecorder.record(s)?.let { list -> liveTempHistory.value = list }
                        }
                    }
                }

                // Foreground: 15 ms. Background real BLE: 500 ms idle, back to
                // 15 ms while outbound frames are draining or on an action wake.
                if (foreground || hasOutbound) {
                    delay(TICK_MS)
                } else {
                    withTimeoutOrNull(BG_TICK_MS) { tickWake.receive() }
                }
            }
        }
    }

    private fun stopTick() {
        tickJob?.cancel()
        tickJob = null
    }

    fun clearLiveTempHistory() {
        tempRecorder.clear()
        liveTempHistory.value = emptyList()
    }

    /** Wipe both live and device-history tracking so a new session starts clean. */
    private fun resetTempHistory() {
        tempRecorder.clear()
        liveTempHistory.value = emptyList()
        deviceTempHistoryFetchedAtMs.value = 0L
        lastDeviceTempHistory = emptyList()
    }

    private fun teardownSession() {
        synchronized(sessionLock) {
            stopTick()
            activeBleGeneration = 0L
            val h = handle
            handle = 0L
            lastSnapshotJson = null
            lastRawTickJson = null
            ledSyncThrottle.reset()
            resetTempHistory()
            if (h > 0L) {
                B9xNativeCore.Safe.onDisconnected(h)
                B9xNativeCore.Safe.destroySession(h)
            }
            snapshot.value = null
        }
    }

    /**
     * Gentle fallback `51 00` read-back when the active effect is configurable
     * but `ledConfig` is missing or stale (the Rust session already queries on
     * effect/mode changes; this covers late light-on / dropped replies).
     */
    fun syncLedConfigIfNeeded(
        snapshot: Snapshot?,
        nowMs: Long = SystemClock.elapsedRealtime(),
    ) {
        val h = handle
        if (h <= 0L) return
        if (!ledSyncThrottle.shouldSend(snapshot, nowMs)) return
        B9xNativeCore.Safe.sendActionJson(h, LED_SYNC_ACTION)
    }

    // ------------------------------------------------------------------
    // Demo closed-loop sessions
    // ------------------------------------------------------------------

    fun startDemo(
        modelCode: String = demoModel.value,
        tier: Int = demoTier.value,
        silent: Boolean = false,
    ) {
        if (closed) return
        val code = modelCode.lowercase().ifEmpty { "b9x" }
        val t = tier.coerceIn(0, 2)
        synchronized(sessionLock) {
            cancelScanTimeout()
            cancelConnectTimeout()
            ble.disconnect()
            teardownSession()
            demoModel.value = code
            demoTier.value = t
            prefs.edit().putString("demo_model", code).putInt("demo_tier", t).apply()
            scanning.value = false
            connectingMac.value = null

            val h = B9xNativeCore.Safe.createSession(code, true)
            if (h <= 0L) {
                // Native library not present: keep the UI alive with a local fallback.
                linkState.value = LinkState.DEMO
                snapshot.value = fallbackSnapshot(code, t)
                if (!silent) toast("原生核心未加载，已进入离线演示占位模式")
                return
            }
            handle = h
            linkState.value = LinkState.DEMO
            B9xNativeCore.Safe.setDemoModel(h, code, t)
            B9xNativeCore.Safe.onConnected(h)
            startTick(h)
        }
        if (!silent) {
            val name = models.value.firstOrNull { it.modelCode == code }?.displayName ?: code
            toast("已切换到演示模式：$name · ${tierLabel(t)}")
        }
    }

    /** Switch demo model / power tier while staying in the same demo session. */
    fun switchDemo(modelCode: String = demoModel.value, tier: Int = demoTier.value) {
        val code = modelCode.lowercase().ifEmpty { "b9x" }
        val t = tier.coerceIn(0, 2)
        demoModel.value = code
        demoTier.value = t
        prefs.edit().putString("demo_model", code).putInt("demo_tier", t).apply()
        resetTempHistory()
        val switched = synchronized(sessionLock) {
            val h = handle
            val snap = snapshot.value
            if (linkState.value == LinkState.DEMO && h > 0L && snap?.demoMode == true) {
                B9xNativeCore.Safe.setDemoModel(h, code, t)
                true
            } else {
                false
            }
        }
        if (!switched) startDemo(code, t)
    }

    private fun tierLabel(tier: Int): String = when (tier) {
        0 -> "10W"
        1 -> "20W"
        else -> "30W"
    }

    // ------------------------------------------------------------------
    // Real BLE device
    // ------------------------------------------------------------------

    fun connectTo(device: ScannedDevice): Boolean {
        if (closed) return false
        if (!ble.hasPermissions()) {
            toast("请先授予蓝牙权限")
            return false
        }
        synchronized(sessionLock) {
            cancelScanTimeout()
            cancelConnectTimeout()
            ble.stopScan()
            teardownSession()
            scanned.value = scannedByMac.values.sortedWith(
                compareByDescending<ScannedDevice> { it.rssi }.thenBy { it.model.displayName }
            )
            linkState.value = LinkState.CONNECTING
            connectingMac.value = device.mac
            val h = B9xNativeCore.Safe.createSession(device.model.modelCode, false)
            if (h <= 0L) {
                linkState.value = LinkState.DISCONNECTED
                connectingMac.value = null
                toast("无法创建会话（原生核心未加载）")
                return false
            }
            handle = h
            val generation = ble.connect(device.mac)
            if (generation <= 0L) {
                linkState.value = LinkState.DISCONNECTED
                connectingMac.value = null
                teardownSession()
                toast("连接失败，请确认蓝牙已开启并已授予权限")
                return false
            }
            activeBleGeneration = generation
            startConnectTimeout(h)
            return true
        }
    }

    fun disconnect() {
        synchronized(sessionLock) {
            cancelConnectTimeout()
            ble.disconnect()
            linkState.value = LinkState.DISCONNECTED
            connectingMac.value = null
            teardownSession()
        }
    }

    private fun startConnectTimeout(targetHandle: Long) {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            val timedOut = synchronized(sessionLock) {
                if (handle == targetHandle && linkState.value == LinkState.CONNECTING) {
                    ble.disconnect()
                    linkState.value = LinkState.DISCONNECTED
                    connectingMac.value = null
                    teardownSession()
                    true
                } else {
                    false
                }
            }
            if (timedOut) toast("连接超时，请确认散热器已开机并靠近手机")
        }
    }

    private fun cancelConnectTimeout() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
    }

    private fun cancelScanTimeout() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
    }

    // ------------------------------------------------------------------
    // Scan
    // ------------------------------------------------------------------

    fun startScan() {
        cancelScanTimeout()
        scanError.value = null
        scannedByMac.clear()
        scanned.value = emptyList()
        ble.startScan()
        if (scanning.value) {
            scanTimeoutJob = scope.launch {
                delay(SCAN_TIMEOUT_MS)
                ble.stopScan()
            }
        }
    }

    fun stopScan() {
        cancelScanTimeout()
        ble.stopScan()
    }

    fun hasBlePermissions(): Boolean = ble.hasPermissions()

    // ------------------------------------------------------------------
    // Actions (JSON contract, §6)
    // ------------------------------------------------------------------

    fun sendAction(type: String, build: JSONObject.() -> Unit = {}) {
        val h = handle
        if (h <= 0L) {
            toast("请先连接散热器")
            return
        }
        val payload = JSONObject().put("type", type).apply(build).toString()
        val err = B9xNativeCore.Safe.sendActionJson(h, payload)
        if (err.isNotEmpty()) {
            toast(err)
        } else if (!foreground) {
            // Wake the throttled background tick loop so the action's outbound
            // frame is produced immediately.
            tickWake.trySend(Unit)
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** Foreground 15 ms polling; background pauses demo and throttles real BLE to 500 ms. */
    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active) tickWake.trySend(Unit)
    }

    fun close() {
        closed = true
        ble.listener = null
        synchronized(sessionLock) {
            cancelScanTimeout()
            cancelConnectTimeout()
            ble.disconnect()
            teardownSession()
        }
        scope.cancel()
    }

    // ------------------------------------------------------------------
    // Fallback snapshot (only when libb9x_core.so is missing)
    // ------------------------------------------------------------------

    private fun fallbackSnapshot(modelCode: String, tier: Int): Snapshot {
        val name = FALLBACK_MODELS.firstOrNull { it.modelCode == modelCode } ?: FALLBACK_MODELS.last()
        val isB9x = name.modelCode == "b9x"
        val smart = listOf(
            SmartPreset(0, "静音", "Silent", 6, 4000, 145, 4000, 145),
            SmartPreset(1, "极寒", "Max", 0, 5500, 175, 5500, 175),
        )
        val fixed = listOf(
            FixedPreset(0, "节能", "Energy saving", 145, 4000),
            FixedPreset(1, "强劲", "Strong", 155, 4500),
            FixedPreset(2, "极强", "Max", 175, 5700),
        )
        val ledEffects = listOf(
            LedEffectCap(12, "变频旋转", 0, 0, false, false, false),
            LedEffectCap(3, "流光", 1, 1, true, false, false),
            LedEffectCap(6, "渐变", 2, 8, true, false, true),
            LedEffectCap(5, "呼吸", 2, 8, true, false, true),
            LedEffectCap(4, "切换", 2, 8, true, false, true),
            LedEffectCap(11, "常亮", 1, 1, false, false, true),
            LedEffectCap(16, "多色旋转", 2, 8, true, false, true),
            LedEffectCap(17, "跳动", 2, 2, false, false, true),
            LedEffectCap(19, "律动", 1, 1, false, true, true),
            LedEffectCap(20, "赛博朋克", 0, 0, false, false, false),
            LedEffectCap(21, "碰撞", 2, 8, true, false, true),
        )
        val caps = Capabilities(
            modelCode = name.modelCode,
            shortName = name.shortName,
            displayName = name.displayName,
            smartPresets = smart,
            fixedPresets = fixed,
            coldPresets = listOf(145, 155, 175),
            modeTabs = if (isB9x) listOf("智能", "固定", "自由", "专家") else listOf("智能", "固定", "专家"),
            modeTabRunModes = if (isB9x) listOf(0, 1, 4, 3) else listOf(0, 1, 3),
            fanMin = 4000, fanMax = 5700, fanStep = 100, fanSlider = true,
            fixedSupported = true, supportsOverclockMode = true,
            regularCold = 92,
            expertTargetMin = 0, expertTargetMax = 20,
            expertWindMin = 4000, expertWindMax = 5500, expertColdMax = 184,
            supportsSmart = true, supportsCustomCurve = isB9x, customCurvePoints = 9,
            supportsExpert = true, supportsQuickSwitch = true, supportsTimedShutdown = true,
            supportsFreeze = true, supportsProtectionSwitch = true, supportsProtectionAlerts = true,
            supportsLedSwitch = true, supportsTempHistory = true,
            powerTierMode = "threeTier10_20_30W",
            ledCapability = "fullEffects", ledConfigurable = true, ledEditableColors = true,
            ledEffectsForCurrentMode = ledEffects,
        )
        val temp = -8.4 + tier * 0.6
        return Snapshot(
            modelCode = name.modelCode,
            shortName = name.shortName,
            displayName = name.displayName,
            variantName = "标准版",
            demoMode = true,
            connected = true,
            firmware = "0.3.1",
            // Fictional values for the offline placeholder state (no real device data).
            mac = "02:11:22:33:44:55",
            uuid = "000000000000000000",
            uuidBytes = List(10) { 0 },
            hasStatus = true,
            coldTempC = temp,
            hotTempC = 34,
            fanRpm = if (tier == 2) 5700 else 4500,
            windSetpoint = if (tier == 2) 5700 else 4500,
            coldLevel = 175,
            coldLevelOverclock = if (name.modelCode.startsWith("b5")) 173 else 0,
            windLevelOverclock = if (name.modelCode.startsWith("b5")) 134 else 0,
            coldOutput = 175,
            coldIntensity = "极强",
            powerTier = tier,
            powerTierMode = "threeTier10_20_30W",
            overclockUsable = tier != 0,
            runMode = 0,
            targetTemp = 6,
            lightOn = true,
            ledEffect = 5,
            ledEffectName = "呼吸",
            coldProtectionOn = true,
            ledConfig = LedConfigInfo(5, "呼吸", 5, "medium", 80, 0, listOf("#FF0000", "#FF6A00")),
            customCurve = listOf(5, 5, 5, 6, 7, 8, 8, 8, 8),
            timedShutdown = TimedShutdownInfo(false, false, 0, 0, 0),
            tempHistory = emptyList(),
            capabilities = caps,
        )
    }

    private companion object {
        const val TICK_MS = 15L
        const val BG_TICK_MS = 500L
        const val SCAN_TIMEOUT_MS = 20_000L
        const val CONNECT_TIMEOUT_MS = 12_000L
        const val LED_SYNC_ACTION = """{"type":"requestLedSync"}"""
    }
}
