# Clock+

A Samsung One UI-style Android clock and alarm app I built for my own phone, mostly because stock clock apps hit alarm limits quickly and lack proper alarm groups, sleep-cycle presets, or a way to launch music straight into SimpMusic.

It is compiled directly with `aapt2`, `javac`, `d8`, and `apksigner` via a single Python script (no Gradle project wrapper or Android Studio needed, built right on Android in Termux). Putting it on GitHub in case anyone wants something similar or wants to tweak it for themselves.

## What is inside

- Alarms with unlimited SQLite storage, interval series creation (+10 / custom count and step), and grouped tiles you can toggle all at once
- Smart sleep panel (1 to 6 cycles of 90 minutes plus configurable fall-asleep buffer, defaulting to 5 cycles / 7h30m)
- Three sound modes: standard ringtone/file, random track from a local folder, or random YouTube Music track launched into [SimpMusic](https://github.com/maxrave-dev/SimpMusic) by genre or artist list (with automatic fallback alarm ringtone if playback stops before dismissing)
- World clock with live time converter, stopwatch with laps, multi-timer tab, and Android 16/17 status bar live notifications (Now Bar / status chip)
- Four home screen widgets (digital stack, alarm toggle, dual clock, analog) with configurable dark/light theme and transparency
- 7 languages out of the box (English, Russian, Italian, Spanish, German, French, Ukrainian) with an in-app language picker in the menu
- Optional headless Termux CLI (`tools/sclock`) to add/edit/toggle alarms and groups directly without touching the screen

## Download

Prebuilt APK is available on the [Releases](https://github.com/Boyanovich/clock-plus/releases) page.

## Building from source

Requirements: `aapt2`, `d8`, `apksigner`, `keytool`, Python 3, JDK 17+, and an `android.jar` SDK platform jar (tested against API 35).

```bash
export ANDROID_JAR=/path/to/android-35/android.jar
python3 build.py
```

By default this builds and signs `build/ClockPlus.apk` with an auto-generated `debug.keystore`. Optional environment variables if you want custom signing or CLI bridge control:

- `SCLOCK_KEYSTORE`, `SCLOCK_KEYSTORE_PASS`, `SCLOCK_KEY_ALIAS`, `SCLOCK_KEY_PASS`: signing keystore settings
- `SCLOCK_BRIDGE_TOKEN`: shared secret baked into `BuildConfig.BRIDGE_TOKEN` for the headless bridge (must match the env var used by `tools/sclock`)

## Headless CLI (`tools/sclock`)

The app includes a local command bridge (`BridgeWakeActivity` + `BridgeReceiver`) gated by `SCLOCK_BRIDGE_TOKEN` so scripts or Termux tools on the device can manage alarms instantly:

```bash
export SCLOCK_BRIDGE_TOKEN="your_token_here"
./tools/sclock list --brief
./tools/sclock add 07:30 --label "Gym" --days mon,wed,fri --genre hiphop
./tools/sclock series --sleep-cycles 5 --count 5 --interval 3 --group "Morning"
```

## Notes

- For SimpMusic wakeups and lock screen alarms to work reliably on Android 14+, grant Exact Alarms, Full-Screen Intent, and Display Over Other Apps in the app menu under Permissions.
- This is a personal utility repo rather than an actively maintained product, so expect things to reflect the features I wanted on Samsung One UI.

## License

MIT. See [LICENSE](LICENSE).
