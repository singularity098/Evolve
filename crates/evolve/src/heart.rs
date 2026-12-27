//! The heart rate during an activity, as a watch recorded it and Android's
//! Health Connect passed it on: what's kept with the activity, and what's
//! worked out from the readings when it's looked at.

use serde::{Deserialize, Serialize};

use crate::model::Workout;

/// A reading stands until the next one, but no longer than this: a watch
/// taken off for a while adds nothing to the average or the zones.
const HOLDS_MS: i64 = 5 * 60_000;
/// How far around a set's end its peak is looked for: the heart is still
/// catching up for a while after the last rep.
const SET_BEFORE_MS: i64 = 40_000;
const SET_AFTER_MS: i64 = 30_000;
/// How the heart settles is only told for this long at least.
const SETTLES_MS: i64 = 3 * 60_000;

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

pub fn detail(w: &Workout, samples: Vec<HeartSample>, highest: u32) -> Option<HeartDetail> {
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
    Some(HeartDetail {
        every_secs,
        zones: zones(&samples, highest),
        first_third: third(0),
        last_third: third(2),
        set_peaks,
        samples,
    })
}
