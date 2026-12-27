# Rules for the release build when shrinking is switched on.
#
# Nothing here is active while minifyEnabled is false; these are the rules the
# app will need on the day it is turned on, written next to the code they
# protect rather than discovered by a crash.

# Names inside this app stay readable. Shrinking still removes what nothing uses;
# it just does not rename what survives. Two reasons: the only crash report we get
# from his phone is a stack trace pasted back to us, and an obfuscated trace names
# nothing; and the build's own checks read the dex by class name, so renaming turns
# every verification into a guessing game.
-keepnames class com.wanis.app.**

# The link layer stays whole, and this one is not about dead code.
#
# SelfState reads the body through SerialLink and answers one of two sentences.
# With no caller in this build, R8 proves the link can never be attached, folds
# the answer to "no body yet", and deletes the other sentence - which turns a
# fact about her into a string that can never change. Keeping the layer alive is
# what keeps the answer conditional, so the day a transport exists the same
# binary answers differently and nobody edits a string.
-keep class com.wanis.app.link.** { *; }

# Class names alone are not enough. A crash trace from his phone is the only
# debugging tool this project has, and a frame that says OnDeviceEngine.b() names
# nothing. Shrinking still removes what nothing calls; what survives keeps the name
# it was written with, so the trace reads like the source.
-keepclassmembers,allowshrinking class com.wanis.app.** { *; }
