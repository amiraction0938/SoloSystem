# Solo System

اپلیکیشن اندروید ورزشی/کالری با مأموریت‌های روزانه، سیستم سطح و XP، محاسبهٔ کالری و مربی هوشمند (Gemini از طریق یک Cloudflare Worker).

- `applicationId`: `com.solosystem.hunter`
- `minSdk 24` (Android 7.0) · `targetSdk / compileSdk 34`
- Kotlin 1.9.24 · AGP 8.5.2 · Gradle 8.7 · JDK 17
- تنها وابستگی: `androidx.core:core-ktx` (UI کاملاً با View های برنامه‌نویسی‌شده ساخته شده)

## ساخت APK

### روش ۱ — GitHub Actions (پیشنهادی، بدون نیاز به نصب چیزی)

```bash
git tag v1.0.1
git push origin v1.0.1
```

یا از تب **Actions → Build and Release → Run workflow**. خروجی: `SoloSystem-vX.Y.Z.apk` (Release) و `...-debug.apk` در بخش Releases و Artifacts.
CI قبل از انتشار امضای APK را با اثرانگشت مورد انتظار مقایسه می‌کند و اگر فرق داشت Build را رد می‌کند.

### روش ۲ — ساخت محلی

پیش‌نیاز: JDK 17 و Android SDK (platform 34 + build-tools).

```bash
# یک‌بار (اگر app/release.jks وجود ندارد):
base64 --decode app/release.jks.b64 > app/release.jks

./gradlew testDebugUnitTest          # تست‌ها
./gradlew assembleRelease            # -> app/build/outputs/apk/release/app-release.apk
./gradlew assembleDebug              # -> app/build/outputs/apk/debug/app-debug.apk

# با نسخهٔ مشخص:
./gradlew assembleRelease -PappVersion=1.0.1
```

> `versionCode` به‌صورت پیش‌فرض همان زمان یونیکس (ثانیه) است؛ دقیقاً همان چیزی که CI استفاده می‌کند. هرگز عدد کوچک (مثلاً `1`) نده، وگرنه اندروید نصب روی نسخهٔ جدیدتر را به‌عنوان Downgrade رد می‌کند.

## سیاست امضا (مهم‌ترین نکتهٔ نصب)

اندروید فقط وقتی APK جدید را روی نسخهٔ نصب‌شده قبول می‌کند که **با همان کلید** امضا شده و `versionCode` آن **کمتر نشده** باشد.
در غیر این صورت فقط پیام کلی «App not installed» نشان می‌دهد.

- فقط **یک** کلید وجود دارد: `app/release.jks.b64` (PKCS12، alias `solo`). فایل `app/release.jks` همان محتوای decode‌شده است.
- اثرانگشت SHA-256 (باید همیشه همین باشد):
  `D7:5E:46:D8:33:A4:D4:63:24:BB:61:C2:86:8A:E6:20:AF:A4:24:66:69:F2:45:DA:D4:E8:78:23:18:0C:69:83`
- Debug و Release عمداً با همین کلید امضا می‌شوند تا روی هم نصب شوند.

### ⚠️ هشدار امنیتی

keystore و رمز آن داخل ریپو است. اگر ریپو عمومی است، هر کسی می‌تواند APK با همین امضا بسازد.
راه‌حل اصولی (بدون خراب‌کردن نصب‌های فعلی، باید توسط مالک پروژه انجام شود):

1. `ANDROID_KEYSTORE_B64`، `ANDROID_KEYSTORE_PASSWORD`، `ANDROID_KEY_ALIAS`، `ANDROID_KEY_PASSWORD` را در **Settings → Secrets → Actions** بگذار (CI خودکار از آن‌ها استفاده می‌کند).
2. بعد `git rm --cached app/release.jks app/release.jks.b64` و commit (فایل‌ها را جای امن نگه دار).

تعویض خود کلید باعث می‌شود همهٔ کاربران فعلی مجبور شوند یک‌بار برنامه را حذف و دوباره نصب کنند (و پیشرفت بازی پاک می‌شود)، پس فقط آگاهانه انجامش بده و `EXPECTED_CERT_SHA256` در `build.yml` را هم عوض کن.

## عیب‌یابی «برنامه نصب نمی‌شود»

دلیل دقیق را با adb ببین:

```bash
adb install -r app-release.apk
```

| پیام | علت | راه‌حل |
|---|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / «App not installed» روی گوشی‌ای که قبلاً نسخه‌ای نصب بوده | امضای متفاوت | `adb uninstall com.solosystem.hunter` و دوباره نصب (داده پاک می‌شود) |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | `versionCode` کمتر از نسخهٔ نصب‌شده | با CI یا بدون `-PappCode` بساز |
| `INSTALL_PARSE_FAILED_NO_CERTIFICATES` | APK امضا نشده یا فایل ناقص دانلود شده | از خروجی `assembleRelease` استفاده کن و دوباره دانلود کن |
| `INSTALL_FAILED_OLDER_SDK` | اندروید کمتر از 7.0 | پشتیبانی نمی‌شود |

امضای هر APK را چک کن:

```bash
apksigner verify --print-certs app-release.apk   # باید همان SHA-256 بالا باشد
```

برنامهٔ داخلی بروزرسانی هم قبل از نصب، نام بسته / `versionCode` / امضا را بررسی می‌کند و علت را به فارسی نشان می‌دهد.

## اتصال هوش مصنوعی

- هیچ کلید API داخل برنامه یا ریپو نیست. کلید Gemini فقط داخل Cloudflare Worker می‌ماند.
- در تب «مربی» آدرس Worker (**فقط `https://`**) و توکن برنامه را وارد کن؛ برنامه آن را در هدر `x-app-token` می‌فرستد.
- توکن و پاسخ‌های ذخیره‌شدهٔ AI (`coach_cfg`) از Backup گوگل و انتقال بین دستگاه‌ها حذف شده‌اند.
- برای مدل‌های `gemini-2.5-flash*` حالت thinking خاموش ارسال می‌شود (کاهش هزینهٔ توکن و جلوگیری از پاسخ خالی). اگر Worker شما فیلدهای `generationConfig` را فیلتر/رد می‌کند، بخش `thinkingConfig` را از `GeminiCoach.kt` حذف کن.
- هر درخواست ۶۰ ثانیه timeout دارد؛ هم‌زمان فقط یک درخواست فعال است و آخرین ۱۴ پیام به مدل فرستاده می‌شود.

## ساختار

```
app/src/main/java/com/solosystem/app/
  MainActivity.kt        صفحات و ناوبری (View های برنامه‌نویسی‌شده)
  data/GameRepository.kt XP، سطح، مأموریت‌ها (SharedPreferences "solo")
  profile/UserProfile.kt مشخصات بدن، BMR/TDEE/کالری هدف
  coach/GeminiCoach.kt   مشتری Gemini از طریق Worker
  updater/               بروزرسانی از GitHub Releases + اعتبارسنجی APK
  theme/ , ui/           تم‌ها و کامپوننت‌های شیشه‌ای
```
