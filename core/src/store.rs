//! Food log storage (SQLite) and the daily maths.
use rusqlite::{Connection, OptionalExtension, params};
use serde::{Deserialize, Serialize};

use crate::{
    Food,
    plan::{Profile, check_weight},
    tr,
};

pub struct Store {
    db: Connection,
}

/// `maintenance` = calories burned per day, `target` = calories you want to eat.
#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize)]
pub struct Goals {
    pub maintenance: Option<f64>,
    pub target: Option<f64>,
}

#[derive(Debug, Serialize)]
pub struct Entry {
    pub id: i64,
    /// Index into MEAL_SHARE.
    pub meal: usize,
    #[serde(flatten)]
    pub food: Food,
}

/// Share of the daily target for breakfast, lunch, dinner and snacks.
const MEAL_SHARE: [f64; 4] = [0.25, 0.35, 0.30, 0.10];
/// Share of target calories from protein, carbs and fat.
const MACRO_SHARE: Macros = Macros { protein: 0.27, carbs: 0.48, fat: 0.25 };

/// Rough calories per step for an average adult, used when no app reports burned calories.
const KCAL_PER_STEP: f64 = 0.04;

#[derive(Debug, Default, Serialize)]
pub struct Exercise {
    /// Everything below added up.
    pub total: f64,
    /// Typed in by hand.
    pub manual: f64,
    /// From Health Connect: reported calories or the step estimate, whichever is higher.
    pub synced: f64,
    pub steps: Option<f64>,
    /// True when `synced` is the step estimate.
    pub estimated: bool,
}

#[derive(Debug, Default, Serialize)]
pub struct Meal {
    pub kcal: f64,
    pub target: Option<f64>,
    pub entries: Vec<Entry>,
}

#[derive(Debug, Default, Serialize)]
pub struct Macros {
    pub protein: f64,
    pub carbs: f64,
    pub fat: f64,
}

#[derive(Debug, Serialize)]
pub struct Day {
    pub meals: Vec<Meal>,
    pub kcal: f64,
    /// Extra calories burned that day.
    pub exercise: Exercise,
    pub macro_targets: Option<Macros>,
    pub grams: Macros,
    /// Share of calories from each macro, in percent.
    pub percent: Macros,
    /// Grams of fat per gram of protein.
    pub fat_to_protein: Option<f64>,
    /// Maintenance plus exercise minus eaten. Negative means a surplus.
    pub deficit: Option<f64>,
    /// Target plus exercise minus eaten. Negative means over target.
    pub remaining: Option<f64>,
    pub goals: Goals,
}

#[derive(Debug, Serialize)]
pub struct Weight {
    pub date: String,
    pub kg: f64,
}

#[derive(Debug, Serialize)]
pub struct Progress {
    /// Calories eaten on each requested day.
    pub kcal: Vec<f64>,
    /// Daily average over finished days with food. The last day is still going, so it doesn't count.
    pub average: Option<f64>,
    pub average_protein: Option<f64>,
    /// Requested days with food.
    pub logged: usize,
    /// Days in a row with food, up to the last requested day. A still empty last day doesn't break it.
    pub streak: usize,
    /// The 90 days up to the last requested day.
    pub weights: Vec<Weight>,
    pub target: Option<f64>,
}

/// Makes "Çay", "cay" and "ÇAY" equal, so foods are found without Turkish letters.
fn fold(s: &str) -> String {
    s.trim()
        .to_lowercase()
        .chars()
        .filter(|c| *c != '\u{307}')
        .map(|c| match c {
            'ç' => 'c',
            'ğ' => 'g',
            'ı' | 'î' => 'i',
            'ö' => 'o',
            'ş' => 's',
            'ü' | 'û' => 'u',
            'â' => 'a',
            _ => c,
        })
        .collect()
}

fn err(e: rusqlite::Error) -> String {
    format!("{}: {e}", tr("Storage error", "Kayıt hatası"))
}

fn check(food: &Food) -> Result<(), String> {
    if food.name.trim().is_empty() {
        return Err(tr("Enter a food name", "Yiyeceğin adını yaz").into());
    }
    let nums = [Some(food.kcal), Some(food.protein), Some(food.carbs), Some(food.fat), food.grams];
    if nums.into_iter().flatten().any(|n| !(0.0..=100_000.0).contains(&n)) {
        return Err(tr("Numbers must be between 0 and 100000", "Sayılar 0 ile 100000 arasında olmalı").into());
    }
    Ok(())
}

fn check_meal(meal: usize) -> Result<(), String> {
    if meal < MEAL_SHARE.len() { Ok(()) } else { Err("Unknown meal".into()) }
}

fn insert(db: &Connection, date: &str, meal: usize, f: &Food) -> Result<i64, String> {
    check(f)?;
    check_meal(meal)?;
    db.execute(
        "INSERT INTO entry (date, meal, name, grams, kcal, protein, carbs, fat) VALUES (?,?,?,?,?,?,?,?)",
        params![date, meal as i64, f.name.trim(), f.grams, f.kcal, f.protein, f.carbs, f.fat],
    )
    .map_err(err)?;
    Ok(db.last_insert_rowid())
}

impl Store {
    pub fn open(path: &str) -> Result<Self, String> {
        Self::init(Connection::open(path).map_err(err)?)
    }

    fn init(db: Connection) -> Result<Self, String> {
        db.execute_batch(
            "CREATE TABLE IF NOT EXISTS entry (
                id INTEGER PRIMARY KEY, date TEXT NOT NULL, name TEXT NOT NULL, grams REAL,
                kcal REAL NOT NULL, protein REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL);
             CREATE INDEX IF NOT EXISTS entry_date ON entry (date);
             CREATE TABLE IF NOT EXISTS goals (
                id INTEGER PRIMARY KEY CHECK (id = 1), maintenance REAL, target REAL);",
        )
        .map_err(err)?;
        let version: i64 = db.query_row("PRAGMA user_version", [], |r| r.get(0)).map_err(err)?;
        if version < 1 {
            // Foods logged before meals existed go under snacks (3).
            db.execute_batch(
                "BEGIN;
                 ALTER TABLE entry ADD COLUMN meal INTEGER NOT NULL DEFAULT 3;
                 CREATE TABLE exercise (date TEXT PRIMARY KEY, kcal REAL NOT NULL);
                 PRAGMA user_version = 1;
                 COMMIT;",
            )
            .map_err(err)?;
        }
        if version < 2 {
            db.execute_batch(
                "BEGIN;
                 ALTER TABLE exercise ADD COLUMN active REAL;
                 ALTER TABLE exercise ADD COLUMN steps REAL;
                 PRAGMA user_version = 2;
                 COMMIT;",
            )
            .map_err(err)?;
        }
        if version < 3 {
            db.execute_batch(
                "BEGIN;
                 ALTER TABLE exercise ADD COLUMN counted REAL;
                 CREATE TABLE counter (id INTEGER PRIMARY KEY CHECK (id = 1),
                    boot INTEGER NOT NULL, value REAL NOT NULL, date TEXT NOT NULL, at INTEGER NOT NULL);
                 PRAGMA user_version = 3;
                 COMMIT;",
            )
            .map_err(err)?;
        }
        if version < 4 {
            db.execute_batch("BEGIN; ALTER TABLE exercise ADD COLUMN recorded REAL; PRAGMA user_version = 4; COMMIT;")
                .map_err(err)?;
        }
        if version < 5 {
            db.execute_batch(
                "BEGIN;
                 CREATE TABLE weight (date TEXT PRIMARY KEY, kg REAL NOT NULL);
                 CREATE TABLE profile (id INTEGER PRIMARY KEY CHECK (id = 1), male INTEGER NOT NULL,
                    birth_year INTEGER NOT NULL, height REAL NOT NULL, activity INTEGER NOT NULL, goal INTEGER NOT NULL);
                 PRAGMA user_version = 5;
                 COMMIT;",
            )
            .map_err(err)?;
        }
        Ok(Self { db })
    }

    /// Returns the entry's id.
    pub fn save(&self, id: Option<i64>, date: &str, meal: usize, f: &Food) -> Result<i64, String> {
        let Some(id) = id else { return insert(&self.db, date, meal, f) };
        check(f)?;
        check_meal(meal)?;
        let changed = self
            .db
            .execute(
                "UPDATE entry SET meal=?, name=?, grams=?, kcal=?, protein=?, carbs=?, fat=? WHERE id=?",
                params![meal as i64, f.name.trim(), f.grams, f.kcal, f.protein, f.carbs, f.fat, id],
            )
            .map_err(err)?;
        if changed == 0 { Err(tr("That entry no longer exists", "Bu kayıt artık yok").into()) } else { Ok(id) }
    }

    /// Saves all foods or none of them.
    pub fn save_all(&mut self, date: &str, meal: usize, foods: &[Food]) -> Result<Vec<i64>, String> {
        let tx = self.db.transaction().map_err(err)?;
        let ids = foods.iter().map(|f| insert(&tx, date, meal, f)).collect::<Result<_, _>>()?;
        tx.commit().map_err(err)?;
        Ok(ids)
    }

    pub fn delete(&self, id: i64) -> Result<(), String> {
        self.db.execute("DELETE FROM entry WHERE id=?", [id]).map(|_| ()).map_err(err)
    }

    /// Calories eaten on each of the given dates.
    pub fn totals(&self, dates: &[String]) -> Result<Vec<f64>, String> {
        let mut q = self.db.prepare_cached("SELECT TOTAL(kcal) FROM entry WHERE date=?").map_err(err)?;
        dates.iter().map(|d| q.query_row([d], |r| r.get(0)).map_err(err)).collect()
    }

    pub fn set_exercise(&self, date: &str, kcal: f64) -> Result<(), String> {
        if !(0.0..=20_000.0).contains(&kcal) {
            return Err(tr("Calories must be between 0 and 20000", "Kalori 0 ile 20000 arasında olmalı").into());
        }
        self.db
            .execute(
                "INSERT INTO exercise (date, kcal) VALUES (?, ?)
                 ON CONFLICT (date) DO UPDATE SET kcal = excluded.kcal",
                params![date, kcal],
            )
            .map(|_| ())
            .map_err(err)
    }

    /// Stores the day's totals from Health Connect, replacing the previous reading.
    pub fn set_synced(&self, date: &str, active: Option<f64>, steps: Option<f64>) -> Result<(), String> {
        self.db
            .execute(
                "INSERT INTO exercise (date, kcal, active, steps) VALUES (?, 0, ?, ?)
                 ON CONFLICT (date) DO UPDATE SET active = excluded.active, steps = excluded.steps",
                params![date, active, steps],
            )
            .map(|_| ())
            .map_err(err)
    }

    /// Takes a reading of the phone's step counter, which counts up from zero since the last restart.
    /// The first reading is only a starting point. `at` and `day_start` are in milliseconds.
    pub fn count_steps(&mut self, boot: i64, value: f64, date: &str, at: i64, day_start: i64) -> Result<(), String> {
        let tx = self.db.transaction().map_err(err)?;
        let last: Option<(i64, f64, String, i64)> = tx
            .query_row("SELECT boot, value, date, at FROM counter", [], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))
            })
            .optional()
            .map_err(err)?;
        if let Some((last_boot, last_value, last_date, last_at)) = last {
            // The app and the background job can read at the same moment and report out of order.
            if boot == last_boot && value < last_value && last_value - value < 200.0 {
                return Ok(());
            }
            let new = if boot == last_boot && value >= last_value { value - last_value } else { value };
            // Steps from a gap across midnight are shared out by time.
            let today = if last_at < day_start && at > last_at {
                (new * (at - day_start) as f64 / (at - last_at) as f64).round()
            } else {
                new
            };
            for (day, steps) in [(date, today), (last_date.as_str(), new - today)] {
                if steps > 0.0 {
                    tx.execute(
                        "INSERT INTO exercise (date, kcal, counted) VALUES (?, 0, ?)
                         ON CONFLICT (date) DO UPDATE SET counted = COALESCE(counted, 0) + excluded.counted",
                        params![day, steps],
                    )
                    .map_err(err)?;
                }
            }
        }
        tx.execute("INSERT OR REPLACE INTO counter VALUES (1, ?, ?, ?, ?)", params![boot, value, date, at])
            .map_err(err)?;
        tx.commit().map_err(err)
    }

    /// Stores a day's steps from the phone's background recorder. A day only ever grows here,
    /// because the recorder forgets old data after a while.
    pub fn set_recorded(&self, date: &str, steps: f64) -> Result<(), String> {
        self.db
            .execute(
                "INSERT INTO exercise (date, kcal, recorded) VALUES (?, 0, ?)
                 ON CONFLICT (date) DO UPDATE SET recorded = MAX(COALESCE(recorded, 0), excluded.recorded)",
                params![date, steps],
            )
            .map(|_| ())
            .map_err(err)
    }

    fn exercise(&self, date: &str) -> Result<Exercise, String> {
        let row: Option<(f64, Option<f64>, Option<f64>)> = self
            .db
            .query_row("WITH e AS (SELECT kcal, active, steps, COALESCE(NULLIF(recorded, 0), counted) AS own FROM exercise WHERE date=?)
                 SELECT kcal, active, MAX(COALESCE(steps, own), COALESCE(own, steps)) FROM e", [date], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?))
            })
            .optional()
            .map_err(err)?;
        let Some((manual, active, steps)) = row else { return Ok(Exercise::default()) };
        let (active, from_steps) = (active.unwrap_or(0.0), steps.unwrap_or(0.0) * KCAL_PER_STEP);
        let synced = active.max(from_steps).round();
        Ok(Exercise { total: manual + synced, manual, synced, steps, estimated: from_steps > active })
    }

    pub fn set_goals(&self, g: &Goals) -> Result<(), String> {
        if [g.maintenance, g.target].into_iter().flatten().any(|n| !(1.0..=20_000.0).contains(&n)) {
            return Err(tr("Calories must be between 1 and 20000", "Kalori 1 ile 20000 arasında olmalı").into());
        }
        self.db
            .execute("INSERT OR REPLACE INTO goals VALUES (1, ?, ?)", params![g.maintenance, g.target])
            .map(|_| ())
            .map_err(err)
    }

    fn goals(&self) -> Result<Goals, String> {
        self.db
            .query_row("SELECT maintenance, target FROM goals", [], |r| {
                Ok(Goals { maintenance: r.get(0)?, target: r.get(1)? })
            })
            .optional()
            .map(Option::unwrap_or_default)
            .map_err(err)
    }

    /// Saves the profile, its goals and today's weight together.
    pub fn save_plan(&mut self, p: &Profile, g: &Goals, date: &str, kg: f64) -> Result<(), String> {
        let tx = self.db.transaction().map_err(err)?;
        tx.execute(
            "INSERT OR REPLACE INTO profile VALUES (1, ?, ?, ?, ?, ?)",
            params![p.male, p.birth_year, p.height, p.activity as i64, p.goal as i64],
        )
        .map_err(err)?;
        tx.execute("INSERT OR REPLACE INTO goals VALUES (1, ?, ?)", params![g.maintenance, g.target]).map_err(err)?;
        tx.execute("INSERT OR REPLACE INTO weight VALUES (?, ?)", params![date, kg]).map_err(err)?;
        tx.commit().map_err(err)
    }

    pub fn profile(&self) -> Result<Option<Profile>, String> {
        self.db
            .query_row("SELECT male, birth_year, height, activity, goal FROM profile", [], |r| {
                Ok(Profile {
                    male: r.get(0)?,
                    birth_year: r.get(1)?,
                    height: r.get(2)?,
                    activity: r.get::<_, i64>(3)? as usize,
                    goal: r.get::<_, i64>(4)? as usize,
                })
            })
            .optional()
            .map_err(err)
    }

    pub fn latest_weight(&self) -> Result<Option<f64>, String> {
        self.db.query_row("SELECT kg FROM weight ORDER BY date DESC LIMIT 1", [], |r| r.get(0)).optional().map_err(err)
    }

    pub fn set_weight(&self, date: &str, kg: f64) -> Result<(), String> {
        check_weight(kg)?;
        self.db.execute("INSERT OR REPLACE INTO weight VALUES (?, ?)", params![date, kg]).map(|_| ()).map_err(err)
    }

    /// `dates` in order, ending today.
    pub fn progress(&self, dates: &[String]) -> Result<Progress, String> {
        let today = dates.last().ok_or("No dates")?;
        let mut q = self
            .db
            .prepare_cached("SELECT COUNT(*), TOTAL(kcal), TOTAL(protein) FROM entry WHERE date=?")
            .map_err(err)?;
        let days = dates
            .iter()
            .map(|d| q.query_row([d], |r| Ok((r.get::<_, i64>(0)? > 0, r.get::<_, f64>(1)?, r.get::<_, f64>(2)?))).map_err(err))
            .collect::<Result<Vec<_>, _>>()?;
        let done: Vec<_> = days[..days.len() - 1].iter().filter(|d| d.0).collect();
        let average = |get: fn(&(bool, f64, f64)) -> f64| {
            (!done.is_empty()).then(|| done.iter().map(|d| get(d)).sum::<f64>() / done.len() as f64)
        };
        let mut has = self
            .db
            .prepare_cached("SELECT EXISTS(SELECT 1 FROM entry WHERE date = date(?1, '-' || ?2 || ' days'))")
            .map_err(err)?;
        let mut logged_ago = |n: usize| has.query_row(params![today, n as i64], |r| r.get::<_, bool>(0)).map_err(err);
        let mut streak = usize::from(logged_ago(0)?);
        for ago in 1.. {
            if !logged_ago(ago)? {
                break;
            }
            streak += 1;
        }
        let weights = self
            .db
            .prepare_cached("SELECT date, kg FROM weight WHERE date > date(?1, '-90 days') AND date <= ?1 ORDER BY date")
            .and_then(|mut q| q.query_map([today], |r| Ok(Weight { date: r.get(0)?, kg: r.get(1)? }))?.collect())
            .map_err(err)?;
        Ok(Progress {
            kcal: days.iter().map(|d| d.1).collect(),
            average: average(|d| d.1),
            average_protein: average(|d| d.2),
            logged: days.iter().filter(|d| d.0).count(),
            streak,
            weights,
            target: self.goals()?.target,
        })
    }

    /// Foods eaten before whose name contains `search`, most often eaten first,
    /// each with the portion used last time.
    pub fn known(&self, search: &str, limit: usize) -> Result<Vec<Food>, String> {
        let search = fold(search);
        let mut q = self
            .db
            .prepare_cached("SELECT name, grams, kcal, protein, carbs, fat FROM entry ORDER BY id DESC LIMIT 500")
            .map_err(err)?;
        let rows = q
            .query_map([], |r| {
                Ok(Food {
                    name: r.get(0)?,
                    grams: r.get(1)?,
                    kcal: r.get(2)?,
                    protein: r.get(3)?,
                    carbs: r.get(4)?,
                    fat: r.get(5)?,
                })
            })
            .map_err(err)?;
        let mut found: Vec<(String, usize, Food)> = vec![];
        for food in rows {
            let food = food.map_err(err)?;
            let name = fold(&food.name);
            if let Some(f) = found.iter_mut().find(|f| f.0 == name) {
                f.1 += 1;
            } else if name.contains(&search) {
                found.push((name, 1, food));
            }
        }
        found.sort_by_key(|f| std::cmp::Reverse(f.1)); // stable, so ties stay newest first
        Ok(found.into_iter().take(limit).map(|f| f.2).collect())
    }

    /// The whole food log as a spreadsheet file.
    pub fn csv(&self) -> Result<String, String> {
        const MEALS: [&str; 4] = ["breakfast", "lunch", "dinner", "snacks"];
        let mut out = String::from("date,meal,food,grams,kcal,protein_g,carbs_g,fat_g\r\n");
        let mut q = self
            .db
            .prepare_cached("SELECT date, meal, name, grams, kcal, protein, carbs, fat FROM entry ORDER BY date, meal, id")
            .map_err(err)?;
        let mut rows = q.query([]).map_err(err)?;
        while let Some(r) = rows.next().map_err(err)? {
            let line = (|| {
                let meal = MEALS[(r.get::<_, i64>(1)? as usize).min(3)];
                let name = r.get::<_, String>(2)?.replace('"', "\"\"");
                let grams = r.get::<_, Option<f64>>(3)?.map(|g| g.to_string()).unwrap_or_default();
                let [kcal, p, c, f]: [f64; 4] = [r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?];
                Ok(format!("{},{meal},\"{name}\",{grams},{kcal},{p},{c},{f}\r\n", r.get::<_, String>(0)?))
            })()
            .map_err(err)?;
            out.push_str(&line);
        }
        Ok(out)
    }

    pub fn day(&self, date: &str) -> Result<Day, String> {
        let mut q = self
            .db
            .prepare_cached(
                "SELECT id, name, grams, kcal, protein, carbs, fat, meal FROM entry WHERE date=? ORDER BY id",
            )
            .map_err(err)?;
        let entries = q
            .query_map([date], |r| {
                Ok(Entry {
                    id: r.get(0)?,
                    meal: r.get::<_, i64>(7)? as usize,
                    food: Food {
                        name: r.get(1)?,
                        grams: r.get(2)?,
                        kcal: r.get(3)?,
                        protein: r.get(4)?,
                        carbs: r.get(5)?,
                        fat: r.get(6)?,
                    },
                })
            })
            .and_then(|rows| rows.collect::<Result<Vec<_>, _>>())
            .map_err(err)?;

        let sum = |get: fn(&Food) -> f64| entries.iter().map(|e| get(&e.food)).sum::<f64>();
        let kcal = sum(|f| f.kcal);
        let grams = Macros { protein: sum(|f| f.protein), carbs: sum(|f| f.carbs), fat: sum(|f| f.fat) };
        let from_macros = grams.protein * 4.0 + grams.carbs * 4.0 + grams.fat * 9.0;
        let percent = if from_macros > 0.0 {
            Macros {
                protein: grams.protein * 400.0 / from_macros,
                carbs: grams.carbs * 400.0 / from_macros,
                fat: grams.fat * 900.0 / from_macros,
            }
        } else {
            Macros::default()
        };
        let goals = self.goals()?;
        let exercise = self.exercise(date)?;
        let mut meals: Vec<Meal> = MEAL_SHARE
            .iter()
            .map(|share| Meal { target: goals.target.map(|t| t * share), ..Meal::default() })
            .collect();
        for e in entries {
            let meal = &mut meals[e.meal.min(MEAL_SHARE.len() - 1)];
            meal.kcal += e.food.kcal;
            meal.entries.push(e);
        }
        Ok(Day {
            fat_to_protein: (grams.protein > 0.0).then(|| grams.fat / grams.protein),
            deficit: goals.maintenance.map(|m| m + exercise.total - kcal),
            remaining: goals.target.map(|t| t + exercise.total - kcal),
            macro_targets: goals.target.map(|t| Macros {
                protein: t * MACRO_SHARE.protein / 4.0,
                carbs: t * MACRO_SHARE.carbs / 4.0,
                fat: t * MACRO_SHARE.fat / 9.0,
            }),
            meals,
            exercise,
            kcal,
            grams,
            percent,
            goals,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store() -> Store {
        Store::init(Connection::open_in_memory().unwrap()).unwrap()
    }
    fn food(name: &str, kcal: f64, protein: f64, carbs: f64, fat: f64) -> Food {
        Food { name: name.into(), grams: None, kcal, protein, carbs, fat }
    }

    #[test]
    fn totals_deficit_and_ratio() {
        let s = store();
        s.set_goals(&Goals { maintenance: Some(2500.0), target: Some(2000.0) }).unwrap();
        s.save(None, "2026-12-26", 0, &food("a", 850.0, 50.0, 50.0, 50.0)).unwrap();
        s.save(None, "2026-12-26", 0, &food("b", 850.0, 50.0, 50.0, 50.0)).unwrap();
        s.save(None, "2026-12-25", 0, &food("other day", 999.0, 1.0, 1.0, 1.0)).unwrap();
        let d = s.day("2026-12-26").unwrap();
        assert_eq!((d.meals[0].entries.len(), d.kcal), (2, 1700.0));
        assert_eq!((d.deficit, d.remaining), (Some(800.0), Some(300.0)));
        assert_eq!(d.fat_to_protein, Some(1.0));
        assert!((d.percent.fat - 52.94).abs() < 0.01);
        assert!((d.percent.fat + d.percent.protein + d.percent.carbs - 100.0).abs() < 1e-9);
    }

    #[test]
    fn empty_day_has_no_ratio_or_deficit() {
        let d = store().day("2026-12-26").unwrap();
        assert_eq!((d.kcal, d.deficit, d.fat_to_protein), (0.0, None, None));
    }

    #[test]
    fn edit_and_delete() {
        let s = store();
        s.save(None, "d", 0, &food("a", 1.0, 0.0, 0.0, 0.0)).unwrap();
        let id = s.day("d").unwrap().meals[0].entries[0].id;
        s.save(Some(id), "d", 2, &food("b", 5.0, 0.0, 0.0, 0.0)).unwrap();
        let d = s.day("d").unwrap();
        assert_eq!((d.kcal, d.meals[0].kcal, d.meals[2].kcal), (5.0, 0.0, 5.0));
        s.delete(id).unwrap();
        assert!(s.day("d").unwrap().meals.iter().all(|m| m.entries.is_empty()));
        assert!(s.save(Some(id), "d", 2, &food("b", 5.0, 0.0, 0.0, 0.0)).is_err());
    }

    #[test]
    fn rejects_bad_input_and_saves_nothing() {
        let mut s = store();
        assert!(s.save(None, "d", 0, &food(" ", 1.0, 0.0, 0.0, 0.0)).is_err());
        assert!(s.save(None, "d", 0, &food("a", -1.0, 0.0, 0.0, 0.0)).is_err());
        assert!(s.save(None, "d", 0, &food("a", f64::NAN, 0.0, 0.0, 0.0)).is_err());
        assert!(s.save_all("d", 0, &[food("ok", 1.0, 0.0, 0.0, 0.0), food("", 1.0, 0.0, 0.0, 0.0)]).is_err());
        assert!(s.day("d").unwrap().meals.iter().all(|m| m.entries.is_empty()));
        assert!(s.set_goals(&Goals { maintenance: Some(0.0), target: None }).is_err());
    }

    #[test]
    fn exercise_and_targets() {
        let s = store();
        s.set_goals(&Goals { maintenance: Some(2500.0), target: Some(2000.0) }).unwrap();
        s.save(None, "d", 1, &food("a", 700.0, 0.0, 0.0, 0.0)).unwrap();
        s.set_exercise("d", 100.0).unwrap();
        s.set_exercise("d", 300.0).unwrap();
        let d = s.day("d").unwrap();
        assert_eq!((d.exercise.total, d.remaining, d.deficit), (300.0, Some(1600.0), Some(2100.0)));
        assert_eq!((d.meals[1].kcal, d.meals[1].target), (700.0, Some(700.0)));
        let m = d.macro_targets.unwrap();
        assert!((m.protein * 4.0 + m.carbs * 4.0 + m.fat * 9.0 - 2000.0).abs() < 1e-6);
        assert_eq!(s.totals(&["d".into(), "x".into()]).unwrap(), vec![700.0, 0.0]);
        assert!(s.save(None, "d", 4, &food("a", 1.0, 0.0, 0.0, 0.0)).is_err());
    }

    #[test]
    fn combines_synced_and_manual_exercise() {
        let s = store();
        let get = || s.day("d").unwrap().exercise;
        s.set_synced("d", None, Some(5000.0)).unwrap();
        assert_eq!((get().total, get().estimated), (200.0, true));
        s.set_exercise("d", 100.0).unwrap(); // must keep the synced part
        assert_eq!((get().total, get().manual, get().synced), (300.0, 100.0, 200.0));
        s.set_synced("d", Some(350.0), Some(6000.0)).unwrap(); // must keep the manual part, not add up
        assert_eq!((get().total, get().estimated), (450.0, false));
        s.set_synced("d", Some(50.0), Some(10000.0)).unwrap(); // a short workout doesn't hide the walking
        assert_eq!((get().synced, get().estimated), (400.0, true));
    }

    #[test]
    fn counts_steps_from_the_sensor() {
        let mut s = store();
        const H: i64 = 3_600_000;
        let steps = |s: &Store, d: &str| s.day(d).unwrap().exercise.steps;
        s.count_steps(1, 9000.0, "mon", 10 * H, 0).unwrap(); // starting point only
        assert_eq!(steps(&s, "mon"), None);
        s.count_steps(1, 9500.0, "mon", 12 * H, 0).unwrap();
        s.count_steps(1, 9500.0, "mon", 13 * H, 0).unwrap();
        assert_eq!(steps(&s, "mon"), Some(500.0));
        s.count_steps(1, 9490.0, "mon", 13 * H, 0).unwrap(); // late, older reading
        assert_eq!(steps(&s, "mon"), Some(500.0));
        s.count_steps(2, 40.0, "mon", 20 * H, 0).unwrap(); // phone restarted
        assert_eq!(steps(&s, "mon"), Some(540.0));
        s.count_steps(2, 840.0, "tue", 28 * H, 24 * H).unwrap(); // 4 h before and 4 h after midnight
        assert_eq!((steps(&s, "mon"), steps(&s, "tue")), (Some(940.0), Some(400.0)));
        s.set_synced("tue", None, Some(700.0)).unwrap(); // same walk seen by Health Connect: not added up
        assert_eq!(steps(&s, "tue"), Some(700.0));
        s.set_synced("tue", None, None).unwrap();
        assert_eq!(steps(&s, "tue"), Some(400.0));
    }

    #[test]
    fn background_recording_wins_over_the_sensor() {
        let mut s = store();
        let steps = |s: &Store| s.day("d").unwrap().exercise.steps;
        s.count_steps(1, 100.0, "d", 1, 0).unwrap();
        s.count_steps(1, 400.0, "d", 2, 0).unwrap();
        s.set_recorded("d", 0.0).unwrap(); // nothing recorded: keep the sensor's count
        assert_eq!(steps(&s), Some(300.0));
        s.set_recorded("d", 280.0).unwrap();
        assert_eq!(steps(&s), Some(280.0));
        s.set_recorded("d", 20.0).unwrap(); // the recorder forgot part of the day
        assert_eq!(steps(&s), Some(280.0));
    }

    #[test]
    fn progress_counts_days_streak_and_weight() {
        let s = store();
        let dates: Vec<String> = (24..=28).map(|d| format!("2026-02-{d}")).chain(["2026-03-01".into()]).collect();
        let add = |d: &str, kcal| s.save(None, d, 0, &food("a", kcal, 10.0, 0.0, 0.0)).unwrap();
        add("2026-02-25", 1000.0);
        add("2026-02-27", 2000.0);
        add("2026-02-28", 3000.0);
        s.set_weight("2026-02-25", 80.0).unwrap();
        s.set_weight("2026-02-25", 79.5).unwrap(); // same day replaces
        s.set_weight("2025-01-01", 90.0).unwrap(); // too old for the chart
        let p = s.progress(&dates).unwrap();
        assert_eq!((p.average, p.average_protein, p.logged), (Some(2000.0), Some(10.0), 3));
        assert_eq!(p.streak, 2); // today is empty but not over yet
        assert_eq!((p.weights.len(), p.weights[0].kg, s.latest_weight().unwrap()), (1, 79.5, Some(79.5)));
        add("2026-03-01", 100.0);
        let p = s.progress(&dates).unwrap();
        assert_eq!((p.average, p.streak, p.logged), (Some(2000.0), 3, 4)); // today doesn't pull the average down
        assert_eq!(store().progress(&dates).unwrap().average, None);
        assert!(s.set_weight("d", 5.0).is_err());
    }

    #[test]
    fn finds_foods_eaten_before() {
        let s = store();
        for (n, k) in [("Çay", 2.0), ("Mercimek çorbası", 150.0), ("ÇAY", 4.0), ("Simit", 300.0), ("Izgara köfte", 250.0)] {
            s.save(None, "d", 0, &food(n, k, 0.0, 0.0, 0.0)).unwrap();
        }
        let names = |q: &str| s.known(q, 10).unwrap().into_iter().map(|f| f.name).collect::<Vec<_>>();
        assert_eq!(names(""), ["ÇAY", "Izgara köfte", "Simit", "Mercimek çorbası"]);
        assert_eq!(s.known("cay", 10).unwrap()[0].kcal, 4.0); // last portion
        assert_eq!(names("CORBA"), ["Mercimek çorbası"]);
        assert_eq!(names("ızg"), ["Izgara köfte"]);
        assert_eq!(names("İZGARA"), ["Izgara köfte"]);
        assert_eq!(s.known("", 2).unwrap().len(), 2);
    }

    #[test]
    fn adding_can_be_undone_and_exported() {
        let mut s = store();
        s.save(None, "2026-01-01", 1, &food("Pide, \"karışık\"", 500.0, 20.0, 60.0, 18.5)).unwrap();
        let ids = s.save_all("2026-01-02", 0, &[food("a", 1.0, 0.0, 0.0, 0.0), food("b", 2.0, 0.0, 0.0, 0.0)]).unwrap();
        ids.iter().for_each(|id| s.delete(*id).unwrap());
        assert_eq!(
            s.csv().unwrap(),
            "date,meal,food,grams,kcal,protein_g,carbs_g,fat_g\r\n2026-01-01,lunch,\"Pide, \"\"karışık\"\"\",,500,20,60,18.5\r\n"
        );
    }

    #[test]
    fn plan_is_saved_as_a_whole() {
        let mut s = store();
        assert_eq!(s.profile().unwrap(), None);
        let p = Profile { male: false, birth_year: 1990, height: 165.0, activity: 1, goal: 0 };
        s.save_plan(&p, &Goals { maintenance: Some(1800.0), target: Some(1440.0) }, "d", 62.0).unwrap();
        assert_eq!((s.profile().unwrap(), s.latest_weight().unwrap()), (Some(p), Some(62.0)));
        assert_eq!(s.day("d").unwrap().goals.target, Some(1440.0));
    }

    #[test]
    fn upgrades_an_old_log_without_losing_food() {
        let db = Connection::open_in_memory().unwrap();
        db.execute_batch(
            "CREATE TABLE entry (id INTEGER PRIMARY KEY, date TEXT NOT NULL, name TEXT NOT NULL, grams REAL,
                kcal REAL NOT NULL, protein REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL);
             CREATE TABLE goals (id INTEGER PRIMARY KEY CHECK (id = 1), maintenance REAL, target REAL);
             INSERT INTO entry VALUES (7, 'd', 'simit', 110, 349, 11, 63.8, 5.5);
             INSERT INTO goals VALUES (1, 2500, NULL);",
        )
        .unwrap();
        let s = Store::init(Store::init(db).unwrap().db).unwrap(); // opening twice must be fine
        let d = s.day("d").unwrap();
        assert_eq!((d.meals[3].entries[0].id, d.kcal, d.goals.maintenance), (7, 349.0, Some(2500.0)));
    }
}
