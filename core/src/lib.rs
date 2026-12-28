//! JNI entry points. Everything goes through one JSON-in / JSON-out call.
mod ai;
mod plan;
mod products;
mod store;

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

use jni::EnvUnowned;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JClass, JString};
use plan::Profile;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use store::{Goals, Store};

static TURKISH: AtomicBool = AtomicBool::new(false);

/// Picks the text for the app's current language.
fn tr<'a>(english: &'a str, turkish: &'a str) -> &'a str {
    if TURKISH.load(Ordering::Relaxed) { turkish } else { english }
}

static STORE: Mutex<Option<Store>> = Mutex::new(None);

/// Food as eaten: values are totals for the portion, not per 100 g.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Food {
    pub name: String,
    pub grams: Option<f64>,
    pub kcal: f64,
    pub protein: f64,
    pub carbs: f64,
    pub fat: f64,
}

impl Food {
    /// Half of it, twice as much, and so on. Works without a known weight.
    fn times(&self, n: f64) -> Food {
        let f = |v: f64| (v * n * 10.0).round() / 10.0;
        Food {
            name: self.name.clone(),
            grams: self.grams.map(f),
            kcal: (self.kcal * n).round(),
            protein: f(self.protein),
            carbs: f(self.carbs),
            fat: f(self.fat),
        }
    }

    /// The same food at another weight. Unchanged if the original weight is unknown.
    fn scaled(&self, grams: f64) -> Food {
        let Some(old) = self.grams.filter(|g| *g > 0.0) else { return self.clone() };
        let f = |n: f64| (n * grams / old * 10.0).round() / 10.0;
        Food {
            name: self.name.clone(),
            grams: Some(grams),
            kcal: (self.kcal * grams / old).round(),
            protein: f(self.protein),
            carbs: f(self.carbs),
            fat: f(self.fat),
        }
    }
}

#[derive(Deserialize)]
#[serde(tag = "cmd", rename_all = "snake_case")]
enum Cmd {
    Open { path: String },
    SetLanguage { turkish: bool },
    Day { date: String },
    Save { id: Option<i64>, date: String, meal: usize, food: Food },
    SaveAll { date: String, meal: usize, foods: Vec<Food> },
    Delete { id: i64 },
    SetGoals { goals: Goals },
    Totals { dates: Vec<String> },
    SetExercise { date: String, kcal: f64 },
    CountSteps { boot: i64, value: f64, date: String, at: i64, day_start: i64 },
    SetRecorded { date: String, steps: f64 },
    SetSynced { date: String, active: Option<f64>, steps: Option<f64> },
    PhotoRequest { jpeg: String },
    TextRequest { name: String, grams: Option<f64> },
    ReadReply { status: u16, body: String, found: Option<Vec<ai::Found>> },
    LoadProducts { tsv: String },
    Scale { food: Food, grams: f64 },
    Portion { food: Food, times: f64 },
    Plan { profile: Profile, kg: f64, year: i64 },
    SavePlan { profile: Profile, kg: f64, year: i64, date: String },
    GetProfile,
    SetWeight { date: String, kg: f64 },
    Progress { dates: Vec<String> },
    Known { search: String, limit: usize },
    Csv,
}

fn run(input: &str) -> Result<Value, String> {
    let cmd: Cmd = serde_json::from_str(input).map_err(|e| format!("Bad request: {e}"))?;
    let mut guard = STORE.lock().unwrap_or_else(|e| e.into_inner());
    if let Cmd::Open { path } = &cmd {
        if guard.is_none() {
            *guard = Some(Store::open(path)?);
        }
        return Ok(Value::Null);
    }
    match cmd {
        Cmd::SetLanguage { turkish } => {
            TURKISH.store(turkish, Ordering::Relaxed);
            return Ok(Value::Null);
        }
        Cmd::PhotoRequest { jpeg } => return Ok(json!(ai::photo_request(&jpeg))),
        Cmd::TextRequest { name, grams } => return Ok(json!(ai::text_request(&name, grams))),
        Cmd::ReadReply { status, body, found } => return Ok(json!(ai::read_reply(status, &body, found.as_deref())?)),
        Cmd::LoadProducts { tsv } => {
            products::load(&tsv);
            return Ok(Value::Null);
        }
        Cmd::Scale { food, grams } => return Ok(json!(food.scaled(grams))),
        Cmd::Portion { food, times } => return Ok(json!(food.times(times))),
        Cmd::Plan { profile, kg, year } => return Ok(json!(plan::plan(&profile, kg, year)?)),
        _ => {}
    }
    let store = guard.as_mut().ok_or("Food log is not open")?;
    match cmd {
        Cmd::Day { date } => Ok(json!(store.day(&date)?)),
        Cmd::Save { id, date, meal, food } => store.save(id, &date, meal, &food).map(|id| json!(id)),
        Cmd::SaveAll { date, meal, foods } => store.save_all(&date, meal, &foods).map(|ids| json!(ids)),
        Cmd::Delete { id } => store.delete(id).map(|_| Value::Null),
        Cmd::SetGoals { goals } => store.set_goals(&goals).map(|_| Value::Null),
        Cmd::Totals { dates } => Ok(json!(store.totals(&dates)?)),
        Cmd::SetExercise { date, kcal } => store.set_exercise(&date, kcal).map(|_| Value::Null),
        Cmd::CountSteps { boot, value, date, at, day_start } => {
            store.count_steps(boot, value, &date, at, day_start).map(|_| Value::Null)
        }
        Cmd::SetRecorded { date, steps } => store.set_recorded(&date, steps).map(|_| Value::Null),
        Cmd::SetSynced { date, active, steps } => store.set_synced(&date, active, steps).map(|_| Value::Null),
        Cmd::SavePlan { profile, kg, year, date } => {
            let plan = plan::plan(&profile, kg, year)?;
            store.save_plan(&profile, &plan.goals, &date, kg).map(|_| Value::Null)
        }
        Cmd::GetProfile => Ok(json!({ "profile": store.profile()?, "kg": store.latest_weight()? })),
        Cmd::SetWeight { date, kg } => store.set_weight(&date, kg).map(|_| Value::Null),
        Cmd::Progress { dates } => Ok(json!(store.progress(&dates)?)),
        Cmd::Known { search, limit } => Ok(json!(store.known(&search, limit)?)),
        Cmd::Csv => Ok(json!(store.csv()?)),
        _ => unreachable!("handled above"),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_foodlog_Core_call<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    input: JString<'caller>,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, jni::errors::Error> {
        let reply = match run(&input.try_to_string(env)?) {
            Ok(v) => json!({ "ok": v }),
            Err(e) => json!({ "error": e }),
        };
        JString::from_str(env, reply.to_string())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scales_a_food_by_weight() {
        let f = Food { name: "x".into(), grams: Some(440.0), kcal: 1272.0, protein: 63.8, carbs: 105.6, fat: 66.0 };
        let half = f.scaled(220.0);
        assert_eq!((half.kcal, half.protein, half.fat), (636.0, 31.9, 33.0));
        let unknown = Food { grams: None, ..f };
        assert_eq!(unknown.scaled(10.0), unknown);
        assert_eq!((unknown.times(0.5).kcal, unknown.times(0.5).grams), (636.0, None));
    }
}
