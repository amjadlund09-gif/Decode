-keep class com.decode.app.** { *; }
-keep class org.jf.** { *; }
-keep class jadx.** { *; }
-keep class com.android.apksig.** { *; }
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn com.google.common.**
-dontwarn org.jf.**
-dontwarn jadx.**

-keep class com.reandroid.** { *; }
-dontwarn com.reandroid.**
-dontwarn javax.security.auth.**
-dontwarn java.beans.**

-keep class com.decode.app.engine.elf.ElfDisassembler { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
