//! Gemini API: builds the request body and reads the reply. Kotlin only sends it.
//! The model names foods and estimates weight and per-100 g macros;
//! all arithmetic happens here.
use serde::{Deserialize, Deserializer, Serialize};

use serde_json::{Value, json};

use crate::{Food, products, tr};

/// Fastest first; the app starts the next one when a model is slow or fails.
/// Measured 2026-12-26: 3.5-flash-lite 1-2 s, 3.6-flash 16-18 s, 3.8-flash mostly overloaded.
const MODELS: [&str; 3] = ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.6-flash"];

const FORMAT: &str = "Reply with only a JSON array, one object per different food:\n\
food = short name to show, with the brand if there is one.\n\
brand = brand printed on the package, or known from the name. Empty if none.\n\
product = product name exactly as printed on the package, with variety and flavour, in its original language. Empty if not packaged.\n\
barcode = digits printed under the barcode, only if you can read every one. Otherwise empty.\n\
values_read = true only if you read protein, carbs and fat from a nutrition table in the photo.\n\
weight_read = true only if you read the net weight or volume, or the user gave it.\n\
whole_pack = true if the portion is one complete, sealed or single-serve package.\n\
count = how many pieces or servings there are.\n\
grams_each = weight of one of them in grams. For drinks use ml.\n\
protein, carbs, fat = grams per 100 g (or 100 ml) of that food as served.\n\
kcal = kilocalories per 100 g, not kJ.";

const PACKAGED: &str = "Packaged food:\n\
- Read the package first: brand, product name, variety, net weight (such as 35 g, 200 ml, 4 x 25 g) and barcode.\n\
- If a nutrition table is visible, copy its numbers exactly. Use the column per 100 g or 100 ml, not the one per portion. \
If there is only a column per portion, convert it to 100 g. Turkish labels: Enerji = energy, Yağ = fat, \
Karbonhidrat = carbs, Protein = protein, Doymuş yağ and Şekerler are parts of fat and carbs, so don't use them.\n\
- Never call a number read if it is blurred or cut off. Then use what you know about this exact product.\n\
- Light, zero, sugar-free and high-protein versions differ a lot from the normal one. Check which one it is.";

fn photo_prompt() -> String {
    format!(
        "You are a careful dietitian. List every food and drink in this photo.\n{PACKAGED}\n\
         Food that is not packaged:\n\
         - Work out the weight from the size of the plate, cutlery, glasses and hands, and from how high the food is piled.\n\
         - Count pieces one by one.\n\
         - Include visible sauces and the oil used for cooking.\n\
         Before answering, check that kcal is close to 4 x protein + 4 x carbs + 9 x fat, \
         and that the protein is normal for that food.\n\
         If there is no food, reply [].\n{FORMAT}"
    )
}

fn text_prompt(name: &str, grams: Option<f64>) -> String {
    let weight = match grams {
        Some(g) => format!("The total weight is {g} g, so use count 1, grams_each {g} and weight_read true."),
        None => "If no amount is given, use the normal pack size of a packaged product, or a typical portion.".into(),
    };
    format!(
        "You are a careful dietitian. Give the nutrition of this food: \"{}\". {weight}\n\
         If it names a brand, fill in brand and product, and use what you know about that exact product.\n{FORMAT}",
        name.trim()
    )
}

#[derive(Serialize)]
pub struct Request {
    pub urls: Vec<String>,
    pub body: String,
}

fn request(mut parts: Vec<Value>, prompt: String) -> Request {
    let names = tr("Write food names in English.", "Write food names in Turkish.");
    parts.push(json!({ "text": format!("{prompt}\n{names}") }));
    let (number, text, yes_no) = (json!({ "type": "NUMBER" }), json!({ "type": "STRING" }), json!({ "type": "BOOLEAN" }));
    // What it sees comes before the numbers, so the numbers can build on it.
    let order = [
        "food", "brand", "product", "barcode", "values_read", "weight_read", "whole_pack", "count", "grams_each", "protein", "carbs", "fat", "kcal",
    ];
    let body = json!({
        "contents": [{ "role": "user", "parts": parts }],
        "generationConfig": {
            "maxOutputTokens": 8192,
            "thinkingConfig": { "thinkingLevel": "MEDIUM" },
            "mediaResolution": "MEDIA_RESOLUTION_HIGH",
            "responseMimeType": "application/json",
            "responseSchema": { "type": "ARRAY", "items": {
                "type": "OBJECT",
                "properties": {
                    "food": text, "brand": text, "product": text, "barcode": text,
                    "values_read": yes_no, "weight_read": yes_no, "whole_pack": yes_no,
                    "count": number, "grams_each": number,
                    "protein": number, "carbs": number, "fat": number, "kcal": number,
                },
                "required": order,
                "propertyOrdering": order,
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
/// `found` holds the answers to the lookups of an earlier call with the same reply.
pub fn read_reply(status: u16, body: &str, found: Option<&[Found]>) -> Result<Parsed, String> {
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
    let mut parsed = parse(&text, found)?;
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
    #[serde(deserialize_with = "number", default)]
    kcal: f64,
}

impl Per100 {
    fn portion(&self, name: &str, grams: f64) -> Food {
        let g = |per100: f64| (per100 * grams / 10.0).round() / 10.0;
        let (protein, carbs, fat) = (g(self.protein), g(self.carbs), g(self.fat));
        Food {
            name: name.trim().into(),
            grams: Some(grams),
            kcal: match self.energy() {
                Some(kcal) => (kcal * grams / 100.0).round(),
                None => (protein * 4.0 + carbs * 4.0 + fat * 9.0).round(),
            },
            protein,
            carbs,
            fat,
        }
    }

    /// The given calories, if they fit the rest. Fibre and sweeteners make them differ a little,
    /// kJ read as kcal or a misread digit a lot.
    fn energy(&self) -> Option<f64> {
        let sum = self.protein * 4.0 + self.carbs * 4.0 + self.fat * 9.0;
        (self.kcal > 0.0 && (self.kcal - sum).abs() <= sum * 0.2 + 5.0).then_some(self.kcal)
    }

    /// Far from the AI's own idea means another product, or powder instead of the finished soup.
    fn agrees(&self, p: &products::Product) -> bool {
        let own = self.energy().unwrap_or(self.protein * 4.0 + self.carbs * 4.0 + self.fat * 9.0);
        (own - p.kcal).abs() <= 25.0 || (own / p.kcal.max(1.0)).max(p.kcal / own.max(1.0)) <= 1.8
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
    #[serde(default)]
    brand: String,
    #[serde(default)]
    product: String,
    #[serde(default)]
    barcode: String,
    #[serde(default)]
    values_read: bool,
    #[serde(default)]
    weight_read: bool,
    #[serde(default)]
    whole_pack: bool,
}

/// A product to look up on the Open Food Facts website.
#[derive(Debug, PartialEq, Serialize)]
pub struct Lookup {
    pub item: usize,
    pub url: String,
}

/// What the website answered.
#[derive(Deserialize)]
pub struct Found {
    pub item: usize,
    pub body: String,
}

const WEB: &str = "https://world.openfoodfacts.org";
const FIELDS: &str = "code,product_name,product_name_tr,brands,quantity,nutriments";

fn encode(text: &str) -> String {
    text.bytes()
        .map(|b| if b.is_ascii_alphanumeric() { (b as char).to_string() } else { format!("%{b:02X}") })
        .collect()
}

impl RawItem {
    fn name(&self) -> &str {
        if self.product.trim().is_empty() { &self.food } else { &self.product }
    }

    /// Replaces guesses with the real values of the product, if it is known.
    fn look_up(&mut self, item: usize, found: Option<&[Found]>, notes: &mut Notes, lookups: &mut Vec<Lookup>) {
        let code = products::barcode(&self.barcode);
        if self.brand.trim().is_empty() && code.is_none() {
            return;
        }
        let web = || {
            let pages = found?.iter().filter(|f| f.item == item);
            pages.filter_map(|f| products::find_online(&f.body, code.as_deref(), &self.brand, self.name())).next()
        };
        let known = code
            .as_deref()
            .and_then(products::by_barcode)
            .cloned()
            .or_else(|| products::find(&self.brand, self.name()))
            .or_else(web)
            .filter(|p| self.per100.agrees(p));
        if let Some(p) = &known
            && self.whole_pack
            && !self.weight_read
        {
            self.grams_each = p.size_near(self.grams_each).unwrap_or(self.grams_each);
        }
        if self.values_read && self.per100.plausible() {
            notes.label.push(self.food.trim().into());
        } else if let Some(p) = known {
            self.per100 = Per100 { protein: p.protein, carbs: p.carbs, fat: p.fat, kcal: p.kcal };
            notes.database.push(p.title);
        } else if found.is_none() {
            if let Some(c) = code {
                lookups.push(Lookup { item, url: format!("{WEB}/api/v2/product/{c}.json?fields={FIELDS}") });
            }
            if !self.brand.trim().is_empty() {
                let words = encode(&format!("{} {}", self.brand.trim(), self.name().trim()));
                let url = format!("{WEB}/cgi/search.pl?search_terms={words}&search_simple=1&action=process&json=1&page_size=20&fields={FIELDS}");
                lookups.push(Lookup { item, url });
            }
        } else {
            notes.guess.push(self.food.trim().into());
        }
    }
}

/// Which foods got their numbers from where.
#[derive(Default)]
struct Notes {
    label: Vec<String>,
    database: Vec<String>,
    guess: Vec<String>,
}

impl Notes {
    fn text(&self) -> Vec<String> {
        let mut out = vec![];
        let mut add = |names: &[String], text: &str| {
            if !names.is_empty() {
                out.push(format!("{text}: {}", names.join(", ")));
            }
        };
        add(&self.label, tr("Read from the label", "Etiketten okundu"));
        add(&self.database, tr("Values from Open Food Facts", "Değerler Open Food Facts'ten"));
        add(
            &self.guess,
            tr(
                "Product not found, so this is an estimate. For exact values take a photo of the nutrition table",
                "Ürün bulunamadı, değerler tahmin. Kesin değerler için besin tablosunun fotoğrafını çek",
            ),
        );
        out
    }
}

#[derive(Debug, Serialize)]
pub struct Parsed {
    pub items: Vec<Food>,
    /// Foods dropped because their numbers were impossible.
    pub skipped: Vec<String>,
    /// The answer hit the length limit, so foods may be missing.
    pub cut_off: bool,
    /// Where the numbers of packaged foods come from.
    pub notes: Vec<String>,
    /// Products to look up online before calling `read_reply` again.
    pub lookups: Vec<Lookup>,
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
fn parse(text: &str, found: Option<&[Found]>) -> Result<Parsed, String> {
    let mut out = Parsed { items: vec![], skipped: vec![], cut_off: false, notes: vec![], lookups: vec![] };
    let mut notes = Notes::default();
    let mut index = 0;
    let mut rest = text;
    while let Some(start) = rest.find('{') {
        rest = &rest[start..];
        let mut stream = serde_json::Deserializer::from_str(rest).into_iter::<RawItem>();
        match stream.next() {
            Some(Ok(mut raw)) => {
                rest = &rest[stream.byte_offset()..];
                raw.look_up(index, found, &mut notes, &mut out.lookups);
                index += 1;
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
    out.notes = notes.text();
    if !out.items.is_empty() || !out.lookups.is_empty() {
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
        let p = parse(r#"[{"food":"Chicken","grams":200,"protein":30,"carbs":0,"fat":5}]"#, None).unwrap();
        let f = &p.items[0];
        assert_eq!((f.protein, f.carbs, f.fat, f.kcal), (60.0, 0.0, 10.0, 330.0));
    }

    #[test]
    fn multiplies_count_by_weight_of_one() {
        let p = parse(r#"[{"food":"Egg","count":2,"grams_each":50,"protein":12.6,"carbs":0.7,"fat":9.5}]"#, None).unwrap();
        let f = &p.items[0];
        assert_eq!((f.grams, f.protein, f.kcal), (Some(100.0), 12.6, 139.0));
    }

    #[test]
    fn survives_fences_strings_and_truncation() {
        let p = parse("Sure!\n```json\n{\"items\":[{\"food\":\"Rice\",\"grams\":\"150 g\",\"protein\":\"2.7\",\"carbs\":28,\"fat\":0.3},\n{\"food\":\"Eg", None).unwrap();
        assert_eq!((p.items.len(), p.items[0].grams), (1, Some(150.0)));
    }

    #[test]
    fn reports_skipped_foods() {
        let p = parse(r#"[{"food":"A","grams":100,"protein":90,"carbs":90,"fat":0},{"food":"B","grams":100,"protein":1,"carbs":1,"fat":1}]"#, None).unwrap();
        assert_eq!((p.items.len(), p.skipped), (1, vec!["A".to_string()]));
    }

    #[test]
    fn clear_errors() {
        assert_eq!(parse("```json\n[ ]\n```", None).unwrap_err(), "No food found.");
        assert!(parse("I can't help", None).unwrap_err().contains("Couldn't read"));
        assert!(parse(r#"[{"food":"A","grams":-5,"protein":1,"carbs":1,"fat":1}]"#, None).is_err());
    }

    fn reply(finish: &str) -> String {
        let text = r#"[{"food":"Egg","count":2,"grams_each":50,"protein":12.6,"carbs":0.7,"fat":9.5}]"#;
        json!({ "candidates": [{ "finishReason": finish, "content": { "parts": [
            { "text": "thinking {", "thought": true }, { "text": text }] } }] })
        .to_string()
    }

    #[test]
    fn reads_gemini_reply() {
        let p = read_reply(200, &reply("STOP"), None).unwrap();
        assert_eq!((p.items[0].kcal, p.cut_off), (139.0, false));
        assert!(read_reply(200, &reply("MAX_TOKENS"), None).unwrap().cut_off);
    }

    #[test]
    fn explains_gemini_errors() {
        let bad = r#"{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}"#;
        assert!(read_reply(400, bad, None).unwrap_err().contains("Settings"));
        assert!(read_reply(401, "", None).unwrap_err().contains("Settings"));
        assert!(read_reply(429, "<html>", None).unwrap_err().contains("limit"));
        assert!(read_reply(403, r#"{"error":{"message":"nope"}}"#, None).unwrap_err().contains("nope"));
        assert!(read_reply(200, r#"{"promptFeedback":{"blockReason":"SAFETY"}}"#, None).unwrap_err().contains("SAFETY"));
    }

    #[test]
    fn packaged_food_gets_the_real_values() {
        products::tests::load_real();
        // Guessed badly: 4 g protein and 20 g for a 36 g wafer
        let wafer = r#"[{"food":"Ülker Gofret","brand":"Ülker","product":"Çikolatalı Gofret","barcode":"","values_read":false,"weight_read":false,"whole_pack":true,"count":2,"grams_each":30,"protein":2,"carbs":70,"fat":20,"kcal":480}]"#;
        let p = parse(wafer, None).unwrap();
        let f = &p.items[0];
        assert_eq!(f.grams, Some(72.0));
        assert!((3.6..5.8).contains(&f.protein) && (360.0..430.0).contains(&f.kcal), "{f:?}");
        assert!(p.notes[0].contains("Open Food Facts") && p.lookups.is_empty());
        // Numbers read from the label win over the table
        let p = parse(&wafer.replace("\"values_read\":false", "\"values_read\":true"), None).unwrap();
        assert_eq!((p.items[0].protein, p.items[0].kcal), (1.4, 346.0));
        assert!(p.notes[0].contains("label"));
    }

    #[test]
    fn soup_in_a_bowl_does_not_get_the_values_of_the_powder() {
        products::tests::load_real();
        let soup = r#"[{"food":"Knorr Domates Çorbası","brand":"Knorr","product":"Domates Çorbası","count":1,"grams_each":250,"protein":1,"carbs":6,"fat":1,"kcal":37}]"#;
        let p = parse(soup, Some(&[])).unwrap();
        assert!(p.items[0].kcal < 120.0, "{:?}", p.items);
    }

    #[test]
    fn unknown_products_are_looked_up_once() {
        products::tests::load_real();
        let text = r#"[{"food":"Elma","count":1,"grams_each":150,"protein":0.3,"carbs":14,"fat":0.2},{"food":"Zzyx Bar","brand":"Zzyx","product":"Qwop Bar","whole_pack":true,"count":1,"grams_each":30,"protein":5,"carbs":50,"fat":20}]"#;
        let p = parse(text, None).unwrap();
        assert_eq!((p.items.len(), p.lookups.len(), p.lookups[0].item), (2, 1, 1));
        assert!(p.lookups[0].url.contains("search_terms=Zzyx%20Qwop%20Bar&"));
        let web = r#"{"products":[{"code":"1","product_name":"Qwop Bar","brands":"Zzyx","quantity":"40 g","nutriments":{"energy-kcal_100g":400,"proteins_100g":30,"carbohydrates_100g":40,"fat_100g":13}}]}"#;
        let p = parse(text, Some(&[Found { item: 1, body: web.into() }])).unwrap();
        assert_eq!((p.items[1].grams, p.items[1].protein, p.items[1].kcal), (Some(40.0), 12.0, 160.0));
        let p = parse(text, Some(&[])).unwrap();
        assert!(p.lookups.is_empty() && p.items[1].protein == 1.5 && p.notes[0].contains("estimate"));
    }

    #[test]
    fn calories_in_kj_are_ignored() {
        let p = parse(r#"[{"food":"Süt","count":1,"grams_each":200,"protein":3,"carbs":4.7,"fat":1.5,"kcal":185}]"#, None).unwrap();
        assert_eq!(p.items[0].kcal, 89.0);
    }

    #[test]
    fn request_holds_the_photo_and_prompt() {
        let body: Value = serde_json::from_str(&photo_request("QUJD").body).unwrap();
        let parts = &body["contents"][0]["parts"];
        assert_eq!(parts[0]["inlineData"]["data"], "QUJD");
        assert!(parts[1]["text"].as_str().unwrap().contains("photo"));
    }
}
