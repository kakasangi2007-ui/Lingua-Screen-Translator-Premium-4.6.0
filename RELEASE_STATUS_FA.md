# وضعیت تحویل سورس — Lingua Premium 4.6.0

- applicationId: `com.screentranslator.app`
- versionName: `4.6.0`
- versionCode: `13`
- minSdk: 26 / targetSdk: 35 / compileSdk: 35

## تغییرات این بسته

- راهنمای شروع سریع فارسی/انگلیسی در تنظیمات
- هماهنگ‌سازی نسخه نمایشی برنامه، Gradle و نام artifactهای CI
- حذف non-null assertion غیرضروری در executor پردازش دوربین
- اصلاح گزارش CI برای تشخیص و اعلام وضعیت امضای APK
- حفظ تمام قابلیت‌ها و فایل‌های قبلی؛ هیچ قابلیت محصولی حذف نشده است

## وضعیت راستی‌آزمایی

سورس و پیکربندی‌ها بازبینی و تغییرات فوق اعمال شده‌اند. در این محیط Android SDK و توزیع Gradle در دسترس نبودند و دریافت Gradle Wrapper نیز به شبکه نیاز دارد؛ بنابراین `assembleDebug`, `assembleRelease`, تست‌ها و Lint اجرا و تأیید نشده‌اند. هیچ APKای در این بسته ادعا یا ارائه نمی‌شود. آزمون نهایی باید در Android Studio یا CI با Android SDK انجام شود.

## امضا

Release فقط زمانی با کلید اختصاصی امضا می‌شود که متغیرهای محیطی `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, و `ANDROID_KEY_PASSWORD` تنظیم باشند. در غیر این صورت Release unsigned است.
