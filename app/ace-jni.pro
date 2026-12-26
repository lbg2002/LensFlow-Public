# The camera native libraries resolve bridge classes and callbacks by name.
# Keep these even if only the Wi-Fi entry point appears reachable to R8.
-keep class com.arashivision.insbase.** { *; }
-keep class com.arashivision.inskmp.** { *; }
# Camera SDK 2.3.2 does not include the optional playback/render runtime.
# Preserve JNI names on reachable classes without pulling in the media player.
-keepclasseswithmembernames,includedescriptorclasses class com.arashivision.** { native <methods>; }
-keepclassmembers class com.arashivision.onestream.** { *; }
