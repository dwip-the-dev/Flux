# Flux — R8 step 1: shrink only, no renaming yet (-dontobfuscate below).
# Full obfuscation stays off until the minified build passes the on-device
# matrix (mpv/libVLC/QuickJS/libtorrent engines, CloudStream plugin DEX,
# torrent playback + dispose paths, persisted-enum restore).
-dontobfuscate
-dontwarn org.jsoup.**
# NOTE: the old blanket `-keep class com.dwip.flux.** { *; }` is gone — it
# blocked shrinking of every app class. Verified by grep: app code has no
# System.loadLibrary / external fun / JNI callbacks and no reflection over
# its own classes (only org.json by hand + enum valueOf on persisted
# strings, which -dontobfuscate keeps safe for now). Manifest components
# (FluxApp/MainActivity/DownloadService/FileProvider) are kept by the
# AAPT-generated rules. The `native <methods>` keep below covers JNI.
# External CloudStream plugin DEX (DexClassLoader in CloudStreamClient) is
# compiled against these exact shim class/member names; renaming, removing
# or shrinking any of them breaks plugin loading (loadClass / is Plugin /
# is MainAPI checks). This shim lives in the app module under
# com.lagradost.cloudstream3 — the old com.dwip.flux keep never covered it.
-keep class com.lagradost.cloudstream3.** { *; }
# mpv-android-lib ships NO consumer ProGuard rules; without this keep, R8
# renames/removes the JNI surface of is.xyz.mpv.* and playback dies with
# UnsatisfiedLinkError.
-keep class is.xyz.mpv.** { *; }
# libVLC: JNI entry points reached from VlcEngineView; keep the whole lib.
-keep class org.videolan.libvlc.** { *; }
# QuickJS (dokar quickjs-kt): native bridge + JS binding surface used by
# NuvioPluginEngine; keep the whole lib.
-keep class com.dokar.quickjs.** { *; }
# libtorrent4j (+ SWIG glue): JNI/SWIG-generated bindings.
-keep class org.libtorrent4j.** { *; }
# ONNX Runtime: native library resolves Java entry points by name from JNI;
# its AAR consumer rules keep only telemetry classes, so keep the surface
# SileroVadEngine uses (session creation degrades silently to DSP otherwise).
-keep class ai.onnxruntime.** { *; }
# MoonGetter: server factories are instantiated via Server.Factory objects
# referenced from app code; keep the whole surface reachable-safe (release
# R8 otherwise risks stripping extractor classes only used reflectively
# through the bundle).
-keep class com.ead.lib.moongetter.** { *; }
-keep class org.libtorrent4j.swig.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
