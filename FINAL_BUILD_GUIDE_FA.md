# راهنمای ساخت خروجی نهایی Lingua Premium 4.5.2

## وضعیت این بسته
این آرشیو شامل سورس نسخه 4.5.2 است، نه APK آماده نصب. در محیط تهیه این بسته، Gradle Wrapper نتوانست توزیع Gradle را از `services.gradle.org` دریافت کند (`UnknownHostException`) و Android SDK نیز در دسترس نبود؛ بنابراین ساخت APK و تست نصب ادعا نمی‌شود.

## پیش‌نیازها
- Android Studio نسخه پایدار سازگار با Android Gradle Plugin پروژه
- JDK 17
- Android SDK Platform 35 و Build Tools متناظر
- دسترسی شبکه برای دریافت وابستگی‌های Gradle و Maven

## ساخت Debug
در ریشه پروژه اجرا کنید:

```bash
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug
```

در Windows:

```bat
gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug
```

خروجی مورد انتظار:
`app/build/outputs/apk/debug/app-debug.apk`

## ساخت Release
برای ساخت Release بدون امضا:

```bash
./gradlew --no-daemon assembleRelease
```

برای امضای Release، متغیرهای محیطی زیر را قبل از اجرا تنظیم کنید:
- `ANDROID_KEYSTORE_PATH`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

سپس:

```bash
./gradlew --no-daemon testDebugUnitTest lintRelease assembleRelease
```

خروجی مورد انتظار:
`app/build/outputs/apk/release/app-release.apk`

## کنترل‌های اجباری قبل از انتشار
1. اجرای تست‌های واحد و Lint بدون خطا.
2. نصب APK روی دستگاه واقعی با Android 8.0 یا بالاتر.
3. آزمایش مجوزهای ضبط صفحه، نمایش روی برنامه‌های دیگر، دوربین و دسترسی استفاده در صورت فعال‌سازی پروفایل خودکار.
4. آزمایش OCR فارسی/عربی و چند خط دیگر، چرخش صفحه و تغییر اندازه نمایشگر.
5. آزمایش توقف/شروع سرویس، قطع اینترنت، تغییر موتور و زبان حین پردازش.
6. بررسی Overlay روی چند برنامه؛ توجه شود Overlay پوشش تقریبی است و UI برنامه مقصد را تغییر نمی‌دهد.
7. بررسی امضای APK و اطمینان از نبود کلید خصوصی یا API Secret در بسته.
8. نصب و اجرای APK Release امضاشده روی دستگاه دوم.

## محدودیت‌های شناخته‌شده
- ترجمه بافت‌محور در این نسخه پیاده‌سازی نشده است.
- فارسی‌سازی همه رشته‌های UI کامل نیست.
- انتخاب Provider از آمار محلی موفقیت/تأخیر استفاده می‌کند و کیفیت معنایی را نمی‌سنجد.
- بازیابی نشست MediaProjection پس از مرگ فرایند بدون اخذ رضایت مجدد کاربر تضمین نمی‌شود.
- hOCR و Bounding Boxهای Tesseract باید روی دستگاه واقعی با نمونه‌های متنوع اعتبارسنجی شوند.

تا زمانی که همه کنترل‌های بالا پاس نشده‌اند، خروجی را نسخه آزمایشی/داخلی بدانید، نه انتشار عمومی تأییدشده.


## نسخه 4.6.0 و کنترل خروجی

نسخه فعلی سورس 4.6.0 با versionCode برابر 13 است. پس از اجرای build، اندازه فایل‌های APK را با `ls -lh app/build/outputs/apk/**/*.apk` بررسی کنید. اگر کلیدهای امضای Release تنظیم نشده باشند، خروجی Release امضای اختصاصی ندارد و برای انتشار عمومی آماده نیست. پس از build، نصب روی حداقل یک دستگاه Android 8 یا بالاتر و بررسی مجوزهای Screen Capture، Overlay، Camera و Notification ضروری است.
