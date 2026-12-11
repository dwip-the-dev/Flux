# Flux
-dontwarn org.jsoup.**
-keep class com.dwip.flux.** { *; }
-keep class org.libtorrent4j.** { *; }
-keep class org.libtorrent4j.swig.** { *; }
# mpv-android-lib ships NO consumer ProGuard rules; without this keep, R8 renames the
# JNI native methods of is.xyz.mpv.MPV and playback dies with UnsatisfiedLinkError.
-keep class is.xyz.mpv.MPV { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
