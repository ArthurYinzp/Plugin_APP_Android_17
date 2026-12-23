# Plugins link against the host's shared libraries by name at runtime, so keep their names and members intact.
-keep class com.zpyin.tools.sdk.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class androidx.** { *; }
-keep class com.google.common.util.concurrent.ListenableFuture { *; }
-dontwarn kotlin.**
