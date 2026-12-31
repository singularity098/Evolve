//! Everything Evolve keeps: settings, the exercise library, routines, timer
//! programs, finished workouts and body weights. Serialized as JSON (the
//! database file and the export format are the same shape), so fields are
//! only ever added, with defaults, never renamed.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum WorkoutKind {
    Lifting,
    Walk,
    Run,
    Hike,
    Bike,
    StationaryBike,
    Meditation,
    Breathing,
    /// Nerve gliding (nerve flossing): gentle sliders, sets a side.
    NerveGlide,
    /// Not fitness: a trip on the water, logged and mapped but kept out of the trends.
    Boat,
    /// Not fitness: a drive, the same.
    Drive,
    /// Not fitness: a flight, the same.
    Plane,
}

/// The groups the activities are gathered in on Home, each folding away.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum ActivityGroup {
    /// Weights and nerve gliding.
    BodyWork,
    /// Walks, runs and hikes.
    OnFoot,
    /// Bike rides and the stationary bike.
    Biking,
    /// Meditation and breathing.
    Mind,
    /// Car, plane and boat rides.
    Vehicles,
}

impl ActivityGroup {
    pub fn label(self) -> &'static str {
        match self {
            ActivityGroup::BodyWork => "Body",
            ActivityGroup::OnFoot => "On foot",
            ActivityGroup::Biking => "Bike",
            ActivityGroup::Mind => "Mind",
            ActivityGroup::Vehicles => "Vehicle",
        }
    }

    pub const ALL: [ActivityGroup; 5] =
        [ActivityGroup::BodyWork, ActivityGroup::Mind, ActivityGroup::OnFoot, ActivityGroup::Biking, ActivityGroup::Vehicles];
}

impl WorkoutKind {
    pub fn label(self) -> &'static str {
        match self {
            WorkoutKind::Lifting => "Weights",
            WorkoutKind::Walk => "Walk",
            WorkoutKind::Run => "Run",
            WorkoutKind::Hike => "Hike",
            WorkoutKind::Bike => "Bike ride",
            WorkoutKind::StationaryBike => "Stationary bike",
            WorkoutKind::Meditation => "Meditation",
            WorkoutKind::Breathing => "Breathing",
            WorkoutKind::NerveGlide => "Nerve gliding",
            WorkoutKind::Boat => "Boat ride",
            WorkoutKind::Drive => "Car ride",
            WorkoutKind::Plane => "Plane ride",
        }
    }

    /// The group it's in on Home.
    pub fn group(self) -> ActivityGroup {
        match self {
            WorkoutKind::Lifting | WorkoutKind::NerveGlide => ActivityGroup::BodyWork,
            WorkoutKind::Walk | WorkoutKind::Run | WorkoutKind::Hike => ActivityGroup::OnFoot,
            WorkoutKind::Bike | WorkoutKind::StationaryBike => ActivityGroup::Biking,
            WorkoutKind::Meditation | WorkoutKind::Breathing => ActivityGroup::Mind,
            WorkoutKind::Drive | WorkoutKind::Plane | WorkoutKind::Boat => ActivityGroup::Vehicles,
        }
    }

    /// A trip in a vehicle (car, plane, boat): fast, long, and not exercise.
    pub fn is_vehicle(self) -> bool {
        self.group() == ActivityGroup::Vehicles
    }

    /// Walks, runs, hikes, rides, and car, plane and boat rides follow the GPS.
    pub fn uses_gps(self) -> bool {
        matches!(self, WorkoutKind::Walk | WorkoutKind::Run | WorkoutKind::Hike | WorkoutKind::Bike) || self.is_vehicle()
    }

    /// Counts towards the trends (the week's count, the streak, the graphs).
    /// Car, plane and boat rides are kept apart: they're trips, not exercise.
    pub fn is_fitness(self) -> bool {
        !self.is_vehicle()
    }

    /// Steps are counted (the phone's pedometer) on foot.
    pub fn counts_steps(self) -> bool {
        matches!(self, WorkoutKind::Walk | WorkoutKind::Run | WorkoutKind::Hike)
    }

    /// Shown as a speed (mph) rather than a pace (min/mi).
    pub fn uses_speed(self) -> bool {
        matches!(self, WorkoutKind::Bike | WorkoutKind::StationaryBike) || self.is_vehicle()
    }

    pub const ALL: [WorkoutKind; 12] = [
        WorkoutKind::Lifting,
        WorkoutKind::NerveGlide,
        WorkoutKind::Meditation,
        WorkoutKind::Breathing,
        WorkoutKind::Walk,
        WorkoutKind::Run,
        WorkoutKind::Hike,
        WorkoutKind::Bike,
        WorkoutKind::StationaryBike,
        WorkoutKind::Drive,
        WorkoutKind::Plane,
        WorkoutKind::Boat,
    ];
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Equipment {
    Barbell,
    Dumbbell,
    Kettlebell,
    Machine,
    Cable,
    Bodyweight,
    Other,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Intensity {
    Rest,
    Easy,
    Moderate,
    Hard,
    Max,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum WeightUnit {
    Kg,
    Lb,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum DistanceUnit {
    Km,
    Mi,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct Settings {
    /// The look's name (see the app's Theme.kt).
    pub theme: String,
    pub weight_unit: WeightUnit,
    pub distance_unit: DistanceUnit,
    /// Keep the screen on while a workout is under way (each workout can
    /// change it for itself).
    pub keep_screen_on: bool,
    /// Export everything to `export_uri` as soon as a workout is saved.
    pub auto_export: bool,
    /// The folder exports go to: an Android document tree URI.
    pub export_uri: String,
    /// Rest between sets for exercises new to a routine.
    pub default_rest_secs: u32,
    /// How far around a GPS workout the map is kept for offline use.
    pub map_cache_miles: f64,
    pub breath_count: u32,
    /// The hold after the recovery breath.
    pub breath_recovery_secs: u32,
    /// Seconds per breath for the pacing guide; 0 hides it.
    pub breath_pace_secs: f64,
    /// The pace has had the 3 s → 2.5 s change (3 s was too slow). Missing
    /// from older files (so false): a pace still at the old 3 s default then
    /// becomes 2.5 s, once.
    #[serde(default)]
    pub breath_pace_revised: bool,
    /// The pace has been made 5% faster (2.5 s → 2.38 s). Missing from older
    /// files (so false): their pace is quickened by that much, once.
    #[serde(default)]
    pub breath_pace_faster: bool,
    /// How much faster (or, below 0, slower) than the pace to guide breath
    /// holds, in percent: the slider on the activity's screen.
    pub breath_speed_percent: i32,
    /// Equal breathing: seconds in and out, and cycles.
    pub breath_equal_secs: u32,
    pub breath_equal_cycles: u32,
    /// Box breathing: seconds a side, and cycles.
    pub breath_box_secs: u32,
    pub breath_box_cycles: u32,
    /// 4-7-8 breathing: cycles (its seconds are its name).
    pub breath_four_seven_eight_cycles: u32,
    pub meditation_minutes: u32,
    pub sounds: bool,
    pub vibrate: bool,
    /// No longer used: weeks always start on Sunday. Kept so old files still read.
    pub week_start_day: u32,
    /// How many automatic exports are kept in the export folder.
    pub auto_export_keep: u32,
    /// When the map is dark: by the light sensor (indoors and at night), or always light or dark.
    pub map_mode: MapMode,
    /// No longer used: the light map is always Bright. Kept so old files still read.
    pub map_light_style: String,
    /// No longer used: the dark map is always Midnight.
    pub map_dark_style: String,
    /// How strongly text stands out from the background, whatever the theme.
    pub contrast: Contrast,
    /// What other apps' sound (music, podcasts) does while a cue plays.
    pub other_audio: OtherAudio,
    /// How the activities on Home are ordered.
    pub activity_sort: ActivitySort,
    /// The order chosen by hand, for [ActivitySort::Manual] (kinds left out follow, in the standard order).
    pub activity_order: Vec<WorkoutKind>,
    /// Nerve gliding: sets a side of each glide, and reps a set.
    pub glide_sets: u32,
    pub glide_reps: u32,
    /// The glides a nerve gliding activity includes (ids from `glides::catalogue`).
    pub glides: Vec<String>,
    /// The groups of activities folded away on Home. No longer read: Home
    /// starts with every group folded away. Kept for old exports.
    pub collapsed_groups: Vec<ActivityGroup>,
    /// Notifications at set times, each to start an activity.
    pub reminders: Vec<Reminder>,
    /// How long a full night's sleep is, for the sleep score.
    pub sleep_goal_min: u32,
    /// The fastest the heart goes, for the heart rate zones; 0 until it's set.
    pub max_heart_rate: u32,
}

/// A notification at a time of day, on some days of the week, that starts
/// an activity when tapped.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct Reminder {
    pub id: String,
    pub kind: WorkoutKind,
    /// Local time of day, 24-hour.
    pub hour: u32,
    pub minute: u32,
    /// Days it goes off, 0 = Sunday to 6 = Saturday; empty is every day.
    pub days: Vec<u32>,
    /// Shown in the notification under the activity's name (may be empty).
    pub note: String,
    pub enabled: bool,
}

impl Default for Reminder {
    fn default() -> Self {
        Reminder { id: String::new(), kind: WorkoutKind::Walk, hour: 8, minute: 0, days: vec![], note: String::new(), enabled: true }
    }
}

/// How the activities to start are ordered on Home.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum ActivitySort {
    /// Weights, walk, run, hike, … as the app lists them.
    Standard,
    /// Done most often first.
    MostUsed,
    /// Done most recently first.
    Recent,
    /// By name, A to Z.
    Alphabetical,
    /// As arranged by hand.
    Manual,
}

/// What other apps' sound does while one of Evolve's cues plays.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum OtherAudio {
    /// Plays on as it is.
    Leave,
    /// Turned down until the cue is over (Android's own ducking).
    Lower,
    /// Paused until the cue is over.
    Pause,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum MapMode {
    Auto,
    Light,
    Dark,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Contrast {
    Standard,
    High,
    Maximum,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            theme: "Lotus".into(),
            weight_unit: WeightUnit::Lb,
            distance_unit: DistanceUnit::Mi,
            keep_screen_on: true,
            auto_export: false,
            export_uri: String::new(),
            default_rest_secs: 90,
            map_cache_miles: 10.0,
            breath_count: 40,
            breath_recovery_secs: 10,
            breath_pace_secs: 2.38,
            breath_pace_revised: true,
            breath_pace_faster: true,
            breath_speed_percent: 0,
            breath_equal_secs: 4,
            breath_equal_cycles: 7,
            breath_box_secs: 4,
            breath_box_cycles: 4,
            breath_four_seven_eight_cycles: 4,
            meditation_minutes: 10,
            sounds: true,
            vibrate: true,
            week_start_day: 7,
            auto_export_keep: 10,
            map_mode: MapMode::Auto,
            map_light_style: "Bright".into(),
            map_dark_style: "Midnight".into(),
            contrast: Contrast::Standard,
            other_audio: OtherAudio::Leave,
            activity_sort: ActivitySort::Standard,
            activity_order: vec![],
            glide_sets: crate::glides::DEFAULT_SETS,
            glide_reps: crate::glides::DEFAULT_REPS,
            glides: crate::glides::catalogue().into_iter().map(|g| g.id).collect(),
            collapsed_groups: vec![],
            reminders: vec![],
            sleep_goal_min: 480,
            max_heart_rate: 0,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Exercise {
    pub id: String,
    pub name: String,
    pub equipment: Equipment,
    #[serde(default)]
    pub notes: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct SetPlan {
    pub reps: u32,
    pub weight_kg: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct RoutineExercise {
    pub exercise_id: String,
    pub sets: Vec<SetPlan>,
    pub rest_secs: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Routine {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub notes: String,
    pub exercises: Vec<RoutineExercise>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TimerInterval {
    pub label: String,
    pub secs: u32,
    pub intensity: Intensity,
}

/// Intervals played in order, `repeats` times over.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TimerBlock {
    pub repeats: u32,
    pub intervals: Vec<TimerInterval>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TimerProgram {
    pub id: String,
    pub name: String,
    pub blocks: Vec<TimerBlock>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct SetLog {
    pub target_reps: u32,
    pub reps: u32,
    pub weight_kg: f64,
    pub done: bool,
    #[serde(default)]
    pub done_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct ExerciseLog {
    pub exercise_id: String,
    pub name: String,
    pub equipment: Equipment,
    pub rest_secs: u32,
    pub sets: Vec<SetLog>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct LiftingLog {
    #[serde(default)]
    pub routine_id: Option<String>,
    pub routine_name: String,
    pub exercises: Vec<ExerciseLog>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct GpsLog {
    pub distance_m: f64,
    pub elevation_gain_m: f64,
    pub moving_secs: f64,
    pub start_lat: f64,
    pub start_lon: f64,
    pub point_count: u32,
    /// Steps from the phone's pedometer (walks, runs and hikes), if it has one.
    #[serde(default)]
    pub steps: Option<u32>,
    /// Recording began late and the start was filled in afterwards, from
    /// where the trip ended: what that added (to take it off again).
    #[serde(default)]
    pub filled_start: Option<FilledStart>,
}

/// The beginning of a trip, missed by starting the recording late, filled
/// in as a straight way from where it ended to where the recording began
/// (see `Engine::fill_late_start`). Its points are the track's
/// [FILLED_SEG] segment.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct FilledStart {
    /// The way added.
    pub distance_m: f64,
    /// How long the missed part took (added to the moving time).
    pub secs: f64,
    /// How much earlier the activity starts now (added to its time).
    pub shift_secs: f64,
}

/// The segment a filled-in start's points have (they come first in the track).
pub const FILLED_SEG: u32 = u32::MAX;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum TimerMode {
    /// Counts up until stopped.
    Stopwatch,
    /// One countdown.
    Countdown,
    /// A [TimerProgram] of intervals.
    Program,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TimerLog {
    pub mode: TimerMode,
    pub program_name: String,
    pub intervals_done: u32,
    pub intervals_total: u32,
    /// A program's intervals as they were played, by the clock. Empty for
    /// the other modes, and for those saved before this was kept.
    #[serde(default)]
    pub intervals: Vec<IntervalLog>,
}

/// One interval of a program that was played (as far as it got), pauses in it included.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct IntervalLog {
    pub label: String,
    pub intensity: Intensity,
    pub rep: u32,
    pub reps: u32,
    pub from_ms: i64,
    pub to_ms: i64,
    /// How long it was played for, without the pauses. 0 in those saved before this was kept.
    #[serde(default)]
    pub secs: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct BreathRound {
    pub breaths: u32,
    pub hold_secs: f64,
    pub recovery_secs: u32,
    /// When the hold began. Missing from those saved before this was kept.
    #[serde(default)]
    pub hold_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct BreathLog {
    /// Breath holds only: empty for the paced kinds.
    pub rounds: Vec<BreathRound>,
    #[serde(default)]
    pub mode: BreathMode,
    /// The paced kinds: cycles finished, of `cycles_total`.
    #[serde(default)]
    pub cycles: u32,
    #[serde(default)]
    pub cycles_total: u32,
    /// The paced kinds: what each cycle was.
    #[serde(default)]
    pub steps: Vec<BreathStep>,
}

/// The kinds of breathing activity.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum BreathMode {
    /// Deep breaths, then a hold for as long as you can: as many rounds as
    /// you like. The only kind there was at first, so what older files hold.
    #[default]
    Holds,
    /// In and out for the same time.
    Equal,
    /// In, hold, out, hold, all for the same time.
    Box,
    /// In for 4 s, hold for 7, out for 8.
    FourSevenEight,
}

impl BreathMode {
    pub fn label(self) -> &'static str {
        match self {
            BreathMode::Holds => "Breath holds",
            BreathMode::Equal => "Equal breathing",
            BreathMode::Box => "Box breathing",
            BreathMode::FourSevenEight => "4-7-8 breathing",
        }
    }

    /// One cycle's steps (none for breath holds, which aren't paced).
    pub fn steps(self, s: &Settings) -> Vec<BreathStep> {
        use BreathMove::*;
        let step = |movement, secs: u32| BreathStep { movement, secs: secs.max(1) };
        match self {
            BreathMode::Holds => vec![],
            BreathMode::Equal => [In, Out].map(|m| step(m, s.breath_equal_secs)).to_vec(),
            BreathMode::Box => [In, HoldFull, Out, HoldEmpty].map(|m| step(m, s.breath_box_secs)).to_vec(),
            BreathMode::FourSevenEight => vec![step(In, 4), step(HoldFull, 7), step(Out, 8)],
        }
    }

    /// How many cycles it goes on for (0 for breath holds).
    pub fn cycles(self, s: &Settings) -> u32 {
        match self {
            BreathMode::Holds => 0,
            BreathMode::Equal => s.breath_equal_cycles.max(1),
            BreathMode::Box => s.breath_box_cycles.max(1),
            BreathMode::FourSevenEight => s.breath_four_seven_eight_cycles.max(1),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum BreathMove {
    In,
    /// Held after breathing in.
    HoldFull,
    Out,
    /// Held after breathing out.
    HoldEmpty,
}

/// One part of a paced breath.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct BreathStep {
    pub movement: BreathMove,
    pub secs: u32,
}

/// One nerve glide: sets done on each side, of `target_sets`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct GlideLog {
    /// Its id in `glides::catalogue`.
    pub glide: String,
    pub name: String,
    pub reps: u32,
    pub target_sets: u32,
    pub left_sets: u32,
    pub right_sets: u32,
    /// When each set was marked done. Missing from those saved before this was kept.
    #[serde(default)]
    pub left_at_ms: Vec<i64>,
    #[serde(default)]
    pub right_at_ms: Vec<i64>,
}

#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize, uniffi::Record)]
pub struct NerveLog {
    pub glides: Vec<GlideLog>,
}

impl NerveLog {
    pub fn sets_done(&self) -> u32 {
        self.glides.iter().map(|g| g.left_sets + g.right_sets).sum()
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Workout {
    pub id: String,
    pub kind: WorkoutKind,
    pub name: String,
    pub started_at_ms: i64,
    pub duration_secs: f64,
    #[serde(default)]
    pub notes: String,
    /// Entered by hand after the fact (no timer ran).
    #[serde(default)]
    pub manual: bool,
    /// A distance typed in (stationary bike, a manual entry).
    #[serde(default)]
    pub distance_m: Option<f64>,
    #[serde(default)]
    pub lifting: Option<LiftingLog>,
    #[serde(default)]
    pub gps: Option<GpsLog>,
    #[serde(default)]
    pub timer: Option<TimerLog>,
    #[serde(default)]
    pub breath: Option<BreathLog>,
    #[serde(default)]
    pub nerve: Option<NerveLog>,
    /// When it really ended: `duration_secs` leaves out the pauses. Missing
    /// from entries by hand and those saved before this was kept.
    #[serde(default)]
    pub ended_at_ms: Option<i64>,
    /// The heart rate during it, from a watch.
    #[serde(default)]
    pub heart: Option<crate::heart::HeartLog>,
    /// How hard a stationary bike ride without intervals was, once it's been said.
    #[serde(default)]
    pub effort: Option<Intensity>,
}

impl Workout {
    pub fn steps(&self) -> Option<u32> {
        self.gps.as_ref().and_then(|g| g.steps).filter(|s| *s > 0)
    }

    /// The distance covered, from the GPS or as typed in.
    pub fn distance(&self) -> Option<f64> {
        self.gps.as_ref().map(|g| g.distance_m).or(self.distance_m)
    }

    /// Weight × reps over every set done.
    pub fn volume_kg(&self) -> f64 {
        self.lifting
            .as_ref()
            .map(|l| {
                l.exercises
                    .iter()
                    .flat_map(|e| e.sets.iter())
                    .filter(|s| s.done)
                    .map(|s| s.weight_kg * s.reps as f64)
                    .sum()
            })
            .unwrap_or(0.0)
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct BodyWeight {
    pub id: String,
    pub at_ms: i64,
    pub weight_kg: f64,
    #[serde(default)]
    pub note: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TrackPoint {
    pub lat: f64,
    pub lon: f64,
    #[serde(default)]
    pub alt: Option<f64>,
    pub t_ms: i64,
    #[serde(default)]
    pub accuracy: f64,
    /// A new segment starts after each pause: the trail isn't joined across it.
    #[serde(default)]
    pub seg: u32,
}

/// A day's steps, all of them: from Health Connect, not the pedometer an
/// activity counts with. What `steps.json` and an export hold.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct DaySteps {
    /// Days since 1970, by the calendar where they were walked.
    pub day: i64,
    /// Its local midnight.
    pub start_ms: i64,
    pub steps: u32,
}

/// The whole database: what `data.json` holds, without the GPS tracks
/// (kept a file per workout), and what an export holds, with them.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Database {
    pub version: u32,
    pub settings: Settings,
    pub exercises: Vec<Exercise>,
    pub routines: Vec<Routine>,
    pub programs: Vec<TimerProgram>,
    pub workouts: Vec<Workout>,
    pub body_weights: Vec<BodyWeight>,
}

pub const DB_VERSION: u32 = 1;

impl Database {
    /// Brings data from an older version up to date (on opening, and after an import).
    pub fn upgrade(&mut self) {
        let s = &mut self.settings;
        if !s.breath_pace_revised {
            if (s.breath_pace_secs - 3.0).abs() < 1e-9 {
                s.breath_pace_secs = 2.5;
            }
            s.breath_pace_revised = true;
        }
        if !s.breath_pace_faster {
            s.breath_pace_secs = (s.breath_pace_secs / 1.05 * 100.0).round() / 100.0;
            s.breath_pace_faster = true;
        }
    }
}

pub const LB_PER_KG: f64 = 2.204_622_621_8;
pub const M_PER_MI: f64 = 1609.344;
