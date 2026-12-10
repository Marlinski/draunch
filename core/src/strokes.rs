//! What a drawing is made of, and what the recognizer answers.

use serde::{Deserialize, Serialize};

#[derive(uniffi::Record, Clone, Copy, Debug, Serialize, Deserialize, PartialEq)]
pub struct Point {
    pub x: f32,
    pub y: f32,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct Guess {
    /// lowercase letter
    pub letter: String,
    /// 0..1, all letters together sum to 1
    pub probability: f32,
}
