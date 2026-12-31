//! Evolve's engine. The Android app (Jetpack Compose) drives it through the
//! [Engine] object, which UniFFI exposes to Kotlin. It keeps everything in
//! a folder of JSON files:
//!
//! * `data.json`: settings, exercises, routines, programs, workouts, weights
//! * `tracks/<workout id>.json`: each GPS workout's trail
//! * `heart/<workout id>.json`: the heart rate during a workout, from a watch
//! * `steps.json`: each day's steps, read from Health Connect
//! * `sleep.json`: the nights read from Health Connect
//! * `session.json`, `session-track.ndjson` and `session-heart.ndjson`: the workout under way
//!
//! Every change is written at once (to a temporary file, then renamed), so
//! nothing is lost if Android ends the app.

use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

pub mod format;
pub mod geo;
pub mod glides;
pub mod heart;
pub mod model;
pub mod ride;
pub mod seed;
pub mod overview;
pub mod session;
pub mod sleep;
pub mod stats;

pub use glides::GlideInfo;
pub use heart::{HeartDetail, HeartLog, HeartMark, HeartSample, HeartSpan, HeartZone};
pub use model::*;
pub use session::*;
pub use overview::{GraphCard, GraphGroup};
pub use ride::{RideCompare, RideEstimate};
pub use sleep::{SleepAverage, SleepAverages, SleepNight, SleepPeriod, SleepScore, SleepScorePart, SleepSession, SleepSpan, SleepStage, SleepStageKind};
pub use stats::*;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum EvolveError {
    #[error("{msg}")]
    Io { msg: String },
    #[error("{msg}")]
    BadData { msg: String },
    #[error("{msg}")]
    NoSession { msg: String },
}

impl From<std::io::Error> for EvolveError {
    fn from(e: std::io::Error) -> Self {
        EvolveError::Io { msg: e.to_string() }
    }
}

impl From<serde_json::Error> for EvolveError {
    fn from(e: serde_json::Error) -> Self {
        EvolveError::BadData { msg: e.to_string() }
    }
}

type Result<T> = std::result::Result<T, EvolveError>;

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AppLibrary {
    pub settings: Settings,
    pub exercises: Vec<Exercise>,
    pub routines: Vec<Routine>,
    pub programs: Vec<TimerProgram>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct WorkoutSummary {
    pub id: String,
    pub kind: WorkoutKind,
    pub name: String,
    pub started_at_ms: i64,
    pub duration_secs: f64,
    pub headline: String,
}

#[derive(Debug, Clone, PartialEq, Default, uniffi::Record)]
pub struct HistoryFilter {
    /// Only these kinds; empty for all.
    pub kinds: Vec<WorkoutKind>,
    /// Only names or notes containing this (any case).
    pub query: String,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GpsUpdate {
    /// The fix as kept in the trail, or None if it didn't count.
    pub kept: Option<TrackPoint>,
    pub live: GpsLive,
    /// This fix paused the workout: it's been going too fast for too long
    /// (`live.auto_paused`), or it's back at the start and standing still
    /// (`live.back_at_start`).
    pub paused: bool,
}

/// A place on the map: one of a route's stops, or a point along its way.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct LatLon {
    pub lat: f64,
    pub lon: f64,
}

/// A saved track as it would be with fewer points (see [Engine::thin_preview]).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ThinPreview {
    pub points: Vec<TrackPoint>,
    pub kept: u32,
    pub total: u32,
    /// What the track takes on the phone (and in an export), thinned and as it is.
    pub bytes: u64,
    pub total_bytes: u64,
}

/// A car, plane or boat ride's track is thinned to this as it's saved: the
/// points on straight stretches go (most of a long drive's or a flight's),
/// and what's left is within a few metres of the way it went.
pub const VEHICLE_THIN_M: f64 = 5.0;

/// A leg of a drawn route longer than this follows the great circle (a flight).
const GREAT_CIRCLE_FROM_M: f64 = 20_000.0;

/// The track of a route drawn after the fact: its stops in order, the long
/// legs along great circles, and times spread over the duration by distance.
pub fn route_track(points: &[LatLon], started_at_ms: i64, duration_secs: f64) -> Vec<TrackPoint> {
    let mut way: Vec<(f64, f64)> = vec![];
    for w in points.windows(2) {
        let (a, b) = (w[0], w[1]);
        let leg = if geo::haversine_m(a.lat, a.lon, b.lat, b.lon) > GREAT_CIRCLE_FROM_M {
            geo::great_circle(a.lat, a.lon, b.lat, b.lon, GREAT_CIRCLE_FROM_M / 2.0)
        } else {
            vec![(a.lat, a.lon), (b.lat, b.lon)]
        };
        for p in leg {
            if way.last() != Some(&p) {
                way.push(p);
            }
        }
    }
    if points.len() == 1 {
        way.push((points[0].lat, points[0].lon));
    }
    let mut along = vec![0.0];
    for w in way.windows(2) {
        along.push(along.last().unwrap() + geo::haversine_m(w[0].0, w[0].1, w[1].0, w[1].1));
    }
    let total = along.last().copied().unwrap_or(0.0);
    way.iter()
        .zip(along)
        .map(|(&(lat, lon), d)| TrackPoint {
            lat,
            lon,
            alt: None,
            t_ms: started_at_ms + if total > 0.0 { (duration_secs * 1000.0 * d / total) as i64 } else { 0 },
            accuracy: 0.0,
            seg: 0,
        })
        .collect()
}

/// A place a trip stood still for a while (see [geo::stops]): out of the
/// car for a walk, off the boat for a swim.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackStop {
    /// The middle of where it stood.
    pub lat: f64,
    pub lon: f64,
    pub from_ms: i64,
    pub to_ms: i64,
}

/// The stops along a track, the first and the last place left out (waiting
/// to set off, or the recording left on after arriving, isn't a stop on the
/// way), and a filled-in start too.
pub fn track_stops(track: &[TrackPoint]) -> Vec<TrackStop> {
    stops_in(track, false)
}

/// The stops of an activity under way: as [track_stops], and a stop still
/// going on at the end too (stopped there now).
pub fn track_stops_so_far(track: &[TrackPoint]) -> Vec<TrackStop> {
    stops_in(track, true)
}

fn stops_in(track: &[TrackPoint], to_the_end: bool) -> Vec<TrackStop> {
    let real: Vec<TrackPoint> = track
        .iter()
        .filter(|p| p.seg != FILLED_SEG)
        .cloned()
        .collect();
    geo::stops(&real, geo::STOP_RADIUS_M, geo::STOP_MIN_MS)
        .into_iter()
        .filter(|&(a, b)| a > 0 && (to_the_end || b + 1 < real.len()))
        .map(|(a, b)| {
            // Each fix weighs as long as it lasted: the fixes arriving and
            // leaving pass quickly, the ones while stopped don't.
            let (mut lat, mut lon, mut sum) = (0.0, 0.0, 0.0);
            for k in a..=b {
                let w = if k < b {
                    (real[k + 1].t_ms - real[k].t_ms).max(1) as f64
                } else {
                    1.0
                };
                lat += real[k].lat * w;
                lon += real[k].lon * w;
                sum += w;
            }
            TrackStop {
                lat: lat / sum,
                lon: lon / sum,
                from_ms: real[a].t_ms,
                to_ms: real[b].t_ms,
            }
        })
        .collect()
}

/// A recorded trip whose end isn't where the recording began: the start
/// was probably missed (see [Engine::late_start]).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LateStart {
    /// From where it ended to where the recording began.
    pub gap_m: f64,
    /// How long that would have taken at the trip's average speed (whole minutes).
    pub suggested_secs: f64,
    /// Already filled in: what was added.
    pub filled: Option<FilledStart>,
}

/// An end this far from where the recording began suggests a late start.
const LATE_START_FROM_M: f64 = 100.0;

/// The track with its start filled in: a way from the end to where the
/// recording began (along the great circle if long), taking `secs` and
/// arriving as the recording began, put before it as the [FILLED_SEG]
/// segment. A start filled in before is replaced.
pub fn fill_start(track: &[TrackPoint], secs: f64) -> Vec<TrackPoint> {
    let real: Vec<TrackPoint> = track
        .iter()
        .filter(|p| p.seg != FILLED_SEG)
        .cloned()
        .collect();
    let (Some(first), Some(last)) = (real.first(), real.last()) else {
        return real;
    };
    let secs = secs.max(0.0);
    let ends = [
        LatLon {
            lat: last.lat,
            lon: last.lon,
        },
        LatLon {
            lat: first.lat,
            lon: first.lon,
        },
    ];
    let mut out: Vec<TrackPoint> = route_track(&ends, first.t_ms - (secs * 1000.0) as i64, secs)
        .into_iter()
        .map(|p| TrackPoint {
            seg: FILLED_SEG,
            ..p
        })
        .collect();
    out.extend(real);
    out
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImportResult {
    pub workouts: u32,
    pub body_weights: u32,
    pub exercises: u32,
    pub routines: u32,
    pub programs: u32,
    pub sleep: u32,
}

/// An export: the database with every track in it.
#[derive(Debug, Serialize, Deserialize)]
struct ExportFile {
    app: String,
    exported_at_ms: i64,
    #[serde(flatten)]
    db: Database,
    #[serde(default)]
    tracks: HashMap<String, Vec<TrackPoint>>,
    #[serde(default)]
    sleep: Vec<SleepSession>,
    #[serde(default)]
    heart: HashMap<String, Vec<HeartSample>>,
    #[serde(default)]
    daily_steps: Vec<DaySteps>,
}

struct Inner {
    dir: PathBuf,
    db: Database,
    /// Oldest first.
    sleep: Vec<SleepSession>,
    /// Oldest first, one a day.
    steps: Vec<DaySteps>,
    session: Option<Session>,
    /// The workout under way's trail.
    track: Vec<TrackPoint>,
    /// Its heart rate, from Evolve's app on the watch.
    heart: Vec<HeartSample>,
}

#[derive(uniffi::Object)]
pub struct Engine {
    inner: Mutex<Inner>,
}

fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

static ID_COUNTER: AtomicU64 = AtomicU64::new(0);

/// Unique enough across devices too: time, a counter, and the clock's nanoseconds.
pub fn new_id() -> String {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.subsec_nanos()).unwrap_or(0);
    let n = ID_COUNTER.fetch_add(1, Ordering::Relaxed);
    format!("{:x}-{:x}{:x}", now_ms(), nanos & 0xffff, n & 0xfff)
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension("tmp");
    {
        let mut f = fs::File::create(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()?;
    }
    fs::rename(&tmp, path)?;
    Ok(())
}

/// Where a workout's trail or heart rate is kept.
fn workout_file(dir: &Path, folder: &str, id: &str) -> PathBuf {
    let safe: String = id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_').collect();
    dir.join(folder).join(format!("{safe}.json"))
}

fn read_track(dir: &Path, id: &str) -> Vec<TrackPoint> {
    fs::read(workout_file(dir, "tracks", id)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()
}

fn read_heart(dir: &Path, id: &str) -> Vec<HeartSample> {
    fs::read(workout_file(dir, "heart", id)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()
}

impl Inner {
    fn data_path(&self) -> PathBuf {
        self.dir.join("data.json")
    }
    fn sleep_path(&self) -> PathBuf {
        self.dir.join("sleep.json")
    }
    fn steps_path(&self) -> PathBuf {
        self.dir.join("steps.json")
    }
    fn session_path(&self) -> PathBuf {
        self.dir.join("session.json")
    }
    fn session_track_path(&self) -> PathBuf {
        self.dir.join("session-track.ndjson")
    }
    fn session_heart_path(&self) -> PathBuf {
        self.dir.join("session-heart.ndjson")
    }
    fn track_path(&self, id: &str) -> PathBuf {
        workout_file(&self.dir, "tracks", id)
    }
    fn heart_path(&self, id: &str) -> PathBuf {
        workout_file(&self.dir, "heart", id)
    }

    fn save(&self) -> Result<()> {
        write_atomic(&self.data_path(), &serde_json::to_vec(&self.db)?)
    }

    fn save_sleep(&self) -> Result<()> {
        write_atomic(&self.sleep_path(), &serde_json::to_vec(&self.sleep)?)
    }

    fn save_steps(&self) -> Result<()> {
        write_atomic(&self.steps_path(), &serde_json::to_vec(&self.steps)?)
    }

    fn load_heart(&self, id: &str) -> Vec<HeartSample> {
        read_heart(&self.dir, id)
    }

    /// When a workout ended. Where that wasn't kept, the trail knows (the
    /// time alone leaves out the pauses).
    fn ended_at(&self, w: &Workout) -> i64 {
        w.ended_at_ms.unwrap_or_else(|| {
            let timed = w.started_at_ms + (w.duration_secs * 1000.0) as i64;
            if w.gps.is_none() {
                return timed;
            }
            self.load_track(&w.id).last().map_or(timed, |p| p.t_ms.max(timed))
        })
    }

    /// Days as they are now, over those here; how many were new or changed.
    fn merge_steps(&mut self, days: Vec<DaySteps>) -> u32 {
        let mut changed = 0;
        for d in days {
            match self.steps.binary_search_by_key(&d.day, |x| x.day) {
                Ok(i) if self.steps[i] == d => continue,
                Ok(i) => self.steps[i] = d,
                Err(i) => self.steps.insert(i, d),
            }
            changed += 1;
        }
        changed
    }

    /// The session has paused itself as of some time back: the trail loses
    /// what came after, and both are saved.
    fn paused_back(&mut self) -> Result<()> {
        let at = self.session.as_ref().and_then(|s| s.paused_at_ms).unwrap_or(i64::MAX);
        let mut track = std::mem::take(&mut self.track);
        let trimmed = self.session_mut()?.trim_after(&mut track, at);
        self.track = track;
        if trimmed {
            self.save_session_track()?;
        }
        self.save_session()
    }

    fn save_session_track(&self) -> Result<()> {
        let mut text = String::new();
        for p in &self.track {
            text += &(serde_json::to_string(p)? + "\n");
        }
        write_atomic(&self.session_track_path(), text.as_bytes())
    }

    fn save_session(&self) -> Result<()> {
        match &self.session {
            Some(s) => write_atomic(&self.session_path(), &serde_json::to_vec(s)?),
            None => {
                let _ = fs::remove_file(self.session_path());
                let _ = fs::remove_file(self.session_track_path());
                let _ = fs::remove_file(self.session_heart_path());
                Ok(())
            }
        }
    }

    fn load_track(&self, id: &str) -> Vec<TrackPoint> {
        read_track(&self.dir, id)
    }

    fn session_mut(&mut self) -> Result<&mut Session> {
        self.session.as_mut().ok_or(EvolveError::NoSession { msg: "No activity is under way".into() })
    }

    fn start(&mut self, s: Session) -> Result<Session> {
        self.track.clear();
        self.heart.clear();
        let _ = fs::remove_file(self.session_track_path());
        let _ = fs::remove_file(self.session_heart_path());
        self.session = Some(s.clone());
        self.save_session()?;
        Ok(s)
    }

    fn summary(&self, w: &Workout) -> WorkoutSummary {
        WorkoutSummary {
            id: w.id.clone(),
            kind: w.kind,
            name: w.name.clone(),
            started_at_ms: w.started_at_ms,
            duration_secs: w.duration_secs,
            headline: format::headline(w, &self.db.settings),
        }
    }

    fn insert_workout(&mut self, w: Workout) {
        let at = self.db.workouts.partition_point(|x| x.started_at_ms > w.started_at_ms);
        self.db.workouts.insert(at, w);
    }

    /// Puts a workout whose start changed back in its place (newest first).
    fn resort(&mut self, id: &str) {
        if let Some(i) = self.db.workouts.iter().position(|w| w.id == id) {
            let w = self.db.workouts.remove(i);
            self.insert_workout(w);
        }
    }
}

#[uniffi::export]
impl Engine {
    /// Opens (or starts) the data in `dir`, the app's private files folder.
    #[uniffi::constructor]
    pub fn new(dir: String) -> Result<Arc<Engine>> {
        let dir = PathBuf::from(dir);
        fs::create_dir_all(dir.join("tracks"))?;
        let mut inner = Inner { dir, db: Database::default(), sleep: vec![], steps: vec![], session: None, track: vec![], heart: vec![] };
        let data = inner.data_path();
        inner.db = if data.exists() {
            let bytes = fs::read(&data)?;
            match serde_json::from_slice::<Database>(&bytes) {
                Ok(mut db) => {
                    db.upgrade();
                    db
                }
                Err(e) => {
                    // Keep the unreadable file aside rather than lose it.
                    let _ = fs::copy(&data, inner.dir.join(format!("data-unreadable-{}.json", now_ms())));
                    return Err(EvolveError::BadData { msg: format!("data.json could not be read: {e}") });
                }
            }
        } else {
            let db = seed::database();
            inner.db = db.clone();
            inner.save()?;
            db
        };
        inner.db.workouts.sort_by(|a, b| b.started_at_ms.cmp(&a.started_at_ms));
        if let Ok(bytes) = fs::read(inner.sleep_path()) {
            match serde_json::from_slice(&bytes) {
                Ok(sleep) => inner.sleep = sleep,
                // Set aside, and the nights are read from Health Connect again.
                Err(_) => {
                    let _ = fs::rename(inner.sleep_path(), inner.dir.join(format!("sleep-unreadable-{}.json", now_ms())));
                }
            }
        }
        if let Ok(bytes) = fs::read(inner.steps_path()) {
            // Unreadable, they're read from Health Connect again.
            inner.steps = serde_json::from_slice(&bytes).unwrap_or_default();
        }
        if let Ok(bytes) = fs::read(inner.session_path()) {
            inner.session = serde_json::from_slice(&bytes).ok();
            if inner.session.is_some() {
                if let Ok(text) = fs::read_to_string(inner.session_track_path()) {
                    inner.track = text.lines().filter_map(|l| serde_json::from_str(l).ok()).collect();
                    if !text.is_empty() && !text.ends_with('\n') {
                        // Ended halfway through a point: the next one mustn't join onto it.
                        inner.save_session_track()?;
                    }
                }
            }
            if inner.session.is_some() {
                if let Ok(text) = fs::read_to_string(inner.session_heart_path()) {
                    inner.heart = text.lines().filter_map(|l| serde_json::from_str(l).ok()).collect();
                }
            }
            if inner.session.as_mut().is_some_and(|s| s.catch_up(&inner.track)) {
                inner.save_session()?;
            }
        }
        Ok(Arc::new(Engine { inner: Mutex::new(inner) }))
    }

    // ------------------------------------------------------------ library

    pub fn library(&self) -> AppLibrary {
        let g = self.lock();
        AppLibrary {
            settings: g.db.settings.clone(),
            exercises: g.db.exercises.clone(),
            routines: g.db.routines.clone(),
            programs: g.db.programs.clone(),
        }
    }

    pub fn set_settings(&self, settings: Settings) -> Result<()> {
        let mut g = self.lock();
        g.db.settings = settings;
        g.save()
    }

    /// Adds the exercise (an empty id gets one) or replaces the one with its id.
    pub fn save_exercise(&self, exercise: Exercise) -> Result<Exercise> {
        let mut g = self.lock();
        let mut e = exercise;
        if e.id.is_empty() {
            e.id = new_id();
        }
        match g.db.exercises.iter_mut().find(|x| x.id == e.id) {
            Some(x) => *x = e.clone(),
            None => g.db.exercises.push(e.clone()),
        }
        g.db.exercises.sort_by_key(|x| x.name.to_lowercase());
        g.save()?;
        Ok(e)
    }

    /// Removes the exercise from the library and from routines (not from history).
    pub fn delete_exercise(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        g.db.exercises.retain(|e| e.id != id);
        for r in &mut g.db.routines {
            r.exercises.retain(|e| e.exercise_id != id);
        }
        g.save()
    }

    pub fn save_routine(&self, routine: Routine) -> Result<Routine> {
        let mut g = self.lock();
        let mut r = routine;
        if r.id.is_empty() {
            r.id = new_id();
        }
        match g.db.routines.iter_mut().find(|x| x.id == r.id) {
            Some(x) => *x = r.clone(),
            None => g.db.routines.push(r.clone()),
        }
        g.save()?;
        Ok(r)
    }

    pub fn delete_routine(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        g.db.routines.retain(|r| r.id != id);
        g.save()
    }

    pub fn save_program(&self, program: TimerProgram) -> Result<TimerProgram> {
        let mut g = self.lock();
        let mut p = program;
        if p.id.is_empty() {
            p.id = new_id();
        }
        match g.db.programs.iter_mut().find(|x| x.id == p.id) {
            Some(x) => *x = p.clone(),
            None => g.db.programs.push(p.clone()),
        }
        g.save()?;
        Ok(p)
    }

    pub fn delete_program(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        g.db.programs.retain(|p| p.id != id);
        g.save()
    }

    // -------------------------------------------------------- body weight

    /// Newest first.
    pub fn body_weights(&self) -> Vec<BodyWeight> {
        let g = self.lock();
        let mut v = g.db.body_weights.clone();
        v.sort_by(|a, b| b.at_ms.cmp(&a.at_ms));
        v
    }

    pub fn add_body_weight(&self, at_ms: i64, weight_kg: f64, note: String) -> Result<BodyWeight> {
        let mut g = self.lock();
        let b = BodyWeight { id: new_id(), at_ms, weight_kg, note };
        g.db.body_weights.push(b.clone());
        g.save()?;
        Ok(b)
    }

    pub fn delete_body_weight(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        g.db.body_weights.retain(|b| b.id != id);
        g.save()
    }

    // ------------------------------------------------------------ history

    /// Newest first.
    pub fn history(&self, filter: HistoryFilter) -> Vec<WorkoutSummary> {
        let g = self.lock();
        let q = filter.query.trim().to_lowercase();
        g.db
            .workouts
            .iter()
            .filter(|w| filter.kinds.is_empty() || filter.kinds.contains(&w.kind))
            .filter(|w| q.is_empty() || w.name.to_lowercase().contains(&q) || w.notes.to_lowercase().contains(&q))
            .map(|w| g.summary(w))
            .collect()
    }

    /// Workouts that started between the two times (for the calendar).
    pub fn workouts_between(&self, from_ms: i64, to_ms: i64) -> Vec<WorkoutSummary> {
        let g = self.lock();
        g.db.workouts.iter().filter(|w| w.started_at_ms >= from_ms && w.started_at_ms < to_ms).map(|w| g.summary(w)).collect()
    }

    pub fn workout(&self, id: String) -> Option<Workout> {
        self.lock().db.workouts.iter().find(|w| w.id == id).cloned()
    }

    pub fn track(&self, id: String) -> Vec<TrackPoint> {
        self.lock().load_track(&id)
    }

    pub fn update_workout(&self, id: String, name: String, notes: String) -> Result<()> {
        let mut g = self.lock();
        if let Some(w) = g.db.workouts.iter_mut().find(|w| w.id == id) {
            w.name = name;
            w.notes = notes;
        }
        g.save()
    }

    pub fn delete_workout(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        g.db.workouts.retain(|w| w.id != id);
        let _ = fs::remove_file(g.track_path(&id));
        let _ = fs::remove_file(g.heart_path(&id));
        g.save()
    }

    /// A saved track with fewer points: within `tolerance_m` metres of the
    /// way it went (0 keeps them all). Nothing is changed; see [Engine::thin_track].
    pub fn thin_preview(&self, id: String, tolerance_m: f64) -> ThinPreview {
        let track = self.lock().load_track(&id);
        let points = geo::simplify(&track, tolerance_m);
        let size = |t: &[TrackPoint]| serde_json::to_vec(t).map(|b| b.len() as u64).unwrap_or(0);
        ThinPreview { kept: points.len() as u32, total: track.len() as u32, bytes: size(&points), total_bytes: size(&track), points }
    }

    /// Thins a saved track for good (see [Engine::thin_preview]); the
    /// distance, time and climb stay as they were measured. Returns the
    /// points kept.
    pub fn thin_track(&self, id: String, tolerance_m: f64) -> Result<u32> {
        let mut g = self.lock();
        let track = g.load_track(&id);
        if track.is_empty() {
            return Ok(0);
        }
        let thin = geo::simplify(&track, tolerance_m);
        write_atomic(&g.track_path(&id), &serde_json::to_vec(&thin)?)?;
        if let Some(gps) = g.db.workouts.iter_mut().find(|w| w.id == id).and_then(|w| w.gps.as_mut()) {
            gps.point_count = thin.len() as u32;
        }
        g.save()?;
        Ok(thin.len() as u32)
    }

    /// Whether a recorded GPS activity looks like it started late (it ended
    /// some way from where the recording began), or had its start filled
    /// in: None for anything else.
    pub fn late_start(&self, id: String) -> Option<LateStart> {
        let g = self.lock();
        let w = g.db.workouts.iter().find(|w| w.id == id)?;
        let gps = w.gps.as_ref()?;
        if w.manual {
            return None;
        }
        let track = g.load_track(&id);
        let real: Vec<&TrackPoint> = track.iter().filter(|p| p.seg != FILLED_SEG).collect();
        if real.len() < 2 {
            return None;
        }
        let (first, last) = (real[0], real[real.len() - 1]);
        let gap_m = geo::haversine_m(last.lat, last.lon, first.lat, first.lon);
        if gps.filled_start.is_none() && gap_m < LATE_START_FROM_M {
            return None;
        }
        let (moved, secs) = match &gps.filled_start {
            Some(f) => (gps.distance_m - f.distance_m, gps.moving_secs - f.secs),
            None => (gps.distance_m, gps.moving_secs),
        };
        let speed = if moved > 0.0 && secs > 0.0 {
            moved / secs
        } else {
            0.0
        };
        let suggested_secs = if speed > 0.0 {
            ((gap_m / speed) / 60.0).round().max(1.0) * 60.0
        } else {
            600.0
        };
        Some(LateStart {
            gap_m,
            suggested_secs,
            filled: gps.filled_start.clone(),
        })
    }

    /// A saved track as it would be with its start filled in, taking `secs`
    /// (see [fill_start]). Nothing is changed; see [Engine::fill_late_start].
    pub fn late_start_preview(&self, id: String, secs: f64) -> Vec<TrackPoint> {
        fill_start(&self.lock().load_track(&id), secs)
    }

    /// Recording began late: the missed start is filled in, from where the
    /// trip ended to where the recording began, taking `secs`. The
    /// distance, moving time and time grow by it, and the activity starts
    /// that much earlier. A start filled in before is replaced.
    pub fn fill_late_start(&self, id: String, secs: f64) -> Result<()> {
        self.unfill_late_start(id.clone())?;
        let mut g = self.lock();
        let track = g.load_track(&id);
        let Some(first_ms) = track.first().map(|p| p.t_ms) else {
            return Ok(());
        };
        let filled = fill_start(&track, secs);
        let added: Vec<TrackPoint> = filled
            .iter()
            .filter(|p| p.seg == FILLED_SEG)
            .cloned()
            .collect();
        let distance_m = geo::track_length_m(&added);
        write_atomic(&g.track_path(&id), &serde_json::to_vec(&filled)?)?;
        if let Some(w) = g.db.workouts.iter_mut().find(|w| w.id == id) {
            let begins = first_ms - (secs.max(0.0) * 1000.0) as i64;
            let shift_ms = (w.started_at_ms - begins).max(0);
            w.started_at_ms -= shift_ms;
            w.duration_secs += shift_ms as f64 / 1000.0;
            if let Some(gps) = w.gps.as_mut() {
                gps.distance_m += distance_m;
                gps.moving_secs += secs.max(0.0);
                gps.point_count = filled.len() as u32;
                if let Some(p) = filled.first() {
                    gps.start_lat = p.lat;
                    gps.start_lon = p.lon;
                }
                gps.filled_start = Some(FilledStart {
                    distance_m,
                    secs: secs.max(0.0),
                    shift_secs: shift_ms as f64 / 1000.0,
                });
            }
        }
        g.resort(&id);
        g.save()
    }

    /// Takes a filled-in start off again: the activity is as it was recorded.
    pub fn unfill_late_start(&self, id: String) -> Result<()> {
        let mut g = self.lock();
        let Some(f) =
            g.db.workouts
                .iter()
                .find(|w| w.id == id)
                .and_then(|w| w.gps.as_ref()?.filled_start.clone())
        else {
            return Ok(());
        };
        let real: Vec<TrackPoint> = g
            .load_track(&id)
            .into_iter()
            .filter(|p| p.seg != FILLED_SEG)
            .collect();
        write_atomic(&g.track_path(&id), &serde_json::to_vec(&real)?)?;
        if let Some(w) = g.db.workouts.iter_mut().find(|w| w.id == id) {
            w.started_at_ms += (f.shift_secs * 1000.0).round() as i64;
            w.duration_secs = (w.duration_secs - f.shift_secs).max(0.0);
            if let Some(gps) = w.gps.as_mut() {
                gps.distance_m = (gps.distance_m - f.distance_m).max(0.0);
                gps.moving_secs = (gps.moving_secs - f.secs).max(0.0);
                gps.point_count = real.len() as u32;
                if let Some(p) = real.first() {
                    gps.start_lat = p.lat;
                    gps.start_lon = p.lon;
                }
                gps.filled_start = None;
            }
        }
        g.resort(&id);
        g.save()
    }

    /// A trip entered after the fact on a map (a drive or a safari that
    /// wasn't recorded): its way, as stops in order or a road route's
    /// points, becomes the track, with the distance measured along it.
    pub fn log_route(
        &self,
        kind: WorkoutKind,
        name: String,
        started_at_ms: i64,
        duration_secs: f64,
        points: Vec<LatLon>,
        notes: String,
    ) -> Result<String> {
        if points.len() < 2 {
            return Err(EvolveError::BadData { msg: "A route needs at least two places".into() });
        }
        let track = route_track(&points, started_at_ms, duration_secs);
        let mut g = self.lock();
        let id = new_id();
        let name = if name.trim().is_empty() { kind.label().to_string() } else { name.trim().to_string() };
        write_atomic(&g.track_path(&id), &serde_json::to_vec(&track)?)?;
        g.insert_workout(Workout {
            id: id.clone(),
            kind,
            name,
            started_at_ms,
            duration_secs,
            notes,
            manual: true,
            distance_m: None,
            lifting: None,
            gps: Some(GpsLog {
                distance_m: geo::track_length_m(&track),
                elevation_gain_m: 0.0,
                moving_secs: duration_secs,
                start_lat: points[0].lat,
                start_lon: points[0].lon,
                point_count: track.len() as u32,
                steps: None,
                filled_start: None,
            }),
            timer: None,
            breath: None,
            nerve: None,
            ended_at_ms: None,
            heart: None,
            effort: None,
        });
        g.save()?;
        Ok(id)
    }

    /// A workout entered after the fact (a meditation timed elsewhere, say).
    pub fn log_manual(
        &self,
        kind: WorkoutKind,
        name: String,
        started_at_ms: i64,
        duration_secs: f64,
        distance_m: Option<f64>,
        notes: String,
    ) -> Result<String> {
        let mut g = self.lock();
        let id = new_id();
        let name = if name.trim().is_empty() { kind.label().to_string() } else { name };
        g.insert_workout(Workout {
            id: id.clone(),
            kind,
            name,
            started_at_ms,
            duration_secs,
            notes,
            manual: true,
            distance_m,
            lifting: None,
            gps: None,
            timer: None,
            breath: None,
            nerve: None,
            ended_at_ms: None,
            heart: None,
            effort: None,
        });
        g.save()?;
        Ok(id)
    }

    pub fn graph(&self, query: GraphQuery) -> GraphSeries {
        let g = self.lock();
        // Today isn't over: beside whole days its steps would look like a drop.
        let over = now_ms() - 86_400_000;
        let days = &g.steps[..g.steps.partition_point(|d| d.start_ms <= over)];
        stats::graph(&g.db, &g.sleep, days, &query)
    }

    /// The Graphs tab's cards for the last `days` (None: all time).
    pub fn graph_cards(&self, days: Option<u32>, now_ms: i64) -> Vec<GraphCard> {
        let g = self.lock();
        overview::cards(&g.db, &g.sleep, &g.steps, days, now_ms)
    }

    // -------------------------------------------------- heart rate, steps

    /// The time of each activity (not car, plane or boat rides) that started
    /// in `[since_ms, before_ms)`, newest first and at most `limit`, to look
    /// up its heart rate.
    pub fn heart_spans(&self, since_ms: i64, before_ms: i64, limit: u32) -> Vec<HeartSpan> {
        let g = self.lock();
        g.db.workouts
            .iter()
            .filter(|w| w.kind.is_fitness() && w.started_at_ms >= since_ms && w.started_at_ms < before_ms)
            .map(|w| HeartSpan { workout_id: w.id.clone(), from_ms: w.started_at_ms, to_ms: g.ended_at(w) })
            .filter(|s| s.to_ms > s.from_ms)
            // Last, so ones with no time don't make a full page look like the end.
            .take(limit as usize)
            .collect()
    }

    /// Keeps an activity's heart rate; true if it says more than what was
    /// here (the watch may pass on the rest later, but never takes any back).
    pub fn put_heart(&self, id: String, samples: Vec<HeartSample>) -> Result<bool> {
        let mut g = self.lock();
        let Some(i) = g.db.workouts.iter().position(|w| w.id == id) else { return Ok(false) };
        let w = &g.db.workouts[i];
        let mut samples = heart::tidy(samples, w.started_at_ms, g.ended_at(w));
        if w.heart.is_some() {
            samples = heart::join(g.load_heart(&id), samples);
        }
        if samples.len() as u32 <= w.heart.as_ref().map_or(0, |h| h.readings) {
            return Ok(false);
        }
        write_atomic(&g.heart_path(&id), &serde_json::to_vec(&samples)?)?;
        g.db.workouts[i].heart = heart::log(&samples);
        g.save()?;
        Ok(true)
    }

    /// Readings for the activity under way, from Evolve's app on the watch;
    /// they're saved with it. Nothing happens without one.
    pub fn add_heart(&self, samples: Vec<HeartSample>) -> Result<()> {
        let mut g = self.lock();
        let Some(s) = &g.session else { return Ok(()) };
        let samples = heart::tidy(samples, s.started_at_ms, i64::MAX);
        if samples.is_empty() {
            return Ok(());
        }
        // The line ends come first, so one cut short by the app ending never joins onto the next.
        let mut text = String::new();
        for s in &samples {
            text += "\n";
            text += &serde_json::to_string(s)?;
        }
        fs::OpenOptions::new().create(true).append(true).open(g.session_heart_path())?.write_all(text.as_bytes())?;
        g.heart.extend(samples);
        Ok(())
    }

    /// An activity's heart rate, if there is any.
    pub fn heart_detail(&self, id: String) -> Option<HeartDetail> {
        let g = self.lock();
        let w = g.db.workouts.iter().find(|w| w.id == id)?;
        w.heart.as_ref()?;
        heart::detail(w, g.load_heart(&id), &g.db.settings, &g.db.programs)
    }

    // ----------------------------------------------------- stationary bike

    /// About what a stationary bike ride burned and how far it would have gone; None for anything else.
    pub fn ride_estimate(&self, id: String) -> Option<RideEstimate> {
        let g = self.lock();
        let w = g.db.workouts.iter().find(|w| w.id == id && w.kind == WorkoutKind::StationaryBike)?;
        let weight = ride::weight_at(&g.db.body_weights, w.started_at_ms);
        Some(ride::estimate(ride::parts(w, &g.db.programs), w.duration_secs, w.effort.unwrap_or(Intensity::Easy), weight))
    }

    /// The same for an interval program ridden to its end.
    pub fn program_estimate(&self, program: TimerProgram, now_ms: i64) -> RideEstimate {
        let parts = flatten(&program).iter().map(|s| (s.intensity, s.secs as f64)).collect();
        let g = self.lock();
        ride::estimate(Some(parts), 0.0, Intensity::Easy, ride::weight_at(&g.db.body_weights, now_ms))
    }

    /// And for the ride under way, so far.
    pub fn session_estimate(&self, now_ms: i64) -> Option<RideEstimate> {
        let g = self.lock();
        let s = g.session.as_ref().filter(|s| s.kind == WorkoutKind::StationaryBike)?;
        let t = s.timer.as_ref()?;
        let mut elapsed = s.elapsed_ms(now_ms);
        if t.mode == TimerMode::Countdown {
            elapsed = elapsed.min(t.countdown_secs as i64 * 1000);
        }
        let parts = t.program.as_ref().filter(|_| t.mode == TimerMode::Program);
        let parts = parts.map(|p| session::played(p, elapsed, |at| at).iter().map(|s| (s.intensity, s.secs)).collect());
        Some(ride::estimate(parts, elapsed as f64 / 1000.0, Intensity::Easy, ride::weight_at(&g.db.body_weights, now_ms)))
    }

    /// How hard a ride without intervals was.
    pub fn set_ride_effort(&self, id: String, effort: Intensity) -> Result<()> {
        let mut g = self.lock();
        if let Some(w) = g.db.workouts.iter_mut().find(|w| w.id == id) {
            w.effort = Some(effort);
        }
        g.save()
    }

    /// Every day's steps, oldest first.
    pub fn daily_steps(&self) -> Vec<DaySteps> {
        self.lock().steps.clone()
    }

    /// Takes in days as Health Connect has them now; how many were new or changed.
    pub fn put_steps(&self, days: Vec<DaySteps>) -> Result<u32> {
        let mut g = self.lock();
        let changed = g.merge_steps(days);
        if changed > 0 {
            g.save_steps()?;
        }
        Ok(changed)
    }

    // -------------------------------------------------------------- sleep

    /// Every night and nap, newest first.
    pub fn sleep_nights(&self) -> Vec<SleepNight> {
        let g = self.lock();
        let mut v = sleep::nights(&g.sleep, g.db.settings.sleep_goal_min);
        v.reverse();
        v
    }

    /// The last night (not nap) recorded.
    pub fn latest_night(&self) -> Option<SleepNight> {
        let g = self.lock();
        sleep::nights(&g.sleep, g.db.settings.sleep_goal_min).into_iter().rev().find(|n| !n.nap)
    }

    /// The averages of this week (from Sunday), this month and this year.
    pub fn sleep_averages(&self, now_ms: i64, utc_offset_min: i32) -> SleepAverages {
        let g = self.lock();
        sleep::averages(&sleep::nights(&g.sleep, g.db.settings.sleep_goal_min), now_ms, utc_offset_min)
    }

    /// Every week, month or year with nights in it, averaged, oldest first.
    pub fn sleep_periods(&self, span: SleepSpan) -> Vec<SleepPeriod> {
        let g = self.lock();
        sleep::periods(&sleep::nights(&g.sleep, g.db.settings.sleep_goal_min), span)
    }

    /// Takes in sleep as Health Connect has it now (see [sleep::merge]);
    /// how many sessions were new or changed.
    pub fn put_sleep(&self, sessions: Vec<SleepSession>) -> Result<u32> {
        let mut g = self.lock();
        let changed = sleep::merge(&mut g.sleep, sessions);
        if changed > 0 {
            g.save_sleep()?;
        }
        Ok(changed)
    }

    /// The calendar's numbers for the workouts that started between the two
    /// times: a month, a year, or every year.
    pub fn period_summary(&self, from_ms: i64, to_ms: i64, clock: Vec<ClockChange>) -> PeriodSummary {
        stats::period_summary(&self.lock().db, from_ms, to_ms, &clock)
    }

    // ------------------------------------------------------------ session

    pub fn session(&self) -> Option<Session> {
        self.lock().session.clone()
    }

    /// The workout under way's trail so far.
    pub fn session_track(&self) -> Vec<TrackPoint> {
        self.lock().track.clone()
    }

    pub fn start_lifting(&self, routine_id: Option<String>, now_ms: i64) -> Result<Session> {
        let mut g = self.lock();
        let routine = routine_id.and_then(|id| g.db.routines.iter().find(|r| r.id == id).cloned());
        let s = Session::lifting(routine.as_ref(), &g.db.exercises, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    pub fn start_gps(&self, kind: WorkoutKind, now_ms: i64) -> Result<Session> {
        let mut g = self.lock();
        let s = Session::gps(kind, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    pub fn start_timer(
        &self,
        kind: WorkoutKind,
        mode: TimerMode,
        program_id: Option<String>,
        countdown_secs: u32,
        now_ms: i64,
    ) -> Result<Session> {
        let mut g = self.lock();
        let program = program_id.and_then(|id| g.db.programs.iter().find(|p| p.id == id).cloned());
        let mode = if mode == TimerMode::Program && program.is_none() { TimerMode::Stopwatch } else { mode };
        let s = Session::timer(kind, mode, program, countdown_secs, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    pub fn start_meditation(&self, target_secs: u32, now_ms: i64) -> Result<Session> {
        let mut g = self.lock();
        g.db.settings.meditation_minutes = (target_secs / 60).max(1);
        g.save()?;
        let s = Session::meditation(target_secs, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    pub fn start_breathing(&self, mode: BreathMode, now_ms: i64) -> Result<Session> {
        let mut g = self.lock();
        let s = Session::breathing(&g.db.settings, mode, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    pub fn start_nerve_glide(&self, now_ms: i64) -> Result<Session> {
        let mut g = self.lock();
        let s = Session::nerve_glide(&g.db.settings, now_ms, g.db.settings.keep_screen_on);
        g.start(s)
    }

    /// How many sets of glide `glide` are done on the left (or right) side.
    pub fn set_glide_sets(&self, glide: u32, left: bool, sets: u32, now_ms: i64) -> Result<Session> {
        self.change(|s| s.set_glide_sets(glide as usize, left, sets, now_ms))
    }

    pub fn pause(&self, now_ms: i64) -> Result<Session> {
        self.change(|s| s.pause(now_ms))
    }

    pub fn resume(&self, now_ms: i64) -> Result<Session> {
        self.change(|s| s.resume(now_ms))
    }

    pub fn set_session_screen_on(&self, on: bool) -> Result<Session> {
        self.change(|s| s.keep_screen_on = on)
    }

    pub fn complete_set(&self, exercise: u32, set: u32, reps: u32, now_ms: i64) -> Result<Session> {
        self.change(|s| s.complete_set(exercise as usize, set as usize, reps, now_ms))
    }

    pub fn undo_set(&self, exercise: u32, set: u32) -> Result<Session> {
        self.change(|s| s.undo_set(exercise as usize, set as usize))
    }

    /// One set's weight, or with `set` None every set of the exercise not yet done.
    pub fn set_weight(&self, exercise: u32, set: Option<u32>, weight_kg: f64) -> Result<Session> {
        self.change(|s| s.set_weight(exercise as usize, set.map(|v| v as usize), weight_kg))
    }

    pub fn set_target_reps(&self, exercise: u32, set: u32, reps: u32) -> Result<Session> {
        self.change(|s| s.set_target_reps(exercise as usize, set as usize, reps))
    }

    pub fn add_set(&self, exercise: u32) -> Result<Session> {
        self.change(|s| s.add_set(exercise as usize))
    }

    pub fn remove_set(&self, exercise: u32, set: u32) -> Result<Session> {
        self.change(|s| s.remove_set(exercise as usize, set as usize))
    }

    pub fn select_exercise(&self, exercise: u32) -> Result<Session> {
        self.change(|s| {
            if let Some(l) = s.lifting.as_mut() {
                l.current = exercise.min(l.exercises.len().saturating_sub(1) as u32);
            }
        })
    }

    pub fn add_session_exercise(&self, exercise_id: String) -> Result<Session> {
        let (ex, rest) = {
            let g = self.lock();
            (g.db.exercises.iter().find(|e| e.id == exercise_id).cloned(), g.db.settings.default_rest_secs)
        };
        let ex = ex.ok_or(EvolveError::BadData { msg: "No such exercise".into() })?;
        self.change(|s| s.add_exercise(&ex, rest))
    }

    pub fn remove_session_exercise(&self, exercise: u32) -> Result<Session> {
        self.change(|s| s.remove_exercise(exercise as usize))
    }

    /// Ends the rest early (`add_secs` 0) or makes it longer.
    pub fn adjust_rest(&self, add_secs: i32, now_ms: i64) -> Result<Session> {
        self.change(|s| {
            if let Some(l) = s.lifting.as_mut() {
                if add_secs == 0 {
                    l.rest_until_ms = None;
                } else if let Some(u) = l.rest_until_ms {
                    let nu = u.max(now_ms) + add_secs as i64 * 1000;
                    l.rest_until_ms = if nu <= now_ms { None } else { Some(nu) };
                    l.rest_total_secs = (l.rest_total_secs as i32 + add_secs).max(1) as u32;
                }
            }
        })
    }

    pub fn add_point(&self, point: TrackPoint) -> Result<GpsUpdate> {
        self.add_fix(point, None)
    }

    /// [Self::add_point], with the speed the GPS gave with the fix (m/s), if
    /// any: the speed shown is then the GPS's own, which keeps up at once.
    pub fn add_fix(&self, point: TrackPoint, speed_mps: Option<f64>) -> Result<GpsUpdate> {
        let mut g = self.lock();
        let last = g.track.last().cloned();
        let s = g.session_mut()?;
        let was_paused = s.paused_at_ms.is_some();
        let kept = s.add_fix(point, last.as_ref(), speed_mps);
        let paused = !was_paused && s.paused_at_ms.is_some();
        let live = s.gps.clone().unwrap_or_default();
        if paused {
            g.paused_back()?;
        }
        if let Some(p) = &kept {
            g.track.push(p.clone());
            let line = serde_json::to_string(p)? + "\n";
            let mut f = fs::OpenOptions::new().create(true).append(true).open(g.session_track_path())?;
            f.write_all(line.as_bytes())?;
            // The stats, now and then (the trail file has every point anyway).
            if live.points % 10 == 1 {
                g.save_session()?;
            }
        }
        let live = if paused { g.session.as_ref().and_then(|s| s.gps.clone()).unwrap_or(live) } else { live };
        Ok(GpsUpdate { kept, live, paused })
    }

    /// Checks, without a new fix, whether the activity is back where it
    /// started and has stood still there a few minutes (indoors the GPS may
    /// give no fixes at all); if so it pauses itself. True if it paused.
    pub fn check_back_at_start(&self, now_ms: i64) -> Result<bool> {
        let mut g = self.lock();
        let Some(s) = g.session.as_mut() else { return Ok(false) };
        if !s.check_back_at_start(now_ms) {
            return Ok(false);
        }
        g.paused_back()?;
        Ok(true)
    }

    /// Steps the pedometer counted since its last report; ignored while paused.
    pub fn add_steps(&self, steps: u32) -> Result<Session> {
        self.change(|s| {
            if s.paused_at_ms.is_none() && s.kind.counts_steps() {
                if let Some(g) = s.gps.as_mut() {
                    g.steps = g.steps.saturating_add(steps);
                }
            }
        })
    }

    /// The activities to start, in the order asked for (the settings'
    /// `activity_sort` and `activity_order`, passed in so a change shows at once).
    pub fn home_kinds(&self, sort: ActivitySort, order: Vec<WorkoutKind>) -> Vec<WorkoutKind> {
        let g = self.lock();
        stats::order_kinds(&g.db.workouts, sort, &order)
    }

    /// The same, gathered in their groups (car, plane and boat under
    /// Vehicles, and so on), the groups in the order of their first activity.
    pub fn home_groups(&self, sort: ActivitySort, order: Vec<WorkoutKind>) -> Vec<KindGroup> {
        let g = self.lock();
        stats::group_kinds(&stats::order_kinds(&g.db.workouts, sort, &order))
    }

    pub fn set_place_name(&self, name: String) -> Result<Session> {
        self.change(|s| {
            if let Some(g) = s.gps.as_mut() {
                g.place_name = name;
            }
        })
    }

    pub fn timer_status(&self, now_ms: i64) -> Option<TimerStatus> {
        let g = self.lock();
        let s = g.session.as_ref()?;
        s.timer.as_ref().map(|t| session::timer_status(t, s.elapsed_ms(now_ms)))
    }

    pub fn breath_advance(&self, now_ms: i64) -> Result<Session> {
        self.change(|s| s.breath_advance(now_ms))
    }

    /// Guides breath holds this much faster (or slower) from here on.
    pub fn set_breath_speed(&self, percent: i32, now_ms: i64) -> Result<Session> {
        self.change(|s| s.set_breath_speed(percent, now_ms))
    }

    pub fn breath_status(&self, now_ms: i64) -> Option<BreathStatus> {
        let g = self.lock();
        g.session.as_ref()?.breath.as_ref().map(|b| session::breath_status(b, now_ms))
    }

    /// Where equal, box or 4-7-8 breathing is; None for breath holds.
    pub fn paced_breath_status(&self, now_ms: i64) -> Option<PacedBreathStatus> {
        let g = self.lock();
        let s = g.session.as_ref()?;
        session::paced_breath_status(s.breath.as_ref()?, s.elapsed_ms(now_ms))
    }

    /// What the workout under way would be saved as.
    pub fn default_session_name(&self) -> String {
        let g = self.lock();
        let Some(s) = &g.session else { return String::new() };
        if let Some(l) = &s.lifting {
            return l.routine_name.clone();
        }
        if let Some(gps) = &s.gps {
            if !gps.place_name.is_empty() {
                return gps.place_name.clone();
            }
        }
        if let Some(t) = &s.timer {
            if let (TimerMode::Program, Some(p)) = (t.mode, &t.program) {
                return format!("{}: {}", s.kind.label(), p.name);
            }
        }
        if let Some(b) = s.breath.as_ref().filter(|b| b.mode != BreathMode::Holds) {
            return b.mode.label().to_string();
        }
        s.kind.label().to_string()
    }

    /// Saves the workout under way to the history; returns its id.
    pub fn finish_session(
        &self,
        now_ms: i64,
        name: String,
        notes: String,
        distance_m: Option<f64>,
        update_routine: bool,
    ) -> Result<String> {
        let default_name = self.default_session_name();
        let mut g = self.lock();
        let mut s = g.session.clone().ok_or(EvolveError::NoSession { msg: "No activity is under way".into() })?;
        // Paused and then finished, it ended at the pause.
        let stopped_ms = s.paused_at_ms.unwrap_or(now_ms).min(now_ms);
        s.resume(now_ms);
        let elapsed = s.elapsed_ms(now_ms) as f64 / 1000.0;
        let id = new_id();
        let mut duration = elapsed;
        let lifting = s.lifting.as_ref().map(|l| LiftingLog {
            routine_id: l.routine_id.clone(),
            routine_name: l.routine_name.clone(),
            exercises: l.exercises.clone(),
        });
        let gps = s.gps.as_ref().map(|gl| GpsLog {
            distance_m: gl.distance_m,
            elevation_gain_m: gl.elevation_gain_m,
            moving_secs: gl.moving_secs,
            start_lat: gl.start_lat.unwrap_or(0.0),
            start_lon: gl.start_lon.unwrap_or(0.0),
            point_count: gl.points,
            steps: (gl.steps > 0).then_some(gl.steps),
            filled_start: None,
        });
        let timer = s.timer.as_ref().map(|t| {
            let st = session::timer_status(t, s.elapsed_ms(now_ms));
            if st.finished && t.mode != TimerMode::Stopwatch && st.total_ms > 0 {
                duration = st.total_ms as f64 / 1000.0;
            }
            TimerLog {
                mode: t.mode,
                program_name: t.program.as_ref().map(|p| p.name.clone()).unwrap_or_default(),
                intervals_done: st.index.min(st.count),
                intervals_total: st.count,
                intervals: t.program.as_ref().map(|p| session::played(p, s.elapsed_ms(now_ms), |at| s.clock_at(at))).unwrap_or_default(),
            }
        });
        let breath = s.breath.as_ref().map(|b| {
            let st = session::paced_breath_status(b, s.elapsed_ms(now_ms));
            if let Some(st) = st.as_ref().filter(|st| st.finished) {
                duration = st.total_ms as f64 / 1000.0;
            }
            BreathLog {
                rounds: b.rounds.clone(),
                mode: b.mode,
                cycles: st.map(|st| st.cycles_done).unwrap_or(0),
                cycles_total: b.cycles,
                steps: b.steps.clone(),
            }
        });
        let nerve = s.nerve.clone();
        // Left on after its timer ran out, it ended with the timer.
        let ended_at_ms = stopped_ms - ((elapsed - duration).max(0.0) * 1000.0) as i64;
        let w = Workout {
            id: id.clone(),
            kind: s.kind,
            name: if name.trim().is_empty() { default_name } else { name.trim().to_string() },
            started_at_ms: s.started_at_ms,
            duration_secs: duration,
            notes,
            manual: false,
            distance_m: distance_m.filter(|d| *d > 0.0),
            lifting,
            gps,
            timer,
            breath,
            nerve,
            ended_at_ms: Some(ended_at_ms),
            heart: None,
            effort: None,
        };
        let routines_before = g.db.routines.clone();
        if update_routine {
            if let Some(l) = &w.lifting {
                if let Some(r) = l.routine_id.as_ref().and_then(|rid| g.db.routines.iter_mut().find(|r| &r.id == rid)) {
                    // The same exercise twice (heavy, then light): the first goes with the first.
                    let mut seen: HashMap<String, usize> = HashMap::new();
                    for re in &mut r.exercises {
                        let nth = seen.entry(re.exercise_id.clone()).or_default();
                        let done = l.exercises.iter().filter(|e| e.exercise_id == re.exercise_id).nth(*nth);
                        *nth += 1;
                        if let Some(done) = done {
                            for (i, plan) in re.sets.iter_mut().enumerate() {
                                if let Some(s) = done.sets.get(i) {
                                    plan.weight_kg = s.weight_kg;
                                    plan.reps = s.target_reps;
                                }
                            }
                        }
                    }
                }
            }
        }
        if w.gps.is_some() && !g.track.is_empty() {
            let path = g.track_path(&id);
            // A long drive or a flight is mostly straight lines: no need for a point a second.
            let track = if w.kind.is_vehicle() { geo::simplify(&g.track, VEHICLE_THIN_M) } else { g.track.clone() };
            write_atomic(&path, &serde_json::to_vec(&track)?)?;
        }
        let mut w = w;
        let beats = heart::tidy(g.heart.clone(), w.started_at_ms, ended_at_ms);
        if !beats.is_empty() {
            write_atomic(&g.heart_path(&id), &serde_json::to_vec(&beats)?)?;
            w.heart = heart::log(&beats);
        }
        g.insert_workout(w);
        if let Err(e) = g.save() {
            // Still under way, to finish again: it mustn't be in the history too.
            g.db.workouts.retain(|w| w.id != id);
            g.db.routines = routines_before;
            let _ = fs::remove_file(g.track_path(&id));
            let _ = fs::remove_file(g.heart_path(&id));
            return Err(e);
        }
        g.session = None;
        g.track.clear();
        g.heart.clear();
        g.save_session()?;
        Ok(id)
    }

    pub fn discard_session(&self) -> Result<()> {
        let mut g = self.lock();
        g.session = None;
        g.track.clear();
        g.heart.clear();
        g.save_session()
    }

    // ----------------------------------------------------- import/export

    /// Everything, GPS tracks included, as one JSON document.
    pub fn export_json(&self, now_ms: i64) -> Result<String> {
        // Reading every track and writing it all out takes a while: only the copy is made with
        // the engine held, so the app goes on meanwhile.
        let (dir, mut db, sleep, daily_steps) = {
            let g = self.lock();
            (g.dir.clone(), g.db.clone(), g.sleep.clone(), g.steps.clone())
        };
        let tracks = db
            .workouts
            .iter()
            .filter(|w| w.gps.is_some())
            .map(|w| (w.id.clone(), read_track(&dir, &w.id)))
            .filter(|(_, t)| !t.is_empty())
            .collect();
        let heart = db.workouts.iter().filter(|w| w.heart.is_some()).map(|w| (w.id.clone(), read_heart(&dir, &w.id))).collect();
        db.version = DB_VERSION;
        let file = ExportFile { app: "evolve".into(), exported_at_ms: now_ms, db, tracks, sleep, heart, daily_steps };
        Ok(serde_json::to_string_pretty(&file)?)
    }

    /// Reads an export. `replace` wipes what's here first; otherwise what
    /// isn't here yet (by id) is added and nothing is overwritten.
    pub fn import_json(&self, json: String, replace: bool) -> Result<ImportResult> {
        let mut file: ExportFile = serde_json::from_str(&json)?;
        if file.app != "evolve" {
            return Err(EvolveError::BadData { msg: "This isn't an Evolve export".into() });
        }
        // An id twice in the file (one put together by hand, say) is one thing: the lists go by ids.
        macro_rules! once {
            ($($field:ident),*) => {$({
                let mut seen = HashSet::new();
                file.db.$field.retain(|x| seen.insert(x.id.clone()));
            })*};
        }
        once!(exercises, routines, programs, body_weights, workouts);
        let mut g = self.lock();
        let mut result = ImportResult { workouts: 0, body_weights: 0, exercises: 0, routines: 0, programs: 0, sleep: 0 };
        if replace {
            let export_uri = g.db.settings.export_uri.clone();
            let mut db = file.db;
            db.settings.export_uri = export_uri;
            result.workouts = db.workouts.len() as u32;
            result.body_weights = db.body_weights.len() as u32;
            result.exercises = db.exercises.len() as u32;
            result.routines = db.routines.len() as u32;
            result.programs = db.programs.len() as u32;
            for (id, t) in &file.tracks {
                write_atomic(&g.track_path(id), &serde_json::to_vec(t)?)?;
            }
            for (id, h) in &file.heart {
                write_atomic(&g.heart_path(id), &serde_json::to_vec(h)?)?;
            }
            // What was here goes once the new is safely written.
            for w in &g.db.workouts {
                if !file.tracks.contains_key(&w.id) {
                    let _ = fs::remove_file(g.track_path(&w.id));
                }
                if !file.heart.contains_key(&w.id) {
                    let _ = fs::remove_file(g.heart_path(&w.id));
                }
            }
            db.workouts.sort_by(|a, b| b.started_at_ms.cmp(&a.started_at_ms));
            db.upgrade();
            g.db = db;
            g.steps.clear();
            g.merge_steps(file.daily_steps);
            g.sleep.clear();
            result.sleep = sleep::merge(&mut g.sleep, file.sleep);
        } else {
            macro_rules! merge {
                ($field:ident, $count:ident) => {{
                    let have: HashSet<String> = g.db.$field.iter().map(|x| x.id.clone()).collect();
                    for x in file.db.$field {
                        if !have.contains(&x.id) {
                            result.$count += 1;
                            g.db.$field.push(x);
                        }
                    }
                }};
            }
            merge!(exercises, exercises);
            g.db.exercises.sort_by_key(|x| x.name.to_lowercase());
            merge!(routines, routines);
            merge!(programs, programs);
            merge!(body_weights, body_weights);
            let have: HashSet<String> = g.db.workouts.iter().map(|x| x.id.clone()).collect();
            for w in file.db.workouts {
                if have.contains(&w.id) {
                    continue;
                }
                if let Some(t) = file.tracks.get(&w.id) {
                    write_atomic(&g.track_path(&w.id), &serde_json::to_vec(t)?)?;
                }
                if let Some(h) = file.heart.get(&w.id) {
                    write_atomic(&g.heart_path(&w.id), &serde_json::to_vec(h)?)?;
                }
                result.workouts += 1;
                g.insert_workout(w);
            }
            let new: Vec<DaySteps> = file.daily_steps.into_iter().filter(|d| !g.steps.iter().any(|h| h.day == d.day)).collect();
            g.merge_steps(new);
            // Only sleep that isn't here in any form.
            let new: Vec<SleepSession> = file.sleep.into_iter().filter(|s| !g.sleep.iter().any(|h| h.same_sleep(s))).collect();
            result.sleep = sleep::merge(&mut g.sleep, new);
        }
        g.save()?;
        g.save_sleep()?;
        g.save_steps()?;
        Ok(result)
    }

    /// A GPS workout's trail as GPX, for other apps.
    pub fn gpx(&self, id: String) -> Option<String> {
        let g = self.lock();
        let w = g.db.workouts.iter().find(|w| w.id == id)?;
        let t = g.load_track(&id);
        (!t.is_empty()).then(|| geo::gpx(&w.name, &t))
    }
}

impl Engine {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|p| p.into_inner())
    }

    fn change(&self, f: impl FnOnce(&mut Session)) -> Result<Session> {
        let mut g = self.lock();
        let s = g.session_mut()?;
        f(s);
        let s = s.clone();
        g.save_session()?;
        Ok(s)
    }
}

// ------------------------------------------------------------- formatting
// The same words and numbers everywhere: Kotlin calls these too.

#[uniffi::export]
pub fn breath_mode_label(mode: BreathMode) -> String {
    mode.label().to_string()
}

/// One cycle of a paced kind of breathing, as the settings have it.
#[uniffi::export]
pub fn breath_mode_steps(mode: BreathMode, settings: Settings) -> Vec<BreathStep> {
    mode.steps(&settings)
}

#[uniffi::export]
pub fn breath_mode_cycles(mode: BreathMode, settings: Settings) -> u32 {
    mode.cycles(&settings)
}

#[uniffi::export]
pub fn format_duration(secs: f64) -> String {
    format::duration(secs)
}

/// "7h 32m".
#[uniffi::export]
pub fn format_hours_minutes(secs: f64) -> String {
    format::hours_minutes(secs)
}

#[uniffi::export]
pub fn format_weight(kg: f64, unit: WeightUnit) -> String {
    format::weight(kg, unit)
}

/// A weight in kg, in the unit given.
#[uniffi::export]
pub fn weight_in(kg: f64, unit: WeightUnit) -> f64 {
    format::weight_value(kg, unit)
}

/// A weight in the unit given, in kg.
#[uniffi::export]
pub fn weight_to_kg(value: f64, unit: WeightUnit) -> f64 {
    format::weight_from(value, unit)
}

#[uniffi::export]
pub fn format_number(value: f64, decimals: u32) -> String {
    format::number(value, decimals as usize)
}

#[uniffi::export]
pub fn format_distance(m: f64, unit: DistanceUnit) -> String {
    format::distance(m, unit)
}

#[uniffi::export]
pub fn distance_in(m: f64, unit: DistanceUnit) -> f64 {
    format::distance_value(m, unit)
}

#[uniffi::export]
pub fn distance_to_m(value: f64, unit: DistanceUnit) -> f64 {
    match unit {
        DistanceUnit::Km => value * 1000.0,
        DistanceUnit::Mi => value * M_PER_MI,
    }
}

#[uniffi::export]
pub fn format_pace(m: f64, secs: f64, unit: DistanceUnit) -> String {
    format::pace(m, secs, unit)
}

#[uniffi::export]
pub fn format_speed(m: f64, secs: f64, unit: DistanceUnit) -> String {
    format::speed(m, secs, unit)
}

/// A reminder's days ("Weekdays", "Mon, Wed, Fri"); 0 is Sunday.
#[uniffi::export]
pub fn format_reminder_days(days: Vec<u32>) -> String {
    format::reminder_days(&days)
}

/// How fast it's going now ("471 mph"), from metres a second.
#[uniffi::export]
pub fn format_speed_now(mps: f64, unit: DistanceUnit) -> String {
    format::speed_now(mps, unit)
}

/// The pace it's going at now ("8:45 /mi"; none while standing about).
#[uniffi::export]
pub fn format_pace_now(mps: f64, unit: DistanceUnit) -> String {
    format::pace_now(mps, unit)
}

/// How long a speed reading holds: older, it's no longer known.
#[uniffi::export]
pub fn speed_stale_ms() -> i64 {
    session::SPEED_STALE_MS
}

#[uniffi::export]
pub fn format_elevation(m: f64, unit: DistanceUnit) -> String {
    format::elevation(m, unit)
}

#[uniffi::export]
pub fn kind_label(kind: WorkoutKind) -> String {
    kind.label().to_string()
}

#[uniffi::export]
pub fn kind_uses_gps(kind: WorkoutKind) -> bool {
    kind.uses_gps()
}

/// Counts towards the trends: not a car, plane or boat ride.
#[uniffi::export]
pub fn kind_is_fitness(kind: WorkoutKind) -> bool {
    kind.is_fitness()
}

/// A car, plane or boat ride.
#[uniffi::export]
pub fn kind_is_vehicle(kind: WorkoutKind) -> bool {
    kind.is_vehicle()
}

/// The group it's in on Home.
#[uniffi::export]
pub fn kind_group(kind: WorkoutKind) -> ActivityGroup {
    kind.group()
}

/// The way a route drawn through these points is saved: its long legs
/// (a flight's) along great circles. For showing it as it will be.
#[uniffi::export]
pub fn route_way(points: Vec<LatLon>) -> Vec<LatLon> {
    route_track(&points, 0, 0.0).into_iter().map(|p| LatLon { lat: p.lat, lon: p.lon }).collect()
}

/// How far a route goes through its points, in metres.
#[uniffi::export]
pub fn route_length_m(points: Vec<LatLon>) -> f64 {
    points.windows(2).map(|w| geo::haversine_m(w[0].lat, w[0].lon, w[1].lat, w[1].lon)).sum()
}

/// The pedometer runs for it: a walk, run or hike.
#[uniffi::export]
pub fn kind_counts_steps(kind: WorkoutKind) -> bool {
    kind.counts_steps()
}

/// Shown as a speed rather than a pace: rides, and car, plane and boat rides.
#[uniffi::export]
pub fn kind_uses_speed(kind: WorkoutKind) -> bool {
    kind.uses_speed()
}

/// The nerve glides Evolve knows, with their instructions.
#[uniffi::export]
pub fn glide_catalogue() -> Vec<GlideInfo> {
    glides::catalogue()
}

/// How gently to glide, said with every glide.
#[uniffi::export]
pub fn glide_caution() -> String {
    glides::GLIDE_CAUTION.to_string()
}

#[uniffi::export]
pub fn flatten_program(program: TimerProgram) -> Vec<FlatStep> {
    session::flatten(&program)
}

#[uniffi::export]
pub fn program_total_secs(program: TimerProgram) -> u64 {
    session::program_secs(&program)
}

/// The stops along a track (see [track_stops]).
#[uniffi::export]
pub fn find_stops(track: Vec<TrackPoint>) -> Vec<TrackStop> {
    track_stops(&track)
}

/// The stops of an activity under way (see [track_stops_so_far]).
#[uniffi::export]
pub fn find_stops_so_far(track: Vec<TrackPoint>) -> Vec<TrackStop> {
    track_stops_so_far(&track)
}

/// The segment a filled-in start's points have ([FILLED_SEG]).
#[uniffi::export]
pub fn filled_seg() -> u32 {
    FILLED_SEG
}

#[uniffi::export]
pub fn haversine_meters(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    geo::haversine_m(lat1, lon1, lat2, lon2)
}

/// A file name for an export made at this time (local time given as an
/// offset east of UTC): evolve-<prefix>-2026-11-25_183012.json.
#[uniffi::export]
pub fn export_file_name(prefix: String, now_ms: i64, utc_offset_min: i32) -> String {
    let local = now_ms + utc_offset_min as i64 * 60_000;
    let iso = geo::iso8601(local); // 2026-11-25T18:30:12Z
    let stamp = iso.trim_end_matches('Z').replace('T', "_").replace(':', "");
    format!("evolve-{prefix}-{stamp}.json")
}
