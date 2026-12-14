# Keep Room database schema, entities, DAOs, and TypeConverters intact
-keepattributes JavascriptInterface,*Annotation*,Signature,InnerClasses,EnclosingMethod

-keep class * extends androidx.room.RoomDatabase
-keep class com.notebringer.app.data.local.NotebringerDatabase { *; }
-keep class com.notebringer.app.data.local.NotebringerDatabase_Impl { *; }
-keep class com.notebringer.app.data.local.converter.NotebringerTypeConverters { *; }
-keep @androidx.room.Entity class com.notebringer.app.data.local.entity.** { *; }
-keep @androidx.room.Dao interface com.notebringer.app.data.local.dao.** { *; }
-keepclassmembers class * {
    @androidx.room.TypeConverter <methods>;
}

# Keep Kotlin Serialization models, companions, and generated serializers
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-keepclassmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.notebringer.app.**$$serializer { *; }
-keep class kotlinx.serialization.** { *; }

# Keep @JavascriptInterface bridges for offline KaTeX rendering and PDF export snapshotting
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepnames class com.notebringer.app.ui.editor.blocks.SharedLatexBitmapRenderer$**
-keepnames class com.notebringer.app.data.pdf.OffscreenLatexSnapshotter$**

# Keep Jetpack Ink JNI native bindings and nativeloader
-keepclasseswithmembernames class androidx.ink.** {
    native <methods>;
}
-keep class androidx.ink.nativeloader.** { *; }

# Keep Google ML Kit Document Scanner & Biometric prompt callbacks
-keepclassmembers class androidx.biometric.** { *; }

# Benign optional compile-time annotation warnings
-dontwarn java.lang.invoke.StringConcatFactory
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
