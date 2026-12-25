# V2M — Video to Audio

اپلیکیشن اندرویدی **متن‌باز، رایگان، سبک و بدون تبلیغ** برای استخراج صدای ویدیوها به چند فرمت صوتی مختلف.

A lightweight, open-source, ad-free, 100% offline Android app for extracting audio from videos into multiple formats.

---

## امکانات / Features

- **چند فرمت خروجی / Multi-format export**
  - **MP3** (`128k / 192k / 256k / 320k`) — کدگذاری واقعی با `libmp3lame` (سازگار با صفحات حافظه ۱۶KB در اندروید ۱۵+) + تگ عنوان UTF-16 برای نمایش درست فارسی
  - **M4A (AAC)** (`کپی سریع بدون افت کیفیت` یا `128k / 192k / 256k`) — اگر ویدیو خودش AAC باشد، مستقیم و فوری remux می‌شود
  - **WAV** (`16-bit PCM` بدون فشرده‌سازی)
  - **FLAC** (بدون افت کیفیت)
  - **OGG (Opus)** (`64k / 96k / 128k / 192k` — روی اندروید ۱۰ به بالا با تبدیل نرخ نمونه‌برداری خودکار به 48kHz)
- **تبدیل دسته‌ای (Batch)** — انتخاب هم‌زمان چند ویدیو و پردازش در صف با Foreground Service و نوتیفیکیشن پیشرفت
- **برش ساده ابتدا/انتها (Trim)** — نوار فریم‌های ویدیو + دکمه‌های دقیق `±1s` + پخش نمونه صدا
- **دریافت مستقیم با Share** — ارسال یک یا چند ویدیو از گالری، تلگرام و فایل‌منیجر به V2M
- **حریم خصوصی واقعی** — هیچ مجوز `INTERNET`ی درخواست نمی‌شود؛ کاملاً آفلاین، بدون تبلیغ و بدون ردیابی
- **تغییر نام خروجی و حالت Mono** — مناسب پادکست، ویس و کاهش حجم
- **پشتیبانی کامل از فارسی (RTL) و انگلیسی (LTR)** + پوسته روشن/تاریک/سیستم
- **ذخیره امن در `Music/V2M`** با Scoped Storage (بدون نیاز به مجوز حافظه در اندروید ۱۰+)

---

## معماری / Stack

- **Kotlin + Jetpack Compose + Material 3** (Edge-to-Edge)
- **بدون FFmpeg سنگین** — موتور سبک بومی بر پایه `MediaExtractor` + `MediaCodec` + `MediaMuxer`
- **انکودر MP3:** [`kaushik-naik/TAndroidLame`](https://github.com/kaushik-naik/TAndroidLame) (تراز 16KB برای اندروید 15+)
- **نویسنده‌های خالص Kotlin:** `WavWriter`, `Id3v2TagWriter`, `OggOpusMuxer`, `PcmUtils` (دارای تست واحد)

---

## بیلد و اجرا / Build

1. پروژه را در **Android Studio** باز کنید (`c:\Users\Farzad\Desktop\v2m`).
2. اگر **Android SDK (API 35)** نصب نیست، از طریق **SDK Manager** نصب کنید.
3. بعد از Sync شدن Gradle، روی **Run** بزنید یا از ترمینال اجرا کنید:
   ```powershell
   gradle :app:assembleDebug
   gradle :app:testDebugUnitTest
   ```
   *(اگر می‌خواهید فایل `gradlew` اضافه شود، در Android Studio یا ترمینال با `gradle wrapper` بسازید.)*

---

## جایگزینی آیکون اختصاصی (pfp)

الان یک آیکون وکتور مینیمال موقت در مسیر زیر قرار دارد:
- `app/src/main/res/drawable/ic_launcher_foreground.xml`
- `app/src/main/res/drawable/ic_launcher_background.xml`

وقتی تصویر `pfp` را بفرستید، به‌راحتی به `mipmap-*` و Adaptive Icon تبدیل و جایگزین می‌شود (یا از Android Studio: راست‌کلیک روی `res` ← `New > Image Asset`).

---

## مجوز / License

پیشنهاد شده برای انتشار تحت **GPL-3.0** (سازگار با انتشار در GitHub و F-Droid). کتابخانه `libmp3lame` تحت مجوز **LGPL** استفاده شده است.
