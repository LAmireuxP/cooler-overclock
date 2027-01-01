//! All-model protocol tests: names, capabilities, five status branches,
//! legacy encoders, model whitelists, firmware gates, session and simulator.

use b9x_protocol::*;

const B9X_STATUS: [u8; 20] = [
    0x13, 0x00, 0x02, 0x91, 0x28, 0x00, 0x06, 0x08, 0x04, 0x2A, 0x2D, 0xC9, 0x25, 0x32, 0xFF, 0x0C,
    0x01, 0x03, 0x00, 0x00,
];

fn bytes(hex_str: &str) -> Vec<u8> {
    hex_str
        .split_whitespace()
        .map(|h| u8::from_str_radix(h, 16).expect("hex byte"))
        .collect()
}

fn assert_same(actual: &[u8], expected: &str) {
    assert_eq!(hex(actual), expected);
}

fn caps_of(model: CoolerModel) -> CoolerCapabilities {
    model.capabilities(None)
}

fn smart(model: CoolerModel, index: usize) -> SmartPresetInfo {
    caps_of(model).smart_presets[index]
}

fn model_action(model: CoolerModel, action: ModelAction) -> Frame {
    encode_model_action(model, action).unwrap_or_else(|e| panic!("{model:?} {action:?}: {e}"))
}

// ---------------------------------------------------------------------------
// 1. Model list, Bluetooth names, codes, families
// ---------------------------------------------------------------------------

#[test]
fn all_ten_bluetooth_names_parse_case_insensitively() {
    assert_eq!(CoolerModel::ALL.len(), 10);
    assert_eq!(CoolerModel::all().len(), 10);
    assert_eq!(CoolerModel::all(), CoolerModel::ALL);

    let expected: [(CoolerModel, &str, &str); 10] = [
        (CoolerModel::B3, "Flydigi Waspwing2 Pro", "b3"),
        (CoolerModel::B5, "Flydigi B5", "b5"),
        (CoolerModel::B5Pro, "Flydigi B5Pro", "b5p"),
        (CoolerModel::B5X, "Flydigi B5X", "b5p"),
        (CoolerModel::B6, "Flydigi B6", "b6"),
        (CoolerModel::B6X, "Flydigi B6X", "b6x"),
        (CoolerModel::B7, "Flydigi B7", "b7"),
        (CoolerModel::B7X, "Flydigi B7X", "b7x"),
        (CoolerModel::B8X, "Flydigi B8X", "b8x"),
        (CoolerModel::B9X, "Flydigi B9X", "b9x"),
    ];
    for (model, name, code) in expected {
        assert_eq!(model.bt_name(), name);
        assert_eq!(model.device_code(), code);
        assert_eq!(CoolerModel::from_bt_name(name), Some(model));
        assert_eq!(CoolerModel::from_bt_name(&name.to_ascii_lowercase()), Some(model));
        assert_eq!(CoolerModel::from_bt_name(&name.to_ascii_uppercase()), Some(model));
        assert!(!model.display_name().is_empty());
    }
    assert!(CoolerModel::B3.display_name().contains("蜂翼 2 Pro"));
    assert!(CoolerModel::B5.display_name().contains("飞智 B5"));
    assert!(CoolerModel::B5X.display_name().contains("B5X"));
    assert_eq!(CoolerModel::B9X.display_name(), "飞智 B9X");

    // Exact match only.
    for bad in [
        "",
        "Flydigi B8",
        "Flydigi B9",
        "Flydigi B6 Lite",
        "Flydigi BS3 Pro",
        " Flydigi B9X",
        "Flydigi B9X ",
        "Flydigi  B9X",
        "Flydigi B9",
        "B9X",
    ] {
        assert_eq!(CoolerModel::from_bt_name(bad), None, "{bad:?}");
    }

    // Device code map: 10 names → 9 distinct codes (B5Pro/B5X share b5p).
    let mut codes: Vec<&str> = CoolerModel::ALL.iter().map(|m| m.device_code()).collect();
    codes.sort_unstable();
    codes.dedup();
    assert_eq!(codes.len(), 9);

    // Families.
    let family = |m: CoolerModel| m.protocol_family();
    assert_eq!(family(CoolerModel::B3), ProtocolFamily::GroupA_B3);
    for m in [CoolerModel::B5, CoolerModel::B5Pro, CoolerModel::B5X] {
        assert_eq!(family(m), ProtocolFamily::GroupB_B5);
    }
    for m in [CoolerModel::B6, CoolerModel::B6X] {
        assert_eq!(family(m), ProtocolFamily::GroupC_B6);
    }
    for m in [CoolerModel::B7, CoolerModel::B7X] {
        assert_eq!(family(m), ProtocolFamily::GroupD_B7);
    }
    for m in [CoolerModel::B8X, CoolerModel::B9X] {
        assert_eq!(family(m), ProtocolFamily::GroupE_B8_B9);
    }
}

// ---------------------------------------------------------------------------
// 2. Capabilities
// ---------------------------------------------------------------------------

#[test]
fn capability_matrix_modes_presets_and_ranges() {
    use CoolerModel::*;
    let expected_counts = [
        (B3, PowerTierMode::None, 0usize),
        (B5, PowerTierMode::OverclockBool, 3),
        (B5Pro, PowerTierMode::OverclockBool, 3),
        (B5X, PowerTierMode::OverclockBool, 3),
        (B6, PowerTierMode::OverclockBool, 2),
        (B6X, PowerTierMode::OverclockBool, 2),
        (B7, PowerTierMode::ThreeTier10_20_30W, 2),
        (B7X, PowerTierMode::ThreeTier10_20_30W, 2),
        (B8X, PowerTierMode::ThreeTier10_20_30W, 3),
        (B9X, PowerTierMode::ThreeTier10_20_30W, 2),
    ];
    for (model, tier_mode, smart_count) in expected_counts {
        let caps = caps_of(model);
        assert_eq!(caps.model, model);
        assert_eq!(caps.power_tier_mode, tier_mode, "{model:?}");
        assert_eq!(caps.smart_presets.len(), smart_count, "{model:?}");
        assert_eq!(caps.supports_smart, smart_count > 0);
        assert!(caps.supports_led_switch);
        assert!(caps.supports_temp_history);
    }

    // B5 Smart presets: target / wind / cold / OC slots.
    let b5: Vec<(u8, u16, u8, u16, u8)> = caps_of(B5)
        .smart_presets
        .iter()
        .map(|p| (p.target_temp, p.wind, p.cold, p.wind_overclock, p.cold_overclock))
        .collect();
    assert_eq!(
        b5,
        vec![(18, 77, 115, 77, 134), (16, 95, 115, 95, 153), (16, 115, 115, 134, 173)]
    );
    // B6
    let b6: Vec<(u8, u16, u8, u16, u8)> = caps_of(B6)
        .smart_presets
        .iter()
        .map(|p| (p.target_temp, p.wind, p.cold, p.wind_overclock, p.cold_overclock))
        .collect();
    assert_eq!(b6, vec![(12, 4500, 125, 5000, 178), (8, 4500, 125, 5500, 178)]);
    // B7
    let b7: Vec<(u8, u16, u8, u16, u8)> = caps_of(B7)
        .smart_presets
        .iter()
        .map(|p| (p.target_temp, p.wind, p.cold, p.wind_overclock, p.cold_overclock))
        .collect();
    assert_eq!(b7, vec![(10, 4500, 104, 4500, 155), (6, 5500, 104, 5500, 155)]);
    // B8X
    let b8x: Vec<(u8, u16, u8, u16, u8)> = caps_of(B8X)
        .smart_presets
        .iter()
        .map(|p| (p.target_temp, p.wind, p.cold, p.wind_overclock, p.cold_overclock))
        .collect();
    assert_eq!(
        b8x,
        vec![(6, 4000, 92, 4000, 145), (2, 4000, 92, 4500, 155), (0, 4000, 92, 5700, 175)]
    );
    // B9X
    let b9x: Vec<(u8, u16, u8, u16, u8)> = caps_of(B9X)
        .smart_presets
        .iter()
        .map(|p| (p.target_temp, p.wind, p.cold, p.wind_overclock, p.cold_overclock))
        .collect();
    assert_eq!(b9x, vec![(6, 4000, 145, 4000, 145), (0, 5500, 175, 5500, 175)]);

    // Fixed / Manual descriptions.
    let b3f = caps_of(B3).fixed;
    assert!(!b3f.supported);
    assert_eq!((b3f.fan_min, b3f.fan_max, b3f.fan_step), (120, 255, 1));

    let b5f = caps_of(B5).fixed;
    assert!(b5f.supported && b5f.voltage_semantics && b5f.fan_slider);
    assert_eq!((b5f.fan_min, b5f.fan_max), (57, 115));
    assert_eq!(b5f.cold_presets, &[115]);
    assert!(b5f.supports_overclock_mode);
    assert_eq!(b5f.overclock_cold, Some(173));
    assert_eq!(b5f.overclock_wind, Some(134));
    assert_eq!(b5f.overclock_cold_values, &[134, 153, 173]);

    let b6f = caps_of(B6).fixed;
    assert!(b6f.supported && b6f.fixed_is_overclock && b6f.supports_overclock_mode);
    assert!(!b6f.voltage_semantics);
    assert_eq!((b6f.fan_min, b6f.fan_max, b6f.fan_step), (4500, 5500, 100));
    assert_eq!(b6f.cold_presets, &[125]);
    assert_eq!(b6f.overclock_cold_values, &[178, 200]);

    let b7f = caps_of(B7).fixed;
    assert_eq!(b7f.cold_presets, &[104, 149, 155, 199]);
    assert_eq!(b7f.presets.len(), 4);
    assert_eq!((b7f.fan_min, b7f.fan_max, b7f.fan_step), (4500, 5500, 100));
    assert_eq!(b7f.regular_cold, None);
    assert_eq!(caps_of(B7X).fixed, b7f);

    for model in [B8X, B9X] {
        let f = caps_of(model).fixed;
        assert_eq!(f.cold_presets, &[145, 155, 175]);
        assert_eq!(f.presets.len(), 3);
        assert_eq!(
            f.presets
                .iter()
                .map(|p| (p.cold, p.wind))
                .collect::<Vec<_>>(),
            vec![(145, Some(4000)), (155, Some(4500)), (175, Some(5700))]
        );
        assert_eq!((f.fan_min, f.fan_max), (4000, 5700));
        assert_eq!(f.regular_cold, Some(92));
    }

    // Custom curve: B9X only.
    for model in CoolerModel::ALL {
        let caps = caps_of(model);
        assert_eq!(caps.supports_custom_curve, model == B9X, "{model:?}");
        assert_eq!(
            caps.custom_curve_points,
            if model == B9X { Some(9) } else { None }
        );
    }

    // Expert ranges.
    let e7 = caps_of(B7).expert.unwrap();
    assert_eq!((e7.target_min, e7.target_max, e7.wind_min, e7.wind_max), (6, 16, 4500, 5500));
    assert_eq!(e7.cold_max, 199);
    let e8 = caps_of(B8X).expert.unwrap();
    assert_eq!((e8.target_min, e8.target_max, e8.wind_min, e8.wind_max, e8.cold_max), (1, 20, 4000, 5500, 175));
    let e9 = caps_of(B9X).expert.unwrap();
    assert_eq!((e9.target_min, e9.target_max, e9.wind_min, e9.wind_max, e9.cold_max), (0, 20, 4000, 5500, 184));
    for model in [B3, B5, B5Pro, B5X, B6, B6X] {
        let caps = caps_of(model);
        assert!(!caps.supports_expert_mode);
        assert_eq!(caps.expert, None);
    }
    for model in [B7, B7X, B8X, B9X] {
        assert!(caps_of(model).supports_expert_mode);
    }

    // Feature switches.
    for model in CoolerModel::ALL {
        let caps = caps_of(model);
        let quick = matches!(model, B7 | B7X | B8X | B9X);
        let timed = matches!(model, B8X | B9X);
        let alerts = !matches!(model, B3 | B5 | B5Pro | B5X);
        assert_eq!(caps.supports_quick_switch, quick, "{model:?}");
        assert_eq!(caps.supports_timed_shutdown, timed, "{model:?}");
        assert_eq!(caps.supports_protection_alerts, alerts, "{model:?}");
        assert_eq!(caps.supports_protection_switch, alerts, "{model:?}");
        let freeze = model == B9X; // with fw None, B8X gate is not met
        assert_eq!(caps.supports_freeze, freeze, "{model:?}");
    }
}

#[test]
fn firmware_gated_capabilities_b8x_and_b9x() {
    // B8X Freeze requires fw >= 0.3.1; Always-on 0x0B requires fw >= 0.5.0.
    let none = CoolerModel::B8X.capabilities(None);
    assert!(!none.supports_freeze);
    assert!(!none.led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert_eq!(none.led.always_on_min_firmware, Some("0.5.0"));

    let fw030 = CoolerModel::B8X.capabilities(Some("0.3.0"));
    assert!(!fw030.supports_freeze);
    assert!(!fw030.led.supports_effect_any_mode(LedEffect::AlwaysOn));

    let fw031 = CoolerModel::B8X.capabilities(Some("0.3.1"));
    assert!(fw031.supports_freeze);
    assert!(!fw031.led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert_eq!(fw031.led.effects.len(), 6);

    let fw049 = CoolerModel::B8X.capabilities(Some("0.4.9"));
    assert!(fw049.supports_freeze);
    assert!(!fw049.led.supports_effect_any_mode(LedEffect::AlwaysOn));

    let fw050 = CoolerModel::B8X.capabilities(Some("0.5.0"));
    assert!(fw050.supports_freeze);
    assert!(fw050.led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert_eq!(fw050.led.effects.len(), 7);

    // Numeric comparison, not string comparison.
    let fw0100 = CoolerModel::B8X.capabilities(Some("0.10.0"));
    assert!(fw0100.supports_freeze);
    assert!(fw0100.led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert!(firmware_at_least("0.10.0", "0.5.0"));
    assert!(!firmware_at_least("0.5.0", "0.10.0"));
    assert!(firmware_at_least("v1.2.3", "0.3.1"));
    assert!(!firmware_at_least("garbage", "0.3.1"));
    assert_eq!(parse_firmware_version("0.3.1"), Some((0, 3, 1)));
    assert_eq!(parse_firmware_version("1"), Some((1, 0, 0)));

    // B9X supports Freeze regardless of firmware / None.
    for fw in [None, Some("0.2.0"), Some("0.3.0"), Some("0.5.0")] {
        let caps = CoolerModel::B9X.capabilities(fw);
        assert!(caps.supports_freeze);
        assert_eq!(caps.led.effects.len(), 10);
        assert!(caps.led.supports_effect_any_mode(LedEffect::AlwaysOn));
    }

    // Non-B8X/B9X never support freeze, even with a new firmware string.
    for model in [CoolerModel::B3, CoolerModel::B5, CoolerModel::B6, CoolerModel::B7] {
        assert!(!model.capabilities(Some("9.9.9")).supports_freeze);
    }
}

#[test]
fn led_capabilities_effects_and_color_permissions() {
    use CoolerModel::*;
    for model in [B3, B5, B5Pro, B5X] {
        let led = caps_of(model).led;
        assert_eq!(led.support, LedCapability::SwitchOnly);
        assert!(!led.configurable);
        assert!(led.supports_switch);
        assert!(!led.editable_colors);
        assert!(led.effects.is_empty());
        assert!(led.effects_for_run_mode(0).is_empty());
    }
    let b6 = caps_of(B6).led;
    assert_eq!(b6.support, LedCapability::EffectsNoColor);
    assert!(b6.configurable);
    assert!(!b6.editable_colors);
    assert_eq!(
        b6.effects,
        &[LedEffect::Flow, LedEffect::Breathing, LedEffect::AlwaysOn]
    );
    assert_eq!(
        caps_of(B7).led.effects,
        &[LedEffect::Flow, LedEffect::Breathing, LedEffect::AlwaysOn]
    );
    for model in [B6X, B7X] {
        let led = caps_of(model).led;
        assert_eq!(led.support, LedCapability::FullEffects);
        assert!(led.editable_colors);
        assert_eq!(
            led.effects,
            &[
                LedEffect::Flow,
                LedEffect::Gradient,
                LedEffect::Breathing,
                LedEffect::Cutover
            ]
        );
    }
    let b8x_old = CoolerModel::B8X.capabilities(Some("0.3.0")).led;
    assert_eq!(b8x_old.effects.len(), 6);
    assert!(!b8x_old.effects.contains(&LedEffect::AlwaysOn));
    let b8x_new = CoolerModel::B8X.capabilities(Some("0.5.0")).led;
    assert_eq!(b8x_new.effects.len(), 7);
    assert!(b8x_new.effects.contains(&LedEffect::AlwaysOn));
    let b9x = caps_of(B9X).led;
    assert_eq!(b9x.support, LedCapability::FullEffects);
    assert!(b9x.editable_colors);
    assert_eq!(b9x.effects.len(), 10);
    assert!(!b9x.effects.contains(&LedEffect::SmartControl));

    // Dynamic 0x0C: Smart (0) and Expert (3) only.
    assert_eq!(caps_of(B9X).led_effects(0), LedEffect::ALL.to_vec());
    assert_eq!(caps_of(B9X).led_effects(3), LedEffect::ALL.to_vec());
    let fixed_b9x = caps_of(B9X).led_effects(1);
    assert_eq!(fixed_b9x.len(), 10);
    assert!(!fixed_b9x.contains(&LedEffect::SmartControl));
    assert!(!caps_of(B9X).led_effects(2).contains(&LedEffect::SmartControl));
    assert!(!caps_of(B9X).led_effects(4).contains(&LedEffect::SmartControl));
    assert!(caps_of(B9X).supports_led_effect(LedEffect::SmartControl, 0));
    assert!(!caps_of(B9X).supports_led_effect(LedEffect::SmartControl, 1));

    // B6 has Smart Control dynamically even without colour editing.
    assert!(caps_of(B6).led_effects(0).contains(&LedEffect::SmartControl));
    assert_eq!(caps_of(B6).led_effects(0).len(), 4);
    assert_eq!(caps_of(B6).led_effects(1).len(), 3);
    assert!(!caps_of(B6).led_effects(1).contains(&LedEffect::SmartControl));

    // B8X fw gates AlwaysOn but keeps dynamic Smart Control.
    let old = CoolerModel::B8X.capabilities(Some("0.3.0"));
    assert_eq!(old.led_effects(0).len(), 7);
    assert!(old.led_effects(0).contains(&LedEffect::SmartControl));
    assert!(!old.led_effects(0).contains(&LedEffect::AlwaysOn));
    let new = CoolerModel::B8X.capabilities(Some("0.5.0"));
    assert_eq!(new.led_effects(0).len(), 8);
    assert!(new.led_effects(0).contains(&LedEffect::AlwaysOn));
    assert_eq!(new.led_effects(1).len(), 7);
    assert!(!new.led_effects(1).contains(&LedEffect::SmartControl));

    // Always-on default colour: B8X ipType 3 is #FFE01C, otherwise white.
    assert_eq!(caps_of(B8X).always_on_default_color(3), [0xFF, 0xE0, 0x1C]);
    assert_eq!(caps_of(B8X).always_on_default_color(0), [0xFF, 0xFF, 0xFF]);
    assert_eq!(caps_of(B9X).always_on_default_color(3), [0xFF, 0xFF, 0xFF]);
}

#[test]
fn voltage_helpers_and_cold_intensity_thresholds() {
    let cold_cases = [
        (0u8, "--"),
        (19, "1.5V"),
        (38, "2.0V"),
        (57, "2.5V"),
        (77, "3.0V"),
        (95, "3.5V"),
        (115, "4.0V"),
        (134, "4.5V"),
        (153, "5.0V"),
        (173, "5.5V"),
        (12, "12"),
        (255, "255"),
    ];
    for (level, label) in cold_cases {
        assert_eq!(format_b5_cold_level(level), label);
        assert_eq!(format_b5_cold(level), label);
    }
    let wind_cases = [
        (57u8, "2.5V"),
        (77, "3.0V"),
        (95, "3.5V"),
        (115, "4.0V"),
        (134, "4.5V"),
        (19, "19"),
        (173, "173"),
    ];
    for (level, label) in wind_cases {
        assert_eq!(format_b5_wind_level(level), label);
        assert_eq!(format_b5_wind(level), label);
    }
    let b5 = caps_of(CoolerModel::B5);
    assert_eq!(b5.format_cold_level(115), "4.0V");
    assert_eq!(b5.format_wind_level(77), "3.0V");
    assert_eq!(b5.format_wind_level(4500), "4500");
    let b9 = caps_of(CoolerModel::B9X);
    assert_eq!(b9.format_cold_level(145), "145");
    assert_eq!(b9.format_wind_level(4000), "4000");

    // Thresholds: B8X/B9X use 145/155/175, B7/B7X use 104/149/190.
    assert_eq!(ColdIntensityThresholds::B8X_B9X.tuple(), (145, 155, 175));
    assert_eq!(ColdIntensityThresholds::B7_B7X.tuple(), (104, 149, 190));
    let t8 = caps_of(CoolerModel::B8X).cold_intensity_thresholds;
    assert_eq!(t8, ColdIntensityThresholds::B8X_B9X);
    let t9 = caps_of(CoolerModel::B9X).cold_intensity_thresholds;
    assert_eq!(t9, ColdIntensityThresholds::B8X_B9X);
    for model in [CoolerModel::B7, CoolerModel::B7X] {
        assert_eq!(
            caps_of(model).cold_intensity_thresholds,
            ColdIntensityThresholds::B7_B7X
        );
    }
    assert_eq!(caps_of(CoolerModel::B6).cold_intensity_thresholds.tuple(), (104, 149, 190));

    let b8_cases = [
        (0u8, ColdIntensity::Weak),
        (144, ColdIntensity::Weak),
        (145, ColdIntensity::Medium),
        (154, ColdIntensity::Medium),
        (155, ColdIntensity::Strong),
        (174, ColdIntensity::Strong),
        (175, ColdIntensity::Extreme),
        (255, ColdIntensity::Extreme),
    ];
    for (output, expected) in b8_cases {
        assert_eq!(t9.classify(output), expected, "B9X output {output}");
        assert_eq!(t8.classify(output), expected, "B8X output {output}");
    }
    let b7_cases = [
        (0u8, ColdIntensity::Weak),
        (104, ColdIntensity::Weak),
        (105, ColdIntensity::Medium),
        (149, ColdIntensity::Medium),
        (150, ColdIntensity::Strong),
        (189, ColdIntensity::Strong),
        (190, ColdIntensity::Extreme),
        (255, ColdIntensity::Extreme),
    ];
    let t7 = ColdIntensityThresholds::B7_B7X;
    for (output, expected) in b7_cases {
        assert_eq!(t7.classify(output), expected, "B7 output {output}");
    }
    // Status helper picks the model thresholds.
    let mut b7_frame = [0u8; 20];
    b7_frame[0] = 0x13;
    b7_frame[3] = 150;
    b7_frame[10] = 150;
    b7_frame[14] = 0xFF;
    let s7 = parse_status_for(CoolerModel::B7, &b7_frame[..18]).unwrap();
    assert_eq!(s7.cold_intensity_for(CoolerModel::B7), ColdIntensity::Strong);
    // The legacy B9X helper keeps its 145/155/175 thresholds (150 → Medium).
    assert_eq!(s7.cold_intensity(), ColdIntensity::Medium);
    let mut b9_frame = B9X_STATUS;
    b9_frame[10] = 150;
    let s9 = parse_status_for(CoolerModel::B9X, &b9_frame).unwrap();
    assert_eq!(s9.cold_intensity_for(CoolerModel::B9X), ColdIntensity::Medium);
    // Existing B9X helper remains unchanged.
    assert_eq!(parse_status(&B9X_STATUS).unwrap().cold_intensity(), ColdIntensity::Weak);
}

// ---------------------------------------------------------------------------
// 3. Five status-frame branches
// ---------------------------------------------------------------------------

#[test]
fn status_branch_group_a_b3() {
    let mut frame = [0u8; 9];
    frame[0] = 0x13;
    frame[1] = 0x00; // negative
    frame[2] = 5;
    frame[6] = 180; // wind
    frame[7] = 155; // cold
    frame[8] = 1; // light on (== 1, not 0xFF)
    let s = parse_status_for(CoolerModel::B3, &frame).unwrap();
    assert_eq!(s.run_mode, RunMode::Fixed);
    assert_eq!(s.cold_temp_c, -5.0);
    assert_eq!(s.cold_temp_tenths, -50); // no decimal digits
    assert_eq!(s.wind_setpoint, 180);
    assert_eq!(s.cold_setpoint, 155);
    assert_eq!(s.cold_output, 155);
    assert_eq!(s.wind_duty, 180);
    assert!(s.light_on);
    assert_eq!(s.power_tier, PowerTier::W10);
    assert_eq!(s.overclock_usable_bool, None);
    assert!(!s.cold_protection_on && !s.freeze_on && !s.timed_running);

    frame[1] = 1; // positive
    frame[2] = 6;
    frame[8] = 0;
    let s = parse_status_for(CoolerModel::B3, &frame).unwrap();
    assert_eq!(s.cold_temp_c, 6.0);
    assert!(!s.light_on);

    // 20-byte notification with zero tail works too.
    let mut padded = [0u8; 20];
    padded[..9].copy_from_slice(&frame);
    assert!((parse_status_for(CoolerModel::B3, &padded).unwrap().cold_temp_c - 6.0).abs() < 1e-6);
    assert!(matches!(
        parse_status_for(CoolerModel::B3, &frame[..8]),
        Err(CodecError::Truncated { needed: 9, got: 8 })
    ));
    let mut wrong = frame;
    wrong[0] = 0x12;
    assert!(matches!(
        parse_status_for(CoolerModel::B3, &wrong),
        Err(CodecError::UnexpectedFrame { .. })
    ));
}

#[test]
fn status_branch_group_b_b5_little_endian_speed_and_extensions() {
    let mut f = [0u8; 16];
    f[0] = 0x13;
    f[1] = 0x00; // negative
    f[2] = 8;
    f[3] = 4;
    f[4] = 0; // Smart
    f[5] = 0xFF; // overClockUsable
    f[6] = 77; // wind regular
    f[7] = 115; // cold regular
    f[8] = 0xFF; // light
    f[9] = 18; // target
    f[10] = 0xA6; // speed low
    f[11] = 0x0E; // speed high -> 0x0EA6 = 3750 (little endian)
    f[12] = 77; // wind OC
    f[13] = 134; // cold OC
    f[14] = 0x55; // windRunLevel
    f[15] = 0x77; // coldRunLevel

    for model in [CoolerModel::B5, CoolerModel::B5Pro, CoolerModel::B5X] {
        let s = parse_status_for(model, &f).unwrap();
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.power_tier, PowerTier::W30);
        assert_eq!(s.overclock_usable_bool, Some(true));
        assert_eq!(s.cold_temp_tenths, -84);
        assert!((s.cold_temp_c - (-8.4)).abs() < 1e-4);
        assert_eq!(s.wind_setpoint, 77);
        assert_eq!(s.cold_setpoint, 115);
        assert_eq!(s.target_temp, 18);
        assert!(s.light_on);
        assert_eq!(s.fan_rpm, 3750);
        assert_eq!(s.wind_level_overclock, Some(77));
        assert_eq!(s.cold_level_overclock, Some(134));
        assert_eq!(s.wind_duty, 0x55);
        assert_eq!(s.cold_output, 0x77);
        assert_eq!(s.mode_custom, None);
        assert_eq!(s.led_effect, 0);
        assert_eq!(s.quick_switch, 0);
    }

    // Positive sign and different decimal.
    let mut pos = f;
    pos[1] = 1;
    pos[2] = 5;
    pos[3] = 7;
    assert!((parse_status_for(CoolerModel::B5, &pos).unwrap().cold_temp_c - 5.7).abs() < 1e-4);

    // Modes 1 / 2 and overclock-usable false.
    let mut manual = f;
    manual[4] = 1;
    manual[5] = 0;
    let s = parse_status_for(CoolerModel::B5, &manual).unwrap();
    assert_eq!(s.run_mode, RunMode::Fixed);
    assert_eq!(s.overclock_usable_bool, Some(false));
    assert_eq!(s.power_tier, PowerTier::W10);
    manual[4] = 2;
    assert_eq!(parse_status_for(CoolerModel::B5, &manual).unwrap().run_mode, RunMode::Overclock);
    manual[4] = 5;
    assert!(parse_status_for(CoolerModel::B5, &manual).is_err());

    // Base 10-byte frame: extension fields absent / zero.
    let s = parse_status_for(CoolerModel::B5, &f[..10]).unwrap();
    assert_eq!(s.fan_rpm, 0);
    assert_eq!(s.wind_level_overclock, None);
    assert_eq!(s.cold_level_overclock, None);
    assert_eq!(s.wind_duty, 0);
    assert_eq!(s.cold_output, 0);
    assert_eq!(s.cold_temp_tenths, -84);
    // Partial extension: 11 bytes is not enough for both speed bytes; 12 bytes is.
    let s = parse_status_for(CoolerModel::B5, &f[..11]).unwrap();
    assert_eq!(s.fan_rpm, 0);
    assert_eq!(s.wind_level_overclock, None);
    let s = parse_status_for(CoolerModel::B5, &f[..12]).unwrap();
    assert_eq!(s.fan_rpm, 3750);
    assert_eq!(s.wind_level_overclock, None);
    // 13 bytes gives windOC but not coldOC / run levels.
    let s = parse_status_for(CoolerModel::B5, &f[..13]).unwrap();
    assert_eq!(s.wind_level_overclock, Some(77));
    assert_eq!(s.cold_level_overclock, None);
    assert!(matches!(
        parse_status_for(CoolerModel::B5, &f[..9]),
        Err(CodecError::Truncated { needed: 10, got: 9 })
    ));
}

#[test]
fn status_branch_group_c_b6_mode_fold_nibbles_and_split_bytes() {
    let mut f = [0u8; 20];
    f[0] = 0x13;
    f[1] = 2; // ipType
    f[2] = 0xFB; // -5 signed integer
    f[3] = 1; // decimal -> -5.1
    f[4] = 3; // folds to Smart + modeCustom = true
    f[5] = 0xFF; // overClockUsable
    f[6] = 45; // wind high*100
    f[18] = 0; // wind low
    f[7] = 125; // cold regular
    f[8] = 0xFF; // light
    f[9] = 12; // target
    f[10] = 50; // speed low
    f[11] = 45; // speed high -> 45*100 + 50 = 4550
    f[12] = 50; // windOC high*100
    f[19] = 0; // windOC low -> 5000
    f[13] = 178; // coldOC
    f[14] = 140; // windRunLevel
    f[15] = 150; // coldRunLevel
    f[16] = 40; // hot surface
    f[17] = 0x21; // high nibble 2 = cold alarm, low nibble 1 = cold protection

    for model in [CoolerModel::B6, CoolerModel::B6X] {
        let s = parse_status_for(model, &f).unwrap();
        assert_eq!(s.ip_type, 2);
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.mode_custom, Some(true));
        assert_eq!(s.power_tier, PowerTier::W30);
        assert_eq!(s.overclock_usable_bool, Some(true));
        assert_eq!(s.cold_temp_tenths, -51);
        assert!((s.cold_temp_c - (-5.1)).abs() < 1e-4);
        assert_eq!(s.wind_setpoint, 4500);
        assert_eq!(s.cold_setpoint, 125);
        assert!(s.light_on);
        assert_eq!(s.target_temp, 12);
        assert_eq!(s.fan_rpm, 4550);
        assert_eq!(s.wind_level_overclock, Some(5000));
        assert_eq!(s.cold_level_overclock, Some(178));
        assert_eq!(s.wind_duty, 140);
        assert_eq!(s.cold_output, 150);
        assert_eq!(s.hot_temp_c, 40);
        assert_eq!(s.flags, 0x21);
        assert!(s.cold_protection_on);
        assert!(!s.hot_alarm);
        assert!(s.cold_alarm);
        assert!(!s.timed_running && !s.timed_repeat && !s.freeze_on);
        assert_eq!(s.countdown_raw, 0);
    }

    // Speed byte order is high=[11], low=[10].
    let mut swapped = f;
    swapped[10] = 60;
    swapped[11] = 50;
    let s = parse_status_for(CoolerModel::B6, &swapped).unwrap();
    assert_eq!(s.fan_rpm, 50 * 100 + 60);
    // Wind split bytes: [6]*100 + [18] and [12]*100 + [19].
    swapped[6] = 46;
    swapped[18] = 20;
    swapped[12] = 50;
    swapped[19] = 30;
    let s = parse_status_for(CoolerModel::B6, &swapped).unwrap();
    assert_eq!(s.wind_setpoint, 4620);
    assert_eq!(s.wind_level_overclock, Some(5030));

    // Mode values 0/1/2 → Smart/Fixed/Overclock with mode_custom Some(false).
    for (raw, expected) in [
        (0u8, RunMode::Smart),
        (1, RunMode::Fixed),
        (2, RunMode::Overclock),
    ] {
        let mut m = f;
        m[4] = raw;
        let s = parse_status_for(CoolerModel::B6, &m).unwrap();
        assert_eq!(s.run_mode, expected);
        assert_eq!(s.mode_custom, Some(false));
    }
    let mut bad_mode = f;
    bad_mode[4] = 4;
    assert!(parse_status_for(CoolerModel::B6, &bad_mode).is_err());

    // Alarm nibbles.
    for (flags, hot, cold, prot) in [
        (0x01u8, false, false, true),
        (0x11, true, false, true),
        (0x21, false, true, true),
        (0x10, true, false, false),
        (0x20, false, true, false),
        (0x00, false, false, false),
    ] {
        let mut a = f;
        a[17] = flags;
        let s = parse_status_for(CoolerModel::B6, &a).unwrap();
        assert_eq!((s.hot_alarm, s.cold_alarm, s.cold_protection_on), (hot, cold, prot), "flags 0x{flags:02X}");
        assert_eq!(s.flags, flags);
    }
    assert!(matches!(
        parse_status_for(CoolerModel::B6, &f[..19]),
        Err(CodecError::Truncated { needed: 20, got: 19 })
    ));
}

#[test]
fn status_branch_group_d_b7_ignores_timed_and_freeze_bits() {
    let mut f = [0u8; 20];
    f[0] = 0x13;
    f[1] = 3; // ipType
    f[2] = 0x22; // mode 2 (Overclock), level 2 (30W)
    f[3] = 149;
    f[4] = 48;
    f[5] = 0; // wind 4800
    f[6] = 10; // target
    f[7] = 0xFB;
    f[8] = 1; // -5.1
    f[9] = 41;
    f[10] = 150;
    f[11] = 170;
    f[12] = 45;
    f[13] = 50; // speed 4550
    f[14] = 0xFF;
    f[15] = 0x05;
    f[16] = 1;
    f[17] = 0xF1; // bit0 + bit4 + bit5 + bit6 + bit7
    f[18] = 0x12;
    f[19] = 0x34;

    for model in [CoolerModel::B7, CoolerModel::B7X] {
        // 18-byte minimal frame and 20-byte full buffer give identical ignored fields.
        for len in [18usize, 20] {
            let s = parse_status_for(model, &f[..len]).unwrap();
            assert_eq!(s.ip_type, 3);
            assert_eq!(s.run_mode, RunMode::Overclock);
            assert_eq!(s.power_tier, PowerTier::W30);
            assert_eq!(s.overclock_usable_bool, Some(true));
            assert_eq!(s.cold_setpoint, 149);
            assert_eq!(s.wind_setpoint, 4800);
            assert_eq!(s.target_temp, 10);
            assert_eq!(s.cold_temp_tenths, -51);
            assert_eq!(s.hot_temp_c, 41);
            assert_eq!(s.cold_output, 150);
            assert_eq!(s.wind_duty, 170);
            assert_eq!(s.fan_rpm, 4550);
            assert!(s.light_on);
            assert_eq!(s.led_effect, 0x05);
            assert_eq!(s.quick_switch, 1);
            assert_eq!(s.flags, 0xF1);
            assert!(s.cold_protection_on);
            assert!(s.hot_alarm); // bit4
            assert!(s.cold_alarm); // bit5
            // Bits 1/2/3/6/7 and [18][19] are NOT parsed for B7/B7X.
            assert!(!s.running_in_max_level);
            assert!(!s.timed_repeat);
            assert!(!s.timed_running);
            assert!(!s.countdown_in_seconds);
            assert!(!s.freeze_on);
            assert_eq!(s.countdown_raw, 0);
            assert_eq!(s.mode_custom, None);
            assert_eq!(s.cold_level_overclock, None);
            assert_eq!(s.wind_level_overclock, None);
        }
    }
    // 17 bytes is too short for B7.
    assert!(matches!(
        parse_status_for(CoolerModel::B7, &f[..17]),
        Err(CodecError::Truncated { needed: 18, got: 17 })
    ));
    // Level 0 maps to W10 and overclock_usable_bool Some(false).
    let mut w10 = f;
    w10[2] = 0x10;
    let s = parse_status_for(CoolerModel::B7X, &w10[..18]).unwrap();
    assert_eq!(s.power_tier, PowerTier::W10);
    assert_eq!(s.overclock_usable_bool, Some(false));
    assert_eq!(s.run_mode, RunMode::Fixed);
    // Level 1 maps to W20.
    w10[2] = 0x21;
    let s = parse_status_for(CoolerModel::B7, &w10[..18]).unwrap();
    assert_eq!(s.power_tier, PowerTier::W20);
    assert_eq!(s.overclock_usable_bool, Some(true));
    assert_eq!(s.run_mode, RunMode::Overclock);
    // Mode 3 expert.
    w10[2] = 0x32;
    assert_eq!(parse_status_for(CoolerModel::B7, &w10[..18]).unwrap().run_mode, RunMode::Expert);
}

#[test]
fn status_branch_group_e_b8x_b9x_full_layout() {
    for model in [CoolerModel::B8X, CoolerModel::B9X] {
        let s = parse_status_for(model, &B9X_STATUS).unwrap();
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.power_tier, PowerTier::W30);
        assert_eq!(s.overclock_usable_bool, Some(true));
        assert_eq!(s.cold_setpoint, 145);
        assert_eq!(s.wind_setpoint, 4000);
        assert_eq!(s.target_temp, 6);
        assert_eq!(s.cold_temp_tenths, 84);
        assert_eq!(s.hot_temp_c, 42);
        assert_eq!(s.cold_output, 45);
        assert_eq!(s.wind_duty, 201);
        assert_eq!(s.fan_rpm, 3750);
        assert!(s.light_on);
        assert_eq!(s.led_effect, 0x0C);
        assert_eq!(s.quick_switch, 1);
        assert_eq!(s.flags, 0x03);
        assert!(s.cold_protection_on);
        assert!(s.running_in_max_level);
        assert_eq!(s.countdown_raw, 0);
        assert_eq!(s.mode_custom, None);
        assert_eq!(s.cold_level_overclock, None);
        assert_eq!(s.wind_level_overclock, None);
    }
    assert_eq!(
        parse_status_for(CoolerModel::B9X, &B9X_STATUS).unwrap(),
        parse_status(&B9X_STATUS).unwrap()
    );
    // Timed/freeze bits ARE parsed on group E.
    let mut f = B9X_STATUS;
    f[17] = 0xCC; // timed repeat+running, freeze, countdown seconds? 0xCC = 1100 1100 -> bits 2,3,6,7
    f[18] = 0x00;
    f[19] = 0x78;
    let s = parse_status_for(CoolerModel::B8X, &f).unwrap();
    assert!(s.timed_repeat && s.timed_running && s.countdown_in_seconds && s.freeze_on);
    assert_eq!(s.countdown_raw, 120);
    // W10 tier extension.
    let mut w10 = B9X_STATUS;
    w10[2] = 0x00;
    assert_eq!(
        parse_status_for(CoolerModel::B9X, &w10).unwrap().overclock_usable_bool,
        Some(false)
    );
    assert!(matches!(
        parse_status_for(CoolerModel::B8X, &B9X_STATUS[..19]),
        Err(CodecError::Truncated { needed: 20, got: 19 })
    ));
}

// ---------------------------------------------------------------------------
// 4. Preset and command encoding byte-for-byte against the documentation
// ---------------------------------------------------------------------------

#[test]
fn b3_b5_b6_frames_match_documentation() {
    // B3 fan/cold.
    assert_same(&encode_b3_fan(120).unwrap(), "11 78");
    assert_same(&encode_b3_fan(255).unwrap(), "11 ff");
    assert!(encode_b3_fan(119).is_err());
    assert_same(&encode_b3_cold(200).unwrap(), "12 c8");
    assert!(encode_b3_cold(119).is_err());
    assert_same(&model_action(CoolerModel::B3, ModelAction::B3Fan(150)), "11 96");
    assert_same(&model_action(CoolerModel::B3, ModelAction::B3Cold(120)), "12 78");

    // B5 Smart presets (caps specs → frames).
    let b5 = CoolerModel::B5;
    assert_same(&model_action(b5, ModelAction::SmartPreset(smart(b5, 0))), "21 12 73 4d 86 4d");
    assert_same(&model_action(b5, ModelAction::SmartPreset(smart(b5, 1))), "21 10 73 5f 99 5f");
    assert_same(&model_action(b5, ModelAction::SmartPreset(smart(b5, 2))), "21 10 73 73 ad 86");
    for model in [CoolerModel::B5Pro, CoolerModel::B5X] {
        assert_same(&model_action(model, ModelAction::SmartPreset(smart(model, 2))), "21 10 73 73 ad 86");
    }
    assert_same(&encode_b5_manual(115, 77).unwrap(), "22 73 4d");
    assert_same(&encode_b5_manual(115, 115).unwrap(), "22 73 73");
    assert_same(&encode_b5_overclock(173, 134).unwrap(), "23 ad 86");
    assert!(encode_b5_manual(115, 56).is_err());
    assert!(encode_b5_manual(115, 116).is_err());
    assert!(encode_b5_manual(114, 77).is_err());
    assert!(encode_b5_overclock(134, 173).is_err());
    assert_same(
        &model_action(b5, ModelAction::Manual { cold: 115, wind: 95 }),
        "22 73 5f",
    );
    assert_same(
        &model_action(b5, ModelAction::FixedOverclock { cold: 173, wind: 134 }),
        "23 ad 86",
    );

    // B6 Smart presets (special byte order).
    let b6 = CoolerModel::B6;
    assert_same(&model_action(b6, ModelAction::SmartPreset(smart(b6, 0))), "21 0c 7d 2d b2 32 00 00 00");
    assert_same(&model_action(b6, ModelAction::SmartPreset(smart(b6, 1))), "21 08 7d 2d b2 37 00 00 00");
    assert_same(&model_action(CoolerModel::B6X, ModelAction::SmartPreset(smart(CoolerModel::B6X, 1))), "21 08 7d 2d b2 37 00 00 00");
    assert_same(&encode_b6_smart(&smart(b6, 0)).unwrap(), "21 0c 7d 2d b2 32 00 00 00");
    assert_same(&encode_b6_smart_custom(&smart(b6, 0), true).unwrap(), "21 0c 7d 2d b2 32 00 00 01");
    assert_same(&encode_b6_manual(125, 4500).unwrap(), "22 7d 2d 00");
    assert_same(&encode_b6_manual(125, 5500).unwrap(), "22 7d 37 00");
    assert_same(&encode_b6_overclock(178, 4500).unwrap(), "23 b2 2d 00");
    assert_same(&encode_b6_overclock(200, 5500).unwrap(), "23 c8 37 00");
    assert!(encode_b6_manual(125, 4400).is_err());
    assert!(encode_b6_manual(125, 5600).is_err());
    assert!(encode_b6_overclock(125, 4500).is_err());
    assert!(encode_b6_overclock(178, 4400).is_err());
    assert_same(
        &model_action(b6, ModelAction::Manual { cold: 125, wind: 4500 }),
        "22 7d 2d 00",
    );
    assert_same(
        &model_action(b6, ModelAction::FixedOverclock { cold: 200, wind: 5500 }),
        "23 c8 37 00",
    );
}

#[test]
fn b7_b8x_b9x_frames_match_documentation() {
    // B7 Smart.
    let b7 = CoolerModel::B7;
    assert_same(&model_action(b7, ModelAction::SmartPreset(smart(b7, 0))), "20 00 9b 2d 00 0a 68 2d 00");
    assert_same(&model_action(b7, ModelAction::SmartPreset(smart(b7, 1))), "20 00 9b 37 00 06 68 37 00");
    assert_same(&model_action(CoolerModel::B7X, ModelAction::SmartPreset(smart(CoolerModel::B7X, 0))), "20 00 9b 2d 00 0a 68 2d 00");

    // B7 Fixed cold presets.
    assert_same(&encode_b7_fixed_cold(104).unwrap(), "20 01 68 00 00 00 68 00 00");
    assert_same(&encode_b7_fixed_cold(149).unwrap(), "20 01 95 00 00 00 95 00 00");
    assert_same(&encode_b7_fixed_cold(155).unwrap(), "20 01 9b 00 00 00 9b 00 00");
    assert_same(&encode_b7_fixed_cold(199).unwrap(), "20 01 c7 00 00 00 c7 00 00");
    // B7 Fixed wind.
    assert_same(&encode_b7_fixed_wind(4500).unwrap(), "20 01 00 2d 00 00 00 2d 00");
    assert_same(&encode_b7_fixed_wind(5500).unwrap(), "20 01 00 37 00 00 00 37 00");
    assert_same(&encode_b7_fixed(Some(149), Some(4800)).unwrap(), "20 01 95 30 00 00 95 30 00");
    assert!(encode_b7_fixed(None, None).is_err());
    assert!(encode_b7_fixed_cold(105).is_err());
    assert!(encode_b7_fixed_wind(4400).is_err());
    // B7 Expert.
    assert_same(&encode_b7_expert_target(6).unwrap(), "20 03 00 00 00 06 00 00 00");
    assert_same(&encode_b7_expert_target(16).unwrap(), "20 03 00 00 00 10 00 00 00");
    assert_same(&encode_b7_expert_wind(4500).unwrap(), "20 03 00 2d 00 00 00 2d 00");
    assert_same(&encode_b7_expert_wind(5500).unwrap(), "20 03 00 37 00 00 00 37 00");
    assert_same(&model_action(b7, ModelAction::Expert { target_temp: 8, wind_max: 4800 }), "20 03 00 30 00 08 00 30 00");
    assert!(encode_b7_expert_target(5).is_err());
    assert!(encode_b7_expert_target(17).is_err());
    assert!(encode_b7_expert_wind(4499).is_err());
    assert!(encode_b7_expert_wind(5501).is_err());
    assert_same(&model_action(b7, ModelAction::B7Fixed { cold: Some(155), wind: None }), "20 01 9b 00 00 00 9b 00 00");

    // B8X Smart presets.
    let b8 = CoolerModel::B8X;
    assert_same(&model_action(b8, ModelAction::SmartPreset(smart(b8, 0))), "20 00 91 28 00 06 5c 28 00");
    assert_same(&model_action(b8, ModelAction::SmartPreset(smart(b8, 1))), "20 00 9b 2d 00 02 5c 28 00");
    assert_same(&model_action(b8, ModelAction::SmartPreset(smart(b8, 2))), "20 00 af 39 00 00 5c 28 00");
    // B8X Fixed presets.
    assert_same(&model_action(b8, ModelAction::FixedPreset(FixedPreset::EnergySaving)), "20 01 91 28 00 00 5c 28 00");
    assert_same(&model_action(b8, ModelAction::FixedPreset(FixedPreset::Strong)), "20 01 9b 2d 00 00 5c 28 00");
    assert_same(&model_action(b8, ModelAction::FixedPreset(FixedPreset::Max)), "20 01 af 39 00 00 5c 28 00");
    // B8X Expert.
    assert_same(&encode_b8_expert(5, 4500).unwrap(), "20 03 af 2d 00 05 00 00 00");
    assert_same(&encode_b8_expert(20, 5500).unwrap(), "20 03 af 37 00 14 00 00 00");
    assert_same(&model_action(b8, ModelAction::Expert { target_temp: 1, wind_max: 4000 }), "20 03 af 28 00 01 00 00 00");
    assert!(encode_b8_expert(0, 4500).is_err());
    assert!(encode_b8_expert(21, 4500).is_err());
    assert!(encode_b8_expert(5, 3999).is_err());
    assert!(encode_b8_expert(5, 5501).is_err());

    // B9X existing + action entry point.
    let b9 = CoolerModel::B9X;
    assert_same(&model_action(b9, ModelAction::SmartPreset(smart(b9, 0))), "20 00 91 28 00 06 91 28 00");
    assert_same(&model_action(b9, ModelAction::SmartPreset(smart(b9, 1))), "20 00 af 37 00 00 af 37 00");
    assert_same(&model_action(b9, ModelAction::FixedPreset(FixedPreset::Strong)), "20 01 9b 2d 00 00 9b 2d 00");
    assert_same(&model_action(b9, ModelAction::Expert { target_temp: 5, wind_max: 4500 }), "20 03 b8 2d 00 05 00 00 00");
    let curve = CustomCurve::new([5, 5, 5, 6, 7, 8, 8, 8, 8]).unwrap();
    assert_same(&model_action(b9, ModelAction::CustomCurve(curve)), "20 04 05 05 05 06 07 08 08 08 08");

    // Model switches.
    assert_same(&model_action(b9, ModelAction::ModeSwitch(RunMode::Custom)), "20 04 00 00 00 00 00 00 00 00 00");
    assert_same(&model_action(b8, ModelAction::ModeSwitch(RunMode::Smart)), "20 00 00 00 00 06 00 00 00");
    assert_same(&model_action(b8, ModelAction::ModeSwitch(RunMode::Fixed)), "20 01 00 00 00 00 00 00 00");
    assert_same(&model_action(b7, ModelAction::ModeSwitch(RunMode::Smart)), "20 00 00 00 00 0a 00 00 00");
    assert_same(&model_action(b7, ModelAction::ModeSwitch(RunMode::Expert)), "20 03 00 00 00 00 00 00 00");
}

// ---------------------------------------------------------------------------
// 5. Model-specific whitelist
// ---------------------------------------------------------------------------

#[test]
fn every_model_rejects_global_dangerous_frames() {
    let dangerous = [
        "ff 0a",
        "ff",
        "25 01",
        "30 01",
        "32 01 00", // over-heat protection must never be disabled
        "32 01 01",
        "32 00 02", // protection value must be 0/1
        "32 00 00 00",
        "33 91 9b af 28 2d 39",
        "34 00 00 00 00 00 00 00",
        "13",
        "26 01",
        "26 00",
        "26 01 00",
        "00",
        "7f",
        "",
    ];
    for model in CoolerModel::ALL {
        for line in dangerous {
            let results = Frame::parse_for(model, bytes(line));
            assert!(results.is_err(), "{model:?} must reject {line}");
        }
    }
}

#[test]
fn b5_b6_reject_quick_switch_26_60_and_20() {
    for model in [CoolerModel::B5, CoolerModel::B5Pro, CoolerModel::B5X, CoolerModel::B6, CoolerModel::B6X] {
        // Two-byte 0x21 is quick switch on B7+ only; on B5/B6 0x21 is Smart mode.
        for line in ["21 00", "21 01", "21 04", "21 02"] {
            assert!(Frame::parse_for(model, bytes(line)).is_err(), "{model:?} {line}");
        }
        for line in [
            "26 01 00 00",
            "26 00 00 00",
            "60 00 01 00 3e",
            "60 01 00 00 3e",
            "20 01 00 00 00 00 00 00 00",
            "20 00 91 28 00 06 91 28 00",
            "20 04 00 00 00 00 00 00 00 00 00",
            "11 78",
            "12 78",
        ] {
            assert!(Frame::parse_for(model, bytes(line)).is_err(), "{model:?} {line}");
        }
    }
    // B5 family has no LED config.
    for model in [CoolerModel::B5, CoolerModel::B5Pro, CoolerModel::B5X] {
        assert!(Frame::parse_for(model, bytes("51 00")).is_err());
        assert!(Frame::parse_for(model, bytes("50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53")).is_err());
        assert!(Frame::parse_for(model, bytes("21 12 73 4d 86 4d")).is_ok());
        assert!(Frame::parse_for(model, bytes("22 73 4d")).is_ok());
        assert!(Frame::parse_for(model, bytes("23 ad 86")).is_ok());
        assert!(Frame::parse_for(model, bytes("52 01 e6 39")).is_err());
        assert!(Frame::parse_for(model, bytes("61")).is_ok());
        assert!(Frame::parse_for(model, bytes("10 ff")).is_ok());
        assert!(Frame::parse_for(model, bytes("a5 a0 00 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("24 00")).is_ok());
        // B5 has no protection switch.
        assert!(Frame::parse_for(model, bytes("32 00 00")).is_err());
        assert!(Frame::parse_for(model, bytes("32 00 01")).is_err());
    }
    // B6 family: LED config + experimental set/off + cold protection allowed.
    for model in [CoolerModel::B6, CoolerModel::B6X] {
        assert!(Frame::parse_for(model, bytes("51 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53")).is_ok());
        assert!(Frame::parse_for(model, bytes("21 0c 7d 2d b2 32 00 00 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("22 7d 2d 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("23 c8 37 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("52 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("52 01 e6 39")).is_ok());
        assert!(Frame::parse_for(model, bytes("52 00 00 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 00 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 00 01")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 01 00")).is_err());
        assert!(Frame::parse_for(model, bytes("32 00 02")).is_err());
        // Bad mode frame values rejected.
        assert!(Frame::parse_for(model, bytes("21 0c 7d 2d b2 32 00 00 02")).is_err());
        assert!(Frame::parse_for(model, bytes("21 0c 7d 2d b2 32 00")).is_err());
        assert!(Frame::parse_for(model, bytes("22 7d 2d")).is_err());
        assert!(Frame::parse_for(model, bytes("23 7d 2d 00")).is_err());
    }
}

#[test]
fn b3_whitelist_and_legacy_level_commands() {
    let b3 = CoolerModel::B3;
    assert!(Frame::parse_for(b3, bytes("11 78")).is_ok());
    assert!(Frame::parse_for(b3, bytes("11 ff")).is_ok());
    assert!(Frame::parse_for(b3, bytes("12 78")).is_ok());
    assert!(Frame::parse_for(b3, bytes("12 ff")).is_ok());
    assert!(Frame::parse_for(b3, bytes("11 77")).is_err()); // 119 below clamp
    assert!(Frame::parse_for(b3, bytes("11 00")).is_err());
    assert!(Frame::parse_for(b3, bytes("12 77")).is_err());
    assert!(Frame::parse_for(b3, bytes("11 78 00")).is_err());
    for line in [
        "20 00 91 28 00 06 91 28 00",
        "21 12 73 4d 86 4d",
        "22 73 4d",
        "23 ad 86",
        "21 00",
        "22 04",
        "26 01 00 00",
        "60 00 01 00 3e",
        "50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53",
        "51 00",
        "32 00 00",
        "32 00 01",
    ] {
        assert!(Frame::parse_for(b3, bytes(line)).is_err(), "B3 must reject {line}");
    }
    assert!(Frame::parse_for(b3, bytes("10 ff")).is_ok());
    assert!(Frame::parse_for(b3, bytes("10 00")).is_ok());
    assert!(Frame::parse_for(b3, bytes("24 00")).is_ok());
    assert!(Frame::parse_for(b3, bytes("a5 a0 00 00")).is_ok());
    assert!(Frame::parse_for(b3, bytes("61")).is_ok());
    assert!(Frame::parse_for(b3, bytes("52 00")).is_ok());

    // Non-B3 models never accept 0x11 / 0x12.
    for model in CoolerModel::ALL {
        if model == b3 {
            continue;
        }
        assert!(Frame::parse_for(model, bytes("11 78")).is_err(), "{model:?}");
        assert!(Frame::parse_for(model, bytes("12 78")).is_err(), "{model:?}");
    }
}

#[test]
fn b7_b8x_b9x_whitelist_differences() {
    // B7 / B7X: 0x20 9B, quick switch 2B, LED, but no 04/11B, 22 04, 26, 60.
    for model in [CoolerModel::B7, CoolerModel::B7X] {
        assert!(Frame::parse_for(model, bytes("20 00 9b 2d 00 0a 68 2d 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("21 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("21 01")).is_ok());
        assert!(Frame::parse_for(model, bytes("21 04")).is_ok());
        assert!(Frame::parse_for(model, bytes("21 02")).is_err());
        assert!(Frame::parse_for(model, bytes("50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 00 00")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 00 01")).is_ok());
        assert!(Frame::parse_for(model, bytes("32 01 00")).is_err());
        if model == CoolerModel::B7 {
            assert!(Frame::parse_for(model, bytes("51 0b")).is_ok());
        } else {
            // B7X effect list is 3/5/6/4 + dynamic 12, without Always-on 0x0B.
            assert!(Frame::parse_for(model, bytes("51 0b")).is_err());
        }
        for line in [
            "20 04 00 00 00 00 00 00 00 00 00",
            "20 04 01 02 03 04 05 06 07 08 08",
            "20 04 00 00 00 00 00 00 00",
            "22 04",
            "26 01 00 00",
            "26 00 00 00",
            "60 00 01 00 3e",
            "23 ad 86",
            "11 78",
            "12 78",
            "52 01 e6 39",
            "52 00 00 00",
        ] {
            assert!(Frame::parse_for(model, bytes(line)).is_err(), "{model:?} must reject {line}");
        }
        assert!(Frame::parse_for(model, bytes("52 00")).is_ok());
    }

    // B8X: adds 26 + 60, still no custom curve / 22 04.
    let b8 = CoolerModel::B8X;
    assert!(Frame::parse_for(b8, bytes("20 00 91 28 00 06 5c 28 00")).is_ok());
    assert!(Frame::parse_for(b8, bytes("21 04")).is_ok());
    assert!(Frame::parse_for(b8, bytes("26 01 00 00")).is_ok());
    assert!(Frame::parse_for(b8, bytes("26 00 00 00")).is_ok());
    assert!(Frame::parse_for(b8, bytes("60 00 01 00 3e")).is_ok());
    assert!(Frame::parse_for(b8, bytes("32 00 00")).is_ok());
    assert!(Frame::parse_for(b8, bytes("32 00 01")).is_ok());
    assert!(Frame::parse_for(b8, bytes("51 0b")).is_ok());
    assert!(Frame::parse_for(b8, bytes("50 0b 00 01 01 ff ff ff 00 00 00 00 00 00 00 00 00 64 00 be")).is_ok());
    for line in [
        "20 04 00 00 00 00 00 00 00 00 00",
        "20 04 00 00 00 00 00 00 00",
        "22 04",
        "23 ad 86",
        "11 78",
        "12 78",
        "26 01",
        "60 00 01 00",
    ] {
        assert!(Frame::parse_for(b8, bytes(line)).is_err(), "B8X must reject {line}");
    }

    // B9X: full whitelist + custom curve/mode 4 + cold protection; no 23 / 11 / 12.
    let b9 = CoolerModel::B9X;
    assert!(Frame::parse_for(b9, bytes("20 04 00 00 00 00 00 00 00 00 00")).is_ok());
    assert!(Frame::parse_for(b9, bytes("22 04")).is_ok());
    assert!(Frame::parse_for(b9, bytes("21 04")).is_ok());
    assert!(Frame::parse_for(b9, bytes("26 01 00 00")).is_ok());
    assert!(Frame::parse_for(b9, bytes("60 00 01 00 3e")).is_ok());
    assert!(Frame::parse_for(b9, bytes("32 00 00")).is_ok());
    assert!(Frame::parse_for(b9, bytes("32 00 01")).is_ok());
    for line in ["23 ad 86", "11 78", "12 78", "32 01 00", "20 04"] {
        assert!(Frame::parse_for(b9, bytes(line)).is_err(), "B9X must reject {line}");
    }
}

#[test]
fn per_model_led_effect_availability_validation() {
    let select = |effect: LedEffect| encode_led_select(effect);
    let make_config = |effect: LedEffect| {
        let mut cfg = LedConfig::default_for(effect);
        cfg.brightness = 100;
        cfg.validate().unwrap();
        encode_led_write_sequence(&cfg).unwrap()
    };
    let allowed = |model: CoolerModel, effect: LedEffect| {
        Frame::parse_for(model, select(effect).as_slice()).is_ok()
    };
    let config_frame = |model: CoolerModel, effect: LedEffect| -> Result<(), CodecError> {
        if effect.color_range().is_none() {
            // Select-only effects (SmartControl/Cyberpunk) have no full config frame.
            return Ok(());
        }
        let frames = make_config(effect);
        for f in frames {
            Frame::parse_for(model, f.as_slice())?;
        }
        Ok(())
    };

    // B6 / B7 base effects.
    for model in [CoolerModel::B6, CoolerModel::B7] {
        for e in [
            LedEffect::SmartControl,
            LedEffect::Flow,
            LedEffect::Breathing,
            LedEffect::AlwaysOn,
        ] {
            assert!(allowed(model, e), "{model:?} should allow {e}");
        }
        for e in [
            LedEffect::Gradient,
            LedEffect::Cutover,
            LedEffect::MultiColorRotation,
            LedEffect::Pulsating,
            LedEffect::Rhythm,
            LedEffect::Cyberpunk,
            LedEffect::Collision,
        ] {
            assert!(!allowed(model, e), "{model:?} should reject {e}");
            if e.color_range().is_some() {
                assert!(config_frame(model, e).is_err(), "{model:?} config {e}");
            }
        }
    }
    // B6X / B7X.
    for model in [CoolerModel::B6X, CoolerModel::B7X] {
        for e in [
            LedEffect::SmartControl,
            LedEffect::Flow,
            LedEffect::Gradient,
            LedEffect::Breathing,
            LedEffect::Cutover,
        ] {
            assert!(allowed(model, e), "{model:?} should allow {e}");
        }
        for e in [
            LedEffect::AlwaysOn,
            LedEffect::MultiColorRotation,
            LedEffect::Pulsating,
            LedEffect::Rhythm,
            LedEffect::Cyberpunk,
            LedEffect::Collision,
        ] {
            assert!(!allowed(model, e), "{model:?} should reject {e}");
        }
    }
    // B8X.
    for e in [
        LedEffect::SmartControl,
        LedEffect::Flow,
        LedEffect::Gradient,
        LedEffect::Breathing,
        LedEffect::Cutover,
        LedEffect::AlwaysOn,
        LedEffect::MultiColorRotation,
        LedEffect::Pulsating,
    ] {
        assert!(allowed(CoolerModel::B8X, e), "B8X should allow {e}");
    }
    for e in [LedEffect::Rhythm, LedEffect::Cyberpunk, LedEffect::Collision] {
        assert!(!allowed(CoolerModel::B8X, e), "B8X should reject {e}");
    }
    // B9X all 11.
    for e in LedEffect::ALL {
        assert!(allowed(CoolerModel::B9X, e), "B9X should allow {e}");
    }
}

// ---------------------------------------------------------------------------
// 6. Unified action interception
// ---------------------------------------------------------------------------

#[test]
fn encode_model_action_intercepts_illegal_commands() {
    use CoolerModel::*;
    // Quick switch: never on B3/B5/B6, always on B7+.
    for model in [B3, B5, B5Pro, B5X, B6, B6X] {
        for mode in [RunMode::Smart, RunMode::Fixed, RunMode::Custom] {
            assert!(
                encode_model_action(model, ModelAction::QuickSwitch(mode)).is_err(),
                "{model:?} QuickSwitch({mode:?})"
            );
        }
    }
    for model in [B7, B7X, B8X, B9X] {
        assert_same(&model_action(model, ModelAction::QuickSwitch(RunMode::Fixed)), "21 01");
        assert!(encode_model_action(model, ModelAction::QuickSwitch(RunMode::Expert)).is_err());
        assert!(encode_model_action(model, ModelAction::QuickSwitch(RunMode::Overclock)).is_err());
    }

    // Freeze only B8X/B9X.
    for model in [B3, B5, B5Pro, B5X, B6, B6X, B7, B7X] {
        assert!(encode_model_action(model, ModelAction::Freeze(true)).is_err(), "{model:?}");
        assert!(encode_model_action(model, ModelAction::Freeze(false)).is_err(), "{model:?}");
    }
    for model in [B8X, B9X] {
        assert_same(&model_action(model, ModelAction::Freeze(true)), "26 01 00 00");
        assert_same(&model_action(model, ModelAction::Freeze(false)), "26 00 00 00");
    }

    // Timed shutdown only B8X/B9X.
    for model in [B3, B5, B5Pro, B5X, B6, B6X, B7, B7X] {
        assert!(
            encode_model_action(
                model,
                ModelAction::TimedShutdown {
                    repeat: false,
                    enabled: true,
                    minutes: 62,
                }
            )
            .is_err(),
            "{model:?}"
        );
    }
    for model in [B8X, B9X] {
        assert_same(
            &model_action(
                model,
                ModelAction::TimedShutdown {
                    repeat: true,
                    enabled: true,
                    minutes: 62,
                },
            ),
            "60 01 01 00 3e",
        );
    }

    // B3-only commands.
    for model in [B5, B5Pro, B5X, B6, B6X, B7, B7X, B8X, B9X] {
        assert!(encode_model_action(model, ModelAction::B3Fan(150)).is_err(), "{model:?}");
        assert!(encode_model_action(model, ModelAction::B3Cold(150)).is_err(), "{model:?}");
    }
    assert!(encode_model_action(B3, ModelAction::B3Fan(119)).is_err());
    assert_same(&model_action(B3, ModelAction::B3Fan(120)), "11 78");

    // SmartPreset validation and per-model preset isolation.
    assert!(encode_model_action(B3, ModelAction::SmartPreset(smart(B9X, 0))).is_err());
    assert!(encode_model_action(B5, ModelAction::SmartPreset(smart(B6, 0))).is_err());
    assert!(encode_model_action(B6, ModelAction::SmartPreset(smart(B5, 0))).is_err());
    assert!(encode_model_action(B7, ModelAction::SmartPreset(smart(B8X, 0))).is_err());
    assert!(encode_model_action(B8X, ModelAction::SmartPreset(smart(B9X, 0))).is_err());
    assert!(encode_model_action(B9X, ModelAction::SmartPreset(smart(B8X, 0))).is_err());
    let mut bogus = smart(B9X, 0);
    bogus.cold = 150;
    assert!(encode_model_action(B9X, ModelAction::SmartPreset(bogus)).is_err());

    // FixedPreset only B8X/B9X.
    for model in [B3, B5, B5Pro, B5X, B6, B6X, B7, B7X] {
        assert!(
            encode_model_action(model, ModelAction::FixedPreset(FixedPreset::Strong)).is_err(),
            "{model:?}"
        );
    }
    for model in [B8X, B9X] {
        assert!(encode_model_action(model, ModelAction::FixedPreset(FixedPreset::Strong)).is_ok());
    }

    // Manual / FixedOverclock only B5/B6 families.
    for model in [B3, B7, B7X, B8X, B9X] {
        assert!(encode_model_action(model, ModelAction::Manual { cold: 115, wind: 77 }).is_err(), "{model:?}");
        assert!(encode_model_action(model, ModelAction::FixedOverclock { cold: 173, wind: 134 }).is_err(), "{model:?}");
    }
    assert!(encode_model_action(B5, ModelAction::Manual { cold: 115, wind: 77 }).is_ok());
    assert!(encode_model_action(B5, ModelAction::Manual { cold: 115, wind: 300 }).is_err());
    assert!(encode_model_action(B6, ModelAction::Manual { cold: 125, wind: 4500 }).is_ok());
    assert!(encode_model_action(B6, ModelAction::Manual { cold: 125, wind: 4400 }).is_err());
    assert!(encode_model_action(B5, ModelAction::FixedOverclock { cold: 173, wind: 134 }).is_ok());
    assert!(encode_model_action(B6, ModelAction::FixedOverclock { cold: 200, wind: 5500 }).is_ok());

    // B7Fixed only B7/B7X.
    for model in [B3, B5, B6, B8X, B9X] {
        assert!(
            encode_model_action(model, ModelAction::B7Fixed { cold: Some(149), wind: None }).is_err(),
            "{model:?}"
        );
    }
    assert!(encode_model_action(B7X, ModelAction::B7Fixed { cold: Some(149), wind: None }).is_ok());

    // Expert only B7/B8X/B9X.
    for model in [B3, B5, B5Pro, B5X, B6, B6X] {
        assert!(
            encode_model_action(model, ModelAction::Expert { target_temp: 8, wind_max: 4500 }).is_err(),
            "{model:?}"
        );
    }
    assert!(encode_model_action(B7, ModelAction::Expert { target_temp: 5, wind_max: 4500 }).is_err());
    assert!(encode_model_action(B7, ModelAction::Expert { target_temp: 8, wind_max: 4500 }).is_ok());
    assert!(encode_model_action(B8X, ModelAction::Expert { target_temp: 0, wind_max: 4500 }).is_err());
    assert!(encode_model_action(B9X, ModelAction::Expert { target_temp: 0, wind_max: 4000 }).is_ok());

    // CustomCurve only B9X.
    let curve = CustomCurve::new([1, 1, 1, 1, 1, 1, 1, 1, 1]).unwrap();
    for model in [B3, B5, B5Pro, B5X, B6, B6X, B7, B7X, B8X] {
        assert!(encode_model_action(model, ModelAction::CustomCurve(curve)).is_err(), "{model:?}");
    }
    assert!(encode_model_action(B9X, ModelAction::CustomCurve(curve)).is_ok());

    // ModeSwitch: only D/E models.
    for model in [B3, B5, B5Pro, B5X, B6, B6X] {
        assert!(encode_model_action(model, ModelAction::ModeSwitch(RunMode::Smart)).is_err(), "{model:?}");
    }
    assert!(encode_model_action(B7, ModelAction::ModeSwitch(RunMode::Custom)).is_err());
    assert!(encode_model_action(B8X, ModelAction::ModeSwitch(RunMode::Custom)).is_err());
    assert!(encode_model_action(B9X, ModelAction::ModeSwitch(RunMode::Custom)).is_ok());

    // Query actions.
    for model in [B3, B5, B5Pro, B5X] {
        assert!(encode_model_action(model, ModelAction::QueryLed(None)).is_err(), "{model:?}");
        assert!(encode_model_action(model, ModelAction::LedSelect(LedEffect::Flow)).is_err(), "{model:?}");
    }
    assert!(encode_model_action(B6, ModelAction::QueryLed(None)).is_ok());
    assert!(encode_model_action(B6, ModelAction::QueryLed(Some(LedEffect::Cutover))).is_err());
    assert!(encode_model_action(B6, ModelAction::LedSelect(LedEffect::Flow)).is_ok());
    assert!(encode_model_action(B6, ModelAction::LedSelect(LedEffect::Cutover)).is_err());
    assert!(encode_model_action(B7, ModelAction::LedSelect(LedEffect::AlwaysOn)).is_ok());
    assert!(encode_model_action(B7, ModelAction::LedSelect(LedEffect::Gradient)).is_err());
    assert!(encode_model_action(B8X, ModelAction::LedSelect(LedEffect::AlwaysOn)).is_ok());
    assert!(encode_model_action(B9X, ModelAction::LedSelect(LedEffect::Rhythm)).is_ok());
    assert!(encode_model_action(B6X, ModelAction::LedSelect(LedEffect::Rhythm)).is_err());
    for model in [B3, B5, B5Pro, B5X, B6, B6X, B7, B7X, B8X] {
        assert!(encode_model_action(model, ModelAction::QueryCurve).is_err(), "{model:?}");
    }
    assert_same(&model_action(B9X, ModelAction::QueryCurve), "22 04");
    // Universal base actions work for every model.
    for model in CoolerModel::ALL {
        assert_same(&model_action(model, ModelAction::Light(true)), "10 ff");
        assert_same(&model_action(model, ModelAction::Light(false)), "10 00");
        assert_same(&model_action(model, ModelAction::Handshake), "a5 a0 00 00");
        assert_same(&model_action(model, ModelAction::QueryMac), "24 00");
        assert_same(&model_action(model, ModelAction::QueryTempHistory), "40 00");
        assert_same(&model_action(model, ModelAction::QueryExperimental), "52 00");
        assert_same(&model_action(model, ModelAction::QueryShutdown), "61");
    }
}

// ---------------------------------------------------------------------------
// 7. Session: init sequence, model-aware decoding/sync, capabilities
// ---------------------------------------------------------------------------

#[test]
fn init_sequences_are_model_specific() {
    use CoolerModel::*;
    let expect = |model: CoolerModel| -> Vec<&'static str> {
        match model {
            B3 | B5 | B5Pro | B5X => vec!["a5 a0 00 00", "24 00"],
            B6 | B6X | B7 | B7X => vec!["a5 a0 00 00", "51 00", "24 00"],
            B8X => vec!["a5 a0 00 00", "51 00", "24 00", "61"],
            B9X => vec!["a5 a0 00 00", "51 00", "22 04", "24 00", "61"],
        }
    };
    for model in CoolerModel::ALL {
        let expected = expect(model);
        let got: Vec<String> = encode_init_sequence_for(model)
            .iter()
            .map(|f| hex(f.as_slice()))
            .collect();
        assert_eq!(got, expected, "{model:?}");
    }
    assert_eq!(
        encode_init_sequence_for(B9X)
            .iter()
            .map(|f| hex(f.as_slice()))
            .collect::<Vec<_>>(),
        encode_init_sequence().iter().map(|f| hex(f.as_slice())).collect::<Vec<_>>()
    );

    for model in CoolerModel::ALL {
        let mut s = B9xSession::new_for(model);
        assert_eq!(s.model(), model);
        s.on_connected(0);
        let expected = expect(model);
        let mut t = 0u64;
        for exp in &expected {
            let frame = s.next_write(t).unwrap_or_else(|| panic!("{model:?} missing {exp}"));
            assert_eq!(hex(frame.as_slice()), *exp, "{model:?}");
            s.on_write_complete(t);
            t += MIN_WRITE_INTERVAL_MS;
        }
        assert!(s.is_idle(), "{model:?}");
    }
    assert_eq!(B9xSession::new().model(), B9X);
}

#[test]
fn session_model_aware_status_and_sync() {
    // B5: 16-byte status; mode changes do not trigger 51 00 / 22 04.
    let mut s = B9xSession::new_for(CoolerModel::B5);
    let mut b5 = [0u8; 16];
    b5[0] = 0x13;
    b5[1] = 0;
    b5[2] = 8;
    b5[3] = 4;
    b5[4] = 0;
    b5[5] = 0xFF;
    b5[6] = 77;
    b5[7] = 115;
    b5[8] = 0xFF;
    b5[9] = 18;
    b5[10] = 0xA6;
    b5[11] = 0x0E;
    b5[12] = 77;
    b5[13] = 134;
    s.handle_notification(&b5, 0).unwrap();
    let st = s.state.status.unwrap();
    assert_eq!(st.run_mode, RunMode::Smart);
    assert_eq!(st.fan_rpm, 3750);
    assert_eq!(st.overclock_usable_bool, Some(true));
    b5[4] = 1;
    s.handle_notification(&b5, 1000).unwrap();
    assert_eq!(s.state.status.unwrap().run_mode, RunMode::Fixed);
    assert!(s.is_idle(), "B5 has no 0x51/0x22 sync queries");

    // B7: 18-byte status; mode change queues 51 00 only (no 22 04).
    let mut s = B9xSession::new_for(CoolerModel::B7);
    let mut b7 = [0u8; 18];
    b7[0] = 0x13;
    b7[2] = 0x02; // Smart, 30W
    b7[3] = 104;
    b7[4] = 45;
    b7[6] = 10;
    b7[14] = 0xFF;
    b7[15] = 0x0C;
    b7[17] = 0x01;
    s.handle_notification(&b7, 0).unwrap();
    assert_eq!(s.state.status.unwrap().run_mode, RunMode::Smart);
    assert!(s.is_idle());
    b7[2] = 0x12; // Fixed
    b7[3] = 149;
    s.handle_notification(&b7, 1000).unwrap();
    assert_eq!(s.state.status.unwrap().run_mode, RunMode::Fixed);
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(2000).unwrap().as_slice()), "51 00");

    // B8X: full 20-byte status; mode change queues 51 00, never 22 04.
    let mut s = B9xSession::new_for(CoolerModel::B8X);
    let mut b8 = B9X_STATUS;
    s.handle_notification(&b8, 0).unwrap();
    assert!(s.is_idle());
    b8[2] = 0x12; // Fixed, 30W
    b8[15] = 0x04;
    s.handle_notification(&b8, 1000).unwrap();
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(2000).unwrap().as_slice()), "51 00");
    s.on_write_complete(2000);
    // A custom-mode status byte on B8X still triggers 51 00 (mode change) but
    // never 22 04, because B8X has no custom curve.
    b8[2] = 0x42;
    s.handle_notification(&b8, 3000).unwrap();
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(4000).unwrap().as_slice()), "51 00");

    // B6: 20-byte status with mode fold and alarms.
    let mut s = B9xSession::new_for(CoolerModel::B6);
    let mut b6 = [0u8; 20];
    b6[0] = 0x13;
    b6[2] = 0xFB;
    b6[3] = 1;
    b6[4] = 3;
    b6[5] = 0xFF;
    b6[6] = 45;
    b6[7] = 125;
    b6[8] = 0xFF;
    b6[9] = 12;
    b6[10] = 50;
    b6[11] = 45;
    b6[12] = 50;
    b6[13] = 178;
    b6[17] = 0x11; // hot alarm + protection
    s.handle_notification(&b6, 0).unwrap();
    let st = s.state.status.unwrap();
    assert_eq!(st.mode_custom, Some(true));
    assert_eq!(st.run_mode, RunMode::Smart);
    assert!(st.hot_alarm);
    assert_eq!(st.fan_rpm, 4550);
    assert!(s.is_idle());
    // Mode change triggers 51 00 for B6 LED config.
    b6[4] = 1;
    s.handle_notification(&b6, 1000).unwrap();
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(2000).unwrap().as_slice()), "51 00");

    // B3: mode change never queues anything.
    let mut s = B9xSession::new_for(CoolerModel::B3);
    let mut b3 = [0u8; 9];
    b3[0] = 0x13;
    b3[1] = 1;
    b3[2] = 6;
    b3[6] = 180;
    b3[7] = 155;
    b3[8] = 1;
    s.handle_notification(&b3, 0).unwrap();
    assert_eq!(s.state.status.unwrap().wind_setpoint, 180);
    b3[6] = 200;
    s.handle_notification(&b3, 1000).unwrap();
    assert!(s.is_idle());
}

#[test]
fn session_capabilities_track_firmware_and_model_gates() {
    let mut s = B9xSession::new_for(CoolerModel::B8X);
    assert!(!s.capabilities().supports_freeze);
    assert!(!s.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));

    let mut fw040 = [0u8; 20];
    fw040[..5].copy_from_slice(b"0.4.0");
    s.handle_notification(&fw040, 0).unwrap();
    assert!(s.capabilities().supports_freeze);
    assert!(!s.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert_eq!(s.state.identity.firmware, "0.4.0");

    let mut fw050 = [0u8; 20];
    fw050[..5].copy_from_slice(b"0.5.0");
    s.handle_notification(&fw050, 1000).unwrap();
    assert!(s.capabilities().supports_freeze);
    assert!(s.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));

    // B9X capabilities are firmware-independent for freeze.
    let s9 = B9xSession::new_for(CoolerModel::B9X);
    assert!(s9.capabilities().supports_freeze);
    assert!(s9.capabilities().supports_custom_curve);

    // Session command gating.
    let mut s6 = B9xSession::new_for(CoolerModel::B6);
    assert!(s6.set_timed_shutdown(false, true, 62).is_err());
    assert!(s6.set_overclock(true).is_err());
    assert!(s6.send_action(ModelAction::QuickSwitch(RunMode::Smart)).is_err());
    assert!(s6.send_action(ModelAction::Freeze(true)).is_err());

    let mut s5 = B9xSession::new_for(CoolerModel::B5);
    assert!(s5.send_action(ModelAction::QuickSwitch(RunMode::Smart)).is_err());
    assert!(s5.send_action(ModelAction::TimedShutdown { repeat: false, enabled: true, minutes: 10 }).is_err());
    s5.send_action(ModelAction::Manual { cold: 115, wind: 77 }).unwrap();
    assert_eq!(hex(s5.next_write(0).unwrap().as_slice()), "22 73 4d");

    let mut s3 = B9xSession::new_for(CoolerModel::B3);
    s3.send_action(ModelAction::B3Fan(150)).unwrap();
    assert_eq!(hex(s3.next_write(0).unwrap().as_slice()), "11 96");

    // B8X overclock through session requires firmware gate + 30W status.
    let mut s8 = B9xSession::new_for(CoolerModel::B8X);
    let status_w30 = B9X_STATUS; // tier 2
    s8.handle_notification(&status_w30, 0).unwrap();
    assert!(s8.set_overclock(true).is_err(), "firmware not received yet");
    let mut fw031 = [0u8; 20];
    fw031[..5].copy_from_slice(b"0.3.1");
    s8.handle_notification(&fw031, 100).unwrap();
    // Drain any auto-sync frame from status before checking set_overclock.
    while s8.next_write(200).is_some() {}
    s8.on_write_complete(200);
    s8.set_overclock(true).unwrap();
    assert_eq!(hex(s8.next_write(1000).unwrap().as_slice()), "26 01 00 00");
}

#[test]
fn cold_protection_is_official_3byte_frame_for_b6_and_newer() {
    use CoolerModel::*;
    assert_same(&encode_cold_protection(false), "32 00 00");
    assert_same(&encode_cold_protection(true), "32 00 01");

    let supported = [B6, B6X, B7, B7X, B8X, B9X];
    let unsupported = [B3, B5, B5Pro, B5X];
    for model in supported {
        assert!(Frame::parse_for(model, bytes("32 00 00")).is_ok(), "{model:?}");
        assert!(Frame::parse_for(model, bytes("32 00 01")).is_ok(), "{model:?}");
        for bad in [
            "32 01 00",
            "32 01 01",
            "32 00 02",
            "32 00 03",
            "32 00",
            "32 00 00 00",
            "32 02 00",
            "32 ff 01",
        ] {
            assert!(Frame::parse_for(model, bytes(bad)).is_err(), "{model:?} {bad}");
        }
        assert_same(&model_action(model, ModelAction::SetColdProtection(false)), "32 00 00");
        assert_same(&model_action(model, ModelAction::SetColdProtection(true)), "32 00 01");
    }
    for model in unsupported {
        assert!(Frame::parse_for(model, bytes("32 00 00")).is_err(), "{model:?}");
        assert!(Frame::parse_for(model, bytes("32 00 01")).is_err(), "{model:?}");
        assert!(
            encode_model_action(model, ModelAction::SetColdProtection(true)).is_err(),
            "{model:?}"
        );
        assert!(
            encode_model_action(model, ModelAction::SetColdProtection(false)).is_err(),
            "{model:?}"
        );
    }

    // Session gating and exact frames.
    for model in unsupported {
        let mut s = B9xSession::new_for(model);
        assert!(s.set_cold_protection(true).is_err(), "{model:?}");
        assert!(s.set_cold_protection(false).is_err(), "{model:?}");
        assert!(s.is_idle());
    }
    for model in supported {
        let mut s = B9xSession::new_for(model);
        s.set_cold_protection(true).unwrap();
        assert_eq!(hex(s.next_write(0).unwrap().as_slice()), "32 00 01");
        s.on_write_complete(0);
        s.set_cold_protection(false).unwrap();
        assert_eq!(hex(s.next_write(35).unwrap().as_slice()), "32 00 00");
    }

    // Simulator: 32 00 <0|1> updates status.cold_protection_on and raw flags.
    for model in supported {
        let mut sim = Simulator::new_for(model);
        assert!(sim.status().cold_protection_on, "{model:?}");
        let raw0 = sim.status_frame();
        match model {
            B6 | B6X => assert_eq!(raw0[17] & 0x0F, 1),
            _ => assert_eq!(raw0[17] & 0x01, 1),
        }
        let off = Frame::parse_for(model, bytes("32 00 00")).unwrap();
        sim.send_command(0, off).unwrap();
        assert!(!sim.status().cold_protection_on, "{model:?}");
        let raw_off = sim.status_frame();
        match model {
            B6 | B6X => assert_eq!(raw_off[17] & 0x0F, 0),
            _ => assert_eq!(raw_off[17] & 0x01, 0),
        }
        sim.send_command(10, encode_cold_protection(true)).unwrap();
        assert!(sim.status().cold_protection_on, "{model:?}");
        assert!(sim.send_command(20, bytes("32 01 00")).is_err());
        assert!(sim.send_command(20, bytes("32 00 02")).is_err());
        assert!(sim.send_command(20, bytes("32 00")).is_err());
    }
    for model in unsupported {
        let mut sim = Simulator::new_for(model);
        assert!(sim.send_command(0, bytes("32 00 01")).is_err(), "{model:?}");
        assert!(sim.send_command(0, bytes("32 00 00")).is_err(), "{model:?}");
    }

    // Freeze forces cold_protection_on = false while active and restores the
    // user's setting afterwards (B9X and B8X).
    for model in [B9X, B8X] {
        let mut sim = Simulator::new_for(model);
        assert!(sim.status().cold_protection_on);
        let freeze_on = model_action(model, ModelAction::Freeze(true));
        let freeze_off = model_action(model, ModelAction::Freeze(false));
        sim.send_command(0, &freeze_on).unwrap();
        let out = sim.tick(1000);
        let s = parse_status_for(model, &out[0]).unwrap();
        assert!(s.freeze_on);
        assert!(!s.cold_protection_on, "{model:?} forced off during freeze");
        assert_eq!(s.flags & 0x01, 0);
        sim.send_command(1000, &freeze_off).unwrap();
        let out = sim.tick(2000);
        let s = parse_status_for(model, &out[0]).unwrap();
        assert!(!s.freeze_on);
        assert!(s.cold_protection_on, "{model:?} restored after freeze");
        assert_eq!(s.flags & 0x01, 1);

        // If the user switched protection off, leaving Freeze keeps it off.
        sim.send_command(2000, bytes("32 00 00")).unwrap();
        assert!(!sim.status().cold_protection_on);
        sim.send_command(2010, &freeze_on).unwrap();
        assert!(!sim.status().cold_protection_on);
        sim.send_command(2020, &freeze_off).unwrap();
        assert!(!sim.status().cold_protection_on);
    }
}

// ---------------------------------------------------------------------------
// 8. Simulator: all models closed loop
// ---------------------------------------------------------------------------

#[test]
fn simulator_all_models_emit_their_own_status_format() {
    for model in CoolerModel::ALL {
        let mut sim = Simulator::new_for(model);
        assert_eq!(sim.model(), model);
        assert_eq!(sim.run_mode(), match model { CoolerModel::B3 => RunMode::Fixed, _ => RunMode::Smart });
        let expected_fw = if model == CoolerModel::B8X { "0.5.0" } else { "0.3.0" };
        assert_eq!(sim.firmware_version(), expected_fw);

        let out = sim.on_connect(0);
        assert_eq!(out.len(), 1);
        assert_eq!(&out[0][..5], expected_fw.as_bytes());
        assert_eq!(out[0][5], 0);
        assert!(matches!(
            parse_notification(&out[0]).unwrap(),
            Notification::Firmware(v) if v == expected_fw
        ));

        let out = sim.tick(1000);
        assert_eq!(out.len(), 1, "{model:?}");
        let raw = &out[0];
        assert_eq!(raw.len(), 20);
        let parsed = parse_status_for(model, raw).unwrap_or_else(|e| panic!("{model:?}: {e}"));
        assert_eq!(parsed, sim.status());
        assert_eq!(raw, &sim.status_frame());
        match model {
            CoolerModel::B3 => {
                assert_eq!(raw[8], 1); // light on == 1
                assert_eq!(parsed.wind_setpoint, 180);
                assert_eq!(parsed.cold_setpoint, 180);
                assert_eq!(parsed.run_mode, RunMode::Fixed);
            }
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                assert_eq!(raw[4], 0);
                assert_eq!(raw[5], 0xFF);
                assert_eq!(raw[9], 18);
                assert_eq!(parsed.wind_setpoint, 77);
                assert_eq!(parsed.cold_setpoint, 115);
                assert_eq!(parsed.wind_level_overclock, Some(77));
                assert_eq!(parsed.cold_level_overclock, Some(134));
                assert_eq!(parsed.fan_rpm, 3080);
            }
            CoolerModel::B6 | CoolerModel::B6X => {
                assert_eq!(raw[4], 0);
                assert_eq!(raw[5], 0xFF);
                assert_eq!(raw[9], 12);
                assert_eq!(raw[6], 45);
                assert_eq!(raw[18], 0);
                assert_eq!(parsed.wind_setpoint, 4500);
                assert_eq!(parsed.cold_setpoint, 125);
                assert_eq!(parsed.target_temp, 12);
                assert_eq!(parsed.mode_custom, Some(false));
                assert_eq!(parsed.wind_level_overclock, Some(5000));
                assert_eq!(parsed.cold_level_overclock, Some(178));
                assert_eq!(raw[17] & 0x0F, 1);
            }
            CoolerModel::B7 | CoolerModel::B7X => {
                assert_eq!(raw[2], 0x02);
                assert_eq!(parsed.wind_setpoint, 4500);
                assert_eq!(parsed.cold_setpoint, 104);
                assert_eq!(parsed.target_temp, 10);
                assert_eq!(parsed.led_effect, 0x0C);
                assert_eq!(raw[17], 0x01);
                assert_eq!((raw[18], raw[19]), (0, 0));
            }
            CoolerModel::B8X | CoolerModel::B9X => {
                assert_eq!(raw[2], 0x02);
                assert_eq!(parsed.cold_setpoint, 145);
                assert_eq!(parsed.wind_setpoint, 4000);
                assert_eq!(parsed.target_temp, 6);
                assert_eq!(parsed.led_effect, 0x0C);
                assert_eq!(parsed.flags, 0x03);
                assert_eq!(parsed.hot_temp_c, 41);
            }
        }
    }
}

#[test]
fn simulator_b3_closed_loop() {
    let mut sim = Simulator::new_for(CoolerModel::B3);
    assert!(sim.send_command(0, encode_b3_fan(150).unwrap()).is_ok());
    let s = sim.status();
    assert_eq!(s.wind_setpoint, 150);
    assert_eq!(s.run_mode, RunMode::Fixed);

    let cold = Frame::parse_for(CoolerModel::B3, [0x12, 200]).unwrap();
    sim.send_command(10, cold).unwrap();
    let out = sim.tick(1000);
    let st = parse_status_for(CoolerModel::B3, &out[0]).unwrap();
    assert_eq!(st.wind_setpoint, 150);
    assert_eq!(st.cold_setpoint, 200);
    assert!(st.light_on);

    sim.send_command(1000, encode_light(false)).unwrap();
    let out = sim.tick(2000);
    assert!(!parse_status_for(CoolerModel::B3, &out[0]).unwrap().light_on);
    let raw = &out[0];
    assert_eq!(raw[8], 0);
    // Fan speed model responds: higher raw fan -> higher internal rpm.
    let mut s2 = Simulator::new_for(CoolerModel::B3);
    s2.send_command(0, encode_b3_fan(250).unwrap()).unwrap();
    let t0 = s2.tick(10_000);
    let _ = t0;
    assert_eq!(s2.status().wind_setpoint, 250);

    // B3 rejects mode/LED/timed/freeze commands at the simulator boundary.
    let mut sim = Simulator::new_for(CoolerModel::B3);
    assert!(sim.send_command(0, bytes("20 01 00 00 00 00 00 00 00")).is_err());
    assert!(sim.send_command(0, bytes("21 00")).is_err());
    assert!(sim.send_command(0, bytes("26 01 00 00")).is_err());
    assert!(sim.send_command(0, bytes("60 00 01 00 3e")).is_err());
    assert!(sim.send_command(0, bytes("51 00")).is_err());
    assert!(sim.send_command(0, bytes("11 77")).is_err());
}

#[test]
fn simulator_b5_closed_loop() {
    for model in [CoolerModel::B5, CoolerModel::B5Pro, CoolerModel::B5X] {
        let mut sim = Simulator::new_for(model);
        // Three Smart presets.
        for idx in 0..3 {
            let spec = smart(model, idx);
            let frame = model_action(model, ModelAction::SmartPreset(spec));
            sim.send_command(1000 * (idx as u64 + 1), frame).unwrap();
            let _ = sim.tick(1000 * (idx as u64 + 1) + 10);
            let raw = sim.status_frame();
            let s = parse_status_for(model, &raw).unwrap();
            assert_eq!(s.run_mode, RunMode::Smart, "{model:?}");
            assert_eq!(s.target_temp, spec.target_temp);
            assert_eq!(s.cold_setpoint, spec.cold);
            assert_eq!(s.wind_setpoint, spec.wind);
            assert_eq!(s.cold_level_overclock, Some(spec.cold_overclock));
            assert_eq!(s.wind_level_overclock, Some(spec.wind_overclock));
            assert_eq!(s.overclock_usable_bool, Some(true));
            assert_eq!(raw[4], 0);
            assert_eq!(raw[5], 0xFF);
            assert_eq!(raw[9], spec.target_temp);
        }
        // Manual and overclock modes.
        sim.send_command(4000, model_action(model, ModelAction::Manual { cold: 115, wind: 95 })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Fixed);
        assert_eq!(s.cold_setpoint, 115);
        assert_eq!(s.wind_setpoint, 95);
        sim.send_command(4010, model_action(model, ModelAction::FixedOverclock { cold: 173, wind: 134 })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Overclock);
        assert_eq!(s.cold_level_overclock, Some(173));
        assert_eq!(s.wind_level_overclock, Some(134));
        // Little-endian speed appears in status [10][11].
        let out = sim.tick(5000);
        let raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
        let s = parse_status_for(model, raw).unwrap();
        assert_eq!(s.fan_rpm, ((raw[11] as u16) << 8) + raw[10] as u16);
        assert!(s.fan_rpm > 1000);
        // Light toggle.
        sim.send_command(5000, encode_light(false)).unwrap();
        assert!(!sim.status().light_on);
        // B5 must reject quick switch / Freeze / timed / LED.
        assert!(sim.send_command(5010, bytes("21 00")).is_err());
        assert!(sim.send_command(5010, bytes("26 01 00 00")).is_err());
        assert!(sim.send_command(5010, bytes("60 00 01 00 3e")).is_err());
        assert!(sim.send_command(5010, bytes("51 00")).is_err());
        assert!(encode_model_action(model, ModelAction::QuickSwitch(RunMode::Smart)).is_err());
    }
}

#[test]
fn simulator_b6_closed_loop_including_mode_fold() {
    for model in [CoolerModel::B6, CoolerModel::B6X] {
        let mut sim = Simulator::new_for(model);
        for (idx, wind_oc) in [(0usize, 5000u16), (1, 5500)] {
            let spec = smart(model, idx);
            let frame = model_action(model, ModelAction::SmartPreset(spec));
            sim.send_command(1000 * (idx as u64 + 1), frame).unwrap();
            let s = sim.status();
            assert_eq!(s.run_mode, RunMode::Smart);
            assert_eq!(s.mode_custom, Some(false));
            assert_eq!(s.target_temp, spec.target_temp);
            assert_eq!(s.cold_setpoint, 125);
            assert_eq!(s.wind_setpoint, 4500);
            assert_eq!(s.cold_level_overclock, Some(178));
            assert_eq!(s.wind_level_overclock, Some(wind_oc));
            let raw = sim.status_frame();
            assert_eq!(raw[4], 0);
            assert_eq!(raw[6], 45);
            assert_eq!(raw[18], 0);
            assert_eq!((raw[12], raw[19]), ((wind_oc / 100) as u8, (wind_oc % 100) as u8));
        }
        // Manual mode (mode 1) and fixed/overclock mode (mode 2).
        sim.send_command(3000, model_action(model, ModelAction::Manual { cold: 125, wind: 4500 })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Fixed);
        assert_eq!(s.cold_setpoint, 125);
        assert_eq!(s.wind_setpoint, 4500);
        assert_eq!(sim.status_frame()[4], 1);

        sim.send_command(3010, model_action(model, ModelAction::FixedOverclock { cold: 200, wind: 5500 })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Overclock);
        assert_eq!(s.cold_level_overclock, Some(200));
        assert_eq!(s.wind_level_overclock, Some(5500));
        assert_eq!(sim.status_frame()[4], 2);
        // Fan speed byte order: [11]*100 + [10].
        let out = sim.tick(5000);
        let raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
        let s = parse_status_for(model, raw).unwrap();
        assert_eq!(s.fan_rpm, (raw[11] as u16) * 100 + raw[10] as u16);
        assert!(s.fan_rpm > 1000);

        // modeCustom fold: raw mode byte 3 → Smart + mode_custom = true.
        let folded = Frame::parse_for(model, bytes("21 0c 7d 2d b2 32 00 00 01")).unwrap();
        sim.send_command(5010, folded).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.mode_custom, Some(true));
        assert_eq!(sim.status_frame()[4], 3);
        assert_eq!(sim.status_frame()[17] >> 4, 0); // no alarm

        // Experimental 52 set/query on B6.
        sim.send_command(5020, Frame::parse_for(model, bytes("52 01 e6 39")).unwrap()).unwrap();
        sim.send_command(5020, Frame::parse_for(model, bytes("52 00")).unwrap()).unwrap();
        let out = sim.tick(5100);
        let reply = out.iter().find(|f| f.first() == Some(&0x52)).expect("B6 52 reply");
        let exp = parse_experimental_reply(reply).unwrap();
        assert!(exp.enabled);

        // B6 rejects quick switch / 26 / 60 / 20.
        assert!(sim.send_command(5200, bytes("21 00")).is_err());
        assert!(sim.send_command(5200, bytes("26 01 00 00")).is_err());
        assert!(sim.send_command(5200, bytes("60 00 01 00 3e")).is_err());
        assert!(sim.send_command(5200, bytes("20 01 00 00 00 00 00 00 00")).is_err());
        // B6X effect list allows Cutover, B6 does not.
        let cutover = encode_led_select(LedEffect::Cutover);
        if model == CoolerModel::B6X {
            sim.send_command(5300, cutover).unwrap();
            let out = sim.tick(5400);
            let _ = out;
        } else {
            assert!(sim.send_command(5300, cutover).is_err());
        }
    }
}

#[test]
fn simulator_b7_closed_loop() {
    for model in [CoolerModel::B7, CoolerModel::B7X] {
        let mut sim = Simulator::new_for(model);
        // Smart presets.
        let silent = model_action(model, ModelAction::SmartPreset(smart(model, 0)));
        sim.send_command(1000, silent).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.cold_setpoint, 104);
        assert_eq!(s.wind_setpoint, 4500);
        assert_eq!(s.target_temp, 10);
        assert_eq!(s.led_effect, 0x0C);
        let max = model_action(model, ModelAction::SmartPreset(smart(model, 1)));
        sim.send_command(2000, max).unwrap();
        let s = sim.status();
        assert_eq!(s.cold_setpoint, 104);
        assert_eq!(s.wind_setpoint, 5500);
        assert_eq!(s.target_temp, 6);

        // Fixed: cold preset only, then wind only (zero fields keep stored values).
        sim.send_command(3000, model_action(model, ModelAction::B7Fixed { cold: Some(149), wind: None })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Fixed);
        assert_eq!(s.cold_setpoint, 149);
        assert_eq!(s.wind_setpoint, 5500); // kept from Smart Max
        assert_eq!(s.target_temp, 0);
        sim.send_command(3010, model_action(model, ModelAction::B7Fixed { cold: None, wind: Some(4800) })).unwrap();
        let s = sim.status();
        assert_eq!(s.cold_setpoint, 149);
        assert_eq!(s.wind_setpoint, 4800);

        // Expert target + wind combined frame.
        sim.send_command(4000, model_action(model, ModelAction::Expert { target_temp: 8, wind_max: 4800 })).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Expert);
        assert_eq!(s.target_temp, 8);
        assert_eq!(s.wind_setpoint, 4800);
        assert_eq!(s.cold_setpoint, 149);
        // Expert target-only frame keeps wind.
        sim.send_command(4010, encode_b7_expert_target(12).unwrap()).unwrap();
        let s = sim.status();
        assert_eq!(s.target_temp, 12);
        assert_eq!(s.wind_setpoint, 4800);

        // Quick switch target.
        sim.send_command(5000, bytes("21 04")).unwrap();
        assert_eq!(sim.status().quick_switch, 4);
        assert_eq!(sim.status_frame()[16], 4);

        // LED select + read-back within available effects.
        sim.send_command(5100, encode_led_select(LedEffect::Flow)).unwrap();
        assert_eq!(sim.status().led_effect, LedEffect::Flow.code());
        sim.send_command(5100, encode_query_led(None)).unwrap();
        let out = sim.tick(5200);
        let replies: Vec<&[u8]> = out
            .iter()
            .filter(|f| f.first() == Some(&0x51))
            .map(|f| f.as_slice())
            .collect();
        let cfg = parse_led_response(&replies).unwrap();
        assert_eq!(cfg.effect, LedEffect::Flow);

        // Light off/on.
        sim.send_command(5300, encode_light(false)).unwrap();
        let out = sim.tick(5300);
        let _ = out;
        assert!(!sim.status().light_on);
        sim.send_command(5310, encode_light(true)).unwrap();
        assert!(sim.status().light_on);

        // 18+ byte frame: 20-byte wire notification, [18][19] ignored by parser.
        let raw = sim.status_frame();
        let s18 = parse_status_for(model, &raw[..18]).unwrap();
        assert_eq!(s18, sim.status());
        // B7 rejects 22 04, 26, 60, 20 mode4.
        assert!(sim.send_command(6000, bytes("22 04")).is_err());
        assert!(sim.send_command(6000, bytes("26 01 00 00")).is_err());
        assert!(sim.send_command(6000, bytes("60 00 01 00 3e")).is_err());
        assert!(sim.send_command(6000, bytes("20 04 00 00 00 00 00 00 00 00 00")).is_err());
        // B7 effect subset: Gradient only on B7X.
        let grad = encode_led_select(LedEffect::Gradient);
        if model == CoolerModel::B7X {
            assert!(sim.send_command(6100, grad).is_ok());
        } else {
            assert!(sim.send_command(6100, grad).is_err());
        }
    }
}

#[test]
fn simulator_b8x_closed_loop_and_firmware_gates() {
    let mut sim = Simulator::new_for(CoolerModel::B8X);
    assert_eq!(sim.firmware_version(), "0.5.0");
    assert!(sim.capabilities().supports_freeze);
    assert!(sim.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));

    // Smart presets: effective (30 W) values come from the overclock slot.
    let expected = [
        (0usize, 145u8, 4000u16, 6u8),
        (1, 155, 4500, 2),
        (2, 175, 5700, 0),
    ];
    for (idx, cold, wind, target) in expected {
        sim.send_command(1000, model_action(CoolerModel::B8X, ModelAction::SmartPreset(smart(CoolerModel::B8X, idx)))).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Smart);
        assert_eq!(s.cold_setpoint, cold);
        assert_eq!(s.wind_setpoint, wind);
        assert_eq!(s.target_temp, target);
    }
    // Fixed presets.
    for (preset, cold, wind) in [
        (FixedPreset::EnergySaving, 145u8, 4000u16),
        (FixedPreset::Strong, 155, 4500),
        (FixedPreset::Max, 175, 5700),
    ] {
        sim.send_command(2000, model_action(CoolerModel::B8X, ModelAction::FixedPreset(preset))).unwrap();
        let s = sim.status();
        assert_eq!(s.run_mode, RunMode::Fixed);
        assert_eq!(s.cold_setpoint, cold);
        assert_eq!(s.wind_setpoint, wind);
        assert_eq!(s.target_temp, 0);
    }
    // Expert.
    sim.send_command(3000, model_action(CoolerModel::B8X, ModelAction::Expert { target_temp: 5, wind_max: 4500 })).unwrap();
    let s = sim.status();
    assert_eq!(s.run_mode, RunMode::Expert);
    assert_eq!(s.cold_setpoint, 175);
    assert_eq!(s.wind_setpoint, 4500);
    assert_eq!(s.target_temp, 5);
    // Quick switch.
    sim.send_command(3100, model_action(CoolerModel::B8X, ModelAction::QuickSwitch(RunMode::Custom))).unwrap();
    assert_eq!(sim.status().quick_switch, 4);

    // Always-on LED effect allowed at fw 0.5.0; read-back works.
    sim.send_command(3200, encode_led_select(LedEffect::AlwaysOn)).unwrap();
    assert_eq!(sim.status().led_effect, LedEffect::AlwaysOn.code());
    sim.send_command(3200, encode_query_led(None)).unwrap();
    let out = sim.tick(3300);
    let replies: Vec<&[u8]> = out
        .iter()
        .filter(|f| f.first() == Some(&0x51))
        .map(|f| f.as_slice())
        .collect();
    assert_eq!(parse_led_response(&replies).unwrap().effect, LedEffect::AlwaysOn);

    // Anti-freeze on 30 W: -8.4 °C, output 184, hot ~45, fan 5700.
    sim.send_command(4000, model_action(CoolerModel::B8X, ModelAction::Freeze(true))).unwrap();
    let out = sim.tick(65_000);
    let raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
    let s = parse_status_for(CoolerModel::B8X, raw).unwrap();
    assert!(s.freeze_on);
    assert_eq!(s.flags & 0x80, 0x80);
    assert_eq!(s.cold_output, 184);
    assert_eq!(s.cold_temp_tenths, -84);
    assert_eq!((raw[7], raw[8]), (0xF8, 0x04));
    assert_eq!(s.hot_temp_c, 45);
    assert_eq!(s.fan_rpm, 5700);
    sim.send_command(65_000, model_action(CoolerModel::B8X, ModelAction::Freeze(false))).unwrap();
    let s = sim.status();
    assert!(!s.freeze_on);
    assert!(s.cold_output <= 5);

    // Timed shutdown on B8X.
    sim.send_command(66_000, model_action(CoolerModel::B8X, ModelAction::TimedShutdown { repeat: false, enabled: true, minutes: 2 })).unwrap();
    let s = sim.status();
    assert!(s.timed_running);
    assert_eq!(s.countdown_raw, 2);
    let out = sim.tick(66_100);
    let _ = out;
    sim.send_command(66_100, encode_query_shutdown()).unwrap();
    let out = sim.tick(66_200);
    let reply = out.iter().find(|f| f.first() == Some(&0x61)).expect("61 reply");
    assert_eq!(
        parse_timed_shutdown_reply(reply).unwrap(),
        TimedShutdown::new(false, true, 2)
    );

    // Firmware gates in the simulator.
    sim.set_firmware_version("0.3.0");
    assert!(!sim.capabilities().supports_freeze);
    assert!(!sim.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert!(sim.send_command(67_000, bytes("26 01 00 00")).is_err());
    assert!(sim.send_command(67_000, encode_led_select(LedEffect::AlwaysOn)).is_err());
    assert!(sim.send_command(67_000, encode_query_led(Some(LedEffect::AlwaysOn))).is_err());
    assert!(sim.send_command(67_000, encode_led_select(LedEffect::Flow)).is_ok());

    sim.set_firmware_version("0.3.1");
    assert!(sim.capabilities().supports_freeze);
    assert!(!sim.capabilities().led.supports_effect_any_mode(LedEffect::AlwaysOn));
    assert!(sim.send_command(68_000, bytes("26 01 00 00")).is_ok());
    assert!(sim.send_command(68_000, encode_led_select(LedEffect::AlwaysOn)).is_err());

    // B8X rejects custom curve / 22 04.
    assert!(sim.send_command(69_000, bytes("22 04")).is_err());
    assert!(sim.send_command(69_000, bytes("20 04 00 00 00 00 00 00 00 00 00")).is_err());
}

#[test]
fn simulator_b9x_action_helpers_keep_documented_behaviour() {
    let mut sim = Simulator::new_for(CoolerModel::B9X);
    assert_eq!(sim.firmware_version(), "0.3.0");
    sim.send_command(0, model_action(CoolerModel::B9X, ModelAction::Light(false))).unwrap();
    assert!(!sim.status().light_on);
    sim.send_command(10, model_action(CoolerModel::B9X, ModelAction::Light(true))).unwrap();
    assert!(sim.status().light_on);
    sim.send_command(20, model_action(CoolerModel::B9X, ModelAction::QuickSwitch(RunMode::Custom))).unwrap();
    assert_eq!(sim.status().quick_switch, 4);
    let curve = CustomCurve::new([1, 2, 3, 4, 5, 6, 7, 8, 1]).unwrap();
    sim.send_command(30, model_action(CoolerModel::B9X, ModelAction::CustomCurve(curve))).unwrap();
    assert_eq!(sim.run_mode(), RunMode::Custom);
    sim.send_command(30, model_action(CoolerModel::B9X, ModelAction::QueryCurve)).unwrap();
    let out = sim.tick(100);
    let reply = out.iter().find(|f| f.first() == Some(&0x22)).expect("curve reply");
    assert_eq!(parse_curve_reply(reply).unwrap(), curve);
}

#[test]
fn wind_hundreds_truncation_is_rejected_by_encoders() {
    // `(wind / 100) as u8` would wrap 30100 -> 45*100+0 = 4500 (a valid-looking
    // manual wind). The encoders must reject any value that cannot be encoded
    // without truncation instead of producing a frame.
    for wind in [29_600u16, 30_100, 25_501, 65_535] {
        assert!(encode_b6_manual(125, wind).is_err(), "b6 manual wind {wind}");
        assert!(encode_b6_overclock(178, wind).is_err(), "b6 overclock wind {wind}");
        let mut spec = smart(CoolerModel::B6, 1);
        spec.wind = wind;
        assert!(encode_b6_smart(&spec).is_err(), "b6 smart wind {wind}");
        spec = smart(CoolerModel::B6, 1);
        spec.wind_overclock = wind;
        assert!(encode_b6_smart(&spec).is_err(), "b6 smart wind_oc {wind}");
    }
    // Boundary values still encode cleanly.
    assert_same(&encode_b6_manual(125, 4500).unwrap(), "22 7d 2d 00");
    assert_same(&encode_b6_overclock(178, 5500).unwrap(), "23 b2 37 00");
}

#[test]
fn session_send_action_enforces_b8x_firmware_gates() {
    let mut s = B9xSession::new_for(CoolerModel::B8X);
    // Unknown firmware: Freeze and Always-on are gated off in send_action.
    assert!(s.send_action(ModelAction::Freeze(true)).is_err());
    assert!(s.send_action(ModelAction::Freeze(false)).is_err());
    assert!(s.send_action(ModelAction::LedSelect(LedEffect::AlwaysOn)).is_err());
    // Flow is always available regardless of firmware.
    s.send_action(ModelAction::LedSelect(LedEffect::Flow)).unwrap();

    let mut fw040 = [0u8; 20];
    fw040[..5].copy_from_slice(b"0.4.0");
    s.handle_notification(&fw040, 0).unwrap();
    // Freeze is available from 0.3.1; Always-on only from 0.5.0.
    s.send_action(ModelAction::Freeze(true)).unwrap();
    assert!(s.send_action(ModelAction::LedSelect(LedEffect::AlwaysOn)).is_err());

    let mut fw050 = [0u8; 20];
    fw050[..5].copy_from_slice(b"0.5.0");
    s.handle_notification(&fw050, 1000).unwrap();
    s.send_action(ModelAction::LedSelect(LedEffect::AlwaysOn)).unwrap();

    // encode_model_action keeps its firmware-independent public signature.
    assert!(encode_model_action(CoolerModel::B8X, ModelAction::Freeze(true)).is_ok());
    assert!(encode_model_action(CoolerModel::B8X, ModelAction::LedSelect(LedEffect::AlwaysOn)).is_ok());
}

#[test]
fn custom_curve_set_level_and_encoder_clamp() {
    let mut curve = CustomCurve::new([5, 5, 5, 6, 7, 8, 8, 8, 8]).unwrap();
    curve.set_level(0, 1).unwrap();
    curve.set_level(8, 2).unwrap();
    assert_eq!(curve.levels(), &[1, 5, 5, 6, 7, 8, 8, 8, 2]);
    assert_same(&encode_custom_curve(&curve), "20 04 01 05 05 06 07 08 08 08 02");
    assert!(curve.set_level(9, 5).is_err());
    assert!(curve.set_level(0, 0).is_err());
    assert!(curve.set_level(0, 9).is_err());
    assert_eq!(curve.levels()[0], 1);
}
