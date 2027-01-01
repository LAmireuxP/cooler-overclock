//! Encoder tests, captured-frame whitelist tests and rejection tests.

use b9x_protocol::*;

const SAMPLE_STATUS: [u8; 20] = [
    0x13, 0x00, 0x02, 0x91, 0x28, 0x00, 0x06, 0x08, 0x04, 0x2A, 0x2D, 0xC9, 0x25, 0x32, 0xFF, 0x0C,
    0x01, 0x03, 0x00, 0x00,
];

fn bytes(s: &str) -> Vec<u8> {
    s.split_whitespace()
        .map(|h| u8::from_str_radix(h, 16).expect("hex byte"))
        .collect()
}

fn frame(s: &str) -> Frame {
    Frame::parse(bytes(s)).unwrap_or_else(|e| panic!("frame should be valid: {s}: {e}"))
}

fn assert_same(actual: &[u8], expected: &str) {
    assert_eq!(hex(actual), expected);
}

#[test]
fn captured_preset_frames_are_byte_exact() {
    assert_same(encode_smart_preset(SmartPreset::Silent).as_slice(), "20 00 91 28 00 06 91 28 00");
    assert_same(encode_smart_preset(SmartPreset::Max).as_slice(), "20 00 af 37 00 00 af 37 00");
    assert_same(
        encode_fixed_preset(FixedPreset::EnergySaving).as_slice(),
        "20 01 91 28 00 00 91 28 00",
    );
    assert_same(encode_fixed_preset(FixedPreset::Strong).as_slice(), "20 01 9b 2d 00 00 9b 2d 00");
    assert_same(encode_fixed_preset(FixedPreset::Max).as_slice(), "20 01 af 39 00 00 af 39 00");
}

#[test]
fn mode_switch_and_expert_frames() {
    assert_same(encode_mode_switch(RunMode::Smart).as_slice(), "20 00 00 00 00 06 00 00 00");
    assert_same(encode_mode_switch(RunMode::Fixed).as_slice(), "20 01 00 00 00 00 00 00 00");
    assert_same(encode_mode_switch(RunMode::Custom).as_slice(), "20 04 00 00 00 00 00 00 00 00 00");
    assert_same(encode_mode_switch(RunMode::Expert).as_slice(), "20 03 00 00 00 00 00 00 00");

    assert_same(&encode_expert(5, 4500).unwrap(), "20 03 b8 2d 00 05 00 00 00");
    assert_same(&encode_expert(0, 4000).unwrap(), "20 03 b8 28 00 00 00 00 00");
    assert_same(&encode_expert(20, 5500).unwrap(), "20 03 b8 37 00 14 00 00 00");
    assert!(encode_expert(21, 4500).is_err());
    assert!(encode_expert(5, 3999).is_err());
    assert!(encode_expert(5, 5501).is_err());
    assert_same(&encode_expert_full(5, 4500, 0xAA).unwrap(), "20 03 aa 2d 00 05 00 00 00");
    assert!(Frame::parse(bytes("20 03 aa 2d 00 05 00 00 00")).is_ok());
}

#[test]
fn custom_curve_encode_and_query() {
    let curve = CustomCurve::new([5, 5, 5, 6, 7, 8, 8, 8, 8]).unwrap();
    assert_same(&encode_custom_curve(&curve), "20 04 05 05 05 06 07 08 08 08 08");
    let curve2 = CustomCurve::new([1, 2, 3, 4, 5, 6, 7, 8, 1]).unwrap();
    assert_same(&encode_custom_curve(&curve2), "20 04 01 02 03 04 05 06 07 08 01");
    assert_same(&encode_query_curve(), "22 04");
    assert_same(&encode_query_mac(), "24 00");
    assert_same(&encode_query_shutdown(), "61");
    assert_same(&encode_query_temp_history(), "40 00");
    assert_same(&encode_query_experimental(), "52 00");
    assert_same(&encode_handshake(), "a5 a0 00 00");
}

#[test]
fn quick_switch_frames() {
    assert_same(&encode_quick_switch(RunMode::Smart).unwrap(), "21 00");
    assert_same(&encode_quick_switch(RunMode::Fixed).unwrap(), "21 01");
    assert_same(&encode_quick_switch(RunMode::Custom).unwrap(), "21 04");
    assert!(encode_quick_switch(RunMode::Expert).is_err());
    assert!(encode_quick_switch(RunMode::Overclock).is_err());
    assert!(Frame::parse(bytes("21 03")).is_err());
}

#[test]
fn overclock_requires_30w_when_enabling() {
    assert_same(&encode_overclock(true, PowerTier::W30).unwrap(), "26 01 00 00");
    assert_same(&encode_overclock(false, PowerTier::W30).unwrap(), "26 00 00 00");
    assert_same(&encode_overclock(false, PowerTier::W10).unwrap(), "26 00 00 00");
    assert!(encode_overclock(true, PowerTier::W10).is_err());
    assert!(encode_overclock(true, PowerTier::W20).is_err());
}

#[test]
fn light_frames() {
    assert_same(&encode_light(true), "10 ff");
    assert_same(&encode_light(false), "10 00");
    assert!(Frame::parse(bytes("10 01")).is_err());
    assert!(Frame::parse(bytes("10 ff 04 05 ff 00 00")).is_err());
    assert!(Frame::parse(bytes("10")).is_err());
}

#[test]
fn timed_shutdown_frames() {
    assert_same(&encode_timed_shutdown(false, true, 62).unwrap(), "60 00 01 00 3e");
    assert_same(&encode_timed_shutdown(true, true, 62).unwrap(), "60 01 01 00 3e");
    assert_same(&encode_timed_shutdown(true, false, 62).unwrap(), "60 01 00 00 3e");
    assert_same(&encode_timed_shutdown(true, false, 0).unwrap(), "60 01 00 00 00");
    assert_same(&encode_timed_shutdown(false, true, 1439).unwrap(), "60 00 01 05 9f");
    assert_same(&encode_timed_shutdown(false, true, 256).unwrap(), "60 00 01 01 00");
    assert!(encode_timed_shutdown(false, true, 0).is_err());
    assert!(encode_timed_shutdown(false, true, 1440).is_err());
    assert!(Frame::parse(bytes("60 02 01 00 3e")).is_err());
    assert!(Frame::parse(bytes("60 00 01 00")).is_err());
}

#[test]
fn led_select_frames_match_captures() {
    let expected: [(LedEffect, &str); 11] = [
        (LedEffect::SmartControl, "50 0c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 5c"),
        (LedEffect::Flow, "50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53"),
        (LedEffect::Gradient, "50 06 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 56"),
        (LedEffect::Breathing, "50 05 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 55"),
        (LedEffect::Cutover, "50 04 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 54"),
        (LedEffect::AlwaysOn, "50 0b 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 5b"),
        (LedEffect::MultiColorRotation, "50 10 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 60"),
        (LedEffect::Pulsating, "50 11 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 61"),
        (LedEffect::Rhythm, "50 13 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 63"),
        (LedEffect::Cyberpunk, "50 14 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 64"),
        (LedEffect::Collision, "50 15 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 65"),
    ];
    for (effect, exp) in expected {
        assert_same(&encode_led_select(effect), exp);
    }
}

#[test]
fn led_single_frame_encoding_matches_captures() {
    // Breathing, fast (3), 2 colours, brightness 100.
    let cfg = LedConfig::new(
        LedEffect::Breathing,
        3,
        vec![[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]],
        100,
        0,
    )
    .unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_eq!(frames.len(), 1);
    assert_same(
        &frames[0],
        "50 05 03 02 01 ff 00 00 ff 6a 00 00 00 00 00 00 00 64 00 27",
    );
    assert_eq!(checksum(&frames[0][..19]), frames[0][19]);

    // Always on, white.
    let cfg = LedConfig::new(LedEffect::AlwaysOn, 0, vec![[0xFF, 0xFF, 0xFF]], 100, 0).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_eq!(frames.len(), 1);
    assert_same(
        &frames[0],
        "50 0b 00 01 01 ff ff ff 00 00 00 00 00 00 00 00 00 64 00 be",
    );

    // Flow (fixed 1 colour), slow = 6, brightness 61.
    let cfg = LedConfig::new(LedEffect::Flow, 6, vec![[0xFF, 0x00, 0x00]], 0x3D, 0).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_same(
        &frames[0],
        "50 03 06 01 01 ff 00 00 00 00 00 00 00 00 00 00 00 3d 00 97",
    );

    // Rhythm single colour mode (1) and colourful mode (2).
    let cfg = LedConfig::new(LedEffect::Rhythm, 0, vec![[0x00, 0xFF, 0xFF]], 100, 1).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_same(
        &frames[0],
        "50 13 00 01 01 00 ff ff 00 00 00 00 00 00 00 00 00 64 01 c8",
    );
    let cfg = LedConfig::new(LedEffect::Rhythm, 0, vec![[0x00, 0xFF, 0xFF]], 100, 2).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_same(
        &frames[0],
        "50 13 00 01 01 00 ff ff 00 00 00 00 00 00 00 00 00 64 02 c9",
    );
}

#[test]
fn led_two_frame_encoding_matches_captures_and_checksum_rule() {
    // Cutover, fast (3), 8 palette colours, brightness 100.
    let cfg = LedConfig::new(LedEffect::Cutover, 3, DEFAULT_PALETTE_8.to_vec(), 100, 0).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_eq!(frames.len(), 2);
    assert_same(
        &frames[0],
        "50 04 03 08 01 ff 00 00 ff 6a 00 ff ff 00 00 ff 00 64 00 29",
    );
    assert_same(
        &frames[1],
        "50 04 03 08 02 00 ff ff 00 00 ff 9a 00 ff ff 00 80 64 00 da",
    );
    for f in &frames {
        assert_eq!(f.len(), 20);
        let sum = f[..19].iter().fold(0u8, |a, &b| a.wrapping_add(b));
        assert_eq!(f[19], sum, "frame checksum must equal sum(0..18) & 0xFF");
        assert!(verify_led_checksum(f));
    }
    // Both frames carry the same effect/speed/ncolors/brightness/color_mode and pkt 1 then 2.
    assert_eq!(&frames[0][1..4], &frames[1][1..4]);
    assert_eq!(frames[0][17], frames[1][17]);
    assert_eq!(frames[0][18], frames[1][18]);
    assert_eq!((frames[0][4], frames[1][4]), (1, 2));

    // 5 colours: second frame carries exactly one colour and zero padding.
    let cfg = LedConfig::new(
        LedEffect::Collision,
        5,
        vec![
            [1, 2, 3],
            [4, 5, 6],
            [7, 8, 9],
            [10, 11, 12],
            [13, 14, 15],
        ],
        50,
        0,
    )
    .unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_eq!(frames.len(), 2);
    assert_eq!(&frames[1][5..8], &[13, 14, 15]);
    assert!(frames[1][8..17].iter().all(|&b| b == 0));
    assert_eq!(frames[1][3], 5);
    assert_eq!(checksum(&frames[1][..19]), frames[1][19]);

    // Select sequence: write then immediate read-back.
    let seq = encode_led_select_sequence(LedEffect::Flow);
    assert_eq!(seq.len(), 2);
    assert_same(&seq[0], "50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53");
    assert_same(&seq[1], "51 03");

    let seq = encode_led_write_sequence(&cfg).unwrap();
    assert_eq!(seq.len(), 3);
    assert_eq!(seq[2].as_slice(), &[0x51, LedEffect::Collision.code()]);
}

#[test]
fn led_validation_rejects_bad_configs() {
    // SmartControl / Cyberpunk cannot be written with a full config frame.
    let mut cfg = LedConfig::default_for(LedEffect::SmartControl);
    cfg.brightness = 100;
    assert!(encode_led_config(&cfg).is_err());
    let cfg = LedConfig::default_for(LedEffect::Cyberpunk);
    assert!(encode_led_config(&cfg).is_err());

    // Colour count bounds.
    assert!(LedConfig::new(LedEffect::Breathing, 5, vec![[1, 2, 3]], 100, 0).is_err());
    assert!(LedConfig::new(
        LedEffect::Breathing,
        5,
        vec![[0, 0, 0]; 9],
        100,
        0
    )
    .is_err());
    assert!(LedConfig::new(LedEffect::Pulsating, 0, vec![[1, 2, 3]], 100, 0).is_err());
    assert!(LedConfig::new(LedEffect::AlwaysOn, 0, vec![[1, 2, 3], [4, 5, 6]], 100, 0).is_err());
    assert!(LedConfig::new(LedEffect::Rhythm, 0, vec![[1, 2, 3], [4, 5, 6]], 100, 1).is_err());

    // Speed rules.
    assert!(LedConfig::new(LedEffect::Gradient, 0, vec![[1, 2, 3], [4, 5, 6]], 100, 0).is_err());
    assert!(LedConfig::new(LedEffect::Gradient, 9, vec![[1, 2, 3], [4, 5, 6]], 100, 0).is_err());
    assert!(LedConfig::new(LedEffect::AlwaysOn, 5, vec![[1, 2, 3]], 100, 0).is_err());

    // Brightness 20..=100.
    assert!(LedConfig::new(LedEffect::AlwaysOn, 0, vec![[1, 2, 3]], 19, 0).is_err());
    assert!(LedConfig::new(LedEffect::AlwaysOn, 0, vec![[1, 2, 3]], 101, 0).is_err());
    assert!(LedConfig::new(LedEffect::AlwaysOn, 0, vec![[1, 2, 3]], 20, 0).is_ok());

    // Rhythm colour mode 1/2, others 0.
    assert!(LedConfig::new(LedEffect::Rhythm, 0, vec![[1, 2, 3]], 100, 0).is_err());
    assert!(LedConfig::new(LedEffect::Rhythm, 0, vec![[1, 2, 3]], 100, 3).is_err());
    assert!(LedConfig::new(LedEffect::AlwaysOn, 0, vec![[1, 2, 3]], 100, 1).is_err());
}

#[test]
fn raw_frame_parse_rejects_bad_led_bytes() {
    // Bad checksum on an otherwise valid select frame.
    assert!(Frame::parse(bytes(
        "50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 54"
    ))
    .is_err());
    // Wrong length.
    assert!(Frame::parse(bytes("50 03 00 00")).is_err());
    // Unknown effect.
    assert!(Frame::parse(bytes(
        "50 02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 52"
    ))
    .is_err());
    // Full frame for select-only effect 0x0c with valid checksum.
    let mut f = [0u8; 20];
    f[0] = 0x50;
    f[1] = 0x0C;
    f[2] = 0;
    f[3] = 8;
    f[4] = 1;
    f[5] = 0xFF;
    f[17] = 100;
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_err());
    // Unused colour slot non-zero (with valid checksum).
    let mut f = [0u8; 20];
    f[0] = 0x50;
    f[1] = LedEffect::AlwaysOn.code();
    f[2] = 0;
    f[3] = 1;
    f[4] = 1;
    f[5] = 0xFF;
    f[6] = 0xFF;
    f[7] = 0xFF;
    f[8] = 0x01; // unused slot must be zero
    f[17] = 100;
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_err());
    // Brightness 19 with valid checksum.
    let mut f = [0u8; 20];
    f[0] = 0x50;
    f[1] = LedEffect::AlwaysOn.code();
    f[3] = 1;
    f[4] = 1;
    f[17] = 19;
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_err());
    // pkt 2 when only one frame is needed.
    let mut f = [0u8; 20];
    f[0] = 0x50;
    f[1] = LedEffect::Breathing.code();
    f[2] = 5;
    f[3] = 2;
    f[4] = 2;
    f[17] = 100;
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_err());
}

#[test]
fn captured_official_writes_are_accepted_by_the_whitelist() {
    // Distinct writes captured from the official app (official capture samples).
    let captured = [
        "10 00",
        "10 ff",
        "20 00 00 00 00 00 00 00 00",
        "20 00 00 00 00 06 00 00 00",
        "20 00 91 28 00 06 91 28 00",
        "20 00 af 37 00 00 af 37 00",
        "20 01 00 00 00 00 00 00 00",
        "20 01 00 00 00 06 00 00 00",
        "20 01 91 28 00 00 91 28 00",
        "20 01 9b 2d 00 00 9b 2d 00",
        "20 01 af 39 00 00 af 39 00",
        "20 04 00 00 00 00 00 00 00 00 00",
        "20 04 01 01 01 01 01 01 01 01 01",
        "20 04 01 02 03 04 05 06 07 08 08",
        "20 04 05 05 05 06 07 08 08 08 08",
        "20 04 08 08 08 08 08 08 08 08 08",
        "21 00",
        "21 01",
        "21 04",
        "22 04",
        "24 00",
        "26 00 00 00",
        "26 01 00 00",
        "50 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 53",
        "50 03 02 01 01 ff 00 00 00 00 00 00 00 00 00 00 00 3d 00 93",
        "50 04 03 08 01 ff 00 00 ff 6a 00 ff ff 00 00 ff 00 64 00 29",
        "50 04 03 08 02 00 ff ff 00 00 ff 9a 00 ff ff 00 80 64 00 da",
        "50 05 03 02 01 ff 00 00 ff 6a 00 00 00 00 00 00 00 64 00 27",
        "50 06 0a 08 01 ff 00 00 ff 6a 00 ff ff 00 00 ff 00 64 00 32",
        "50 06 0a 08 02 00 ff ff 00 00 ff 9a 00 ff ff 00 08 64 00 6b",
        "50 0b 00 01 01 ff e0 9d 00 00 00 00 00 00 00 00 00 64 00 3d",
        "50 0b 00 01 01 ff ff ff 00 00 00 00 00 00 00 00 00 64 00 be",
        "50 0c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 5c",
        "50 10 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 60",
        "50 10 08 03 01 ff 00 00 00 ff 00 ff ff ff 00 00 00 64 00 cb",
        "50 11 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 61",
        "50 13 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 63",
        "50 13 00 01 01 00 ff ff 00 00 00 00 00 00 00 00 00 64 01 c8",
        "50 13 00 01 01 00 ff ff 00 00 00 00 00 00 00 00 00 64 02 c9",
        "50 14 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 64",
        "50 15 08 08 01 ff 00 00 ff 6a 00 ff ff 00 00 ff 00 64 00 3f",
        "50 15 08 08 02 00 ff ff 00 00 ff 9a 00 ff ff 00 80 64 00 f0",
        "51 00",
        "51 03",
        "51 04",
        "51 05",
        "51 06",
        "51 0b",
        "51 0c",
        "51 10",
        "51 11",
        "51 13",
        "51 14",
        "51 15",
        "52 00",
        "60 00 01 00 3e",
        "60 01 00 00 3e",
        "60 01 01 00 3e",
        "61",
        "a5 a0 00 00",
        "40 00",
        // Official APK offTempProtect cold-protection switch (B6+ models).
        "32 00 00",
        "32 00 01",
    ];
    for line in captured {
        let parsed = Frame::parse(bytes(line));
        assert!(parsed.is_ok(), "captured frame rejected: {line}: {parsed:?}");
    }
}

#[test]
fn forbidden_and_unknown_opcodes_are_rejected() {
    let dangerous = [
        "ff 0a",       // reset flash
        "ff",          // unknown
        "25 01",       // legacy fan on/off
        "25 00",
        "30 01",       // write device id
        "33 91 9b af 28 2d 39", // set max limits
        "34 00 00 00 00 00 00 00",
        "11 01",       // legacy fan level
        "12 5c",       // legacy cold level
        "13",          // open read notification (device pushes anyway)
        "00",
        "01 02 03",
        "7f",
        "",
    ];
    for line in dangerous {
        let raw = bytes(line);
        let res = Frame::parse(&raw);
        assert!(res.is_err(), "frame must be rejected: {line}");
        assert!(matches!(res, Err(CodecError::UnsafeFrame(_))), "expected UnsafeFrame for {line}: {res:?}");
    }
    // 0x26 is whitelisted only as the exact 4-byte Anti-freeze frame; short forms
    // (which collide with the legacy 2-byte offOnCold command) are rejected.
    for line in ["26 01", "26 00", "26 01 00", "26 01 00 00 00"] {
        let res = Frame::parse(bytes(line));
        assert!(res.is_err(), "frame must be rejected: {line}");
        assert!(matches!(res, Err(CodecError::InvalidValue(_))), "expected InvalidValue for {line}: {res:?}");
    }
    assert!(is_forbidden_opcode(0xFF));
    assert!(is_forbidden_opcode(0x33));
    assert!(is_forbidden_opcode(0x13));
    assert!(!is_forbidden_opcode(0x20));
    assert!(!is_forbidden_opcode(0x32));
    assert!(is_safe_opcode(0x26));
    assert!(is_safe_opcode(0x32));
    assert!(is_safe_opcode(0xA5));
    assert!(!is_safe_opcode(0x11));
    for op in SAFE_OPCODES {
        assert!(is_safe_opcode(op));
    }
}

#[test]
fn cold_protection_frame_is_exactly_32_00_00_or_01() {
    assert_same(&encode_cold_protection(false), "32 00 00");
    assert_same(&encode_cold_protection(true), "32 00 01");
    assert!(Frame::parse(bytes("32 00 00")).is_ok());
    assert!(Frame::parse(bytes("32 00 01")).is_ok());
    assert!(Frame::parse(bytes("32 00 00")).unwrap().as_slice() == encode_cold_protection(false).as_slice());
    assert!(Frame::parse(bytes("32 00 01")).unwrap().as_slice() == encode_cold_protection(true).as_slice());

    for line in [
        "32 01 00",    // over-heat protection cannot be disabled
        "32 01 01",
        "32 02 00",
        "32 00 02",    // value must be 0 or 1
        "32 00 ff",
        "32 00",       // truncated
        "32",          // truncated
        "32 00 00 00", // too long
    ] {
        assert!(Frame::parse(bytes(line)).is_err(), "32 frame must be rejected: {line}");
    }
}

#[test]
fn invalid_values_of_allowed_opcodes_are_rejected() {
    let invalid = [
        "20 05 00 00 00 00 00 00 00",       // mode 5
        "20 04 00 00 00 00 00 00 00",       // mode 4 needs 11 bytes
        "20 04 00 01 01 01 01 01 01 01 01", // mixed zeros/levels
        "20 04 01 01 01 01 01 01 01 01 09", // level 9
        "20 00 91 28 00 07 91 28 00",       // Smart target 7
        "20 00 91 28 00 06 91 28 64",       // wind low byte 100
        "20 00 8d 27 00 06 91 28 00",       // wind 3900 too low
        "20 03 b8 28 00 15 00 00 00",       // expert target 21
        "20 00",                            // truncated
        "21 02",
        "21 03",
        "21",
        "22 00",
        "22 04 00",
        "24 01",
        "24",
        "40 01",
        "51 02",
        "51",
        "52 01",
        "52 01 e6",
        "52 01 e6 3a", // 58 > 57
        "32 01 00",    // over-heat protection must never be sent
        "32 01 01",
        "32 00 02",    // value must be 0/1
        "32 00 03",
        "32 00",
        "32",
        "32 00 00 00",
        "32 02 01",
        "32 ff 00",
        "60 00 01 00 00",
        "60 00 01 05 a0", // 1440
        "60 02 01 00 3e",
        "60 00 02 00 3e",
        "61 00",
        "a5 a0 00 01",
        "a5 a0 00",
        "a5 a0 01 00",
    ];
    for line in invalid {
        let res = Frame::parse(bytes(line));
        assert!(res.is_err(), "frame must be rejected: {line}");
    }
    // Check the 0x20 valid wind edge 4058 wasn't accidentally invalid.
    assert!(Frame::parse(bytes("20 00 91 28 3a 06 91 28 00")).is_ok());
    // 0x52 set with 5700 RPM byte is valid.
    assert!(Frame::parse(bytes("52 01 e6 39")).is_ok());
    assert!(Frame::parse(bytes("52 01 00 00")).is_ok());
}

#[test]
fn init_sequence_order_matches_protocol() {
    let seq = encode_init_sequence();
    let got: Vec<String> = seq.iter().map(|f| hex(f.as_slice())).collect();
    assert_eq!(
        got,
        vec![
            "a5 a0 00 00".to_string(),
            "51 00".to_string(),
            "22 04".to_string(),
            "24 00".to_string(),
            "61".to_string(),
        ]
    );
}

#[test]
fn notification_parser_dispatches_all_types() {
    // Single-frame 0x51 response built exactly like the device does ([18] = 1 in reply).
    let cfg = LedConfig::new(
        LedEffect::Breathing,
        3,
        vec![[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]],
        100,
        0,
    )
    .unwrap();
    let reply = led_reply_frames(&cfg);
    assert_eq!(reply.len(), 1);
    assert_eq!(reply[0][18], 1);
    assert_eq!(reply[0][19], 0);
    match parse_notification(&reply[0]).unwrap() {
        Notification::LedFrame(part) => {
            assert_eq!(part.effect, LedEffect::Breathing);
            assert_eq!(part.speed, 3);
            assert_eq!(part.ncolors, 2);
            assert_eq!(part.pkt, 1);
            assert_eq!(part.colors, vec![[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]]);
            assert_eq!(part.brightness, 100);
            // `[18]` is only defined for Rhythm; non-Rhythm replies normalize it to 0.
            assert_eq!(part.color_mode, 0);
        }
        other => panic!("expected LED frame, got {other:?}"),
    }
    // A truncated 0x40 notification is not a valid history page.
    assert!(parse_notification(frame("40 00").as_slice()).is_err());
    // 0x13 through dispatcher.
    assert!(matches!(
        parse_notification(&SAMPLE_STATUS).unwrap(),
        Notification::Status(s) if s == parse_status(&SAMPLE_STATUS).unwrap()
    ));
}

#[test]
fn led_select_style_replies_are_tolerated_for_builtin_effects() {
    // Firmware select-style echo: 51 14 with ncolors=0, pkt=0, brightness=0.
    let echo = bytes("51 14 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00");
    let part = parse_led_frame(&echo).unwrap();
    assert_eq!(part.effect, LedEffect::Cyberpunk);
    assert_eq!(part.speed, 0);
    assert_eq!(part.ncolors, 0);
    assert_eq!(part.pkt, 0);
    assert!(part.colors.is_empty());
    assert_eq!(part.brightness, 0);
    assert_eq!(part.color_mode, 0);

    let mut re = LedReassembler::new();
    let cfg = re.push(&echo).unwrap().unwrap();
    assert_eq!(cfg.effect, LedEffect::Cyberpunk);
    assert!(cfg.colors.is_empty());
    assert_eq!(cfg.brightness, 0);
    assert!(!re.has_pending());

    // pkt == 0 is normalized to 1 and brightness == 0 is allowed for select-only
    // effects (Smart Control 0x0C) that still carry colours in the reply.
    let mut f = [0u8; 20];
    f[0] = 0x51;
    f[1] = LedEffect::SmartControl.code();
    f[3] = 1;
    f[4] = 0; // pkt omitted
    f[5] = 0x12;
    f[6] = 0x34;
    f[7] = 0x56;
    f[17] = 0; // brightness omitted
    f[18] = 1;
    let part = parse_led_frame(&f).unwrap();
    assert_eq!(part.pkt, 1);
    assert_eq!(part.colors, vec![[0x12, 0x34, 0x56]]);
    assert_eq!(part.brightness, 0);

    // Full-config effects keep the strict checks.
    let mut bad = [0u8; 20];
    bad[0] = 0x51;
    bad[1] = LedEffect::Breathing.code();
    bad[2] = 5;
    bad[3] = 0; // ncolors == 0 is invalid for a configurable effect
    bad[4] = 0;
    bad[17] = 0;
    assert!(parse_led_frame(&bad).is_err());

    // Cyberpunk demo default palette is neon cyan / magenta / purple.
    assert_eq!(
        LedConfig::default_for(LedEffect::Cyberpunk).colors,
        vec![[0x00, 0xE5, 0xFF], [0xFF, 0x2E, 0x97], [0x7A, 0x5C, 0xFF]]
    );
}

/// Specification of a raw 20-byte `0x51` reply frame as the device pushes it.
struct LedReply<'a> {
    effect: LedEffect,
    speed: u8,
    ncolors: u8,
    pkt: u8,
    colors: &'a [Rgb],
    brightness: u8,
    color_mode: u8,
    tail: u8,
}

impl LedReply<'_> {
    fn raw(&self) -> Vec<u8> {
        let mut f = vec![self.tail; 20];
        f[0] = 0x51;
        f[1] = self.effect.code();
        f[2] = self.speed;
        f[3] = self.ncolors;
        f[4] = self.pkt;
        for (i, rgb) in self.colors.iter().enumerate() {
            let base = 5 + 3 * i;
            f[base] = rgb[0];
            f[base + 1] = rgb[1];
            f[base + 2] = rgb[2];
        }
        f[17] = self.brightness;
        f[18] = self.color_mode;
        f[19] = self.tail; // residue: replies have no checksum ([19] = 0 in clean captures)
        f
    }
}

#[test]
fn led_readback_ignores_notification_tail_residue() {
    // Real 20-byte notifications leave stale bytes after the effective payload
    // (protocol.md §1). A non-Rhythm `[18]` of 0xFF/0x03/0x41 is residue, not
    // an invalid colour mode: the reply must still decode, normalized to 0.
    let red = [0xFF, 0x00, 0x00];
    for residue in [0x00u8, 0x03, 0x41, 0xFF] {
        let raw = LedReply { effect: LedEffect::AlwaysOn, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 100, color_mode: residue, tail: 0xEE }.raw();
        let part = parse_led_frame(&raw).unwrap_or_else(|e| panic!("residue 0x{residue:02X}: {e}"));
        assert_eq!(part.effect, LedEffect::AlwaysOn);
        assert_eq!(part.ncolors, 1);
        assert_eq!(part.pkt, 1);
        assert_eq!(part.colors, vec![red]);
        assert_eq!(part.brightness, 100);
        assert_eq!(part.color_mode, 0, "non-Rhythm residue 0x{residue:02X} normalizes to 0");

        let mut re = LedReassembler::new();
        let cfg = re.push(&raw).unwrap_or_else(|e| panic!("reassembler: {e}")).unwrap();
        assert_eq!(cfg.effect, LedEffect::AlwaysOn);
        assert_eq!(cfg.colors, vec![red]);
        assert_eq!(cfg.color_mode, 0);
        // The decoded config can be re-encoded for a later write (color_mode 0).
        let frames = encode_led_config(&cfg).unwrap();
        assert_eq!(frames.len(), 1);
        assert_eq!(frames[0].as_slice()[18], 0);
    }

    // Two-frame reply (5 colours): `[18]` residue on the first frame is ignored too.
    let palette: Vec<Rgb> = vec![
        [0xFF, 0x00, 0x00],
        [0xFF, 0x6A, 0x00],
        [0xFF, 0xFF, 0x00],
        [0x00, 0xFF, 0x00],
        [0x00, 0xFF, 0xFF],
    ];
    let frame1 = LedReply { effect: LedEffect::Breathing, speed: 5, ncolors: 5, pkt: 1, colors: &palette[..4], brightness: 80, color_mode: 0x7F, tail: 0x99 }.raw();
    let frame2 = LedReply { effect: LedEffect::Breathing, speed: 5, ncolors: 5, pkt: 2, colors: &palette[4..], brightness: 80, color_mode: 0xC3, tail: 0x12 }.raw();
    let cfg = parse_led_response(&[&frame1, &frame2]).unwrap();
    assert_eq!(cfg.effect, LedEffect::Breathing);
    assert_eq!(cfg.colors, palette);
    assert_eq!(cfg.brightness, 80);
    assert_eq!(cfg.color_mode, 0);

    // The simulator's own reply (`[18] = 1` for non-Rhythm) still round-trips.
    let cfg = LedConfig::new(LedEffect::Breathing, 5, palette.clone(), 80, 0).unwrap();
    let replies = b9x_protocol::led_reply_frames(&cfg);
    assert_eq!(replies[0][18], 1);
    assert_eq!(parse_led_response(&[&replies[0], &replies[1]]).unwrap(), cfg);
}

#[test]
fn led_readback_tolerates_brightness_residue_within_reasonable_range() {
    // Configurable effect whose `[17]` is stale/out of the documented 20..=100:
    // clamp instead of dropping the whole read-back.
    let red = [0xFF, 0x00, 0x00];
    let low = LedReply { effect: LedEffect::AlwaysOn, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 0, color_mode: 0, tail: 0xFF }.raw();
    assert_eq!(parse_led_frame(&low).unwrap().brightness, 20);
    let mid = LedReply { effect: LedEffect::AlwaysOn, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 5, color_mode: 0, tail: 0xFF }.raw();
    assert_eq!(parse_led_frame(&mid).unwrap().brightness, 20);
    let high = LedReply { effect: LedEffect::AlwaysOn, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 0xFE, color_mode: 0, tail: 0xFF }.raw();
    assert_eq!(parse_led_frame(&high).unwrap().brightness, 100);
    let normal = LedReply { effect: LedEffect::AlwaysOn, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 60, color_mode: 0, tail: 0xFF }.raw();
    assert_eq!(parse_led_frame(&normal).unwrap().brightness, 60);
    // Clamped configs stay valid / re-encodable.
    let cfg = parse_led_response(&[&high]).unwrap();
    assert!(cfg.validate().is_ok());

    // Select-only effects (0x0C / 0x14) carry no parameters at all: arbitrary
    // residue in ncolors / pkt / brightness / color_mode decodes as select echo.
    for effect in [LedEffect::SmartControl, LedEffect::Cyberpunk] {
        let mut raw = vec![0xAAu8; 20];
        raw[0] = 0x51;
        raw[1] = effect.code();
        raw[3] = 0xFE; // residue ncolors
        raw[4] = 0xBD; // residue pkt
        raw[17] = 0xEE; // residue brightness
        raw[18] = 0x77; // residue colour mode
        let part = parse_led_frame(&raw).unwrap_or_else(|e| panic!("{effect}: {e}"));
        assert_eq!(part.effect, effect);
        assert_eq!(part.ncolors, 0);
        assert_eq!(part.pkt, 0);
        assert!(part.colors.is_empty());
        assert_eq!(part.color_mode, 0);
        assert_eq!(part.brightness, 100);
        assert_eq!(part.speed, 0);

        // Clean official select echo `51 <effect> 00...00`.
        let mut echo = vec![0u8; 20];
        echo[0] = 0x51;
        echo[1] = effect.code();
        let part = parse_led_frame(&echo).unwrap();
        assert_eq!(part.ncolors, 0);
        assert_eq!(part.pkt, 0);
        assert_eq!(part.brightness, 0);
        assert_eq!(part.color_mode, 0);
        let mut re = LedReassembler::new();
        let cfg = re.push(&echo).unwrap().unwrap();
        assert_eq!(cfg.effect, effect);
        assert!(cfg.colors.is_empty());
    }
}

#[test]
fn led_readback_rhythm_keeps_strict_color_mode_and_send_whitelist_stays_strict() {
    let red = [0xFF, 0x00, 0x00];
    // Rhythm is the ONLY effect where `[18]` is meaningful: 1/2 accepted, 0/3 rejected.
    for (mode, ok) in [(1u8, true), (2u8, true), (0u8, false), (3u8, false), (0xFFu8, false)] {
        let raw = LedReply { effect: LedEffect::Rhythm, speed: 0, ncolors: 1, pkt: 1, colors: &[red], brightness: 80, color_mode: mode, tail: 0x55 }.raw();
        let res = parse_led_frame(&raw);
        assert_eq!(res.is_ok(), ok, "Rhythm color_mode {mode}: {res:?}");
        if ok {
            assert_eq!(res.unwrap().color_mode, mode);
        }
    }
    // Configurable effects still reject impossible colour counts.
    let mut bad = LedReply { effect: LedEffect::Breathing, speed: 5, ncolors: 0, pkt: 0, colors: &[], brightness: 80, color_mode: 0, tail: 0 }.raw();
    assert!(parse_led_frame(&bad).is_err());
    bad[3] = 9;
    bad[4] = 1;
    assert!(parse_led_frame(&bad).is_err());
    // Second packet without the first still errors.
    let lone = LedReply { effect: LedEffect::Breathing, speed: 5, ncolors: 5, pkt: 2, colors: &[red], brightness: 80, color_mode: 0, tail: 0 }.raw();
    assert!(parse_led_response(&[&lone]).is_err());

    // Send-side whitelist is untouched: a non-Rhythm `0x50` with color_mode != 0
    // or a bad checksum is still rejected before it can reach the transport.
    let mut f = [0u8; 20];
    f[0] = 0x50;
    f[1] = LedEffect::AlwaysOn.code();
    f[3] = 1;
    f[4] = 1;
    f[5] = 0xFF;
    f[6] = 0x00;
    f[7] = 0x00;
    f[17] = 100;
    f[18] = 1; // invalid on the wire for non-Rhythm
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_err());
    f[18] = 0;
    f[19] = checksum(&f[..19]);
    assert!(Frame::parse(f).is_ok());
    f[19] ^= 0x01;
    assert!(Frame::parse(f).is_err());
}
