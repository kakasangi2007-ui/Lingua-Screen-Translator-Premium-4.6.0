# Lingua Screen Translator — Android source 4.6.0

An expanded Kotlin/Jetpack Compose Android source project for local-first screen OCR and translation. This is a development source package, **not a device-tested or release-certified APK**.

## Baseline features in 4.5.0

## Post-audit updates in 4.5.1

- Frame pixel copy, crop and fingerprinting moved to a background executor.
- Original-frame sampled fingerprinting; display resize/rotation recreates the virtual display and recalibrates capture dimensions.
- Automatic screen and gallery-image OCR evaluates ML Kit Latin, Chinese, Japanese, Korean and Devanagari recognizers, plus installed Tesseract models for additional scripts. Manual text and clipboard paths also run on-device language identification when enabled.
- ML Kit Language Identification runs after OCR and the selected source language is passed consistently to screen and line translation.
- Overlay line fingerprints include text and geometry; basic vertical collision avoidance is applied.
- Translation requests have groups; stale overlay/network work can be cancelled. The network pool remains bounded to two workers.
- Smart routing can fall back between LibreTranslate, MyMemory and an available offline model. This is fallback routing, not quality/cost/latency scoring.
- Unicode-aware, longest-phrase-first glossary matching supports source/target language and package scopes. Matched terms remain local.
- MyMemory requests are chunked for inputs up to 5,000 characters.
- Floating bubble has a quick-action menu and persists its position.
- CameraX live preview, OCR and on-device translation are available for ML Kit OCR scripts.
- Gallery images are decoded at bounded dimensions and EXIF orientation is applied on legacy decode paths.
- OCR model download progress is shown.
- Room stores translation history, favorites, glossary entries and per-app profiles; legacy SharedPreferences history/glossary data is migrated.
- Preferences DataStore stores app settings and migrates legacy SharedPreferences settings.
- A ViewModel and repositories are introduced for persistence operations.
- Per-app profiles can be applied manually or automatically after the user grants Android Usage Access. The app reads package/activity usage events, not screen text or messages, for profile switching.
- Base Persian/English resources and system-language RTL layout direction are included.

## Core capabilities

- MediaProjection capture after explicit user consent.
- ML Kit OCR for Latin, Chinese, Devanagari, Japanese and Korean scripts.
- Tesseract downloadable OCR models for Persian, Arabic, Urdu and other mapped languages.
- ML Kit offline translation and online LibreTranslate-compatible / MyMemory providers.
- Online translation opt-in is off by default. Offline mode does not send text to a translation endpoint.
- Searchable language library, editable OCR text, image OCR, clipboard paste, translation history, CSV export, favorites, TTS and approximate line overlays.
- Gaming, Reading, Smart, Battery Saver, High Quality and Bilingual presets.

## Known limitations

1. Automatic script selection uses a recognizer ensemble and installed Tesseract models. It cannot recognize a script for which no usable recognizer/model is available.
2. Tesseract OCR still returns full text without line-level bounding boxes connected to the overlay.
3. Translation context windows are not implemented. Current providers expose ordinary text translation APIs in this app.
4. Smart routing is fallback-based; it does not rank engines by measured quality, price or latency.
5. Request cancellation drops stale callbacks and interrupts network futures, but an already-running ML Kit task may finish in the background.
6. Overlay is an approximate visual mask, not a direct modification of another app's UI. It cannot reproduce arbitrary original fonts/backgrounds exactly.
7. App profiles support manual save/apply and optional foreground-package switching through Usage Access. Profiles do not yet include every engine/provider/overlay parameter.
8. OCR model download progress is available, but pause/resume, resumable downloads, publisher signatures and automatic model updates are not.
9. CameraX live OCR currently supports ML Kit scripts; Tesseract-only scripts should use the gallery image OCR flow.
10. Persian localization covers the app name and main navigation labels; full translation of all UI strings is not complete. RTL direction follows the system language.
11. MainActivity is still large; not all UI state has moved into ViewModels.
12. Android build, Gradle JUnit, lint, APK generation and real-device tests have not been verified in this environment.

## Online translation and privacy

Online translation is disabled by default. If the user enables the consent switch and chooses Smart/Online, recognized text may be sent to the configured LibreTranslate-compatible HTTPS endpoint or the fixed MyMemory HTTPS endpoint. MyMemory is a third-party service; its data handling and quotas are controlled by its operator. The API key is held in memory and is not saved in preferences. CameraX live translation uses the on-device ML Kit translator.

Usage Access is optional. When enabled, the service checks foreground package/activity usage events to choose a saved app profile. It does not read screen content, message text or other app data through Usage Access.

## Build

- Gradle wrapper: 8.10.2
- Android Gradle Plugin: 8.7.3
- Kotlin: 2.0.21
- Compile SDK: 35; min SDK: 26; target SDK: 35

Run in an Android SDK environment:

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

GitHub Actions has been configured to build Debug and Release APK artifacts. If signing secrets are absent, Release output is unsigned. Set the `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` GitHub secrets for signing. Never commit keystore files or passwords.

## Verification status for this package

- 10 standalone Kotlin assertions for glossary matching, OCR script scoring and capture sizing passed.
- Kotlin parser check found no syntax diagnostics; it is not Android compilation/type-checking.
- Gradle execution was attempted but the wrapper could not resolve `services.gradle.org` (`UnknownHostException`).
- No Android SDK/emulator or physical test device was available.
- Consequently Gradle tests, lint, Android compilation, APK outputs and device tests are **not verified**.

See `IMPLEMENTATION_STATUS_FA.md` and `BUILD_REPORT_FA.md` for the detailed Persian implementation and verification reports.


## UI design

راهنمای هویت بصری و ساختار صفحه‌ها در `design/UI_GUIDELINES_FA.md` قرار دارد. وضعیت دقیق قابلیت‌های اعمال‌شده و موارد باز در `IMPLEMENTATION_STATUS_FA.md` آمده است.


## Version 4.5.2 status

This source includes Tesseract hOCR line boxes for screen overlays, adaptive provider health/latency ranking, expanded per-app profiles, and a Room 1→2 migration. Context-aware translation and complete Persian localization remain open. Android build, lint, APK packaging, and device validation have not been verified in this environment. See `IMPLEMENTATION_STATUS_FA.md` and `CHANGELOG_FA.md`.


## 4.6.0 update

See `CHANGELOG_4.6.0_FA.md` for source changes and `RELEASE_STATUS_FA.md` for verification boundaries. An APK is not included because this environment could not run a verified Android build.
