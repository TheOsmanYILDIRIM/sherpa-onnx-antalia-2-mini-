-keep class ai.onnxruntime.** { *; }
-keep class com.osman.antalia.tts.** { *; }

-keep class com.osman.antalia.tts.PocketCore { *; }
-keep interface com.osman.antalia.tts.PocketCore$AudioSink { *; }
-keepclassmembers class * implements com.osman.antalia.tts.PocketCore$AudioSink { boolean deliver(float[]); }
