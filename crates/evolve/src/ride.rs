//! A rough idea of what a stationary bike ride burned and how far it would
//! have gone, for a bike that doesn't say: from how hard each part of it was
//! and the body weight. Never kept, nor counted in any total.
//!
//! The burn is in METs (multiples of what the body uses at rest), after the
//! Compendium of Physical Activities' values for stationary cycling; the speed
//! is what about the same effort does on a flat road.

use crate::model::*;
use crate::session::{flatten, played};

/// The weight reckoned with until there's a weigh-in.
const USUAL_KG: f64 = 75.0;

/// METs, and metres a second on the flat.
fn effort(i: Intensity) -> (f64, f64) {
    let (met, kmh) = match i {
        // Off the pedals, or barely turning them.
        Intensity::Rest => (1.5, 0.0),
        Intensity::Easy => (4.0, 16.0),
        Intensity::Moderate => (6.8, 21.0),
        Intensity::Hard => (8.8, 25.5),
        Intensity::Max => (14.0, 32.0),
    };
    (met, kmh / 3.6)
}

/// The same time on the bike, ridden another way.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RideCompare {
    pub label: String,
    pub kcal: f64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RideEstimate {
    pub kcal: f64,
    pub distance_m: f64,
    /// From the ride's own intervals, not one effort all through.
    pub by_interval: bool,
    /// That one effort, for a ride without intervals.
    pub effort: Intensity,
    /// Seconds of it that were hard or all out, and what those burned.
    pub hard_secs: f64,
    pub hard_kcal: f64,
    pub weight_kg: f64,
    /// False with no weigh-in to go by.
    pub weighed: bool,
    pub others: Vec<RideCompare>,
}

/// The weigh-in to reckon with at a time: the last one before it, else the first after.
pub fn weight_at(weights: &[BodyWeight], at_ms: i64) -> Option<f64> {
    let before = weights.iter().filter(|b| b.at_ms <= at_ms).max_by_key(|b| b.at_ms);
    before.or_else(|| weights.iter().min_by_key(|b| b.at_ms)).map(|b| b.weight_kg).filter(|kg| *kg > 0.0)
}

/// `parts` are how hard and how many seconds; None is a ride of `secs` at `usual` all through.
pub fn estimate(parts: Option<Vec<(Intensity, f64)>>, secs: f64, usual: Intensity, weight_kg: Option<f64>) -> RideEstimate {
    let kg = weight_kg.unwrap_or(USUAL_KG);
    // One MET is a kilocalorie a kilogram an hour.
    let burn = |met: f64, secs: f64| met * kg * secs / 3600.0;
    let by_interval = parts.is_some();
    let parts = parts.unwrap_or_else(|| vec![(usual, secs)]);
    let mut out = RideEstimate {
        kcal: 0.0,
        distance_m: 0.0,
        by_interval,
        effort: usual,
        hard_secs: 0.0,
        hard_kcal: 0.0,
        weight_kg: kg,
        weighed: weight_kg.is_some(),
        others: vec![],
    };
    let mut total = 0.0;
    for (i, secs) in parts {
        let (met, speed) = effort(i);
        total += secs;
        out.kcal += burn(met, secs);
        out.distance_m += speed * secs;
        if matches!(i, Intensity::Hard | Intensity::Max) {
            out.hard_secs += secs;
            out.hard_kcal += burn(met, secs);
        }
    }
    let mut other = |label: &str, met: f64| out.others.push(RideCompare { label: label.into(), kcal: burn(met, total) });
    if by_interval || usual != Intensity::Easy {
        other("Easy all the way", effort(Intensity::Easy).0);
    }
    if by_interval || usual != Intensity::Moderate {
        other("Moderate all the way", effort(Intensity::Moderate).0);
    }
    if !by_interval {
        // Sprints as most HIIT on a bike has them, the easy part included.
        other("30 s sprints, 90 s easy", (effort(Intensity::Max).0 * 30.0 + effort(Intensity::Easy).0 * 90.0) / 120.0);
    }
    out
}

/// How hard each part of a saved ride was; None where it had no intervals, or they can't be told any more.
pub fn parts(w: &Workout, programs: &[TimerProgram]) -> Option<Vec<(Intensity, f64)>> {
    let t = w.timer.as_ref().filter(|t| t.mode == TimerMode::Program)?;
    let mut out: Vec<(Intensity, f64)> = if t.intervals.is_empty() {
        let p = programs.iter().find(|p| p.name == t.program_name && flatten(p).len() as u32 == t.intervals_total)?;
        played(p, (w.duration_secs * 1000.0) as i64, |at| at).iter().map(|s| (s.intensity, s.secs)).collect()
    } else {
        // Without the seconds ridden there's the clock, which goes on through a pause.
        t.intervals.iter().map(|s| (s.intensity, if s.secs > 0.0 { s.secs } else { (s.to_ms - s.from_ms) as f64 / 1000.0 })).collect()
    };
    let total: f64 = out.iter().map(|p| p.1).sum();
    if total > w.duration_secs && total > 0.0 {
        out.iter_mut().for_each(|p| p.1 *= w.duration_secs / total);
    }
    (total > 0.0).then_some(out)
}
