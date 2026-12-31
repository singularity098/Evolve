//! The workout under way: what it is, how long it has run (less pauses),
//! and each kind's own progress. Kept in `session.json` after every change
//! so a workout survives the app being closed.

use serde::{Deserialize, Serialize};

use crate::geo;
use crate::model::*;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct LiftingSession {
    pub routine_id: Option<String>,
    pub routine_name: String,
    pub exercises: Vec<ExerciseLog>,
    /// The exercise shown first.
    pub current: u32,
    /// When the rest after the last set ends.
    pub rest_until_ms: Option<i64>,
    pub rest_total_secs: u32,
}

impl LiftingSession {
    fn to_do(&self, ex: usize) -> bool {
        self.exercises.get(ex).is_some_and(|e| e.sets.iter().any(|s| !s.done))
    }

    /// After a change: with nothing left to do there's nothing to rest for,
    /// and a finished exercise gives way to the next with sets to do.
    fn settle(&mut self) {
        let n = self.exercises.len();
        let at = self.current as usize;
        match (0..n).map(|k| (at + k) % n).find(|&i| self.to_do(i)) {
            Some(next) => self.current = next as u32,
            None => self.rest_until_ms = None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize, uniffi::Record)]
pub struct GpsLive {
    pub distance_m: f64,
    pub elevation_gain_m: f64,
    pub moving_secs: f64,
    pub points: u32,
    pub start_lat: Option<f64>,
    pub start_lon: Option<f64>,
    pub last_lat: Option<f64>,
    pub last_lon: Option<f64>,
    /// Where the workout started, by name ("Central Park"), once found.
    pub place_name: String,
    /// The current segment (one more after each pause).
    pub seg: u32,
    /// The altitude elevation gain is measured from (hysteresis).
    pub ele_ref: Option<f64>,
    /// The last half minute of good fixes, to tell the pace from (kept or not).
    #[serde(default)]
    pub recent: Vec<TrackPoint>,
    /// Since when the pace has been too fast for the workout (a car?).
    #[serde(default)]
    pub fast_since_ms: Option<i64>,
    /// Paused by itself, having gone too fast for too long; until resumed.
    #[serde(default)]
    pub auto_paused: bool,
    /// Steps counted by the pedometer while not paused.
    #[serde(default)]
    pub steps: u32,
    /// The farthest the activity has been from where it started, in metres.
    #[serde(default)]
    pub farthest_m: f64,
    /// Where the phone has stayed (within `STILL_RADIUS_M`) since `still_since_ms`.
    #[serde(default)]
    pub still_lat: Option<f64>,
    #[serde(default)]
    pub still_lon: Option<f64>,
    #[serde(default)]
    pub still_since_ms: Option<i64>,
    /// Paused by itself, having come back to where it started and stood
    /// there a few minutes (the activity's over, but wasn't finished); until resumed.
    #[serde(default)]
    pub back_at_start: bool,
    /// How fast it's going now, in m/s: the GPS's own reading (from the
    /// Doppler shift, which keeps up with a plane taking off) where it gives
    /// one, else from the last few seconds of fixes. Not the average.
    #[serde(default)]
    pub speed_mps: f64,
    /// The fix `speed_mps` is as of: an old one means it's no longer known.
    #[serde(default)]
    pub speed_at_ms: Option<i64>,
}

/// The metres and the moving seconds from one point of the trail to the next;
/// None across a pause.
fn step_between(a: &TrackPoint, b: &TrackPoint) -> Option<(f64, f64)> {
    if a.seg != b.seg {
        return None;
    }
    let d = geo::haversine_m(a.lat, a.lon, b.lat, b.lon);
    let dt = (b.t_ms - a.t_ms).max(0) as f64 / 1000.0;
    // Long gaps (standing still, then moving) count at walking pace.
    Some((d, if dt <= 30.0 { dt } else { (d / 1.3).min(dt) }))
}

impl GpsLive {
    /// Adds a point of the trail to the stats, `last` being the one before.
    fn count(&mut self, last: Option<&TrackPoint>, p: &TrackPoint) {
        if let Some((d, secs)) = last.and_then(|l| step_between(l, p)) {
            self.distance_m += d;
            self.moving_secs += secs;
        }
        self.climb(p.alt);
        self.points += 1;
    }

    fn climb(&mut self, alt: Option<f64>) {
        let Some(alt) = alt else { return };
        match self.ele_ref {
            None => self.ele_ref = Some(alt),
            Some(r) if alt - r > 4.0 => {
                self.elevation_gain_m += alt - r;
                self.ele_ref = Some(alt);
            }
            Some(r) if r - alt > 4.0 => self.ele_ref = Some(alt),
            _ => {}
        }
    }
}

/// The fastest pace, in m/s, a workout of this kind keeps up: anything
/// faster for long is a car (or a bus, or a train).
pub fn top_speed_mps(kind: WorkoutKind) -> f64 {
    match kind {
        // ~12 mph: a sprint, never a walk.
        WorkoutKind::Walk | WorkoutKind::Hike => 5.5,
        // ~20 mph.
        WorkoutKind::Run => 9.0,
        // Car, plane and boat rides are meant to be fast: they never pause themselves.
        WorkoutKind::Boat | WorkoutKind::Drive | WorkoutKind::Plane => f64::INFINITY,
        // ~45 mph: a long fast descent, at most.
        _ => 20.0,
    }
}

/// Faster than this from one fix to the next is a bad fix: no leg or bike
/// goes 90 mph, but a car on a motorway can, and a plane goes faster than
/// anything but sound.
fn max_jump_mps(kind: WorkoutKind) -> f64 {
    match kind {
        WorkoutKind::Plane => 340.0,
        k if k.is_fitness() => 45.0,
        _ => 90.0,
    }
}

/// How long the pace must stay too fast before the workout pauses.
pub fn too_fast_for_ms(kind: WorkoutKind) -> i64 {
    if kind == WorkoutKind::Bike { 30_000 } else { 20_000 }
}

/// Standing within this of one spot counts as standing still (GPS wanders).
const STILL_RADIUS_M: f64 = 20.0;
/// Standing still within this of the start is being back where it started.
const START_RADIUS_M: f64 = 60.0;
/// It must first have gone at least this far from the start.
const AWAY_M: f64 = 200.0;
/// How long standing still back at the start pauses the activity.
pub const STILL_FOR_MS: i64 = 3 * 60_000;

/// Takes the speed now from a new fix (before it joins `recent`): the GPS's
/// own reading, eased a little so it doesn't flicker, or else the distance
/// over the last few seconds of fixes.
fn update_speed(g: &mut GpsLive, kind: WorkoutKind, p: &TrackPoint, reported_mps: Option<f64>) {
    let fresh = g.speed_at_ms.is_some_and(|t| p.t_ms >= t && p.t_ms - t <= SPEED_STALE_MS);
    let reported = reported_mps.filter(|v| v.is_finite() && *v >= 0.0 && *v <= max_jump_mps(kind));
    let v = match reported {
        Some(v) => {
            // Legs' speed wobbles with each stride: eased more, for a steady pace.
            let k = if kind.is_fitness() && !kind.uses_speed() { 0.35 } else { 0.6 };
            if fresh { g.speed_mps + k * (v - g.speed_mps) } else { v }
        }
        None => match g.recent.iter().rev().find(|f| p.t_ms - f.t_ms >= SPEED_WINDOW_MS) {
            Some(f) => geo::haversine_m(f.lat, f.lon, p.lat, p.lon) / ((p.t_ms - f.t_ms) as f64 / 1000.0),
            // Not a window's worth of fixes yet: from the last one, if any.
            None => match g.recent.last().filter(|f| p.t_ms > f.t_ms) {
                Some(f) => geo::haversine_m(f.lat, f.lon, p.lat, p.lon) / ((p.t_ms - f.t_ms) as f64 / 1000.0),
                None => return,
            },
        },
    };
    g.speed_mps = v;
    g.speed_at_ms = Some(p.t_ms);
}

/// The pace is taken over at least this long, so GPS jitter averages out.
const PACE_WINDOW_MS: i64 = 10_000;
/// How long the fixes it's taken from are kept.
const RECENT_MS: i64 = 30_000;
/// Without the GPS's own speed, the speed now is taken over this long:
/// long enough to steady it, short enough to keep up.
const SPEED_WINDOW_MS: i64 = 4_000;
/// A speed reading older than this is forgotten, not eased from.
pub const SPEED_STALE_MS: i64 = 15_000;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TimerSession {
    pub mode: TimerMode,
    pub program: Option<TimerProgram>,
    pub countdown_secs: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum BreathPhase {
    /// Deep breaths, as many as the round asks.
    Breathing,
    /// Breath out and held: the stopwatch runs.
    Hold,
    /// The recovery breath, held for a few seconds.
    Recovery,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct BreathSession {
    pub phase: BreathPhase,
    pub phase_started_ms: i64,
    /// 1-based.
    pub round: u32,
    pub rounds: Vec<BreathRound>,
    pub target_breaths: u32,
    pub recovery_secs: u32,
    pub pace_secs: f64,
    /// Faster or slower than that, in percent.
    #[serde(default)]
    pub speed_percent: i32,
    #[serde(default)]
    pub mode: BreathMode,
    /// The paced kinds: one cycle's steps, and how many cycles. They run on
    /// the activity's own clock (so they pause with it), not the phases above.
    #[serde(default)]
    pub steps: Vec<BreathStep>,
    #[serde(default)]
    pub cycles: u32,
}

/// How far the speed slider goes, either way.
pub const BREATH_SPEED_MOST: i32 = 25;

fn clamp_breath_speed(percent: i32) -> i32 {
    percent.clamp(-BREATH_SPEED_MOST, BREATH_SPEED_MOST)
}

impl BreathSession {
    /// Seconds per breath as guided: the pace, at the slider's speed.
    pub fn guide_secs(&self) -> f64 {
        self.pace_secs / (1.0 + f64::from(self.speed_percent) / 100.0)
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct MeditationSession {
    pub target_secs: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct Pause {
    pub from_ms: i64,
    pub to_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Session {
    pub kind: WorkoutKind,
    pub started_at_ms: i64,
    pub paused_at_ms: Option<i64>,
    /// Time spent paused, not counting a pause still going.
    pub paused_ms: i64,
    /// Each pause that's over: from when to when.
    #[serde(default)]
    pub pauses: Vec<Pause>,
    pub keep_screen_on: bool,
    pub lifting: Option<LiftingSession>,
    pub gps: Option<GpsLive>,
    pub timer: Option<TimerSession>,
    pub breath: Option<BreathSession>,
    pub meditation: Option<MeditationSession>,
    /// Nerve gliding: each glide's sets so far.
    #[serde(default)]
    pub nerve: Option<NerveLog>,
}

impl Session {
    fn new(kind: WorkoutKind, now_ms: i64, keep_screen_on: bool) -> Session {
        Session {
            kind,
            started_at_ms: now_ms,
            paused_at_ms: None,
            paused_ms: 0,
            pauses: vec![],
            keep_screen_on,
            lifting: None,
            gps: None,
            timer: None,
            breath: None,
            meditation: None,
            nerve: None,
        }
    }

    pub fn lifting(routine: Option<&Routine>, library: &[Exercise], now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(WorkoutKind::Lifting, now_ms, screen);
        let exercises = routine
            .map(|r| {
                r.exercises
                    .iter()
                    .filter_map(|re| {
                        let ex = library.iter().find(|e| e.id == re.exercise_id)?;
                        Some(ExerciseLog {
                            exercise_id: ex.id.clone(),
                            name: ex.name.clone(),
                            equipment: ex.equipment,
                            rest_secs: re.rest_secs,
                            sets: re
                                .sets
                                .iter()
                                .map(|p| SetLog { target_reps: p.reps, reps: p.reps, weight_kg: p.weight_kg, done: false, done_at_ms: None })
                                .collect(),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();
        s.lifting = Some(LiftingSession {
            routine_id: routine.map(|r| r.id.clone()),
            routine_name: routine.map(|r| r.name.clone()).unwrap_or_else(|| "Weights".into()),
            exercises,
            current: 0,
            rest_until_ms: None,
            rest_total_secs: 0,
        });
        s
    }

    pub fn gps(kind: WorkoutKind, now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(kind, now_ms, screen);
        s.gps = Some(GpsLive::default());
        s
    }

    pub fn timer(kind: WorkoutKind, mode: TimerMode, program: Option<TimerProgram>, countdown_secs: u32, now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(kind, now_ms, screen);
        s.timer = Some(TimerSession { mode, program, countdown_secs });
        s
    }

    pub fn meditation(target_secs: u32, now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(WorkoutKind::Meditation, now_ms, screen);
        s.meditation = Some(MeditationSession { target_secs });
        s
    }

    pub fn breathing(settings: &Settings, mode: BreathMode, now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(WorkoutKind::Breathing, now_ms, screen);
        s.breath = Some(BreathSession {
            phase: BreathPhase::Breathing,
            phase_started_ms: now_ms,
            round: 1,
            rounds: vec![],
            target_breaths: settings.breath_count.max(1),
            recovery_secs: settings.breath_recovery_secs,
            pace_secs: settings.breath_pace_secs,
            speed_percent: clamp_breath_speed(settings.breath_speed_percent),
            mode,
            steps: mode.steps(settings),
            cycles: mode.cycles(settings),
        });
        s
    }

    pub fn nerve_glide(settings: &Settings, now_ms: i64, screen: bool) -> Session {
        let mut s = Session::new(WorkoutKind::NerveGlide, now_ms, screen);
        let all = crate::glides::catalogue();
        let mut chosen: Vec<_> = all.iter().filter(|g| settings.glides.contains(&g.id)).collect();
        if chosen.is_empty() {
            chosen = all.iter().collect();
        }
        s.nerve = Some(NerveLog {
            glides: chosen
                .into_iter()
                .map(|g| GlideLog {
                    glide: g.id.clone(),
                    name: g.name.clone(),
                    reps: settings.glide_reps.max(1),
                    target_sets: settings.glide_sets.max(1),
                    left_sets: 0,
                    right_sets: 0,
                    left_at_ms: vec![],
                    right_at_ms: vec![],
                })
                .collect(),
        });
        s
    }

    /// How long the workout has run, less pauses.
    pub fn elapsed_ms(&self, now_ms: i64) -> i64 {
        let paused_now = self.paused_at_ms.map(|p| (now_ms - p).max(0)).unwrap_or(0);
        (now_ms - self.started_at_ms - self.paused_ms - paused_now).max(0)
    }

    /// The time by the clock when it had run for `elapsed_ms`: the inverse
    /// of [Session::elapsed_ms], over the pauses that are over.
    pub fn clock_at(&self, elapsed_ms: i64) -> i64 {
        let mut at = self.started_at_ms + elapsed_ms;
        for p in &self.pauses {
            if p.from_ms < at {
                at += p.to_ms - p.from_ms;
            }
        }
        at
    }

    pub fn pause(&mut self, now_ms: i64) {
        if self.paused_at_ms.is_none() {
            self.paused_at_ms = Some(now_ms);
        }
    }

    pub fn resume(&mut self, now_ms: i64) {
        if let Some(p) = self.paused_at_ms.take() {
            self.paused_ms += (now_ms - p).max(0);
            self.pauses.push(Pause { from_ms: p, to_ms: now_ms.max(p) });
            if let Some(g) = self.gps.as_mut() {
                g.seg += 1;
                g.recent.clear();
                g.fast_since_ms = None;
                g.auto_paused = false;
                g.still_since_ms = None;
                // Height gained while paused (a ski lift, a drive up) isn't climbed.
                g.ele_ref = None;
                if g.back_at_start {
                    // Going on from the start: it must go away and come back again to pause again.
                    g.back_at_start = false;
                    g.farthest_m = 0.0;
                }
            }
        }
    }

    /// Back where it started, standing still for a few minutes: the activity's
    /// over but wasn't finished, so it pauses itself as of when it stopped
    /// there. Called with each fix and now and then without one (indoors,
    /// the GPS may give none). True if it paused.
    pub fn check_back_at_start(&mut self, now_ms: i64) -> bool {
        if self.paused_at_ms.is_some() {
            return false;
        }
        let Some(g) = self.gps.as_mut() else { return false };
        let (Some(slat), Some(slon), Some(lat), Some(lon), Some(since)) =
            (g.start_lat, g.start_lon, g.still_lat, g.still_lon, g.still_since_ms)
        else {
            return false;
        };
        if g.farthest_m < AWAY_M
            || geo::haversine_m(slat, slon, lat, lon) > START_RADIUS_M
            || now_ms - since < STILL_FOR_MS
        {
            return false;
        }
        g.back_at_start = true;
        g.recent.clear();
        g.fast_since_ms = None;
        g.still_since_ms = None;
        self.paused_at_ms = Some(since.max(self.started_at_ms));
        true
    }

    // ------------------------------------------------------------ lifting

    /// A set done with `reps`: the rest after it starts, and its exercise is
    /// the current one (or the next with sets to do, if it was the last).
    /// One already done only has its reps put right.
    pub fn complete_set(&mut self, ex: usize, set: usize, reps: u32, now_ms: i64) {
        let Some(l) = self.lifting.as_mut() else { return };
        let Some(e) = l.exercises.get_mut(ex) else { return };
        let rest = e.rest_secs;
        let Some(s) = e.sets.get_mut(set) else { return };
        s.reps = reps;
        if s.done {
            return;
        }
        s.done = true;
        s.done_at_ms = Some(now_ms);
        l.current = ex as u32;
        l.rest_until_ms = (rest > 0).then_some(now_ms + rest as i64 * 1000);
        l.rest_total_secs = rest;
        l.settle();
    }

    pub fn undo_set(&mut self, ex: usize, set: usize) {
        let Some(l) = self.lifting.as_mut() else { return };
        let latest = l.exercises.iter().flat_map(|e| &e.sets).filter_map(|s| s.done_at_ms).max();
        if let Some(s) = l.exercises.get_mut(ex).and_then(|e| e.sets.get_mut(set)).filter(|s| s.done) {
            if s.done_at_ms == latest {
                // The rest was this set's.
                l.rest_until_ms = None;
            }
            s.done = false;
            s.done_at_ms = None;
            s.reps = s.target_reps;
            l.current = ex as u32;
        }
    }

    /// The weight of one set, or with `set` = None of every set not yet done.
    pub fn set_weight(&mut self, ex: usize, set: Option<usize>, weight_kg: f64) {
        let Some(e) = self.lifting.as_mut().and_then(|l| l.exercises.get_mut(ex)) else { return };
        let w = weight_kg.max(0.0);
        match set {
            Some(i) => {
                if let Some(s) = e.sets.get_mut(i) {
                    s.weight_kg = w;
                }
            }
            None => e.sets.iter_mut().filter(|s| !s.done).for_each(|s| s.weight_kg = w),
        }
    }

    pub fn set_target_reps(&mut self, ex: usize, set: usize, reps: u32) {
        if let Some(s) = self.lifting.as_mut().and_then(|l| l.exercises.get_mut(ex)).and_then(|e| e.sets.get_mut(set)) {
            s.target_reps = reps;
            if !s.done {
                s.reps = reps;
            }
        }
    }

    pub fn add_set(&mut self, ex: usize) {
        let Some(l) = self.lifting.as_mut() else { return };
        if let Some(e) = l.exercises.get_mut(ex) {
            let last = e.sets.last().cloned().unwrap_or(SetLog { target_reps: 10, reps: 10, weight_kg: 0.0, done: false, done_at_ms: None });
            e.sets.push(SetLog { reps: last.target_reps, done: false, done_at_ms: None, ..last });
            l.settle();
        }
    }

    pub fn remove_set(&mut self, ex: usize, set: usize) {
        let Some(l) = self.lifting.as_mut() else { return };
        if let Some(e) = l.exercises.get_mut(ex).filter(|e| set < e.sets.len()) {
            e.sets.remove(set);
            l.settle();
        }
    }

    pub fn add_exercise(&mut self, ex: &Exercise, rest_secs: u32) {
        if let Some(l) = self.lifting.as_mut() {
            l.exercises.push(ExerciseLog {
                exercise_id: ex.id.clone(),
                name: ex.name.clone(),
                equipment: ex.equipment,
                rest_secs,
                sets: (0..3).map(|_| SetLog { target_reps: 10, reps: 10, weight_kg: 0.0, done: false, done_at_ms: None }).collect(),
            });
            l.current = l.exercises.len() as u32 - 1;
        }
    }

    pub fn remove_exercise(&mut self, ex: usize) {
        if let Some(l) = self.lifting.as_mut() {
            if ex < l.exercises.len() {
                l.exercises.remove(ex);
                if l.current as usize > ex {
                    // The same exercise as before, now one place earlier.
                    l.current -= 1;
                }
                l.current = l.current.min(l.exercises.len().saturating_sub(1) as u32);
                l.settle();
            }
        }
    }

    // ---------------------------------------------------------------- GPS

    /// Takes a GPS fix: returns it as it is to be kept in the trail, or None
    /// when it's too inaccurate or too close to the last one to count (GPS
    /// jitter while standing still mustn't add distance).
    pub fn add_point(&mut self, p: TrackPoint, last: Option<&TrackPoint>) -> Option<TrackPoint> {
        self.add_fix(p, last, None)
    }

    /// [Self::add_point], with the speed the GPS gave with the fix (m/s), if any.
    pub fn add_fix(&mut self, p: TrackPoint, last: Option<&TrackPoint>, reported_mps: Option<f64>) -> Option<TrackPoint> {
        if self.paused_at_ms.is_some() {
            return None;
        }
        let kind = self.kind;
        let g = self.gps.as_mut()?;
        if !(p.lat.is_finite() && p.lon.is_finite()) || p.accuracy > 40.0 {
            return None;
        }
        let p = TrackPoint { seg: g.seg, ..p };
        if g.start_lat.is_none() {
            g.start_lat = Some(p.lat);
            g.start_lon = Some(p.lon);
        }

        // The pace over the last ten seconds or more. Too fast for long (the
        // hike's over and the car's driving home) pauses the workout as of
        // the fix before the speed went up (see `trim_after`).
        g.recent.retain(|f| f.t_ms <= p.t_ms && p.t_ms - f.t_ms <= RECENT_MS);
        if let Some(prev) = g.recent.last() {
            let dt = (p.t_ms - prev.t_ms) as f64 / 1000.0;
            if dt > 0.0 && geo::haversine_m(prev.lat, prev.lon, p.lat, p.lon) / dt > max_jump_mps(kind) {
                return None; // a bad fix: it mustn't set the pace either
            }
        }
        g.last_lat = Some(p.lat);
        g.last_lon = Some(p.lon);
        let pace = g.recent.iter().rev().find(|f| p.t_ms - f.t_ms >= PACE_WINDOW_MS).map(|f| {
            (f.t_ms, geo::haversine_m(f.lat, f.lon, p.lat, p.lon) / ((p.t_ms - f.t_ms) as f64 / 1000.0))
        });
        update_speed(g, kind, &p, reported_mps);
        g.recent.push(p.clone());

        // How far it has gone, and whether it's standing still (and since when).
        if let (Some(slat), Some(slon)) = (g.start_lat, g.start_lon) {
            g.farthest_m = g.farthest_m.max(geo::haversine_m(slat, slon, p.lat, p.lon));
        }
        let still = match (g.still_lat, g.still_lon, g.still_since_ms) {
            (Some(lat), Some(lon), Some(_)) => geo::haversine_m(lat, lon, p.lat, p.lon) <= STILL_RADIUS_M,
            _ => false,
        };
        if !still {
            g.still_lat = Some(p.lat);
            g.still_lon = Some(p.lon);
            g.still_since_ms = Some(p.t_ms);
        }
        if self.check_back_at_start(p.t_ms) {
            return None;
        }
        let g = self.gps.as_mut()?;

        match pace {
            Some((from, v)) if v > top_speed_mps(kind) => {
                let since = *g.fast_since_ms.get_or_insert(from);
                if p.t_ms - since >= too_fast_for_ms(kind) {
                    // The last fix before the pace went up: the trail is cut back to it.
                    let at = since;
                    g.auto_paused = true;
                    g.recent.clear();
                    g.fast_since_ms = None;
                    self.paused_at_ms = Some(at.max(self.started_at_ms));
                }
                // Held back until it's known whether it's a glitch or a car.
                return None;
            }
            Some(_) => g.fast_since_ms = None,
            None if g.fast_since_ms.is_some() => return None,
            None => {}
        }

        let accept = match last {
            None => true,
            Some(l) if l.seg != p.seg => true,
            Some(l) => {
                let d = geo::haversine_m(l.lat, l.lon, p.lat, p.lon);
                let needed = (p.accuracy.min(20.0) * 0.6).max(4.0);
                if d < needed {
                    false
                } else {
                    let dt = (p.t_ms - l.t_ms).max(0) as f64 / 1000.0;
                    // A jump faster than any human leg or bike (or car) is a bad fix.
                    !(dt > 0.0 && d / dt > max_jump_mps(kind))
                }
            }
        };
        if !accept {
            return None;
        }
        g.count(last, &p);
        Some(p)
    }

    /// Counts the trail's points the stats don't have yet: they're saved only
    /// now and then, the trail with every point, so an app ended by Android
    /// comes back a few points behind. True if there were any.
    pub fn catch_up(&mut self, track: &[TrackPoint]) -> bool {
        let Some(g) = self.gps.as_mut() else { return false };
        let from = g.points as usize;
        for i in from..track.len() {
            let p = &track[i];
            g.count(i.checked_sub(1).map(|k| &track[k]), p);
            g.last_lat = Some(p.lat);
            g.last_lon = Some(p.lon);
            if let (Some(lat), Some(lon)) = (g.start_lat, g.start_lon) {
                g.farthest_m = g.farthest_m.max(geo::haversine_m(lat, lon, p.lat, p.lon));
            } else {
                g.start_lat = Some(p.lat);
                g.start_lon = Some(p.lon);
            }
        }
        from < track.len()
    }

    /// Takes the trail's points after `t_ms` back off it, and their distance
    /// and time off the stats: the start of a drive, caught too late.
    pub fn trim_after(&mut self, track: &mut Vec<TrackPoint>, t_ms: i64) -> bool {
        let Some(g) = self.gps.as_mut() else { return false };
        let mut trimmed = false;
        while track.last().is_some_and(|p| p.t_ms > t_ms) {
            let p = track.pop().unwrap();
            trimmed = true;
            g.points = g.points.saturating_sub(1);
            if let Some((d, secs)) = track.last().and_then(|prev| step_between(prev, &p)) {
                g.distance_m = (g.distance_m - d).max(0.0);
                g.moving_secs = (g.moving_secs - secs).max(0.0);
            }
        }
        if trimmed {
            // The climb is told from the whole way: again, without what went.
            let mut climbed = GpsLive::default();
            let mut seg = None;
            for p in track.iter() {
                if seg.replace(p.seg) != Some(p.seg) {
                    climbed.ele_ref = None;
                }
                climbed.climb(p.alt);
            }
            g.elevation_gain_m = g.elevation_gain_m.min(climbed.elevation_gain_m);
            g.ele_ref = climbed.ele_ref;
        }
        if let Some(l) = track.last() {
            g.last_lat = Some(l.lat);
            g.last_lon = Some(l.lon);
        }
        trimmed
    }

    // ------------------------------------------------------------- glides

    /// How many sets of a glide are done on one side (at most its target).
    pub fn set_glide_sets(&mut self, glide: usize, left: bool, sets: u32, now_ms: i64) {
        let Some(g) = self.nerve.as_mut().and_then(|n| n.glides.get_mut(glide)) else { return };
        let sets = sets.min(g.target_sets);
        let (done, at) = if left { (&mut g.left_sets, &mut g.left_at_ms) } else { (&mut g.right_sets, &mut g.right_at_ms) };
        *done = sets;
        // Several marked at once were all done by now.
        at.resize(sets as usize, now_ms);
    }

    // ------------------------------------------------------------ breath

    /// The speed slider. While breathing, the guide carries on from the same
    /// point of the same breath rather than jumping.
    pub fn set_breath_speed(&mut self, percent: i32, now_ms: i64) {
        let Some(b) = self.breath.as_mut() else { return };
        let before = b.guide_secs();
        b.speed_percent = clamp_breath_speed(percent);
        if b.phase == BreathPhase::Breathing && before > 0.0 {
            let el = (now_ms - b.phase_started_ms).max(0) as f64;
            b.phase_started_ms = now_ms - (el * b.guide_secs() / before).round() as i64;
        }
    }

    /// The button: done breathing → hold; can't hold any longer → recovery
    /// breath; recovery over → the next round. Breath holds only: the paced
    /// kinds go by the clock.
    pub fn breath_advance(&mut self, now_ms: i64) {
        let Some(b) = self.breath.as_mut().filter(|b| b.mode == BreathMode::Holds) else { return };
        match b.phase {
            BreathPhase::Breathing => b.phase = BreathPhase::Hold,
            BreathPhase::Hold => {
                b.rounds.push(BreathRound {
                    breaths: b.target_breaths,
                    hold_secs: (now_ms - b.phase_started_ms).max(0) as f64 / 1000.0,
                    recovery_secs: b.recovery_secs,
                    hold_at_ms: Some(b.phase_started_ms),
                });
                b.phase = BreathPhase::Recovery;
            }
            BreathPhase::Recovery => {
                b.phase = BreathPhase::Breathing;
                b.round += 1;
            }
        }
        b.phase_started_ms = now_ms;
    }
}

// ------------------------------------------------------------------ timer

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FlatStep {
    pub label: String,
    pub secs: u32,
    pub intensity: Intensity,
    /// Which pass through its block this is (1-based), of `reps`.
    pub rep: u32,
    pub reps: u32,
}

/// A program's intervals in the order they play, blocks repeated.
pub fn flatten(program: &TimerProgram) -> Vec<FlatStep> {
    let mut out = vec![];
    for b in &program.blocks {
        let reps = b.repeats.max(1);
        for rep in 1..=reps {
            for i in &b.intervals {
                if i.secs == 0 {
                    continue;
                }
                out.push(FlatStep { label: i.label.clone(), secs: i.secs, intensity: i.intensity, rep, reps });
            }
        }
    }
    out
}

/// The intervals played in `elapsed_ms` of a program, at `clock`'s times.
pub fn played(program: &TimerProgram, elapsed_ms: i64, clock: impl Fn(i64) -> i64) -> Vec<IntervalLog> {
    let mut at = 0;
    let mut out = vec![];
    for s in flatten(program) {
        let to = (at + s.secs as i64 * 1000).min(elapsed_ms);
        if to <= at {
            break;
        }
        out.push(IntervalLog { label: s.label, intensity: s.intensity, rep: s.rep, reps: s.reps, from_ms: clock(at), to_ms: clock(to), secs: (to - at) as f64 / 1000.0 });
        at = to;
    }
    out
}

pub fn program_secs(program: &TimerProgram) -> u64 {
    flatten(program).iter().map(|s| s.secs as u64).sum()
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TimerStatus {
    pub mode: TimerMode,
    pub elapsed_ms: i64,
    /// The interval playing (0-based) of `count`.
    pub index: u32,
    pub count: u32,
    pub label: String,
    pub intensity: Intensity,
    pub step_remaining_ms: i64,
    pub step_total_ms: i64,
    pub total_remaining_ms: i64,
    pub total_ms: i64,
    pub rep: u32,
    pub reps: u32,
    pub next_label: Option<String>,
    pub finished: bool,
}

pub fn timer_status(t: &TimerSession, elapsed_ms: i64) -> TimerStatus {
    let base = TimerStatus {
        mode: t.mode,
        elapsed_ms,
        index: 0,
        count: 1,
        label: String::new(),
        intensity: Intensity::Moderate,
        step_remaining_ms: 0,
        step_total_ms: 0,
        total_remaining_ms: 0,
        total_ms: 0,
        rep: 1,
        reps: 1,
        next_label: None,
        finished: false,
    };
    match t.mode {
        TimerMode::Stopwatch => TimerStatus { label: "Ride".into(), ..base },
        TimerMode::Countdown => {
            let total = t.countdown_secs as i64 * 1000;
            let left = (total - elapsed_ms).max(0);
            TimerStatus {
                label: "Ride".into(),
                step_remaining_ms: left,
                step_total_ms: total,
                total_remaining_ms: left,
                total_ms: total,
                finished: left == 0,
                ..base
            }
        }
        TimerMode::Program => {
            let steps = t.program.as_ref().map(flatten).unwrap_or_default();
            let total: i64 = steps.iter().map(|s| s.secs as i64 * 1000).sum();
            let count = steps.len() as u32;
            let mut at = 0i64;
            for (i, s) in steps.iter().enumerate() {
                let len = s.secs as i64 * 1000;
                if elapsed_ms < at + len {
                    return TimerStatus {
                        index: i as u32,
                        count,
                        label: s.label.clone(),
                        intensity: s.intensity,
                        step_remaining_ms: at + len - elapsed_ms,
                        step_total_ms: len,
                        total_remaining_ms: total - elapsed_ms,
                        total_ms: total,
                        rep: s.rep,
                        reps: s.reps,
                        next_label: steps.get(i + 1).map(|n| n.label.clone()),
                        ..base
                    };
                }
                at += len;
            }
            TimerStatus {
                index: count,
                count,
                label: "Done".into(),
                intensity: Intensity::Rest,
                total_ms: total,
                finished: true,
                ..base
            }
        }
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BreathStatus {
    /// Seconds per breath as guided now; 0 without the guide.
    pub guide_secs: f64,
    pub phase: BreathPhase,
    pub round: u32,
    pub phase_elapsed_ms: i64,
    /// Breaths so far by the pacing guide (0 without it).
    pub breaths_guided: u32,
    /// 0..1 through the current breath: in for the first half, out for the second.
    pub breath_progress: f64,
    pub recovery_remaining_ms: i64,
    pub best_hold_secs: f64,
    pub last_hold_secs: Option<f64>,
}

pub fn breath_status(b: &BreathSession, now_ms: i64) -> BreathStatus {
    let el = (now_ms - b.phase_started_ms).max(0);
    let pace_ms = (b.guide_secs() * 1000.0) as i64;
    let (guided, progress) = if b.phase == BreathPhase::Breathing && pace_ms > 0 {
        (((el / pace_ms) as u32).min(b.target_breaths), (el % pace_ms) as f64 / pace_ms as f64)
    } else {
        (0, 0.0)
    };
    BreathStatus {
        guide_secs: b.guide_secs(),
        phase: b.phase,
        round: b.round,
        phase_elapsed_ms: el,
        breaths_guided: guided,
        breath_progress: progress,
        recovery_remaining_ms: if b.phase == BreathPhase::Recovery { (b.recovery_secs as i64 * 1000 - el).max(0) } else { 0 },
        best_hold_secs: b.rounds.iter().map(|r| r.hold_secs).fold(0.0, f64::max),
        last_hold_secs: b.rounds.last().map(|r| r.hold_secs),
    }
}

/// Where a paced breathing activity (equal, box, 4-7-8) is.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PacedBreathStatus {
    pub movement: BreathMove,
    /// The step playing (0-based), counted through every cycle.
    pub index: u32,
    /// 1-based, of `cycles`.
    pub cycle: u32,
    pub cycles: u32,
    pub cycles_done: u32,
    pub step_remaining_ms: i64,
    /// How full the lungs are, 0..1.
    pub fill: f64,
    pub total_ms: i64,
    pub finished: bool,
}

/// None for breath holds.
pub fn paced_breath_status(b: &BreathSession, elapsed_ms: i64) -> Option<PacedBreathStatus> {
    let cycle_ms: i64 = b.steps.iter().map(|s| s.secs as i64 * 1000).sum();
    if b.mode == BreathMode::Holds || cycle_ms <= 0 {
        return None;
    }
    let el = elapsed_ms.max(0);
    let total_ms = cycle_ms * b.cycles as i64;
    let done = (el / cycle_ms).min(b.cycles as i64) as u32;
    let base = PacedBreathStatus {
        movement: BreathMove::Out,
        index: b.cycles * b.steps.len() as u32,
        cycle: (done + 1).min(b.cycles),
        cycles: b.cycles,
        cycles_done: done,
        step_remaining_ms: 0,
        fill: 0.0,
        total_ms,
        finished: el >= total_ms,
    };
    if base.finished {
        return Some(base);
    }
    let mut at = el % cycle_ms;
    for (i, s) in b.steps.iter().enumerate() {
        let len = s.secs as i64 * 1000;
        if at < len {
            // Eased, as a breath is: slow at each end.
            let k = 0.5 - 0.5 * (std::f64::consts::PI * at as f64 / len as f64).cos();
            return Some(PacedBreathStatus {
                movement: s.movement,
                index: done * b.steps.len() as u32 + i as u32,
                step_remaining_ms: len - at,
                fill: match s.movement {
                    BreathMove::In => k,
                    BreathMove::HoldFull => 1.0,
                    BreathMove::Out => 1.0 - k,
                    BreathMove::HoldEmpty => 0.0,
                },
                ..base
            });
        }
        at -= len;
    }
    Some(base)
}
