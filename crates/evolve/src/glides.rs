//! Nerve gliding (nerve flossing): the glides Evolve knows, with brief
//! instructions. Each is a *slider*: as the nerve is drawn one way at one
//! end it's given slack at the other, so it slides without being stretched.
//! That makes them the gentlest kind, a safe place to start. The app draws
//! each one by its id.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct GlideInfo {
    /// Stable: kept in the history and the settings.
    pub id: String,
    pub name: String,
    /// Where it's felt, in a few words.
    pub area: String,
    /// Where to begin.
    pub start: String,
    /// The movement, done slowly, then back to the start: one rep.
    pub moves: Vec<String>,
}

/// Said with every glide: how hard is hard enough.
pub const GLIDE_CAUTION: &str = "Slow and easy, about two seconds each way. A mild pull at most: \
never pain, and no tingling or numbness that lingers. If symptoms come on, stop and do fewer next time. \
Check with a doctor or physio first if you have a recent injury, surgery or worsening symptoms.";

fn glide(id: &str, name: &str, area: &str, start: &str, moves: &[&str]) -> GlideInfo {
    GlideInfo {
        id: id.into(),
        name: name.into(),
        area: area.into(),
        start: start.into(),
        moves: moves.iter().map(|m| m.to_string()).collect(),
    }
}

pub fn catalogue() -> Vec<GlideInfo> {
    vec![
        glide(
            "median",
            "Median nerve glide",
            "Palm side of the forearm, thumb and first fingers",
            "Stand or sit tall. Raise the arm out to the side, a little below shoulder height, \
             elbow bent and palm up, wrist relaxed. Head upright.",
            &[
                "Straighten the elbow and let the wrist and fingers bend back,",
                "while tilting your head towards that arm (ear to shoulder).",
                "Then bend the elbow and let the wrist come back to neutral as the head tilts away.",
            ],
        ),
        glide(
            "ulnar",
            "Ulnar nerve glide",
            "Inside of the elbow, little and ring fingers",
            "Stand or sit tall. Raise the arm out to the side at shoulder height, elbow straight, \
             palm up, and make an \"OK\" sign with the thumb and first finger. Head upright.",
            &[
                "Bend the elbow and turn the hand over, bringing the \"OK\" up to your eye like a pair of glasses, \
                 the other fingers tucked along the jaw, elbow pointing out to the side,",
                "while tilting your head towards that hand.",
                "Then straighten the arm back out to the side as the head tilts away.",
            ],
        ),
        glide(
            "radial",
            "Radial nerve glide",
            "Back of the forearm and hand, thumb side",
            "Stand tall, the arm hanging by your side, elbow straight, palm facing your body, \
             shoulder relaxed. Head upright.",
            &[
                "Turn the arm in so the palm faces backwards, then bend the wrist so the palm faces up and behind you, \
                 like a waiter sneaking a tip, easing the arm a little back,",
                "while tilting your head towards that arm.",
                "Then relax the wrist and turn the palm back as the head tilts away.",
            ],
        ),
        glide(
            "sciatic",
            "Sciatic nerve glide",
            "Back of the thigh, calf and foot",
            "Sit tall towards the front of a chair, hands resting on your thighs, \
             both feet flat on the floor.",
            &[
                "Straighten one knee, pulling the toes up towards you,",
                "while lifting your chin to look up at the ceiling.",
                "Then bend the knee back down and point the toes away, as you bring the chin down towards the chest.",
            ],
        ),
    ]
}

/// A safe, conservative dose to begin with: two sets of eight a side.
pub const DEFAULT_SETS: u32 = 2;
pub const DEFAULT_REPS: u32 = 8;
