> [!WARNING]
> **Install at your own risk.** O-Plus FluidClock hooks System UI and the ColorOS wallpaper editor. Incompatible software can cause crashes, bootloops, a bricked device or data loss. Back up your data and make sure you can disable LSPosed through recovery or safe mode before installing.
>
> This software is provided as is, without warranty. To the fullest extent permitted by law, the authors and contributors accept no liability for damage or loss caused by installing, using, updating or removing it.

# O-Plus FluidClock

[**Download APK · 1.0.6**](https://github.com/UtkaDev/O-Plus-FluidClock/releases/download/v1.0.6/O-Plus-FluidClock-1.0.6.apk) · [All releases](https://github.com/UtkaDev/O-Plus-FluidClock/releases) · [Installation](#installation) · [Recovery](#recovery)

FluidClock keeps the top of the original ColorOS clock sharp and gradually softens the digits and separator toward the wallpaper. Adjust the effect directly in the lock screen editor.

## How it works

The module applies two variable-radius Gaussian shader passes to the clock composition. It preserves the native font and combines the effect with the current ColorOS glass rendering. It does not replace the wallpaper.

- **Live preview** — drag a slider to see changes. The Effects panel fades out while the active control stays visible.
- **Appearance** — adjust strength, radius, blur height, transparency, fade start and softness.
- **Motion** — set separate durations for entering full-screen Always-On Display and waking up. With AOD disabled, the lock screen keeps its blur through sleep and wake.
- **Reset** — restore the original FluidClock profile in one tap.

## Compatibility

| Environment | Status |
| --- | --- |
| ColorOS 17, large digital lock screen clock | Tested on one device |
| Earlier ColorOS versions, other clock layouts and firmware variants | Unverified |
| Minimum requirements | Android 15, root and LSPosed API 101 or later |

The module depends on ColorOS clock and wallpaper editor components. The Android version alone does not establish compatibility.

## Installation

1. Download the signed APK above. Verify its SHA-256 against the [release checksum](https://github.com/UtkaDev/O-Plus-FluidClock/releases/download/v1.0.6/SHA256SUMS.txt).
2. Install the APK and enable **O-Plus FluidClock** in LSPosed.
3. Check both **System UI** (`com.android.systemui`) and **Wallpapers** (`com.oplus.wallpapers`). Reboot.
4. Open your lock screen wallpaper editor and select **Effects → Fluid Clock**. Use a large digital clock. Changes to FluidClock are saved immediately.

There is no launcher icon. English and Russian controls are available.

## Updates and removal

Install official updates over the existing release, verify both scopes and reboot. Local debug builds use a different signature. Remove a debug build before switching to official releases.

To turn off the effect, disable **Fluid Clock** in Effects. To remove the module, disable it in LSPosed, uninstall the APK and reboot. The saved profile can be cleared separately with `adb shell settings delete system utka_fluid_clock_v1`.

## Recovery

If the editor or System UI crashes repeatedly, disable FluidClock in LSPosed and reboot. If Android cannot start normally, use the safe mode or recovery procedure for your root manager to disable LSPosed first. Disable FluidClock before re-enabling LSPosed.

## Build

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Run `./gradlew assembleDebug` on Linux or macOS, or `gradlew.bat assembleDebug` on Windows. The APK appears in `app/build/outputs/apk/debug/`. The release task produces an unsigned APK. Release signing keys are kept outside the repository.
