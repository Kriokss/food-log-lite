//! Works out daily calories from the user's body and goal.
use serde::{Deserialize, Serialize};

use crate::{store::Goals, tr};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Profile {
    /// Which version of the formula to use.
    pub male: bool,
    pub birth_year: i64,
    pub height: f64,
    /// 0 = mostly sitting, 1 = partly on your feet, 2 = physical work.
    pub activity: usize,
    /// 0 = lose weight, 1 = keep it, 2 = gain.
    pub goal: usize,
}

#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Note {
    /// Under 18: no deficit or surplus is suggested.
    Young,
    /// Already light for their height: no deficit is suggested.
    Light,
}

#[derive(Debug, Serialize)]
pub struct Plan {
    pub goals: Goals,
    pub note: Option<Note>,
}

/// Kept low on purpose: steps and sport are added separately every day.
const ACTIVITY: [f64; 3] = [1.2, 1.3, 1.5];

/// Mifflin-St Jeor formula times activity. The deficit is at most 500 kcal or 20 %,
/// and the target never goes below 1500 (men) or 1200 (women).
pub fn plan(p: &Profile, kg: f64, year: i64) -> Result<Plan, String> {
    let age = year - p.birth_year;
    if !(13..=100).contains(&age) {
        return Err(tr("Check your birth year (ages 13 to 100)", "Doğum yılını kontrol et (13-100 yaş)").into());
    }
    if !(120.0..=230.0).contains(&p.height) {
        return Err(tr("Height must be between 120 and 230 cm", "Boy 120 ile 230 cm arasında olmalı").into());
    }
    check_weight(kg)?;
    let activity = ACTIVITY.get(p.activity).ok_or("Unknown activity")?;
    let base = 10.0 * kg + 6.25 * p.height - 5.0 * age as f64 + if p.male { 5.0 } else { -161.0 };
    let ten = |n: f64| (n / 10.0).round() * 10.0;
    let burn = ten(base * activity);
    let bmi = kg / (p.height / 100.0).powi(2);
    let (target, note) = match p.goal {
        _ if age < 18 => (burn, Some(Note::Young)),
        0 if bmi < 18.5 => (burn, Some(Note::Light)),
        0 => ((burn - 500.0).max(burn * 0.8).max(if p.male { 1500.0 } else { 1200.0 }).min(burn), None),
        1 => (burn, None),
        2 => (burn + 300.0, None),
        _ => return Err("Unknown goal".into()),
    };
    Ok(Plan { goals: Goals { maintenance: Some(burn), target: Some(ten(target)) }, note })
}

pub fn check_weight(kg: f64) -> Result<(), String> {
    if (30.0..=300.0).contains(&kg) {
        Ok(())
    } else {
        Err(tr("Weight must be between 30 and 300 kg", "Kilo 30 ile 300 kg arasında olmalı").into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn get(male: bool, birth_year: i64, height: f64, kg: f64, activity: usize, goal: usize) -> (f64, f64, Option<Note>) {
        let p = plan(&Profile { male, birth_year, height, activity, goal }, kg, 2026).unwrap();
        (p.goals.maintenance.unwrap(), p.goals.target.unwrap(), p.note)
    }

    #[test]
    fn follows_the_formula_and_goal() {
        // 10*80 + 6.25*180 - 5*30 + 5 = 1780, times 1.2 = 2136
        assert_eq!(get(true, 1996, 180.0, 80.0, 0, 1), (2140.0, 2140.0, None));
        assert_eq!(get(true, 1996, 180.0, 80.0, 0, 0), (2140.0, 1710.0, None)); // 20 % is less than 500
        assert_eq!(get(true, 1996, 180.0, 80.0, 0, 2), (2140.0, 2440.0, None));
        assert_eq!(get(true, 1996, 190.0, 120.0, 2, 0).0 - get(true, 1996, 190.0, 120.0, 2, 0).1, 500.0);
    }

    #[test]
    fn never_suggests_an_unsafe_target() {
        assert_eq!(get(false, 1966, 155.0, 50.0, 0, 0).1, 1200.0);
        let (burn, target, note) = get(true, 2010, 175.0, 90.0, 0, 0);
        assert_eq!((burn, note), (target, Some(Note::Young)));
        let (burn, target, note) = get(false, 1996, 175.0, 52.0, 0, 0);
        assert_eq!((burn, note), (target, Some(Note::Light)));
        // Someone who burns less than the floor isn't told to eat more than they burn.
        let (burn, target, _) = get(false, 1930, 140.0, 40.0, 0, 0);
        assert!(target <= burn);
    }

    #[test]
    fn rejects_impossible_bodies() {
        let p = |y, h| Profile { male: true, birth_year: y, height: h, activity: 0, goal: 1 };
        assert!(plan(&p(2020, 180.0), 80.0, 2026).is_err());
        assert!(plan(&p(1996, 1.8), 80.0, 2026).is_err());
        assert!(plan(&p(1996, 180.0), 5.0, 2026).is_err());
    }
}
