# JNI entry points must keep their names.
-keep class com.sorastone.game.NativeCore { *; }
-keepclasseswithmembernames class * { native <methods>; }
