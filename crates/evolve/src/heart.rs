//! The heart rate during an activity, as a watch recorded it and Android's
//! Health Connect passed it on: what's kept with the activity, and what's
//! worked out from the readings when it's looked at.

use serde::{Deserialize, Serialize};

use crate::model::{BreathMode, Intensity, Settings, TimerMode, TimerProgram, Workout};
use crate::session::played;

/// A reading stands until the next one, but no longer than this: a watch
/// taken off for a while adds nothing to the average or the zones.
const HOLDS_MS: i64 = 5 * 60_000;
/// How far around a set's end its peak is looked for: the heart is still
/// catching up for a while after the last rep.
const SET_BEFORE_MS: i64 = 40_000;
const SET_AFTER_MS: i64 = 30_000;
/// How the heart settles is only told for this long at least.
const SETTLES_MS: i64 = 3 * 60_000;
/// Readings from two sources: one this near to a better source's adds nothing.
const SAME_MS: i64 = 5_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct HeartSample {
    pub t_ms: i64,
    pub bpm: u32,
}

/// What an activity itself holds; the readings are in a file of their own.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct HeartLog {
    /// Beats a minute, over the time (not a plain average of the readings).
    pub average: f64,
    pub lowest: u32,
    pub highest: u32,
    pub readings: u32,
}

/// An activity's time, for its readings to be looked up.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HeartSpan {
    pub workout_id: String,
    pub from_ms: i64,
    pub to_ms: i64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HeartZone {
    pub name: String,
    pub from_bpm: u32,
    pub secs: f64,
}

/// Something that happened during an activity, to mark under its heart rate:
/// a stretch of it (an interval, a breath hold), or a moment (a set done),
/// which begins and ends at once.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HeartMark {
    pub from_ms: i64,
    pub to_ms: i64,
    pub label: String,
    /// An interval's.
    pub intensity: Option<Intensity>,
    /// Marks of the same exercise, glide or round share one, counted from 0.
    pub group: u32,
}

/// An activity's heart rate in full.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HeartDetail {
    pub samples: Vec<HeartSample>,
    /// Seconds from one reading to the next, on average; None with only one.
    pub every_secs: Option<f64>,
    /// Easiest first; empty until the highest heart rate is set.
    pub zones: Vec<HeartZone>,
    /// The averages of the first and last thirds; None if it's too short or has too few readings.
    pub first_third: Option<f64>,
    pub last_third: Option<f64>,
    /// The peak around the end of each set, by exercise and set; None where there's no reading near.
    pub set_peaks: Vec<Vec<Option<u32>>>,
    /// Its sets, intervals or breath holds, in order; empty where the times weren't kept.
    pub marks: Vec<HeartMark>,
    /// Their times weren't kept, and are worked out from how long everything took: near, not exact.
    pub marks_about: bool,
}

/// What an activity was made of, by the clock. `programs` are for one saved
/// before its intervals' times were: they're worked out from the program if
/// it's still the same length and there were no pauses to upset them.
pub fn marks(w: &Workout, programs: &[TimerProgram]) -> Vec<HeartMark> {
    let mut out = vec![];
    for (group, e) in w.lifting.iter().flat_map(|l| &l.exercises).enumerate() {
        for (i, s) in e.sets.iter().enumerate().filter(|(_, s)| s.done) {
            if let Some(at) = s.done_at_ms {
                let label = format!("{}, set {}", e.name, i + 1);
                out.push(HeartMark { from_ms: at, to_ms: at, label, intensity: None, group: group as u32 });
            }
        }
    }
    if let Some(t) = w.timer.as_ref().filter(|t| t.mode == TimerMode::Program) {
        let rebuilt = || {
            let p = programs.iter().find(|p| p.name == t.program_name)?;
            let elapsed = (w.duration_secs * 1000.0) as i64;
            let whole = crate::session::flatten(p).len() as u32 == t.intervals_total;
            let paused = w.ended_at_ms.is_some_and(|e| (e - w.started_at_ms - elapsed).abs() > 2000);
            (whole && !paused && !w.manual).then(|| played(p, elapsed, |at| w.started_at_ms + at))
        };
        let intervals = if t.intervals.is_empty() { rebuilt().unwrap_or_default() } else { t.intervals.clone() };
        for (i, s) in intervals.into_iter().enumerate() {
            let label = if s.reps > 1 { format!("{}, round {} of {}", s.label, s.rep, s.reps) } else { s.label };
            out.push(HeartMark { from_ms: s.from_ms, to_ms: s.to_ms, label, intensity: Some(s.intensity), group: i as u32 });
        }
    }
    for (i, r) in w.breath.iter().flat_map(|b| &b.rounds).enumerate() {
        if let Some(from) = r.hold_at_ms {
            let to_ms = from + (r.hold_secs * 1000.0) as i64;
            out.push(HeartMark { from_ms: from, to_ms, label: format!("Hold {}", i + 1), intensity: None, group: i as u32 });
        }
    }
    for (group, g) in w.nerve.iter().flat_map(|n| &n.glides).enumerate() {
        for (side, times) in [("left", &g.left_at_ms), ("right", &g.right_at_ms)] {
            for (i, at) in times.iter().enumerate() {
                let label = format!("{}, {side} set {}", g.name, i + 1);
                out.push(HeartMark { from_ms: *at, to_ms: *at, label, intensity: None, group: group as u32 });
            }
        }
    }
    out.sort_by_key(|m| m.from_ms);
    out
}

/// Where the breath holds of an activity saved before their times were kept
/// must have been, near enough: what the holds and the recovery breaths leave
/// of its time went on the breathing before each hold. `pace_secs` is a
/// breath's usual length, to tell when time was lost some other way.
pub fn holds_about(w: &Workout, pace_secs: f64) -> Vec<HeartMark> {
    let Some(b) = w.breath.as_ref().filter(|b| b.mode == BreathMode::Holds && !w.manual) else { return vec![] };
    let breaths: f64 = b.rounds.iter().map(|r| r.breaths as f64).sum();
    if breaths == 0.0 || b.rounds.iter().any(|r| r.hold_at_ms.is_some()) {
        return vec![];
    }
    let still: f64 = b.rounds.iter().map(|r| r.hold_secs + r.recovery_secs as f64).sum();
    let usual = if pace_secs > 0.0 { pace_secs } else { 2.4 };
    let each = (w.duration_secs - still) / breaths;
    if each < usual * 0.6 {
        return vec![];
    }
    // Any more than this went on after the last round.
    let each = each.min(usual * 1.15);
    let mut at = 0.0;
    let mut out = vec![];
    for (i, r) in b.rounds.iter().enumerate() {
        at += r.breaths as f64 * each;
        let ms = |secs: f64| w.started_at_ms + (secs * 1000.0) as i64;
        out.push(HeartMark { from_ms: ms(at), to_ms: ms(at + r.hold_secs), label: format!("Hold {}", i + 1), intensity: None, group: i as u32 });
        at += r.hold_secs + r.recovery_secs as f64;
    }
    out
}

/// Two sources' readings as one (the watch app's own and Health Connect's):
/// the fuller one, and the other's where it has none near.
pub fn join(a: Vec<HeartSample>, b: Vec<HeartSample>) -> Vec<HeartSample> {
    let (mut full, rest) = if b.len() > a.len() { (b, a) } else { (a, b) };
    let extra: Vec<HeartSample> = rest
        .into_iter()
        .filter(|s| {
            let i = full.partition_point(|x| x.t_ms < s.t_ms - SAME_MS);
            full.get(i).is_none_or(|x| x.t_ms > s.t_ms + SAME_MS)
        })
        .collect();
    full.extend(extra);
    full.sort_by_key(|s| s.t_ms);
    full
}

/// In order, one a moment, without the impossible, and only those in the time.
pub fn tidy(mut samples: Vec<HeartSample>, from_ms: i64, to_ms: i64) -> Vec<HeartSample> {
    samples.retain(|s| s.t_ms >= from_ms && s.t_ms <= to_ms && (20..=260).contains(&s.bpm));
    samples.sort_by_key(|s| s.t_ms);
    samples.dedup_by_key(|s| s.t_ms);
    samples
}

/// Each reading and how long it stood for, in ms.
fn held(samples: &[HeartSample]) -> impl Iterator<Item = (u32, i64)> + '_ {
    samples.iter().enumerate().map(|(i, s)| {
        // The last stands as long as the one before it did.
        let next = match samples.get(i + 1) {
            Some(n) => n.t_ms - s.t_ms,
            None if i > 0 => s.t_ms - samples[i - 1].t_ms,
            None => 1000,
        };
        (s.bpm, next.min(HOLDS_MS))
    })
}

fn average(samples: &[HeartSample]) -> Option<f64> {
    let (sum, time) = held(samples).fold((0.0, 0i64), |(s, t), (bpm, ms)| (s + bpm as f64 * ms as f64, t + ms));
    (time > 0).then(|| sum / time as f64)
}

pub fn log(samples: &[HeartSample]) -> Option<HeartLog> {
    Some(HeartLog {
        average: average(samples)?,
        lowest: samples.iter().map(|s| s.bpm).min()?,
        highest: samples.iter().map(|s| s.bpm).max()?,
        readings: samples.len() as u32,
    })
}

/// Time in each zone, a tenth of the highest heart rate wide, from half of it up (and below that).
fn zones(samples: &[HeartSample], highest: u32) -> Vec<HeartZone> {
    if highest == 0 || samples.len() < 2 {
        return vec![];
    }
    let names = ["Resting", "Very light", "Light", "Moderate", "Hard", "Maximum"];
    let mut out: Vec<HeartZone> = names
        .iter()
        .enumerate()
        .map(|(i, n)| HeartZone {
            name: n.to_string(),
            from_bpm: if i == 0 { 0 } else { (highest * (40 + 10 * i as u32)).div_ceil(100) },
            secs: 0.0,
        })
        .collect();
    for (bpm, ms) in held(samples) {
        if let Some(z) = out.iter_mut().rev().find(|z| bpm >= z.from_bpm) {
            z.secs += ms as f64 / 1000.0;
        }
    }
    out
}

pub fn detail(w: &Workout, samples: Vec<HeartSample>, settings: &Settings, programs: &[TimerProgram]) -> Option<HeartDetail> {
    let (first, last) = (samples.first()?.t_ms, samples.last()?.t_ms);
    let every_secs = (samples.len() > 1).then(|| (last - first) as f64 / 1000.0 / (samples.len() - 1) as f64);
    let third = |n: i64| -> Option<f64> {
        let len = last - first;
        if len < SETTLES_MS {
            return None;
        }
        let part: Vec<HeartSample> =
            samples.iter().filter(|s| ((s.t_ms - first) * 3 / len).min(2) == n).copied().collect();
        if part.len() < 2 { None } else { average(&part) }
    };
    let set_peaks = w
        .lifting
        .iter()
        .flat_map(|l| &l.exercises)
        .map(|e| {
            e.sets
                .iter()
                .map(|s| {
                    let at = s.done_at_ms.filter(|_| s.done)?;
                    let from = samples.partition_point(|x| x.t_ms < at - SET_BEFORE_MS);
                    let to = samples.partition_point(|x| x.t_ms <= at + SET_AFTER_MS);
                    samples[from..to].iter().map(|x| x.bpm).max()
                })
                .collect()
        })
        .collect();
    let kept = marks(w, programs);
    let about = if kept.is_empty() { holds_about(w, settings.breath_pace_secs) } else { vec![] };
    Some(HeartDetail {
        every_secs,
        zones: zones(&samples, settings.max_heart_rate),
        first_third: third(0),
        last_third: third(2),
        set_peaks,
        marks_about: !about.is_empty(),
        marks: if about.is_empty() { kept } else { about },
        samples,
    })
}
