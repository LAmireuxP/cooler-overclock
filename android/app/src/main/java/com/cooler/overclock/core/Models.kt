package com.cooler.overclock.core

import org.json.JSONArray
import org.json.JSONObject

/** One of the 10 official Flydigi cooler models (`listAllModelsJson` entry). */
data class ModelInfo(
    val modelCode: String,
    val btName: String,
    val displayName: String,
    val shortName: String,
    val family: String,
)

data class ScannedDevice(
    val model: ModelInfo,
    val mac: String,
    val rssi: Int,
    val advertisedName: String,
)

data class SmartPreset(
    val index: Int,
    val name: String,
    val nameEn: String,
    val targetTemp: Int,
    val wind: Int,
    val cold: Int,
    val windOverclock: Int,
    val coldOverclock: Int,
)

data class FixedPreset(
    val index: Int,
    val name: String,
    val nameEn: String,
    val cold: Int,
    val wind: Int?,
)

data class LedEffectCap(
    val id: Int,
    val name: String,
    val minColors: Int,
    val maxColors: Int,
    val supportsSpeed: Boolean,
    val supportsColorMode: Boolean,
    val editableColors: Boolean,
) {
    /** Choice-only effects (变频旋转 / 赛博朋克) can only be selected via setLedEffectOnly. */
    val choiceOnly: Boolean get() = maxColors <= 0
}

data class ColdIntensityThresholds(
    val weakMax: Int = 145,
    val mediumMax: Int = 155,
    val strongMax: Int = 175,
    val weakInclusive: Boolean = false,
    val mediumInclusive: Boolean = false,
)

data class Capabilities(
    val modelCode: String = "",
    val shortName: String = "",
    val displayName: String = "",
    val smartPresets: List<SmartPreset> = emptyList(),
    val fixedPresets: List<FixedPreset> = emptyList(),
    val coldPresets: List<Int> = emptyList(),
    val modeTabs: List<String> = emptyList(),
    val modeTabRunModes: List<Int> = emptyList(),
    val fanMin: Int = 0,
    val fanMax: Int = 0,
    val fanStep: Int = 1,
    val fanSlider: Boolean = false,
    val fixedSupported: Boolean = false,
    val voltageSemantics: Boolean = false,
    val fixedIsOverclock: Boolean = false,
    val supportsOverclockMode: Boolean = false,
    val regularCold: Int? = null,
    val overclockCold: Int? = null,
    val overclockWind: Int? = null,
    val overclockColdValues: List<Int> = emptyList(),
    val fixedDescription: String = "",
    val expertTargetMin: Int? = null,
    val expertTargetMax: Int? = null,
    val expertWindMin: Int? = null,
    val expertWindMax: Int? = null,
    val expertColdMax: Int? = null,
    val supportsSmart: Boolean = false,
    val supportsCustomCurve: Boolean = false,
    val customCurvePoints: Int = 9,
    val supportsExpert: Boolean = false,
    val supportsQuickSwitch: Boolean = false,
    val supportsTimedShutdown: Boolean = false,
    val supportsFreeze: Boolean = false,
    val supportsProtectionSwitch: Boolean = false,
    val supportsProtectionAlerts: Boolean = true,
    val supportsLedSwitch: Boolean = true,
    val supportsTempHistory: Boolean = false,
    val supportsExperimentalMode: Boolean = false,
    val supportsExperimentalSet: Boolean = false,
    val powerTierMode: String = "none",
    val ledCapability: String = "none",
    val ledConfigurable: Boolean = false,
    val ledEditableColors: Boolean = false,
    val ledSmartControlDynamic: Boolean = false,
    val ledAlwaysOnMinFirmware: String? = null,
    val ledEffectsForCurrentMode: List<LedEffectCap> = emptyList(),
    val coldIntensityThresholds: ColdIntensityThresholds = ColdIntensityThresholds(),
) {
    val hasLedEffects: Boolean get() = ledCapability != "none" && ledCapability != "switchOnly"

    /** Map raw `runMode` to the tab index (per JNI_CONTRACT §5). */
    fun tabIndexForRunMode(runMode: Int): Int {
        val idx = modeTabRunModes.indexOf(runMode)
        if (idx >= 0) return idx
        return when {
            modeTabRunModes.isEmpty() -> 0
            runMode == 0 && 0 in modeTabRunModes -> modeTabRunModes.indexOf(0)
            runMode == 4 && 4 in modeTabRunModes -> modeTabRunModes.indexOf(4)
            runMode == 3 && 3 in modeTabRunModes -> modeTabRunModes.indexOf(3)
            else -> modeTabRunModes.indexOf(1).takeIf { it >= 0 } ?: 0
        }
    }
}

data class LedConfigInfo(
    val effect: Int,
    val effectName: String,
    val speed: Int,
    val speedLevel: String,
    val brightness: Int,
    val colorMode: Int,
    val colors: List<String>,
)

data class TimedShutdownInfo(
    val repeat: Boolean,
    val enabled: Boolean,
    val minutes: Int,
    val hours: Int,
    val minute: Int,
)

/** Complete aggregated state returned by `tickJson(...).snapshot`. */
data class Snapshot(
    val modelCode: String = "",
    val shortName: String = "",
    val displayName: String = "",
    val variantName: String = "标准版",
    val demoMode: Boolean = false,
    val connected: Boolean = false,
    val firmware: String = "",
    val mac: String = "",
    val uuid: String = "",
    val uuidBytes: List<Int> = emptyList(),
    val hasStatus: Boolean = false,
    val coldTempC: Double = 0.0,
    val hotTempC: Int = 0,
    val fanRpm: Int = 0,
    val windSetpoint: Int = 0,
    val coldLevel: Int = 0,
    val coldLevelOverclock: Int = 0,
    val windLevelOverclock: Int = 0,
    val coldOutput: Int = 0,
    val coldIntensity: String = "",
    val powerTier: Int = 0,
    val powerTierMode: String = "none",
    val overclockUsable: Boolean = false,
    val runMode: Int = 0,
    val targetTemp: Int = 0,
    val lightOn: Boolean = false,
    val ledEffect: Int = 0,
    val ledEffectName: String = "",
    val quickSwitchMode: Int = 0,
    val coldProtectionOn: Boolean = false,
    val hotAlarm: Boolean = false,
    val coldAlarm: Boolean = false,
    val freezeOn: Boolean = false,
    val timedRunning: Boolean = false,
    val timedRepeat: Boolean = false,
    val countdownRaw: Int = 0,
    val countdownInSeconds: Boolean = false,
    val ledConfig: LedConfigInfo? = null,
    val customCurve: List<Int> = emptyList(),
    val timedShutdown: TimedShutdownInfo? = null,
    val tempHistory: List<Int> = emptyList(),
    val capabilities: Capabilities = Capabilities(),
) {
    val isAlarm: Boolean get() = hotAlarm || coldAlarm

    /** Human power label: 10W / 20W / 30W, or "" when the model has no tier concept (B3). */
    val powerTierLabel: String
        get() = when (powerTierMode) {
            "none" -> ""
            else -> when (powerTier) {
                0 -> "10W"
                1 -> "20W"
                2 -> "30W"
                else -> "${powerTier}"
            }
        }

    val countdownMinutes: Int
        get() = if (countdownInSeconds) countdownRaw / 60 else countdownRaw

    /** Temperature string with 0.1 °C precision, e.g. `-8.4`. */
    val coldTempText: String
        get() = String.format(java.util.Locale.US, "%.1f", coldTempC)
}

/** Human-readable active mode tab name (e.g. `智能` / `固定` / `专家`), or `—`. */
fun Snapshot.modeLabel(): String {
    if (!hasStatus) return "—"
    val caps = capabilities
    val idx = caps.tabIndexForRunMode(runMode)
    return caps.modeTabs.getOrNull(idx) ?: "—"
}

/**
 * B5-family voltage code formatting (matches `format_b5_cold_level` /
 * `format_b5_wind_level` in `b9x-protocol`).
 */
fun formatB5Voltage(raw: Int): String = when (raw) {
    0 -> "--"
    19 -> "1.5V"
    38 -> "2.0V"
    57 -> "2.5V"
    77 -> "3.0V"
    95 -> "3.5V"
    115 -> "4.0V"
    134 -> "4.5V"
    153 -> "5.0V"
    173 -> "5.5V"
    else -> raw.toString()
}

/**
 * Lightweight tick frame: outbound hex + the raw snapshot object + its JSON
 * string. Parsing the `Snapshot` itself is deferred until the JSON actually
 * changed, so the 15 ms steady-state tick does zero object construction.
 */
data class RawTickResult(
    val outboundHex: List<String>,
    val snapshotJson: String?,
    val snapshotObject: JSONObject?,
)

// ---------------------------------------------------------------------------
// JSON parsing (org.json from the Android framework)
// ---------------------------------------------------------------------------

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

private fun JSONArray.stringList(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) out.add(optString(i, ""))
    return out
}

private fun JSONArray.intList(): List<Int> {
    val out = ArrayList<Int>(length())
    for (i in 0 until length()) out.add(optInt(i, 0))
    return out
}

fun parseModelInfo(obj: JSONObject): ModelInfo = ModelInfo(
    modelCode = obj.optString("modelCode", ""),
    btName = obj.optString("btName", ""),
    displayName = obj.optString("displayName", ""),
    shortName = obj.optString("shortName", ""),
    family = obj.optString("family", ""),
)

fun parseModels(json: String): List<ModelInfo> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let(::parseModelInfo)?.takeIf { it.modelCode.isNotEmpty() }
        }
    }.getOrDefault(emptyList())
}

fun parseMatchDevice(json: String): ModelInfo? {
    if (json.isBlank()) return null
    return runCatching {
        val obj = JSONObject(json)
        parseModelInfo(obj).takeIf { it.modelCode.isNotEmpty() }
    }.getOrNull()
}

private fun parseCapabilities(obj: JSONObject?): Capabilities {
    if (obj == null) return Capabilities()
    val smart = obj.optJSONArray("smartPresets")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            SmartPreset(
                index = o.optInt("index", i),
                name = o.optString("name", ""),
                nameEn = o.optString("nameEn", ""),
                targetTemp = o.optInt("targetTemp", 0),
                wind = o.optInt("wind", 0),
                cold = o.optInt("cold", 0),
                windOverclock = o.optInt("windOverclock", 0),
                coldOverclock = o.optInt("coldOverclock", 0),
            )
        }
    } ?: emptyList()
    val fixed = obj.optJSONArray("fixedPresets")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            FixedPreset(
                index = o.optInt("index", i),
                name = o.optString("name", ""),
                nameEn = o.optString("nameEn", ""),
                cold = o.optInt("cold", 0),
                wind = o.optIntOrNull("wind"),
            )
        }
    } ?: emptyList()
    val ledEffects = obj.optJSONArray("ledEffectsForCurrentMode")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            LedEffectCap(
                id = o.optInt("id", -1),
                name = o.optString("name", ""),
                minColors = o.optInt("minColors", 0),
                maxColors = o.optInt("maxColors", 0),
                supportsSpeed = o.optBoolean("supportsSpeed", false),
                supportsColorMode = o.optBoolean("supportsColorMode", false),
                editableColors = o.optBoolean("editableColors", false),
            )
        }
    } ?: emptyList()
    val thresholds = obj.optJSONObject("coldIntensityThresholds")?.let {
        ColdIntensityThresholds(
            weakMax = it.optInt("weakMax", 145),
            mediumMax = it.optInt("mediumMax", 155),
            strongMax = it.optInt("strongMax", 175),
            weakInclusive = it.optBoolean("weakInclusive", false),
            mediumInclusive = it.optBoolean("mediumInclusive", false),
        )
    } ?: ColdIntensityThresholds()

    return Capabilities(
        modelCode = obj.optString("modelCode", ""),
        shortName = obj.optString("shortName", ""),
        displayName = obj.optString("displayName", ""),
        smartPresets = smart,
        fixedPresets = fixed,
        coldPresets = obj.optJSONArray("coldPresets")?.intList() ?: emptyList(),
        modeTabs = obj.optJSONArray("modeTabs")?.stringList() ?: emptyList(),
        modeTabRunModes = obj.optJSONArray("modeTabRunModes")?.intList() ?: emptyList(),
        fanMin = obj.optInt("fanMin", 0),
        fanMax = obj.optInt("fanMax", 0),
        fanStep = obj.optInt("fanStep", 1).coerceAtLeast(1),
        fanSlider = obj.optBoolean("fanSlider", false),
        fixedSupported = obj.optBoolean("fixedSupported", false),
        voltageSemantics = obj.optBoolean("voltageSemantics", false),
        fixedIsOverclock = obj.optBoolean("fixedIsOverclock", false),
        supportsOverclockMode = obj.optBoolean("supportsOverclockMode", false),
        regularCold = obj.optIntOrNull("regularCold"),
        overclockCold = obj.optIntOrNull("overclockCold"),
        overclockWind = obj.optIntOrNull("overclockWind"),
        overclockColdValues = obj.optJSONArray("overclockColdValues")?.intList() ?: emptyList(),
        fixedDescription = obj.optString("fixedDescription", ""),
        expertTargetMin = obj.optIntOrNull("expertTargetMin"),
        expertTargetMax = obj.optIntOrNull("expertTargetMax"),
        expertWindMin = obj.optIntOrNull("expertWindMin"),
        expertWindMax = obj.optIntOrNull("expertWindMax"),
        expertColdMax = obj.optIntOrNull("expertColdMax"),
        supportsSmart = obj.optBoolean("supportsSmart", false),
        supportsCustomCurve = obj.optBoolean("supportsCustomCurve", false),
        customCurvePoints = obj.optInt("customCurvePoints", 9),
        supportsExpert = obj.optBoolean("supportsExpert", false),
        supportsQuickSwitch = obj.optBoolean("supportsQuickSwitch", false),
        supportsTimedShutdown = obj.optBoolean("supportsTimedShutdown", false),
        supportsFreeze = obj.optBoolean("supportsFreeze", false),
        supportsProtectionSwitch = obj.optBoolean("supportsProtectionSwitch", false),
        supportsProtectionAlerts = obj.optBoolean("supportsProtectionAlerts", true),
        supportsLedSwitch = obj.optBoolean("supportsLedSwitch", true),
        supportsTempHistory = obj.optBoolean("supportsTempHistory", false),
        supportsExperimentalMode = obj.optBoolean("supportsExperimentalMode", false),
        supportsExperimentalSet = obj.optBoolean("supportsExperimentalSet", false),
        powerTierMode = obj.optString("powerTierMode", "none"),
        ledCapability = obj.optString("ledCapability", "none"),
        ledConfigurable = obj.optBoolean("ledConfigurable", false),
        ledEditableColors = obj.optBoolean("ledEditableColors", false),
        ledSmartControlDynamic = obj.optBoolean("ledSmartControlDynamic", false),
        ledAlwaysOnMinFirmware = obj.optStringOrNull("ledAlwaysOnMinFirmware"),
        ledEffectsForCurrentMode = ledEffects,
        coldIntensityThresholds = thresholds,
    )
}

fun parseSnapshot(obj: JSONObject): Snapshot {
    val ledConfig = obj.optJSONObject("ledConfig")?.let {
        LedConfigInfo(
            effect = it.optInt("effect", 0),
            effectName = it.optString("effectName", ""),
            speed = it.optInt("speed", 0),
            speedLevel = it.optString("speedLevel", ""),
            brightness = it.optInt("brightness", 80),
            colorMode = it.optInt("colorMode", 0),
            colors = it.optJSONArray("colors")?.stringList() ?: emptyList(),
        )
    }
    val timed = obj.optJSONObject("timedShutdown")?.let {
        TimedShutdownInfo(
            repeat = it.optBoolean("repeat", false),
            enabled = it.optBoolean("enabled", false),
            minutes = it.optInt("minutes", 0),
            hours = it.optInt("hours", 0),
            minute = it.optInt("minute", 0),
        )
    }
    return Snapshot(
        modelCode = obj.optString("modelCode", ""),
        shortName = obj.optString("shortName", ""),
        displayName = obj.optString("displayName", ""),
        variantName = obj.optString("variantName", "标准版"),
        demoMode = obj.optBoolean("demoMode", false),
        connected = obj.optBoolean("connected", false),
        firmware = obj.optString("firmware", ""),
        mac = obj.optString("mac", ""),
        uuid = obj.optString("uuid", ""),
        uuidBytes = obj.optJSONArray("uuidBytes")?.intList() ?: emptyList(),
        hasStatus = obj.optBoolean("hasStatus", false),
        coldTempC = obj.optDouble("coldTempC", 0.0),
        hotTempC = obj.optInt("hotTempC", 0),
        fanRpm = obj.optInt("fanRpm", 0),
        windSetpoint = obj.optInt("windSetpoint", 0),
        coldLevel = obj.optInt("coldLevel", 0),
        coldLevelOverclock = obj.optInt("coldLevelOverclock", 0),
        windLevelOverclock = obj.optInt("windLevelOverclock", 0),
        coldOutput = obj.optInt("coldOutput", 0),
        coldIntensity = obj.optString("coldIntensity", ""),
        powerTier = obj.optInt("powerTier", 0),
        powerTierMode = obj.optString("powerTierMode", "none"),
        overclockUsable = obj.optBoolean("overclockUsable", false),
        runMode = obj.optInt("runMode", 0),
        targetTemp = obj.optInt("targetTemp", 0),
        lightOn = obj.optBoolean("lightOn", false),
        ledEffect = obj.optInt("ledEffect", 0),
        ledEffectName = obj.optString("ledEffectName", ""),
        quickSwitchMode = obj.optInt("quickSwitchMode", 0),
        coldProtectionOn = obj.optBoolean("coldProtectionOn", false),
        hotAlarm = obj.optBoolean("hotAlarm", false),
        coldAlarm = obj.optBoolean("coldAlarm", false),
        freezeOn = obj.optBoolean("freezeOn", false),
        timedRunning = obj.optBoolean("timedRunning", false),
        timedRepeat = obj.optBoolean("timedRepeat", false),
        countdownRaw = obj.optInt("countdownRaw", 0),
        countdownInSeconds = obj.optBoolean("countdownInSeconds", false),
        ledConfig = ledConfig,
        customCurve = obj.optJSONArray("customCurve")?.intList() ?: emptyList(),
        timedShutdown = timed,
        tempHistory = obj.optJSONArray("tempHistory")?.intList() ?: emptyList(),
        capabilities = parseCapabilities(obj.optJSONObject("capabilities")),
    )
}

/**
 * Pure dedupe rule for the 15 ms tick loop: a byte-identical raw frame needs
 * no re-parse at all. Split out so it is JVM unit-testable without org.json.
 */
fun isNewTickJson(raw: String, lastRaw: String?): Boolean = raw != lastRaw

/**
 * Cache rule for the 15 ms tick loop: a steady frame (no outbound BLE write)
 * may be cached for byte-level dedupe, but any frame carrying an outbound
 * write must never be cached — otherwise two consecutive identical outbound
 * frames with an unchanged snapshot would be dropped and the Rust `WriteQueue`
 * would stall until timeout.
 */
fun nextCachedRawTickJson(raw: String, hasOutbound: Boolean): String? =
    if (hasOutbound) null else raw

fun parseRawTickResult(json: String): RawTickResult {
    return runCatching {
        val root = JSONObject(json)
        val hex = root.optJSONArray("outboundHex")?.stringList() ?: emptyList()
        val snapObj = root.optJSONObject("snapshot")
        RawTickResult(hex, snapObj?.toString(), snapObj)
    }.getOrElse { RawTickResult(emptyList(), null, null) }
}

/** Hex string ("A5A00000") -> ByteArray; malformed input yields an empty array. */
fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim()
    if (clean.isEmpty() || clean.length % 2 != 0) return ByteArray(0)
    return runCatching {
        ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }.getOrDefault(ByteArray(0))
}

/**
 * Whether [preset] is the active Smart preset in [snapshot].
 *
 * The device only reports `runMode == 0` + a target temperature byte. Most
 * models map each preset to a distinct target temperature, but the B5 family
 * shares 16 °C between 标准 and 极寒, so when several presets carry the same
 * target temperature the device-reported overclock-slot levels
 * (`coldLevelOverclock` / `windLevelOverclock`, falling back to `coldLevel`) are
 * used to pick the exact one and never highlight two rows at once.
 */
fun isSmartPresetSelected(snapshot: Snapshot, preset: SmartPreset): Boolean {
    if (snapshot.runMode != 0 || snapshot.targetTemp != preset.targetTemp) return false
    val sameTemp = snapshot.capabilities.smartPresets.filter { it.targetTemp == preset.targetTemp }
    if (sameTemp.size <= 1) return true
    val ocCold = snapshot.coldLevelOverclock
    if (ocCold != 0) {
        val ocWind = snapshot.windLevelOverclock
        val byOverclock = sameTemp.filter {
            it.coldOverclock == ocCold && (ocWind == 0 || it.windOverclock == ocWind)
        }
        if (byOverclock.isNotEmpty()) return byOverclock.any { it.index == preset.index }
    }
    val cold = snapshot.coldLevel
    if (cold != 0) {
        val byCold = sameTemp.filter { it.cold == cold }
        if (byCold.isNotEmpty()) return byCold.any { it.index == preset.index }
    }
    return false
}

/** Fallback model list used only if the native library failed to load. */
val FALLBACK_MODELS: List<ModelInfo> = listOf(
    ModelInfo("b3", "Flydigi Waspwing2 Pro", "蜂翼 2 Pro", "B3", "GroupA_B3"),
    ModelInfo("b5", "Flydigi B5", "飞智 B5", "B5", "GroupB_B5"),
    ModelInfo("b5pro", "Flydigi B5Pro", "飞智 B5 Pro", "B5 Pro", "GroupB_B5"),
    ModelInfo("b5x", "Flydigi B5X", "飞智 B5X", "B5X", "GroupB_B5"),
    ModelInfo("b6", "Flydigi B6", "飞智 B6", "B6", "GroupC_B6"),
    ModelInfo("b6x", "Flydigi B6X", "飞智 B6X", "B6X", "GroupC_B6"),
    ModelInfo("b7", "Flydigi B7", "飞智 B7", "B7", "GroupD_B7"),
    ModelInfo("b7x", "Flydigi B7X", "飞智 B7X", "B7X", "GroupD_B7"),
    ModelInfo("b8x", "Flydigi B8X", "飞智 B8X", "B8X", "GroupE_B8_B9"),
    ModelInfo("b9x", "Flydigi B9X", "飞智 B9X", "B9X", "GroupE_B8_B9"),
)
