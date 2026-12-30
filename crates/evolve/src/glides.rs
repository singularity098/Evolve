//! Nerve gliding (nerve flossing): the glides Evolve knows, with brief
//! instructions. Each is a *slider*: as the nerve is drawn one way at one
//! end it's given slack at the other, so it slides without being stretched.
//! That makes them the gentlest kind, a safe place to start. The app draws
//! each one by its id.
//!
//! The ulnar one's arm movement is an NHS leaflet's, steps and photos, with
//! its dose in the note: "What is an Ulnar Nerve Entrapment?", Calderdale and
//! Huddersfield NHS Foundation Trust, csph0114 v3. The leaflet keeps the head
//! upright; the tilt is ours, to match the others (owner, 2026-12-24).

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct GlideInfo {
    /// Stable: kept in the history and the settings.
    pub id: String,
    pub name: String,
    /// Where it's felt, in a few words.
    pub area: String,
    /// The fingers and the side of the hand (or the foot) this nerve serves: what's lit in the close view.
    pub serves: String,
    /// How the hand or foot is held, and how it turns.
    pub hold: String,
    /// Where to begin.
    pub start: String,
    /// The movement, done slowly, then back to the start: one rep.
    pub moves: Vec<String>,
    /// What's different about this one: its speed, how much of it, when not to. Often empty.
    pub note: String,
}

/// Said with every glide: how hard is hard enough.
pub const GLIDE_CAUTION: &str = "Slow and easy, about two seconds each way. A mild pull at most: \
never pain, and no tingling or numbness that lingers. If symptoms come on, stop and do fewer next time. \
Check with a doctor or physio first if you have a recent injury, surgery or worsening symptoms.";

#[allow(clippy::too_many_arguments)]
fn glide(id: &str, name: &str, area: &str, serves: &str, hold: &str, start: &str, moves: &[&str], note: &str) -> GlideInfo {
    GlideInfo {
        id: id.into(),
        name: name.into(),
        area: area.into(),
        serves: serves.into(),
        hold: hold.into(),
        start: start.into(),
        moves: moves.iter().map(|m| m.to_string()).collect(),
        note: note.into(),
    }
}

pub fn catalogue() -> Vec<GlideInfo> {
    vec![
        glide(
            "median",
            "Median nerve glide",
            "Palm side of the forearm, thumb and first fingers",
            "Lit up: the thumb, first and middle fingers and the near half of the ring finger, on the palm side. The nerve runs down the middle of the wrist.",
            "The hand: in line with the forearm to begin, palm towards your head. The wrist and fingers then bend back, so the palm faces out and the fingers point down to the floor.",
            "Stand or sit tall. Raise the arm out to the side, a little below shoulder height, \
             elbow bent and palm up, wrist relaxed. Head upright.",
            &[
                "Straighten the elbow and let the wrist and fingers bend back,",
                "while tilting your head towards that arm (ear to shoulder).",
                "Then bend the elbow and let the wrist come back to neutral as the head tilts away.",
            ],
            "",
        ),
        glide(
            "ulnar",
            "Ulnar nerve glide",
            "Inside of the elbow, little and ring fingers",
            "Lit up: the little finger and the half of the ring finger next to it, front and back. The nerve runs down the little finger's side of the wrist.",
            "The hand: palm up to begin, in an \"OK\". It turns over on the way in, so at your face the palm is towards you and the fingers point down.",
            "Stand tall, the arm straight out to the side at shoulder height, palm up. Make an \"OK\" sign: \
             a circle with the thumb and first finger. Head upright.",
            &[
                "Keeping the \"OK\", bend the elbow and bring the hand to your face, turning the wrist, so the \
                 circle goes round your eye like glasses, if you can, the other fingers pointing down along your cheek,",
                "while tilting your head towards that hand (ear to shoulder).",
                "Then straighten the elbow, the arm back out to the side, still in an \"OK\", as the head tilts away.",
            ],
            "This one goes at a medium speed, for 30 seconds at most, three times a day. Not first thing in the \
             morning or just before bed: it may bring your symptoms on for a while. (From an NHS leaflet.)",
        ),
        glide(
            "radial",
            "Radial nerve glide",
            "Back of the forearm and hand, thumb side",
            "Lit up: the back of the hand on the thumb side, and the backs of the thumb, first and middle fingers, but not their tips. The nerve crosses the wrist on the thumb's side.",
            "The hand: palm facing your leg to begin. The arm turns in until the palm faces backwards, then the wrist bends so it faces up behind you.",
            "Stand tall, the arm hanging by your side, elbow straight, palm facing your body, \
             shoulder relaxed. Head upright.",
            &[
                "Turn the arm in so the palm faces backwards, then bend the wrist so the palm faces up and behind you, \
                 like a waiter sneaking a tip, easing the arm a little back,",
                "while tilting your head towards that arm.",
                "Then relax the wrist and turn the palm back as the head tilts away.",
            ],
            "",
        ),
        glide(
            "sciatic",
            "Sciatic nerve glide",
            "Back of the thigh, calf and foot",
            "Lit up: the sole, the outer edge and the toes. One branch runs behind the inner ankle bone to the sole, the other over the top of the foot.",
            "The foot: flat on the floor to begin. As the knee straightens the toes come up towards you, the heel leading.",
            "Sit tall towards the front of a chair, hands resting on your thighs, \
             both feet flat on the floor.",
            &[
                "Straighten one knee, pulling the toes up towards you,",
                "while lifting your chin to look up at the ceiling.",
                "Then bend the knee back down and point the toes away, as you bring the chin down towards the chest.",
            ],
            "",
        ),
    ]
}

/// A safe, conservative dose to begin with: two sets of eight a side.
pub const DEFAULT_SETS: u32 = 2;
pub const DEFAULT_REPS: u32 = 8;
