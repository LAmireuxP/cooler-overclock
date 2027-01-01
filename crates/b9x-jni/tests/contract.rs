//! Host-side contract tests for `b9x-jni` (`libb9x_core` core module).
//!
//! Covers:
//! * all ten models through the real closed-loop demo (simulator + session),
//! * every action JSON in the contract,
//! * safety rejections (protocol whitelist / capability / range checks),
//! * snapshot + capabilities completeness and JSON shape.

use b9x_core::core::{
    list_all_models_json, match_device_json, parse_model_code, SessionManager,
};
use b9x_protocol::CoolerModel;
use serde_json::Value;

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

/// Fixed byte frame -> uppercase hex (same encoding as `outboundHex`).
fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02X}")).collect()
}

fn parse_tick(text: &str) -> (Vec<String>, Value) {
    let value: Value = serde_json::from_str(text).expect("tickJson must be valid JSON");
    let frames = value["outboundHex"]
        .as_array()
        .expect("outboundHex array")
        .iter()
        .map(|v| v.as_str().expect("hex string").to_string())
        .collect();
    (frames, value["snapshot"].clone())
}

struct Demo {
    mgr: SessionManager,
    h: i64,
    now: i64,
}

impl Demo {
    /// Create a demo session, connect it and run ~1.3 s so the init sequence,
    /// identity replies and at least one 1 Hz status frame have arrived.
    fn connected(code: &str) -> Demo {
        let mut mgr = SessionManager::new();
        let h = mgr.create_session(code, true);
        assert!(h > 0, "handle must be > 0 for {code}");
        mgr.on_connected(h);
        // Start at a large, non-zero caller clock to prove the core normalizes
        // time (simulator time always starts at 0 on the first tick).
        let mut demo = Demo {
            mgr,
            h,
            now: 123_456_789,
        };
        let (_, snap) = demo.run(1040);
        assert_eq!(snap["connected"], Value::Bool(true));
        assert_eq!(snap["hasStatus"], Value::Bool(true));
        demo
    }

    fn tick(&mut self) -> (Vec<String>, Value) {
        let (frames, snap) = parse_tick(&self.mgr.tick_json(self.h, self.now));
        self.now += 40;
        (frames, snap)
    }

    /// Tick in 40 ms steps until `ms` elapsed; returns collected outbound
    /// frames and the latest snapshot.
    fn run(&mut self, ms: i64) -> (Vec<String>, Value) {
        let mut out = Vec::new();
        let mut snap = Value::Null;
        let mut elapsed = 0;
        while elapsed < ms {
            let (frames, s) = self.tick();
            out.extend(frames);
            snap = s;
            elapsed += 40;
        }
        (out, snap)
    }

    fn snapshot(&mut self) -> Value {
        self.run(40).1
    }

    /// Send an action JSON and collect the frames emitted over the next 120 ms
    /// (three 40 ms ticks, enough for atomic multi-frame groups).
    fn action_frames(&mut self, json: &str) -> (String, Vec<String>) {
        let result = self.mgr.send_action_json(self.h, json);
        let (frames, _) = self.run(120);
        (result, frames)
    }
}

fn assert_ok(result: &str) {
    assert_eq!(result, "", "expected success, got error: {result}");
}

fn assert_err(result: &str, needle: &str) {
    assert!(!result.is_empty(), "expected Chinese error for needle {needle}");
    assert!(
        result.contains(needle),
        "error {result:?} should contain {needle:?}"
    );
    // Error messages must be human-readable Chinese reasons.
    assert!(
        result.chars().any(|c| ('\u{4e00}'..='\u{9fff}').contains(&c)),
        "error {result:?} must contain Chinese text"
    );
}

// ---------------------------------------------------------------------------
// Model list / BLE match
// ---------------------------------------------------------------------------

#[test]
fn list_all_models_contract() {
    let list: Value = serde_json::from_str(&list_all_models_json()).unwrap();
    let array = list.as_array().unwrap();
    assert_eq!(array.len(), 10);

    let expected = [
        ("b3", "Flydigi Waspwing2 Pro", "蜂翼 2 Pro", "B3", "GroupA_B3"),
        ("b5", "Flydigi B5", "飞智 B5", "B5", "GroupB_B5"),
        ("b5pro", "Flydigi B5Pro", "飞智 B5 Pro", "B5 Pro", "GroupB_B5"),
        ("b5x", "Flydigi B5X", "飞智 B5X", "B5X", "GroupB_B5"),
        ("b6", "Flydigi B6", "飞智 B6", "B6", "GroupC_B6"),
        ("b6x", "Flydigi B6X", "飞智 B6X", "B6X", "GroupC_B6"),
        ("b7", "Flydigi B7", "飞智 B7", "B7", "GroupD_B7"),
        ("b7x", "Flydigi B7X", "飞智 B7X", "B7X", "GroupD_B7"),
        ("b8x", "Flydigi B8X", "飞智 B8X", "B8X", "GroupE_B8_B9"),
        ("b9x", "Flydigi B9X", "飞智 B9X", "B9X", "GroupE_B8_B9"),
    ];
    for (item, (code, bt, display, short, family)) in array.iter().zip(expected) {
        assert_eq!(item["modelCode"], code);
        assert_eq!(item["btName"], bt);
        assert_eq!(item["displayName"], display);
        assert_eq!(item["shortName"], short);
        assert_eq!(item["family"], family);
    }
}

#[test]
fn match_device_contract() {
    let matched: Value = serde_json::from_str(&match_device_json("Flydigi B9X", -80)).unwrap();
    assert_eq!(matched["modelCode"], "b9x");
    assert_eq!(matched["btName"], "Flydigi B9X");
    assert_eq!(matched["displayName"], "飞智 B9X");
    assert_eq!(matched["shortName"], "B9X");
    assert_eq!(matched["family"], "GroupE_B8_B9");

    // Case-insensitive exact name match.
    let matched_lower: Value =
        serde_json::from_str(&match_device_json("flydigi b5pro", -70)).unwrap();
    assert_eq!(matched_lower["modelCode"], "b5pro");
    let matched_b5x: Value = serde_json::from_str(&match_device_json("Flydigi B5X", -89)).unwrap();
    assert_eq!(matched_b5x["modelCode"], "b5x");

    // RSSI must be strictly greater than -90.
    assert_eq!(match_device_json("Flydigi B9X", -90), "");
    assert_eq!(match_device_json("Flydigi B9X", -91), "");
    assert_eq!(match_device_json("Flydigi B9X", -100), "");
    // Unknown names never match, even with strong RSSI.
    assert_eq!(match_device_json("Flydigi B9", -40), "");
    assert_eq!(match_device_json("", -40), "");
    assert_eq!(match_device_json("Some Speaker", -40), "");
}

#[test]
fn model_code_parsing_contract() {
    assert_eq!(parse_model_code("b5pro"), Some(CoolerModel::B5Pro));
    assert_eq!(parse_model_code("b5p"), Some(CoolerModel::B5Pro));
    assert_eq!(parse_model_code("B5P"), Some(CoolerModel::B5Pro));
    assert_eq!(parse_model_code("b5x"), Some(CoolerModel::B5X));
    assert_eq!(parse_model_code(" b9x "), Some(CoolerModel::B9X));
    assert_eq!(parse_model_code("b9"), None);
    assert_eq!(parse_model_code(""), None);

    let mut mgr = SessionManager::new();
    assert_eq!(mgr.create_session("nope", true), 0);
    let h = mgr.create_session("b5p", true);
    assert!(h > 0);
    mgr.on_connected(h);
    let mut now = 0i64;
    let mut snap = Value::Null;
    for _ in 0..35 {
        let (_, s) = parse_tick(&mgr.tick_json(h, now));
        snap = s;
        now += 40;
    }
    assert_eq!(snap["modelCode"], "b5pro");
    assert_eq!(snap["shortName"], "B5 Pro");
}

// ---------------------------------------------------------------------------
// Ten models: closed-loop demo, init sequence, status, capabilities
// ---------------------------------------------------------------------------

struct ModelExpect {
    code: &'static str,
    short: &'static str,
    display: &'static str,
    init: &'static [&'static str],
    firmware: &'static str,
    smart: usize,
    fixed_presets: usize,
    tabs: &'static [&'static str],
    tab_modes: &'static [i64],
    fan: (i64, i64, i64),
    expert: Option<(i64, i64)>,
    custom_curve: bool,
    quick: bool,
    timed: bool,
    freeze: bool,
    protection: bool,
    led_cap: &'static str,
    effects: usize,
}

const ALL_MODELS: [ModelExpect; 10] = [
    ModelExpect {
        code: "b3",
        short: "B3",
        display: "蜂翼 2 Pro",
        init: &["A5A00000", "2400"],
        firmware: "0.3.0",
        smart: 0,
        fixed_presets: 0,
        tabs: &["风扇"],
        tab_modes: &[0],
        fan: (120, 255, 1),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: false,
        led_cap: "switchOnly",
        effects: 0,
    },
    ModelExpect {
        code: "b5",
        short: "B5",
        display: "飞智 B5",
        init: &["A5A00000", "2400"],
        firmware: "0.3.0",
        smart: 3,
        fixed_presets: 0,
        tabs: &["智能", "手动", "超频"],
        tab_modes: &[0, 1, 2],
        fan: (57, 115, 1),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: false,
        led_cap: "switchOnly",
        effects: 0,
    },
    ModelExpect {
        code: "b5pro",
        short: "B5 Pro",
        display: "飞智 B5 Pro",
        init: &["A5A00000", "2400"],
        firmware: "0.3.0",
        smart: 3,
        fixed_presets: 0,
        tabs: &["智能", "手动", "超频"],
        tab_modes: &[0, 1, 2],
        fan: (57, 115, 1),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: false,
        led_cap: "switchOnly",
        effects: 0,
    },
    ModelExpect {
        code: "b5x",
        short: "B5X",
        display: "飞智 B5X",
        init: &["A5A00000", "2400"],
        firmware: "0.3.0",
        smart: 3,
        fixed_presets: 0,
        tabs: &["智能", "手动", "超频"],
        tab_modes: &[0, 1, 2],
        fan: (57, 115, 1),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: false,
        led_cap: "switchOnly",
        effects: 0,
    },
    ModelExpect {
        code: "b6",
        short: "B6",
        display: "飞智 B6",
        init: &["A5A00000", "5100", "2400"],
        firmware: "0.3.0",
        smart: 2,
        fixed_presets: 0,
        tabs: &["智能", "固定"],
        tab_modes: &[0, 1],
        fan: (4500, 5500, 100),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: true,
        led_cap: "effectsNoColor",
        effects: 4,
    },
    ModelExpect {
        code: "b6x",
        short: "B6X",
        display: "飞智 B6X",
        init: &["A5A00000", "5100", "2400"],
        firmware: "0.3.0",
        smart: 2,
        fixed_presets: 0,
        tabs: &["智能", "固定"],
        tab_modes: &[0, 1],
        fan: (4500, 5500, 100),
        expert: None,
        custom_curve: false,
        quick: false,
        timed: false,
        freeze: false,
        protection: true,
        led_cap: "fullEffects",
        effects: 5,
    },
    ModelExpect {
        code: "b7",
        short: "B7",
        display: "飞智 B7",
        init: &["A5A00000", "5100", "2400"],
        firmware: "0.3.0",
        smart: 2,
        fixed_presets: 4,
        tabs: &["智能", "固定", "专家"],
        tab_modes: &[0, 1, 3],
        fan: (4500, 5500, 100),
        expert: Some((6, 16)),
        custom_curve: false,
        quick: true,
        timed: false,
        freeze: false,
        protection: true,
        led_cap: "effectsNoColor",
        effects: 4,
    },
    ModelExpect {
        code: "b7x",
        short: "B7X",
        display: "飞智 B7X",
        init: &["A5A00000", "5100", "2400"],
        firmware: "0.3.0",
        smart: 2,
        fixed_presets: 4,
        tabs: &["智能", "固定", "专家"],
        tab_modes: &[0, 1, 3],
        fan: (4500, 5500, 100),
        expert: Some((6, 16)),
        custom_curve: false,
        quick: true,
        timed: false,
        freeze: false,
        protection: true,
        led_cap: "fullEffects",
        effects: 5,
    },
    ModelExpect {
        code: "b8x",
        short: "B8X",
        display: "飞智 B8X",
        init: &["A5A00000", "5100", "2400", "61"],
        firmware: "0.5.0",
        smart: 3,
        fixed_presets: 3,
        tabs: &["智能", "固定", "专家"],
        tab_modes: &[0, 1, 3],
        fan: (4000, 5700, 100),
        expert: Some((1, 20)),
        custom_curve: false,
        quick: true,
        timed: true,
        freeze: true,
        protection: true,
        led_cap: "fullEffects",
        effects: 8,
    },
    ModelExpect {
        code: "b9x",
        short: "B9X",
        display: "飞智 B9X",
        init: &["A5A00000", "5100", "2204", "2400", "61"],
        firmware: "0.3.0",
        smart: 2,
        fixed_presets: 3,
        tabs: &["智能", "固定", "自由", "专家"],
        tab_modes: &[0, 1, 4, 3],
        fan: (4000, 5700, 100),
        expert: Some((0, 20)),
        custom_curve: true,
        quick: true,
        timed: true,
        freeze: true,
        protection: true,
        led_cap: "fullEffects",
        effects: 11,
    },
];

#[test]
fn all_ten_models_demo_closed_loop_and_capabilities() {
    for expect in ALL_MODELS {
        let mut demo = Demo {
            mgr: SessionManager::new(),
            h: 0,
            now: 500_000,
        };
        demo.h = demo.mgr.create_session(expect.code, true);
        assert!(demo.h > 0);
        demo.mgr.on_connected(demo.h);

        // Run 1.3 s: init sequence + identity replies + first 1 Hz status.
        let (frames, snap) = demo.run(1320);

        assert_eq!(
            frames, expect.init,
            "init sequence mismatch for {}",
            expect.code
        );

        // --- identity / status -------------------------------------------
        assert_eq!(snap["modelCode"], expect.code);
        assert_eq!(snap["shortName"], expect.short);
        assert_eq!(snap["displayName"], expect.display);
        assert_eq!(snap["variantName"], "标准版");
        assert_eq!(snap["demoMode"], true);
        assert_eq!(snap["connected"], true);
        assert_eq!(
            snap["firmware"], expect.firmware,
            "firmware mismatch for {}",
            expect.code
        );
        assert_eq!(snap["mac"], b9x_protocol::SAMPLE_MAC);
        assert_eq!(snap["uuid"], b9x_protocol::SAMPLE_UUID);
        assert_eq!(snap["hasStatus"], true);
        assert!(snap["coldTempC"].is_number());
        assert!(snap["hotTempC"].is_number());
        assert!(snap["fanRpm"].is_number());
        assert!(snap["windSetpoint"].as_i64().unwrap() > 0);
        assert!(snap["coldLevel"].as_i64().unwrap() > 0);
        assert!(snap["coldOutput"].as_i64().unwrap() >= 0);
        assert!(["弱", "中", "强", "极强"].contains(&snap["coldIntensity"].as_str().unwrap()));
        assert!(snap["powerTier"].as_i64().unwrap() >= 0);
        if expect.code == "b3" {
            assert_eq!(snap["powerTier"], 0);
            assert_eq!(snap["overclockUsable"], false);
        } else {
            assert_eq!(snap["powerTier"], 2);
            assert_eq!(snap["overclockUsable"], true);
        }
        assert!(snap["runMode"].is_i64());
        assert!(snap["targetTemp"].is_i64());
        assert_eq!(snap["lightOn"], true);
        assert!(snap["ledEffect"].is_i64());
        assert_eq!(snap["coldAlarm"], false);
        assert_eq!(snap["hotAlarm"], false);
        assert_eq!(snap["freezeOn"], false);
        assert_eq!(snap["timedRunning"], false);
        assert_eq!(snap["timedRepeat"], false);
        assert_eq!(snap["countdownRaw"], 0);
        assert_eq!(snap["countdownInSeconds"], false);

        // --- LED / curve / timer replies over the closed loop ------------
        if expect.led_cap == "switchOnly" {
            assert!(snap["ledConfig"].is_null(), "{} has no LED config", expect.code);
        } else {
            assert!(snap["ledConfig"].is_object(), "{} LED config missing", expect.code);
            assert_eq!(snap["ledConfig"]["effect"], 12);
            assert_eq!(snap["ledConfig"]["effectName"], "变频旋转");
            assert_eq!(snap["ledConfig"]["brightness"], 100);
            assert_eq!(snap["ledConfig"]["colors"].as_array().unwrap().len(), 8);
        }

        if expect.code == "b9x" {
            assert_eq!(
                snap["customCurve"],
                serde_json::json!([5, 5, 5, 6, 7, 8, 8, 8, 8])
            );
        } else {
            assert_eq!(snap["customCurve"], serde_json::json!([]));
        }

        if expect.timed {
            assert_eq!(snap["timedShutdown"]["repeat"], false);
            assert_eq!(snap["timedShutdown"]["enabled"], false);
            assert_eq!(snap["timedShutdown"]["minutes"], 0);
            assert_eq!(snap["timedShutdown"]["hours"], 0);
            assert_eq!(snap["timedShutdown"]["minute"], 0);
        } else {
            assert!(snap["timedShutdown"].is_null());
        }
        assert_eq!(snap["tempHistory"], serde_json::json!([]));

        // --- capabilities ------------------------------------------------
        let caps = &snap["capabilities"];
        assert_eq!(caps["modelCode"], expect.code);
        assert_eq!(
            caps["smartPresets"].as_array().unwrap().len(),
            expect.smart,
            "smart preset count for {}",
            expect.code
        );
        assert_eq!(
            caps["fixedPresets"].as_array().unwrap().len(),
            expect.fixed_presets,
            "fixed preset count for {}",
            expect.code
        );
        assert_eq!(
            caps["modeTabs"],
            serde_json::json!(expect.tabs),
            "modeTabs for {}",
            expect.code
        );
        assert_eq!(
            caps["modeTabRunModes"],
            serde_json::json!(expect.tab_modes)
        );
        assert_eq!(caps["fanMin"], expect.fan.0);
        assert_eq!(caps["fanMax"], expect.fan.1);
        assert_eq!(caps["fanStep"], expect.fan.2);
        assert_eq!(caps["supportsCustomCurve"], expect.custom_curve);
        assert_eq!(caps["supportsExpert"], expect.expert.is_some());
        assert_eq!(caps["supportsQuickSwitch"], expect.quick);
        assert_eq!(caps["supportsTimedShutdown"], expect.timed);
        assert_eq!(caps["supportsFreeze"], expect.freeze);
        assert_eq!(caps["supportsProtectionSwitch"], expect.protection);
        assert_eq!(caps["ledCapability"], expect.led_cap);
        assert_eq!(
            caps["ledEffectsForCurrentMode"].as_array().unwrap().len(),
            expect.effects,
            "LED effect count for {}",
            expect.code
        );

        match expect.expert {
            Some((min, max)) => {
                assert_eq!(caps["expertTargetMin"], min);
                assert_eq!(caps["expertTargetMax"], max);
            }
            None => {
                assert!(caps["expertTargetMin"].is_null());
                assert!(caps["expertTargetMax"].is_null());
            }
        }

        if expect.custom_curve {
            assert_eq!(caps["customCurvePoints"], 9);
        }
        if expect.code == "b8x" {
            assert_eq!(caps["ledAlwaysOnMinFirmware"], "0.5.0");
        }
        if expect.led_cap == "effectsNoColor" {
            assert_eq!(caps["ledEditableColors"], false);
        }

        // Each ledEffectsForCurrentMode entry carries the contract keys.
        for effect in caps["ledEffectsForCurrentMode"].as_array().unwrap() {
            for key in [
                "id",
                "name",
                "minColors",
                "maxColors",
                "supportsSpeed",
                "supportsColorMode",
                "editableColors",
            ] {
                assert!(
                    !effect[key].is_null(),
                    "effect entry missing {key} for {}",
                    expect.code
                );
            }
        }
    }
}

#[test]
fn b9x_capability_details_are_zero_hardcode_ready() {
    let mut demo = Demo::connected("b9x");
    let snap = demo.snapshot();
    let caps = &snap["capabilities"];

    assert_eq!(caps["powerTierMode"], "threeTier10_20_30W");
    assert_eq!(caps["ledCapability"], "fullEffects");
    assert_eq!(caps["supportsSmart"], true);
    assert_eq!(caps["supportsLedSwitch"], true);
    assert_eq!(caps["supportsTempHistory"], true);
    assert_eq!(caps["supportsProtectionAlerts"], true);
    assert_eq!(caps["expertWindMin"], 4000);
    assert_eq!(caps["expertWindMax"], 5500);
    assert_eq!(caps["expertColdMax"], 184);

    let presets = caps["smartPresets"].as_array().unwrap();
    assert_eq!(presets[0]["name"], "静音");
    assert_eq!(presets[0]["nameEn"], "Silent");
    assert_eq!(presets[0]["targetTemp"], 6);
    assert_eq!(presets[0]["wind"], 4000);
    assert_eq!(presets[0]["cold"], 145);
    assert_eq!(presets[0]["index"], 0);
    assert_eq!(presets[1]["name"], "极寒");
    assert_eq!(presets[1]["targetTemp"], 0);
    assert_eq!(presets[1]["wind"], 5500);
    assert_eq!(presets[1]["cold"], 175);

    let fixed = caps["fixedPresets"].as_array().unwrap();
    assert_eq!(fixed.len(), 3);
    assert_eq!(fixed[0]["name"], "节能");
    assert_eq!(fixed[0]["cold"], 145);
    assert_eq!(fixed[0]["wind"], 4000);
    assert_eq!(fixed[1]["name"], "强劲");
    assert_eq!(fixed[2]["name"], "极强");
    assert_eq!(fixed[2]["wind"], 5700);

    let effects = caps["ledEffectsForCurrentMode"].as_array().unwrap();
    assert_eq!(effects.len(), 11);
    // Smart mode includes 0x0C Smart Control + 10 base effects.
    assert_eq!(effects[0]["id"], 12);
    assert_eq!(effects[0]["name"], "变频旋转");
    assert_eq!(effects[0]["editableColors"], false);
    assert_eq!(effects[0]["minColors"], 0);
    assert_eq!(effects[0]["maxColors"], 0);

    let find = |id: i64| {
        effects
            .iter()
            .find(|e| e["id"].as_i64() == Some(id))
            .unwrap_or_else(|| panic!("effect {id} missing"))
    };
    let breathing = find(5);
    assert_eq!(breathing["name"], "呼吸");
    assert_eq!(breathing["minColors"], 2);
    assert_eq!(breathing["maxColors"], 8);
    assert_eq!(breathing["supportsSpeed"], true);
    assert_eq!(breathing["supportsColorMode"], false);
    assert_eq!(breathing["editableColors"], true);
    let always_on = find(11);
    assert_eq!(always_on["name"], "常亮");
    assert_eq!(always_on["minColors"], 1);
    assert_eq!(always_on["maxColors"], 1);
    assert_eq!(always_on["supportsSpeed"], false);
    let rhythm = find(19);
    assert_eq!(rhythm["name"], "律动");
    assert_eq!(rhythm["supportsColorMode"], true);
    let cyberpunk = find(20);
    assert_eq!(cyberpunk["editableColors"], false);
    let collision = find(21);
    assert_eq!(collision["supportsSpeed"], true);

    // Thresholds are exported for intensity rendering.
    assert_eq!(caps["coldIntensityThresholds"]["weakMax"], 145);
    assert_eq!(caps["coldIntensityThresholds"]["mediumMax"], 155);
    assert_eq!(caps["coldIntensityThresholds"]["strongMax"], 175);
    assert_eq!(caps["coldIntensityThresholds"]["weakInclusive"], false);
}

// ---------------------------------------------------------------------------
// Snapshot completeness
// ---------------------------------------------------------------------------

const SNAPSHOT_KEYS: [&str; 42] = [
    "modelCode",
    "shortName",
    "displayName",
    "variantName",
    "demoMode",
    "connected",
    "firmware",
    "mac",
    "uuid",
    "uuidBytes",
    "hasStatus",
    "coldTempC",
    "hotTempC",
    "fanRpm",
    "windSetpoint",
    "coldLevel",
    "coldLevelOverclock",
    "windLevelOverclock",
    "coldOutput",
    "coldIntensity",
    "powerTier",
    "powerTierMode",
    "overclockUsable",
    "runMode",
    "targetTemp",
    "lightOn",
    "ledEffect",
    "ledEffectName",
    "quickSwitchMode",
    "coldProtectionOn",
    "hotAlarm",
    "coldAlarm",
    "freezeOn",
    "timedRunning",
    "timedRepeat",
    "countdownRaw",
    "countdownInSeconds",
    "ledConfig",
    "customCurve",
    "timedShutdown",
    "tempHistory",
    "capabilities",
];

const CAPABILITY_KEYS: [&str; 22] = [
    "smartPresets",
    "fixedPresets",
    "modeTabs",
    "fanMin",
    "fanMax",
    "expertTargetMin",
    "expertTargetMax",
    "supportsCustomCurve",
    "supportsExpert",
    "supportsQuickSwitch",
    "supportsTimedShutdown",
    "supportsFreeze",
    "supportsProtectionSwitch",
    "ledCapability",
    "ledEffectsForCurrentMode",
    "fanStep",
    "coldPresets",
    "supportsSmart",
    "powerTierMode",
    "ledConfigurable",
    "ledEditableColors",
    "fixedDescription",
];

#[test]
fn snapshot_contains_every_contract_key_connected_and_disconnected() {
    let mut demo = Demo::connected("b9x");
    let snap = demo.snapshot();
    for key in SNAPSHOT_KEYS {
        assert!(
            snap.get(key).is_some(),
            "snapshot missing required key {key}: {snap}"
        );
    }
    for key in CAPABILITY_KEYS {
        assert!(
            snap["capabilities"].get(key).is_some(),
            "capabilities missing key {key}"
        );
    }
    // Full B9X closed loop values.
    assert_eq!(snap["modelCode"], "b9x");
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["runMode"], 0);
    assert_eq!(snap["targetTemp"], 6);
    assert_eq!(snap["windSetpoint"], 4000);
    assert_eq!(snap["coldLevel"], 145);
    assert_eq!(snap["powerTier"], 2);
    assert_eq!(snap["powerTierMode"], "threeTier10_20_30W");
    assert_eq!(snap["overclockUsable"], true);
    assert_eq!(snap["lightOn"], true);
    assert_eq!(snap["ledEffect"], 12);
    assert_eq!(snap["ledEffectName"], "变频旋转");
    assert_eq!(snap["quickSwitchMode"], 1);
    assert_eq!(snap["coldProtectionOn"], true);
    assert_eq!(snap["timedShutdown"]["enabled"], false);
    assert_eq!(snap["ledConfig"]["effect"], 12);
    assert_eq!(snap["customCurve"].as_array().unwrap().len(), 9);
    assert!(snap["coldTempC"].as_f64().unwrap() > 0.0);
    assert!(snap["hotTempC"].as_i64().unwrap() > 0);
    assert!(snap["fanRpm"].as_i64().unwrap() > 3000);

    // Disconnected session: still a complete, valid snapshot object.
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b8x", true);
    let (frames, snap) = parse_tick(&mgr.tick_json(h, 1000));
    assert!(frames.is_empty());
    assert_eq!(snap["connected"], false);
    assert_eq!(snap["hasStatus"], false);
    assert_eq!(snap["demoMode"], true);
    assert_eq!(snap["modelCode"], "b8x");
    assert_eq!(snap["variantName"], "标准版");
    assert_eq!(snap["firmware"], "");
    assert_eq!(snap["mac"], "");
    assert_eq!(snap["uuid"], "");
    assert_eq!(snap["coldTempC"], 0.0);
    assert_eq!(snap["runMode"], 0);
    assert_eq!(snap["overclockUsable"], false);
    assert!(snap["ledConfig"].is_null());
    assert_eq!(snap["customCurve"], serde_json::json!([]));
    assert!(snap["timedShutdown"].is_null());
    assert_eq!(snap["tempHistory"], serde_json::json!([]));
    for key in SNAPSHOT_KEYS {
        assert!(snap.get(key).is_some(), "disconnected snapshot missing {key}");
    }
    for key in CAPABILITY_KEYS {
        assert!(snap["capabilities"].get(key).is_some(), "missing {key}");
    }
    // B8X firmware not known yet: firmware-gated Freeze is reported false.
    assert_eq!(snap["capabilities"]["supportsFreeze"], false);
}

// ---------------------------------------------------------------------------
// Every action JSON
// ---------------------------------------------------------------------------

#[test]
fn actions_b9x_presets_manual_curve_expert() {
    // Keep each demo session below the next 1 Hz status boundary so the
    // exact outbound-frame assertions only see the action's own frames.
    let mut demo = Demo::connected("b9x");

    // Smart presets (0 Silent, 1 Max).
    let (r, f) = demo.action_frames(r#"{"type":"setSmartPreset","index":0}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["200091280006912800"]);
    let (r, f) = demo.action_frames(r#"{"type":"setSmartPreset","index":1}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2000AF370000AF3700"]);

    // Fixed presets (0 EnergySaving, 1 Strong, 2 Max).
    let (r, f) = demo.action_frames(r#"{"type":"setFixedPreset","index":0}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["200191280000912800"]);
    let (r, f) = demo.action_frames(r#"{"type":"setFixedPreset","index":2}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2001AF390000AF3900"]);

    // Fixed manual custom values.
    let (r, f) = demo.action_frames(r#"{"type":"setFixedManual","cold":155,"wind":4500}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["20019B2D00009B2D00"]);

    // Custom 9-point curve.
    let (r, f) = demo.action_frames(
        r#"{"type":"setCustomCurve","levels":[5,5,5,6,7,8,8,8,8]}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["2004050505060708080808"]);

    // Expert mode (default cold 184, then custom ceiling 180).
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(
        r#"{"type":"setExpert","target":6,"wind":5000,"cold":184}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["2003B8320006000000"]);
    let (r, f) = demo.action_frames(
        r#"{"type":"setExpert","target":6,"wind":5000,"cold":180}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["2003B4320006000000"]);

    // Quick switch targets (1 Fixed, 4 Custom).
    let (r, f) = demo.action_frames(r#"{"type":"setQuickSwitch","mode":1}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2101"]);
    let (r, f) = demo.action_frames(r#"{"type":"setQuickSwitch","mode":4}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2104"]);
}

#[test]
fn actions_b9x_system_switches() {
    // Freeze on/off (demo default tier is 30 W and status arrived).
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(r#"{"type":"setFreeze","enabled":true}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["26010000"]);
    let (r, f) = demo.action_frames(r#"{"type":"setFreeze","enabled":false}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["26000000"]);

    // Light master switch.
    let (r, f) = demo.action_frames(r#"{"type":"setLightPower","enabled":true}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["10FF"]);
    let (r, f) = demo.action_frames(r#"{"type":"setLightPower","enabled":false}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["1000"]);

    // LED effect-only select: 0x50 select frame followed by 51 <effect> read-back.
    let (r, f) = demo.action_frames(r#"{"type":"setLedEffectOnly","effect":12}"#);
    assert_ok(&r);
    assert_eq!(f.len(), 2);
    let mut select = vec![0u8; 20];
    select[0] = 0x50;
    select[1] = 0x0C;
    select[19] = select[..19].iter().fold(0u8, |acc, b| acc.wrapping_add(*b));
    assert_eq!(f[0], hex(&select));
    assert_eq!(f[1], "510C");

    // Cyberpunk (0x14) uses the exact official select frame + read-back.
    let (r, f) = demo.action_frames(r#"{"type":"setLedEffectOnly","effect":20}"#);
    assert_ok(&r);
    assert_eq!(f.len(), 2);
    assert_eq!(f[0], format!("5014{}64", "00".repeat(17)));
    assert_eq!(f[1], "5114");

    // Timed shutdown.
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(
        r#"{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":90}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["600001005A"]);
    let (r, f) = demo.action_frames(
        r#"{"type":"setTimedShutdown","enabled":false,"repeat":true,"minutes":90}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["600100005A"]);

    // Cold protection.
    let (r, f) = demo.action_frames(r#"{"type":"setColdProtection","enabled":true}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["320001"]);
    let (r, f) = demo.action_frames(r#"{"type":"setColdProtection","enabled":false}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["320000"]);
}

#[test]
fn actions_b9x_led_config_and_queries() {
    // LED full configuration (0x50 write + 0x51 read-back in one group).
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":5,"speed":"medium","brightness":80,"colors":["#3482FF","#00C2FF"],"colorMode":1}"##,
    );
    assert_ok(&r);
    assert_eq!(f.len(), 2, "expected 0x50 + 0x51 frames, got {f:?}");
    let mut expected = vec![0u8; 20];
    expected[0] = 0x50;
    expected[1] = 0x05; // Breathing
    expected[2] = 0x05; // medium speed byte for Breathing
    expected[3] = 0x02; // 2 colours
    expected[4] = 0x01; // pkt 1
    expected[5] = 0x34;
    expected[6] = 0x82;
    expected[7] = 0xFF;
    expected[8] = 0x00;
    expected[9] = 0xC2;
    expected[10] = 0xFF;
    expected[17] = 80;
    expected[18] = 0x00; // non-Rhythm colorMode normalized to 0
    expected[19] = expected[..19].iter().fold(0u8, |acc, b| acc.wrapping_add(*b));
    assert_eq!(f[0], hex(&expected));
    assert_eq!(f[1], "5105");

    // Closed loop: simulator stores the LED config and replies to 51 05.
    let (_, snap) = demo.run(160);
    assert_eq!(snap["ledConfig"]["effect"], 5);
    assert_eq!(snap["ledConfig"]["effectName"], "呼吸");
    assert_eq!(snap["ledConfig"]["speed"], 5);
    assert_eq!(snap["ledConfig"]["speedLevel"], "medium");
    assert_eq!(snap["ledConfig"]["brightness"], 80);
    assert_eq!(snap["ledConfig"]["colorMode"], 0);
    assert_eq!(
        snap["ledConfig"]["colors"],
        serde_json::json!(["#3482FF", "#00C2FF"])
    );

    // Rhythm accepts colorMode 1/2 and keeps it on the wire.
    let mut rhythm = Demo::connected("b9x");
    let (r, f) = rhythm.action_frames(
        r##"{"type":"setLedConfig","effect":19,"brightness":60,"colors":["#FF0000"],"colorMode":2}"##,
    );
    assert_ok(&r);
    assert_eq!(f.len(), 2);
    assert_eq!(&f[0][0..8], "50130001");
    // brightness [17] = 60 = 0x3C, colorMode [18] = 2
    assert_eq!(&f[0][34..38], "3C02");
    assert_eq!(f[1], "5113");

    // Queries / refresh (fresh session to avoid extra loop queries).
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(r#"{"type":"requestRefresh"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["A5A00000", "2400", "61"]);
    let (r, f) = demo.action_frames(r#"{"type":"requestCurve"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2204"]);
    let (r, f) = demo.action_frames(r#"{"type":"requestTempHistory"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["4000"]);
    let (r, f) = demo.action_frames(r#"{"type":"requestLedSync"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["5100"]);
}

#[test]
fn actions_legacy_models_emit_expected_frames() {
    // B3 fan level.
    let mut b3 = Demo::connected("b3");
    let (r, f) = b3.action_frames(r#"{"type":"setB3Fan","level":200}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["11C8"]);

    // B5 manual + overclock.
    let mut b5 = Demo::connected("b5");
    let (r, f) = b5.action_frames(r#"{"type":"setB5Manual","wind":95}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["22735F"]);
    let (r, f) = b5.action_frames(r#"{"type":"setB5Overclock"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["23AD86"]);
    let (r, f) = b5.action_frames(r#"{"type":"setFixedManual","cold":115,"wind":95}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["22735F"]);
    let (r, f) = b5.action_frames(r#"{"type":"setSmartPreset","index":2}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["21107373AD86"]);
    let (r, f) = b5.action_frames(r#"{"type":"requestTempHistory"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["4000"]);
    let (r, f) = b5.action_frames(r#"{"type":"requestRefresh"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["A5A00000", "2400", "61"]);

    // B5Pro and B5X behave like B5.
    for code in ["b5pro", "b5x"] {
        let mut demo = Demo::connected(code);
        let (r, f) = demo.action_frames(r#"{"type":"setB5Manual","wind":95}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["22735F"]);
        let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock"}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["23AD86"]);
    }

    // B6 fixed/overclock and manual via overclock=false.
    let mut b6 = Demo::connected("b6");
    let (r, f) = b6.action_frames(
        r#"{"type":"setB6Overclock","wind":5500,"overclock":true}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["23C83700"]);
    let (r, f) = b6.action_frames(
        r#"{"type":"setB6Overclock","wind":4500,"overclock":true}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["23B22D00"]);
    let (r, f) = b6.action_frames(
        r#"{"type":"setB6Overclock","wind":4500,"overclock":false}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["227D2D00"]);
    let (r, f) = b6.action_frames(r#"{"type":"setFixedManual","cold":125,"wind":4500}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["227D2D00"]);
    let (r, f) = b6.action_frames(r#"{"type":"setSmartPreset","index":1}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["21087D2DB237000000"]);
    let (r, f) = b6.action_frames(r#"{"type":"setColdProtection","enabled":true}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["320001"]);
    let (r, f) = b6.action_frames(r#"{"type":"setLedEffectOnly","effect":3}"#);
    assert_ok(&r);
    assert_eq!(f.len(), 2);
    assert_eq!(&f[0][..4], "5003");
    assert_eq!(f[1], "5103");

    // B6X shares the same protocol.
    let mut b6x = Demo::connected("b6x");
    let (r, f) = b6x.action_frames(
        r#"{"type":"setB6Overclock","wind":5500,"overclock":true}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["23C83700"]);

    // B7 fixed preset / fixed manual / expert / quick switch.
    let mut b7 = Demo::connected("b7");
    let (r, f) = b7.action_frames(r#"{"type":"setFixedPreset","index":0}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["200168000000680000"]);
    let (r, f) = b7.action_frames(r#"{"type":"setFixedManual","cold":155,"wind":5000}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["20019B3200009B3200"]);
    let (r, f) = b7.action_frames(r#"{"type":"setExpert","target":10,"wind":5000}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["20030032000A003200"]);
    let (r, f) = b7.action_frames(r#"{"type":"setQuickSwitch","mode":1}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2101"]);

    // B8X firmware 0.5.0 (demo simulator) supports Freeze/AlwaysOn.
    let mut b8 = Demo::connected("b8x");
    let (r, f) = b8.action_frames(r#"{"type":"setFreeze","enabled":true}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["26010000"]);
    let (r, f) = b8.action_frames(r#"{"type":"setFixedPreset","index":2}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2001AF3900005C2800"]);
    let (r, f) = b8.action_frames(r#"{"type":"setFixedManual","cold":155,"wind":4500}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["20019B2D00009B2D00"]);
    let (r, f) = b8.action_frames(r#"{"type":"setExpert","target":6,"wind":5000}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["2003AF320006000000"]);
    let (r, f) = b8.action_frames(
        r#"{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":90}"#,
    );
    assert_ok(&r);
    assert_eq!(f, vec!["600001005A"]);
    let (r, f) = b8.action_frames(r#"{"type":"setLedEffectOnly","effect":11}"#);
    assert_ok(&r);
    assert_eq!(f.len(), 2);
    assert_eq!(&f[0][..4], "500B");
    assert_eq!(f[1], "510B");
    let (r, f) = b8.action_frames(r#"{"type":"requestLedSync"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["5100"]);
}

#[test]
fn closed_loop_status_reflects_actions() {
    // B9X: switch to Smart Max, run > 1 s, and verify the real 0x13 status
    // frame from the simulator is parsed back into the snapshot.
    let mut demo = Demo::connected("b9x");
    let (r, _) = demo.action_frames(r#"{"type":"setSmartPreset","index":1}"#);
    assert_ok(&r);
    let (_, snap) = demo.run(1200);
    assert_eq!(snap["runMode"], 0);
    assert_eq!(snap["targetTemp"], 0);
    assert_eq!(snap["windSetpoint"], 5500);
    assert_eq!(snap["coldLevel"], 175);

    // B9X: Fixed Max preset.
    let (r, _) = demo.action_frames(r#"{"type":"setFixedPreset","index":2}"#);
    assert_ok(&r);
    let (_, snap) = demo.run(1200);
    assert_eq!(snap["runMode"], 1);
    assert_eq!(snap["coldLevel"], 175);
    assert_eq!(snap["windSetpoint"], 5700);

    // B9X: LED config round-trip (already asserted in actions test) and
    // temperature history multi-packet transfer 0x41 + pages + 0x42.
    let mut hist = Demo::connected("b9x");
    let (r, f) = hist.action_frames(r#"{"type":"requestTempHistory"}"#);
    assert_ok(&r);
    assert_eq!(f, vec!["4000"]);
    let (_, snap) = hist.run(360);
    let history = snap["tempHistory"].as_array().unwrap();
    assert_eq!(history.len(), 180);
    assert!(history.iter().all(Value::is_i64));

    // B9X: timed shutdown countdown appears in status.
    let (r, _) = hist.action_frames(
        r#"{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":90}"#,
    );
    assert_ok(&r);
    let (_, snap) = hist.run(1200);
    assert_eq!(snap["timedRunning"], true);
    assert_eq!(snap["timedRepeat"], false);
    assert_eq!(snap["countdownRaw"], 90);
    assert_eq!(snap["countdownInSeconds"], false);
}

// ---------------------------------------------------------------------------
// Safety rejections
// ---------------------------------------------------------------------------

#[test]
fn illegal_and_unsupported_actions_are_rejected() {
    let mut demo = Demo::connected("b9x");

    // Malformed / unknown actions.
    assert_err(
        &demo.mgr.send_action_json(demo.h, "not json"),
        "解析失败",
    );
    assert_err(
        &demo.mgr.send_action_json(demo.h, "[]"),
        "对象",
    );
    assert_err(
        &demo.mgr.send_action_json(demo.h, r#"{"index":0}"#),
        "type",
    );
    let (r, f) = demo.action_frames(r#"{"type":"setDoesNotExist"}"#);
    assert_err(&r, "未知的操作类型");
    assert!(f.is_empty());

    // Missing / out-of-range arguments.
    let (r, f) = demo.action_frames(r#"{"type":"setSmartPreset"}"#);
    assert_err(&r, "index");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setSmartPreset","index":2}"#);
    assert_err(&r, "智能预设");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setFixedPreset","index":3}"#);
    assert_err(&r, "固定预设");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setExpert","target":6}"#);
    assert_err(&r, "wind");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setCustomCurve","levels":[5,5,5]}"#);
    assert_err(&r, "9");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r#"{"type":"setCustomCurve","levels":[5,5,5,0,7,8,8,8,8]}"#,
    );
    assert_err(&r, "曲线");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r#"{"type":"setCustomCurve","levels":[5,5,5,9,7,8,8,8,8]}"#,
    );
    assert_err(&r, "曲线");
    assert!(f.is_empty());

    // Expert ranges (B9X: target 0..=20, wind 4000..=5500, cold max 184).
    let (r, f) = demo.action_frames(r#"{"type":"setExpert","target":21,"wind":5000,"cold":184}"#);
    assert_err(&r, "目标温度");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setExpert","target":6,"wind":6000,"cold":184}"#);
    assert_err(&r, "风速上限");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setExpert","target":6,"wind":5000,"cold":200}"#);
    assert_err(&r, "制冷上限");
    assert!(f.is_empty());

    // Quick switch: mode 2/3 are not allowed targets.
    let (r, f) = demo.action_frames(r#"{"type":"setQuickSwitch","mode":2}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setQuickSwitch","mode":9}"#);
    assert_err(&r, "模式值无效");
    assert!(f.is_empty());

    // Model-mismatched commands must go through protocol validation.
    let (r, f) = demo.action_frames(r#"{"type":"setB3Fan","level":200}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setB5Manual","wind":95}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock"}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setB6Overclock","wind":5500,"overclock":true}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());

    // LED validation.
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":5,"speed":"medium","brightness":80,"colors":["#GGGGGG","#00C2FF"]}"##,
    );
    assert_err(&r, "颜色格式无效");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":5,"speed":"medium","brightness":10,"colors":["#3482FF","#00C2FF"]}"##,
    );
    assert_err(&r, "灯效配置无效");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":12,"brightness":80,"colors":["#FFFFFF"]}"##,
    );
    assert_err(&r, "灯效配置无效");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":11,"brightness":80,"colors":["#FFFFFF","#000000"]}"##,
    );
    assert_err(&r, "灯效配置无效");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r##"{"type":"setLedConfig","effect":99,"brightness":80,"colors":["#FFFFFF"]}"##);
    assert_err(&r, "灯效编号");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r##"{"type":"setLedConfig","effect":19,"brightness":80,"colors":["#FFFFFF"],"colorMode":3}"##,
    );
    assert_err(&r, "colorMode");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(r#"{"type":"setLedEffectOnly","effect":99}"#);
    assert_err(&r, "灯效编号");
    assert!(f.is_empty());

    // Timed shutdown validation.
    let (r, f) = demo.action_frames(
        r#"{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":0}"#,
    );
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = demo.action_frames(
        r#"{"type":"setTimedShutdown","enabled":true,"repeat":false,"minutes":1440}"#,
    );
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());

    // B9X has no expert? It does; test unsupported on other models below.
}

#[test]
fn model_specific_capabilities_reject_unsupported_actions() {
    // B3: only fan / light / queries; no smart/fixed/LED config/expert.
    let mut b3 = Demo::connected("b3");
    for (json, needle) in [
        (r#"{"type":"setSmartPreset","index":0}"#, "智能预设"),
        (r#"{"type":"setFixedPreset","index":0}"#, "固定预设"),
        (r#"{"type":"setFixedManual","cold":180,"wind":180}"#, "B3"),
        (r#"{"type":"setLedEffectOnly","effect":3}"#, "灯效"),
        (r#"{"type":"requestLedSync"}"#, "协议安全校验"),
        (r#"{"type":"requestCurve"}"#, "协议安全校验"),
        (r#"{"type":"setFreeze","enabled":true}"#, "超频结冰"),
        (r#"{"type":"setQuickSwitch","mode":1}"#, "协议安全校验"),
        (r#"{"type":"setTimedShutdown","enabled":true,"minutes":60}"#, "协议安全校验"),
        (r#"{"type":"setColdProtection","enabled":true}"#, "协议安全校验"),
    ] {
        let result = b3.mgr.send_action_json(b3.h, json);
        if needle.is_empty() {
            assert_ok(&result);
        } else {
            assert_err(&result, needle);
        }
    }
    // B3 fan level is range-checked by the protocol (120..=255).
    let (r, f) = b3.action_frames(r#"{"type":"setB3Fan","level":119}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = b3.action_frames(r#"{"type":"setB3Fan","level":256}"#);
    assert_err(&r, "超");
    assert!(f.is_empty());

    // B5: no LED config, no quick switch, no timed, no protection, no expert.
    let mut b5 = Demo::connected("b5");
    for (json, needle) in [
        (r#"{"type":"setB5Manual","wind":200}"#, "协议安全校验"),
        (r#"{"type":"setB6Overclock","wind":5500,"overclock":true}"#, "协议安全校验"),
        (r#"{"type":"setCustomCurve","levels":[5,5,5,6,7,8,8,8,8]}"#, "协议安全校验"),
        (r#"{"type":"setExpert","target":10,"wind":5000}"#, "专家"),
        (r#"{"type":"setQuickSwitch","mode":1}"#, "协议安全校验"),
        (r#"{"type":"setFreeze","enabled":true}"#, "超频结冰"),
        (r#"{"type":"setTimedShutdown","enabled":true,"minutes":60}"#, "协议安全校验"),
        (r#"{"type":"setColdProtection","enabled":true}"#, "协议安全校验"),
        (r##"{"type":"setLedConfig","effect":5,"speed":"medium","brightness":80,"colors":["#3482FF","#00C2FF"]}"##, "灯效"),
        (r#"{"type":"setLedEffectOnly","effect":3}"#, "灯效"),
        (r#"{"type":"requestLedSync"}"#, "协议安全校验"),
        (r#"{"type":"requestCurve"}"#, "协议安全校验"),
    ] {
        let result = b5.mgr.send_action_json(b5.h, json);
        assert_err(&result, needle);
    }
    // B5 smart index 3 does not exist (only 3 presets: 0..=2).
    let (r, f) = b5.action_frames(r#"{"type":"setSmartPreset","index":3}"#);
    assert_err(&r, "智能预设");
    assert!(f.is_empty());

    // B6: no quick switch (0x21 is Smart frame), no timed, no freeze, no expert.
    let mut b6 = Demo::connected("b6");
    for (json, needle) in [
        (r#"{"type":"setQuickSwitch","mode":1}"#, "协议安全校验"),
        (r#"{"type":"setTimedShutdown","enabled":true,"minutes":60}"#, "协议安全校验"),
        (r#"{"type":"setFreeze","enabled":true}"#, "超频结冰"),
        (r#"{"type":"setExpert","target":10,"wind":5000}"#, "专家"),
        (r#"{"type":"requestCurve"}"#, "协议安全校验"),
        (r#"{"type":"setB5Manual","wind":95}"#, "协议安全校验"),
        (r#"{"type":"setB5Overclock"}"#, "协议安全校验"),
        (r#"{"type":"setB3Fan","level":200}"#, "协议安全校验"),
    ] {
        let result = b6.mgr.send_action_json(b6.h, json);
        assert_err(&result, needle);
    }
    // B6 has no color-editable effect: Breathing with 2 colours is accepted
    // by LedConfig (editability is a UI flag), so test an effect B6 lacks.
    let (r, f) = b6.action_frames(r#"{"type":"setLedEffectOnly","effect":6}"#);
    assert_err(&r, "不支持灯效");
    assert!(f.is_empty());

    // B7: no timed shutdown, no freeze, no custom curve, no 0x22 manual.
    let mut b7 = Demo::connected("b7");
    for (json, needle) in [
        (r#"{"type":"setTimedShutdown","enabled":true,"minutes":60}"#, "协议安全校验"),
        (r#"{"type":"setFreeze","enabled":true}"#, "超频结冰"),
        (r#"{"type":"setCustomCurve","levels":[5,5,5,6,7,8,8,8,8]}"#, "协议安全校验"),
        (r#"{"type":"setFixedManual","cold":199,"wind":5500}"#, "协议安全校验"), // B7 fixed cold 199 ok? wind 5500 ok -> actually valid
    ] {
        let result = b7.mgr.send_action_json(b7.h, json);
        if json.contains("setFixedManual") {
            // 199/5500 is a valid B7 fixed combination.
            assert_ok(&result);
        } else {
            assert_err(&result, needle);
        }
    }

    // B8X: no custom curve, expert cold ceiling fixed at 175.
    let mut b8 = Demo::connected("b8x");
    let (r, f) = b8.action_frames(r#"{"type":"setCustomCurve","levels":[5,5,5,6,7,8,8,8,8]}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
    let (r, f) = b8.action_frames(r#"{"type":"setExpert","target":6,"wind":5000,"cold":184}"#);
    assert_err(&r, "制冷上限");
    assert!(f.is_empty());
    let (r, f) = b8.action_frames(r#"{"type":"setExpert","target":0,"wind":5000}"#);
    assert_err(&r, "目标温度");
    assert!(f.is_empty());
    let (r, f) = b8.action_frames(r#"{"type":"requestCurve"}"#);
    assert_err(&r, "协议安全校验");
    assert!(f.is_empty());
}

#[test]
fn freeze_requires_30w_and_b8x_firmware_gate() {
    // B9X demo at 10 W: status says powerTier 0 and Freeze must be refused.
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    mgr.on_connected(h);
    mgr.set_demo_model(h, "b9x", 0);
    // Reconnect was preserved by set_demo_model; next tick restarts local clock.
    let mut now = 900_000i64;
    let mut snap = Value::Null;
    for _ in 0..35 {
        let (_, s) = parse_tick(&mgr.tick_json(h, now));
        snap = s;
        now += 40;
    }
    assert_eq!(snap["powerTier"], 0);
    assert_eq!(snap["overclockUsable"], false);
    assert_err(
        &mgr.send_action_json(h, r#"{"type":"setFreeze","enabled":true}"#),
        "30W",
    );
    // Turning Freeze off is still a safe, model-valid frame.
    assert_ok(&mgr.send_action_json(h, r#"{"type":"setFreeze","enabled":false}"#));

    // Switch to 20 W then 30 W.
    mgr.set_demo_model(h, "b9x", 1);
    for _ in 0..35 {
        let (_, s) = parse_tick(&mgr.tick_json(h, now));
        snap = s;
        now += 40;
    }
    assert_eq!(snap["powerTier"], 1);
    assert_err(
        &mgr.send_action_json(h, r#"{"type":"setFreeze","enabled":true}"#),
        "30W",
    );
    mgr.set_demo_model(h, "b9x", 2);
    for _ in 0..35 {
        let (_, s) = parse_tick(&mgr.tick_json(h, now));
        snap = s;
        now += 40;
    }
    assert_eq!(snap["powerTier"], 2);
    assert_ok(&mgr.send_action_json(h, r#"{"type":"setFreeze","enabled":true}"#));

    // B8X firmware gate: a real session with firmware push "0.3.0" must reject
    // Freeze and Always-on; after a "0.5.0" push both become acceptable.
    let mut real = SessionManager::new();
    let bh = real.create_session("b8x", false);
    real.on_connected(bh);
    real.on_notify(bh, b"0.3.0\0");
    assert_err(
        &real.send_action_json(bh, r#"{"type":"setFreeze","enabled":true}"#),
        "不支持超频结冰",
    );
    assert_err(
        &real.send_action_json(bh, r#"{"type":"setLedEffectOnly","effect":11}"#),
        "不支持灯效",
    );
    assert_err(
        &real.send_action_json(
            bh,
            r##"{"type":"setLedConfig","effect":11,"brightness":80,"colors":["#FFFFFF"]}"##,
        ),
        "不支持灯效",
    );
    real.on_notify(bh, b"0.5.0\0");
    // Freeze now passes the firmware gate but still needs a 30 W status frame.
    assert_err(
        &real.send_action_json(bh, r#"{"type":"setFreeze","enabled":true}"#),
        "状态帧",
    );
    assert_ok(&real.send_action_json(bh, r#"{"type":"setLedEffectOnly","effect":11}"#));
}

// ---------------------------------------------------------------------------
// Lifecycle: set_demo_model, disconnect/reconnect, real session, destroy
// ---------------------------------------------------------------------------

#[test]
fn set_demo_model_rebuilds_state_immediately() {
    let mut demo = Demo::connected("b9x");
    assert_eq!(demo.snapshot()["modelCode"], "b9x");

    demo.mgr.set_demo_model(demo.h, "b8x", 2);
    // Connected state preserved, init sequence re-queued at the next tick.
    let (frames, snap) = demo.run(1320);
    assert_eq!(
        frames,
        vec!["A5A00000", "5100", "2400", "61"],
        "b8x init sequence after model switch"
    );
    assert_eq!(snap["modelCode"], "b8x");
    assert_eq!(snap["shortName"], "B8X");
    assert_eq!(snap["displayName"], "飞智 B8X");
    assert_eq!(snap["firmware"], "0.5.0");
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["powerTier"], 2);
    assert_eq!(snap["runMode"], 0);
    assert_eq!(snap["windSetpoint"], 4000);
    assert_eq!(snap["capabilities"]["smartPresets"].as_array().unwrap().len(), 3);
    assert_eq!(snap["capabilities"]["supportsFreeze"], true);

    // Switch to a legacy model and 10 W tier.
    demo.mgr.set_demo_model(demo.h, "b3", 0);
    let (frames, snap) = demo.run(1320);
    assert_eq!(frames, vec!["A5A00000", "2400"]);
    assert_eq!(snap["modelCode"], "b3");
    assert_eq!(snap["powerTier"], 0);
    assert_eq!(snap["overclockUsable"], false);
    assert_eq!(snap["hasStatus"], true);
    assert!(snap["ledConfig"].is_null());
    assert_eq!(snap["capabilities"]["modeTabs"], serde_json::json!(["风扇"]));

    // Invalid model code is a no-op.
    demo.mgr.set_demo_model(demo.h, "not-a-model", 2);
    let snap = demo.snapshot();
    assert_eq!(snap["modelCode"], "b3");
    assert_eq!(snap["connected"], true);

    // switching before connect keeps the session disconnected
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    mgr.set_demo_model(h, "b5", 1);
    let (frames, snap) = parse_tick(&mgr.tick_json(h, 10));
    assert!(frames.is_empty());
    assert_eq!(snap["modelCode"], "b5");
    assert_eq!(snap["connected"], false);
}

#[test]
fn disconnect_and_reconnect_contract() {
    let mut demo = Demo::connected("b9x");
    demo.mgr.on_disconnected(demo.h);
    let (frames, snap) = demo.tick();
    assert!(frames.is_empty());
    assert_eq!(snap["connected"], false);
    assert_eq!(snap["hasStatus"], false);
    assert_eq!(snap["ledConfig"], Value::Null);
    assert_eq!(snap["customCurve"], serde_json::json!([]));
    assert_eq!(
        demo.mgr.send_action_json(demo.h, r#"{"type":"setLightPower","enabled":true}"#),
        "设备未连接"
    );

    demo.mgr.on_connected(demo.h);
    let (frames, snap) = demo.run(1320);
    assert_eq!(
        frames,
        vec!["A5A00000", "5100", "2204", "2400", "61"]
    );
    assert_eq!(snap["connected"], true);
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["ledConfig"]["effect"], 12);
    assert_eq!(snap["customCurve"].as_array().unwrap().len(), 9);
}

#[test]
fn real_session_uses_on_notify_and_on_write_done() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", false);
    assert!(h > 0);

    // Not connected yet.
    assert_eq!(
        mgr.send_action_json(h, r#"{"type":"requestCurve"}"#),
        "设备未连接"
    );
    let (frames, snap) = parse_tick(&mgr.tick_json(h, 100));
    assert!(frames.is_empty());
    assert_eq!(snap["connected"], false);
    assert_eq!(snap["demoMode"], false);

    mgr.on_connected(h);
    let mut now = 0i64;
    let (frames, snap) = parse_tick(&mgr.tick_json(h, now));
    assert_eq!(frames, vec!["A5A00000"]);
    assert_eq!(snap["connected"], true);
    assert_eq!(snap["hasStatus"], false);
    // No simulator in real mode: no automatic write completion, so the queue
    // stays in flight until on_write_done.
    now += 40;
    let (frames, _) = parse_tick(&mgr.tick_json(h, now));
    assert!(frames.is_empty(), "real single-writer waits for callback");
    // Complete the first write: next init frame is released after 35 ms.
    mgr.on_write_done(h, 0);
    now += 40;
    let (frames, _) = parse_tick(&mgr.tick_json(h, now));
    assert_eq!(frames, vec!["5100"]);

    // Failed write releases the queue as well (single frames are dropped).
    mgr.on_write_done(h, 1);
    now += 40;
    let (frames, _) = parse_tick(&mgr.tick_json(h, now));
    assert_eq!(frames, vec!["2204"]);

    // Feed a firmware push + a real 0x13 status frame from a B9X simulator.
    let sim = b9x_protocol::Simulator::new();
    let status_frame = sim.status_frame();
    mgr.on_notify(h, b"0.3.0\0");
    mgr.on_notify(h, &status_frame);
    let (_, snap) = parse_tick(&mgr.tick_json(h, now + 10));
    assert_eq!(snap["firmware"], "0.3.0");
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["runMode"], 0);
    assert_eq!(snap["windSetpoint"], 4000);
    assert_eq!(snap["coldLevel"], 145);
    assert_eq!(snap["powerTier"], 2);
    assert_eq!(snap["ledEffect"], 12);
    assert_eq!(snap["capabilities"]["supportsFreeze"], true);

    // Real-mode action: respect serial queue spacing + write callbacks.
    mgr.on_write_done(h, 0);
    now += 40;
    let (frames, _) = parse_tick(&mgr.tick_json(h, now));
    assert_eq!(frames, vec!["2400"]);
    mgr.on_write_done(h, 0);
    now += 40;
    let (frames, _) = parse_tick(&mgr.tick_json(h, now));
    assert_eq!(frames, vec!["61"]);
    mgr.on_write_done(h, 0);

    // Invalid notification bytes are ignored without panicking.
    mgr.on_notify(h, &[0x13, 0x00]);
    mgr.on_notify(h, &[]);
    mgr.on_write_done(h, 0);
    let (_, snap) = parse_tick(&mgr.tick_json(h, now + 40));
    assert_eq!(snap["hasStatus"], true);
}

#[test]
fn destroy_session_contract() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    assert!(h > 0);
    mgr.on_connected(h);
    mgr.destroy_session(h);
    assert_eq!(mgr.len(), 0);
    let (frames, snap) = parse_tick(&mgr.tick_json(h, 0));
    assert!(frames.is_empty());
    assert!(snap.is_null());
    assert_eq!(
        mgr.send_action_json(h, r#"{"type":"requestCurve"}"#),
        "会话不存在"
    );
    // Destroying twice is harmless; creating again yields a fresh handle.
    mgr.destroy_session(h);
    let h2 = mgr.create_session("b9x", true);
    assert_ne!(h, h2);
}

#[test]
fn global_wrappers_work_end_to_end() {
    // Exercise the process-wide manager used by the JNI layer.
    let h = b9x_core::core::create_session("b5", true);
    assert!(h > 0);
    b9x_core::core::on_connected(h);
    let mut now = 0i64;
    let mut snap = Value::Null;
    let mut frames = Vec::new();
    for _ in 0..35 {
        let (f, s) = parse_tick(&b9x_core::core::tick_json(h, now));
        frames.extend(f);
        snap = s;
        now += 40;
    }
    assert_eq!(frames, vec!["A5A00000", "2400"]);
    assert_eq!(snap["modelCode"], "b5");
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["capabilities"]["supportsSmart"], true);
    assert_eq!(
        b9x_core::core::send_action_json(h, r#"{"type":"setB5Manual","wind":95}"#),
        ""
    );
    let (f, _) = parse_tick(&b9x_core::core::tick_json(h, now));
    assert_eq!(f, vec!["22735F"]);
    b9x_core::core::destroy_session(h);
    let (f, s) = parse_tick(&b9x_core::core::tick_json(h, now + 40));
    assert!(f.is_empty());
    assert!(s.is_null());
}

// ---------------------------------------------------------------------------
// B9X variant naming from real status frames
// ---------------------------------------------------------------------------

#[test]
fn variant_name_uses_status_ip_type_for_b9x_and_b8x() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", false);
    mgr.on_connected(h);
    // Build a 20-byte B9X status frame with ipType = 10 (Xilian).
    let sim = b9x_protocol::Simulator::new();
    let mut frame = sim.status_frame();
    frame[1] = 10;
    mgr.on_notify(h, &frame);
    let (_, snap) = parse_tick(&mgr.tick_json(h, 0));
    assert_eq!(snap["variantName"], "B9X 昔涟定制款 吸风散热器");

    let h2 = mgr.create_session("b8x", false);
    mgr.on_connected(h2);
    let sim8 = b9x_protocol::Simulator::new_for(CoolerModel::B8X);
    let mut frame8 = sim8.status_frame();
    frame8[1] = 3;
    mgr.on_notify(h2, &frame8);
    let (_, snap) = parse_tick(&mgr.tick_json(h2, 0));
    assert_eq!(snap["variantName"], "联名款 #3");
}

#[test]
fn led_effect_editable_colors_gated_by_model_capability() {
    // B6 and B7 have LedCapability::EffectsNoColor (ledEditableColors == false):
    // every exposed effect must report editableColors == false so the UI never
    // shows an RGB color editor on non-RGB-editable models.
    for code in ["b6", "b7"] {
        let mut demo = Demo::connected(code);
        let snap = demo.snapshot();
        assert_eq!(snap["capabilities"]["ledEditableColors"], false);
        let effects = snap["capabilities"]["ledEffectsForCurrentMode"]
            .as_array()
            .expect("ledEffectsForCurrentMode array");
        assert!(!effects.is_empty(), "{code} must expose LED effects");
        for eff in effects {
            assert_eq!(
                eff["editableColors"],
                Value::Bool(false),
                "{code} effect {} must not expose editableColors",
                eff["id"]
            );
        }
    }

    // B9X has full RGB editing: Breathing (5) is editable while Cyberpunk (20) is not.
    let mut b9x = Demo::connected("b9x");
    let snap = b9x.snapshot();
    assert_eq!(snap["capabilities"]["ledEditableColors"], true);
    let effects = snap["capabilities"]["ledEffectsForCurrentMode"]
        .as_array()
        .expect("b9x effects");
    let breathing = effects.iter().find(|e| e["id"] == 5).expect("breathing");
    assert_eq!(breathing["editableColors"], Value::Bool(true));
    let cyberpunk = effects.iter().find(|e| e["id"] == 20).expect("cyberpunk");
    assert_eq!(cyberpunk["editableColors"], Value::Bool(false));
}

// ---------------------------------------------------------------------------
// Temperature history completeness + B5 overclock cold-level contract
// ---------------------------------------------------------------------------

fn temp_history_frame(page: u8, samples: &[i8]) -> Vec<u8> {
    let mut frame = Vec::with_capacity(2 + samples.len());
    frame.push(0x40);
    frame.push(page);
    frame.extend(samples.iter().map(|&s| s as u8));
    frame
}

fn expected_temp_at(index: usize) -> i8 {
    (((index as i32) * 7 + 11) % 121 - 40) as i8
}

#[test]
fn temp_history_stays_empty_until_transfer_completes() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", false);
    assert!(h > 0);
    mgr.on_connected(h);
    let (_, snap) = parse_tick(&mgr.tick_json(h, 0));
    assert_eq!(snap["demoMode"], false);
    assert_eq!(snap["tempHistory"], serde_json::json!([]));
    assert_eq!(
        mgr.send_action_json(h, r#"{"type":"requestTempHistory"}"#),
        ""
    );

    // 0x41 announces 180 samples as `41 <180/100> <180%100>` = `41 01 50`.
    mgr.on_notify(h, &[0x41, 0x01, 0x50]);
    let samples: Vec<i8> = (0..180).map(expected_temp_at).collect();

    // Only page 0 arrived: the snapshot must NOT flatten the missing slots to 0.
    mgr.on_notify(h, &temp_history_frame(0, &samples[0..18]));
    let (_, snap) = parse_tick(&mgr.tick_json(h, 10));
    assert_eq!(
        snap["tempHistory"],
        serde_json::json!([]),
        "incomplete 0x40 transfer must expose [] instead of zero-filled samples"
    );

    // Remaining pages arrive, but 0x42 is still missing -> still [].
    for page in 1..10usize {
        mgr.on_notify(
            h,
            &temp_history_frame(page as u8, &samples[page * 18..(page + 1) * 18]),
        );
    }
    let (_, snap) = parse_tick(&mgr.tick_json(h, 20));
    assert_eq!(
        snap["tempHistory"],
        serde_json::json!([]),
        "transfer is incomplete until the 0x42 end frame arrives"
    );

    // 0x42 completes the transfer: exactly 180 accurate values are exposed.
    mgr.on_notify(h, &[0x42]);
    let (_, snap) = parse_tick(&mgr.tick_json(h, 30));
    let history = snap["tempHistory"].as_array().expect("tempHistory array");
    assert_eq!(history.len(), 180);
    let values: Vec<i64> = history
        .iter()
        .map(|v| v.as_i64().expect("integer sample"))
        .collect();
    let expected: Vec<i64> = samples.iter().map(|&v| v as i64).collect();
    assert_eq!(values, expected);
}

#[test]
fn set_b5_overclock_supports_optional_cold_level() {
    for code in ["b5", "b5pro", "b5x"] {
        let mut demo = Demo::connected(code);

        // Omitted cold keeps the legacy default: cold 173 (0xAD), wind 134 (0x86).
        let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock"}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["23AD86"], "{code} default overclock frame");

        // Explicit null behaves exactly like omitted.
        let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock","cold":null}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["23AD86"], "{code} null cold overclock frame");

        // Valid overclock cold levels from capabilities: 134 (0x86) / 153 (0x99) / 173 (0xAD).
        let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock","cold":153}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["239986"], "{code} cold=153 overclock frame");

        let (r, f) = demo.action_frames(r#"{"type":"setB5Overclock","cold":134}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["238686"], "{code} cold=134 overclock frame");

        // Illegal values are rejected with a non-empty Chinese error and no frames.
        for (json, needle) in [
            (r#"{"type":"setB5Overclock","cold":99}"#, "冷量"),
            (r#"{"type":"setB5Overclock","cold":184}"#, "冷量"),
            (r#"{"type":"setB5Overclock","cold":-1}"#, "冷量"),
            (r#"{"type":"setB5Overclock","cold":"153"}"#, "cold"),
        ] {
            let result = demo.mgr.send_action_json(demo.h, json);
            assert_err(&result, needle);
            let (frames, _) = demo.run(120);
            assert!(frames.is_empty(), "{code} rejected action must emit no frames");
        }
    }
}

// ---------------------------------------------------------------------------
// Review fixes: overclock slots, UUID raw bytes, wind range, index range,
// clock handling and demo disconnect
// ---------------------------------------------------------------------------

#[test]
fn snapshot_exposes_overclock_slots_and_uuid_raw_bytes() {
    // B9X demo closed loop: handshake reply provides 10 raw UUID bytes.
    let mut b9 = Demo::connected("b9x");
    let snap = b9.snapshot();
    let expected: Vec<i64> = b9x_protocol::SAMPLE_HANDSHAKE_REPLY[2..12]
        .iter()
        .map(|&b| b as i64)
        .collect();
    assert_eq!(snap["uuidBytes"], serde_json::json!(expected));
    assert_eq!(snap["uuid"], b9x_protocol::SAMPLE_UUID);
    // Group E (B9X/B8X/B7) has no overclock slots in its status layout.
    assert_eq!(snap["coldLevelOverclock"], 0);
    assert_eq!(snap["windLevelOverclock"], 0);

    // Disconnected session: uuidBytes is an empty array before handshake.
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    let (_, snap) = parse_tick(&mgr.tick_json(h, 1000));
    assert_eq!(snap["uuidBytes"], serde_json::json!([]));
    assert_eq!(snap["coldLevelOverclock"], 0);
    assert_eq!(snap["windLevelOverclock"], 0);

    // B6 status layout carries the overclock slots: the demo simulator starts
    // with coldOC 178 / windOC 5000, parsed from [13] and [12]*100+[19].
    let mut b6 = Demo::connected("b6");
    let snap = b6.snapshot();
    assert_eq!(snap["coldLevelOverclock"], 178);
    assert_eq!(snap["windLevelOverclock"], 5000);

    // B5 layout: coldOC 134 ([13]) / windOC 77 ([12]).
    let mut b5 = Demo::connected("b5");
    let snap = b5.snapshot();
    assert_eq!(snap["coldLevelOverclock"], 134);
    assert_eq!(snap["windLevelOverclock"], 77);
}

#[test]
fn set_fixed_manual_rejects_truncating_wind_values_without_frames() {
    // 29600 / 30100 would wrap `(wind / 100) as u8` to plausible RPM values if
    // truncated; they must be rejected cleanly with no outbound frames.
    for code in ["b9x", "b8x"] {
        let mut demo = Demo::connected(code);
        for wind in [29_600i64, 30_100, 25_501, 65_535] {
            let json = format!(r#"{{"type":"setFixedManual","cold":155,"wind":{wind}}}"#);
            let result = demo.mgr.send_action_json(demo.h, &json);
            assert_err(&result, "wind");
            let (frames, _) = demo.run(120);
            assert!(
                frames.is_empty(),
                "{code} rejected wind={wind} must emit no frames, got {frames:?}"
            );
        }
        // A valid value still works right after the rejected ones.
        let (r, f) = demo.action_frames(r#"{"type":"setFixedManual","cold":155,"wind":4500}"#);
        assert_ok(&r);
        assert_eq!(f, vec!["20019B2D00009B2D00"], "{code} valid wind=4500");
    }

    // B6 manual/overclock encoders also reject the truncating wind values.
    let mut b6 = Demo::connected("b6");
    for json in [
        r#"{"type":"setFixedManual","cold":125,"wind":30100}"#,
        r#"{"type":"setFixedManual","cold":125,"wind":29600}"#,
        r#"{"type":"setB6Overclock","wind":30100,"overclock":true}"#,
        r#"{"type":"setB6Overclock","wind":29600,"overclock":true}"#,
    ] {
        let result = b6.mgr.send_action_json(b6.h, json);
        assert_err(&result, "wind");
        let (frames, _) = b6.run(120);
        assert!(frames.is_empty(), "rejected {json} emitted {frames:?}");
    }
}

#[test]
fn preset_index_out_of_range_is_rejected_consistently() {
    let mut demo = Demo::connected("b9x");
    // Values above u32::MAX (would truncate on armv7 `as usize`) and negatives.
    for index in [-1i64, 4_300_000_000, 4_294_967_296, i64::MAX, i64::MIN] {
        let json = format!(r#"{{"type":"setSmartPreset","index":{index}}}"#);
        let result = demo.mgr.send_action_json(demo.h, &json);
        assert_err(&result, "智能预设索引");
        let (frames, _) = demo.run(120);
        assert!(frames.is_empty(), "index {index} emitted {frames:?}");

        let json = format!(r#"{{"type":"setFixedPreset","index":{index}}}"#);
        let result = demo.mgr.send_action_json(demo.h, &json);
        assert_err(&result, "固定预设索引");
        let (frames, _) = demo.run(120);
        assert!(frames.is_empty(), "index {index} emitted {frames:?}");
    }

    // B7 fixed preset list uses the same guarded conversion.
    let mut b7 = Demo::connected("b7");
    let result = b7
        .mgr
        .send_action_json(b7.h, r#"{"type":"setFixedPreset","index":4294967296}"#);
    assert_err(&result, "固定预设索引");
    let (frames, _) = b7.run(120);
    assert!(frames.is_empty());
}

#[test]
fn demo_clock_rollback_does_not_freeze_local_time() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    assert!(h > 0);
    mgr.on_connected(h);

    // First tick anchors the accumulated timeline at 0.
    let _ = mgr.tick_json(h, 100_000);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 0);
    let _ = mgr.tick_json(h, 100_040);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 40);

    // Backwards clock step: delta is 0, local time holds but the raw baseline
    // is re-anchored immediately so the very next forward tick advances.
    let _ = mgr.tick_json(h, 50_000);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 40);
    let _ = mgr.tick_json(h, 50_040);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 80);

    // Negative caller timestamps are clamped to 0 without panicking.
    let (_, snap) = parse_tick(&mgr.tick_json(h, -5_000));
    assert_eq!(snap["connected"], true);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 80);
    let _ = mgr.tick_json(h, 40);
    assert_eq!(mgr.session(h).unwrap().local_now_ms(), 120);
}

#[test]
fn demo_large_time_jump_fast_forwards_without_status_storm() {
    let mut mgr = SessionManager::new();
    let h = mgr.create_session("b9x", true);
    mgr.on_connected(h);
    let mut now = 1_000_000i64;
    for _ in 0..30 {
        let _ = mgr.tick_json(h, now);
        now += 40;
    }
    let local_before = mgr.session(h).unwrap().local_now_ms();
    assert!(local_before > 0);

    // App backgrounded for one hour: one tick must advance the whole hour
    // cheaply (no per-100ms loop, no thousands of queued 0x13 frames).
    let jump = 3_600_000i64;
    let last_tick = now - 40; // timestamp of the last tick above
    let jump_at = last_tick + jump;
    let (_frames, snap) = parse_tick(&mgr.tick_json(h, jump_at));
    assert_eq!(snap["connected"], true);
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(
        mgr.session(h).unwrap().local_now_ms(),
        local_before + jump as u64
    );
    // The closed loop remains healthy afterwards: next 1 s still advances
    // local time by the tick delta and keeps a valid snapshot.
    let mut t = jump_at;
    for _ in 0..30 {
        t += 40;
        let _ = mgr.tick_json(h, t);
    }
    assert_eq!(
        mgr.session(h).unwrap().local_now_ms(),
        local_before + jump as u64 + 1_200
    );
    let snap = demo_snapshot(&mut mgr, h, t + 40);
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["connected"], true);
}

fn demo_snapshot(mgr: &mut SessionManager, h: i64, now: i64) -> Value {
    parse_tick(&mgr.tick_json(h, now)).1
}

#[test]
fn demo_disconnect_ends_freeze_and_clears_unsent_replies() {
    let mut demo = Demo::connected("b9x");
    let (r, f) = demo.action_frames(r#"{"type":"setFreeze","enabled":true}"#);
    assert_ok(&r);
    assert!(f.contains(&"26010000".to_string()));
    let (_, snap) = demo.run(1000);
    assert_eq!(snap["freezeOn"], true);

    demo.mgr.on_disconnected(demo.h);
    let (frames, snap) = demo.tick();
    assert!(frames.is_empty(), "disconnect must not emit queued replies");
    assert_eq!(snap["connected"], false);
    assert_eq!(snap["freezeOn"], false);

    // Reconnect: the demo simulator must not still be in Freeze.
    demo.mgr.on_connected(demo.h);
    let (frames, snap) = demo.run(1320);
    assert_eq!(frames, vec!["A5A00000", "5100", "2204", "2400", "61"]);
    assert_eq!(snap["connected"], true);
    assert_eq!(snap["hasStatus"], true);
    assert_eq!(snap["freezeOn"], false);
}
