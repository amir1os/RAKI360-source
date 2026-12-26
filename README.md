# RAKI 360 Launcher - Source

Android launcher (Kotlin) for Wii, Wii U, PS Vita and PSP games.

## Contents

- `src/app/src/main/java/com/raki/launcher/` - launcher activities and core integration
  - `Files.kt` - file format validation (Wii: .iso/.rvz, PSP: .iso, Vita: .psv/.vpk)
  - `WiiGameActivity.kt` - Dolphin libretro core host, two virtual DualShock controllers
  - `TouchPad.kt` - on-screen controller (left/right half support)
  - `GameActivity.kt` - PPSSPP libretro core host
  - `Wii.kt`, `Psp.kt`, `Vita.kt` - game launch and validation
  - `MainActivity.kt` - web UI bridge
  - `Apps.kt` - app launcher
- `src/app/src/main/assets/index.html` - web UI

## Notes

Native libraries (.so), emulator assets (.ttf, .zim, .pgf) and build artifacts are excluded from this repository due to size. The full source archive (including native libs) is provided separately as `RAKI360-source.zip`.

## Build

Requires Android SDK + NDK. Build with Gradle:

```
cd src && ./gradlew :app:assembleDebug
```
