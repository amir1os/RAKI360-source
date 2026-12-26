# Cemu notice

RAKI 360 plays Wii U games with the Cemu core (Cemu for Android, community port by SapphireRhodonite).

* Project: https://github.com/SapphireRhodonite/Cemu (branch `android-port`)
* Release used: `0.5.2` — `Cemu.DualScreen.0.5.2.apk`
* License of Cemu: MPL-2.0 (https://github.com/cemu-project/Cemu/blob/main/LICENSE.txt)

At build time the Gradle task `fetchCemu` downloads that release APK and copies these files unchanged into the RAKI APK:

* `lib/arm64-v8a/libCemuAndroid.so` (the emulator core) and the hook libraries `libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`
* `assets/gameProfiles/`, `assets/resources/`, `assets/hash.txt` (game profiles and shared fonts)

RAKI's own code only adds the Android UI around the core:

* `app/src/main/java/info/cemu/cemu/nativeinterface/` — the JNI bridge classes written in Kotlin
  (taken from the Cemu Android port sources, adapted to compile inside RAKI; MPL-2.0)
* `app/src/main/java/com/raki/launcher/RakiCemu.kt` — start-up, settings, graphic packs download
* `app/src/main/java/com/raki/launcher/WiiUGameActivity.kt` — game screen, touch pad, in-game menu

Graphic packs are downloaded from https://github.com/cemu-project/cemu_graphic_packs (see its README for the license).
