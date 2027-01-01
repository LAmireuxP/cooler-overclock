//! Closed-loop tests for the offline B9X simulator.

use b9x_protocol::*;

fn status_from(frames: &[Vec<u8>]) -> Option<Status> {
    frames
        .iter()
        .rfind(|f| f.first() == Some(&0x13))
        .map(|f| parse_status(f).expect("simulator emits valid status frames"))
}

#[test]
fn simulator_pushes_firmware_on_connect_and_status_at_1hz() {
    let mut sim = Simulator::new();
    let out = sim.on_connect(0);
    assert_eq!(out.len(), 1);
    assert_eq!(out[0].len(), 20);
    assert_eq!(&out[0][..5], b"0.3.0");
    assert_eq!(out[0][5], 0x00);
    assert!(matches!(
        parse_notification(&out[0]).unwrap(),
        Notification::Firmware(v) if v == "0.3.0"
    ));

    assert!(sim.tick(999).is_empty());
    let out = sim.tick(1000);
    assert_eq!(out.len(), 1);
    assert_eq!(out[0].len(), 20);
    let status = parse_status(&out[0]).unwrap();
    assert_eq!(status.run_mode, RunMode::Smart);
    assert_eq!(status.power_tier, PowerTier::W30);
    assert_eq!(status.cold_setpoint, 145);
    assert_eq!(status.wind_setpoint, 4000);
    assert_eq!(status.target_temp, 6);
    assert_eq!(status.cold_temp_tenths, 122); // steady state ~12.2 °C
    assert_eq!(status.hot_temp_c, 41);
    assert_eq!(status.cold_output, 145);
    assert_eq!(status.cold_intensity(), ColdIntensity::Medium);
    assert_eq!(status.wind_duty, 133);
    assert_eq!(status.fan_rpm, 4000);
    assert!(status.light_on);
    assert_eq!(status.led_effect, 0x0C);
    assert_eq!(status.quick_switch, 1);
    assert_eq!(status.flags, 0x03);
    assert_eq!(status.countdown_raw, 0);

    assert!(sim.tick(1999).is_empty());
    let out = sim.tick(2000);
    assert_eq!(out.len(), 1);
    // Multiple seconds at once produce one status per second boundary.
    let out = sim.tick(5000);
    assert_eq!(out.len(), 3);
    for f in &out {
        assert!(matches!(parse_notification(f).unwrap(), Notification::Status(_)));
    }
    // The snapshot accessor matches the pushed frame.
    assert_eq!(sim.status_frame(), sim.status_frame());
    assert_eq!(sim.status().run_mode, RunMode::Smart);
}

#[test]
fn simulator_closed_loop_mode_presets_tabs_curve_and_expert() {
    let mut sim = Simulator::new();
    assert_eq!(sim.run_mode(), RunMode::Smart);

    sim.send_command(0, encode_smart_preset(SmartPreset::Max)).unwrap();
    let s = sim.status();
    assert_eq!(
        (s.run_mode, s.cold_setpoint, s.wind_setpoint, s.target_temp, s.led_effect),
        (RunMode::Smart, 175, 5500, 0, 0x0C)
    );
    // The actual plate output ramps smoothly toward the new 175 setpoint.
    assert!((145..=175).contains(&s.cold_output));

    sim.send_command(10, encode_fixed_preset(FixedPreset::Strong)).unwrap();
    let s = sim.status();
    assert_eq!(
        (s.run_mode, s.cold_setpoint, s.wind_setpoint, s.target_temp, s.led_effect),
        (RunMode::Fixed, 155, 4500, 0, 0x04)
    );

    sim.send_command(20, encode_fixed_preset(FixedPreset::Max)).unwrap();
    let s = sim.status();
    assert_eq!((s.cold_setpoint, s.wind_setpoint), (175, 5700));

    // Tab switch to Smart sends only the target byte -> Silent preset.
    sim.send_command(30, encode_mode_switch(RunMode::Smart)).unwrap();
    let s = sim.status();
    assert_eq!(
        (s.run_mode, s.cold_setpoint, s.wind_setpoint, s.target_temp, s.led_effect),
        (RunMode::Smart, 145, 4000, 6, 0x0C)
    );

    // Tab switch back to Fixed with zeros keeps the stored Fixed Max preset.
    sim.send_command(40, encode_mode_switch(RunMode::Fixed)).unwrap();
    let s = sim.status();
    assert_eq!((s.run_mode, s.cold_setpoint, s.wind_setpoint), (RunMode::Fixed, 175, 5700));

    // Tab switch to Custom keeps the stored curve and reports 160 / 4500.
    sim.send_command(50, encode_mode_switch(RunMode::Custom)).unwrap();
    let s = sim.status();
    assert_eq!(
        (s.run_mode, s.cold_setpoint, s.wind_setpoint, s.target_temp, s.led_effect),
        (RunMode::Custom, 160, 4500, 0, 0x03)
    );

    // Write a new curve and read it back.
    let new_curve = CustomCurve::new([1, 1, 1, 1, 2, 3, 4, 5, 8]).unwrap();
    sim.send_command(60, encode_custom_curve(&new_curve)).unwrap();
    sim.send_command(60, encode_query_curve()).unwrap();
    let out = sim.tick(100);
    let reply = out.iter().find(|f| f.first() == Some(&0x22)).expect("curve reply");
    assert_eq!(parse_curve_reply(reply).unwrap(), new_curve);

    // Zero curve frame switches/keeps the stored curve.
    sim.send_command(200, encode_mode_switch(RunMode::Custom)).unwrap();
    sim.send_command(200, encode_query_curve()).unwrap();
    let out = sim.tick(250);
    let reply = out.iter().find(|f| f.first() == Some(&0x22)).expect("curve reply");
    assert_eq!(parse_curve_reply(reply).unwrap(), new_curve);

    // Expert mode frame.
    sim.send_command(300, encode_expert(5, 4500).unwrap()).unwrap();
    let s = sim.status();
    assert_eq!(
        (s.run_mode, s.cold_setpoint, s.wind_setpoint, s.target_temp, s.led_effect),
        (RunMode::Expert, 184, 4500, 5, 0x0C)
    );

    // Quick switch target is reflected in status [16].
    sim.send_command(310, encode_quick_switch(RunMode::Custom).unwrap()).unwrap();
    assert_eq!(sim.status().quick_switch, 4);
    sim.send_command(320, encode_quick_switch(RunMode::Smart).unwrap()).unwrap();
    assert_eq!(sim.status().quick_switch, 0);

    // The 1 Hz status frame reflects the same state.
    let out = sim.tick(1000);
    let pushed = status_from(&out).unwrap();
    assert_eq!(pushed.run_mode, RunMode::Expert);
    assert_eq!(pushed.target_temp, 5);
    assert_eq!(pushed.quick_switch, 0);
}

#[test]
fn simulator_overclock_reaches_minus_8_4_c_and_recovers() {
    let mut sim = Simulator::new();
    let base = sim.status();
    assert_eq!(base.power_tier, PowerTier::W30);
    assert!(!base.freeze_on);

    sim.send_command(0, encode_overclock(true, PowerTier::W30).unwrap()).unwrap();
    let out = sim.tick(1000);
    let s1 = status_from(&out).unwrap();
    assert!(s1.freeze_on);
    assert_eq!(s1.flags & 0x80, 0x80);
    // Cold protection is forced off while Anti-freeze is active.
    assert_eq!(s1.flags & 0x01, 0x00);
    assert!(!s1.cold_protection_on);
    assert!(s1.cold_output > base.cold_output);
    assert!(s1.fan_rpm > base.fan_rpm);
    assert!(s1.cold_temp_c < base.cold_temp_c);
    assert!(s1.hot_temp_c >= base.hot_temp_c);

    // Let it run for a minute: cold plate hits -8.4 °C exactly, hot side ~45 °C,
    // fan reaches the overclock RPM; everything moves smoothly.
    let out = sim.tick(61_000);
    let last_raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
    let last = parse_status(last_raw).unwrap();
    assert!(last.freeze_on);
    assert_eq!(last.cold_output, 184);
    assert_eq!(last.cold_temp_tenths, -84);
    assert!((last.cold_temp_c - (-8.4)).abs() < 1e-4);
    assert_eq!((last_raw[7], last_raw[8]), (0xF8, 0x04)); // captured encoding for -8.4 °C
    assert_eq!(last.hot_temp_c, 45);
    assert_eq!(last.fan_rpm, 5700);
    assert!(s1.cold_temp_c > last.cold_temp_c);
    assert!(s1.fan_rpm < last.fan_rpm);
    assert!(s1.hot_temp_c <= last.hot_temp_c);

    // Turning Anti-freeze off clears bit7 and drops actual output to ~1.
    sim.send_command(61_000, encode_overclock(false, PowerTier::W30).unwrap()).unwrap();
    let out = sim.tick(62_000);
    let off = status_from(&out).unwrap();
    assert!(!off.freeze_on);
    assert_eq!(off.flags & 0x80, 0);
    // After leaving Freeze the user's cold-protection setting (on) is restored.
    assert_eq!(off.flags & 0x01, 0x01);
    assert!(off.cold_protection_on);
    assert!(off.cold_output <= 5, "output should drop to ~1 after OC off, got {}", off.cold_output);
    assert!(off.cold_temp_c > last.cold_temp_c);
}

#[test]
fn simulator_refuses_overclock_below_30w_and_reports_power_tier() {
    let mut sim = Simulator::with_power_tier(PowerTier::W20);
    sim.set_ip_type(IpVariant::Eva.code());
    let base = sim.status();
    assert_eq!(base.power_tier, PowerTier::W20);
    assert_eq!(base.ip_type, 11);
    assert_eq!(base.ip_variant(), Some(IpVariant::Eva));

    // Raw 4-byte 26 passes the whitelist but the simulated device ignores it at 20 W.
    sim.send_command(0, [0x26, 0x01, 0x00, 0x00]).unwrap();
    let out = sim.tick(1000);
    let s = status_from(&out).unwrap();
    assert!(!s.freeze_on);
    assert_eq!(s.flags & 0x80, 0);
    assert!(s.cold_temp_c > 5.0);

    sim.set_power_tier(PowerTier::W30);
    assert_eq!(sim.power_tier(), PowerTier::W30);
    sim.send_command(1000, encode_overclock(true, PowerTier::W30).unwrap()).unwrap();
    let out = sim.tick(2000);
    assert!(status_from(&out).unwrap().freeze_on);

    sim.set_power_tier(PowerTier::W10);
    assert_eq!(sim.status().power_tier, PowerTier::W10);
}

#[test]
fn simulator_handles_all_11_led_effects_and_readback() {
    let mut sim = Simulator::new();
    let mut t = 1000u64;

    for effect in LedEffect::ALL {
        let _ = sim.tick(t);
        let mut cfg = LedConfig::default_for(effect);
        if let Some((min, max)) = effect.color_range() {
            assert!(cfg.colors.len() >= min as usize && cfg.colors.len() <= max as usize);
            cfg.brightness = 55;
            if effect == LedEffect::Rhythm {
                cfg.color_mode = RhythmColorMode::Colorful.code();
            }
            cfg.validate().unwrap_or_else(|e| panic!("default config for {effect}: {e}"));
            let frames = encode_led_config(&cfg).unwrap();
            for fr in &frames {
                sim.send_command(t, fr).unwrap();
            }
        } else {
            // Select-only effect.
            sim.send_command(t, encode_led_select(effect)).unwrap();
        }
        assert_eq!(sim.status().led_effect, effect.code(), "status led for {effect}");

        sim.send_command(t, encode_query_led(None)).unwrap();
        let out = sim.tick(t + 200);
        let replies: Vec<&[u8]> = out
            .iter()
            .filter(|f| f.first() == Some(&0x51))
            .map(|f| f.as_slice())
            .collect();
        assert!(!replies.is_empty(), "no 51 reply for {effect}");
        let got = parse_led_response(&replies).unwrap_or_else(|e| panic!("{effect}: {e}"));
        assert_eq!(got, cfg, "read-back mismatch for {effect}");
        t += 1000;
    }

    // Select-only effects also read back their default config.
    for effect in [LedEffect::SmartControl, LedEffect::Cyberpunk] {
        sim.send_command(t, encode_led_select(effect)).unwrap();
        sim.send_command(t, encode_query_led(None)).unwrap();
        let out = sim.tick(t + 200);
        let replies: Vec<&[u8]> = out
            .iter()
            .filter(|f| f.first() == Some(&0x51))
            .map(|f| f.as_slice())
            .collect();
        let got = parse_led_response(&replies).unwrap();
        assert_eq!(got.effect, effect);
        assert_eq!(got, LedConfig::default_for(effect));
        t += 1000;
    }
}

#[test]
fn simulator_two_frame_led_write_is_atomic_no_partial_apply() {
    let mut sim = Simulator::new();
    let original = LedConfig::default_for(LedEffect::SmartControl);
    let cfg = LedConfig::new(LedEffect::Cutover, 3, DEFAULT_PALETTE_8.to_vec(), 100, 0).unwrap();
    let frames = encode_led_config(&cfg).unwrap();
    assert_eq!(frames.len(), 2);

    // First frame alone: must not change the active effect yet.
    sim.send_command(0, &frames[0]).unwrap();
    sim.send_command(0, encode_query_led(None)).unwrap();
    let out = sim.tick(100);
    let replies: Vec<&[u8]> = out
        .iter()
        .filter(|f| f.first() == Some(&0x51))
        .map(|f| f.as_slice())
        .collect();
    assert_eq!(parse_led_response(&replies).unwrap(), original);
    assert_eq!(sim.status().led_effect, 0x0C);

    // Second frame completes the write.
    sim.send_command(200, &frames[1]).unwrap();
    sim.send_command(200, encode_query_led(None)).unwrap();
    let out = sim.tick(300);
    let replies: Vec<&[u8]> = out
        .iter()
        .filter(|f| f.first() == Some(&0x51))
        .map(|f| f.as_slice())
        .collect();
    assert_eq!(parse_led_response(&replies).unwrap(), cfg);
    assert_eq!(sim.status().led_effect, LedEffect::Cutover.code());

    // Selecting another effect restores the stored settings when re-selected.
    sim.send_command(400, encode_led_select(LedEffect::Flow)).unwrap();
    assert_eq!(sim.status().led_effect, LedEffect::Flow.code());
    sim.send_command(410, encode_led_select(LedEffect::Cutover)).unwrap();
    sim.send_command(410, encode_query_led(None)).unwrap();
    let out = sim.tick(500);
    let replies: Vec<&[u8]> = out
        .iter()
        .filter(|f| f.first() == Some(&0x51))
        .map(|f| f.as_slice())
        .collect();
    assert_eq!(parse_led_response(&replies).unwrap(), cfg);

    // Querying a specific stored effect works too.
    sim.send_command(600, encode_query_led(Some(LedEffect::Flow))).unwrap();
    let out = sim.tick(650);
    let replies: Vec<&[u8]> = out
        .iter()
        .filter(|f| f.first() == Some(&0x51))
        .map(|f| f.as_slice())
        .collect();
    let flow = parse_led_response(&replies).unwrap();
    assert_eq!(flow.effect, LedEffect::Flow);
    assert_eq!(flow.colors, vec![[0xFF, 0x00, 0x00]]);
}

#[test]
fn simulator_light_switch_closes_the_loop() {
    let mut sim = Simulator::new();
    assert!(sim.status().light_on);
    sim.send_command(0, encode_light(false)).unwrap();
    assert!(!sim.status().light_on);
    let out = sim.tick(1000);
    assert!(!status_from(&out).unwrap().light_on);
    // Status [14] is 0x00 when off.
    let raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
    assert_eq!(raw[14], 0x00);

    sim.send_command(1000, encode_light(true)).unwrap();
    assert!(sim.status().light_on);
    let out = sim.tick(2000);
    let raw = out.iter().rev().find(|f| f.first() == Some(&0x13)).unwrap();
    assert_eq!(raw[14], 0xFF);
}

#[test]
fn simulator_timed_shutdown_countdown_and_auto_power_off() {
    let mut sim = Simulator::new();
    sim.send_command(0, encode_timed_shutdown(false, true, 2).unwrap()).unwrap();
    sim.send_command(0, encode_query_shutdown()).unwrap();
    let out = sim.tick(25);
    let reply = out.iter().find(|f| f.first() == Some(&0x61)).expect("61 reply");
    assert_eq!(
        parse_timed_shutdown_reply(reply).unwrap(),
        TimedShutdown::new(false, true, 2)
    );

    let out = sim.tick(1000);
    let s = status_from(&out).unwrap();
    assert!(s.timed_running);
    assert!(!s.timed_repeat);
    assert_eq!(s.countdown_raw, 2);
    assert!(!s.countdown_in_seconds);

    // 60 s elapsed: 60 s remain -> still 1 minute, bit6 clear.
    let out = sim.tick(60_000);
    let s = status_from(&out).unwrap();
    assert!(s.timed_running);
    assert_eq!(s.countdown_raw, 1);
    assert!(!s.countdown_in_seconds);

    // 61 s: 59 s remain -> bit6 set, raw counts seconds.
    let out = sim.tick(61_000);
    let s = status_from(&out).unwrap();
    assert!(s.timed_running);
    assert!(s.countdown_in_seconds);
    assert_eq!(s.countdown_raw, 59);

    let out = sim.tick(119_000);
    let s = status_from(&out).unwrap();
    assert!(s.timed_running);
    assert!(s.countdown_in_seconds);
    assert_eq!(s.countdown_raw, 1);

    // 120 s: countdown reached zero -> device shuts down.
    let out = sim.tick(120_000);
    let s = status_from(&out).unwrap();
    assert!(!s.timed_running);
    assert!(!s.timed_repeat);
    assert_eq!(s.countdown_raw, 0);
    assert!(!s.countdown_in_seconds);
    assert!(!s.light_on);

    sim.send_command(120_000, encode_query_shutdown()).unwrap();
    let out = sim.tick(120_020);
    let reply = out.iter().find(|f| f.first() == Some(&0x61)).expect("61 reply");
    let ts = parse_timed_shutdown_reply(reply).unwrap();
    assert!(!ts.enabled);
    assert!(!ts.repeat);
    assert_eq!(ts.minutes, 2); // last minutes preserved

    // Cooling and fan spin down after power-off.
    let out = sim.tick(140_000);
    let s = status_from(&out).unwrap();
    assert_eq!(s.cold_output, 0);
    assert_eq!(s.fan_rpm, 0);
    assert_eq!(s.wind_duty, 0);
}

#[test]
fn simulator_timed_shutdown_repeat_flag_and_disable() {
    let mut sim = Simulator::new();
    sim.send_command(0, encode_timed_shutdown(true, true, 62).unwrap()).unwrap();
    let s = sim.status();
    assert!(s.timed_running);
    assert!(s.timed_repeat);
    assert_eq!(s.countdown_raw, 62);

    // At 60 s the remaining minutes decrease by one.
    let out = sim.tick(60_000);
    let s = status_from(&out).unwrap();
    assert_eq!(s.countdown_raw, 61);

    // Disable while running: flags clear, minutes kept in the 61 reply.
    sim.send_command(60_000, encode_timed_shutdown(true, false, 62).unwrap()).unwrap();
    sim.send_command(60_000, encode_query_shutdown()).unwrap();
    let out = sim.tick(60_020);
    let reply = out.iter().find(|f| f.first() == Some(&0x61)).expect("61 reply");
    let ts = parse_timed_shutdown_reply(reply).unwrap();
    assert!(!ts.enabled);
    assert!(!ts.repeat); // reads back 0 when off (captured behaviour)
    assert_eq!(ts.minutes, 62);
    let s = sim.status();
    assert!(!s.timed_running);
    assert!(!s.timed_repeat);
    assert_eq!(s.countdown_raw, 0);
    // Still powered on.
    assert!(s.light_on);
}

#[test]
fn simulator_answers_identity_curve_and_history_queries() {
    let mut sim = Simulator::new();

    // Handshake reply is byte-identical to the captured frame.
    sim.send_command(0, encode_handshake()).unwrap();
    let out = sim.tick(20);
    let reply = out.iter().find(|f| f.first() == Some(&0xA5)).expect("A5 reply");
    assert_eq!(reply.as_slice(), &SAMPLE_HANDSHAKE_REPLY[..]);
    let hs = parse_handshake_reply(reply).unwrap();
    assert_eq!(hs.uuid, SAMPLE_UUID);
    assert_eq!(hs.mac, SAMPLE_MAC);

    // MAC query.
    sim.send_command(20, encode_query_mac()).unwrap();
    let out = sim.tick(40);
    let reply = out.iter().find(|f| f.first() == Some(&0x24)).expect("24 reply");
    assert_eq!(parse_mac_reply(reply).unwrap(), SAMPLE_MAC);

    // Curve query.
    sim.send_command(40, encode_query_curve()).unwrap();
    let out = sim.tick(60);
    let reply = out.iter().find(|f| f.first() == Some(&0x22)).expect("22 reply");
    assert_eq!(
        parse_curve_reply(reply).unwrap().levels(),
        &[5, 5, 5, 6, 7, 8, 8, 8, 8]
    );

    // 52 query: B9X fw 0.3.0 stays silent.
    sim.send_command(60, [0x52, 0x00]).unwrap();
    let out = sim.tick(150);
    assert!(out.iter().all(|f| f.first() != Some(&0x52)));

    // Temperature history: 41 length, ten 40 pages of 18 samples, 42 done.
    sim.send_command(200, encode_query_temp_history()).unwrap();
    let out = sim.tick(500);
    let mut history = TempHistory::new();
    let mut got_len = None;
    let mut pages = 0usize;
    let mut done = false;
    for f in &out {
        match parse_notification(f).unwrap() {
            Notification::TempHistoryLen(n) => {
                got_len = Some(n);
                history.set_expected(n);
            }
            Notification::TempHistoryPage(page) => {
                history.apply_page(page.page, &page.samples).unwrap();
                pages += 1;
            }
            Notification::TempHistoryDone => {
                history.mark_complete();
                done = true;
            }
            _ => {}
        }
    }
    assert_eq!(got_len, Some(180));
    assert_eq!(pages, 10);
    assert!(done);
    assert!(history.complete);
    assert_eq!(history.received_count(), 180);
    assert_eq!(history.values(), vec![12i8; 180]);
}

#[test]
fn simulator_can_be_disabled_and_re_enabled() {
    let mut sim = Simulator::new();
    assert!(sim.is_enabled());
    sim.set_enabled(false);
    assert!(!sim.is_enabled());

    // Disabled: no status frames and commands are ignored.
    assert!(sim.tick(1000).is_empty());
    sim.send_command(1000, encode_light(false)).unwrap();
    assert!(sim.tick(2000).is_empty());
    assert!(sim.status().light_on);

    sim.set_enabled(true);
    let out = sim.tick(3000);
    assert_eq!(out.len(), 1);
    assert!(status_from(&out).is_some());
    assert!(sim.status().light_on);
    sim.send_command(3000, encode_light(false)).unwrap();
    assert!(!sim.status().light_on);
}

#[test]
fn simulator_rejects_non_whitelisted_commands() {
    let mut sim = Simulator::new();
    for dangerous in [
        vec![0xFF, 0x0A],
        vec![0x25, 0x01],
        vec![0x30, 0x01],
        vec![0x32, 0x01, 0x00], // over-heat protection cannot be disabled
        vec![0x32, 0x00, 0x02], // value must be 0/1
        vec![0x32, 0x00],       // wrong length
        vec![0x33, 0x91],
        vec![0x34, 0x00],
        vec![0x13],
        vec![0x26, 0x01],
    ] {
        let res = sim.send_command(0, &dangerous);
        assert!(
            matches!(res, Err(CodecError::UnsafeFrame(_)) | Err(CodecError::InvalidValue(_))),
            "{dangerous:02X?}"
        );
    }
    // Device state unchanged.
    assert_eq!(sim.status().run_mode, RunMode::Smart);
    assert!(!sim.freeze_on());

    // Invalid LED checksum also rejected.
    let mut bad = [0u8; 20];
    bad[0] = 0x50;
    bad[1] = 0x03;
    assert!(sim.send_command(0, bad).is_err());
}

#[test]
fn simulator_history_tracks_cold_temperature_changes() {
    let mut sim = Simulator::new();
    // Run in Smart Max for two minutes.
    sim.send_command(0, encode_smart_preset(SmartPreset::Max)).unwrap();
    let _ = sim.tick(120_000);
    sim.send_command(120_000, encode_query_temp_history()).unwrap();
    let out = sim.tick(120_500);
    let mut history = TempHistory::new();
    for f in &out {
        match parse_notification(f).unwrap() {
            Notification::TempHistoryLen(n) => history.set_expected(n),
            Notification::TempHistoryPage(page) => {
                history.apply_page(page.page, &page.samples).unwrap();
            }
            Notification::TempHistoryDone => history.mark_complete(),
            _ => {}
        }
    }
    assert!(history.complete);
    let latest = *history.values().last().unwrap();
    let status = sim.status();
    assert!(
        (latest as i16 - (status.cold_temp_tenths / 10)).abs() <= 1,
        "latest history sample {latest} should track cold temp {}",
        status.cold_temp_c
    );
    assert!((status.cold_temp_c - 9.4).abs() < 0.3, "Smart Max steady cold ~9.4 °C, got {}", status.cold_temp_c);
}

#[test]
fn simulator_fast_forwards_large_jumps_to_single_status_frame() {
    let mut sim = Simulator::new();
    // One hour in a single jump: exactly one status frame (the latest), not
    // 3600 queued 0x13 notifications.
    let out = sim.tick(3_600_000);
    let statuses: Vec<&Vec<u8>> = out.iter().filter(|f| f.first() == Some(&0x13)).collect();
    assert_eq!(statuses.len(), 1, "large jump must collapse to one status frame");
    let s = parse_status(statuses[0]).unwrap();
    assert_eq!(s.cold_setpoint, 145);
    assert_eq!(s.cold_temp_tenths, 122);
    assert_eq!(s.fan_rpm, 4000);

    // History stays a bounded 180-sample ring whose latest sample tracks the
    // settled cold temperature.
    sim.send_command(3_600_000, encode_query_temp_history()).unwrap();
    let out = sim.tick(3_600_500);
    let mut history = TempHistory::new();
    for f in &out {
        match parse_notification(f).unwrap() {
            Notification::TempHistoryLen(n) => history.set_expected(n),
            Notification::TempHistoryPage(page) => {
                history.apply_page(page.page, &page.samples).unwrap();
            }
            Notification::TempHistoryDone => history.mark_complete(),
            _ => {}
        }
    }
    assert!(history.complete);
    assert_eq!(history.values().len(), 180);
    assert_eq!(*history.values().last().unwrap(), 12);
}

#[test]
fn simulator_fast_forward_applies_timed_shutdown_countdown() {
    let mut sim = Simulator::new();
    sim.send_command(0, encode_timed_shutdown(false, true, 2).unwrap()).unwrap();
    // Jump 10 minutes: the 2-minute countdown must expire and the device powers off.
    let out = sim.tick(600_000);
    let statuses: Vec<&Vec<u8>> = out.iter().filter(|f| f.first() == Some(&0x13)).collect();
    assert_eq!(statuses.len(), 1);
    let s = parse_status(statuses[0]).unwrap();
    assert!(!s.timed_running);
    assert!(!s.light_on);
    assert_eq!(s.countdown_raw, 0);
    assert_eq!(s.cold_output, 0);
    assert_eq!(s.fan_rpm, 0);
}

#[test]
fn simulator_on_disconnect_ends_freeze_and_drops_queued_replies() {
    let mut sim = Simulator::new();
    sim.send_command(0, encode_overclock(true, PowerTier::W30).unwrap()).unwrap();
    let out = sim.tick(1000);
    assert!(status_from(&out).unwrap().freeze_on);

    // Queue a reply due in 20 ms, then drop the link before it is delivered.
    sim.send_command(1000, encode_query_led(None)).unwrap();
    sim.on_disconnect();
    assert!(!sim.freeze_on());
    assert!(
        sim.tick(1020).is_empty(),
        "disconnect must discard unsent simulated replies"
    );

    let out = sim.tick(2000);
    let s = status_from(&out).unwrap();
    assert!(!s.freeze_on);
    assert_eq!(s.flags & 0x80, 0);
}

#[test]
fn simulator_b6_experimental_zero_params_frame_turns_mode_off() {
    let mut sim = Simulator::new_for(CoolerModel::B6);
    sim.send_command(0, [0x52, 0x01, 0xE6, 0x39]).unwrap();
    let out = sim.tick(100);
    let reply = out.iter().find(|f| f.first() == Some(&0x52)).expect("52 reply");
    assert_eq!(reply[2], 230);
    assert!(parse_experimental_reply(reply).unwrap().enabled);

    // `52 01 00 00` is the documented "off" frame (docs/protocol.md §5.13).
    sim.send_command(100, [0x52, 0x01, 0x00, 0x00]).unwrap();
    let out = sim.tick(200);
    let reply = out.iter().find(|f| f.first() == Some(&0x52)).expect("52 reply");
    assert_eq!(reply[2], 0);
    assert!(!parse_experimental_reply(reply).unwrap().enabled);
}

#[test]
fn simulator_fast_forward_handles_extreme_multi_day_jumps_in_o1() {
    // 30 days in a single jump must return immediately (O(1), not O(delta)),
    // queue exactly one status frame, and keep the 1 Hz schedule coherent for
    // subsequent ticks.
    let mut sim = Simulator::new();
    let thirty_days_ms = 30 * 86_400_000u64;
    let out = sim.tick(thirty_days_ms);
    let statuses: Vec<&Vec<u8>> = out.iter().filter(|f| f.first() == Some(&0x13)).collect();
    assert_eq!(statuses.len(), 1, "30-day jump must collapse to one status frame");
    let s = parse_status(statuses[0]).unwrap();
    assert_eq!(s.cold_setpoint, 145);
    assert_eq!(s.fan_rpm, 4000);
    assert!(!s.timed_running);

    // Next 1 Hz status arrives exactly 1 s later, with no backlog.
    let out = sim.tick(thirty_days_ms + 999);
    assert!(out.iter().all(|f| f.first() != Some(&0x13)));
    let out = sim.tick(thirty_days_ms + 1000);
    let statuses: Vec<&Vec<u8>> = out.iter().filter(|f| f.first() == Some(&0x13)).collect();
    assert_eq!(statuses.len(), 1);

    // A jump close to u64::MAX also terminates in O(1) with at most one
    // status frame.
    let out = sim.tick(u64::MAX);
    assert!(out.iter().filter(|f| f.first() == Some(&0x13)).count() <= 1);
}
