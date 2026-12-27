//! The Graphs tab's front page: a card a measure, in groups, each with its
//! latest value, how it's changed and a small graph.

use crate::model::*;
use crate::sleep::SleepSession;
use crate::stats::{graph, GraphPoint, GraphQuery, Metric, ValueFormat};

const DAY: i64 = 86_400_000;
const WEEK: i64 = 7 * DAY;
/// More weeks than this are drawn a few to a bar, to fit a card.
const MOST_BARS: usize = 53;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum GraphGroup {
    Body,
    Strength,
    OnFoot,
    Bike,
    Mind,
    Everything,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GraphCard {
    pub group: GraphGroup,
    /// The graph it opens.
    pub metric: Metric,
    pub exercise_id: Option<String>,
    pub title: String,
    pub unit: String,
    pub format: ValueFormat,
    /// Its points are totals of seven days, the last seven days last; otherwise values as they were.
    pub weekly: bool,
    /// Oldest first; empty if there's nothing in the time asked for.
    pub points: Vec<GraphPoint>,
    /// The last point's value.
    pub latest: Option<f64>,
    /// Weekly: the last seven days against the average seven. Otherwise the last
    /// point against the first. None with a single point.
    pub change: Option<f64>,
}

#[derive(Clone, Copy, PartialEq)]
enum How {
    /// Each value as it is.
    Each,
    /// Seven days added up.
    Sum,
    /// How many in seven days.
    Count,
    /// The average of seven days, those without any left out.
    Mean,
}

/// Which seven days a time is in, counted back from now.
fn weeks_ago(now_ms: i64, t_ms: i64) -> usize {
    ((now_ms - t_ms).max(0) / WEEK) as usize
}

fn at_week(now_ms: i64, ago: usize) -> i64 {
    now_ms - ago as i64 * WEEK
}

/// `points` as `how` says, over `weeks` times seven days (None: from the first point on).
fn gather(points: &[GraphPoint], how: How, weeks: Option<usize>, now_ms: i64) -> Vec<GraphPoint> {
    let Some(first) = points.first() else { return vec![] };
    let began = weeks_ago(now_ms, first.t_ms) + 1;
    // The weeks before there was anything at all aren't zeros.
    let n = weeks.map_or(began, |w| w.min(began));
    let mut sums = vec![(0.0, 0usize); n];
    for p in points {
        if let Some(s) = sums.get_mut(weeks_ago(now_ms, p.t_ms)) {
            s.0 += p.value;
            s.1 += 1;
        }
    }
    if how != How::Mean && sums.iter().all(|s| s.1 == 0) {
        return vec![];
    }
    let mut out: Vec<GraphPoint> = sums
        .iter()
        .enumerate()
        .filter_map(|(ago, (sum, count))| {
            let value = match how {
                How::Count => *count as f64,
                How::Mean if *count == 0 => return None,
                How::Mean => sum / *count as f64,
                _ => *sum,
            };
            Some(GraphPoint { t_ms: at_week(now_ms, ago), value, workout_id: None })
        })
        .collect();
    out.reverse();
    out
}

/// Fewer bars for the same time: a few weeks averaged into each, the last seven days left as they are.
fn thinned(points: Vec<GraphPoint>) -> Vec<GraphPoint> {
    if points.len() <= MOST_BARS {
        return points;
    }
    let (last, rest) = points.split_last().unwrap();
    let each = rest.len().div_ceil(MOST_BARS - 1);
    let mut out: Vec<GraphPoint> = rest
        .rchunks(each)
        .rev()
        .map(|c| GraphPoint {
            t_ms: c.last().unwrap().t_ms,
            value: c.iter().map(|p| p.value).sum::<f64>() / c.len() as f64,
            workout_id: None,
        })
        .collect();
    out.push(last.clone());
    out
}

/// The exercise done most often since then (or ever, if none was).
fn main_exercise(db: &Database, since: i64) -> Option<(String, String)> {
    let most = |from: i64| {
        let mut counts: Vec<(&str, &str, usize, i64)> = vec![];
        for w in db.workouts.iter().filter(|w| w.started_at_ms >= from) {
            for e in w.lifting.iter().flat_map(|l| &l.exercises) {
                // Without a weight there's no one-rep max to show.
                if !e.sets.iter().any(|s| s.done && s.reps > 0 && s.weight_kg > 0.0) {
                    continue;
                }
                let Some(x) = db.exercises.iter().find(|x| x.id == e.exercise_id) else { continue };
                match counts.iter_mut().find(|c| c.0 == x.id) {
                    Some(c) => {
                        c.2 += 1;
                        c.3 = c.3.max(w.started_at_ms);
                    }
                    None => counts.push((&x.id, &x.name, 1, w.started_at_ms)),
                }
            }
        }
        counts.into_iter().max_by_key(|c| (c.2, c.3)).map(|c| (c.0.to_string(), c.1.to_string()))
    };
    most(since).or_else(|| most(i64::MIN))
}

/// The cards for the last `days` (None: all time), up to `now_ms`. A group
/// comes once any of its cards has ever had something to show.
pub fn cards(db: &Database, sleep: &[SleepSession], steps: &[DaySteps], days: Option<u32>, now_ms: i64) -> Vec<GraphCard> {
    use GraphGroup::*;
    use WorkoutKind::*;
    let since = days.map_or(i64::MIN, |d| now_ms - d as i64 * DAY);
    let weeks = days.map(|d| (d as usize / 7).max(1));
    let foot = vec![Walk, Run, Hike];
    let bike = vec![WorkoutKind::Bike, StationaryBike];
    let main = main_exercise(db, since);
    let exercise = main.as_ref().map_or("Estimated 1RM", |m| m.1.as_str());

    let wanted: Vec<(GraphGroup, Metric, &str, Vec<WorkoutKind>, How)> = vec![
        (Body, Metric::BodyWeight, "Body weight", vec![], How::Each),
        (Body, Metric::SleepDuration, "Asleep a night", vec![], How::Mean),
        (Body, Metric::DailySteps, "Steps a day", vec![], How::Mean),
        (Strength, Metric::ExerciseOneRepMax, exercise, vec![], How::Each),
        (Strength, Metric::LiftingVolume, "Lifted, 7 days", vec![], How::Sum),
        (OnFoot, Metric::Distance, "Distance, 7 days", foot.clone(), How::Sum),
        (OnFoot, Metric::Pace, "Pace", foot, How::Each),
        (GraphGroup::Bike, Metric::Distance, "Distance, 7 days", bike.clone(), How::Sum),
        (GraphGroup::Bike, Metric::Speed, "Average speed", bike, How::Each),
        (Mind, Metric::BreathMaxHold, "Longest breath hold", vec![], How::Each),
        (Mind, Metric::MeditationMinutes, "Meditation, 7 days", vec![], How::Sum),
        (Everything, Metric::WorkoutsPerWeek, "Activities, 7 days", vec![], How::Count),
        (Everything, Metric::MinutesPerWeek, "Active, 7 days", vec![], How::Sum),
        (Everything, Metric::HeartRate, "Average heart rate", vec![], How::Each),
    ];
    let mut known: Vec<GraphGroup> = vec![];
    let mut out: Vec<GraphCard> = vec![];
    for (group, metric, title, kinds, how) in wanted {
        // The graphs of these count by the calendar's weeks: here, from each activity's own time.
        let from = if matches!(metric, Metric::WorkoutsPerWeek | Metric::MinutesPerWeek) { Metric::Duration } else { metric };
        let exercise_id = if metric == Metric::ExerciseOneRepMax { main.as_ref().map(|m| m.0.clone()) } else { None };
        let mut s = graph(db, sleep, steps, &GraphQuery { metric: from, exercise_id: exercise_id.clone(), kinds, since_ms: None, utc_offset_min: 0 });
        // Only a watch gives these: no empty cards for those without one.
        if matches!(metric, Metric::DailySteps | Metric::HeartRate) && s.points.is_empty() {
            continue;
        }
        if metric == Metric::DailySteps {
            // Today isn't over: it would pull the average down.
            s.points.retain(|p| p.t_ms + DAY <= now_ms);
        }
        if !s.points.is_empty() && !known.contains(&group) {
            known.push(group);
        }
        let points = match how {
            How::Each => s.points.into_iter().filter(|p| p.t_ms >= since).collect(),
            _ => gather(&s.points, how, weeks, now_ms),
        };
        let weekly = matches!(how, How::Sum | How::Count);
        let latest = points.last().map(|p| p.value);
        let change = latest.filter(|_| points.len() > 1).map(|l| {
            l - if weekly { points.iter().map(|p| p.value).sum::<f64>() / points.len() as f64 } else { points[0].value }
        });
        out.push(GraphCard {
            group,
            metric,
            exercise_id,
            title: title.to_string(),
            unit: match metric {
                Metric::ExerciseOneRepMax => format!("{} 1RM", s.unit),
                Metric::WorkoutsPerWeek => String::new(),
                _ => s.unit,
            },
            format: s.format,
            weekly,
            points: if weekly { thinned(points) } else { points },
            latest,
            change,
        });
    }
    out.retain(|c| known.contains(&c.group));
    out
}
