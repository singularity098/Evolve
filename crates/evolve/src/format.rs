//! Numbers as people read them, in the units they chose.

use crate::model::*;

pub fn duration(secs: f64) -> String {
    let s = secs.max(0.0).round() as u64;
    let (h, m, s) = (s / 3600, s % 3600 / 60, s % 60);
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m}:{s:02}")
    }
}

/// "7h 32m", "48m".
pub fn hours_minutes(secs: f64) -> String {
    let m = (secs.max(0.0) / 60.0).round() as u64;
    if m >= 60 {
        format!("{}h {}m", m / 60, m % 60)
    } else {
        format!("{m}m")
    }
}

pub fn weight_value(kg: f64, unit: WeightUnit) -> f64 {
    match unit {
        WeightUnit::Kg => kg,
        WeightUnit::Lb => kg * LB_PER_KG,
    }
}

pub fn weight_from(value: f64, unit: WeightUnit) -> f64 {
    match unit {
        WeightUnit::Kg => value,
        WeightUnit::Lb => value / LB_PER_KG,
    }
}

pub fn unit_label(unit: WeightUnit) -> &'static str {
    match unit {
        WeightUnit::Kg => "kg",
        WeightUnit::Lb => "lb",
    }
}

/// "135 lb", "62.5 kg": a tenth at most, no trailing ".0".
pub fn weight(kg: f64, unit: WeightUnit) -> String {
    format!("{} {}", number(weight_value(kg, unit), 1), unit_label(unit))
}

pub fn number(v: f64, decimals: usize) -> String {
    let s = format!("{v:.decimals$}");
    if s.contains('.') {
        let s = s.trim_end_matches('0').trim_end_matches('.');
        // A hair under nothing is nothing.
        if s == "-0" { "0" } else { s }.to_string()
    } else if s == "-0" {
        "0".into()
    } else {
        s
    }
}

/// "1 set", "5 sets".
fn counted(n: usize, one: &str) -> String {
    format!("{n} {one}{}", if n == 1 { "" } else { "s" })
}

/// Thousands separated: 12,450.
pub fn grouped(v: f64) -> String {
    let n = v.round() as i64;
    let digits = n.abs().to_string();
    let mut out = String::new();
    for (i, c) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i) % 3 == 0 {
            out.push(',');
        }
        out.push(c);
    }
    if n < 0 {
        format!("-{out}")
    } else {
        out
    }
}

pub fn distance_value(m: f64, unit: DistanceUnit) -> f64 {
    match unit {
        DistanceUnit::Km => m / 1000.0,
        DistanceUnit::Mi => m / M_PER_MI,
    }
}

pub fn distance_label(unit: DistanceUnit) -> &'static str {
    match unit {
        DistanceUnit::Km => "km",
        DistanceUnit::Mi => "mi",
    }
}

pub fn distance(m: f64, unit: DistanceUnit) -> String {
    format!("{:.2} {}", distance_value(m, unit), distance_label(unit))
}

/// Minutes per km or mile, "8:45 /mi".
pub fn pace(m: f64, secs: f64, unit: DistanceUnit) -> String {
    let d = distance_value(m, unit);
    if d < 0.01 || secs <= 0.0 {
        return format!("–:–– /{}", distance_label(unit));
    }
    format!("{} /{}", duration(secs / d), distance_label(unit))
}

pub fn speed(m: f64, secs: f64, unit: DistanceUnit) -> String {
    if secs <= 0.0 {
        return speed_text(0.0, unit);
    }
    let per_h = distance_value(m, unit) / (secs / 3600.0);
    speed_text(per_h, unit)
}

/// A speed in km/h or mph: a decimal below 100 ("12.4 mph"), none above
/// ("471 mph"), so a plane's still fits beside the other numbers.
fn speed_text(per_h: f64, unit: DistanceUnit) -> String {
    let label = if unit == DistanceUnit::Km { "km/h" } else { "mph" };
    if per_h >= 99.95 {
        format!("{} {label}", grouped(per_h.round()))
    } else {
        format!("{per_h:.1} {label}")
    }
}

/// How fast it's going now, from metres a second.
pub fn speed_now(mps: f64, unit: DistanceUnit) -> String {
    let mps = if mps.is_finite() { mps.max(0.0) } else { 0.0 };
    speed_text(distance_value(mps * 3600.0, unit), unit)
}

/// The pace it's going at now, from metres a second: none while standing
/// about (slower than 0.5 m/s, a pace of over half an hour a mile).
pub fn pace_now(mps: f64, unit: DistanceUnit) -> String {
    if !mps.is_finite() || mps < 0.5 {
        return format!("–:–– /{}", distance_label(unit));
    }
    pace(mps * 3600.0, 3600.0, unit)
}

/// A reminder's days: "Every day", "Weekdays", "Weekends", or the days
/// themselves ("Mon, Wed, Fri"); 0 is Sunday.
pub fn reminder_days(days: &[u32]) -> String {
    let mut d: Vec<u32> = days.iter().copied().filter(|d| *d < 7).collect();
    d.sort_unstable();
    d.dedup();
    match d.as_slice() {
        [] | [0, 1, 2, 3, 4, 5, 6] => "Every day".into(),
        [1, 2, 3, 4, 5] => "Weekdays".into(),
        [0, 6] => "Weekends".into(),
        _ => {
            const NAMES: [&str; 7] = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
            // Monday first, Sunday last, as a week is read.
            let mut v: Vec<&str> = d.iter().filter(|x| **x != 0).map(|x| NAMES[*x as usize]).collect();
            if d.contains(&0) {
                v.push("Sun");
            }
            v.join(", ")
        }
    }
}

pub fn elevation(m: f64, unit: DistanceUnit) -> String {
    match unit {
        DistanceUnit::Km => format!("{} m", grouped(m.round())),
        DistanceUnit::Mi => format!("{} ft", grouped((m * 3.28084).round())),
    }
}

/// The short line under a workout in the history.
pub fn headline(w: &Workout, s: &Settings) -> String {
    match &w.heart {
        Some(h) => format!("{} · {:.0} bpm", activity_line(w, s), h.average),
        None => activity_line(w, s),
    }
}

fn activity_line(w: &Workout, s: &Settings) -> String {
    let dur = duration(w.duration_secs);
    match w.kind {
        WorkoutKind::Lifting => {
            let sets = w
                .lifting
                .as_ref()
                .map(|l| l.exercises.iter().flat_map(|e| &e.sets).filter(|s| s.done).count())
                .unwrap_or(0);
            let vol = weight_value(w.volume_kg(), s.weight_unit);
            format!("{dur} · {} · {} {}", counted(sets, "set"), grouped(vol), unit_label(s.weight_unit))
        }
        WorkoutKind::Walk
        | WorkoutKind::Run
        | WorkoutKind::Hike
        | WorkoutKind::Bike
        | WorkoutKind::StationaryBike
        | WorkoutKind::Boat
        | WorkoutKind::Drive
        | WorkoutKind::Plane => {
            match w.distance() {
                Some(d) if d > 0.0 => {
                    let rate = if w.kind.uses_speed() {
                        speed(d, w.gps.as_ref().map(|g| g.moving_secs).filter(|m| *m > 0.0).unwrap_or(w.duration_secs), s.distance_unit)
                    } else {
                        pace(d, w.gps.as_ref().map(|g| g.moving_secs).filter(|m| *m > 0.0).unwrap_or(w.duration_secs), s.distance_unit)
                    };
                    match w.steps() {
                        Some(n) => format!("{} · {dur} · {rate} · {} steps", distance(d, s.distance_unit), grouped(n as f64)),
                        None => format!("{} · {dur} · {rate}", distance(d, s.distance_unit)),
                    }
                }
                _ => match &w.timer {
                    Some(t) if t.mode == TimerMode::Program => format!("{dur} · {}", t.program_name),
                    _ => dur,
                },
            }
        }
        WorkoutKind::Meditation => dur,
        WorkoutKind::Breathing if w.breath.as_ref().is_some_and(|b| b.mode != BreathMode::Holds) => {
            let n = w.breath.as_ref().map(|b| b.cycles).unwrap_or(0);
            format!("{dur} · {}", counted(n as usize, "cycle"))
        }
        WorkoutKind::Breathing => {
            let rounds = w.breath.as_ref().map(|b| b.rounds.len()).unwrap_or(0);
            let best = w.breath.as_ref().map(|b| b.rounds.iter().map(|r| r.hold_secs).fold(0.0, f64::max)).unwrap_or(0.0);
            format!("{} · best hold {}", counted(rounds, "round"), duration(best))
        }
        WorkoutKind::NerveGlide => {
            let sets = w.nerve.as_ref().map(|n| n.sets_done()).unwrap_or(0);
            format!("{dur} · {}", counted(sets as usize, "set"))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats() {
        assert_eq!(duration(3733.0), "1:02:13");
        assert_eq!(duration(59.6), "1:00");
        assert_eq!(grouped(12450.0), "12,450");
        assert_eq!(grouped(999.0), "999");
        assert_eq!(elevation(10_668.0, DistanceUnit::Mi), "35,000 ft");
        assert_eq!(elevation(10_668.0, DistanceUnit::Km), "10,668 m");
        assert_eq!(weight(weight_from(135.0, WeightUnit::Lb), WeightUnit::Lb), "135 lb");
        assert_eq!(weight(62.5, WeightUnit::Kg), "62.5 kg");
        assert_eq!(pace(1609.344, 525.0, DistanceUnit::Mi), "8:45 /mi");
        assert_eq!(speed(1609.344 * 471.1, 3600.0, DistanceUnit::Mi), "471 mph");
        assert_eq!(speed(1609.344 * 12.44, 3600.0, DistanceUnit::Mi), "12.4 mph");
        assert_eq!(speed(1_250_000.0, 3600.0, DistanceUnit::Km), "1,250 km/h");
        assert_eq!(speed(500.0, 0.0, DistanceUnit::Mi), "0.0 mph");
        assert_eq!(number(-0.04, 1), "0");
        assert_eq!(number(-0.4, 0), "0");
        assert_eq!(number(-0.06, 1), "-0.1");
        assert_eq!(speed_now(240.0, DistanceUnit::Mi), "537 mph");
        assert_eq!(speed_now(5.0, DistanceUnit::Km), "18.0 km/h");
        assert_eq!(pace_now(1609.344 / 525.0, DistanceUnit::Mi), "8:45 /mi");
        assert_eq!(pace_now(0.2, DistanceUnit::Mi), "–:–– /mi");
        assert_eq!(reminder_days(&[]), "Every day");
        assert_eq!(reminder_days(&[5, 1, 2, 3, 4]), "Weekdays");
        assert_eq!(reminder_days(&[6, 0]), "Weekends");
        assert_eq!(reminder_days(&[0, 1, 3, 5]), "Mon, Wed, Fri, Sun");
    }
}
