use evolve::*;

fn engine() -> (tempfile::TempDir, std::sync::Arc<Engine>) {
    let dir = tempfile::tempdir().unwrap();
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    (dir, e)
}

#[test]
fn starts_with_a_library() {
    let (_d, e) = engine();
    let lib = e.library();
    assert!(lib.exercises.len() > 10);
    assert!(!lib.routines.is_empty());
    assert_eq!(lib.settings.theme, "Lotus");
}

#[test]
fn lifting_session_rest_and_save() {
    let (dir, e) = engine();
    let s = e.start_lifting(Some("5x5-a".into()), 1_000).unwrap();
    let l = s.lifting.unwrap();
    assert_eq!(l.exercises.len(), 3);
    assert_eq!(l.exercises[0].sets.len(), 5);

    let s = e.complete_set(0, 0, 5, 10_000).unwrap();
    let l = s.lifting.unwrap();
    assert!(l.exercises[0].sets[0].done);
    assert_eq!(l.rest_until_ms, Some(10_000 + 180_000));

    // Finishing the first exercise moves on to the next.
    for i in 1..5 {
        e.complete_set(0, i, 5, 20_000 + i as i64).unwrap();
    }
    assert_eq!(e.session().unwrap().lifting.unwrap().current, 1);

    e.set_weight(1, None, 50.0).unwrap();
    e.complete_set(1, 0, 4, 30_000).unwrap();
    let id = e.finish_session(60_000, "".into(), "good".into(), None, true).unwrap();
    assert!(e.session().is_none());
    let w = e.workout(id.clone()).unwrap();
    assert_eq!(w.name, "5×5 A");
    assert_eq!(w.duration_secs, 59.0);
    let bench = &w.lifting.as_ref().unwrap().exercises[1];
    assert_eq!(bench.sets[0].reps, 4);
    // The routine took the new weight.
    let r = e.library().routines.into_iter().find(|r| r.id == "5x5-a").unwrap();
    assert_eq!(r.exercises[1].sets[0].weight_kg, 50.0);

    // Survives a restart.
    drop(e);
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.history(HistoryFilter::default()).len(), 1);
    assert!(e.history(HistoryFilter { kinds: vec![WorkoutKind::Hike], query: "".into() }).is_empty());
}

#[test]
fn gps_filters_jitter_and_survives_restart() {
    let (dir, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    let p = |lat: f64, t: i64| TrackPoint { lat, lon: -73.97, alt: Some(30.0), t_ms: t, accuracy: 5.0, seg: 0 };
    assert!(e.add_point(p(40.7800, 0)).unwrap().kept.is_some());
    // Half a metre: jitter.
    assert!(e.add_point(p(40.780005, 1000)).unwrap().kept.is_none());
    // ~111 m north in 60 s.
    let u = e.add_point(p(40.7810, 60_000)).unwrap();
    assert!(u.kept.is_some());
    assert!((u.live.distance_m - 111.0).abs() < 2.0, "{}", u.live.distance_m);
    // A teleport is dropped.
    assert!(e.add_point(p(41.0, 61_000)).unwrap().kept.is_none());
    e.set_place_name("Central Park".into()).unwrap();

    drop(e);
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.session_track().len(), 2);
    assert_eq!(e.default_session_name(), "Central Park");
    let id = e.finish_session(120_000, "".into(), "".into(), None, false).unwrap();
    assert_eq!(e.track(id.clone()).len(), 2);
    assert!(e.gpx(id).unwrap().contains("<trkpt"));
}

#[test]
fn gps_pauses_itself_when_driven_away() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    // North at 1.5 m/s for two minutes, a fix a second.
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint { lat: 40.0 + m * deg_per_m, lon: -73.97, alt: None, t_ms: t, accuracy: 5.0, seg: 0 };
    let mut last_kept = 0;
    for s in 0..=120 {
        let u = e.add_point(p(1.5 * s as f64, s * 1000)).unwrap();
        assert!(!u.paused);
        if u.kept.is_some() {
            last_kept = s * 1000;
        }
    }
    // A GPS glitch: five seconds far off pace, then back on the trail.
    let walked = 1.5 * 120.0;
    for s in 121..=125 {
        assert!(!e.add_point(p(walked + 30.0 * (s - 120) as f64, s * 1000)).unwrap().paused);
    }
    for s in 126..=150 {
        let u = e.add_point(p(1.5 * s as f64, s * 1000)).unwrap();
        assert!(!u.paused);
        if u.kept.is_some() {
            last_kept = s * 1000;
        }
    }
    assert!(e.session().unwrap().paused_at_ms.is_none());
    let before_car = e.session().unwrap().gps.unwrap().distance_m;
    // Then into the car: 18 m/s (40 mph).
    let walked = 1.5 * 150.0;
    let mut paused_at = None;
    for s in 151..=200 {
        let u = e.add_point(p(walked + 18.0 * (s - 150) as f64, s * 1000)).unwrap();
        if u.paused {
            paused_at = Some(s);
            assert!(u.live.auto_paused);
            break;
        }
    }
    let paused_at = paused_at.expect("never paused");
    assert!(paused_at <= 175, "{paused_at}");
    let session = e.session().unwrap();
    let at = session.paused_at_ms.unwrap();
    assert!(at <= 150_000 && at >= 140_000, "{at}");
    // The trail stops there: none of the drive is in it.
    let trail = e.session_track();
    assert!(trail.last().unwrap().t_ms <= at);
    assert!(trail.last().unwrap().t_ms >= last_kept - 12_000);
    let gps = session.gps.unwrap();
    // Less up to ten seconds of walking, the distance is what it was before the drive.
    assert!(gps.distance_m <= before_car + 0.1 && gps.distance_m > before_car - 20.0, "{} {before_car}", gps.distance_m);
    // Resumed, it starts afresh.
    let resumed = e.resume(300_000).unwrap();
    assert!(!resumed.gps.unwrap().auto_paused);
}

#[test]
fn gps_pauses_itself_back_at_the_start() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    let deg_per_m = 1.0 / 111_195.0;
    // A metre or two of GPS wander, back and forth.
    let p = |m: f64, t: i64| {
        let wobble = if (t / 1000) % 2 == 0 { 2.0 } else { -2.0 };
        TrackPoint { lat: 40.0 + (m + wobble) * deg_per_m, lon: -73.97, alt: None, t_ms: t, accuracy: 8.0, seg: 0 }
    };
    // Standing at the start for five minutes before setting off doesn't pause it.
    let mut t = 0;
    while t <= 300_000 {
        assert!(!e.add_point(p(0.0, t)).unwrap().paused);
        t += 1000;
    }
    // 300 m out at 1.5 m/s and back.
    for s in 0..=200 {
        assert!(!e.add_point(p(1.5 * s as f64, t)).unwrap().paused);
        t += 1000;
    }
    for s in 0..=200 {
        assert!(!e.add_point(p(300.0 - 1.5 * s as f64, t)).unwrap().paused);
        t += 1000;
    }
    let stopped = t;
    let mut paused = None;
    while t <= stopped + 300_000 {
        let u = e.add_point(p(5.0, t)).unwrap();
        if u.paused {
            assert!(u.live.back_at_start);
            assert!(!u.live.auto_paused);
            paused = Some(t);
            break;
        }
        t += 1000;
    }
    let paused = paused.expect("never paused");
    assert!(paused - stopped >= 165_000 && paused - stopped <= 190_000, "{}", paused - stopped);
    // Paused as of when it stopped: the standing isn't counted.
    let at = e.session().unwrap().paused_at_ms.unwrap();
    assert!(at <= stopped + 2000, "{at} {stopped}");
    // Resumed there, it doesn't pause again until it's gone away and come back.
    let resumed = e.resume(t).unwrap();
    assert!(!resumed.gps.unwrap().back_at_start);
    let again = t;
    while t <= again + 300_000 {
        assert!(!e.add_point(p(5.0, t)).unwrap().paused);
        t += 1000;
    }
}

#[test]
fn gps_pauses_itself_back_at_the_start_without_fixes() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint { lat: 40.0 + m * deg_per_m, lon: -73.97, alt: None, t_ms: t, accuracy: 8.0, seg: 0 };
    let mut t = 0;
    for s in 0..=200 {
        e.add_point(p(1.5 * s as f64, t)).unwrap();
        t += 1000;
    }
    for s in 0..=200 {
        e.add_point(p(300.0 - 1.5 * s as f64, t)).unwrap();
        t += 1000;
    }
    // Indoors: no more fixes.
    assert!(!e.check_back_at_start(t + 60_000).unwrap());
    assert!(e.check_back_at_start(t + 200_000).unwrap());
    let s = e.session().unwrap();
    assert!(s.gps.unwrap().back_at_start);
    assert!(s.paused_at_ms.unwrap() <= t);
    // Away from the start, standing still doesn't pause it.
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    let mut t = 0;
    for s in 0..=200 {
        e.add_point(p(1.5 * s as f64, t)).unwrap();
        t += 1000;
    }
    assert!(!e.check_back_at_start(t + 600_000).unwrap());
}

#[test]
fn interval_program() {
    let (_d, e) = engine();
    e.start_timer(WorkoutKind::StationaryBike, TimerMode::Program, Some("hiit".into()), 0, 0).unwrap();
    let st = e.timer_status(5_000).unwrap();
    assert_eq!(st.label, "Get ready");
    assert_eq!(st.count, 2 + 10 + 1);
    // 10 s get ready + 300 s warm-up, then the first sprint.
    let st = e.timer_status(311_000).unwrap();
    assert_eq!((st.label.as_str(), st.rep, st.reps), ("All out", 1, 5));
    assert_eq!(st.step_remaining_ms, 19_000);
    // Pausing stops the clock.
    e.pause(311_000).unwrap();
    assert_eq!(e.timer_status(400_000).unwrap().step_remaining_ms, 19_000);
    e.resume(400_000).unwrap();
    let total = 10 + 300 + 5 * 140 + 300;
    let st = e.timer_status((total as i64 + 89) * 1000 + 10).unwrap();
    assert!(st.finished);
}

#[test]
fn breathing_rounds() {
    let (_d, e) = engine();
    e.start_breathing(BreathMode::Holds, 0).unwrap();
    e.breath_advance(120_000).unwrap(); // done breathing: hold
    e.breath_advance(210_000).unwrap(); // 90 s hold
    let st = e.breath_status(215_000).unwrap();
    assert_eq!(st.phase, BreathPhase::Recovery);
    assert_eq!(st.recovery_remaining_ms, 5_000);
    e.breath_advance(220_000).unwrap();
    assert_eq!(e.breath_status(220_000).unwrap().round, 2);
    let id = e.finish_session(300_000, "".into(), "".into(), None, false).unwrap();
    let w = e.workout(id).unwrap();
    assert_eq!(w.breath.unwrap().rounds[0].hold_secs, 90.0);
}

#[test]
fn paced_breathing() {
    let (_d, e) = engine();
    // Box: 4 s a side, 4 cycles.
    e.start_breathing(BreathMode::Box, 0).unwrap();
    let at = |t: i64| e.paced_breath_status(t).unwrap();
    assert_eq!((at(0).movement, at(0).cycle, at(0).cycles), (BreathMove::In, 1, 4));
    assert_eq!((at(5_000).movement, at(5_000).step_remaining_ms, at(5_000).fill), (BreathMove::HoldFull, 3_000, 1.0));
    assert_eq!((at(9_000).movement, at(12_000).movement), (BreathMove::Out, BreathMove::HoldEmpty));
    assert_eq!((at(16_000).cycle, at(16_000).index), (2, 4));
    // It stops with the activity's clock.
    e.pause(17_000).unwrap();
    assert_eq!(at(60_000).step_remaining_ms, 3_000);
    e.resume(60_000).unwrap();
    assert!(!at(43_000 + 63_999).finished);
    assert!(at(43_000 + 64_000).finished);
    // The button for breath holds does nothing here.
    assert!(e.breath_advance(61_000).unwrap().breath.unwrap().rounds.is_empty());
    let id = e.finish_session(200_000, "".into(), "".into(), None, false).unwrap();
    let w = e.workout(id).unwrap();
    assert_eq!((w.name.as_str(), w.duration_secs), ("Box breathing", 64.0));
    let b = w.breath.unwrap();
    assert_eq!((b.mode, b.cycles, b.cycles_total, b.rounds.len()), (BreathMode::Box, 4, 4, 0));

    // Equal: 4 s each way, 7 cycles; ended early, only whole cycles count.
    e.start_breathing(BreathMode::Equal, 0).unwrap();
    assert_eq!(e.paced_breath_status(0).unwrap().total_ms, 56_000);
    let id = e.finish_session(20_000, "".into(), "".into(), None, false).unwrap();
    let w = e.workout(id).unwrap();
    assert_eq!((w.duration_secs, w.breath.unwrap().cycles), (20.0, 2));

    // 4-7-8, 4 cycles.
    e.start_breathing(BreathMode::FourSevenEight, 0).unwrap();
    let st = e.paced_breath_status(11_000).unwrap();
    assert_eq!((st.movement, st.step_remaining_ms, st.total_ms), (BreathMove::Out, 8_000, 76_000));
    e.discard_session().unwrap();

    e.start_breathing(BreathMode::Holds, 0).unwrap();
    assert!(e.paced_breath_status(0).is_none());
}

#[test]
fn breathing_from_before_the_kinds_is_breath_holds() {
    let b: BreathLog = serde_json::from_str(r#"{"rounds":[{"breaths":40,"hold_secs":90.0,"recovery_secs":10}]}"#).unwrap();
    assert_eq!((b.mode, b.rounds.len()), (BreathMode::Holds, 1));
    let s: BreathSession = serde_json::from_str(
        r#"{"phase":"hold","phase_started_ms":5,"round":1,"rounds":[],"target_breaths":40,"recovery_secs":10,"pace_secs":2.5}"#,
    )
    .unwrap();
    assert_eq!(s.mode, BreathMode::Holds);
    let s: Settings = serde_json::from_str("{}").unwrap();
    assert_eq!((s.breath_equal_secs, s.breath_equal_cycles, s.breath_box_secs, s.breath_box_cycles), (4, 7, 4, 4));
    assert_eq!(s.breath_four_seven_eight_cycles, 4);
}

#[test]
fn nerve_gliding_sets_a_side() {
    let (_d, e) = engine();
    let s = e.start_nerve_glide(0).unwrap();
    let n = s.nerve.unwrap();
    assert_eq!(n.glides.len(), glide_catalogue().len());
    assert_eq!((n.glides[0].target_sets, n.glides[0].reps), (2, 8));
    e.set_glide_sets(0, true, 2, 1000).unwrap();
    e.set_glide_sets(0, false, 5, 2000).unwrap(); // no more than the target
    let s = e.set_glide_sets(1, true, 1, 3000).unwrap();
    let n = s.nerve.unwrap();
    assert_eq!((n.glides[0].left_sets, n.glides[0].right_sets, n.glides[1].left_sets), (2, 2, 1));
    let id = e.finish_session(300_000, "".into(), "".into(), None, false).unwrap();
    let w = e.workout(id).unwrap();
    assert_eq!(w.kind, WorkoutKind::NerveGlide);
    assert_eq!(w.name, "Nerve gliding");
    assert_eq!(w.nerve.unwrap().sets_done(), 5);
}

#[test]
fn only_the_chosen_glides() {
    let (_d, e) = engine();
    let mut s = e.library().settings;
    s.glides = vec!["sciatic".into()];
    s.glide_sets = 1;
    e.set_settings(s).unwrap();
    let n = e.start_nerve_glide(0).unwrap().nerve.unwrap();
    assert_eq!(n.glides.len(), 1);
    assert_eq!((n.glides[0].glide.as_str(), n.glides[0].target_sets), ("sciatic", 1));
}

#[test]
fn old_breath_pace_is_quickened_once() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("data.json");
    std::fs::write(&path, r#"{"version":1,"settings":{"breath_pace_secs":3.0}}"#).unwrap();
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    let s = e.library().settings;
    // 2.5 s, then 5% faster.
    assert_eq!(s.breath_pace_secs, 2.38);
    assert!(s.breath_pace_revised && s.breath_pace_faster);
    // Chosen again after that, 3 s stays.
    e.set_settings(Settings { breath_pace_secs: 3.0, ..s }).unwrap();
    drop(e);
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.library().settings.breath_pace_secs, 3.0);
    // Any other pace was a choice: it's left alone.
    std::fs::write(&path, r#"{"version":1,"settings":{"breath_pace_secs":3.5}}"#).unwrap();
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.library().settings.breath_pace_secs, 3.33);
}

#[test]
fn breath_speed_slider_keeps_its_place_in_the_breath() {
    let (_d, e) = engine();
    e.set_settings(Settings { breath_pace_secs: 2.0, ..e.library().settings }).unwrap();
    e.start_breathing(BreathMode::Holds, 0).unwrap();
    // Three and a half breaths in.
    let before = e.breath_status(7_000).unwrap();
    assert_eq!((before.breaths_guided, before.breath_progress), (3, 0.5));
    e.set_breath_speed(25, 7_000).unwrap();
    let after = e.breath_status(7_000).unwrap();
    assert_eq!(after.guide_secs, 1.6);
    assert_eq!((after.breaths_guided, after.breath_progress), (3, 0.5));
    assert_eq!(e.breath_status(8_600).unwrap().breaths_guided, 4);
    // It goes no further than 25%.
    e.set_breath_speed(-90, 8_600).unwrap();
    assert_eq!(e.breath_status(8_600).unwrap().guide_secs, 2.0 / 0.75);
}

#[test]
fn export_and_import() {
    let (_d, e) = engine();
    e.add_body_weight(1_000, 80.0, "".into()).unwrap();
    e.log_manual(WorkoutKind::Meditation, "".into(), 5_000, 600.0, None, "".into()).unwrap();
    e.start_gps(WorkoutKind::Walk, 10_000).unwrap();
    e.add_point(TrackPoint { lat: 1.0, lon: 1.0, alt: None, t_ms: 10_000, accuracy: 3.0, seg: 0 }).unwrap();
    e.finish_session(20_000, "Walk".into(), "".into(), None, false).unwrap();
    let json = e.export_json(30_000).unwrap();

    let (_d2, other) = engine();
    other.log_manual(WorkoutKind::Run, "Mine".into(), 1, 60.0, Some(1000.0), "".into()).unwrap();
    let r = other.import_json(json.clone(), false).unwrap();
    assert_eq!(r.workouts, 2);
    assert_eq!(r.body_weights, 1);
    assert_eq!(other.history(HistoryFilter::default()).len(), 3);
    // Merging again adds nothing.
    assert_eq!(other.import_json(json.clone(), false).unwrap().workouts, 0);
    other.import_json(json, true).unwrap();
    let h = other.history(HistoryFilter::default());
    assert_eq!(h.len(), 2);
    let walk = h.iter().find(|w| w.kind == WorkoutKind::Walk).unwrap();
    assert_eq!(other.track(walk.id.clone()).len(), 1);
    assert!(other.import_json("{}".into(), false).is_err());
}

#[test]
fn graphs() {
    let (_d, e) = engine();
    e.add_body_weight(2_000, 80.0, "".into()).unwrap();
    e.add_body_weight(1_000, 81.0, "".into()).unwrap();
    let q = |metric| GraphQuery { metric, exercise_id: Some("squat".into()), kinds: vec![], since_ms: None, clock: vec![] };
    let g = e.graph(q(Metric::BodyWeight));
    assert_eq!(g.points.len(), 2);
    assert!(g.points[0].t_ms < g.points[1].t_ms);
    assert_eq!(g.unit, "lb");

    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.set_weight(0, None, 100.0).unwrap();
    e.complete_set(0, 0, 5, 1).unwrap();
    e.complete_set(0, 1, 3, 2).unwrap();
    e.finish_session(100, "".into(), "".into(), None, false).unwrap();
    let g = e.graph(q(Metric::ExerciseOneRepMax));
    assert_eq!(g.points.len(), 1);
    let expect = weight_in(100.0 * (1.0 + 5.0 / 30.0), WeightUnit::Lb);
    assert!((g.points[0].value - expect).abs() < 1e-6);
    let g = e.graph(q(Metric::WorkoutsPerWeek));
    assert_eq!(g.points.len(), 1);
}

#[test]
fn file_names() {
    assert_eq!(export_file_name("auto".into(), 1_700_000_000_000, -300), "evolve-auto-2023-11-14_171320.json");
}

#[test]
fn weeks_start_on_sunday() {
    let (_d, e) = engine();
    const DAY: i64 = 86_400_000;
    // 2023-11-12 was a Sunday; log a workout on Sunday and one on Monday.
    let sunday = 1_699_747_200_000i64;
    e.log_manual(WorkoutKind::Meditation, "".into(), sunday + 3_600_000, 600.0, None, "".into()).unwrap();
    e.log_manual(WorkoutKind::Meditation, "".into(), sunday + DAY + 3_600_000, 600.0, None, "".into()).unwrap();
    let q = GraphQuery { metric: Metric::WorkoutsPerWeek, exercise_id: None, kinds: vec![], since_ms: None, clock: vec![] };

    // Weeks start on Sunday: both in one week, which starts that Sunday,
    // even with an old Monday setting.
    let mut s = e.library().settings;
    s.week_start_day = 1;
    e.set_settings(s).unwrap();
    let g = e.graph(q);
    assert_eq!(g.points.len(), 1);
    assert_eq!(g.points[0].t_ms, sunday);
    assert_eq!(g.points[0].value, 2.0);
}

#[test]
fn old_settings_take_new_defaults() {
    let s: Settings = serde_json::from_str(r#"{"theme":"Iris","week_start_day":1}"#).unwrap();
    assert_eq!(s.theme, "Iris");
    assert_eq!(s.week_start_day, 1);
    assert_eq!(s.auto_export_keep, 10);
    assert_eq!(s.map_mode, MapMode::Auto);
    assert_eq!(s.map_light_style, "Bright");
    assert_eq!(s.map_dark_style, "Midnight");
    assert_eq!(s.contrast, Contrast::Standard);
    assert_eq!(s.activity_sort, ActivitySort::Standard);
    assert!(s.activity_order.is_empty());
    assert!(s.collapsed_groups.is_empty());
    assert!(s.reminders.is_empty());
    let back: Settings = serde_json::from_str(&serde_json::to_string(&s).unwrap()).unwrap();
    assert_eq!(back, s);
}

#[test]
fn car_rides_never_pause_and_stay_out_of_the_trends() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Drive, 0).unwrap();
    // 30 m/s (67 mph) for two minutes.
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint { lat: 40.0 + m * deg_per_m, lon: -73.97, alt: None, t_ms: t, accuracy: 5.0, seg: 0 };
    for s in 0..=120 {
        assert!(!e.add_point(p(30.0 * s as f64, s * 1000)).unwrap().paused);
    }
    let gps = e.session().unwrap().gps.unwrap();
    assert!((gps.distance_m - 3600.0).abs() < 50.0, "{}", gps.distance_m);
    // Steps aren't counted in a car.
    assert_eq!(e.add_steps(40).unwrap().gps.unwrap().steps, 0);
    e.finish_session(121_000, "".into(), "".into(), None, false).unwrap();
    e.log_manual(WorkoutKind::Run, "".into(), 200_000, 1800.0, Some(5000.0), "".into()).unwrap();

    let q = |metric, kinds: Vec<WorkoutKind>| GraphQuery { metric, exercise_id: None, kinds, since_ms: None, clock: vec![] };
    assert_eq!(e.graph(q(Metric::WorkoutsPerWeek, vec![])).points[0].value, 1.0);
    assert_eq!(e.graph(q(Metric::Distance, vec![])).points.len(), 1);
    assert_eq!(e.graph(q(Metric::Duration, vec![])).points.len(), 1);
    // Asked for by name, it's there.
    assert_eq!(e.graph(q(Metric::Distance, vec![WorkoutKind::Drive])).points.len(), 1);
    // Still in the history.
    assert_eq!(e.history(HistoryFilter::default()).len(), 2);
}

#[test]
fn steps_count_while_not_paused() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    e.add_steps(120).unwrap();
    e.pause(10_000).unwrap();
    e.add_steps(50).unwrap();
    e.resume(20_000).unwrap();
    assert_eq!(e.add_steps(30).unwrap().gps.unwrap().steps, 150);
    let id = e.finish_session(60_000, "".into(), "".into(), None, false).unwrap();
    let w = e.workout(id).unwrap();
    assert_eq!(w.gps.as_ref().unwrap().steps, Some(150));
    let g = e.graph(GraphQuery { metric: Metric::Steps, exercise_id: None, kinds: vec![], since_ms: None, clock: vec![] });
    assert_eq!(g.points.len(), 1);
    assert_eq!(g.points[0].value, 150.0);
}

#[test]
fn activities_order_as_chosen() {
    let (_dir, e) = engine();
    assert_eq!(e.home_kinds(ActivitySort::Standard, vec![]), WorkoutKind::ALL.to_vec());
    e.log_manual(WorkoutKind::Meditation, "".into(), 1_000, 600.0, None, "".into()).unwrap();
    e.log_manual(WorkoutKind::Meditation, "".into(), 2_000, 600.0, None, "".into()).unwrap();
    e.log_manual(WorkoutKind::Run, "".into(), 3_000, 600.0, None, "".into()).unwrap();
    let set = |sort, order: Vec<WorkoutKind>| e.home_kinds(sort, order);
    let k = set(ActivitySort::MostUsed, vec![]);
    assert_eq!(&k[..3], &[WorkoutKind::Meditation, WorkoutKind::Run, WorkoutKind::Lifting]);
    let k = set(ActivitySort::Recent, vec![]);
    assert_eq!(&k[..3], &[WorkoutKind::Run, WorkoutKind::Meditation, WorkoutKind::Lifting]);
    let k = set(ActivitySort::Alphabetical, vec![]);
    assert_eq!(&k[..3], &[WorkoutKind::Bike, WorkoutKind::Boat, WorkoutKind::Breathing]);
    let k = set(ActivitySort::Manual, vec![WorkoutKind::Breathing, WorkoutKind::Hike]);
    assert_eq!(&k[..3], &[WorkoutKind::Breathing, WorkoutKind::Hike, WorkoutKind::Lifting]);
    assert_eq!(k.len(), WorkoutKind::ALL.len());
}

#[test]
fn period_summary_totals_a_stretch_of_days() {
    let (_d, e) = engine();
    const DAY: i64 = 86_400_000;
    // Days 10, 11, 12 and late on 13 (a four-day streak), plus a drive and one outside.
    e.log_manual(WorkoutKind::Walk, "".into(), 10 * DAY + 1, 1800.0, Some(3000.0), "".into()).unwrap();
    e.log_manual(WorkoutKind::Walk, "".into(), 11 * DAY + 1, 3600.0, Some(5000.0), "".into()).unwrap();
    e.log_manual(WorkoutKind::Run, "".into(), 12 * DAY + 1, 1200.0, Some(4000.0), "".into()).unwrap();
    e.log_manual(WorkoutKind::Meditation, "".into(), 12 * DAY + 2, 600.0, None, "".into()).unwrap();
    let longest = e.log_manual(WorkoutKind::Bike, "".into(), 14 * DAY - 3_600_000, 5400.0, Some(20_000.0), "".into()).unwrap();
    e.log_manual(WorkoutKind::Drive, "".into(), 14 * DAY + 2, 7200.0, Some(90_000.0), "".into()).unwrap();
    e.log_manual(WorkoutKind::Walk, "".into(), 40 * DAY, 600.0, Some(1000.0), "".into()).unwrap();

    let s = e.period_summary(10 * DAY, 20 * DAY, vec![]);
    assert_eq!(s.activities, 5);
    assert_eq!(s.active_days, 4);
    assert_eq!(s.longest_streak_days, 4);
    assert_eq!(s.total_secs, 1800.0 + 3600.0 + 1200.0 + 600.0 + 5400.0);
    assert_eq!(s.distance_m, 32_000.0);
    assert_eq!(s.on_foot_m, 12_000.0);
    assert_eq!(s.meditation_secs, 600.0);
    assert_eq!(s.longest_id.as_deref(), Some(longest.as_str()));
    assert_eq!(s.farthest_m, 20_000.0);
    // The drive has its row but stays out of the totals.
    assert_eq!(s.by_kind[0].kind, WorkoutKind::Walk);
    assert_eq!(s.by_kind[0].count, 2);
    assert_eq!(s.by_kind[0].distance_m, 8000.0);
    assert!(s.by_kind.iter().any(|k| k.kind == WorkoutKind::Drive && k.distance_m == 90_000.0));

    // Days end at local midnight: two hours east, the ride is on day 14.
    let s = e.period_summary(10 * DAY, 20 * DAY, vec![ClockChange { from_ms: 0, utc_offset_min: 120 }]);
    assert_eq!(s.longest_streak_days, 3);
    assert_eq!(e.period_summary(50 * DAY, 60 * DAY, vec![]), PeriodSummary::default());
}

#[test]
fn plane_rides_keep_fast_fixes_and_are_thinned_when_saved() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Plane, 0).unwrap();
    // 240 m/s (537 mph) due north for five minutes, a fix a second.
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint { lat: 40.0 + m * deg_per_m, lon: -73.97, alt: Some(10_000.0), t_ms: t, accuracy: 8.0, seg: 0 };
    for s in 0..=300 {
        let u = e.add_point(p(240.0 * s as f64, s * 1000)).unwrap();
        assert!(!u.paused);
        assert!(u.kept.is_some(), "fix {s} was dropped");
    }
    let gps = e.session().unwrap().gps.unwrap();
    assert!((gps.distance_m - 72_000.0).abs() < 100.0, "{}", gps.distance_m);
    let id = e.finish_session(301_000, "".into(), "".into(), None, false).unwrap();
    // A straight line: only its ends are kept, but the distance is as measured.
    assert_eq!(e.track(id.clone()).len(), 2);
    let w = e.workout(id).unwrap();
    assert!((w.distance().unwrap() - 72_000.0).abs() < 100.0);
    assert!(!w.kind.is_fitness());
}

#[test]
fn a_saved_track_can_be_thinned() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    // A zigzag walk: 2 m/s east, swaying 3 m north and south every 10 s.
    let deg = 1.0 / 111_195.0;
    for s in 0..=600i64 {
        let sway = if (s / 10) % 2 == 0 { 0.0 } else { 3.0 };
        let pt = TrackPoint { lat: 40.0 + sway * deg, lon: -73.97 + 2.0 * s as f64 * deg / 0.766, alt: None, t_ms: s * 1000, accuracy: 4.0, seg: 0 };
        e.add_point(pt).unwrap();
    }
    let id = e.finish_session(601_000, "".into(), "".into(), None, false).unwrap();
    let all = e.track(id.clone()).len() as u32;
    let distance = e.workout(id.clone()).unwrap().distance().unwrap();
    let same = e.thin_preview(id.clone(), 0.0);
    assert_eq!((same.kept, same.total), (all, all));
    let fine = e.thin_preview(id.clone(), 1.0);
    let coarse = e.thin_preview(id.clone(), 10.0);
    assert!(coarse.kept < fine.kept && fine.kept < all, "{} {} {all}", coarse.kept, fine.kept);
    assert!(coarse.bytes < fine.bytes && fine.bytes < fine.total_bytes);
    // Nothing changes until it's thinned for good.
    assert_eq!(e.track(id.clone()).len() as u32, all);
    assert_eq!(e.thin_track(id.clone(), 10.0).unwrap(), coarse.kept);
    assert_eq!(e.track(id.clone()).len() as u32, coarse.kept);
    let w = e.workout(id).unwrap();
    assert_eq!(w.gps.as_ref().unwrap().point_count, coarse.kept);
    assert_eq!(w.distance().unwrap(), distance);
}

#[test]
fn a_route_drawn_after_the_fact() {
    let (_dir, e) = engine();
    let stops = vec![LatLon { lat: -24.0, lon: 31.5 }, LatLon { lat: -24.01, lon: 31.5 }, LatLon { lat: -24.01, lon: 31.51 }];
    assert!(e.log_route(WorkoutKind::Drive, "".into(), 1_000, 3600.0, stops[..1].to_vec(), "".into()).is_err());
    let id = e.log_route(WorkoutKind::Drive, "Safari".into(), 1_000, 3600.0, stops.clone(), "Lions".into()).unwrap();
    let w = e.workout(id.clone()).unwrap();
    assert_eq!(w.name, "Safari");
    assert!(w.manual);
    let d = w.distance().unwrap();
    assert!((d - route_length_m(stops.clone())).abs() < 1.0);
    assert!((d - 2129.0).abs() < 20.0, "{d}");
    let t = e.track(id);
    assert_eq!(t.len(), 3);
    assert_eq!(t[0].t_ms, 1_000);
    assert_eq!(t[2].t_ms, 3_601_000);
    // Times go by distance: the first leg is 1112 m of the 2129.
    assert!((t[1].t_ms - 1_881_000).abs() < 10_000, "{}", t[1].t_ms);
    // Out of the trends, in the history.
    assert_eq!(e.history(HistoryFilter::default()).len(), 1);

    // A flight's long leg follows the great circle.
    let flight = vec![LatLon { lat: 40.64, lon: -73.78 }, LatLon { lat: 51.47, lon: -0.45 }];
    let id = e.log_route(WorkoutKind::Plane, "".into(), 0, 7.0 * 3600.0, flight, "".into()).unwrap();
    assert_eq!(e.workout(id.clone()).unwrap().name, "Plane ride");
    let t = e.track(id);
    assert!(t.len() > 100);
    assert!(t.iter().any(|p| p.lat > 51.6));
}

#[test]
fn activities_gather_in_groups() {
    let (_dir, e) = engine();
    let groups = e.home_groups(ActivitySort::Standard, vec![]);
    let names: Vec<_> = groups.iter().map(|g| g.group).collect();
    assert_eq!(
        names,
        vec![ActivityGroup::BodyWork, ActivityGroup::Mind, ActivityGroup::OnFoot, ActivityGroup::Biking, ActivityGroup::Vehicles]
    );
    assert_eq!(groups[4].kinds, vec![WorkoutKind::Drive, WorkoutKind::Plane, WorkoutKind::Boat]);
    assert_eq!(groups[0].kinds, vec![WorkoutKind::Lifting, WorkoutKind::NerveGlide]);
    assert_eq!(groups.iter().map(|g| g.kinds.len()).sum::<usize>(), WorkoutKind::ALL.len());
    // The most used activity's group comes first, that activity first in it.
    e.log_manual(WorkoutKind::Boat, "".into(), 1_000, 600.0, None, "".into()).unwrap();
    let groups = e.home_groups(ActivitySort::MostUsed, vec![]);
    assert_eq!(groups[0].group, ActivityGroup::Vehicles);
    assert_eq!(groups[0].kinds[0], WorkoutKind::Boat);
    assert_eq!(groups[0].label, "Vehicle");
}

#[test]
fn a_late_start_is_filled_in_and_stops_are_marked() {
    let (dir, e) = engine();
    // A boat ride recorded late: it began at the dock (40.0, -73.97), but the
    // recording began 2 km out. North 1 km at 5 m/s, 20 minutes stopped for a
    // swim (the boat swinging about), then 3 km back to the dock.
    let t0 = 10_000_000;
    e.start_gps(WorkoutKind::Boat, t0).unwrap();
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint {
        lat: 40.0 + m * deg_per_m,
        lon: -73.97,
        alt: None,
        t_ms: t,
        accuracy: 5.0,
        seg: 0,
    };
    let mut t = t0;
    let mut fed = vec![];
    for s in 0..=200 {
        t = t0 + s * 1000;
        fed.push(p(2000.0 + 5.0 * s as f64, t));
    }
    for k in 1..=24 {
        t += 50_000;
        fed.push(p(3000.0 + if k % 2 == 0 { 12.0 } else { -12.0 }, t));
    }
    for s in 1..=600 {
        t += 1000;
        fed.push(p(3000.0 - 5.0 * s as f64, t));
    }
    for q in &fed {
        e.add_point(q.clone()).unwrap();
    }
    let id = e
        .finish_session(t + 1000, "Harbour".into(), "".into(), None, false)
        .unwrap();
    // Something else that day, between when the ride really began and when it was recorded.
    let other = e
        .log_manual(
            WorkoutKind::Meditation,
            "".into(),
            t0 - 200_000,
            600.0,
            None,
            "".into(),
        )
        .unwrap();
    assert_eq!(e.history(HistoryFilter::default())[0].id, id);

    let before = e.workout(id.clone()).unwrap();
    let late = e.late_start(id.clone()).unwrap();
    assert!((late.gap_m - 2000.0).abs() < 10.0, "{}", late.gap_m);
    assert!(late.filled.is_none());
    // At the ride's own speed, about 7 minutes.
    assert!(
        (300.0..=600.0).contains(&late.suggested_secs),
        "{}",
        late.suggested_secs
    );

    // The swim is a stop (waiting at the start or after arriving wouldn't be).
    let track = e.track(id.clone());
    let stops = find_stops(track.clone());
    assert_eq!(stops.len(), 1, "{stops:?}");
    assert!(stops[0].to_ms - stops[0].from_ms >= 19 * 60_000);
    assert!(((stops[0].lat - 40.0) / deg_per_m - 3000.0).abs() < 20.0);

    // While it was under way, the swim showed as soon as it was 10 minutes
    // long, still going on.
    let cut = fed.iter().position(|q| q.t_ms > stops[0].from_ms + 11 * 60_000).unwrap();
    assert!(find_stops(fed[..cut].to_vec()).is_empty());
    let live = find_stops_so_far(fed[..cut].to_vec());
    assert_eq!(live.len(), 1, "{live:?}");
    assert_eq!(live[0].from_ms, stops[0].from_ms);

    // A preview changes nothing.
    let preview = e.late_start_preview(id.clone(), 420.0);
    assert_eq!(preview[0].seg, FILLED_SEG);
    assert!(((preview[0].lat - 40.0) / deg_per_m).abs() < 1.0); // from the dock
    assert_eq!(e.track(id.clone()).len(), track.len());

    e.fill_late_start(id.clone(), 420.0).unwrap();
    let w = e.workout(id.clone()).unwrap();
    let f = w.gps.as_ref().unwrap().filled_start.clone().unwrap();
    assert!((f.distance_m - 2000.0).abs() < 10.0);
    assert_eq!(w.started_at_ms, t0 - 420_000);
    assert!((w.duration_secs - before.duration_secs - 420.0).abs() < 0.01);
    let g = w.gps.as_ref().unwrap();
    assert!((g.distance_m - before.gps.as_ref().unwrap().distance_m - f.distance_m).abs() < 0.01);
    assert!((g.start_lat - 40.0).abs() < 1e-6);
    // It started before the meditation now.
    assert_eq!(e.history(HistoryFilter::default())[0].id, other);
    let filled = e.track(id.clone());
    assert_eq!(filled[0].seg, FILLED_SEG);
    assert_eq!(filled[0].t_ms, t0 - 420_000);
    assert_eq!(find_stops(filled.clone()).len(), 1);
    assert!(e.late_start(id.clone()).unwrap().filled.is_some());
    // Thinning keeps the filled-in start apart, and the stop.
    e.thin_track(id.clone(), 1000.0).unwrap();
    let thin = e.track(id.clone());
    assert!(thin.iter().any(|p| p.seg == FILLED_SEG));
    assert_eq!(find_stops(thin).len(), 1);

    // Filled in again with another time: replaced, not added to.
    e.fill_late_start(id.clone(), 600.0).unwrap();
    let w2 = e.workout(id.clone()).unwrap();
    assert_eq!(w2.started_at_ms, t0 - 600_000);
    assert!((w2.duration_secs - before.duration_secs - 600.0).abs() < 0.01);

    // And taken off again, after a restart: as recorded.
    drop(e);
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    e.unfill_late_start(id.clone()).unwrap();
    let w3 = e.workout(id.clone()).unwrap();
    assert_eq!(w3.started_at_ms, before.started_at_ms);
    assert!((w3.duration_secs - before.duration_secs).abs() < 0.01);
    let (g3, g0) = (w3.gps.unwrap(), before.gps.unwrap());
    assert!((g3.distance_m - g0.distance_m).abs() < 0.01);
    assert!((g3.moving_secs - g0.moving_secs).abs() < 0.01);
    assert_eq!((g3.start_lat, g3.filled_start), (g0.start_lat, None));
    assert!(e.track(id.clone()).iter().all(|p| p.seg != FILLED_SEG));
    assert_eq!(e.history(HistoryFilter::default())[0].id, id);
}

#[test]
fn no_late_start_for_a_round_trip_or_a_drawn_route() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint {
        lat: 40.0 + m * deg_per_m,
        lon: -73.97,
        alt: None,
        t_ms: t,
        accuracy: 5.0,
        seg: 0,
    };
    for s in 0..=300 {
        let m = if s <= 150 { s as f64 } else { 300.0 - s as f64 };
        e.add_point(p(m, s * 1000)).unwrap();
    }
    let id = e
        .finish_session(301_000, "".into(), "".into(), None, false)
        .unwrap();
    assert!(e.late_start(id).is_none());
    let drawn = e
        .log_route(
            WorkoutKind::Boat,
            "".into(),
            0,
            600.0,
            vec![
                LatLon {
                    lat: 40.0,
                    lon: -73.97,
                },
                LatLon {
                    lat: 40.1,
                    lon: -73.97,
                },
            ],
            "".into(),
        )
        .unwrap();
    assert!(e.late_start(drawn).is_none());
}

#[test]
fn the_speed_shown_is_the_speed_now_not_the_average() {
    let (_dir, e) = engine();
    e.start_gps(WorkoutKind::Plane, 0).unwrap();
    let deg_per_m = 1.0 / 111_195.0;
    let p = |m: f64, t: i64| TrackPoint { lat: 40.0 + m * deg_per_m, lon: -73.97, alt: None, t_ms: t, accuracy: 8.0, seg: 0 };
    // A long taxi at 10 m/s, then a takeoff run up to 80 m/s, without the GPS's own speed:
    // the speed follows within a few seconds, though the average is still low.
    let mut m = 0.0;
    let mut t = 0;
    for _ in 0..300 {
        m += 10.0;
        t += 1000;
        e.add_point(p(m, t)).unwrap();
    }
    for _ in 0..10 {
        m += 80.0;
        t += 1000;
        e.add_point(p(m, t)).unwrap();
    }
    let g = e.session().unwrap().gps.unwrap();
    assert!((g.speed_mps - 80.0).abs() < 1.0, "{}", g.speed_mps);
    assert!(g.distance_m / g.moving_secs < 15.0);
    assert_eq!(g.speed_at_ms, Some(t));
    // With the GPS's own speed: it's taken (eased), and slowing down shows at once.
    for _ in 0..8 {
        m += 70.0;
        t += 1000;
        e.add_fix(p(m, t), Some(70.0)).unwrap();
    }
    let g = e.session().unwrap().gps.unwrap();
    assert!((g.speed_mps - 70.0).abs() < 0.5, "{}", g.speed_mps);
    for _ in 0..8 {
        m += 5.0;
        t += 1000;
        e.add_fix(p(m, t), Some(5.0)).unwrap();
    }
    let g = e.session().unwrap().gps.unwrap();
    assert!((g.speed_mps - 5.0).abs() < 0.5, "{}", g.speed_mps);
}

#[test]
fn reminders_are_kept_in_the_settings() {
    let (_dir, e) = engine();
    let s = e.library().settings;
    let r = Reminder { id: "r1".into(), kind: WorkoutKind::Run, hour: 6, minute: 45, days: vec![1, 3, 5], note: "Before work".into(), enabled: true };
    e.set_settings(Settings { reminders: vec![r.clone()], ..s }).unwrap();
    assert_eq!(e.library().settings.reminders, vec![r]);
    // One saved with only some fields still reads.
    let old: Reminder = serde_json::from_str(r#"{"id":"x","kind":"breathing","hour":21}"#).unwrap();
    assert_eq!((old.kind, old.hour, old.minute, old.enabled), (WorkoutKind::Breathing, 21, 0, true));
}

// ------------------------------------------------------------------ sleep

const HOUR: i64 = 3_600_000;
const MINUTE: i64 = 60_000;

/// A night starting `day` days in at 23:00 UTC: stages given as (kind, minutes).
fn sleep_of(id: &str, start_ms: i64, stages: &[(SleepStageKind, i64)]) -> SleepSession {
    let mut at = start_ms;
    let mut out = vec![];
    for &(kind, min) in stages {
        out.push(SleepStage { kind, from_ms: at, to_ms: at + min * MINUTE });
        at += min * MINUTE;
    }
    SleepSession { id: id.into(), source: "ohealth".into(), started_at_ms: start_ms, ended_at_ms: at, stages: out, ..Default::default() }
}

fn good_night(id: &str, day: i64) -> SleepSession {
    use SleepStageKind::*;
    let mut s = sleep_of(id, day * 24 * HOUR + 23 * HOUR, &[(Awake, 5), (Light, 130), (Deep, 90), (Rem, 50), (Awake, 5), (Light, 140), (Rem, 60)]);
    s.average_heart_rate = Some(55.0);
    s
}

fn sleep_query(metric: Metric) -> GraphQuery {
    GraphQuery { metric, exercise_id: None, kinds: vec![], since_ms: None, clock: vec![] }
}

#[test]
fn a_night_is_measured_and_scored() {
    let (_d, e) = engine();
    for day in 0..5 {
        assert_eq!(e.put_sleep(vec![good_night(&format!("n{day}"), day)]).unwrap(), 1);
    }
    let nights = e.sleep_nights();
    let n = &nights[0];
    assert_eq!(n.id, "n4");
    assert_eq!(n.asleep_secs, 470.0 * 60.0);
    assert_eq!(n.awake_secs, Some(600.0));
    assert_eq!(n.awakenings, Some(1), "falling asleep isn't waking up");
    assert_eq!(n.deep_secs, Some(90.0 * 60.0));
    let score = n.score.as_ref().unwrap();
    assert_eq!((score.total, score.label.as_str()), (91, "Excellent"), "{score:?}");
    assert_eq!(score.parts.len(), 6);
    // The first night has no usual bedtime or heart rate to compare with; the rest still make 100.
    let first = nights[4].score.as_ref().unwrap();
    assert_eq!(first.parts.len(), 4);
    assert!((first.parts.iter().map(|p| p.max_points).sum::<f64>() - 100.0).abs() < 1e-9);
}

#[test]
fn a_short_broken_late_night_scores_low() {
    use SleepStageKind::*;
    let (_d, e) = engine();
    for day in 0..4 {
        e.put_sleep(vec![good_night(&format!("n{day}"), day)]).unwrap();
    }
    // To bed at 02:00, three hours later than usual, across midnight.
    let mut bad = sleep_of("bad", 5 * 24 * HOUR + 2 * HOUR, &[(Light, 90), (Awake, 40), (Light, 80), (Awake, 30), (Rem, 20), (Light, 60)]);
    bad.average_heart_rate = Some(66.0);
    e.put_sleep(vec![bad]).unwrap();
    let n = e.sleep_nights().remove(0);
    let s = n.score.unwrap();
    assert!(s.total < 40, "{s:?}");
    assert_eq!(s.label, "Poor");
    let regular = s.parts.iter().find(|p| p.name == "Regular bedtime").unwrap();
    assert_eq!(regular.detail, "3h 0m later than usual");
}

#[test]
fn the_same_sleep_is_kept_once() {
    let (_d, e) = engine();
    let a = good_night("a", 1);
    assert_eq!(e.put_sleep(vec![a.clone()]).unwrap(), 1);
    assert_eq!(e.put_sleep(vec![a.clone()]).unwrap(), 0, "nothing new");
    // Another app's copy, with the times alone, says less.
    let copy = SleepSession { id: "copy".into(), source: "fit".into(), stages: vec![], ..a.clone() };
    assert_eq!(e.put_sleep(vec![copy.clone()]).unwrap(), 0);
    // The watch's app revises the night under a new id: it replaces the old one, and keeps the heart rate.
    let mut revised = good_night("a2", 1);
    revised.stages.pop();
    revised.ended_at_ms = revised.stages.last().unwrap().to_ms;
    revised.average_heart_rate = None;
    assert_eq!(e.put_sleep(vec![revised.clone(), copy.clone()]).unwrap(), 1);
    assert_eq!(e.put_sleep(vec![copy, revised]).unwrap(), 0, "whichever comes first");
    let nights = e.sleep_nights();
    assert_eq!(nights.len(), 1);
    assert_eq!(nights[0].id, "a2");
    assert_eq!(nights[0].average_heart_rate, Some(55.0));
}

#[test]
fn split_nights_join_and_naps_stand_apart() {
    use SleepStageKind::*;
    let (_d, e) = engine();
    let first = sleep_of("first", 23 * HOUR, &[(Light, 120), (Deep, 60)]);
    let second = sleep_of("second", first.ended_at_ms + 30 * MINUTE, &[(Light, 120), (Rem, 60)]);
    let nap = sleep_of("nap", 24 * HOUR + 15 * HOUR, &[(Light, 40)]);
    e.put_sleep(vec![nap, second, first]).unwrap();
    let nights = e.sleep_nights();
    assert_eq!(nights.len(), 2);
    assert!(nights[0].nap && nights[0].score.is_none());
    assert_eq!(e.latest_night().unwrap().id, "first");
    let n = &nights[1];
    assert!(!n.nap);
    assert_eq!(n.asleep_secs, 360.0 * 60.0);
    assert_eq!((n.awake_secs, n.awakenings), (Some(1800.0), Some(1)));
    assert_eq!(e.graph(sleep_query(Metric::SleepDuration)).points.len(), 1, "naps aren't graphed");
}

#[test]
fn going_back_to_sleep_in_the_morning_is_the_same_night() {
    use SleepStageKind::*;
    let (_d, e) = engine();
    let main = sleep_of("main", 24 * HOUR, &[(Light, 180), (Deep, 80), (Rem, 70)]);
    let later = sleep_of("later", main.ended_at_ms + 150 * MINUTE, &[(Light, 60)]);
    e.put_sleep(vec![main.clone()]).unwrap();
    let before = e.sleep_nights().remove(0).score.unwrap();
    e.put_sleep(vec![later]).unwrap();
    let nights = e.sleep_nights();
    assert_eq!(nights.len(), 1);
    let n = &nights[0];
    assert_eq!(n.asleep_secs, 390.0 * 60.0);
    assert_eq!(n.awake_secs, Some(150.0 * 60.0));
    assert_eq!(n.in_bed_secs, 390.0 * 60.0, "up isn't in bed");
    let score = n.score.as_ref().unwrap();
    let part = |s: &evolve::SleepScore, name: &str| s.parts.iter().find(|p| p.name == name).unwrap().clone();
    assert!(part(score, "Time asleep").points > part(&before, "Time asleep").points);
    let unbroken = part(score, "Unbroken sleep");
    assert_eq!(unbroken.points, 0.0);
    assert!(unbroken.detail.starts_with("long wake: 2h 30m"), "{}", unbroken.detail);

    // An evening doze isn't the start of the night, nor an afternoon nap its end.
    let (_d, e) = engine();
    let doze = sleep_of("doze", 21 * HOUR, &[(Light, 75)]);
    let main = sleep_of("main", 24 * HOUR + 30 * MINUTE, &[(Light, 300), (Deep, 180)]);
    let nap = sleep_of("nap", main.ended_at_ms + 4 * HOUR, &[(Light, 60)]);
    e.put_sleep(vec![doze, main, nap]).unwrap();
    assert_eq!(e.sleep_nights().iter().filter(|n| n.nap).count(), 1, "the nap; the doze ended the day before");
    assert_eq!(e.sleep_nights().len(), 3);
}

#[test]
fn sleep_without_stages_still_counts() {
    let (_d, e) = engine();
    e.put_sleep(vec![SleepSession { stages: vec![], ..good_night("a", 1) }]).unwrap();
    let n = e.sleep_nights().remove(0);
    assert_eq!(n.asleep_secs, 480.0 * 60.0);
    assert_eq!((n.deep_secs, n.awakenings, n.efficiency), (None, None, None));
    assert_eq!(n.score.unwrap().parts.len(), 1);
    assert!(e.graph(sleep_query(Metric::SleepDeep)).points.is_empty());
}

#[test]
fn sleep_graphs_read_the_clock_where_it_was_slept() {
    let (_d, e) = engine();
    let mut a = good_night("a", 1);
    a.utc_offset_min = -300; // To bed at 18:00 there.
    let mut b = good_night("b", 2);
    b.utc_offset_min = 120; // At 01:00.
    e.put_sleep(vec![a, b]).unwrap();
    let g = e.graph(sleep_query(Metric::SleepBedtime));
    assert_eq!(g.format, ValueFormat::Clock);
    assert_eq!(g.points.iter().map(|p| p.value).collect::<Vec<_>>(), vec![18.0 * 60.0, 25.0 * 60.0]);
    let g = e.graph(sleep_query(Metric::SleepWakeTime));
    assert_eq!(g.points[0].value, 2.0 * 60.0);
}

#[test]
fn sleep_is_saved_and_exported() {
    let (dir, e) = engine();
    e.put_sleep(vec![good_night("a", 1)]).unwrap();
    let again = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(again.sleep_nights(), e.sleep_nights());

    let json = e.export_json(0).unwrap();
    let (_d2, other) = engine();
    assert_eq!(other.import_json(json.clone(), false).unwrap().sleep, 1);
    assert_eq!(other.import_json(json.clone(), false).unwrap().sleep, 0);
    assert_eq!(other.import_json(json.clone(), true).unwrap().sleep, 1);
    assert_eq!(other.sleep_nights(), e.sleep_nights());

    // An export from before sleep still imports.
    let mut old: serde_json::Value = serde_json::from_str(&json).unwrap();
    old.as_object_mut().unwrap().remove("sleep");
    old["settings"].as_object_mut().unwrap().remove("sleep_goal_min");
    assert_eq!(other.import_json(old.to_string(), false).unwrap().sleep, 0);
    assert_eq!(other.library().settings.sleep_goal_min, 480);
}

#[test]
fn sleep_averages_by_week_month_and_year() {
    let (_d, e) = engine();
    // Woken up from on Sunday 2023-11-12 and the days around it (good_night ends the morning after).
    let sunday = 1_699_747_200_000 / (24 * HOUR);
    let short = |id: &str, wake_day: i64, min: i64| sleep_of(id, (wake_day - 1) * 24 * HOUR + 23 * HOUR, &[(SleepStageKind::Light, min)]);
    e.put_sleep(vec![
        short("last year", sunday - 330, 600),
        short("october", sunday - 20, 300),
        short("saturday", sunday - 1, 360),
        short("sunday", sunday, 420),
        short("monday", sunday + 1, 480),
        sleep_of("nap", (sunday + 1) * 24 * HOUR + 14 * HOUR, &[(SleepStageKind::Light, 40)]),
    ])
    .unwrap();
    let a = e.sleep_averages((sunday + 1) * 24 * HOUR + 20 * HOUR, 0);
    assert_eq!((a.week.nights, a.week.asleep_secs), (2, Some(450.0 * 60.0)));
    assert_eq!((a.month.nights, a.month.asleep_secs), (3, Some(420.0 * 60.0)));
    assert_eq!((a.year.nights, a.year.asleep_secs), (4, Some(390.0 * 60.0)));
    assert!(a.week.score.is_some());
    let a = e.sleep_averages((sunday + 60) * 24 * HOUR, 0);
    assert_eq!((a.week.nights, a.week.asleep_secs, a.week.score), (0, None, None));
}

#[test]
fn sleep_periods_average_each_week_month_and_year() {
    use SleepStageKind::*;
    let (_d, e) = engine();
    assert!(e.sleep_periods(SleepSpan::Week).is_empty());
    let sunday = 1_699_747_200_000 / (24 * HOUR); // 2023-11-12
    let woken = |id: &str, day: i64, stages: &[(SleepStageKind, i64)]| sleep_of(id, (day - 1) * 24 * HOUR + 23 * HOUR, stages);
    e.put_sleep(vec![
        woken("last year", sunday - 330, &[(Light, 600)]), // 2022-12-17
        woken("saturday", sunday - 1, &[(Light, 200), (Deep, 100), (Rem, 60)]),
        woken("sunday", sunday, &[(Light, 300), (Deep, 60), (Awake, 10), (Rem, 60)]),
        // Only the times: it counts for the time asleep, not for the stages.
        woken("monday", sunday + 1, &[(Asleep, 480)]),
        sleep_of("nap", (sunday + 1) * 24 * HOUR + 14 * HOUR, &[(Light, 40)]),
    ])
    .unwrap();

    let weeks = e.sleep_periods(SleepSpan::Week);
    assert_eq!(weeks.iter().map(|w| (w.first_day, w.nights)).collect::<Vec<_>>(), vec![(sunday - 330 - 6, 1), (sunday - 7, 1), (sunday, 2)]);
    let w = &weeks[2];
    assert_eq!(w.last_night_id, "monday");
    assert_eq!(w.asleep_secs, 450.0 * 60.0);
    assert_eq!((w.deep_secs, w.light_secs, w.rem_secs), (Some(3600.0), Some(300.0 * 60.0), Some(3600.0)));

    // 2022-12-01 and 2023-11-01, then 2022-01-01 and 2023-01-01.
    let firsts = |span| e.sleep_periods(span).iter().map(|p| (p.first_day, p.nights)).collect::<Vec<_>>();
    assert_eq!(firsts(SleepSpan::Month), vec![(19327, 1), (19662, 3)]);
    assert_eq!(firsts(SleepSpan::Year), vec![(18993, 1), (19358, 3)]);
}

#[test]
fn graph_cards_come_in_groups() {
    let (_d, e) = engine();
    const DAY: i64 = 24 * HOUR;
    let now = 1_699_747_200_000i64;
    assert!(e.graph_cards(None, now).is_empty(), "nothing yet, no cards");

    e.add_body_weight(now - 100 * DAY, 90.0, "".into()).unwrap();
    e.add_body_weight(now - 60 * DAY, 82.0, "".into()).unwrap();
    e.add_body_weight(now - DAY, 80.0, "".into()).unwrap();
    // 10 minutes 20 days ago, none the week after that, 20 and 30 in the last seven days.
    for (ago, min) in [(20, 10.0), (3, 20.0), (1, 30.0)] {
        e.log_manual(WorkoutKind::Meditation, "".into(), now - ago * DAY, min * 60.0, None, "".into()).unwrap();
    }
    let cards = e.graph_cards(Some(91), now);
    let card = |m: Metric| cards.iter().find(|c| c.metric == m).unwrap();
    assert!(cards.iter().all(|c| matches!(c.group, GraphGroup::Body | GraphGroup::Mind | GraphGroup::Everything)));

    let w = card(Metric::BodyWeight);
    assert_eq!(w.points.len(), 2, "only since then");
    assert!((w.change.unwrap() - weight_in(-2.0, WeightUnit::Lb)).abs() < 1e-6);
    assert!(card(Metric::SleepDuration).points.is_empty(), "its group is there, so it is");

    let m = card(Metric::MeditationMinutes);
    assert!(m.weekly);
    assert_eq!(m.points.iter().map(|p| p.value).collect::<Vec<_>>(), vec![10.0, 0.0, 50.0], "from the first one on");
    assert_eq!((m.latest, m.change), (Some(50.0), Some(30.0)));
    assert_eq!(card(Metric::WorkoutsPerWeek).latest, Some(2.0));
    assert_eq!(card(Metric::MinutesPerWeek).latest, Some(50.0));

    // Years of weeks are thinned out; the last seven days stay as they are.
    e.log_manual(WorkoutKind::Meditation, "".into(), now - 1000 * DAY, 600.0, None, "".into()).unwrap();
    let cards = e.graph_cards(None, now);
    let m = cards.iter().find(|c| c.metric == Metric::MeditationMinutes).unwrap();
    assert!(m.points.len() <= 53, "{}", m.points.len());
    assert_eq!(m.points.last().unwrap().value, 50.0);
}

#[test]
fn graph_cards_pick_the_exercise_done_most() {
    let (_d, e) = engine();
    let now = 1_699_747_200_000i64;
    e.start_lifting(Some("5x5-a".into()), now - 2 * HOUR).unwrap();
    e.set_weight(0, None, 100.0).unwrap();
    e.complete_set(0, 0, 5, now - HOUR).unwrap();
    e.finish_session(now - HOUR, "".into(), "".into(), None, false).unwrap();
    let cards = e.graph_cards(Some(30), now);
    let c = cards.iter().find(|c| c.metric == Metric::ExerciseOneRepMax).unwrap();
    assert_eq!(c.exercise_id.as_deref(), Some("squat"));
    assert_eq!(c.unit, "lb 1RM");
    assert!((c.latest.unwrap() - weight_in(100.0 * (1.0 + 5.0 / 30.0), WeightUnit::Lb)).abs() < 1e-6);
    assert_eq!(c.change, None, "one point");
}

// -------------------------------------------------- heart rate and steps

fn beats(from_ms: i64, every_ms: i64, bpm: &[u32]) -> Vec<HeartSample> {
    bpm.iter().enumerate().map(|(i, b)| HeartSample { t_ms: from_ms + i as i64 * every_ms, bpm: *b }).collect()
}

fn ride(e: &Engine, start_ms: i64, min: f64) -> String {
    e.log_manual(WorkoutKind::StationaryBike, "".into(), start_ms, min * 60.0, None, "".into()).unwrap()
}

#[test]
fn heart_rate_is_kept_with_an_activity() {
    let (dir, e) = engine();
    let id = ride(&e, 0, 10.0);
    // One before it, one after, and one no heart can do.
    let mut s = beats(0, MINUTE, &[100, 120, 140, 160, 0]);
    s.push(HeartSample { t_ms: -1000, bpm: 60 });
    s.push(HeartSample { t_ms: 11 * MINUTE, bpm: 200 });
    s.reverse();
    assert!(e.put_heart(id.clone(), s.clone()).unwrap());
    assert!(!e.put_heart(id.clone(), s).unwrap(), "nothing more");
    assert!(!e.put_heart(id.clone(), vec![]).unwrap(), "never taken back");
    let h = e.workout(id.clone()).unwrap().heart.unwrap();
    assert_eq!((h.average, h.lowest, h.highest, h.readings), (130.0, 100, 160, 4));
    assert!(e.history(HistoryFilter::default())[0].headline.ends_with("· 130 bpm"));

    let d = e.heart_detail(id.clone()).unwrap();
    assert_eq!(d.every_secs, Some(60.0));
    assert!(d.zones.is_empty(), "no highest heart rate yet");
    let mut settings = e.library().settings;
    settings.max_heart_rate = 200;
    e.set_settings(settings).unwrap();
    let secs: Vec<f64> = e.heart_detail(id.clone()).unwrap().zones.iter().map(|z| z.secs).collect();
    assert_eq!(secs, [0.0, 60.0, 60.0, 60.0, 60.0, 0.0]);

    let again = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(again.heart_detail(id.clone()), e.heart_detail(id.clone()));
    e.delete_workout(id.clone()).unwrap();
    assert!(!dir.path().join("heart").join(format!("{id}.json")).exists());
}

#[test]
fn uneven_readings_are_weighed_by_time() {
    let (_d, e) = engine();
    let id = ride(&e, 0, 60.0);
    // Ten quick readings at 150, then 4 minutes at 100.
    let mut s = beats(0, 1000, &[150; 10]);
    s.extend(beats(10_000, 4 * MINUTE, &[100, 100]));
    e.put_heart(id.clone(), s).unwrap();
    let average = e.workout(id).unwrap().heart.unwrap().average;
    assert!(average < 102.0, "{average}");
}

#[test]
fn heart_spans_cover_the_pauses() {
    let (_d, e) = engine();
    e.start_meditation(600, 0).unwrap();
    e.pause(2 * MINUTE).unwrap();
    e.resume(7 * MINUTE).unwrap();
    e.pause(10 * MINUTE).unwrap();
    // Finished long after the pause it ended with.
    let id = e.finish_session(90 * MINUTE, "".into(), "".into(), None, false).unwrap();
    assert_eq!(e.workout(id.clone()).unwrap().duration_secs, 5.0 * 60.0);
    e.log_manual(WorkoutKind::Drive, "".into(), 5 * HOUR, 600.0, None, "".into()).unwrap();
    let later = ride(&e, 6 * HOUR, 10.0);
    let spans = e.heart_spans(0, i64::MAX, 10);
    assert_eq!(
        spans,
        [
            HeartSpan { workout_id: later.clone(), from_ms: 6 * HOUR, to_ms: 6 * HOUR + 10 * MINUTE },
            HeartSpan { workout_id: id.clone(), from_ms: 0, to_ms: 10 * MINUTE },
        ],
        "not the drive"
    );
    assert_eq!(e.heart_spans(0, 6 * HOUR, 10).len(), 1);
    assert_eq!(e.heart_spans(0, i64::MAX, 1)[0].workout_id, later);
}

#[test]
fn heart_rate_settles_and_peaks_with_the_sets() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.complete_set(0, 0, 5, 60_000).unwrap();
    e.complete_set(0, 1, 5, 8 * MINUTE).unwrap();
    let id = e.finish_session(9 * MINUTE, "".into(), "".into(), None, false).unwrap();
    e.put_heart(id.clone(), beats(0, 20_000, &[90, 100, 110, 150, 145, 120, 100, 90, 85, 80, 80, 80, 80])).unwrap();
    let d = e.heart_detail(id).unwrap();
    assert_eq!(d.set_peaks[0][..3], [Some(150), None, None], "none near the second set, the third not done");
    assert!(d.first_third.unwrap() > d.last_third.unwrap() + 20.0);
}

#[test]
fn sets_and_intervals_are_marked_under_the_heart_rate() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.complete_set(0, 0, 5, MINUTE).unwrap();
    e.complete_set(1, 0, 5, 3 * MINUTE).unwrap();
    e.complete_set(0, 1, 5, 2 * MINUTE).unwrap();
    let id = e.finish_session(9 * MINUTE, "".into(), "".into(), None, false).unwrap();
    e.put_heart(id.clone(), beats(0, MINUTE, &[90; 9])).unwrap();
    let marks = e.heart_detail(id).unwrap().marks;
    let at: Vec<_> = marks.iter().map(|m| (m.from_ms / MINUTE, m.group)).collect();
    assert_eq!(at, [(1, 0), (2, 0), (3, 1)], "in order, by exercise");
    assert!(marks[1].label.ends_with(", set 2"), "{}", marks[1].label);

    // 10 s, then twice (20 s, 30 s); paused for a minute during the second interval.
    let step = |label: &str, secs, intensity| TimerInterval { label: label.into(), secs, intensity };
    let program = TimerProgram {
        id: "".into(),
        name: "Short".into(),
        blocks: vec![
            TimerBlock { repeats: 1, intervals: vec![step("Ready", 10, Intensity::Rest)] },
            TimerBlock { repeats: 2, intervals: vec![step("Go", 20, Intensity::Max), step("Easy", 30, Intensity::Easy)] },
        ],
    };
    let p = e.save_program(program).unwrap();
    let begin = |at| e.start_timer(WorkoutKind::StationaryBike, TimerMode::Program, Some(p.id.clone()), 0, at).unwrap();
    begin(HOUR);
    e.pause(HOUR + 15_000).unwrap();
    e.resume(HOUR + 75_000).unwrap();
    let id = e.finish_session(HOUR + 125_000, "".into(), "".into(), None, false).unwrap();
    e.put_heart(id.clone(), beats(HOUR, 5000, &[90; 20])).unwrap();
    let marks = e.heart_detail(id.clone()).unwrap().marks;
    let spans: Vec<_> = marks.iter().map(|m| ((m.from_ms - HOUR) / 1000, (m.to_ms - HOUR) / 1000)).collect();
    assert_eq!(spans, [(0, 10), (10, 90), (90, 120), (120, 125)], "the last one cut short");
    assert_eq!(marks[1].label, "Go, round 1 of 2");
    assert_eq!(marks[1].intensity, Some(Intensity::Max));

    // Saved before the times were kept: worked out from the program, unless it was paused.
    let mut w = e.workout(id).unwrap();
    w.timer.as_mut().unwrap().intervals.clear();
    assert!(heart::marks(&w, &[p.clone()]).is_empty());
    begin(2 * HOUR);
    let id = e.finish_session(3 * HOUR, "".into(), "".into(), None, false).unwrap();
    let mut w = e.workout(id).unwrap();
    let now = heart::marks(&w, &[]);
    assert_eq!(now.len(), 5);
    w.timer.as_mut().unwrap().intervals.clear();
    assert_eq!(heart::marks(&w, &[p]), now);
    assert!(heart::marks(&w, &[]).is_empty());

    e.start_nerve_glide(4 * HOUR).unwrap();
    e.set_glide_sets(0, true, 2, 4 * HOUR + MINUTE).unwrap();
    e.set_glide_sets(0, true, 1, 4 * HOUR + 2 * MINUTE).unwrap();
    e.set_glide_sets(0, false, 1, 4 * HOUR + 3 * MINUTE).unwrap();
    let id = e.finish_session(5 * HOUR, "".into(), "".into(), None, false).unwrap();
    let marks = heart::marks(&e.workout(id).unwrap(), &[]);
    assert_eq!(marks.iter().map(|m| (m.from_ms - 4 * HOUR) / MINUTE).collect::<Vec<_>>(), [1, 3]);
}

#[test]
fn heart_rate_from_the_watch_app_is_saved_with_the_activity() {
    let (dir, e) = engine();
    e.add_heart(beats(0, 1000, &[80])).unwrap(); // nothing under way
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    e.add_heart(beats(0, 1000, &[100; 60])).unwrap();
    // The app is ended halfway through writing a reading, and opened again.
    drop(e);
    let path = dir.path().join("session-heart.ndjson");
    let text = std::fs::read_to_string(&path).unwrap();
    std::fs::write(&path, text + "\n{\"t_ms\":60").unwrap();
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    e.add_heart(beats(61_000, 1000, &[120; 60])).unwrap();
    let id = e.finish_session(10 * MINUTE, "".into(), "".into(), None, false).unwrap();
    assert!(!path.exists());
    assert_eq!(e.workout(id.clone()).unwrap().heart.unwrap().readings, 120);
    // Health Connect has fewer, but some from after the watch app lost touch: only those are added.
    assert!(e.put_heart(id.clone(), beats(30_500, MINUTE, &[90; 9])).unwrap());
    assert_eq!(e.workout(id.clone()).unwrap().heart.unwrap().readings, 127);
    assert!(!e.put_heart(id, beats(30_500, MINUTE, &[90; 9])).unwrap(), "nothing more");

    // The next one starts with none.
    e.start_gps(WorkoutKind::Walk, HOUR).unwrap();
    let id = e.finish_session(2 * HOUR, "".into(), "".into(), None, false).unwrap();
    assert!(e.workout(id).unwrap().heart.is_none());
}

#[test]
fn daily_steps_are_kept_graphed_and_exported() {
    let (dir, e) = engine();
    let day = |d: i64, steps: u32| DaySteps { day: d, start_ms: d * 24 * HOUR, steps };
    assert_eq!(e.put_steps(vec![day(101, 4000), day(100, 8000), day(102, 100)]).unwrap(), 3);
    assert_eq!(e.put_steps(vec![day(101, 6000), day(102, 100)]).unwrap(), 1, "the watch synced late");
    let steps: Vec<u32> = e.daily_steps().iter().map(|d| d.steps).collect();
    assert_eq!(steps, [8000, 6000, 100]);
    assert_eq!(e.graph(sleep_query(Metric::DailySteps)).points.len(), 3);
    // Midday on the last day: it isn't over, so it isn't in the average.
    let cards = e.graph_cards(Some(30), 102 * 24 * HOUR + 12 * HOUR);
    assert_eq!(cards.iter().find(|c| c.metric == Metric::DailySteps).unwrap().latest, Some(7000.0));
    assert!(cards.iter().all(|c| c.metric != Metric::HeartRate));

    let id = ride(&e, 0, 10.0);
    e.put_heart(id.clone(), beats(0, MINUTE, &[100, 120])).unwrap();
    assert_eq!(e.graph(sleep_query(Metric::HeartRate)).points[0].value, 110.0);
    let json = e.export_json(0).unwrap();
    let (_d2, other) = engine();
    for replace in [false, false, true] {
        other.import_json(json.clone(), replace).unwrap();
        assert_eq!(other.daily_steps(), e.daily_steps());
        assert_eq!(other.heart_detail(id.clone()), e.heart_detail(id.clone()));
    }
    let again = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(again.daily_steps(), e.daily_steps());

    // An export from before any of this still imports.
    let mut old: serde_json::Value = serde_json::from_str(&json).unwrap();
    for k in ["heart", "daily_steps"] {
        old.as_object_mut().unwrap().remove(k);
    }
    for k in ["heart", "ended_at_ms"] {
        old["workouts"][0].as_object_mut().unwrap().remove(k);
    }
    old["settings"].as_object_mut().unwrap().remove("max_heart_rate");
    let (_d3, third) = engine();
    assert_eq!(third.import_json(old.to_string(), false).unwrap().workouts, 1);
    assert!(third.heart_detail(id).is_none());
}

// ------------------------------------------------- defects found and fixed

fn lift(e: &Engine) -> LiftingSession {
    e.session().unwrap().lifting.unwrap()
}

#[test]
fn putting_a_done_sets_reps_right_leaves_the_rest_alone() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.complete_set(0, 0, 5, 10_000).unwrap();
    e.complete_set(0, 0, 3, 90_000).unwrap();
    let l = lift(&e);
    assert_eq!(l.exercises[0].sets[0].reps, 3);
    assert_eq!(l.exercises[0].sets[0].done_at_ms, Some(10_000));
    assert_eq!(l.rest_until_ms, Some(10_000 + 180_000));
}

#[test]
fn undoing_the_last_set_ends_its_rest() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.complete_set(0, 0, 5, 10_000).unwrap();
    e.complete_set(0, 1, 5, 200_000).unwrap();
    // An earlier one undone: the rest is the later set's.
    e.undo_set(0, 0).unwrap();
    assert_eq!(lift(&e).rest_until_ms, Some(380_000));
    e.undo_set(0, 1).unwrap();
    assert_eq!(lift(&e).rest_until_ms, None);
}

#[test]
fn the_current_exercise_is_the_one_being_done() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    // Out of order: a set of the third.
    e.complete_set(2, 0, 5, 1_000).unwrap();
    assert_eq!(lift(&e).current, 2);
    // One before it removed: still that one.
    let name = lift(&e).exercises[2].name.clone();
    e.remove_session_exercise(0).unwrap();
    let l = lift(&e);
    assert_eq!(l.exercises[l.current as usize].name, name);
}

#[test]
fn nothing_left_to_do_ends_the_rest() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.remove_session_exercise(2).unwrap();
    e.remove_session_exercise(1).unwrap();
    for i in 0..4 {
        e.complete_set(0, i, 5, 1_000 + i as i64).unwrap();
    }
    assert!(lift(&e).rest_until_ms.is_some());
    // The last set is given up on.
    e.remove_set(0, 4).unwrap();
    assert_eq!(lift(&e).rest_until_ms, None);
}

#[test]
fn no_rest_in_a_routine_is_no_rest() {
    let (_d, e) = engine();
    let mut r = e.library().routines.into_iter().find(|r| r.id == "5x5-a").unwrap();
    r.exercises[0].rest_secs = 0;
    e.save_routine(r).unwrap();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    assert_eq!(lift(&e).exercises[0].rest_secs, 0);
    e.complete_set(0, 0, 5, 10_000).unwrap();
    assert_eq!(lift(&e).rest_until_ms, None);
}

#[test]
fn an_exercise_twice_in_a_routine_keeps_both_weights() {
    let (_d, e) = engine();
    let mut r = e.library().routines.into_iter().find(|r| r.id == "5x5-a").unwrap();
    let again = r.exercises[0].clone();
    r.exercises.push(again);
    e.save_routine(r).unwrap();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.set_weight(0, None, 100.0).unwrap();
    e.set_weight(3, None, 60.0).unwrap();
    e.complete_set(0, 0, 5, 1_000).unwrap();
    e.finish_session(5_000, "".into(), "".into(), None, true).unwrap();
    let r = e.library().routines.into_iter().find(|r| r.id == "5x5-a").unwrap();
    assert_eq!(r.exercises[0].sets[0].weight_kg, 100.0);
    assert_eq!(r.exercises[3].sets[0].weight_kg, 60.0);
}

#[test]
fn an_activity_that_could_not_be_saved_is_saved_once() {
    let (dir, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    for i in 0..5 {
        e.add_point(north(i as f64 * 20.0, i * 10_000, None)).unwrap();
    }
    // A folder where the temporary file goes: writing data.json fails.
    let block = dir.path().join("data.tmp");
    std::fs::create_dir(&block).unwrap();
    assert!(e.finish_session(60_000, "".into(), "".into(), None, false).is_err());
    assert!(e.session().is_some());
    assert!(e.history(HistoryFilter::default()).is_empty());
    std::fs::remove_dir(&block).unwrap();
    let id = e.finish_session(60_000, "".into(), "".into(), None, false).unwrap();
    assert_eq!(e.history(HistoryFilter::default()).len(), 1);
    assert_eq!(e.track(id).len(), 5);
    assert_eq!(std::fs::read_dir(dir.path().join("tracks")).unwrap().count(), 1);
}

/// A good fix so many metres north of a start in Central Park.
fn north(m: f64, t_ms: i64, alt: Option<f64>) -> TrackPoint {
    TrackPoint { lat: 40.78 + m / 111_195.0, lon: -73.97, alt, t_ms, accuracy: 5.0, seg: 0 }
}

#[test]
fn an_app_ended_by_android_loses_no_distance() {
    let (dir, e) = engine();
    e.start_gps(WorkoutKind::Walk, 0).unwrap();
    for i in 0..18 {
        e.add_point(north(i as f64 * 15.0, i * 10_000, Some(10.0 + i as f64 * 5.0))).unwrap();
    }
    // Ended without a word, halfway through writing a point.
    drop(e);
    let track = dir.path().join("session-track.ndjson");
    let mut text = std::fs::read_to_string(&track).unwrap();
    text.push_str("{\"lat\":40.7");
    std::fs::write(&track, text).unwrap();

    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.session_track().len(), 18);
    let g = e.session().unwrap().gps.unwrap();
    assert_eq!(g.points, 18);
    assert!((g.distance_m - 17.0 * 15.0).abs() < 0.5, "{}", g.distance_m);
    assert!((g.moving_secs - 170.0).abs() < 1e-6, "{}", g.moving_secs);
    assert!((g.elevation_gain_m - 85.0).abs() < 1e-6, "{}", g.elevation_gain_m);
    // The next point is on a line of its own.
    e.add_point(north(18.0 * 15.0, 180_000, None)).unwrap();
    drop(e);
    let e = Engine::new(dir.path().to_string_lossy().into()).unwrap();
    assert_eq!(e.session_track().len(), 19);
}

#[test]
fn height_gained_while_paused_is_not_climbed() {
    let (_d, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    e.add_point(north(0.0, 0, Some(100.0))).unwrap();
    e.add_point(north(30.0, 20_000, Some(110.0))).unwrap();
    e.pause(30_000).unwrap();
    e.resume(600_000).unwrap();
    // Up a chairlift.
    e.add_point(north(2_000.0, 610_000, Some(600.0))).unwrap();
    let u = e.add_point(north(2_030.0, 630_000, Some(610.0))).unwrap();
    assert!((u.live.elevation_gain_m - 20.0).abs() < 1e-6, "{}", u.live.elevation_gain_m);
}

#[test]
fn a_bad_fix_does_not_move_you() {
    let (_d, e) = engine();
    e.start_gps(WorkoutKind::Hike, 0).unwrap();
    e.add_point(north(0.0, 0, None)).unwrap();
    let u = e.add_point(north(20_000.0, 1_000, None)).unwrap();
    assert!(u.kept.is_none());
    assert_eq!(u.live.last_lat, Some(40.78));
}

#[test]
fn heart_spans_skip_what_has_no_time_and_still_fill_the_page() {
    let (_d, e) = engine();
    let real = ride(&e, 1_000_000, 30.0);
    e.log_manual(WorkoutKind::Walk, "".into(), 2_000_000_000, 0.0, None, "".into()).unwrap();
    let spans = e.heart_spans(0, i64::MAX, 1);
    assert_eq!(spans.len(), 1);
    assert_eq!(spans[0].workout_id, real);
}

#[test]
fn an_import_sorts_exercises_and_takes_each_thing_once() {
    let (_d, e) = engine();
    let ex = |id: &str, name: &str| Exercise { id: id.into(), name: name.into(), equipment: Equipment::Barbell, notes: "".into() };
    e.save_exercise(ex("aa-1", "Aardvark lift")).unwrap();
    e.log_manual(WorkoutKind::Walk, "Once".into(), 1_000, 60.0, None, "".into()).unwrap();
    let mut json: serde_json::Value = serde_json::from_str(&e.export_json(1).unwrap()).unwrap();
    // The same activity twice in the file.
    let w = json["workouts"][0].clone();
    json["workouts"].as_array_mut().unwrap().push(w);

    for replace in [false, true] {
        let (_d2, to) = engine();
        let r = to.import_json(json.to_string(), replace).unwrap();
        assert_eq!(r.workouts, 1);
        assert_eq!(to.history(HistoryFilter::default()).len(), 1);
        let names: Vec<String> = to.library().exercises.iter().map(|e| e.name.to_lowercase()).collect();
        let mut sorted = names.clone();
        sorted.sort();
        assert_eq!(names, sorted);
    }
}

#[test]
fn headlines_count_in_the_singular_too() {
    let (_d, e) = engine();
    e.start_lifting(Some("5x5-a".into()), 0).unwrap();
    e.set_weight(0, None, 0.0).unwrap();
    e.complete_set(0, 0, 5, 1_000).unwrap();
    e.finish_session(60_000, "".into(), "".into(), None, false).unwrap();
    assert_eq!(e.history(HistoryFilter::default())[0].headline, "1:00 · 1 set · 0 lb");
}

#[test]
fn days_and_weeks_keep_to_the_clock_over_daylight_saving() {
    let (_d, e) = engine();
    const HOUR: i64 = 3_600_000;
    // New York: the clocks went back at 06:00 UTC on Sunday 2023-11-05.
    let back = 1_699_164_000_000i64;
    let clock = vec![
        ClockChange { from_ms: i64::MIN, utc_offset_min: -300 },
        ClockChange { from_ms: 1_678_604_400_000, utc_offset_min: -240 },
        ClockChange { from_ms: back, utc_offset_min: -300 },
    ];
    // 2023-10-29, a Sunday, began at 04:00 UTC: walks at 00:30 that day, and at 23:30 the day before.
    let sunday = 1_698_552_000_000i64;
    e.log_manual(WorkoutKind::Walk, "".into(), sunday - HOUR / 2, 600.0, None, "".into()).unwrap();
    e.log_manual(WorkoutKind::Walk, "".into(), sunday + HOUR / 2, 600.0, None, "".into()).unwrap();
    // And after the change: Sunday 2023-11-12 began at 05:00 UTC.
    let later = 1_699_765_200_000i64;
    e.log_manual(WorkoutKind::Walk, "".into(), later + HOUR / 2, 600.0, None, "".into()).unwrap();

    let g = e.graph(GraphQuery { metric: Metric::WorkoutsPerWeek, exercise_id: None, kinds: vec![], since_ms: None, clock: clock.clone() });
    let got: Vec<(i64, f64)> = g.points.iter().map(|p| (p.t_ms, p.value)).collect();
    // Every week from its own Sunday's midnight.
    assert_eq!(got, vec![
        (sunday - 7 * 24 * HOUR, 1.0), (sunday, 1.0), (sunday + 7 * 24 * HOUR, 0.0), (later, 1.0),
    ]);
    let s = e.period_summary(sunday - 24 * HOUR, sunday + 24 * HOUR, clock);
    assert_eq!((s.active_days, s.longest_streak_days), (2, 2));
}

#[test]
fn a_ride_is_estimated_from_its_intervals_and_the_weight() {
    let (_d, e) = engine();
    let ride = |mode, program: Option<&str>, at: i64, mins: i64| {
        e.start_timer(WorkoutKind::StationaryBike, mode, program.map(Into::into), 0, at).unwrap();
        e.finish_session(at + mins * MINUTE, "".into(), "".into(), None, false).unwrap()
    };
    // An hour at an easy 4 METs is 4 kcal a kilogram, and 16 km.
    let id = ride(TimerMode::Stopwatch, None, HOUR, 60);
    let r = e.ride_estimate(id.clone()).unwrap();
    assert!(!r.weighed && !r.by_interval);
    assert!((r.kcal - 300.0).abs() < 0.1 && (r.distance_m - 16_000.0).abs() < 1.0, "{r:?}");
    e.add_body_weight(9 * HOUR, 90.0, "".into()).unwrap();
    e.add_body_weight(0, 80.0, "".into()).unwrap();
    let r = e.ride_estimate(id.clone()).unwrap();
    assert!(r.weighed && (r.kcal - 320.0).abs() < 0.1, "the weight of the time: {r:?}");
    e.set_ride_effort(id.clone(), Intensity::Moderate).unwrap();
    let r = e.ride_estimate(id).unwrap();
    assert!((r.kcal - 544.0).abs() < 0.1 && r.others.iter().any(|o| o.label.starts_with("Easy") && (o.kcal - 320.0).abs() < 0.1));

    // The sprints: 10 s ready, 5 × (20 s all out, 2 min easy) between 5 min easy, a minute's pause in it.
    e.start_timer(WorkoutKind::StationaryBike, TimerMode::Program, Some("hiit".into()), 0, 3 * HOUR).unwrap();
    e.pause(3 * HOUR + 315_000).unwrap();
    e.resume(3 * HOUR + 375_000).unwrap();
    let live = e.session_estimate(4 * HOUR).unwrap();
    let id = e.finish_session(4 * HOUR, "".into(), "".into(), None, false).unwrap();
    let r = e.ride_estimate(id.clone()).unwrap();
    let kcal = 80.0 * (10.0 * 1.5 + 100.0 * 14.0 + 1200.0 * 4.0) / 3600.0;
    assert!((r.kcal - kcal).abs() < 0.1, "not the pause: {} {kcal}", r.kcal);
    assert_eq!(r.hard_secs, 100.0);
    assert!((live.kcal - r.kcal).abs() < 0.1);
    let hiit = e.library().programs.into_iter().find(|p| p.id == "hiit").unwrap();
    assert!((e.program_estimate(hiit.clone(), 4 * HOUR).kcal - kcal).abs() < 0.1);
    // Saved before the intervals' seconds, or the intervals, were kept.
    let mut w = e.workout(id).unwrap();
    w.timer.as_mut().unwrap().intervals.iter_mut().for_each(|i| i.secs = 0.0);
    let secs: f64 = evolve::ride::parts(&w, &[]).unwrap().iter().map(|p| p.1).sum();
    assert!((secs - w.duration_secs).abs() < 0.01);
    w.timer.as_mut().unwrap().intervals.clear();
    assert_eq!(evolve::ride::parts(&w, &[]), None);
    assert_eq!(evolve::ride::parts(&w, &[hiit]).unwrap().len(), 13);

    let walk = e.log_manual(WorkoutKind::Walk, "".into(), 0, 600.0, None, "".into()).unwrap();
    assert!(e.ride_estimate(walk).is_none());
}

#[test]
fn breath_holds_without_their_times_are_placed_about_where_they_were() {
    let (_d, e) = engine();
    e.start_breathing(BreathMode::Holds, 0).unwrap();
    let mut at = 0;
    let mut holds = vec![];
    for hold in [60, 80] {
        at += 100_000; // 40 breaths at 2.5 s
        holds.push(at);
        e.breath_advance(at).unwrap();
        at += hold * 1000;
        e.breath_advance(at).unwrap();
        at += 10_000;
        e.breath_advance(at).unwrap();
    }
    let id = e.finish_session(at, "".into(), "".into(), None, false).unwrap();
    let mut w = e.workout(id.clone()).unwrap();
    assert!(heart::holds_about(&w, 2.38).is_empty(), "these have their times");
    w.breath.as_mut().unwrap().rounds.iter_mut().for_each(|r| r.hold_at_ms = None);
    let marks = heart::holds_about(&w, 2.38);
    assert_eq!(marks.iter().map(|m| m.from_ms).collect::<Vec<_>>(), holds);
    assert_eq!(marks[1].to_ms - marks[1].from_ms, 80_000);
    w.duration_secs = 170.0;
    assert!(heart::holds_about(&w, 2.38).is_empty(), "no time for the breathing");
}
