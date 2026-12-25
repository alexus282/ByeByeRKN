# The tunnel library is small; keep it intact rather than chase reflection/JNI edge cases.
-keep class org.amnezia.awg.** { *; }

# Psiphon Android facade and gomobile JNI callbacks.
-keep class ca.psiphon.** { *; }
-keep class psi.** { *; }
-keep class go.** { *; }

# OkHttp ships its own consumer rules; these silence optional platform warnings.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
