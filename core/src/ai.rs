//! Gemini API: builds the request body and reads the reply. Kotlin only sends it.
//! The model names foods and estimates weight and per-100 g macros;
//! all arithmetic happens here.
use serde::{Deserialize, Deserializer, Serialize};

use serde_json::{Value, json};

use crate::{Food, tr};

/// Fastest first; the app starts the next one when a model is slow or fails.
/// Measured 2026-12-26: 3.5-flash-lite 1-2 s, 3.6-flash 16-18 s, 3.8-flash mostly overloaded.
const MODELS: [&str; 3] = ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.6-flash"];

const FORMAT: &str = "Reply with only a JSON array, no other text. One object per food:\n\
[{\"food\":\"name\",\"count\":1,\"grams_each\":0,\"protein\":0,\"carbs\":0,\"fat\":0}]\n\
count = how many pieces or servings there are. grams_each = weight of one of them. \
protein, carbs, fat = grams per 100 g of that food as served.";

fn photo_prompt() -> String {
    format!(
        "List the foods and drinks in this photo. Estimate the weight of each portion, \
         using plates, cutlery and hands for scale. Include visible sauces and oil. \
         If there is no food, reply [].\n{FORMAT}"
    )
}

fn text_prompt(name: &str, grams: Option<f64>) -> String {
    let weight = match grams {
        Some(g) => format!("The total weight is {g} g, so use count 1 and grams_each {g}."),
        None => "Assume a typical portion if no amount is given.".into(),
    };
    format!("Estimate the nutrition of this food: \"{}\". {weight}\n{FORMAT}", name.trim())
}

#[derive(Serialize)]
pub struct Request {
    pub urls: Vec<String>,
    pub body: String,
}

fn request(mut parts: Vec<Value>, prompt: String) -> Request {
    let names = tr("Write food names in English.", "Write food names in Turkish.");
    parts.push(json!({ "text": format!("{prompt}\n{names}") }));
    let number = json!({ "type": "NUMBER" });
    let body = json!({
        "contents": [{ "role": "user", "parts": parts }],
        "generationConfig": {
            "maxOutputTokens": 8192,
            "thinkingConfig": { "thinkingLevel": "MINIMAL" },
            "responseMimeType": "application/json",
            "responseSchema": { "type": "ARRAY", "items": {
                "type": "OBJECT",
                "properties": {
                    "food": { "type": "STRING" }, "count": number, "grams_each": number,
                    "protein": number, "carbs": number, "fat": number,
                },
                "required": ["food", "count", "grams_each", "protein", "carbs", "fat"],
            }},
        },
    });
    Request {
        urls: MODELS
            .iter()
            .map(|m| format!("https://generativelanguage.googleapis.com/v1beta/models/{m}:generateContent"))
            .collect(),
        body: body.to_string(),
    }
}

pub fn photo_request(jpeg_base64: &str) -> Request {
    let image = json!({ "inlineData": { "mimeType": "image/jpeg", "data": jpeg_base64 } });
    request(vec![image], photo_prompt())
}

pub fn text_request(name: &str, grams: Option<f64>) -> Request {
    request(vec![], text_prompt(name, grams))
}

/// Turns an HTTP reply from Gemini into foods, or a message worth showing.
pub fn read_reply(status: u16, body: &str) -> Result<Parsed, String> {
    let v: Value = serde_json::from_str(body).unwrap_or(Value::Null);
    if status != 200 {
        let detail = v["error"]["message"].as_str().unwrap_or("no details given");
        let bad_key = status == 401 || (status == 400 && detail.to_lowercase().contains("api key"));
        return Err(match status {
            _ if bad_key => tr(
                "Gemini didn't accept the API key. Check it in Settings. A brand new key can take a minute to work.",
                "Gemini API anahtarını kabul etmedi. Ayarlar'dan kontrol et. Yeni bir anahtarın çalışması bir dakika sürebilir.",
            )
            .into(),
            429 => tr("Gemini's usage limit is reached. Try again later.", "Gemini kullanım sınırına ulaşıldı. Daha sonra tekrar dene.").into(),
            500..=599 => format!(
                "{} ({status}: {detail})",
                tr("Gemini is having trouble right now. Try again in a few minutes.", "Gemini şu anda sorun yaşıyor. Birkaç dakika sonra tekrar dene.")
            ),
            _ => format!("{} {status}: {detail}", tr("Gemini error", "Gemini hatası")),
        });
    }
    let candidate = &v["candidates"][0];
    let text: String = candidate["content"]["parts"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|p| p["thought"] != true)
        .filter_map(|p| p["text"].as_str())
        .collect();
    let finish = candidate["finishReason"].as_str().unwrap_or("");
    if text.is_empty() {
        let reason = v["promptFeedback"]["blockReason"].as_str().unwrap_or(finish);
        return Err(format!(
            "{} ({reason})",
            tr("Gemini gave no answer. Try another photo.", "Gemini yanıt vermedi. Başka bir fotoğraf dene.")
        ));
    }
    let mut parsed = parse(&text)?;
    parsed.cut_off = finish == "MAX_TOKENS";
    Ok(parsed)
}

#[derive(Debug, Deserialize)]
struct Per100 {
    #[serde(deserialize_with = "number")]
    protein: f64,
    #[serde(deserialize_with = "number")]
    carbs: f64,
    #[serde(deserialize_with = "number")]
    fat: f64,
}

impl Per100 {
    fn portion(&self, name: &str, grams: f64) -> Food {
        let g = |per100: f64| (per100 * grams / 10.0).round() / 10.0;
        let (protein, carbs, fat) = (g(self.protein), g(self.carbs), g(self.fat));
        Food {
            name: name.trim().into(),
            grams: Some(grams),
            kcal: (protein * 4.0 + carbs * 4.0 + fat * 9.0).round(),
            protein,
            carbs,
            fat,
        }
    }

    fn plausible(&self) -> bool {
        let parts = [self.protein, self.carbs, self.fat];
        parts.iter().all(|n| (0.0..=100.0).contains(n)) && parts.iter().sum::<f64>() <= 101.0
    }
}

fn one() -> f64 {
    1.0
}

#[derive(Deserialize)]
struct RawItem {
    food: String,
    #[serde(deserialize_with = "number", default = "one")]
    count: f64,
    #[serde(deserialize_with = "number", alias = "grams")]
    grams_each: f64,
    #[serde(flatten)]
    per100: Per100,
}

#[derive(Debug, Serialize)]
pub struct Parsed {
    pub items: Vec<Food>,
    /// Foods dropped because their numbers were impossible.
    pub skipped: Vec<String>,
    /// The answer hit the length limit, so foods may be missing.
    pub cut_off: bool,
}

/// Accepts 12, "12" and "12 g".
fn number<'de, D: Deserializer<'de>>(d: D) -> Result<f64, D::Error> {
    #[derive(Deserialize)]
    #[serde(untagged)]
    enum N {
        Num(f64),
        Text(String),
    }
    match N::deserialize(d)? {
        N::Num(n) => Ok(n),
        N::Text(t) => {
            let t = t.trim();
            let end = t.find(|c: char| !c.is_ascii_digit() && c != '.').unwrap_or(t.len());
            t[..end].parse().map_err(serde::de::Error::custom)
        }
    }
}

/// Reads every complete food object it can find, so code fences, chatter and
/// a cut-off last item don't lose the rest.
fn parse(text: &str) -> Result<Parsed, String> {
    let mut out = Parsed { items: vec![], skipped: vec![], cut_off: false };
    let mut rest = text;
    while let Some(start) = rest.find('{') {
        rest = &rest[start..];
        let mut stream = serde_json::Deserializer::from_str(rest).into_iter::<RawItem>();
        match stream.next() {
            Some(Ok(raw)) => {
                rest = &rest[stream.byte_offset()..];
                let grams = (raw.count * raw.grams_each).round();
                let ok = raw.per100.plausible()
                    && grams > 0.0
                    && grams <= 5000.0
                    && !raw.food.trim().is_empty();
                if ok {
                    out.items.push(raw.per100.portion(&raw.food, grams));
                } else {
                    out.skipped.push(raw.food);
                }
            }
            _ => rest = &rest[1..],
        }
    }
    if !out.items.is_empty() {
        return Ok(out);
    }
    if !out.skipped.is_empty() {
        return Err(tr(
            "The AI gave impossible numbers. Try again or enter it by hand.",
            "Yapay zekâ imkânsız değerler verdi. Tekrar dene ya da elle gir.",
        )
        .into());
    }
    let empty = text.chars().filter(|c| !c.is_whitespace()).collect::<String>().contains("[]");
    Err(if empty {
        tr("No food found.", "Yiyecek bulunamadı.")
    } else {
        tr("Couldn't read the AI's answer. Try again.", "Yapay zekânın yanıtı okunamadı. Tekrar dene.")
    }
    .into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn computes_portion_from_per_100g() {
        let p = parse(r#"[{"food":"Chicken","grams":200,"protein":30,"carbs":0,"fat":5}]"#).unwrap();
        let f = &p.items[0];
        assert_eq!((f.protein, f.carbs, f.fat, f.kcal), (60.0, 0.0, 10.0, 330.0));
    }

    #[test]
    fn multiplies_count_by_weight_of_one() {
        let p = parse(r#"[{"food":"Egg","count":2,"grams_each":50,"protein":12.6,"carbs":0.7,"fat":9.5}]"#).unwrap();
        let f = &p.items[0];
        assert_eq!((f.grams, f.protein, f.kcal), (Some(100.0), 12.6, 139.0));
    }

    #[test]
    fn survives_fences_strings_and_truncation() {
        let p = parse("Sure!\n```json\n{\"items\":[{\"food\":\"Rice\",\"grams\":\"150 g\",\"protein\":\"2.7\",\"carbs\":28,\"fat\":0.3},\n{\"food\":\"Eg").unwrap();
        assert_eq!((p.items.len(), p.items[0].grams), (1, Some(150.0)));
    }

    #[test]
    fn reports_skipped_foods() {
        let p = parse(r#"[{"food":"A","grams":100,"protein":90,"carbs":90,"fat":0},{"food":"B","grams":100,"protein":1,"carbs":1,"fat":1}]"#).unwrap();
        assert_eq!((p.items.len(), p.skipped), (1, vec!["A".to_string()]));
    }

    #[test]
    fn clear_errors() {
        assert_eq!(parse("```json\n[ ]\n```").unwrap_err(), "No food found.");
        assert!(parse("I can't help").unwrap_err().contains("Couldn't read"));
        assert!(parse(r#"[{"food":"A","grams":-5,"protein":1,"carbs":1,"fat":1}]"#).is_err());
    }

    fn reply(finish: &str) -> String {
        let text = r#"[{"food":"Egg","count":2,"grams_each":50,"protein":12.6,"carbs":0.7,"fat":9.5}]"#;
        json!({ "candidates": [{ "finishReason": finish, "content": { "parts": [
            { "text": "thinking {", "thought": true }, { "text": text }] } }] })
        .to_string()
    }

    #[test]
    fn reads_gemini_reply() {
        let p = read_reply(200, &reply("STOP")).unwrap();
        assert_eq!((p.items[0].kcal, p.cut_off), (139.0, false));
        assert!(read_reply(200, &reply("MAX_TOKENS")).unwrap().cut_off);
    }

    #[test]
    fn explains_gemini_errors() {
        let bad = r#"{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}"#;
        assert!(read_reply(400, bad).unwrap_err().contains("Settings"));
        assert!(read_reply(401, "").unwrap_err().contains("Settings"));
        assert!(read_reply(429, "<html>").unwrap_err().contains("limit"));
        assert!(read_reply(403, r#"{"error":{"message":"nope"}}"#).unwrap_err().contains("nope"));
        assert!(read_reply(200, r#"{"promptFeedback":{"blockReason":"SAFETY"}}"#).unwrap_err().contains("SAFETY"));
    }

    #[test]
    fn request_holds_the_photo_and_prompt() {
        let body: Value = serde_json::from_str(&photo_request("QUJD").body).unwrap();
        let parts = &body["contents"][0]["parts"];
        assert_eq!(parts[0]["inlineData"]["data"], "QUJD");
        assert!(parts[1]["text"].as_str().unwrap().contains("photo"));
    }
}
