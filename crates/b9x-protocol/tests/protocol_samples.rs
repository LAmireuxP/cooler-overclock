//! Tests for documented sample frames and the core data types.

use b9x_protocol::*;

/// `(flag bit, status getter)` row used by the flag-decoding table test.
type FlagCase = (u8, fn(&Status) -> bool);
/// Row type of the LED effect capability table test.
type LedEffectRow = (LedEffect, u8, Option<(u8, u8)>, Option<[u8; 3]>, bool, bool);


const SAMPLE_STATUS: [u8; 20] = [
    0x13, 0x00, 0x02, 0x91, 0x28, 0x00, 0x06, 0x08, 0x04, 0x2A, 0x2D, 0xC9, 0x25, 0x32, 0xFF, 0x0C,
    0x01, 0x03, 0x00, 0x00,
];

fn status_frame_with(hi: u8, dec: u8) -> [u8; 20] {
    let mut f = SAMPLE_STATUS;
    f[7] = hi;
    f[8] = dec;
    f
}

#[test]
fn decodes_the_captured_status_frame() {
    let status = parse_status(&SAMPLE_STATUS).expect("sample status frame decodes");

    assert_eq!(status.ip_type, 0);
    assert_eq!(status.run_mode, RunMode::Smart);
    assert_eq!(status.power_tier, PowerTier::W30);
    assert_eq!(status.cold_setpoint, 145);
    assert_eq!(status.wind_setpoint, 4000);
    assert_eq!(status.target_temp, 6);
    assert_eq!(status.cold_temp_tenths, 84);
    assert!((status.cold_temp_c - 8.4).abs() < 1e-4);
    assert_eq!(status.hot_temp_c, 42);
    assert_eq!(status.cold_output, 45);
    assert_eq!(status.cold_intensity(), ColdIntensity::Weak);
    assert_eq!(status.wind_duty, 201);
    assert_eq!(status.fan_rpm, 3750);
    assert!(status.light_on);
    assert_eq!(status.led_effect, 0x0C);
    assert_eq!(status.led_effect_enum(), Some(LedEffect::SmartControl));
    assert_eq!(status.quick_switch, 1);
    assert_eq!(status.quick_switch_mode(), Some(RunMode::Fixed));
    assert_eq!(status.flags, 0x03);
    assert!(status.cold_protection_on);
    assert!(status.running_in_max_level);
    assert!(!status.timed_repeat);
    assert!(!status.timed_running);
    assert!(!status.hot_alarm);
    assert!(!status.cold_alarm);
    assert!(!status.countdown_in_seconds);
    assert!(!status.freeze_on);
    assert_eq!(status.countdown_raw, 0);
    assert_eq!(status.ip_variant(), Some(IpVariant::Standard));
}

#[test]
fn cold_temperature_negative_formula_matches_captures() {
    // Captured app screens vs. status [7][8].
    let cases: [(u8, u8, f32, i16); 4] = [
        (0xFB, 0x01, -5.1, -51),
        (0xF8, 0x04, -8.4, -84),
        (0xF7, 0x01, -9.1, -91),
        (0x06, 0x01, 6.1, 61),
    ];
    for (hi, dec, expected_c, expected_tenths) in cases {
        let frame = status_frame_with(hi, dec);
        let status = parse_status(&frame).unwrap();
        assert!(
            (status.cold_temp_c - expected_c).abs() < 1e-4,
            "[{hi:02X} {dec:02X}] expected {expected_c}, got {}",
            status.cold_temp_c
        );
        assert_eq!(status.cold_temp_tenths, expected_tenths);
        assert!((decode_cold_temp_c(hi as i8, dec) - expected_c).abs() < 1e-4);

        // Round-trip through the encoder.
        let (enc_hi, enc_dec) = encode_cold_temp(expected_tenths);
        assert_eq!((enc_hi as u8, enc_dec), (hi, dec));
        assert_eq!(decode_cold_temp_tenths(enc_hi, enc_dec), expected_tenths);
    }

    // Negative zero-ish values cannot be represented exactly; they clamp to -1.0.
    assert_eq!(encode_cold_temp(-5), (-1, 0));
    assert_eq!(decode_cold_temp_tenths(-1, 0), -10);
    // Boundary 0.0 and positive values.
    assert_eq!(encode_cold_temp(0), (0, 0));
    assert_eq!(encode_cold_temp(255), (25, 5));
    assert_eq!(decode_cold_temp_tenths(0, 0), 0);
}

#[test]
fn decodes_flags_bitfield_and_big_endian_countdown() {
    let mut f = SAMPLE_STATUS;
    f[17] = 0xFF;
    f[18] = 0x12;
    f[19] = 0x34;
    let s = parse_status(&f).unwrap();
    assert!(s.cold_protection_on);
    assert!(s.running_in_max_level);
    assert!(s.timed_repeat);
    assert!(s.timed_running);
    assert!(s.hot_alarm);
    assert!(s.cold_alarm);
    assert!(s.countdown_in_seconds);
    assert!(s.freeze_on);
    assert_eq!(s.countdown_raw, 0x1234);

    // Captured OC flags 0x83 = freeze + bit1 + cold protection.
    let mut f = SAMPLE_STATUS;
    f[17] = 0x83;
    let oc = parse_status(&f).unwrap();
    assert!(oc.freeze_on);
    assert!(oc.cold_protection_on);
    assert!(oc.running_in_max_level);
    assert!(!oc.timed_repeat && !oc.timed_running && !oc.hot_alarm && !oc.cold_alarm);

    // 120 minutes = 0x0078 big-endian.
    let mut f = SAMPLE_STATUS;
    f[18] = 0x00;
    f[19] = 0x78;
    assert_eq!(parse_status(&f).unwrap().countdown_raw, 120);

    // Each flag bit maps to exactly its documented boolean.
    let expected: [FlagCase; 8] = [
        (0x01, |s| s.cold_protection_on),
        (0x02, |s| s.running_in_max_level),
        (0x04, |s| s.timed_repeat),
        (0x08, |s| s.timed_running),
        (0x10, |s| s.hot_alarm),
        (0x20, |s| s.cold_alarm),
        (0x40, |s| s.countdown_in_seconds),
        (0x80, |s| s.freeze_on),
    ];
    for (bit, getter) in expected {
        let mut f = SAMPLE_STATUS;
        f[17] = bit;
        let s = parse_status(&f).unwrap();
        assert!(getter(&s), "flag bit 0x{bit:02X} not decoded");
        for (other_bit, other_getter) in expected {
            if other_bit != bit {
                assert!(!other_getter(&s), "flag bit 0x{bit:02X} leaked into 0x{other_bit:02X}");
            }
        }
    }
}

#[test]
fn status_rejects_wrong_opcode_truncation_and_unknown_enums() {
    assert!(matches!(
        parse_status(&[0x12; 20]),
        Err(CodecError::UnexpectedFrame { opcode: 0x12, .. })
    ));
    assert!(matches!(
        parse_status(&SAMPLE_STATUS[..19]),
        Err(CodecError::Truncated { needed: 20, got: 19 })
    ));
    let mut bad_mode = SAMPLE_STATUS;
    bad_mode[2] = 0x52; // run mode 5
    assert!(matches!(parse_status(&bad_mode), Err(CodecError::InvalidValue(_))));
    let mut bad_tier = SAMPLE_STATUS;
    bad_tier[2] = 0x03; // power tier 3
    assert!(matches!(parse_status(&bad_tier), Err(CodecError::InvalidValue(_))));
}

#[test]
fn power_tier_and_intensity_buckets() {
    assert_eq!(PowerTier::from_code(0), Some(PowerTier::W10));
    assert_eq!(PowerTier::from_code(1), Some(PowerTier::W20));
    assert_eq!(PowerTier::from_code(2), Some(PowerTier::W30));
    assert_eq!(PowerTier::from_code(3), None);
    assert_eq!(PowerTier::W10.watts(), 10);
    assert_eq!(PowerTier::W20.watts(), 20);
    assert_eq!(PowerTier::W30.watts(), 30);
    assert!(!PowerTier::W10.supports_overclock());
    assert!(!PowerTier::W20.supports_overclock());
    assert!(PowerTier::W30.supports_overclock());

    // Official thresholds: <145 weak, <155 medium, <175 strong, >=175 extreme.
    let buckets = [
        (0u8, ColdIntensity::Weak),
        (1, ColdIntensity::Weak),
        (45, ColdIntensity::Weak),
        (144, ColdIntensity::Weak),
        (145, ColdIntensity::Medium),
        (154, ColdIntensity::Medium),
        (155, ColdIntensity::Strong),
        (174, ColdIntensity::Strong),
        (175, ColdIntensity::Extreme),
        (184, ColdIntensity::Extreme),
        (255, ColdIntensity::Extreme),
    ];
    for (output, expected) in buckets {
        assert_eq!(ColdIntensity::from_cold_output(output), expected, "output {output}");
    }
    assert_eq!(ColdIntensity::Weak.name_zh(), "弱");
    assert_eq!(ColdIntensity::Medium.name_zh(), "中");
    assert_eq!(ColdIntensity::Strong.name_zh(), "强");
    assert_eq!(ColdIntensity::Extreme.name_zh(), "极强");
}

#[test]
fn run_mode_and_presets_match_documentation() {
    assert_eq!(RunMode::Smart.code(), 0);
    assert_eq!(RunMode::Fixed.code(), 1);
    assert_eq!(RunMode::Overclock.code(), 2);
    assert_eq!(RunMode::Expert.code(), 3);
    assert_eq!(RunMode::Custom.code(), 4);
    assert_eq!(RunMode::from_code(4), Some(RunMode::Custom));
    assert_eq!(RunMode::from_code(5), None);
    assert_eq!(RunMode::ALL.len(), 5);

    assert_eq!(SmartPreset::Silent.target_byte(), 6);
    assert_eq!(SmartPreset::Silent.cold_level(), 145);
    assert_eq!(SmartPreset::Silent.wind_level(), 4000);
    assert_eq!(SmartPreset::Max.target_byte(), 0);
    assert_eq!(SmartPreset::Max.cold_level(), 175);
    assert_eq!(SmartPreset::Max.wind_level(), 5500);
    assert_eq!(SmartPreset::from_target_byte(6), Some(SmartPreset::Silent));
    assert_eq!(SmartPreset::from_target_byte(0), Some(SmartPreset::Max));
    assert_eq!(SmartPreset::from_target_byte(3), None);

    assert_eq!((FixedPreset::EnergySaving.cold_level(), FixedPreset::EnergySaving.wind_level()), (145, 4000));
    assert_eq!((FixedPreset::Strong.cold_level(), FixedPreset::Strong.wind_level()), (155, 4500));
    assert_eq!((FixedPreset::Max.cold_level(), FixedPreset::Max.wind_level()), (175, 5700));
    assert_eq!(FixedPreset::Strong.min_power_tier(), PowerTier::W20);
    assert_eq!(FixedPreset::Max.min_power_tier(), PowerTier::W30);
}

#[test]
fn ip_variants() {
    assert_eq!(IpVariant::Standard.code(), 0);
    assert_eq!(IpVariant::Xilian.code(), 10);
    assert_eq!(IpVariant::Eva.code(), 11);
    assert_eq!(IpVariant::from_code(0), Some(IpVariant::Standard));
    assert_eq!(IpVariant::from_code(10), Some(IpVariant::Xilian));
    assert_eq!(IpVariant::from_code(11), Some(IpVariant::Eva));
    assert_eq!(IpVariant::from_code(1), None);
    assert!(IpVariant::Xilian.display_name().contains("昔涟"));
    assert!(IpVariant::Eva.display_name().contains("EVA"));
    assert_eq!(IpVariant::ALL.len(), 3);
}

#[test]
fn led_effects_table_is_complete_and_exact() {
    assert_eq!(LedEffect::ALL.len(), 11);
    let table: [LedEffectRow; 11] = [
        (LedEffect::SmartControl, 0x0C, None, None, true, false),
        (LedEffect::Flow, 0x03, Some((1, 1)), Some([6, 4, 2]), false, false),
        (LedEffect::Gradient, 0x06, Some((2, 8)), Some([10, 8, 6]), false, true),
        (LedEffect::Breathing, 0x05, Some((2, 8)), Some([8, 5, 3]), false, true),
        (LedEffect::Cutover, 0x04, Some((2, 8)), Some([8, 5, 3]), false, true),
        (LedEffect::AlwaysOn, 0x0B, Some((1, 1)), None, false, true),
        (LedEffect::MultiColorRotation, 0x10, Some((2, 8)), Some([8, 5, 3]), false, true),
        (LedEffect::Pulsating, 0x11, Some((2, 2)), None, false, true),
        (LedEffect::Rhythm, 0x13, Some((1, 1)), None, false, true),
        (LedEffect::Cyberpunk, 0x14, None, None, false, false),
        (LedEffect::Collision, 0x15, Some((2, 8)), Some([3, 5, 8]), false, true),
    ];
    for (effect, code, range, speeds, smart_only, color_editable) in table {
        assert_eq!(effect.code(), code, "{effect}");
        assert_eq!(LedEffect::from_code(code), Some(effect));
        assert_eq!(effect.color_range(), range, "{effect}");
        assert_eq!(effect.speeds(), speeds, "{effect}");
        assert_eq!(effect.smart_expert_only(), smart_only, "{effect}");
        assert_eq!(effect.colors_configurable(), color_editable, "{effect}");
        assert!(!effect.name_zh().is_empty());
        assert!(!effect.name_en().is_empty());
    }
    assert_eq!(LedEffect::from_code(0x00), None);
    assert_eq!(LedEffect::from_code(0x22), None);

    // Chinese names from the doc table.
    assert_eq!(LedEffect::SmartControl.name_zh(), "变频旋转");
    assert_eq!(LedEffect::Flow.name_zh(), "流光");
    assert_eq!(LedEffect::Gradient.name_zh(), "渐变");
    assert_eq!(LedEffect::Breathing.name_zh(), "呼吸");
    assert_eq!(LedEffect::Cutover.name_zh(), "切换");
    assert_eq!(LedEffect::AlwaysOn.name_zh(), "常亮");
    assert_eq!(LedEffect::MultiColorRotation.name_zh(), "多色旋转");
    assert_eq!(LedEffect::Pulsating.name_zh(), "跳动");
    assert_eq!(LedEffect::Rhythm.name_zh(), "律动");
    assert_eq!(LedEffect::Cyberpunk.name_zh(), "赛博朋克");
    assert_eq!(LedEffect::Collision.name_zh(), "碰撞");

    // Collision speed direction is reversed (slow=3, medium=5, fast=8).
    assert_eq!(LedEffect::Collision.speed_byte(SpeedLevel::Slow), Some(3));
    assert_eq!(LedEffect::Collision.speed_byte(SpeedLevel::Medium), Some(5));
    assert_eq!(LedEffect::Collision.speed_byte(SpeedLevel::Fast), Some(8));
    assert_eq!(LedEffect::Collision.speed_level(3), Some(SpeedLevel::Slow));
    assert_eq!(LedEffect::Collision.speed_level(8), Some(SpeedLevel::Fast));
    // Normal effects: small values are fast.
    assert_eq!(LedEffect::Breathing.speed_byte(SpeedLevel::Slow), Some(8));
    assert_eq!(LedEffect::Breathing.speed_byte(SpeedLevel::Fast), Some(3));
    assert_eq!(LedEffect::Gradient.speed_byte(SpeedLevel::Slow), Some(10));
    assert_eq!(LedEffect::Flow.speed_byte(SpeedLevel::Fast), Some(2));

    // 0x0C only in Smart / Expert.
    assert!(LedEffect::SmartControl.available_in_mode(RunMode::Smart));
    assert!(LedEffect::SmartControl.available_in_mode(RunMode::Expert));
    assert!(!LedEffect::SmartControl.available_in_mode(RunMode::Fixed));
    assert!(!LedEffect::SmartControl.available_in_mode(RunMode::Custom));
    assert!(LedEffect::Flow.available_in_mode(RunMode::Fixed));

    // Rhythm colour modes.
    assert!(LedEffect::Rhythm.supports_color_mode());
    assert!(!LedEffect::Flow.supports_color_mode());
    assert_eq!(RhythmColorMode::from_code(1), Some(RhythmColorMode::Single));
    assert_eq!(RhythmColorMode::from_code(2), Some(RhythmColorMode::Colorful));
    assert_eq!(RhythmColorMode::from_code(0), None);
    assert_eq!(RhythmColorMode::Single.name_zh(), "单色");
    assert_eq!(RhythmColorMode::Colorful.name_zh(), "炫彩");

    // Default palettes.
    assert_eq!(LedEffect::Gradient.default_colors().len(), 8);
    assert_eq!(LedEffect::MultiColorRotation.default_colors(), &DEFAULT_PALETTE_3);
    assert_eq!(LedEffect::AlwaysOn.default_colors(), &[[0xFF, 0xFF, 0xFF]]);
    assert_eq!(LedEffect::Rhythm.default_colors().len(), 8);
    assert_eq!(DEFAULT_PALETTE_8[0], [0xFF, 0x00, 0x00]);
    assert_eq!(DEFAULT_PALETTE_8[7], [0xFF, 0x00, 0x80]);
    assert_eq!(LedEffect::MultiColorRotation.legacy_max_colors(), Some(3));
}

#[test]
fn custom_curve_validation_and_sampling() {
    assert_eq!(CustomCurve::TEMPS_C, [-12, -9, -6, -3, 0, 3, 6, 9, 12]);
    let curve = CustomCurve::new([5, 5, 5, 6, 7, 8, 8, 8, 8]).unwrap();
    assert_eq!(curve.levels(), &[5, 5, 5, 6, 7, 8, 8, 8, 8]);
    assert_eq!(curve.sample_level(-20.0), 5);
    assert_eq!(curve.sample_level(12.0), 8);
    assert_eq!(curve.sample_level(0.0), 7);
    assert_eq!(curve.sample_level(30.0), 8);
    // Midpoint between -3 (6) and 0 (7).
    assert_eq!(curve.sample_level(-1.5), 7);
    assert_eq!(curve.level_at(8), Some(8));
    assert_eq!(curve.level_at(9), None);

    assert!(CustomCurve::new([0, 1, 1, 1, 1, 1, 1, 1, 1]).is_err());
    assert!(CustomCurve::new([9, 1, 1, 1, 1, 1, 1, 1, 1]).is_err());
    assert!(CustomCurve::from_slice(&[1, 1, 1]).is_err());
    assert!(CustomCurve::from_slice(&[1, 1, 1, 1, 1, 1, 1, 1, 1]).is_ok());

    let mut edited = curve;
    edited.set_level(0, 1).unwrap();
    assert_eq!(edited.levels()[0], 1);
    // `set_level` keeps the curve invariants: out-of-range levels/indices fail.
    assert!(edited.set_level(0, 0).is_err());
    assert!(edited.set_level(0, 9).is_err());
    assert!(edited.set_level(9, 5).is_err());
    assert_eq!(edited.levels()[0], 1);
}

#[test]
fn handshake_reply_parses_uuid_and_mac() {
    let notification = parse_notification(&SAMPLE_HANDSHAKE_REPLY).unwrap();
    match notification {
        Notification::Handshake(h) => {
            assert_eq!(h.product_id, [0x19, 0x30, 0xF0, 0xF1, 0xF2, 0xF3, 0xF4]);
            assert_eq!(h.uuid, "2548240241242243244856851");
            assert_eq!(h.uuid, SAMPLE_UUID);
            assert_eq!(&h.uuid_bytes[..], &SAMPLE_HANDSHAKE_REPLY[2..12]);
            assert_eq!(h.mac, "02:11:22:33:44:55");
            assert_eq!(h.mac, SAMPLE_MAC);
        }
        other => panic!("expected handshake, got {other:?}"),
    }
    // Direct parser too.
    let h = parse_handshake_reply(&SAMPLE_HANDSHAKE_REPLY).unwrap();
    assert_eq!(h.uuid, SAMPLE_UUID);
    assert_eq!(h.mac, SAMPLE_MAC);
    assert!(parse_handshake_reply(&SAMPLE_HANDSHAKE_REPLY[..14]).is_err());
    let mut wrong = SAMPLE_HANDSHAKE_REPLY;
    wrong[1] = 0xA1;
    assert!(parse_handshake_reply(&wrong).is_err());
}

#[test]
fn mac_curve_shutdown_52_and_firmware_parsing_ignore_tail_residue() {
    // 0x24 reply with 13 bytes of junk residue after the 7 valid bytes.
    let mut mac_frame = [0xAAu8; 20];
    mac_frame[..7].copy_from_slice(&[0x24, 0x55, 0x44, 0x33, 0x22, 0x11, 0x02]);
    assert_eq!(parse_mac_reply(&mac_frame).unwrap(), SAMPLE_MAC);
    assert_eq!(
        parse_notification(&mac_frame).unwrap(),
        Notification::Mac(SAMPLE_MAC.to_string())
    );
    assert!(parse_mac_reply(&mac_frame[..6]).is_err());

    // 0x22 04 curve reply: 11 valid bytes, 9 bytes of junk residue (0xFF etc).
    let mut curve_frame = [0xFFu8; 20];
    curve_frame[..11].copy_from_slice(&[
        0x22, 0x04, 0x05, 0x05, 0x05, 0x06, 0x07, 0x08, 0x08, 0x08, 0x08,
    ]);
    let curve = parse_curve_reply(&curve_frame).unwrap();
    assert_eq!(curve.levels(), &[5, 5, 5, 6, 7, 8, 8, 8, 8]);
    assert!(matches!(
        parse_notification(&curve_frame).unwrap(),
        Notification::Curve(c) if c == curve
    ));
    // Residual 0xFF bytes must not be parsed as levels.
    let mut bad_curve = curve_frame;
    bad_curve[2] = 0;
    assert!(parse_curve_reply(&bad_curve).is_err());

    // 0x61 timed shutdown reply: 5 valid bytes, junk tail.
    let mut shutdown = [0xEEu8; 20];
    shutdown[..5].copy_from_slice(&[0x61, 0x00, 0x01, 0x00, 0x3E]);
    let s = parse_timed_shutdown_reply(&shutdown).unwrap();
    assert_eq!(s, TimedShutdown::new(false, true, 62));
    assert_eq!(s.hours_minutes(), (1, 2));
    assert_eq!(
        parse_notification(&shutdown).unwrap(),
        Notification::TimedShutdown(s)
    );
    let mut shutdown_repeat = [0u8; 20];
    shutdown_repeat[..5].copy_from_slice(&[0x61, 0x01, 0x01, 0x05, 0x9F]);
    assert_eq!(
        parse_timed_shutdown_reply(&shutdown_repeat).unwrap(),
        TimedShutdown::new(true, true, 1439)
    );
    let mut shutdown_off = [0xFFu8; 20];
    shutdown_off[..5].copy_from_slice(&[0x61, 0x00, 0x00, 0x00, 0x00]);
    assert_eq!(
        parse_timed_shutdown_reply(&shutdown_off).unwrap(),
        TimedShutdown::new(false, false, 0)
    );
    assert!(parse_timed_shutdown_reply(&shutdown[..4]).is_err());

    // 0x52 experimental reply: value[2] == 230 && value[3] == 57 means on.
    let mut exp_on = [0x00u8; 20];
    exp_on[..4].copy_from_slice(&[0x52, 0x00, 0xE6, 0x39]);
    let state = parse_experimental_reply(&exp_on).unwrap();
    assert_eq!(state.value, 230);
    assert_eq!(state.wind_hundreds, 57);
    assert!(state.enabled);
    exp_on[3] = 0x38;
    assert!(!parse_experimental_reply(&exp_on).unwrap().enabled);

    // Firmware ASCII push "0.3.0" + NUL + residual.
    let mut firmware = [0x77u8; 20];
    firmware[..6].copy_from_slice(&[0x30, 0x2E, 0x33, 0x2E, 0x30, 0x00]);
    assert_eq!(parse_firmware_push(&firmware), Some("0.3.0".to_string()));
    assert_eq!(
        parse_notification(&firmware).unwrap(),
        Notification::Firmware("0.3.0".to_string())
    );
    assert_eq!(parse_firmware_push(&firmware[..5]), None);
    let mut non_text = firmware;
    non_text[0] = 0xFF;
    assert_eq!(parse_firmware_push(&non_text), None);
    assert_eq!(parse_notification(&non_text).unwrap(), Notification::Unknown);
}

#[test]
fn temp_history_frames_and_accumulator() {
    // 0x41 announces 180 samples encoded via [1]*100 + [2] = 1*100 + 80.
    let mut len_frame = [0x00u8; 20];
    len_frame[..3].copy_from_slice(&[0x41, 0x01, 0x50]);
    assert_eq!(parse_temp_len(&len_frame).unwrap(), 180);
    assert_eq!(
        parse_notification(&len_frame).unwrap(),
        Notification::TempHistoryLen(180)
    );

    // 0x40 page with signed samples (negative values are two's complement).
    let mut page_frame = [0xAAu8; 20];
    page_frame[0] = 0x40;
    page_frame[1] = 0x02;
    for i in 0..18 {
        page_frame[2 + i] = (i as i8 - 5) as u8;
    }
    let page = parse_temp_page(&page_frame).unwrap();
    assert_eq!(page.page, 2);
    assert_eq!(page.samples[0], -5);
    assert_eq!(page.samples[5], 0);
    assert_eq!(page.samples[17], 12);
    assert!(parse_temp_page(&page_frame[..19]).is_err());

    // 0x42 done.
    let mut done = [0u8; 20];
    done[0] = 0x42;
    parse_temp_done(&done).unwrap();
    assert_eq!(parse_notification(&done).unwrap(), Notification::TempHistoryDone);

    let mut history = TempHistory::new();
    history.set_expected(180);
    assert_eq!(history.received_count(), 0);
    // Fill 10 pages of 18 samples.
    for p in 0..10u8 {
        let mut samples = [0i8; 18];
        for (i, s) in samples.iter_mut().enumerate() {
            *s = (p as i8) * 10 + i as i8 - 30;
        }
        history
            .apply_page(p, &samples)
            .unwrap_or_else(|e| panic!("page {p}: {e}"));
    }
    history.mark_complete();
    assert!(history.complete);
    assert_eq!(history.received_count(), 180);
    assert_eq!(history.values().len(), 180);
    assert_eq!(history.values()[0], -30);
    assert_eq!(history.values()[18], -20);
    assert_eq!(history.last_n(3).len(), 3);
    // Out-of-range page overflows declared count.
    assert!(history.apply_page(10, &[0i8; 18]).is_err());
    assert!(history.apply_page(0, &[0i8; 19]).is_err());
}

#[test]
fn timed_shutdown_struct() {
    let t = TimedShutdown::new(true, true, 1439);
    assert_eq!(t.hours_minutes(), (23, 59));
    let t = TimedShutdown::new(false, false, 62);
    assert_eq!(t.hours_minutes(), (1, 2));
}
