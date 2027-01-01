//! Tests for the serial command queue, session state aggregation and sync rules.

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

fn f(s: &str) -> Frame {
    Frame::parse(bytes(s)).unwrap()
}

fn two_color_cutover() -> LedConfig {
    LedConfig::new(LedEffect::Cutover, 3, DEFAULT_PALETTE_8.to_vec(), 100, 0).unwrap()
}

fn status_frame_with_changes(mode_nibble: u8, led: u8) -> [u8; 20] {
    let mut s = SAMPLE_STATUS;
    s[2] = mode_nibble;
    s[15] = led;
    s
}

#[test]
fn queue_enforces_35ms_spacing_with_ack() {
    let mut q = CommandQueue::new();
    let a = f("10 ff");
    let b = f("51 00");
    q.enqueue_frame(a.clone());
    q.enqueue_frame(b.clone());

    assert_eq!(q.next_due(0), Some(a.clone()));
    // Acknowledged immediately; spacing still blocks until 35 ms.
    q.on_write_complete(0);
    assert_eq!(q.next_due(0), None);
    assert_eq!(q.next_due(34), None);
    assert_eq!(q.next_due(35), Some(b.clone()));
    q.on_write_complete(35);
    assert!(q.is_idle());
    assert_eq!(q.next_due(100), None);
}

#[test]
fn queue_ack_at_10ms_still_waits_for_spacing() {
    let mut q = CommandQueue::new();
    let a = f("10 ff");
    let b = f("51 00");
    q.enqueue_frame(a.clone());
    q.enqueue_frame(b.clone());

    assert_eq!(q.next_due(0), Some(a));
    q.on_write_complete(10);
    assert_eq!(q.next_due(11), None);
    assert_eq!(q.next_due(34), None);
    assert_eq!(q.next_due(35), Some(b));
}

#[test]
fn queue_advances_after_100ms_timeout_without_ack() {
    let mut q = CommandQueue::new();
    let a = f("10 ff");
    let b = f("51 00");
    q.enqueue_frame(a.clone());
    q.enqueue_frame(b.clone());

    assert_eq!(q.next_due(0), Some(a));
    assert_eq!(q.next_due(34), None);
    assert_eq!(q.next_due(99), None);
    assert_eq!(q.next_due(100), Some(b.clone()));
    // Second frame also times out and queue empties.
    assert_eq!(q.next_due(199), None);
    q.on_write_complete(150); // late callback after timeout was already handled is ignored/no-op state
    assert!(q.is_idle());
}

#[test]
fn queue_timeout_advances_three_frame_group_without_interleaving() {
    let mut q = CommandQueue::new();
    let group = encode_led_write_sequence(&two_color_cutover()).unwrap();
    assert_eq!(group.len(), 3);
    let light = encode_light(false);
    q.enqueue(group.clone());
    q.enqueue_frame(light.clone());

    assert_eq!(q.next_due(0), Some(group[0].clone()));
    assert_eq!(q.next_due(35), None);
    assert_eq!(q.next_due(99), None);
    assert_eq!(q.next_due(100), Some(group[1].clone()));
    assert_eq!(q.next_due(150), None);
    assert_eq!(q.next_due(200), Some(group[2].clone()));
    assert_eq!(q.next_due(290), None);
    assert_eq!(q.next_due(300), Some(light.clone()));
    q.on_write_complete(300);
    assert!(q.is_idle());
}

#[test]
fn queue_sends_two_frame_led_group_atomically_before_queued_command() {
    let mut q = CommandQueue::new();
    let group = encode_led_write_sequence(&two_color_cutover()).unwrap();
    assert_eq!(group.len(), 3); // 50 frame 1, 50 frame 2, 51 04
    let light = encode_light(false);
    q.enqueue(group.clone());
    q.enqueue_frame(light.clone());

    assert_eq!(q.next_due(0), Some(group[0].clone()));
    q.on_write_complete(0);
    assert_eq!(q.next_due(34), None);
    // The second LED frame is next, not the command queued after the group.
    assert_eq!(q.next_due(35), Some(group[1].clone()));
    q.on_write_complete(35);
    assert_eq!(q.next_due(69), None);
    assert_eq!(q.next_due(70), Some(group[2].clone()));
    q.on_write_complete(70);
    assert_eq!(q.next_due(104), None);
    assert_eq!(q.next_due(105), Some(light.clone()));
    q.on_write_complete(105);
    assert!(q.is_idle());
}

#[test]
fn queue_retries_whole_group_once_on_failure() {
    let mut q = CommandQueue::new();
    let group = encode_led_write_sequence(&two_color_cutover()).unwrap();
    let light = encode_light(false);
    q.enqueue(group.clone());
    q.enqueue_frame(light.clone());

    assert_eq!(q.next_due(0), Some(group[0].clone()));
    q.on_write_complete(0);
    assert_eq!(q.next_due(35), Some(group[1].clone()));
    // Second LED frame fails: the whole three-frame group restarts from frame 1.
    q.on_write_failed(35);
    assert_eq!(q.next_due(69), None);
    assert_eq!(q.next_due(70), Some(group[0].clone()));
    q.on_write_complete(70);
    assert_eq!(q.next_due(105), Some(group[1].clone()));
    // Fail again: retry budget exhausted, group dropped and next command runs.
    q.on_write_failed(105);
    assert_eq!(q.next_due(140), Some(light.clone()));
    q.on_write_complete(140);
    assert!(q.is_idle());
}

#[test]
fn queue_single_frame_failure_is_dropped() {
    let mut q = CommandQueue::new();
    let a = f("10 ff");
    let b = f("10 00");
    q.enqueue_frame(a.clone());
    q.enqueue_frame(b.clone());
    assert_eq!(q.next_due(0), Some(a));
    q.on_write_failed(5);
    assert_eq!(q.next_due(34), None);
    assert_eq!(q.next_due(35), Some(b));
}

#[test]
fn queue_helpers_pending_len_contains_and_clear() {
    let mut q = CommandQueue::new();
    assert!(q.is_idle());
    assert_eq!(q.pending_len(), 0);
    q.enqueue(vec![]);
    assert!(q.is_idle());

    let group = encode_led_select_sequence(LedEffect::Flow);
    let light = encode_light(true);
    q.enqueue(group.clone());
    q.enqueue_frame(light.clone());
    assert_eq!(q.pending_len(), 3);
    assert!(q.contains_pending(group[0].as_slice()));
    assert!(q.contains_pending(group[1].as_slice()));
    assert!(q.contains_pending(light.as_slice()));
    assert!(!q.contains_pending(encode_light(false).as_slice()));

    let first = q.next_due(0).unwrap();
    assert_eq!(first, group[0]);
    assert_eq!(q.pending_len(), 3); // in-flight frame still pending completion
    q.on_write_complete(0);
    assert_eq!(q.pending_len(), 2);
    assert!(!q.contains_pending(group[0].as_slice()));
    assert!(q.contains_pending(group[1].as_slice()));

    q.clear();
    assert!(q.is_idle());
    assert_eq!(q.pending_len(), 0);
    // Interval state is reset as well.
    q.enqueue_frame(light.clone());
    assert_eq!(q.next_due(0), Some(light));
}

#[test]
fn session_on_connected_emits_init_sequence_in_order() {
    let mut s = B9xSession::new();
    s.on_connected(0);
    assert!(s.state.connected);
    assert_eq!(s.pending_len(), 5);

    let expected = ["a5 a0 00 00", "51 00", "22 04", "24 00", "61"];
    let mut t = 0u64;
    for exp in expected {
        let frame = s.next_write(t).unwrap_or_else(|| panic!("expected frame {exp} at {t}"));
        assert_eq!(hex(frame.as_slice()), exp);
        s.on_write_complete(t);
        assert_eq!(s.next_write(t), None, "next frame must wait 35 ms");
        t += MIN_WRITE_INTERVAL_MS;
    }
    assert!(s.is_idle());
    assert_eq!(s.next_write(1000), None);
}

#[test]
fn session_disconnect_clears_queue_and_state() {
    let mut s = B9xSession::new();
    s.on_connected(0);
    s.handle_notification(&SAMPLE_STATUS, 10).unwrap();
    assert!(s.state.status.is_some());
    assert!(s.next_write(0).is_some());
    s.on_disconnected();
    assert!(!s.state.connected);
    assert!(s.state.status.is_none());
    assert!(s.is_idle());
    assert_eq!(s.next_write(1000), None);
}

#[test]
fn session_led_write_is_atomic_and_followed_by_read_back() {
    let cfg = two_color_cutover();
    let cfg_frames = encode_led_config(&cfg).unwrap();
    assert_eq!(cfg_frames.len(), 2);

    let mut s = B9xSession::new();
    s.set_led_config(&cfg).unwrap();
    s.set_light(false);
    assert_eq!(s.pending_len(), 4);

    let expected = [
        hex(cfg_frames[0].as_slice()),
        hex(cfg_frames[1].as_slice()),
        "51 04".to_string(),
        "10 00".to_string(),
    ];
    let mut t = 0u64;
    for exp in expected {
        let frame = s.next_write(t).unwrap_or_else(|| panic!("missing {exp} at {t}"));
        assert_eq!(hex(frame.as_slice()), exp);
        s.on_write_complete(t);
        t += MIN_WRITE_INTERVAL_MS;
    }
    assert!(s.is_idle());
}

#[test]
fn session_select_led_is_atomic_select_plus_query() {
    let mut s = B9xSession::new();
    s.select_led(LedEffect::Breathing);
    let a = s.next_write(0).unwrap();
    assert_eq!(
        hex(a.as_slice()),
        "50 05 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 55"
    );
    s.on_write_complete(0);
    let b = s.next_write(35).unwrap();
    assert_eq!(hex(b.as_slice()), "51 05");
    s.on_write_complete(35);
    assert!(s.is_idle());
}

#[test]
fn session_aggregates_all_notification_types_into_state() {
    let mut s = B9xSession::new();

    // Firmware push.
    let mut firmware = [0x77u8; 20];
    firmware[..6].copy_from_slice(b"0.3.0\0");
    let n = s.handle_notification(&firmware, 0).unwrap();
    assert_eq!(n, Notification::Firmware("0.3.0".to_string()));
    assert_eq!(s.state.identity.firmware, "0.3.0");

    // Handshake.
    let n = s.handle_notification(&SAMPLE_HANDSHAKE_REPLY, 100).unwrap();
    assert!(matches!(n, Notification::Handshake(_)));
    assert_eq!(s.state.identity.uuid, SAMPLE_UUID);
    assert_eq!(s.state.identity.mac, SAMPLE_MAC);

    // MAC query reply overrides with the same MAC.
    let mut mac = [0xEEu8; 20];
    mac[..7].copy_from_slice(&[0x24, 0x55, 0x44, 0x33, 0x22, 0x11, 0x02]);
    assert_eq!(
        s.handle_notification(&mac, 200).unwrap(),
        Notification::Mac(SAMPLE_MAC.to_string())
    );
    assert_eq!(s.state.identity.mac, SAMPLE_MAC);

    // Status.
    s.handle_notification(&SAMPLE_STATUS, 300).unwrap();
    let st = s.state.status.unwrap();
    assert_eq!(st.run_mode, RunMode::Smart);
    assert_eq!(s.state.identity.ip_type, 0);
    assert_eq!(s.state.run_mode(), Some(RunMode::Smart));
    assert!(s.state.can_enable_overclock());
    assert!(!s.state.freeze_on());

    // Curve.
    let mut curve = [0xFFu8; 20];
    curve[..11].copy_from_slice(&[0x22, 0x04, 5, 5, 5, 6, 7, 8, 8, 8, 8]);
    let n = s.handle_notification(&curve, 400).unwrap();
    assert!(matches!(n, Notification::Curve(_)));
    assert_eq!(s.state.curve.unwrap().levels(), &[5, 5, 5, 6, 7, 8, 8, 8, 8]);

    // Timed shutdown reply.
    let mut shutdown = [0xAAu8; 20];
    shutdown[..5].copy_from_slice(&[0x61, 0x01, 0x01, 0x00, 0x3E]);
    s.handle_notification(&shutdown, 500).unwrap();
    assert_eq!(s.state.timed_shutdown, Some(TimedShutdown::new(true, true, 62)));

    // LED single-frame reply.
    let single = LedConfig::new(
        LedEffect::Breathing,
        3,
        vec![[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]],
        100,
        0,
    )
    .unwrap();
    let reply = led_reply_frames(&single);
    assert_eq!(reply.len(), 1);
    let n = s.handle_notification(&reply[0], 600).unwrap();
    match n {
        Notification::LedConfig(cfg) => assert_eq!(cfg, single),
        other => panic!("expected complete LED config, got {other:?}"),
    }
    assert_eq!(s.state.led, Some(single));

    // LED two-frame reply.
    let double = two_color_cutover();
    let reply = led_reply_frames(&double);
    assert_eq!(reply.len(), 2);
    let n = s.handle_notification(&reply[0], 700).unwrap();
    assert!(matches!(n, Notification::LedFrame(_)));
    assert_eq!(s.state.led, Some(LedConfig::new(
        LedEffect::Breathing,
        3,
        vec![[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]],
        100,
        0,
    )
    .unwrap()));
    let n = s.handle_notification(&reply[1], 800).unwrap();
    match n {
        Notification::LedConfig(cfg) => assert_eq!(cfg, double),
        other => panic!("expected complete LED config, got {other:?}"),
    }
    assert_eq!(s.state.led, Some(double));

    // Experimental reply.
    let mut exp = [0u8; 20];
    exp[..4].copy_from_slice(&[0x52, 0x00, 0xE6, 0x39]);
    s.handle_notification(&exp, 900).unwrap();
    assert!(s.state.experimental.unwrap().enabled);

    // Temperature history transfer.
    let mut len = [0u8; 20];
    len[..3].copy_from_slice(&[0x41, 0x01, 0x50]);
    s.handle_notification(&len, 1000).unwrap();
    for page in 0..10u8 {
        let mut p = [0u8; 20];
        p[0] = 0x40;
        p[1] = page;
        for i in 0..18 {
            p[2 + i] = (i as i8 - 5) as u8;
        }
        s.handle_notification(&p, 1000 + page as u64).unwrap();
    }
    let mut done = [0u8; 20];
    done[0] = 0x42;
    s.handle_notification(&done, 2000).unwrap();
    assert!(s.state.temp_history.complete);
    assert_eq!(s.state.temp_history.received_count(), 180);
    assert_eq!(s.state.temp_history.expected, 180);
    assert_eq!(s.state.last_notification_ms, Some(2000));
}

#[test]
fn session_auto_triggers_51_and_22_sync_on_status_changes() {
    let mut s = B9xSession::new();

    // First status: nothing queued (init sequence / caller handles first sync).
    s.handle_notification(&SAMPLE_STATUS, 0).unwrap();
    assert!(s.is_idle());

    // Mode Smart→Fixed and LED 0x0C→0x04: queue 51 00.
    let fixed = status_frame_with_changes(0x12, 0x04);
    s.handle_notification(&fixed, 1000).unwrap();
    assert_eq!(s.pending_len(), 1);
    // Same status again: no duplicate.
    s.handle_notification(&fixed, 2000).unwrap();
    assert_eq!(s.pending_len(), 1);
    let frame = s.next_write(3000).unwrap();
    assert_eq!(hex(frame.as_slice()), "51 00");
    s.on_write_complete(3000);
    assert!(s.is_idle());

    // Fixed→Custom with no curve loaded: queue 51 00 then 22 04.
    let custom = status_frame_with_changes(0x42, 0x03);
    s.handle_notification(&custom, 4000).unwrap();
    assert_eq!(s.pending_len(), 2);
    let a = s.next_write(5000).unwrap();
    assert_eq!(hex(a.as_slice()), "51 00");
    s.on_write_complete(5000);
    let b = s.next_write(5035).unwrap();
    assert_eq!(hex(b.as_slice()), "22 04");
    s.on_write_complete(5035);
    assert!(s.is_idle());

    // Curve reply loaded; repeated Custom status with same LED does not re-query.
    let mut curve = [0u8; 20];
    curve[..11].copy_from_slice(&[0x22, 0x04, 5, 5, 5, 6, 7, 8, 8, 8, 8]);
    s.handle_notification(&curve, 6000).unwrap();
    s.handle_notification(&custom, 7000).unwrap();
    assert!(s.is_idle());

    // LED effect change while staying Custom → 51 00 only.
    let custom_led = status_frame_with_changes(0x42, 0x05);
    s.handle_notification(&custom_led, 8000).unwrap();
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(9000).unwrap().as_slice()), "51 00");
}

#[test]
fn session_auto_sync_dedupes_pending_queries() {
    let mut s = B9xSession::new();
    s.handle_notification(&SAMPLE_STATUS, 0).unwrap();
    // Smart→Fixed queues 51 00.
    s.handle_notification(&status_frame_with_changes(0x12, 0x04), 1000).unwrap();
    assert_eq!(s.pending_len(), 1);
    // Fixed→Custom while 51 00 is still pending only adds 22 04.
    s.handle_notification(&status_frame_with_changes(0x42, 0x03), 1100).unwrap();
    assert_eq!(s.pending_len(), 2);
    // Custom→Custom LED change while both pending: still no duplicates.
    s.handle_notification(&status_frame_with_changes(0x42, 0x05), 1200).unwrap();
    assert_eq!(s.pending_len(), 2);
}

#[test]
fn session_first_status_arriving_in_custom_requests_curve() {
    let mut s = B9xSession::new();
    s.handle_notification(&status_frame_with_changes(0x42, 0x03), 0).unwrap();
    assert_eq!(s.pending_len(), 1);
    assert_eq!(hex(s.next_write(100).unwrap().as_slice()), "22 04");
}

#[test]
fn session_overclock_checks_power_tier_from_status() {
    let mut s = B9xSession::new();
    assert!(s.set_overclock(true).is_err());

    let mut w20 = SAMPLE_STATUS;
    w20[2] = 0x01; // mode 0, tier 1 (20 W)
    s.handle_notification(&w20, 0).unwrap();
    assert!(!s.state.can_enable_overclock());
    assert!(s.set_overclock(true).is_err());
    // Turning off is still allowed.
    s.set_overclock(false).unwrap();
    s.on_write_complete(0);
    s.next_write(0).unwrap();
    s.on_disconnected();

    let mut w30 = SAMPLE_STATUS;
    w30[2] = 0x02; // mode 0, tier 2 (30 W)
    s.handle_notification(&w30, 1000).unwrap();
    assert!(s.state.can_enable_overclock());
    s.set_overclock(true).unwrap();
    s.set_overclock(false).unwrap();
    assert_eq!(hex(s.next_write(2000).unwrap().as_slice()), "26 01 00 00");
    s.on_write_complete(2000);
    assert_eq!(hex(s.next_write(2035).unwrap().as_slice()), "26 00 00 00");
}

#[test]
fn session_command_helpers_enqueue_validated_frames() {
    let mut s = B9xSession::new();
    s.set_smart_preset(SmartPreset::Max);
    s.set_fixed_preset(FixedPreset::Strong);
    s.set_mode(RunMode::Custom);
    s.set_custom_curve(&CustomCurve::new([1, 2, 3, 4, 5, 6, 7, 8, 8]).unwrap());
    s.set_expert(5, 4500).unwrap();
    assert!(s.set_expert(30, 4500).is_err());
    s.set_quick_switch(RunMode::Smart).unwrap();
    assert!(s.set_quick_switch(RunMode::Expert).is_err());
    s.set_light(true);
    s.set_timed_shutdown(false, true, 62).unwrap();
    assert!(s.set_timed_shutdown(false, true, 0).is_err());
    assert!(s.set_timed_shutdown(false, true, 1440).is_err());
    s.query_led();
    s.query_led_effect(LedEffect::Rhythm);
    s.query_curve();
    s.query_mac();
    s.query_shutdown();
    s.query_temp_history();
    s.query_experimental();
    s.handshake();
    s.refresh_device_info();

    let expected = [
        "20 00 af 37 00 00 af 37 00",
        "20 01 9b 2d 00 00 9b 2d 00",
        "20 04 00 00 00 00 00 00 00 00 00",
        "20 04 01 02 03 04 05 06 07 08 08",
        "20 03 b8 2d 00 05 00 00 00",
        "21 00",
        "10 ff",
        "60 00 01 00 3e",
        "51 00",
        "51 13",
        "22 04",
        "24 00",
        "61",
        "40 00",
        "52 00",
        "a5 a0 00 00",
        "a5 a0 00 00",
        "24 00",
        "61",
    ];
    let mut t = 0u64;
    for exp in expected {
        let frame = s.next_write(t).unwrap_or_else(|| panic!("missing {exp} at {t}"));
        assert_eq!(hex(frame.as_slice()), exp);
        s.on_write_complete(t);
        t += MIN_WRITE_INTERVAL_MS;
    }
    assert!(s.is_idle());
}

#[test]
fn session_reassembles_led_response_frames_and_rejects_orphans() {
    let cfg = two_color_cutover();
    let frames = led_reply_frames(&cfg);
    assert_eq!(frames.len(), 2);

    let mut re = LedReassembler::new();
    assert!(re.push(&frames[0]).unwrap().is_none());
    assert!(re.has_pending());
    let done = re.push(&frames[1]).unwrap().unwrap();
    assert_eq!(done, cfg);
    assert!(!re.has_pending());

    // Orphan second frame is rejected.
    let mut orphan = LedReassembler::new();
    assert!(orphan.push(&frames[1]).is_err());

    // Free function handles one and two frames.
    assert_eq!(parse_led_response(&[&frames[0], &frames[1]]).unwrap(), cfg);
    let single = LedConfig::new(LedEffect::AlwaysOn, 0, vec![[0xFF, 0xFF, 0xFF]], 100, 0).unwrap();
    let one = led_reply_frames(&single);
    assert_eq!(one.len(), 1);
    assert_eq!(parse_led_response(&[&one[0]]).unwrap(), single);
    assert!(parse_led_response(&[]).is_err());
    assert!(parse_led_response(&[&frames[0]]).is_err());

    // Rhythm colourful round-trips color_mode 2.
    let rhythm = LedConfig::new(LedEffect::Rhythm, 0, vec![[0x00, 0xFF, 0xFF]], 100, 2).unwrap();
    let frames = led_reply_frames(&rhythm);
    assert_eq!(parse_led_response(&[&frames[0]]).unwrap(), rhythm);
    assert_eq!(frames[0][18], 2);
    assert_eq!(frames[0][19], 0);
}
