//! Finds packaged foods by barcode or by brand and name.
//! The table comes from Open Food Facts (app/src/main/assets/products.tsv): products sold in Turkey first, then the most scanned ones worldwide.
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use serde_json::Value;

#[derive(Debug, Clone, PartialEq)]
pub struct Product {
    code: String,
    pub title: String,
    /// Weights of the whole pack. The same product often comes in several sizes.
    pub sizes: Vec<f64>,
    pub kcal: f64,
    pub protein: f64,
    pub carbs: f64,
    pub fat: f64,
    words: Vec<String>,
    turkish: bool,
}

struct Table {
    products: Vec<Product>,
    by_code: HashMap<String, usize>,
    /// How many products use a word. Rare words say more about which product it is.
    uses: HashMap<String, f64>,
}

static TABLE: OnceLock<Table> = OnceLock::new();

/// A product with one of these is a different product from the one without it.
const DECISIVE: [&[&str]; 6] = [
    &["light", "diyet", "diet", "hafif"],
    &["zero", "sekersiz", "sugarfree"],
    &["protein", "proteinli"],
    &["yagsiz", "skimmed"],
    &["yarim"],
    &["bitter", "dark"],
];
const NOISE: [&str; 22] = [
    "g", "gr", "kg", "ml", "cl", "l", "lt", "adet", "ve", "ile", "and", "with", "the", "of", "a", "de", "x", "li", "lu", "paket", "net", "tr",
];

/// Lower-case words without accents, so "ÜLKER" and "ulker" are the same.
fn words(text: &str) -> Vec<String> {
    let plain: String = text
        .to_lowercase()
        .chars()
        .filter(|c| !('\u{300}'..='\u{36f}').contains(c) && *c != '\'' && *c != '’')
        .map(|c| match c {
            'ı' | 'î' | 'í' | 'ï' => 'i',
            'ş' => 's',
            'ğ' => 'g',
            'ü' | 'û' | 'ú' => 'u',
            'ö' | 'ô' | 'ó' => 'o',
            'ç' => 'c',
            'â' | 'ä' | 'à' | 'á' => 'a',
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'ñ' => 'n',
            c if c.is_alphanumeric() => c,
            _ => ' ',
        })
        .collect();
    let mut out: Vec<String> = vec![];
    for w in plain.split_whitespace() {
        let number = w.starts_with(|c: char| c.is_ascii_digit());
        if !number && !NOISE.contains(&w) && !out.iter().any(|o| o == w) {
            out.push(w.into());
        }
    }
    out
}

/// Also accepts Turkish endings: "gofret" and "gofreti".
fn same(a: &str, b: &str) -> bool {
    let (short, long) = if a.len() < b.len() { (a, b) } else { (b, a) };
    short == long || (short.len() >= 4 && long.len() - short.len() <= 3 && long.starts_with(short))
}

fn has(list: &[String], word: &str) -> bool {
    list.iter().any(|w| same(w, word))
}

impl Product {
    #[allow(clippy::too_many_arguments)]
    fn new(code: &str, brand: &str, name: &str, grams: Option<f64>, kcal: f64, protein: f64, carbs: f64, fat: f64) -> Option<Product> {
        let energy = protein * 4.0 + carbs * 4.0 + fat * 9.0;
        let sane = [protein, carbs, fat].iter().all(|n| (0.0..=100.0).contains(n))
            && protein + carbs + fat <= 101.0
            && (energy * 0.7 - 15.0..=energy * 1.4 + 25.0).contains(&kcal);
        let words = words(&format!("{brand} {name}"));
        if !sane || name.trim().is_empty() || words.is_empty() {
            return None;
        }
        let repeats = self::words(brand).iter().all(|b| has(&self::words(name), b));
        let title = if repeats { name.trim().to_string() } else { format!("{} {}", brand.trim(), name.trim()) };
        Some(Product { code: code.trim_start_matches('0').into(), title, sizes: grams.into_iter().collect(), kcal, protein, carbs, fat, words, turkish: false })
    }

    fn from_line(line: &str) -> Option<Product> {
        let c: Vec<&str> = line.split('\t').collect();
        let [code, brand, name, grams, kcal, protein, carbs, fat, country] = c[..] else { return None };
        let n = |s: &str| s.parse::<f64>().ok();
        let p = Product::new(code, brand, name, n(grams), n(kcal)?, n(protein)?, n(carbs)?, n(fat)?)?;
        Some(Product { turkish: country == "tr", ..p })
    }

    /// One product in an answer from the Open Food Facts website.
    fn from_web(v: &Value) -> Option<Product> {
        let n = |key: &str| {
            let v = &v["nutriments"][key];
            v.as_f64().or_else(|| v.as_str()?.parse().ok())
        };
        let text = |key: &str| v[key].as_str().unwrap_or("");
        let name = if text("product_name_tr").is_empty() { text("product_name") } else { text("product_name_tr") };
        Product::new(
            text("code"),
            text("brands").split(',').next().unwrap_or(""),
            name,
            pack_grams(text("quantity")),
            n("energy-kcal_100g")?,
            n("proteins_100g")?,
            n("carbohydrates_100g")?,
            n("fat_100g")?,
        )
    }
}

/// "35 g", "1,5 L". Nothing for packs of several, such as "6 x 200 ml".
fn pack_grams(text: &str) -> Option<f64> {
    let t = text.to_lowercase().replace(',', ".");
    let t = t.trim();
    let end = t.find(|c: char| !c.is_ascii_digit() && c != '.')?;
    let unit = match t[end..].trim().trim_end_matches(['.', 'e', '℮']).trim() {
        "g" | "gr" | "ml" => 1.0,
        "cl" => 10.0,
        "kg" | "l" | "lt" => 1000.0,
        _ => return None,
    };
    t[..end].parse::<f64>().ok().map(|n| n * unit).filter(|g| (1.0..=5000.0).contains(g))
}

impl Product {
    /// The pack size closest to the weight the AI sees, unless none is near it.
    pub fn size_near(&self, grams: f64) -> Option<f64> {
        let off = |size: f64| (size / grams).ln().abs();
        self.sizes.iter().copied().min_by(|a, b| off(*a).total_cmp(&off(*b))).filter(|s| off(*s) < 0.35)
    }
}

fn build(tsv: &str) -> Table {
    let products: Vec<Product> = tsv.lines().filter_map(Product::from_line).collect();
    let mut uses = HashMap::new();
    let mut by_code = HashMap::new();
    for (i, p) in products.iter().enumerate() {
        by_code.entry(p.code.clone()).or_insert(i);
        for w in &p.words {
            *uses.entry(w.clone()).or_insert(0.0) += 1.0;
        }
    }
    Table { products, by_code, uses }
}

pub fn load(tsv: &str) {
    TABLE.get_or_init(|| build(tsv));
}

/// The digits, if the check digit at the end fits. The AI sometimes misreads one.
pub fn barcode(text: &str) -> Option<String> {
    let d: Vec<u32> = text.chars().filter_map(|c| c.to_digit(10)).collect();
    if ![8, 12, 13].contains(&d.len()) || d.iter().all(|n| *n == 0) {
        return None;
    }
    let sum: u32 = d.iter().rev().enumerate().map(|(i, n)| if i % 2 == 1 { n * 3 } else { *n }).sum();
    (sum % 10 == 0).then(|| d.iter().map(|n| n.to_string()).collect())
}

pub fn by_barcode(code: &str) -> Option<&'static Product> {
    let table = TABLE.get()?;
    table.by_code.get(code.trim_start_matches('0')).map(|i| &table.products[*i])
}

/// The best match in the built-in table.
pub fn find(brand: &str, name: &str) -> Option<Product> {
    let table = TABLE.get()?;
    best(&table.products, &table.uses, brand, name)
}

/// The best match in an answer from the website.
pub fn find_online(body: &str, code: Option<&str>, brand: &str, name: &str) -> Option<Product> {
    let v: Value = serde_json::from_str(body).ok()?;
    if let Some(p) = v.get("product") {
        let p = Product::from_web(p)?;
        return code.is_some_and(|c| c.trim_start_matches('0') == p.code).then_some(p);
    }
    let found: Vec<Product> = v["products"].as_array()?.iter().filter_map(Product::from_web).collect();
    let none = HashMap::new();
    best(&found, TABLE.get().map_or(&none, |t| &t.uses), brand, name)
}

fn best(products: &[Product], uses: &HashMap<String, f64>, brand: &str, name: &str) -> Option<Product> {
    let brand = words(brand);
    if brand.is_empty() {
        return None;
    }
    let mut wanted = brand.clone();
    wanted.extend(words(name).into_iter().filter(|w| !brand.contains(w)));
    let weight = |w: &str| (20_000.0 / uses.get(w).copied().unwrap_or(1.0)).ln().max(0.5);
    let total: f64 = wanted.iter().map(|w| weight(w)).sum();
    let kinds = |list: &[String]| -> HashSet<usize> {
        (0..DECISIVE.len()).filter(|i| DECISIVE[*i].iter().any(|d| list.iter().any(|w| w == d))).collect()
    };
    let wanted_kinds = kinds(&wanted);
    let mut top = 0.0;
    let mut equal: Vec<&Product> = vec![];
    for p in products {
        // The brand itself has to be there, whatever else fits.
        if !brand.iter().all(|b| has(&p.words, b)) || kinds(&p.words) != wanted_kinds {
            continue;
        }
        let common: f64 = wanted.iter().filter(|w| has(&p.words, w)).map(|w| weight(w)).sum();
        let extra: f64 = p.words.iter().filter(|w| !has(&wanted, w)).map(|w| weight(w)).sum();
        let score = common / (total + extra * 0.6);
        if score < 0.55 || score < top - 1e-9 {
            continue;
        }
        if score > top + 1e-9 {
            equal.clear();
            top = score;
        }
        equal.push(p);
    }
    // Recipes differ between countries.
    if equal.iter().any(|p| p.turkish) {
        equal.retain(|p| p.turkish);
    }
    // Volunteers type the table, so of equal matches take the one most like all the others, not one with a typo.
    let apart = |a: &Product, b: &Product| {
        (a.kcal - b.kcal).abs() / 9.0 + (a.protein - b.protein).abs() + (a.carbs - b.carbs).abs() + (a.fat - b.fat).abs()
    };
    let typical = equal.iter().map(|a| (equal.iter().map(|b| apart(a, b)).sum::<f64>(), *a)).min_by(|a, b| a.0.total_cmp(&b.0))?.1;
    let mut product = typical.clone();
    product.sizes = equal.iter().flat_map(|p| p.sizes.iter().copied()).collect();
    Some(product)
}

#[cfg(test)]
pub mod tests {
    use super::*;

    /// The real table from the app.
    pub fn load_real() {
        load(include_str!("../../app/src/main/assets/products.tsv"));
    }

    #[test]
    fn finds_products_the_way_people_write_them() {
        load_real();
        let title = |b: &str, n: &str| find(b, n).map(|p| p.title.clone()).unwrap_or_default();
        let wafer = find("ÜLKER", "Çikolatalı Gofret").unwrap();
        assert!((5.0..8.0).contains(&wafer.protein) && wafer.size_near(35.0) == Some(36.0), "{wafer:?}");
        assert_eq!(find("ulker", "cikolatali gofreti 36 g"), Some(wafer));
        assert_eq!(find("Coca-Cola", "").unwrap().size_near(100.0), None);
        assert_eq!(title("Torku", "Banada"), "Torku Banada");
        assert_eq!(title("Sütaş", "Ayran"), "Sütaş Ayran");
        assert_eq!(title("Kinder", "Bueno").to_lowercase(), "kinder bueno");
        assert!(title("Eti", "Crax Sade Çubuk Kraker").contains("Crax Sade"));
    }

    #[test]
    fn rather_nothing_than_the_wrong_product() {
        load_real();
        assert_eq!(find("Ülker", "Mercimek Çorbası"), None);
        assert_eq!(find("Yokböylemarka", "Çikolatalı Gofret"), None);
        assert_eq!(find("", "Ayran"), None);
        let zero = find("Coca-Cola", "Zero Sugar").unwrap();
        assert!(zero.kcal < 5.0, "{zero:?}");
        let normal = find("Coca-Cola", "").unwrap();
        assert!((35.0..=45.0).contains(&normal.kcal), "{normal:?}");
    }

    #[test]
    fn checks_barcodes() {
        load_real();
        assert_eq!(barcode("8 690504 028536").as_deref(), Some("8690504028536"));
        assert_eq!(barcode("8690504028537"), None);
        assert_eq!(barcode("123"), None);
        assert!(by_barcode("8690504028536").unwrap().title.contains("Dido"));
    }

    #[test]
    fn reads_the_website() {
        let one = r#"{"status":1,"product":{"code":"8690504028536","product_name":"Dido","brands":"Ülker","quantity":"35 g","nutriments":{"energy-kcal_100g":529,"proteins_100g":"7.3","carbohydrates_100g":57,"fat_100g":30}}}"#;
        let p = find_online(one, Some("8690504028536"), "", "").unwrap();
        assert_eq!((p.sizes, p.protein), (vec![35.0], 7.3));
        assert_eq!(find_online(one, Some("8690504135913"), "", ""), None);
        assert_eq!(find_online("<html>503", None, "Ülker", "Dido"), None);
        assert_eq!(pack_grams("1,5 L"), Some(1500.0));
        assert_eq!(pack_grams("6 x 200 ml"), None);
    }
}
