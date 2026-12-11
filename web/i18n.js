import { MORE } from './i18n-more.js';
// Port of strings.xml (values / values-en). Default TR (like LocaleHelper).

const p2 = (n) => String(n).padStart(2, '0');
const p3 = (n) => String(n).padStart(3, '0');

const S = {
  tr: {
    hud_unit: 'LPR // MOBIL BIRIM 2893',
    hud_rec_live: 'KAYIT // CANLI',
    hud_rec_idle: 'KAYIT // BEKLEMEDE',
    hud_counts: (v, m, p) => `ARAC ${p3(v)}   HAREKETLI ${p2(m)}   PLAKA ${p2(p)}`,
    hud_fcw_warning: 'DIKKAT // YAKLASAN ARAC',
    hud_animal_warning: 'DIKKAT // HAYVAN',
    hud_ped_warning: 'DIKKAT // YAYA',
    hud_moving: 'HAREKETLI',
    hud_stopped: 'DURUYOR',
    hud_host_vehicle: 'ONUMUZDEKI ARAC',
    hud_match_conf: (c) => `ESLESME // GUVEN ${c.toFixed(2)}`,
    hud_recent_reads: 'SON OKUMALAR',
    hud_bottom: (v, m, p, c, f, z) => `LPR // ARAC ${v}  HAR ${m}  PLK ${p}  KAP ${c}  FPS ${f}  ZOOM ${z.toFixed(1)}x`,
    btn_rec: 'KAYIT', btn_stop: 'DUR', btn_save: 'KAYDET', lang_title: 'Dil',
    a11y_quality: 'Video kalitesi ve FPS',
    hud_mph: 'MPH',
    hud_gps_lost: 'GPS YOK // TAHMINI',
    hud_headway_warning: (s) => `TAKIP MESAFESI KISA // ${s.toFixed(1)} SN`,
    loc_gate: 'Konum izni gerekli. TrafficAI konum olmadan acilmaz: ulkene gore ayarlar (plaka bicimi, hiz birimi, dil) ve GPS hizi icin. Konum telefondan cikmaz, yalnizca ulke kodu saklanir.\nIzin vermek icin dokun (reddettiysen: Ayarlar > Safari > Konum).',
    a11y_gps_on: 'GPS hiz acik, kapatmak icin dokun',
    a11y_gps_off: 'GPS hiz kapali, acmak icin dokun',
    toast_gps_on: 'GPS acildi // hiz ve HAREKETLI/DURAN GPS ile',
    toast_gps_off: 'GPS kapatildi',
    toast_gps_denied: 'Konum izni gerekli',
    toast_gps_disabled: 'Konum alinamadi // ayarlardan konumu ac',
    hud_kmh: 'KM/SA',
    hud_gps_wait: 'GPS ARANIYOR',
    a11y_record_start: 'Video kaydını başlat',
    a11y_record_stop: 'Video kaydını durdur',
    a11y_save_video: 'Videoyu kaydet',
    a11y_zoom_out: 'Yakınlaştırmayı azalt',
    a11y_zoom_in: 'Yakınlaştırmayı artır',
    a11y_language: 'Görüntüleme dilini değiştir',
    a11y_show_controls: 'Kamera kontrollerini göster',
    a11y_hide_controls: 'Kamera kontrollerini gizle',
    toast_camera_required: 'Kamera izni gerekli. Ayarlar > Safari > Kamera: İzin Ver',
    toast_saved: 'Kaydedildi',
    toast_camera_failed: 'Kamera baslatilamadi',
    toast_fps_fallback: (q) => `${q} icin 60 FPS bu tarayicida yok // 30 FPS. 60 FPS icin 720p sec`,
    toast_model_failed: 'Model yuklenemedi',
    toast_rec_started: 'Kayit basladi',
    toast_rec_failed: 'Kayit baslatilamadi',
    toast_rec_done: 'Kayit bitti // KAYDET ile Fotograflar\'a kaydet',
    toast_rec_empty: 'Kayit dosyasi olusmadi',
    toast_save_failed: 'Kaydedilemedi',
    toast_save_again: 'Kayit hazir // KAYDET\'e tekrar dokun',
    toast_share_hint: '"Videoyu Kaydet" secin',
    toast_lang_rec: 'Kayit sirasinda dil degistirilemez',
    status_loading: 'MODELLER YUKLENIYOR',
    status_model_failed: 'MODEL YUKLENEMEDI',
    status_tap: 'BASLATMAK ICIN DOKUN',
    status_camera: 'KAMERA IZNI BEKLENIYOR',
    status_https: 'KAMERA ICIN HTTPS GEREKLI\nSayfayi https:// adresinden acin',
    status_nocam: 'BU TARAYICI KAMERAYI DESTEKLEMIYOR\nLinki Safari\'de acin (iPhone) ya da Chrome\'da (Android)',
    status_old_ios: 'iOS 16.4 VEYA UZERI GEREKLI\nAyarlar > Genel > Yazilim Guncelleme',
    status_retry: 'Tekrar denemek icin dokun',
    toast_rec_limit: '10 dk siniri: kayit durdu // KAYDET ile kaydet, sonra yeniden KAYIT',
    install_title: 'Ana ekrana ekle',
    install_sub: 'Tam ekran, kendi ikonuyla açılır; internetsiz de çalışır.',
    install_steps: 'Paylaş {share} → Ana Ekrana Ekle',
    install_btn: 'Yükle',
    menu_title: 'KALITE · FPS',
    menu_about: 'Hakkında ve lisanslar',
    about_text: 'Bu uygulama özgür yazılımdır ve GNU AGPL-3.0 lisansı altında dağıtılır. Hiçbir garanti verilmez. Sertifikalı bir güvenlik sistemi değildir; sürerken telefonu kullanmayın.',
    about_source: 'Kaynak kod',
    about_licenses: 'Lisanslar',
    about_close: 'Kapat',
    cc_title: 'Plaka ülkesi',
    btn_plates: 'PLAKA',
    a11y_plates: 'Kaydedilen plakalar',
    plates_title: 'Kaydedilen plakalar',
    plates_where: (n) => `${n} plaka · yalnızca bu cihazda (tarayıcı belleği) saklanır, 24 saat içinde silinir. CSV ile dışa aktarabilirsin.`,
    plates_empty: 'Henüz kaydedilen plaka yok. Bir plaka en az 2 kez aynı okununca buraya eklenir.',
    plates_csv: 'CSV indir',
    plates_rec: (o) => `kayıt ${o}`,
    cc_note: 'Ülke konumuna göre otomatik seçilir. Başka bir ülkenin plakasını okumak için buradan seç. Uygulama yeniden açılınca yine konuma göre seçilir. Listede plakası okunabilen ülkeler var: Türkiye ve 42 Avrupa ülkesi.',
    cc_auto: (c) => `Otomatik (konuma göre): ${c}`,
    toast_country: (c) => `Plaka ülkesi: ${c}`,
    a11y_country: (c) => `Ülke: ${c}, plaka kuralını değiştirmek için dokun`,
  },
  en: {
    hud_unit: 'LPR // MOBILE UNIT 2893',
    hud_rec_live: 'REC // LIVE',
    hud_rec_idle: 'REC // IDLE',
    hud_counts: (v, m, p) => `VEH ${p3(v)}   MOVING ${p2(m)}   PLATE ${p2(p)}`,
    hud_fcw_warning: 'CAUTION // CLOSING VEHICLE',
    hud_animal_warning: 'CAUTION // ANIMAL',
    hud_ped_warning: 'CAUTION // PEDESTRIAN',
    hud_moving: 'MOVING',
    hud_stopped: 'STOPPED',
    hud_host_vehicle: 'HOST VEHICLE',
    hud_match_conf: (c) => `MATCH // CONF ${c.toFixed(2)}`,
    hud_recent_reads: 'RECENT READS',
    hud_bottom: (v, m, p, c, f, z) => `LPR // VEH ${v}  MOV ${m}  PLT ${p}  CAP ${c}  FPS ${f}  ZOOM ${z.toFixed(1)}x`,
    btn_rec: 'REC', btn_stop: 'STOP', btn_save: 'SAVE', lang_title: 'Language',
    a11y_quality: 'Video quality and FPS',
    hud_mph: 'MPH',
    hud_gps_lost: 'NO GPS // ESTIMATED',
    hud_headway_warning: (s) => `FOLLOWING TOO CLOSE // ${s.toFixed(1)} S`,
    loc_gate: 'Location permission required. TrafficAI does not open without it: it sets things up for your country (plate format, speed unit, language) and gives the GPS speed. Your location never leaves the phone; only the country code is kept.\nTap to allow (if you denied it: Settings > Safari > Location).',
    a11y_gps_on: 'GPS speed on, tap to turn off',
    a11y_gps_off: 'GPS speed off, tap to turn on',
    toast_gps_on: 'GPS on // speed and MOVING/STOPPED from GPS',
    toast_gps_off: 'GPS off',
    toast_gps_denied: 'Location permission required',
    toast_gps_disabled: 'No location // turn location on in settings',
    hud_kmh: 'KM/H',
    hud_gps_wait: 'GPS SEARCHING',
    a11y_record_start: 'Start video recording',
    a11y_record_stop: 'Stop video recording',
    a11y_save_video: 'Save video',
    a11y_zoom_out: 'Zoom out',
    a11y_zoom_in: 'Zoom in',
    a11y_language: 'Change display language',
    a11y_show_controls: 'Show camera controls',
    a11y_hide_controls: 'Hide camera controls',
    toast_camera_required: 'Camera permission required. Settings > Safari > Camera: Allow',
    toast_saved: 'Saved',
    toast_camera_failed: 'Camera failed to start',
    toast_fps_fallback: (q) => `${q} at 60 FPS is not available in this browser // 30 FPS. Pick 720p for 60 FPS`,
    toast_model_failed: 'Model failed to load',
    toast_rec_started: 'Recording started',
    toast_rec_failed: 'Recording failed to start',
    toast_rec_done: 'Recording finished // SAVE to Photos',
    toast_rec_empty: 'Recording file not created',
    toast_save_failed: 'Could not save',
    toast_save_again: 'Recording ready // tap SAVE again',
    toast_share_hint: 'Choose "Save Video"',
    toast_lang_rec: 'Language cannot change while recording',
    status_loading: 'LOADING MODELS',
    status_model_failed: 'MODEL LOAD FAILED',
    status_tap: 'TAP TO START',
    status_camera: 'WAITING FOR CAMERA PERMISSION',
    status_https: 'CAMERA NEEDS HTTPS\nOpen the page via https://',
    status_nocam: 'THIS BROWSER HAS NO CAMERA SUPPORT\nOpen the link in Safari (iPhone) or Chrome (Android)',
    status_old_ios: 'iOS 16.4 OR LATER REQUIRED\nSettings > General > Software Update',
    status_retry: 'Tap to try again',
    toast_rec_limit: '10 min limit: recording stopped // SAVE it, then REC again',
    install_title: 'Add to Home Screen',
    install_sub: 'Opens full screen from its own icon and works offline.',
    install_steps: 'Share {share} → Add to Home Screen',
    install_btn: 'Install',
    menu_title: 'QUALITY · FPS',
    menu_about: 'About & licenses',
    about_text: 'This app is free software, distributed under the GNU AGPL-3.0 license, with no warranty. It is not a certified safety system; do not use the phone while driving.',
    about_source: 'Source code',
    about_licenses: 'Licenses',
    about_close: 'Close',
    cc_title: 'Plate country',
    btn_plates: 'PLATES',
    a11y_plates: 'Saved plates',
    plates_title: 'Saved plates',
    plates_where: (n) => `${n} plates · kept only on this device (browser storage), deleted within 24 hours. Export them as CSV.`,
    plates_empty: 'No saved plates yet. A plate is added here once it is read the same way at least twice.',
    plates_csv: 'Download CSV',
    plates_rec: (o) => `rec ${o}`,
    cc_note: "The country is picked automatically from your location. To read another country's plates, pick it here. When the app opens again it follows the location again. The list has the countries whose plates the app can read: Turkey and 42 European countries.",
    cc_auto: (c) => `Automatic (location): ${c}`,
    toast_country: (c) => `Plate country: ${c}`,
    a11y_country: (c) => `Country: ${c}, tap to change the plate rules`,
  },
};

/** App languages by their own names (same list as Android's LocaleHelper.LANGS). */
export const LANGS = {
  tr: 'Türkçe', en: 'English', es: 'Español', zh: '中文', hi: 'हिन्दी', ar: 'العربية', fr: 'Français', de: 'Deutsch',
  it: 'Italiano', pt: 'Português', ru: 'Русский', pl: 'Polski', nl: 'Nederlands', uk: 'Українська', ro: 'Română',
  el: 'Ελληνικά', sv: 'Svenska',
};

// 'lang' = picked in the language list; 'lang_auto' = from the country (only while nothing is picked).
const known = (l) => (l in LANGS ? l : null);
let lang = known(localStorage.getItem('lang')) ?? known(localStorage.getItem('lang_auto')) ?? 'tr';
document.documentElement.lang = lang;
/** Language from the country; false when the user picked one or nothing changes. */
export function setAutoLang(l) {
  if (localStorage.getItem('lang') != null || !known(l)) return false;
  localStorage.setItem('lang_auto', l);
  if (l === lang) return false;
  lang = l;
  document.documentElement.lang = lang;
  return true;
}

/** Fills Android format specifiers (%1$s, %2$02d, %1$.2f, %.1f) of the generated translations. */
function fmt(s, args) {
  let next = 0;
  return s.replace(/%(?:(\d+)\$)?(0?\d+)?(?:\.(\d+))?([sdf])/g, (_, pos, width, prec, type) => {
    const a = args[pos ? +pos - 1 : next++];
    if (type === 'f') return Number(a).toFixed(prec ? +prec : 6);
    if (type === 'd') return String(Math.trunc(a)).padStart(width ? +width : 0, width?.startsWith('0') ? '0' : ' ');
    return String(a);
  });
}

export const t = (key, ...args) => {
  const own = S[lang]?.[key];
  if (own !== undefined) return typeof own === 'function' ? own(...args) : own;
  const more = MORE[lang]?.[key];
  if (more !== undefined) return fmt(more, args);
  const v = S.en[key]; // not translated: English
  return typeof v === 'function' ? v(...args) : v;
};
export const getLang = () => lang;
/** Picked in the language list: kept, and the country no longer changes it. */
export function setLang(l) {
  if (!known(l)) return;
  lang = l;
  localStorage.setItem('lang', lang);
  document.documentElement.lang = lang;
}
