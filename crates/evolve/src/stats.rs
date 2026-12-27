//! The Graphs tab's series: one value per workout (or per week, or per
//! weigh-in), in the units chosen.

use crate::format::{distance_label, distance_value, unit_label, weight_value};
use crate::model::*;
use crate::sleep::SleepSession;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Metric {
    BodyWeight,
    /// Weight × reps of each weights workout.
    LiftingVolume,
    /// The heaviest set of one exercise, each time it was done.
    ExerciseMaxWeight,
    /// Estimated one-rep max (Epley) of one exercise.
    ExerciseOneRepMax,
    ExerciseVolume,
    ExerciseReps,
    Distance,
    /// Minutes per km or mile.
    Pace,
    /// km/h or mph.
    Speed,
    Duration,
    ElevationGain,
    /// Pedometer steps of each walk, run or hike.
    Steps,
    BreathMaxHold,
    BreathAverageHold,
    MeditationMinutes,
    WorkoutsPerWeek,
    MinutesPerWeek,
    /// The Sleep* metrics: a value a night (see [crate::sleep]).
    SleepScore,
    SleepDuration,
    SleepInBed,
    SleepDeep,
    SleepRem,
    SleepLight,
    SleepAwake,
    SleepAwakenings,
    SleepEfficiency,
    SleepBedtime,
    SleepWakeTime,
    SleepHeartRate,
    SleepLowestHeartRate,
    SleepBloodOxygen,
    SleepBreathingRate,
    /// Beats a minute during each activity, from a watch.
    HeartRate,
    HighestHeartRate,
    /// Every step of each day, not only those of activities.
    DailySteps,
}

/// How a series' values are written.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ValueFormat {
    /// A number, with the series' unit.
    Number,
    /// Seconds, as m:ss.
    Duration,
    /// Seconds, as 7h 32m.
    HoursMinutes,
    /// A time of day: minutes after midnight, past 1440 for the next day's early hours.
    Clock,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GraphQuery {
    pub metric: Metric,
    /// For the Exercise* metrics.
    pub exercise_id: Option<String>,
    /// For Distance, Pace, Speed, Duration, ElevationGain: only these kinds (empty: all that apply).
    pub kinds: Vec<WorkoutKind>,
    /// Only from this time on.
    pub since_ms: Option<i64>,
    /// For where weeks begin.
    pub clock: Vec<ClockChange>,
}

/// From when the clocks where the phone is were (or will be) so many minutes
/// east of UTC. A list of them, oldest first, tells the local time of any
/// moment, over daylight saving's changes; an empty one is UTC.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct ClockChange {
    pub from_ms: i64,
    pub utc_offset_min: i32,
}

/// Milliseconds east of UTC at `t_ms`. Before the first change it's as after it.
fn offset_ms(clock: &[ClockChange], t_ms: i64) -> i64 {
    let after = clock.partition_point(|c| c.from_ms <= t_ms);
    clock.get(after.saturating_sub(1)).map_or(0, |c| c.utc_offset_min as i64 * 60_000)
}

/// When the clocks there showed `local_ms` (milliseconds since 1970 by the local clock).
fn from_local_ms(clock: &[ClockChange], local_ms: i64) -> i64 {
    let guess = local_ms - offset_ms(clock, local_ms);
    local_ms - offset_ms(clock, guess)
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GraphPoint {
    pub t_ms: i64,
    pub value: f64,
    /// The workout the point is from, if one.
    pub workout_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GraphSeries {
    pub title: String,
    pub unit: String,
    pub format: ValueFormat,
    /// The average says more than the best (sleep: longer or later isn't simply better).
    pub averaged: bool,
    pub points: Vec<GraphPoint>,
}

fn epley(weight: f64, reps: u32) -> f64 {
    if reps == 0 {
        0.0
    } else if reps == 1 {
        weight
    } else {
        weight * (1.0 + reps as f64 / 30.0)
    }
}

fn sets_of<'a>(w: &'a Workout, exercise_id: &'a str) -> impl Iterator<Item = &'a SetLog> + 'a {
    w.lifting
        .iter()
        .flat_map(|l| l.exercises.iter())
        .filter(move |e| e.exercise_id == exercise_id)
        .flat_map(|e| e.sets.iter())
        .filter(|s| s.done && s.reps > 0)
}

/// The activities to start, ordered as the settings ask: by hand, by how
/// often or how lately each was done, by name, or the standard order.
pub fn order_kinds(workouts: &[Workout], sort: ActivitySort, order: &[WorkoutKind]) -> Vec<WorkoutKind> {
    let mut kinds = WorkoutKind::ALL.to_vec();
    let standard = |k: &WorkoutKind| WorkoutKind::ALL.iter().position(|x| x == k).unwrap_or(usize::MAX);
    match sort {
        ActivitySort::Standard => {}
        ActivitySort::Alphabetical => kinds.sort_by_key(|k| k.label()),
        ActivitySort::MostUsed => {
            let count = |k: &WorkoutKind| workouts.iter().filter(|w| w.kind == *k).count();
            kinds.sort_by_key(|k| (std::cmp::Reverse(count(k)), standard(k)));
        }
        ActivitySort::Recent => {
            let last = |k: &WorkoutKind| workouts.iter().filter(|w| w.kind == *k).map(|w| w.started_at_ms).max();
            kinds.sort_by_key(|k| (std::cmp::Reverse(last(k)), standard(k)));
        }
        ActivitySort::Manual => {
            let mut ordered: Vec<WorkoutKind> = vec![];
            for k in order {
                if !ordered.contains(k) {
                    ordered.push(*k);
                }
            }
            ordered.extend(kinds.iter().filter(|k| !ordered.contains(k)).copied().collect::<Vec<_>>());
            kinds = ordered;
        }
    }
    kinds
}

/// A group of activities on Home and its activities, in order.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct KindGroup {
    pub group: ActivityGroup,
    pub label: String,
    pub kinds: Vec<WorkoutKind>,
}

/// The activities gathered in their groups. Each group keeps its
/// activities in the order given (see [order_kinds]), and the groups come
/// in the order of their first activity there: most used first puts the
/// group with the most used activity first, and so on.
pub fn group_kinds(ordered: &[WorkoutKind]) -> Vec<KindGroup> {
    let mut groups: Vec<KindGroup> = vec![];
    for k in ordered {
        let g = k.group();
        match groups.iter_mut().find(|x| x.group == g) {
            Some(x) => x.kinds.push(*k),
            None => groups.push(KindGroup { group: g, label: g.label().to_string(), kinds: vec![*k] }),
        }
    }
    groups
}

pub fn graph(db: &Database, sleep: &[SleepSession], steps: &[DaySteps], q: &GraphQuery) -> GraphSeries {
    let s = &db.settings;
    let wu = s.weight_unit;
    let du = s.distance_unit;
    let since = q.since_ms.unwrap_or(i64::MIN);
    // Car, plane and boat rides stay out of the trends unless asked for by name.
    let mut workouts: Vec<&Workout> = db
        .workouts
        .iter()
        .filter(|w| w.started_at_ms >= since && (w.kind.is_fitness() || q.kinds.contains(&w.kind)))
        .collect();
    workouts.sort_by_key(|w| w.started_at_ms);
    let kind_ok = |w: &Workout, default: &dyn Fn(WorkoutKind) -> bool| {
        if q.kinds.is_empty() {
            default(w.kind)
        } else {
            q.kinds.contains(&w.kind)
        }
    };
    let moving = |w: &Workout| w.gps.as_ref().map(|g| g.moving_secs).filter(|m| *m > 0.0).unwrap_or(w.duration_secs);
    let per_workout = |f: &dyn Fn(&Workout) -> Option<f64>| -> Vec<GraphPoint> {
        workouts
            .iter()
            .filter_map(|w| f(w).map(|v| GraphPoint { t_ms: w.started_at_ms, value: v, workout_id: Some(w.id.clone()) }))
            .collect()
    };
    let distance_kinds = |k: WorkoutKind| k.uses_gps() || k == WorkoutKind::StationaryBike;
    let ex = q.exercise_id.clone().unwrap_or_default();
    let ex_name = db.exercises.iter().find(|e| e.id == ex).map(|e| e.name.clone()).unwrap_or_default();
    let series = |title: String, unit: &str, points: Vec<GraphPoint>| GraphSeries { title, unit: unit.into(), format: ValueFormat::Number, averaged: false, points };
    match q.metric {
        Metric::BodyWeight => {
            let mut pts: Vec<GraphPoint> = db
                .body_weights
                .iter()
                .filter(|b| b.at_ms >= since)
                .map(|b| GraphPoint { t_ms: b.at_ms, value: weight_value(b.weight_kg, wu), workout_id: None })
                .collect();
            pts.sort_by_key(|p| p.t_ms);
            series("Body weight".into(), unit_label(wu), pts)
        }
        Metric::LiftingVolume => series(
            "Lifting volume".into(),
            unit_label(wu),
            per_workout(&|w| (w.kind == WorkoutKind::Lifting).then(|| weight_value(w.volume_kg(), wu))),
        ),
        Metric::ExerciseMaxWeight => series(
            format!("{ex_name}: heaviest set"),
            unit_label(wu),
            per_workout(&|w| sets_of(w, &ex).map(|s| s.weight_kg).reduce(f64::max).map(|v| weight_value(v, wu))),
        ),
        Metric::ExerciseOneRepMax => series(
            format!("{ex_name}: estimated 1RM"),
            unit_label(wu),
            per_workout(&|w| sets_of(w, &ex).map(|s| epley(s.weight_kg, s.reps)).reduce(f64::max).map(|v| weight_value(v, wu))),
        ),
        Metric::ExerciseVolume => series(
            format!("{ex_name}: volume"),
            unit_label(wu),
            per_workout(&|w| {
                let mut it = sets_of(w, &ex).peekable();
                it.peek()?;
                Some(weight_value(it.map(|s| s.weight_kg * s.reps as f64).sum(), wu))
            }),
        ),
        Metric::ExerciseReps => series(
            format!("{ex_name}: total reps"),
            "reps",
            per_workout(&|w| {
                let mut it = sets_of(w, &ex).peekable();
                it.peek()?;
                Some(it.map(|s| s.reps as f64).sum())
            }),
        ),
        Metric::Distance => series(
            "Distance".into(),
            distance_label(du),
            per_workout(&|w| {
                if !kind_ok(w, &distance_kinds) {
                    return None;
                }
                w.distance().filter(|d| *d > 0.0).map(|d| distance_value(d, du))
            }),
        ),
        Metric::Pace => GraphSeries {
            title: "Pace".into(),
            unit: format!("/{}", distance_label(du)),
            format: ValueFormat::Duration,
            averaged: false,
            points: per_workout(&|w| {
                if !kind_ok(w, &|k| matches!(k, WorkoutKind::Walk | WorkoutKind::Run | WorkoutKind::Hike)) {
                    return None;
                }
                let d = distance_value(w.distance()?, du);
                (d > 0.05).then(|| moving(w) / d)
            }),
        },
        Metric::Speed => series(
            "Average speed".into(),
            if du == DistanceUnit::Km { "km/h" } else { "mph" },
            per_workout(&|w| {
                if !kind_ok(w, &|k| matches!(k, WorkoutKind::Bike | WorkoutKind::StationaryBike)) {
                    return None;
                }
                let d = distance_value(w.distance()?, du);
                let t = moving(w);
                (d > 0.05 && t > 0.0).then(|| d / (t / 3600.0))
            }),
        ),
        Metric::Duration => series(
            "Duration".into(),
            "min",
            per_workout(&|w| kind_ok(w, &|_| true).then(|| w.duration_secs / 60.0)),
        ),
        Metric::ElevationGain => series(
            "Elevation gain".into(),
            if du == DistanceUnit::Km { "m" } else { "ft" },
            per_workout(&|w| {
                if !kind_ok(w, &|k| k.uses_gps()) {
                    return None;
                }
                let g = w.gps.as_ref()?.elevation_gain_m;
                Some(if du == DistanceUnit::Km { g } else { g * 3.28084 })
            }),
        ),
        Metric::Steps => series(
            "Steps".into(),
            "steps",
            per_workout(&|w| if kind_ok(w, &|k| k.counts_steps()) { w.steps().map(|n| n as f64) } else { None }),
        ),
        Metric::BreathMaxHold => GraphSeries {
            title: "Longest breath hold".into(),
            unit: String::new(),
            format: ValueFormat::Duration,
            averaged: false,
            points: per_workout(&|w| w.breath.as_ref().and_then(|b| b.rounds.iter().map(|r| r.hold_secs).reduce(f64::max))),
        },
        Metric::BreathAverageHold => GraphSeries {
            title: "Average breath hold".into(),
            unit: String::new(),
            format: ValueFormat::Duration,
            averaged: false,
            points: per_workout(&|w| {
                let b = w.breath.as_ref()?;
                (!b.rounds.is_empty()).then(|| b.rounds.iter().map(|r| r.hold_secs).sum::<f64>() / b.rounds.len() as f64)
            }),
        },
        Metric::MeditationMinutes => series(
            "Meditation".into(),
            "min",
            per_workout(&|w| (w.kind == WorkoutKind::Meditation).then(|| w.duration_secs / 60.0)),
        ),
        Metric::WorkoutsPerWeek | Metric::MinutesPerWeek => {
            const WEEK: i64 = 7 * 86_400_000;
            // Weeks start on Sunday. 1970-01-01 was a Thursday: the Sunday
            // before it was four days earlier.
            let week0 = -4 * 86_400_000i64;
            let week_of = |t: i64| (t + offset_ms(&q.clock, t) - week0).div_euclid(WEEK);
            let mut weeks: Vec<(i64, f64)> = vec![];
            for w in &workouts {
                let k = week_of(w.started_at_ms);
                let v = if q.metric == Metric::WorkoutsPerWeek { 1.0 } else { w.duration_secs / 60.0 };
                match weeks.last_mut() {
                    Some((wk, total)) if *wk == k => *total += v,
                    _ => {
                        // Empty weeks between count as zero.
                        if let Some((last, _)) = weeks.last().copied() {
                            for e in last + 1..k {
                                weeks.push((e, 0.0));
                            }
                        }
                        weeks.push((k, v));
                    }
                }
            }
            let pts = weeks
                .into_iter()
                .map(|(k, v)| GraphPoint { t_ms: from_local_ms(&q.clock, k * WEEK + week0), value: v, workout_id: None })
                .collect();
            if q.metric == Metric::WorkoutsPerWeek {
                series("Activities per week".into(), "activities", pts)
            } else {
                series("Minutes per week".into(), "min", pts)
            }
        }
        Metric::HeartRate | Metric::HighestHeartRate => {
            let highest = q.metric == Metric::HighestHeartRate;
            GraphSeries {
                title: if highest { "Highest heart rate" } else { "Average heart rate" }.into(),
                unit: "bpm".into(),
                format: ValueFormat::Number,
                averaged: true,
                points: per_workout(&|w| {
                    let h = w.heart.as_ref().filter(|_| kind_ok(w, &|_| true))?;
                    Some(if highest { h.highest as f64 } else { h.average })
                }),
            }
        }
        Metric::DailySteps => GraphSeries {
            title: "Steps a day".into(),
            unit: "steps".into(),
            format: ValueFormat::Number,
            averaged: true,
            points: steps
                .iter()
                .filter(|d| d.start_ms >= since)
                .map(|d| GraphPoint { t_ms: d.start_ms, value: d.steps as f64, workout_id: None })
                .collect(),
        },
        Metric::SleepScore
        | Metric::SleepDuration
        | Metric::SleepInBed
        | Metric::SleepDeep
        | Metric::SleepRem
        | Metric::SleepLight
        | Metric::SleepAwake
        | Metric::SleepAwakenings
        | Metric::SleepEfficiency
        | Metric::SleepBedtime
        | Metric::SleepWakeTime
        | Metric::SleepHeartRate
        | Metric::SleepLowestHeartRate
        | Metric::SleepBloodOxygen
        | Metric::SleepBreathingRate => crate::sleep::graph(sleep, s.sleep_goal_min, q.metric, since),
    }
}

/// One kind of activity's share of a [PeriodSummary].
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct KindTotal {
    pub kind: WorkoutKind,
    pub count: u32,
    pub secs: f64,
    /// Metres, from the GPS or typed in.
    pub distance_m: f64,
    pub elevation_gain_m: f64,
    pub steps: u64,
}

/// A stretch of time in numbers, for the calendar's month, year and years.
/// Car, plane and boat rides stay out of the totals (they're trips, not exercise)
/// but have rows in `by_kind`.
#[derive(Debug, Clone, PartialEq, Default, uniffi::Record)]
pub struct PeriodSummary {
    pub activities: u32,
    pub active_days: u32,
    /// The most days in a row with an activity, within the period.
    pub longest_streak_days: u32,
    pub total_secs: f64,
    pub distance_m: f64,
    /// Walks, runs and hikes.
    pub on_foot_m: f64,
    pub elevation_gain_m: f64,
    pub steps: u64,
    pub lifting_volume_kg: f64,
    pub sets: u32,
    pub reps: u32,
    pub meditation_secs: f64,
    pub breath_rounds: u32,
    pub longest_hold_secs: f64,
    /// The longest activity by time, and by distance.
    pub longest_id: Option<String>,
    pub longest_secs: f64,
    pub farthest_id: Option<String>,
    pub farthest_m: f64,
    /// Most done first.
    pub by_kind: Vec<KindTotal>,
}

/// Totals over the workouts that started in `[from_ms, to_ms)`. Days begin
/// at local midnight, by `clock`.
pub fn period_summary(db: &Database, from_ms: i64, to_ms: i64, clock: &[ClockChange]) -> PeriodSummary {
    let mut s = PeriodSummary::default();
    let mut by_kind: Vec<KindTotal> = vec![];
    let mut days: Vec<i64> = vec![];
    for w in db.workouts.iter().filter(|w| w.started_at_ms >= from_ms && w.started_at_ms < to_ms) {
        let distance = w.distance().filter(|d| *d > 0.0).unwrap_or(0.0);
        let gain = w.gps.as_ref().map(|g| g.elevation_gain_m).unwrap_or(0.0);
        let steps = w.steps().unwrap_or(0) as u64;
        let i = match by_kind.iter().position(|k| k.kind == w.kind) {
            Some(i) => i,
            None => {
                by_kind.push(KindTotal { kind: w.kind, count: 0, secs: 0.0, distance_m: 0.0, elevation_gain_m: 0.0, steps: 0 });
                by_kind.len() - 1
            }
        };
        let k = &mut by_kind[i];
        k.count += 1;
        k.secs += w.duration_secs;
        k.distance_m += distance;
        k.elevation_gain_m += gain;
        k.steps += steps;
        if !w.kind.is_fitness() {
            continue;
        }
        s.activities += 1;
        s.total_secs += w.duration_secs;
        s.distance_m += distance;
        if w.kind.counts_steps() {
            s.on_foot_m += distance;
        }
        s.elevation_gain_m += gain;
        s.steps += steps;
        days.push((w.started_at_ms + offset_ms(clock, w.started_at_ms)).div_euclid(86_400_000));
        if let Some(l) = &w.lifting {
            for set in l.exercises.iter().flat_map(|e| e.sets.iter()).filter(|s| s.done) {
                s.sets += 1;
                s.reps += set.reps;
                s.lifting_volume_kg += set.weight_kg * set.reps as f64;
            }
        }
        if w.kind == WorkoutKind::Meditation {
            s.meditation_secs += w.duration_secs;
        }
        if let Some(b) = &w.breath {
            s.breath_rounds += b.rounds.len() as u32;
            for r in &b.rounds {
                s.longest_hold_secs = s.longest_hold_secs.max(r.hold_secs);
            }
        }
        if w.duration_secs > s.longest_secs {
            s.longest_secs = w.duration_secs;
            s.longest_id = Some(w.id.clone());
        }
        if distance > s.farthest_m {
            s.farthest_m = distance;
            s.farthest_id = Some(w.id.clone());
        }
    }
    days.sort_unstable();
    days.dedup();
    s.active_days = days.len() as u32;
    let mut run = 0u32;
    for (i, d) in days.iter().enumerate() {
        run = if i > 0 && days[i - 1] + 1 == *d { run + 1 } else { 1 };
        s.longest_streak_days = s.longest_streak_days.max(run);
    }
    let standard = |k: WorkoutKind| WorkoutKind::ALL.iter().position(|x| *x == k).unwrap_or(usize::MAX);
    by_kind.sort_by_key(|k| (std::cmp::Reverse(k.count), standard(k.kind)));
    s.by_kind = by_kind;
    s
}
