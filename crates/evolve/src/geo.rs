//! Distances on the Earth, and GPX for tracks.

use crate::model::TrackPoint;

const EARTH_RADIUS_M: f64 = 6_371_008.8;

pub fn haversine_m(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    let (p1, p2) = (lat1.to_radians(), lat2.to_radians());
    let dp = p2 - p1;
    let dl = (lon2 - lon1).to_radians();
    let a = (dp / 2.0).sin().powi(2) + p1.cos() * p2.cos() * (dl / 2.0).sin().powi(2);
    // Rounding can take it past 1 for places opposite each other, where there'd be no arcsine.
    2.0 * EARTH_RADIUS_M * a.sqrt().min(1.0).asin()
}

/// The track's length, segments not joined across pauses.
pub fn track_length_m(track: &[TrackPoint]) -> f64 {
    track
        .windows(2)
        .filter(|w| w[0].seg == w[1].seg)
        .map(|w| haversine_m(w[0].lat, w[0].lon, w[1].lat, w[1].lon))
        .sum()
}

/// Metres east and north of (lat0, lon0): flat enough over a track's few
/// kilometres to measure how far a point is off a line.
fn local_xy(lat0: f64, lon0: f64, lat: f64, lon: f64) -> (f64, f64) {
    let k = EARTH_RADIUS_M * std::f64::consts::PI / 180.0;
    // The short way round: 179.9° to -179.9° is a step east, not a trip round the world.
    let dlon = (lon - lon0 + 540.0).rem_euclid(360.0) - 180.0;
    (dlon * k * lat0.to_radians().cos(), (lat - lat0) * k)
}

/// How far `p` is from the line from `a` to `b` (from the nearer end if it's
/// beyond one), in metres.
fn off_line_m(a: &TrackPoint, b: &TrackPoint, p: &TrackPoint) -> f64 {
    let (bx, by) = local_xy(a.lat, a.lon, b.lat, b.lon);
    let (px, py) = local_xy(a.lat, a.lon, p.lat, p.lon);
    let len2 = bx * bx + by * by;
    let t = if len2 > 0.0 { ((px * bx + py * by) / len2).clamp(0.0, 1.0) } else { 0.0 };
    ((px - t * bx).powi(2) + (py - t * by).powi(2)).sqrt()
}

/// The track with fewer points: those that keep it within `tolerance_m` of
/// where it went (Douglas–Peucker, a segment at a time, each segment's
/// first and last point always kept). Straight stretches lose nearly all
/// their points, bends keep theirs. The first and last point of each stop
/// (see [stops]) are kept too, so a stop on a straight stretch still shows
/// how long it lasted. 0 keeps every point.
pub fn simplify(track: &[TrackPoint], tolerance_m: f64) -> Vec<TrackPoint> {
    if tolerance_m <= 0.0 || track.len() < 3 {
        return track.to_vec();
    }
    let mut keep = vec![false; track.len()];
    for (a, b) in stops(track, STOP_RADIUS_M, STOP_MIN_MS) {
        keep[a] = true;
        keep[b] = true;
    }
    let mut start = 0;
    while start < track.len() {
        let mut end = start;
        while end + 1 < track.len() && track[end + 1].seg == track[start].seg {
            end += 1;
        }
        keep[start] = true;
        keep[end] = true;
        // Between the points that must stay, the bends are found.
        let anchors: Vec<usize> = (start..=end).filter(|&i| keep[i]).collect();
        let mut stack: Vec<(usize, usize)> = anchors.windows(2).map(|w| (w[0], w[1])).collect();
        while let Some((a, b)) = stack.pop() {
            if b <= a + 1 {
                continue;
            }
            let (mut far, mut far_d) = (a, -1.0);
            for i in a + 1..b {
                let d = off_line_m(&track[a], &track[b], &track[i]);
                if d > far_d {
                    far = i;
                    far_d = d;
                }
            }
            if far_d > tolerance_m {
                keep[far] = true;
                stack.push((a, far));
                stack.push((far, b));
            }
        }
        start = end + 1;
    }
    track.iter().zip(keep).filter(|(_, k)| *k).map(|(p, _)| p.clone()).collect()
}

/// Staying within this of one spot counts as stopped (GPS wanders, and a
/// boat at anchor swings round).
pub const STOP_RADIUS_M: f64 = 50.0;
/// Stopped this long is a stop worth marking (out of the car for a walk, off
/// the boat for a swim).
pub const STOP_MIN_MS: i64 = 10 * 60_000;

/// Where the track stood still: runs of points (first and last index) that
/// stay within `radius_m` of the first for at least `min_ms`. A pause in
/// between doesn't matter (paused there is still stopped there); stops
/// close together in time and place are one.
pub fn stops(track: &[TrackPoint], radius_m: f64, min_ms: i64) -> Vec<(usize, usize)> {
    let mut out: Vec<(usize, usize)> = vec![];
    let mut i = 0;
    while i < track.len() {
        let a = &track[i];
        let mut j = i;
        while j + 1 < track.len()
            && haversine_m(a.lat, a.lon, track[j + 1].lat, track[j + 1].lon) <= radius_m
        {
            j += 1;
        }
        if j > i && track[j].t_ms - a.t_ms >= min_ms {
            // A fix that wandered out of the circle broke one stop in two: join them.
            if let Some(last) = out.last_mut() {
                let p = &track[last.0];
                if a.t_ms - track[last.1].t_ms <= 2 * 60_000
                    && haversine_m(p.lat, p.lon, a.lat, a.lon) <= 2.0 * radius_m
                {
                    last.1 = j;
                    i = j + 1;
                    continue;
                }
            }
            out.push((i, j));
            i = j + 1;
        } else {
            i += 1;
        }
    }
    out
}

/// The way from one place to another along the Earth (a great circle), a
/// point every `step_m` or so, both ends included: a flight's line, drawn as
/// it was flown rather than straight across a flat map.
pub fn great_circle(lat1: f64, lon1: f64, lat2: f64, lon2: f64, step_m: f64) -> Vec<(f64, f64)> {
    let d = haversine_m(lat1, lon1, lat2, lon2);
    let n = (d / step_m.max(1.0)).ceil().max(1.0) as usize;
    if n <= 1 {
        return vec![(lat1, lon1), (lat2, lon2)];
    }
    let (p1, l1, p2, l2) = (lat1.to_radians(), lon1.to_radians(), lat2.to_radians(), lon2.to_radians());
    let delta = d / EARTH_RADIUS_M;
    let sin_delta = delta.sin();
    if sin_delta < 1e-9 {
        // Opposite each other: every way is as short, and none is the one.
        return vec![(lat1, lon1), (lat2, lon2)];
    }
    (0..=n)
        .map(|i| {
            if i == 0 {
                return (lat1, lon1);
            }
            if i == n {
                return (lat2, lon2);
            }
            let f = i as f64 / n as f64;
            let a = ((1.0 - f) * delta).sin() / sin_delta;
            let b = (f * delta).sin() / sin_delta;
            let x = a * p1.cos() * l1.cos() + b * p2.cos() * l2.cos();
            let y = a * p1.cos() * l1.sin() + b * p2.cos() * l2.sin();
            let z = a * p1.sin() + b * p2.sin();
            (z.atan2((x * x + y * y).sqrt()).to_degrees(), y.atan2(x).to_degrees())
        })
        .collect()
}

fn escape(s: &str) -> String {
    s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;")
}

/// An ISO 8601 UTC time from milliseconds since 1970.
pub fn iso8601(ms: i64) -> String {
    let secs = ms.div_euclid(1000);
    let days = secs.div_euclid(86_400);
    let rem = secs.rem_euclid(86_400);
    let (y, m, d) = civil_from_days(days);
    format!("{y:04}-{m:02}-{d:02}T{:02}:{:02}:{:02}Z", rem / 3600, rem % 3600 / 60, rem % 60)
}

/// Days since 1970-01-01 to (year, month, day), proleptic Gregorian.
pub fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if m <= 2 { y + 1 } else { y }, m, d)
}

pub fn gpx(name: &str, track: &[TrackPoint]) -> String {
    let mut out = String::from(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Evolve\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n",
    );
    out.push_str(&format!("  <trk>\n    <name>{}</name>\n", escape(name)));
    let mut seg: Option<u32> = None;
    for p in track {
        if seg != Some(p.seg) {
            if seg.is_some() {
                out.push_str("    </trkseg>\n");
            }
            out.push_str("    <trkseg>\n");
            seg = Some(p.seg);
        }
        out.push_str(&format!("      <trkpt lat=\"{:.7}\" lon=\"{:.7}\">", p.lat, p.lon));
        if let Some(a) = p.alt {
            out.push_str(&format!("<ele>{a:.1}</ele>"));
        }
        out.push_str(&format!("<time>{}</time></trkpt>\n", iso8601(p.t_ms)));
    }
    if seg.is_some() {
        out.push_str("    </trkseg>\n");
    }
    out.push_str("  </trk>\n</gpx>\n");
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_degree_of_latitude() {
        let d = haversine_m(0.0, 0.0, 1.0, 0.0);
        assert!((d - 111_195.0).abs() < 10.0, "{d}");
    }

    fn pt(lat: f64, lon: f64, seg: u32) -> TrackPoint {
        TrackPoint { lat, lon, alt: None, t_ms: 0, accuracy: 5.0, seg }
    }

    #[test]
    fn simplifying_keeps_bends_and_segment_ends() {
        // A straight line east (about 11 m a step), then a bend north.
        let mut t: Vec<TrackPoint> = (0..100).map(|i| pt(0.0, i as f64 * 0.0001, 0)).collect();
        t.extend((1..50).map(|i| pt(i as f64 * 0.0001, 0.0099, 0)));
        t.extend((0..10).map(|i| pt(1.0, 1.0 + i as f64 * 0.0001, 1)));
        let s = simplify(&t, 5.0);
        assert_eq!(s.len(), 5, "{s:?}"); // start, the corner, the end; the second segment's ends
        assert_eq!((s[1].lat, s[1].lon), (0.0, 0.0099));
        assert_eq!(simplify(&t, 0.0).len(), t.len());
        // The length hardly changes.
        assert!((track_length_m(&s) - track_length_m(&t)).abs() < 1.0);
    }

    fn at(lat: f64, lon: f64, t_s: i64) -> TrackPoint {
        TrackPoint {
            lat,
            lon,
            alt: None,
            t_ms: t_s * 1000,
            accuracy: 5.0,
            seg: 0,
        }
    }

    #[test]
    fn stops_are_found_and_survive_thinning() {
        // East at 5 m/s for 10 minutes, 20 minutes stopped (a few fixes
        // wandering about), then on east for 10 more.
        let step = 0.000_045; // about 5 m
        let mut t: Vec<TrackPoint> = (0..600).map(|s| at(0.0, s as f64 * step, s)).collect();
        let here = 600.0 * step;
        for k in 0..12 {
            let wobble = if k % 2 == 0 { 0.0001 } else { -0.0001 }; // about 11 m
            t.push(at(wobble, here + wobble, 600 + k * 100));
        }
        t.extend((0..600).map(|s| at(0.0, here + s as f64 * step, 1800 + s)));
        let found = stops(&t, STOP_RADIUS_M, STOP_MIN_MS);
        assert_eq!(found.len(), 1, "{found:?}");
        let (a, b) = found[0];
        assert!(
            t[b].t_ms - t[a].t_ms >= 19 * 60_000,
            "{}",
            t[b].t_ms - t[a].t_ms
        );
        // Thinned hard, the stop is still there, as long as it was.
        let thin = simplify(&t, 1000.0);
        assert!(thin.len() <= 6, "{}", thin.len());
        let again = stops(&thin, STOP_RADIUS_M, STOP_MIN_MS);
        assert_eq!(again.len(), 1);
        assert!(thin[again[0].1].t_ms - thin[again[0].0].t_ms >= 19 * 60_000);
        // A short wait (a red light) isn't a stop.
        let mut short: Vec<TrackPoint> = (0..600).map(|s| at(0.0, s as f64 * step, s)).collect();
        short.push(at(0.0, here, 700));
        short.extend((0..600).map(|s| at(0.0, here + s as f64 * step, 760 + s)));
        assert!(stops(&short, STOP_RADIUS_M, STOP_MIN_MS).is_empty());
    }

    #[test]
    fn great_circles_bend_towards_the_pole() {
        // New York to London: the middle of the way is well north of both.
        let line = great_circle(40.64, -73.78, 51.47, -0.45, 100_000.0);
        assert!(line.len() > 50);
        let mid = line[line.len() / 2];
        assert!(mid.0 > 52.0, "{mid:?}");
        assert_eq!(line[0], (40.64, -73.78));
        assert_eq!(*line.last().unwrap(), (51.47, -0.45));
    }

    #[test]
    fn places_opposite_each_other_have_a_distance() {
        let half = EARTH_RADIUS_M * std::f64::consts::PI;
        for i in 0..2000 {
            let (lat, lon) = (-89.0 + i as f64 * 0.089, -180.0 + i as f64 * 0.09);
            let d = haversine_m(lat, lon, -lat, lon + 180.0);
            assert!((d - half).abs() < 1.0, "{lat} {lon}: {d}");
            for (a, b) in great_circle(lat, lon, -lat, lon + 180.0, 10_000.0) {
                assert!(a.is_finite() && b.is_finite(), "{lat} {lon}");
            }
        }
    }

    #[test]
    fn thinning_works_across_the_date_line() {
        // Straight east along the equator, over 180°.
        let t: Vec<TrackPoint> = (0..200)
            .map(|i| {
                let lon = 179.99 + i as f64 * 0.0001;
                pt(0.0, if lon > 180.0 { lon - 360.0 } else { lon }, 0)
            })
            .collect();
        assert_eq!(simplify(&t, 5.0).len(), 2);
        // A bend just after it is kept.
        let mut bent = t.clone();
        bent.extend((1..50).map(|i| pt(i as f64 * 0.0001, t[199].lon, 0)));
        assert_eq!(simplify(&bent, 5.0).len(), 3);
    }

    #[test]
    fn dates() {
        assert_eq!(iso8601(0), "1970-01-01T00:00:00Z");
        assert_eq!(iso8601(1_700_000_000_000), "2023-11-14T22:13:20Z");
        assert_eq!(civil_from_days(19_782), (2024, 2, 29));
    }
}
