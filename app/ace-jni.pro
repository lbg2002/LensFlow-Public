# The camera native libraries resolve bridge classes and callbacks by name.
# Keep these even if only the Wi-Fi entry point appears reachable to R8.
-keep class com.arashivision.insbase.** { *; }
-keep class com.arashivision.inskmp.** { *; }
-keep class com.arashivision.onestream.** { *; }
-keepclasseswithmembers,includedescriptorclasses class com.arashivision.** { native <methods>; }
