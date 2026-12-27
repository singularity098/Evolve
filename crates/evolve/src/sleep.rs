//! Sleep, as a watch recorded it and Android's Health Connect passed it on:
//! which sessions are kept, the nights made of them, their scores, and the
//! Graphs tab's sleep series.

use serde::{Deserialize, Serialize};

use crate::stats::{GraphPoint, GraphSeries, Metric, ValueFormat};

const MIN: i64 = 60_000;
const DAY: i64 = 86_400_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum SleepStageKind {
    Awake,
    Light,
    Deep,
    Rem,
    /// Asleep, but the watch didn't say how deeply.
    Asleep,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct SleepStage {
    pub kind: SleepStageKind,
    pub from_ms: i64,
    pub to_ms: i64,
}

/// One stretch of sleep as recorded: what `sleep.json` and an export hold.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct SleepSession {
    /// Health Connect's id for it.
    pub id: String,
    /// The app that recorded it (its package name).
    pub source: String,
    pub started_at_ms: i64,
    pub ended_at_ms: i64,
    /// Minutes east of UTC where it was slept.
    pub utc_offset_min: i32,
    /// In order; empty if the watch only gave the times.
    pub stages: Vec<SleepStage>,
    /// Beats a minute while asleep.
    pub average_heart_rate: Option<f64>,
    pub lowest_heart_rate: Option<f64>,
    /// Average blood oxygen, percent.
    pub blood_oxygen: Option<f64>,
    /// Average breaths a minute.
    pub breathing_rate: Option<f64>,
}

/// One part of a [SleepScore].
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepScorePart {
    pub name: String,
    /// What it was: "7h 32m", "18% of sleep".
    pub detail: String,
    /// How good it was, 0 to 1.
    pub fraction: f64,
    /// Its share of the score, in points out of 100 (the parts known make up 100).
    pub points: f64,
    pub max_points: f64,
}

/// Evolve's own score for a night, out of 100. OnePlus doesn't publish how
/// OHealth's is worked out; this one weighs the same things it says it looks
/// at. It's a guide, not a medical measure.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepScore {
    pub total: u32,
    pub label: String,
    pub parts: Vec<SleepScorePart>,
}

/// A night (or a nap) and everything worked out from it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepNight {
    pub id: String,
    pub started_at_ms: i64,
    pub ended_at_ms: i64,
    pub utc_offset_min: i32,
    pub stages: Vec<SleepStage>,
    /// Slept in the day, or besides that day's longer sleep: not scored or graphed.
    pub nap: bool,
    pub in_bed_secs: f64,
    pub asleep_secs: f64,
    /// These are None when the watch didn't give stages. Awake counts a long
    /// time up between two sleeps too, which `in_bed_secs` leaves out.
    pub awake_secs: Option<f64>,
    pub light_secs: Option<f64>,
    pub deep_secs: Option<f64>,
    pub rem_secs: Option<f64>,
    /// Times awake a minute or more between falling asleep and getting up.
    pub awakenings: Option<u32>,
    /// Percent of the time in bed spent asleep.
    pub efficiency: Option<f64>,
    pub average_heart_rate: Option<f64>,
    pub lowest_heart_rate: Option<f64>,
    pub blood_oxygen: Option<f64>,
    pub breathing_rate: Option<f64>,
    /// None for naps.
    pub score: Option<SleepScore>,
    /// Awake between falling asleep and the last waking, for the score.
    pub awake_after_sleep_secs: Option<f64>,
}

/// The nights of a week, month or year, averaged (naps left out).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepAverage {
    pub nights: u32,
    /// None without nights.
    pub asleep_secs: Option<f64>,
    pub score: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepAverages {
    pub week: SleepAverage,
    pub month: SleepAverage,
    pub year: SleepAverage,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SleepSpan {
    /// From Sunday.
    Week,
    Month,
    Year,
}

/// One week, month or year of nights, averaged a night (naps left out).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SleepPeriod {
    /// Its first day, in days since 1970-01-01.
    pub first_day: i64,
    pub nights: u32,
    /// The latest night in it.
    pub last_night_id: String,
    pub asleep_secs: f64,
    pub score: Option<f64>,
    /// The stages, over the nights that have them (None if none do). Sleep of
    /// unknown depth counts as light, so these three add up to a night's sleep.
    pub deep_secs: Option<f64>,
    pub light_secs: Option<f64>,
    pub rem_secs: Option<f64>,
    pub awake_secs: Option<f64>,
}

impl SleepSession {
    /// Its stages in order, inside its times and not overlapping.
    fn tidy(mut self) -> Self {
        self.stages.sort_by_key(|s| s.from_ms);
        let mut at = self.started_at_ms;
        let mut out: Vec<SleepStage> = vec![];
        for s in &self.stages {
            let (from, to) = (s.from_ms.max(at), s.to_ms.min(self.ended_at_ms));
            if to <= from {
                continue;
            }
            at = to;
            match out.last_mut() {
                Some(l) if l.kind == s.kind && l.to_ms == from => l.to_ms = to,
                _ => out.push(SleepStage { kind: s.kind, from_ms: from, to_ms: to }),
            }
        }
        self.stages = out;
        self
    }

    fn overlaps(&self, o: &SleepSession) -> bool {
        let shared = self.ended_at_ms.min(o.ended_at_ms) - self.started_at_ms.max(o.started_at_ms);
        let shorter = (self.ended_at_ms - self.started_at_ms).min(o.ended_at_ms - o.started_at_ms);
        shared * 2 > shorter
    }

    /// Two records of one sleep.
    pub fn same_sleep(&self, o: &SleepSession) -> bool {
        self.id == o.id || self.overlaps(o)
    }

    /// Which of two records of the same sleep says more: the one with stages, then the longer.
    fn says_more_than(&self, o: &SleepSession) -> bool {
        let rank = |s: &SleepSession| {
            let staged = s.stages.iter().any(|x| matches!(x.kind, SleepStageKind::Deep | SleepStageKind::Rem | SleepStageKind::Light));
            (staged, s.ended_at_ms - s.started_at_ms)
        };
        rank(self) > rank(o)
    }
}

/// Takes in sessions as they are now in Health Connect; how many were new or
/// changed. The same sleep can come again (the watch's app revises a night,
/// under a new id too) or from two apps, so sessions that overlap are one
/// sleep: a later copy from the same app replaces the one here, and between
/// apps the one that says more is kept.
pub fn merge(have: &mut Vec<SleepSession>, incoming: Vec<SleepSession>) -> u32 {
    let mut fresh: Vec<String> = vec![];
    let mut changed = 0;
    for s in incoming {
        let mut s = s.tidy();
        if s.ended_at_ms <= s.started_at_ms {
            continue;
        }
        let clash: Vec<usize> = (0..have.len()).filter(|&i| have[i].same_sleep(&s)).collect();
        let wins = clash.iter().all(|&i| {
            let h = &have[i];
            h.id == s.id || (h.source == s.source && !fresh.contains(&h.id)) || s.says_more_than(h)
        });
        if !wins {
            continue;
        }
        // The heart rate and the rest aren't read again for older nights.
        for h in clash.iter().map(|&i| &have[i]).filter(|h| h.source == s.source) {
            s.average_heart_rate = s.average_heart_rate.or(h.average_heart_rate);
            s.lowest_heart_rate = s.lowest_heart_rate.or(h.lowest_heart_rate);
            s.blood_oxygen = s.blood_oxygen.or(h.blood_oxygen);
            s.breathing_rate = s.breathing_rate.or(h.breathing_rate);
        }
        fresh.push(s.id.clone());
        if clash.len() == 1 && have[clash[0]] == s {
            continue;
        }
        for &i in clash.iter().rev() {
            have.remove(i);
        }
        have.push(s);
        changed += 1;
    }
    have.sort_by_key(|s| s.started_at_ms);
    changed
}

/// Up for less than this, then asleep again: one night, not two.
const SAME_NIGHT_GAP: i64 = 60 * MIN;
/// Up for longer, but back to sleep the same morning: still that night (see [back_to_sleep]).
const LONGEST_BREAK: i64 = 5 * 60 * MIN;
/// Slept at least this long before a long break; less is a doze before bed, not a night begun.
const NIGHT_BEGUN: i64 = 120 * MIN;

/// Whether `next` carries on the night of `parts` after a long time up: woken
/// after 10 pm, and asleep again before noon.
fn back_to_sleep(parts: &[SleepSession], next: &SleepSession) -> bool {
    let woke = parts[parts.len() - 1].ended_at_ms;
    let at_night = |t: i64| (clock_min(t, next.utc_offset_min) - 22.0 * 60.0).rem_euclid(1440.0) < 14.0 * 60.0;
    next.started_at_ms - woke <= LONGEST_BREAK
        && parts.iter().map(|p| p.ended_at_ms - p.started_at_ms).sum::<i64>() >= NIGHT_BEGUN
        && at_night(woke)
        && at_night(next.started_at_ms)
}

/// Sessions of one night (in order, by the same app), as one.
fn join(parts: &[SleepSession]) -> SleepSession {
    let mut s = parts[0].clone();
    let len = |x: &SleepSession| (x.ended_at_ms - x.started_at_ms) as f64;
    let average = |f: &dyn Fn(&SleepSession) -> Option<f64>| {
        let (sum, over) = parts.iter().filter_map(|p| f(p).map(|v| (v * len(p), len(p)))).fold((0.0, 0.0), |a, b| (a.0 + b.0, a.1 + b.1));
        (over > 0.0).then(|| sum / over)
    };
    s.average_heart_rate = average(&|p| p.average_heart_rate);
    s.blood_oxygen = average(&|p| p.blood_oxygen);
    s.breathing_rate = average(&|p| p.breathing_rate);
    s.lowest_heart_rate = parts.iter().filter_map(|p| p.lowest_heart_rate).reduce(f64::min);
    // A part without stages was slept all through, as far as anyone knows.
    let staged = |p: &SleepSession| {
        if p.stages.is_empty() {
            vec![SleepStage { kind: SleepStageKind::Asleep, from_ms: p.started_at_ms, to_ms: p.ended_at_ms }]
        } else {
            p.stages.clone()
        }
    };
    if parts.len() > 1 {
        s.stages = staged(&parts[0]);
    }
    for p in &parts[1..] {
        if p.started_at_ms > s.ended_at_ms {
            s.stages.push(SleepStage { kind: SleepStageKind::Awake, from_ms: s.ended_at_ms, to_ms: p.started_at_ms });
        }
        s.stages.extend(staged(p));
        s.ended_at_ms = s.ended_at_ms.max(p.ended_at_ms);
    }
    s.tidy()
}

/// The local time of day, in minutes after midnight.
fn clock_min(t_ms: i64, utc_offset_min: i32) -> f64 {
    (t_ms + utc_offset_min as i64 * MIN).rem_euclid(DAY) as f64 / MIN as f64
}

/// The day a night belongs to: the one it was woken up from on.
fn wake_day(n: &SleepNight) -> i64 {
    (n.ended_at_ms + n.utc_offset_min as i64 * MIN).div_euclid(DAY)
}

/// The night made of `parts` (see [join]).
fn night(parts: &[SleepSession]) -> SleepNight {
    use SleepStageKind::*;
    let s = join(parts);
    let span = (s.ended_at_ms - s.started_at_ms) as f64 / 1000.0;
    // A long break was spent up: awake, but not in bed.
    let up = parts.windows(2).map(|w| w[1].started_at_ms - w[0].ended_at_ms).filter(|g| *g > SAME_NIGHT_GAP).sum::<i64>() as f64 / 1000.0;
    let in_bed = span - up;
    let total = |k: SleepStageKind| s.stages.iter().filter(|x| x.kind == k).map(|x| x.to_ms - x.from_ms).sum::<i64>() as f64 / 1000.0;
    let (light, deep, rem, plain) = (total(Light), total(Deep), total(Rem), total(Asleep));
    let slept = light + deep + rem + plain;
    // Stages that never say asleep say nothing.
    let known = slept > 0.0;
    let split = known && light + deep + rem > 0.0;
    let asleep = if known { slept } else { in_bed };
    let sleeping: Vec<&SleepStage> = s.stages.iter().filter(|x| x.kind != Awake).collect();
    // Awake is what's between the stretches asleep, whether the watch marked it or left a gap.
    let gaps: Vec<i64> = sleeping.windows(2).map(|w| w[1].from_ms - w[0].to_ms).filter(|g| *g > 0).collect();
    // Only a watch that gives stages (or marks waking) knows about waking at all.
    let wakes = known && (split || s.stages.iter().any(|x| x.kind == Awake) || !gaps.is_empty());
    SleepNight {
        nap: false,
        in_bed_secs: in_bed,
        asleep_secs: asleep,
        awake_secs: wakes.then_some(span - asleep),
        light_secs: split.then_some(light),
        deep_secs: split.then_some(deep),
        rem_secs: split.then_some(rem),
        awakenings: wakes.then(|| gaps.iter().filter(|g| **g >= MIN).count() as u32),
        efficiency: wakes.then(|| 100.0 * asleep / in_bed),
        awake_after_sleep_secs: wakes.then(|| gaps.iter().sum::<i64>() as f64 / 1000.0),
        average_heart_rate: s.average_heart_rate,
        lowest_heart_rate: s.lowest_heart_rate,
        blood_oxygen: s.blood_oxygen,
        breathing_rate: s.breathing_rate,
        score: None,
        id: s.id,
        started_at_ms: s.started_at_ms,
        ended_at_ms: s.ended_at_ms,
        utc_offset_min: s.utc_offset_min,
        stages: s.stages,
    }
}

/// Every night and nap, oldest first, scored against `goal_min` of sleep.
pub fn nights(sessions: &[SleepSession], goal_min: u32) -> Vec<SleepNight> {
    let mut groups: Vec<Vec<SleepSession>> = vec![];
    for s in sessions {
        match groups.last_mut() {
            Some(g)
                if g[0].source == s.source
                    && (s.started_at_ms - g.last().unwrap().ended_at_ms <= SAME_NIGHT_GAP || back_to_sleep(g, s)) =>
            {
                g.push(s.clone())
            }
            _ => groups.push(vec![s.clone()]),
        }
    }
    let mut out: Vec<SleepNight> = groups.iter().map(|g| night(g)).collect();
    for i in 0..out.len() {
        let n = &out[i];
        let day = wake_day(n);
        // Its neighbours are enough: a day hasn't room for more sleeps than that.
        let longer = (i.saturating_sub(12)..(i + 13).min(out.len()))
            .map(|j| (j, &out[j]))
            .any(|(j, o)| j != i && wake_day(o) == day && (o.asleep_secs, i) > (n.asleep_secs, j));
        let bedtime = clock_min(n.started_at_ms, n.utc_offset_min);
        let short_in_the_day = n.asleep_secs < 3.0 * 3600.0 && (9.0 * 60.0..20.0 * 60.0).contains(&bedtime);
        out[i].nap = longer || short_in_the_day;
    }
    for i in 0..out.len() {
        if !out[i].nap {
            let score = score(&out[i], &out[..i], goal_min);
            out[i].score = Some(score);
        }
    }
    out
}

fn mean(v: impl Iterator<Item = f64>) -> Option<f64> {
    let (sum, n) = v.fold((0.0, 0u32), |(sum, n), x| (sum + x, n + 1));
    (n > 0).then(|| sum / n as f64)
}

/// The Sunday on or before a day. 1970-01-01 was a Thursday.
fn sunday_of(day: i64) -> i64 {
    day - (day + 4).rem_euclid(7)
}

/// The weeks, months or years that have nights, averaged, oldest first. A
/// night counts on the day it was woken up from.
pub fn periods(nights: &[SleepNight], span: SleepSpan) -> Vec<SleepPeriod> {
    let first_day = |day: i64| {
        let (_, m, d) = crate::geo::civil_from_days(day);
        let month = day - (d as i64 - 1);
        match span {
            SleepSpan::Week => sunday_of(day),
            SleepSpan::Month => month,
            // Back a month at a time, to January's first.
            SleepSpan::Year => (1..m).fold(month, |at, _| at - crate::geo::civil_from_days(at - 1).2 as i64),
        }
    };
    let mut by_period: std::collections::BTreeMap<i64, Vec<&SleepNight>> = Default::default();
    for n in nights.iter().filter(|n| !n.nap) {
        by_period.entry(first_day(wake_day(n))).or_default().push(n);
    }
    by_period
        .into_iter()
        .filter_map(|(first_day, these)| {
            let staged = || these.iter().filter_map(|n| Some((n.asleep_secs, n.deep_secs?, n.rem_secs?)));
            Some(SleepPeriod {
                first_day,
                nights: these.len() as u32,
                last_night_id: these.iter().max_by_key(|n| n.ended_at_ms)?.id.clone(),
                asleep_secs: mean(these.iter().map(|n| n.asleep_secs))?,
                score: mean(these.iter().filter_map(|n| n.score.as_ref()).map(|s| s.total as f64)),
                deep_secs: mean(staged().map(|s| s.1)),
                light_secs: mean(staged().map(|(asleep, deep, rem)| asleep - deep - rem)),
                rem_secs: mean(staged().map(|s| s.2)),
                awake_secs: mean(these.iter().filter_map(|n| n.awake_secs)),
            })
        })
        .collect()
}

/// Averages of the week (from Sunday), month and year that `now_ms` is in. A
/// night counts on the day it was woken up from.
pub fn averages(nights: &[SleepNight], now_ms: i64, utc_offset_min: i32) -> SleepAverages {
    let today = (now_ms + utc_offset_min as i64 * MIN).div_euclid(DAY);
    let (y, m, _) = crate::geo::civil_from_days(today);
    let sunday = sunday_of(today);
    let of = |inside: &dyn Fn(i64) -> bool| {
        let these: Vec<&SleepNight> = nights.iter().filter(|n| !n.nap && wake_day(n) <= today && inside(wake_day(n))).collect();
        SleepAverage {
            nights: these.len() as u32,
            asleep_secs: mean(these.iter().map(|n| n.asleep_secs)),
            score: mean(these.iter().filter_map(|n| n.score.as_ref()).map(|s| s.total as f64)),
        }
    };
    SleepAverages {
        week: of(&|d| d >= sunday),
        month: of(&|d| { let c = crate::geo::civil_from_days(d); (c.0, c.1) == (y, m) }),
        year: of(&|d| crate::geo::civil_from_days(d).0 == y),
    }
}

/// How far `v` is from `bad` (0) to `good` (1), either way round.
fn ramp(v: f64, bad: f64, good: f64) -> f64 {
    ((v - bad) / (good - bad)).clamp(0.0, 1.0)
}

/// The nights before that a night is compared with: up to 14, in the last three weeks.
const USUAL_NIGHTS: usize = 14;
const USUAL_DAYS: i64 = 21;
/// Fewer nights than this isn't a habit yet.
const USUAL_AT_LEAST: usize = 3;

// What each part is worth, of 100. OHealth's scores run strict (a night others call
// excellent can be in the 70s there), so full marks here take a really good night:
// these and the ramps in [score] are what to tune against real OHealth scores.
const DURATION_POINTS: f64 = 35.0;
const DEEP_POINTS: f64 = 20.0;
const REM_POINTS: f64 = 15.0;
const UNBROKEN_POINTS: f64 = 15.0;
const REGULAR_POINTS: f64 = 10.0;
const HEART_POINTS: f64 = 5.0;

/// One time awake as long as this is pointed out in the score.
const LONG_WAKE_SECS: f64 = 45.0 * 60.0;

/// The longest time awake between falling asleep and the last waking.
fn longest_wake_secs(n: &SleepNight) -> f64 {
    let asleep: Vec<&SleepStage> = n.stages.iter().filter(|s| s.kind != SleepStageKind::Awake).collect();
    asleep.windows(2).map(|w| w[1].from_ms - w[0].to_ms).max().unwrap_or(0) as f64 / 1000.0
}

fn score(n: &SleepNight, before: &[SleepNight], goal_min: u32) -> SleepScore {
    let usual: Vec<&SleepNight> = before
        .iter()
        .rev()
        .filter(|b| !b.nap && n.started_at_ms - b.started_at_ms <= USUAL_DAYS * DAY)
        .take(USUAL_NIGHTS)
        .collect();
    // Name, detail, how good, and what it's worth.
    let mut parts: Vec<(&str, String, f64, f64)> = vec![];

    let ratio = n.asleep_secs / 60.0 / goal_min.max(1) as f64;
    // Full marks at the goal; far too long costs a little too.
    let duration = if ratio > 1.25 { 1.0 - 0.3 * ramp(ratio, 1.25, 1.6) } else { ramp(ratio, 0.5, 1.0) };
    parts.push(("Time asleep", crate::format::hours_minutes(n.asleep_secs), duration, DURATION_POINTS));

    let share = |secs: f64| 100.0 * secs / n.asleep_secs.max(1.0);
    if let Some(deep) = n.deep_secs.map(share) {
        parts.push(("Deep sleep", format!("{deep:.0}% of sleep"), ramp(deep, 5.0, 25.0), DEEP_POINTS));
    }
    // Some watches give light and deep only: no REM at all then isn't held against the night.
    if let Some(rem) = n.rem_secs.filter(|r| *r > 0.0).map(share) {
        parts.push(("REM sleep", format!("{rem:.0}% of sleep"), ramp(rem, 5.0, 25.0), REM_POINTS));
    }
    if let (Some(awake), Some(times)) = (n.awake_after_sleep_secs, n.awakenings) {
        let longest = longest_wake_secs(n);
        // One long time awake breaks a night however few the wakings: an hour leaves nothing.
        let f = (0.65 * ramp(awake / 60.0, 60.0, 5.0) + 0.35 * ramp(times as f64, 8.0, 0.0)) * ramp(longest / 60.0, 60.0, 30.0);
        let time = |secs: f64| if secs < 3600.0 { format!("{:.0} min", secs / 60.0) } else { crate::format::hours_minutes(secs) };
        let detail = match times {
            0 => "slept through".to_string(),
            1 if longest >= LONG_WAKE_SECS => format!("long wake: {}", time(longest)),
            1 => format!("woke once, {}", time(awake)),
            _ if longest >= LONG_WAKE_SECS => format!("long wake: {} (woke {times} times, {} in all)", time(longest), time(awake)),
            _ => format!("woke {times} times, {}", time(awake)),
        };
        parts.push(("Unbroken sleep", detail, f, UNBROKEN_POINTS));
    }
    if usual.len() >= USUAL_AT_LEAST {
        let bed = clock_min(n.started_at_ms, n.utc_offset_min);
        // Later (+) or earlier (−) than each, the short way round the clock.
        let later = usual
            .iter()
            .map(|b| (bed - clock_min(b.started_at_ms, b.utc_offset_min) + 720.0).rem_euclid(1440.0) - 720.0)
            .sum::<f64>()
            / usual.len() as f64;
        let detail = if later.abs() < 10.0 {
            "your usual bedtime".to_string()
        } else {
            let by = crate::format::hours_minutes(later.abs() * 60.0);
            format!("{by} {} than usual", if later > 0.0 { "later" } else { "earlier" })
        };
        parts.push(("Regular bedtime", detail, ramp(later.abs(), 120.0, 15.0), REGULAR_POINTS));
    }
    let hearts: Vec<f64> = usual.iter().filter_map(|b| b.average_heart_rate).collect();
    if let (Some(hr), true) = (n.average_heart_rate, hearts.len() >= USUAL_AT_LEAST) {
        let mean = hearts.iter().sum::<f64>() / hearts.len() as f64;
        parts.push(("Heart rate", format!("{hr:.0} bpm, usually {mean:.0}"), ramp(hr / mean, 1.15, 1.0), HEART_POINTS));
    }

    // What isn't known is left out, and the rest make up the 100.
    let worth: f64 = parts.iter().map(|p| p.3).sum();
    let parts: Vec<SleepScorePart> = parts
        .into_iter()
        .map(|(name, detail, fraction, weight)| {
            let max_points = 100.0 * weight / worth;
            SleepScorePart { name: name.into(), detail, fraction, points: fraction * max_points, max_points }
        })
        .collect();
    let total = parts.iter().map(|p| p.points).sum::<f64>().round() as u32;
    let label = match total {
        85.. => "Excellent",
        70..=84 => "Good",
        55..=69 => "Fair",
        _ => "Poor",
    };
    SleepScore { total, label: label.into(), parts }
}

/// A sleep metric's series: a point a night, at the time of waking.
pub fn graph(sessions: &[SleepSession], goal_min: u32, metric: Metric, since_ms: i64) -> GraphSeries {
    use ValueFormat::*;
    type Value = fn(&SleepNight) -> Option<f64>;
    let (title, unit, format, value): (&str, &str, ValueFormat, Value) = match metric {
        Metric::SleepScore => ("Sleep score", "", Number, |n| n.score.as_ref().map(|s| s.total as f64)),
        Metric::SleepInBed => ("Time in bed", "", HoursMinutes, |n| Some(n.in_bed_secs)),
        Metric::SleepDeep => ("Deep sleep", "", HoursMinutes, |n| n.deep_secs),
        Metric::SleepRem => ("REM sleep", "", HoursMinutes, |n| n.rem_secs),
        Metric::SleepLight => ("Light sleep", "", HoursMinutes, |n| n.light_secs),
        Metric::SleepAwake => ("Time awake", "", HoursMinutes, |n| n.awake_secs),
        Metric::SleepAwakenings => ("Times woken", "times", Number, |n| n.awakenings.map(|a| a as f64)),
        Metric::SleepEfficiency => ("Sleep efficiency", "%", Number, |n| n.efficiency),
        // Counted on past midnight, from noon to noon, so 11 pm and 1 am are two hours apart.
        Metric::SleepBedtime => ("Bedtime", "", Clock, |n| {
            Some((clock_min(n.started_at_ms, n.utc_offset_min) - 720.0).rem_euclid(1440.0) + 720.0)
        }),
        Metric::SleepWakeTime => ("Wake time", "", Clock, |n| Some(clock_min(n.ended_at_ms, n.utc_offset_min))),
        Metric::SleepHeartRate => ("Average heart rate asleep", "bpm", Number, |n| n.average_heart_rate),
        Metric::SleepLowestHeartRate => ("Lowest heart rate asleep", "bpm", Number, |n| n.lowest_heart_rate),
        Metric::SleepBloodOxygen => ("Blood oxygen asleep", "%", Number, |n| n.blood_oxygen),
        Metric::SleepBreathingRate => ("Breathing rate asleep", "breaths/min", Number, |n| n.breathing_rate),
        _ => ("Time asleep", "", HoursMinutes, |n| Some(n.asleep_secs)),
    };
    let points = nights(sessions, goal_min)
        .iter()
        .filter(|n| !n.nap && n.ended_at_ms >= since_ms)
        .filter_map(|n| value(n).map(|v| GraphPoint { t_ms: n.ended_at_ms, value: v, workout_id: None }))
        .collect();
    GraphSeries { title: title.into(), unit: unit.into(), format, averaged: true, points }
}
