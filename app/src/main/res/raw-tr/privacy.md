# Gizlilik politikası

Food Log ve Food Log Lite için geçerlidir. Son güncelleme: 28 Aralık 2026

## Kısaca

- Geliştirici (Kriokss) senden hiçbir veri toplamaz, almaz, satmaz ve paylaşmaz. Uygulamanın kendi sunucusu, hesabı, reklamı ve kullanım takibi yoktur.
- Günlüğün telefonunda tutulur.
- Yapay zekâ tahmini istediğinde fotoğraf veya yiyecek adı doğrudan telefonundan Google'a gider. Uygulamanın tanımadığı paketli ürünler Open Food Facts'te aranır.
- Uygulama yaklaşık günde bir kez GitHub'a yeni sürüm olup olmadığını sorar.

## Telefonunda tutulanlar

- Yazdığın yiyecekler, öğünler, kalori ve besin değerleri
- Hedeflerin, cinsiyetin, doğum yılın, boyun, kilon ve hareket düzeyin
- Adım sayın ve yaktığın kalori
- Gemini API anahtarın
- Kamerayla çektiğin son fotoğraf, geçici dosya olarak
- İndirilen güncelleme, geçici dosya olarak

## Google'a gidenler

- Yapay zekâ tahmini istediğinde küçültülmüş fotoğraf veya yazdığın yiyecek adı ve gramı, senin API anahtarınla Google'ın Gemini API hizmetine gönderilir. Fotoğrafın konum bilgisi gönderilmeden önce silinir. Günlüğün, kilon, boyun ve adımların gönderilmez.
- Yiyecek ekleme ekranını açtığında uygulama, tahmin hızlı gelsin diye Google'ın sunucusuna boş bir bağlantı açar. Her internet bağlantısında olduğu gibi Google IP adresini görebilir.
- Google bu verileri kendi şartlarına göre işler. Ücretsiz katmanda gönderilenler Google'ın ürünlerini geliştirmek için kullanılabilir ve insanlar tarafından incelenebilir. Fotoğrafta yüz, belge veya başka kişisel bilgi olmamasına dikkat et.
- Gemini API şartları: https://ai.google.dev/gemini-api/terms
- Google gizlilik politikası: https://policies.google.com/privacy

## Open Food Facts'e gidenler

- Uygulamanın içinde Open Food Facts'ten alınmış bir ürün listesi vardır. Bu listede arama telefonunda yapılır, hiçbir yere veri gitmez.
- Tahmindeki paketli ürün listede yoksa ve değerleri etiketten okunamadıysa ürünün markası ve adı ya da barkodu Open Food Facts sitesinde aranır. Fotoğrafın, günlüğün ve API anahtarın gönderilmez. Site IP adresini görebilir.
- Open Food Facts, Fransa'da kâr amacı gütmeyen bir kuruluştur: https://world.openfoodfacts.org/privacy

## GitHub'a gidenler

- Uygulama, güncelleme bulmak için açıldığında yaklaşık günde bir kez ve Ayarlar'ı açtığında GitHub'a en yeni sürümü sorar. Güncelleme yalnızca sen güncelleme düğmesine dokunduğunda GitHub'dan indirilir.
- Seninle veya günlüğünle ilgili hiçbir şey gönderilmez. Her internet bağlantısında olduğu gibi GitHub IP adresini görebilir.
- GitHub bir Microsoft şirketidir: https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement

## Adımlar ve sağlık verileri

- Adımlar, izin verirsen Google Play Hizmetleri'nden ve telefonun adım sensöründen okunur. Google Play Hizmetleri Google'ın hizmetidir ve Google'ın gizlilik politikasına bağlıdır.
- Food Log, izin verirsen Health Connect'ten adım ve aktif kalori okur, oraya hiçbir şey yazmaz. Food Log Lite Health Connect kullanmaz.
- Bu veriler yalnızca yaktığın kaloriyi göstermek için kullanılır. Gemini'ye, geliştiriciye veya reklam verenlere gönderilmez.

## Yedekler ve dışa aktarma

- Telefonunda Android yedeklemesi açıksa Android, günlüğünü senin Google hesabına yedekleyebilir. API anahtarın yedeğe girmez. Yedeklemeyi telefonunun ayarlarından kapatabilirsin.
- CSV dosyası yalnızca sen istediğinde ve senin seçtiğin yere kaydedilir.

## İzinler

- İnternet: yapay zekâ tahmini, ürün arama ve güncelleme
- Uygulama yükleme: yalnızca uygulamanın kendi güncellemelerini kurmak için. Android her seferinde sana sorar
- Fiziksel aktivite: adım sayma
- Health Connect (yalnızca Food Log): adım ve aktif kalori okuma

İzinleri telefonunun ayarlarından istediğin zaman geri alabilirsin.

## Verilerini silme

Kayıtları uygulamadan tek tek silebilirsin. Hepsini silmek için uygulamanın verilerini temizle ya da uygulamayı kaldır. Google hesabındaki yedekleri Google hesabından silebilirsin. Geliştiricide verin olmadığı için onun gösterebileceği veya silebileceği bir kayıt yoktur.

## Yaş

Uygulama 18 yaşından küçükler için değildir.

## Değişiklikler ve iletişim

Bu metin değişirse yeni hâli uygulamanın sayfasında ve yeni sürümde yer alır. Soruların için: https://github.com/Kriokss/food-log/issues

Bu sayfa herkese açıktır, oraya kişisel veya sağlık bilgisi yazma.
