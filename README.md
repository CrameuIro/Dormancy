![Dormancy](docs/banner.png)

# Dormancy

Add a scheduled battery saver feature to AOSP-like ROMs.

Note: Code implementation and documentation for this project were completed by DeepSeek.

## Features

- Scheduled battery saver: turn on at a start time, turn off at an end time
- Weekday selection, Monday to Sunday
- Material You with dynamic color
- Themes: follow system, light, dark
- Languages: follow system, Simplified Chinese, Traditional Chinese, English
- All day and Always schedule states
- Schedule survives reboot, time and time zone changes
- Foreground service keeps the switch in sync even when the system drops broadcasts
- No notification and no notification permission: the service notification stays hidden

## Supported devices

- Android 8.0 and above (API 26+)
- ABIs: arm64-v8a, armeabi-v7a, x86, x86_64
- [Shizuku](https://shizuku.rikka.app/) or root access

## Usage

1. Install the APK and open Dormancy.
2. On the first launch, allow the battery optimization exemption and "Alarms & reminders"
   when the app opens the two system pages.
3. Open Settings and pick a working mode.
4. Turn on "Scheduled battery saver".
5. Tap "Schedule" to set the start time, the end time and the weekdays.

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
| `schedule` | AlarmManager scheduling, receivers, retry chain, boot guard |
| `service` | Foreground service that keeps the battery saver state in sync |
| `power` | Battery saver switch through Shizuku or su |
| `data` | Preferences, diagnostic log and per-app locale override |

## Permissions

| Permission | Use |
| --- | --- |
| `RECEIVE_BOOT_COMPLETED` | Restore the schedule after reboot |
| `SCHEDULE_EXACT_ALARM` | Switch at the exact minute |
| `USE_EXACT_ALARM` | Keep the switch exact on Android 13+ |
| `WAKE_LOCK` | Run the switch while the device sleeps |
| `FOREGROUND_SERVICE` | Keep the schedule in sync in the background |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Declare the type of that service on Android 14+ |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ask for the battery optimization exemption |
| `moe.shizuku.manager.permission.API_V23` | Shizuku access |

`POST_NOTIFICATIONS` is not requested: the foreground service notification is created on a
silent channel with importance none, so it never shows up in the shade.

## Credits

- [Shizuku](https://shizuku.rikka.app/) by Rikka
- App icon and UI design by CrameuIro
