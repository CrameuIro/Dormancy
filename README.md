![Dormancy](docs/banner.png)

# Dormancy

Add a scheduled battery saver feature to AOSP-like ROMs.

The code of this project is partially written with DeepSeek.

## Features

- Scheduled battery saver: turn on at a start time, turn off at an end time
- Weekday selection, Monday to Sunday
- Working modes: Shizuku, root
- Material You with dynamic color
- Themes: follow system, light, dark
- Languages: follow system, Simplified Chinese, Traditional Chinese, English
- Schedule survives reboot, time and time zone changes
- 15-minute background check that restores a missed switch

## Supported devices

- Android 8.0 and above (API 26+)
- ABIs: arm64-v8a, armeabi-v7a, x86, x86_64
- [Shizuku](https://shizuku.rikka.app/) or root access

## Usage

1. Install the APK and open Dormancy.
2. Open Settings, pick a working mode: Shizuku or root.
3. Turn on "Scheduled battery saver".
4. Tap "Schedule" to set the start time, the end time and the weekdays.

Working mode notes:

- Shizuku: install [Shizuku](https://shizuku.rikka.app/), start it, grant the permission when the app asks for it.
- Root: grant root access to the app in the root manager.
- None: the schedule does not run.

## Build

Requirements:

- JDK 17
- Android SDK 35
- Gradle 8.13 (or use the bundled wrapper)

```
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

## Architecture

- Kotlin + Jetpack Compose
- Material 3, dynamic color
- minSdk 26, targetSdk 35

Modules:

| Package | Content |
| --- | --- |
| `ui` | Compose screens, time picker and weekday dialogs |
| `schedule` | AlarmManager scheduling, boot receiver, WorkManager watchdog |
| `power` | Battery saver switch through Shizuku or su |
| `data` | Preferences and per-app locale override |

## Permissions

| Permission | Use |
| --- | --- |
| `RECEIVE_BOOT_COMPLETED` | Restore the schedule after reboot |
| `SCHEDULE_EXACT_ALARM` | Switch at the exact minute |
| `WAKE_LOCK` | Run the switch while the device sleeps |
| `moe.shizuku.manager.permission.API_V23` | Shizuku access |

## Credits

- [Shizuku](https://shizuku.rikka.app/) by Rikka
- App icon and UI design by CrameuIro
