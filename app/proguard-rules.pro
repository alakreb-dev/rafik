# Rules for the release build when shrinking is switched on.
#
# Nothing here is active while minifyEnabled is false; these are the rules the
# app will need on the day it is turned on, written next to the code they
# protect rather than discovered by a crash.

# The wake detector reaches its native library through JNI and through its own
# class and method names. Renaming them makes the lookup fail at runtime, not at
# build time, which is the worst way to find out.
-keep class ai.picovoice.** { *; }
-dontwarn ai.picovoice.**
