<p align="center"><img src="docs/icon.svg" width="112" alt="Food Log Lite simgesi"></p>
<h1 align="center">Food Log Lite</h1>
<p align="center">Android için küçük, reklamsız bir kalori takip uygulaması.</p>
<p align="center"><a href="https://github.com/Kriokss/food-log-lite/releases/latest"><b>APK'yı indir</b></a></p>

<p align="center">
  <img src="docs/day.png" width="24%" alt="Gün: kalan kalori, besin değerleri ve öğünler">
  <img src="docs/estimate.png" width="24%" alt="Yiyecekleri tek tek listeleyen yapay zekâ tahmini">
  <img src="docs/add.png" width="24%" alt="Yiyecek ekleme">
  <img src="docs/progress.png" width="24%" alt="7 günlük ilerleme">
</p>
<p align="center"><sub>Ekran görüntülerinde örnek veriler var.</sub></p>

## Food Log'dan farkı

Bu, [Food Log](https://github.com/Kriokss/food-log) uygulamasının eski telefonlar için hazırlanmış Lite sürümüdür.

| Özellik | Food Log | Food Log Lite |
| --- | --- | --- |
| Android | 13 ve üstü | 9, 10, 11 ve 12 |
| 32 bit telefonlar | Yok | Var |
| Health Connect | Var | Yok, adımlar Google Play Hizmetleri'nden ve telefonun sensöründen okunur |
| Dil seçimi | Android'in uygulama dili ayarıyla | Uygulamanın kendi ayarıyla |
| Fotoğraf seçme | Android'in fotoğraf seçicisi | Eski telefonlarda dosya seçici |
| Bulanık çubuklar ve pencereler | Var | Yok |
| APK boyutu | 6,6 MB | 8,2 MB (32 bit desteği yüzünden) |

Bunların dışında tasarım, hesaplamalar ve yapay zekâ tahmini aynıdır.

## Neler yapıyor

- Yiyeceği elle yaz ya da fotoğrafını çek veya galeriden seç: Gemini fotoğraftaki her yiyeceği kalorisi ve besin değerleriyle listeler.
- Paketli ürünlerde etiketi okur, markayı uygulamanın içindeki 37.000 ürünlük listede ve gerekirse [Open Food Facts](https://world.openfoodfacts.org) sitesinde arar.
- Günlük hedefini ve kalori açığını boyuna, kilona, yaşına ve hareketine göre hesaplar.
- Adımlarını sayar ve yaktığın kaloriye ekler. Arka planda saymak için telefonda güncel Google Play Hizmetleri gerekir.
- 7 ve 30 günlük ilerlemeyi ve kilo grafiğini gösterir, kayıtları CSV olarak dışa aktarır.
- Yeni sürüm çıkınca haber verir, Ayarlar'dan indirip kurabilirsin.
- Türkçe ve İngilizce kullanılabilir.

Günlük, telefondaki bir veritabanında kalır. Fotoğraflar ve yiyecek adları yalnızca tahmin istediğinde Gemini API'ye gider. Listede olmayan paketli ürünlerin adı veya barkodu Open Food Facts'te aranır. Sayılar tahmindir, tıbbi tavsiye değildir.

## Kurulum

1. [Sürümler](https://github.com/Kriokss/food-log-lite/releases/latest) sayfasından `foodlog-lite.apk` dosyasını indir ve telefonda aç.
2. Android sorarsa bu kaynaktan yüklemeye izin ver.
3. Fotoğraf tahmini için Ayarlar'a kendi Gemini API anahtarını gir. Uygulamanın içinde anahtar yoktur.

Food Log ile aynı uygulama sayılır, ikisi aynı telefona birlikte kurulmaz. Telefonun sonradan Android 13 olursa Food Log'u bunun üstüne kur.

## Ücretsiz Gemini API anahtarı

**Neden gerekli?**
Fotoğraf tahminini Google'ın yapay zekâsı Gemini yapar. Anahtar, isteklerin senin Google hesabınla gönderilmesini sağlar. Anahtar olmadan da yiyecekleri değerleriyle elle yazabilirsin.

**Ücretli mi?**
Hayır. Yeni hesaplar ücretsiz katmanla başlar ve kart bilgisi gerekmez. Kullanım sınırı vardır, dolarsa bir süre bekleyip yeniden dene. Google AI Studio'da faturalandırmayı (**Set up billing**) açmadığın sürece ücret alınmaz.

**Nasıl alırım?**

1. [Google AI Studio'nun anahtar sayfasını](https://aistudio.google.com/apikey) aç ve Google hesabınla giriş yap.
2. İlk girişte kullanım şartlarını kabul et. Google yeni kullanıcılara bir proje ve anahtarı kendiliğinden oluşturur.
3. Listede anahtar yoksa **Create API key** düğmesine bas.
4. Anahtarı kopyala.
5. Food Log Lite'ta **Ayarlar**'ı aç, anahtarı **Gemini API anahtarı** alanına yapıştır ve **Kaydet**'e bas.

**Çalışmıyorsa ne yapmalıyım?**
Yeni anahtarın etkinleşmesi bir dakika kadar sürebilir. Anahtarı başında ve sonunda eksik kalmadan kopyaladığından emin ol.

**Bilmem gereken bir şey var mı?**
Anahtarını kimseyle paylaşma. Google, Gemini API için 18 yaş şartı koyar. Ücretsiz katmanda gönderilen fotoğraf ve yazıları ürünlerini geliştirmek için kullanabilir ve insanlara inceletebilir. Avrupa Ekonomik Alanı, İsviçre ve Birleşik Krallık'ta yalnızca faturalandırması açık (ücretli) bir projenin anahtarını kullan. Ayrıntılar [kullanım şartlarında](https://ai.google.dev/gemini-api/terms).

## Kullanılanlar

| Bölüm | Kullanılan |
| --- | --- |
| Hesaplamalar, kayıt, yapay zekâ istekleri (`core/`) | [Rust](https://www.rust-lang.org) 2024 |
| Ekranlar, kamera, ağ, adımlar (`app/`) | [Kotlin](https://kotlinlang.org) 2.5, [Jetpack Compose](https://developer.android.com/compose) ve Material 3 |
| Veritabanı | SQLite ([rusqlite](https://github.com/rusqlite/rusqlite) ile) |
| Rust ve Kotlin bağlantısı | [jni](https://github.com/jni-rs/jni-rs), JSON için [serde](https://serde.rs) |
| Yiyecek tanıma | [Google Gemini API](https://ai.google.dev) |
| Paketli ürün değerleri | [Open Food Facts](https://world.openfoodfacts.org) ([ODbL](https://opendatacommons.org/licenses/odbl/1-0/)) |
| Adım sayma | Google Play Hizmetleri (Fitness) ve telefonun adım sensörü |
| Derleme araçları | Gradle 9.9.4, Android Gradle Plugin 9.5.3, Android SDK 37.1, NDK 30, JDK 17 |

## Kendin derle

Yukarıdaki derleme araçlarını ve Rust'ı kur. `ANDROID_HOME` değişkenini SDK klasörüne ayarla, sonra:

```
rustup target add aarch64-linux-android armv7-linux-androideabi
gradle :app:assembleLiteRelease
```

APK `app/build/outputs/apk/lite/release/` klasöründe oluşur. Kendi debug anahtarınla imzalanır, yayımlamadan önce kendi sürüm anahtarını kullan.

Çekirdeğin testleri: `cd core && cargo test --lib`

## Yasal

- [Kullanıcı sözleşmesi](app/src/main/res/raw-tr/terms.md) ([English](app/src/main/res/raw/terms.md))
- [Gizlilik politikası](app/src/main/res/raw-tr/privacy.md) ([English](app/src/main/res/raw/privacy.md))
- [Açık kaynak lisansları](app/src/main/res/raw/licenses.md)

Geliştirici senden hiçbir veri toplamaz. Yapay zekâ tahmini istediğinde fotoğraf veya yiyecek adı senin anahtarınla Google'a gider, tanınmayan paketli ürünler Open Food Facts'te aranır. Uygulama günde bir kez GitHub'a yeni sürüm olup olmadığını sorar. Uygulama 18 yaş ve üstü içindir, tıbbi tavsiye vermez ve Google ile bağlantılı değildir.

© 2026 Kriokss. Tüm hakları saklıdır. Kişisel kullanım ücretsizdir, ayrıntılar [LICENSE](LICENSE) dosyasında.
