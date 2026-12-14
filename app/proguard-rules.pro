-dontobfuscate
-ignorewarnings
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,LineNumberTable,SourceFile

# Keep all HYPERNOVA module classes, hooks, and UI entrypoints unstripped and readable
-keep class io.github.hypernova.** { *; }
-keep class io.github.libxposed.service.** { *; }

# Keep AndroidManifest components referenced dynamically by system / framework
-keepclassmembers class * extends android.app.Application { *; }
-keepclassmembers class * extends android.app.Activity { *; }
-keepclassmembers class * extends android.content.ContentProvider { *; }

# Compile-only / host framework stubs intentionally omitted from APK DEX
-dontwarn de.robv.android.xposed.**
-dontwarn io.github.libxposed.api.**
-dontwarn org.json.**
-dontwarn java.lang.invoke.**
-dontwarn javax.**
