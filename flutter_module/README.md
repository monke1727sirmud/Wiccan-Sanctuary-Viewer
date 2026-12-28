# Wiccan Sanctuary — Flutter companion panels (Dart)

Job: inventory and settings panels.

Stage 3 source, embedded in the app since 0.4.0:

- `lib/main.dart` — Inventory & settings panel. Shows
  "Not logged in." before login and after logout, or the
  avatar name, grid name and friends counts handed over
  by the Kotlin shell (names and counts only). Since
  0.5.0 inventory is real (fetch fallbacks and
  stage-specific errors since 0.5.1): the panel fetches
  folders
  read-only from the shell one at a time (top-level
  folders with counts, tap to open, obvious Back,
  search-this-folder, loading/empty/error-with-Retry
  states), navigating by opaque handle so no UUID ever
  crosses the bridge. Settings are real but local
  to this panel only (larger panel text, show help
  tips); they do not change login, chat or friends, and
  they reset each time the panel opens. Close asks the
  shell to return to the Panels tab; the phone Back
  button does the same.
- `lib/bridge.dart` — bridge contract with the Kotlin
  shell (see `../docs/bridge-contract.md`): the
  `wiccan_sanctuary/panels` method channel, the
  names/counts panel state, and the panel-local settings
  logic. Bad state reads as "Not logged in." instead of
  throwing.
- `test/bridge_test.dart` — bridge, panel state,
  settings, honesty wording and widget tests.
- `analysis_options.yaml` — flutter_lints rules, no
  suppressions. The panel uses `package:material_ui`
  (Flutter 3.50 deprecates `package:flutter/material.dart`).

## Honest state in 0.5.1

The panel is embedded in the Android app as an add-to-app
module: `pubspec.yaml` carries the `module:` section,
`flutter pub get` generates the Android library under
`.android/`, and the host app's `settings.gradle.kts`
includes it as the `:flutter` project. The Panels tab's
**Open inventory & settings** button opens it inside the
app. Embedding needed the deliberate toolchain upgrade
to Gradle 9.5, AGP 9.3.1, Kotlin 2.4.20, compile/target
SDK 36 and NDK 28.2, matching Flutter 3.50.4 defaults.

`flutter analyze` reports **no issues** and
`flutter test` passes **21/21** in the build sandbox.
The panel was proven live on the Galaxy in 0.4.0/0.4.2;
the 0.5.0 real-inventory fetch failed live on the
Galaxy behind one generic message; 0.5.1 adds fallback
routes and stage-specific plain errors in the shell,
plus a labelled folder-names-only degraded view here.
It is not proven live until Galaxy screenshots show
the user's own folders and a folder's contents, or the
exact stage wording. Browsing is read-only: wearing,
rezzing, moving and deleting are not built yet.

Re-run the proof with:

```
cd flutter_module
flutter pub get
flutter analyze
flutter test
```

`flutter pub get` must run before building the Android
app from a fresh copy, so `.android/` exists; the host
app also needs `local.properties` with `sdk.dir` and
`flutter.sdk` (see the top-level README).
