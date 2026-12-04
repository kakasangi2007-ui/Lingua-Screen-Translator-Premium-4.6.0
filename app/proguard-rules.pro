# ScreenTranslator keeps generated ML Kit resources and models intact.
-keep class com.google.mlkit.** { *; }

# JNI entry points used by Tesseract4Android.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# Keep the generated Room database implementation and entity constructors/fields.
-keep class com.screentranslator.app.LinguaDatabase_Impl { *; }
-keep @androidx.room.Entity class com.screentranslator.app.** { *; }
-keepclassmembers class com.screentranslator.app.** {
    @androidx.room.* <fields>;
}
