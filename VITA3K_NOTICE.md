# Vita3K notice

RAKI 360 plays PS Vita games with the Vita3K core inside the launcher (no separate app).

* Project: https://github.com/Vita3K/Vita3K
* Build used: `4723` (`vita3k-4723-609253eb6-android.apk`, commit `609253eb607f47e37db2537e91c79cd192373ae0`)
* License of Vita3K: GPL-2.0 (https://github.com/Vita3K/Vita3K/blob/master/COPYING.txt)

At build time the Gradle task `fetchVita` downloads that release APK and copies these files unchanged into the RAKI APK:

* `lib/arm64-v8a/libVita3K.so` (the emulator core)
* `assets/shaders-builtin/` (built-in shader sources)

RAKI's own code only adds the Android UI around the core:

* `app/src/main/java/org/vita3k/emulator/` — the JNI bridge classes (`NativeLib.kt`, `EmulatorConfig.kt`, `EmuSurface.java`, overlay classes) taken from the Vita3K Android sources and adapted to compile inside RAKI (GPL-2.0)
* `app/src/main/java/org/vita3k/emulator/Emulator.java` — a trimmed game activity based on Vita3K's Android `Emulator.java` (GPL-2.0)
* `app/src/main/java/org/libsdl/app/` — SDL3 Android Java classes from https://github.com/libsdl-org/SDL (zlib license, commit `fa2c02bb6e21974a89ea9824bc53c9932abe5f9c`)
* `app/src/main/java/com/raki/launcher/Vita.kt` — start-up, settings, game list, VPK/firmware install tool
* `app/src/main/res/drawable/button_*.png`, `dpad_*.png`, `joystick*.png`, `app/src/main/res/values/vita_integers.xml` — touch overlay resources from Vita3K (GPL-2.0)

PS Vita firmware files and game dumps are not included. The player installs their own firmware (PUP) files and VPK backups.
