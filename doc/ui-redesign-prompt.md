# Prompt: modern UI for Coxswain Deluxe

Paste everything below the line into a new Claude Code session on the `dwhalk/coxswain-deluxe` repository.

---

You are redesigning the user interface of **Coxswain Deluxe**, an Android app (a fork of Sven Meier's Coxswain) that connects an Android phone to a **WaterRower S4** rowing machine and records workouts. I row with it at home. The app works, but the UI is clunky and dated. I want it to look and feel like a modern exercise app such as **Strava, URunn, Nike Run Club, Apple Fitness or Hydrow**: clean cards, big bold numbers, clear primary actions, good use of colour for effort zones, smooth transitions, and very easy to use with sweaty hands mid-row.

**The main rule: no existing feature may be removed.** Every feature listed under "Everything the app does today" must still be reachable in the new UI. It can move to a better place, such as a menu or a different screen, but it can't disappear. If you're unsure where something should live, ask me instead of dropping it.

## What I want

### 1. A new home screen
- A big, obvious **Free Row** button at the top. Tapping it shows a full-screen **5-second countdown** (5, 4, 3, 2, 1, Row!, with an optional beep or voice like the existing audio cues), then starts tracking a workout with no target. Distance, time, strokes, split, stroke rate, power, energy and pulse are recorded as usual.
- Below that, a **preset rows** section: a scrollable list of ready-made workouts grouped by type, for example:
  - **Intervals**: 8 × 500 m with 1 min rest, 4 × 1000 m with 2 min rest, Tabata (8 × 20 s hard / 10 s easy), 10 × 1 min on / 1 min off, a pyramid (250/500/750/500/250 m)
  - **Steady state**: 20 min, 30 min, 45 min, 60 min easy
  - **Distance tests**: 500 m, 2 km, 5 km, 10 km, half marathon (21,097 m)
  - **Calorie and stroke goals**: 200 kcal, 500 strokes
  - **Technique / low rate**: 20 min at rate 18–20 (uses the existing stroke-rate limit)
  Each preset card shows name, type, total distance or time, a difficulty or effort indicator, and a small segment-bar preview (the app already has `SegmentsView`).
- **My programs**: the user's own programs, still with select, new, edit, export, duplicate and delete.
- A compact **recent activity / weekly summary** strip (for example this week's metres, time and sessions, and the last workout), like Strava's feed.
- Show the rower connection state clearly (connected over USB or Bluetooth, or not connected) with a way to connect.

### 2. A new Profile screen
- Lets me set my **weight, height, age (or birth year), sex, maximum heart rate and resting heart rate**, plus a display name.
- **Weight already exists** as the `preference_weight` setting and feeds energy adjustment (`EnergyAdjuster`, with the `preference_adjust_energy` checkbox). Keep it as the single source of truth: the profile edits the same preference, so energy adjustment keeps working exactly as now. Don't create a second weight value.
- Respect the existing **unit preferences** (distance unit, energy unit). Weight and height need kg/lb and cm/ft-in (add a weight/height unit preference if needed).
- Store new values as SharedPreferences, the same way the app stores its other settings (propoid `Preference`).
- Max HR can default to an estimate from age (220 − age) and be used to show **heart-rate zones** in the workout and history views if the data is there. This is optional, so suggest it but don't block on it.
- Show lifetime totals on the profile (total metres, time, workouts), computed from existing workouts.

### 3. A modernised workout (live rowing) screen
- Big, high-contrast numbers that can be read from the rowing seat. Keep the **customisable value tiles**: long-press to choose which value each tile shows, plus add or remove tiles. Users depend on this.
- Current segment, target and limit progress shown prominently, with effort-zone colours (`Difficulty`: NONE, REST, EASY, MEDIUM, HARD, PEAK).
- Keep pause/stop, **picture-in-picture** (row while watching YouTube), and the **pace boat / challenge** display (delta distance or duration against a previous workout).

### 4. History and details
- **Workouts list** as cards with a mini chart or summary, still with sort, repeat, challenge, evaluate (opens details), export and delete.
- **Workout details** (`SnapshotsActivity`, MPAndroidChart): modern styling, still with all its charts and data.
- **Performance** (day/week/month statistics): keep it, restyled, perhaps as a Progress or Stats tab.

### 5. Navigation
Use a **bottom navigation bar** (for example Home · History · Stats · Profile) instead of the current top tabs. Settings, Import, Connect via Bluetooth, Mock, Help and Devices stay reachable, from Profile or a menu.

## Everything the app does today (none of it may be removed)

**Main screen today** (`MainActivity` with `ProgramsFragment`, `WorkoutsFragment`, `PerformanceFragment` in tabs):
- Programs: select, new, edit (`ProgramActivity`: segments with distance, duration, strokes or energy targets, limits on speed, stroke rate and pulse, and difficulty), export (file or share), duplicate, delete
- Workouts: sort, repeat, challenge, evaluate, export (TCX file or share, calendar, Google Fit), delete
- Performance: statistics by day, week and month
- Menu: Settings, Import (TCX workouts and `.coxswain` programs), Connect via Bluetooth, Mock rower (for testing without a rower), Help
- A banner for the currently selected program, with a stop button; tapping it reopens the workout screen
- Opening `.tcx` and `.coxswain` files shared from other apps (intent filters in the manifest)
- Starts automatically when the WaterRower is plugged in over USB OTG (`USB_DEVICE_ATTACHED`)

**Workout screen** (`WorkoutActivity`): customisable value bindings (distance, duration, strokes, energy, speed, pulse, stroke rate, stroke ratio, time, split, average split, delta distance, delta duration), segment progress (`SegmentsView`, `LevelView`), picture-in-picture, keep-screen-on, spoken and ringtone audio cues (`DefaultMotivator` with TextToSpeech), running in the foreground service (`GymService`)

**Workout details** (`SnapshotsActivity`): charts of the workout's snapshots

**Settings** (`res/xml/preferences.xml`), every one of which must stay:
- Training: split distance, adjust energy, weight, adjust speed, end workout automatically, show the result at the end
- Display: energy unit, distance unit, dark theme, picture-in-picture, Arabic numerals, reset workout bindings
- Audio: speak segment, speak limit, ringtones on/off, a ringtone for each difficulty (easy, medium, hard, peak) and for finishing
- Data: compact (how many workouts keep full detail), external storage location, automatic export, export track
- Integration: start an intent or URI when a workout starts (for example a YouTube video)
- Hardware: heart-rate sensor (WaterRower, Android sensor, Bluetooth LE, ANT+), legacy protocol, trace, log, devices

**Other:** Bluetooth rower and heart-rate pairing (`BluetoothActivity`, dialog theme), runtime permission handling (`PermissionActivity`), the scheduled database compaction job (`CompactService`), the crash report screen (`CrashActivity`), and the translations in `values-de` and `values-fr`.

## How the code works (read before changing anything)

- **Starting a workout:** `Gym.select(program)` selects a program. The workout record (`Workout`) is only created in `Gym.analyse()` when the first measurement with a value arrives from the rower (`measurement.anyTargetValue()`). Measurements come from `GymService` through a `Rower` (USB `wired/UsbRower`, Bluetooth `wireless/BluetoothRower`, or `mock/MockRower`).
- **Free Row** therefore means: show the countdown, then select a **Free Row program** that has a single segment with no target, which the workout runs until the user stops it. Check how `Gym.Progress.completion()` and `Segment` behave with no target, so a free row never "finishes" by itself and the result screen and saving still work. Decide whether time starts at the first stroke (the current behaviour, which matches the WaterRower's own clock) or at the end of the countdown, and tell me which you chose and why. If the rower isn't connected when Free Row is tapped, prompt to connect (USB, Bluetooth, or Mock for testing) instead of failing silently.
- **Presets** are ordinary `Program`s with `Segment`s (see `Program.meters`, `Program.minutes` and the default programs in `Gym.initialize()`). Mark them as presets (for example a new `Program` property, with a `GymVersioning` upgrade step) so they can be shown separately and **restored if deleted**, and never overwrite or duplicate the user's own programs. Existing users already have the old default programs. Leave those as theirs.
- **Database:** propoid (vendored under `propoid/`), SQLite through `Gym`/`Repository`. Any schema change needs a `GymVersioning` upgrade that keeps existing workouts and programs. **Never lose workout history.**
- **Important pitfall:** propoid sends change notifications to the authority set by `Reference.setAuthority(...)` in `Coxswain.onCreate()`. It must match the `GymContentProvider` authority (`${applicationId}.gym`) in the manifest, or Android 16 kills the app at start. Don't change either.
- **Build constraints:** Java 8 source level, View-based UI (XML layouts, AndroidX, Material Components; currently `material:1.2.0`, and you may upgrade it if everything still builds), minSdk 21, compileSdk 35, **targetSdk 29: don't raise it** in this work, because that needs separate permission and service changes. Don't introduce Kotlin or Jetpack Compose unless you first explain why it's worth it and I agree.
- Keep light **and** dark themes working (`LightTheme`, `DarkTheme`, the `preference_theme_dark` setting), and add the new strings to `values-de` and `values-fr` too (a best-effort translation is fine).
- The app id is `dwhalk.coxswaindeluxe`, so it installs alongside the original Coxswain. Keep it.

## How to work

1. **Mock up first.** Before touching the app, make clickable HTML mockups of the new Home (with the Free Row countdown and presets), Profile, live workout screen and History, sized like a phone screen (my phone is a Samsung Galaxy S22+ on Android 16), in both light and dark. Publish them as an artifact so I can open them on my phone. Wait for my feedback before implementing.
2. **Implement in small phases** so the app keeps working after each one, for example: (a) theme, colours, typography and bottom navigation; (b) Home with Free Row and presets; (c) Profile; (d) live workout screen; (e) history, details and stats. After each phase, build the APK, send it to me, and list exactly where each existing feature now lives.
3. **Testing:** this environment has no Android emulator. Install the Android SDK command-line tools from dl.google.com into the scratchpad, point `local.properties` at it (it's git-ignored), and build with `./gradlew assembleRelease`. For a launch smoke test, a temporary Robolectric 4.11.1 test (`Robolectric.buildActivity(MainActivity.class).setup()`, `@Config(sdk = 34)`, `testOptions.unitTests.includeAndroidResources = true`) works on this JDK 21. The old tests under `app/src/test` use an outdated Robolectric API and don't compile, so move them aside temporarily and put them back afterwards. My phone is the final check, and the crash report screen will show me any error to send you.
4. Work on a `claude/...` branch, commit each phase, and push. Don't push to `master` or open a pull request unless I ask.
5. At the end, give me a **feature checklist**: every item from "Everything the app does today", with where it lives in the new UI.
