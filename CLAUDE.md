# HalfNav

Navigation for only the part of a trip you need help with (to the interstate, or just the last
few miles). Android (Kotlin/Compose + Android Auto) and iPhone/iPad (SwiftUI) apps share a Kotlin
Multiplatform `core/`. See `README.md` for what the app does and how to set up and install it;
this file is about working on the code.

## Repo layout

- `core/` — shared Kotlin Multiplatform logic, no Android or iOS dependencies. Parses TomTom
  search/route/reverse-geocode responses and Google Places Autocomplete responses, finds the
  interstate handoff point, tags construction before/after it, snaps GPS fixes onto the route,
  words spoken directions, works out sunrise/sunset. Tests run on both JVM and the iOS simulator.
  Built as an XCFramework for the iOS app.
- `app/` — the Android app (Jetpack Compose). `app/src/main/java/io/github/mtsprout/halfnav/car/`
  is the Android Auto screens (androidx.car.app), which have no shared view model with the phone
  UI — see `TripPlanner.kt`, used by both.
- `ios/` — the iPhone/iPad app (SwiftUI). `ios/project.yml` is the XcodeGen source of truth for
  the generated `HalfNav.xcodeproj`; after changing it, run `cd ios && xcodegen generate`.
- `store/` — committed Play Store graphics (icon, feature graphic, screenshots). A real drive-view
  screenshot is intentionally not committed (it would show the maintainer's home streets).

## Build & test

```
./gradlew :core:allTests          # core tests, JVM + iOS simulator
./gradlew :app:assembleDebug       # debug APK
./gradlew :app:installDebug        # install on a plugged-in phone (adb)
./gradlew :app:bundleRelease       # release .aab for Play upload
./gradlew :app:assembleRelease     # release .apk (for aapt2 checks, sideloading)
```

iOS: `xcodebuild -project ios/HalfNav.xcodeproj -scheme HalfNav -destination 'generic/platform=iOS Simulator' clean build CODE_SIGNING_ALLOWED=NO`. Use `clean` after any `core/` change, or
Xcode's stale module cache gives a bogus "extra argument" error.

Needed in `local.properties` (gitignored) to build: `TOMTOM_KEY`. Optional: `GOOGLE_PLACES_KEY`
(search suggestions; without it, search falls back to TomTom alone — see "Google Places search"
below), `RELEASE_STORE_FILE`/`RELEASE_STORE_PASSWORD`/`RELEASE_KEY_ALIAS`/`RELEASE_KEY_PASSWORD`
(release signing).

## External services and their constraints

- **TomTom** — routing (with live traffic), fuzzy search, reverse geocoding, nearby-parking
  lookup. `app/TomTomClient.kt` is the only thing that calls it; `core/TomTomParser.kt`,
  `core/Search.kt`, `core/Parking.kt` parse its responses. Free tier is 2,500 calls/day per key,
  no card needed — generous for one user (an hour of driving is roughly 25 calls, mostly the
  4-minute traffic re-check in `DriveService.kt`).
- **Google Places (New)** — Android only, optional, search suggestions only. See below.
- **MapLibre + OpenFreeMap** — the map renderer and street tiles (`TripMap.kt` / `TripMap.swift`).
  Chosen partly *because* it's not Google: Google's Places terms forbid showing Google place
  content on a non-Google map, and this app's map is MapLibre.
- **Google Maps app** (optional handoff) — "Google from here" passes the destination to the
  installed Google Maps app via an intent/URL; HalfNav never embeds Google's Navigation SDK or
  turn-by-turn guidance using Google content, which its terms don't allow outside that SDK.

### Google Places search (Android)

Added for v2.6.0 because TomTom's fuzzy search misses or badly ranks many real-world businesses.
Google Places Autocomplete is **search-suggestions only** — nothing from Google is ever drawn on
the map, routed to, or saved to disk. Picking a suggestion re-resolves it with TomTom
(`core/GoogleSearch.kt`'s `GoogleMatch`, called from `app/GooglePlacesClient.kt`), and that
TomTom place is what the map, route, parking lookup, Home and Recents all use from then on. This
is a terms-of-service constraint, not just a style choice: Google's Places terms (1) forbid using
Places content with a non-Google map (HalfNav's is MapLibre), and (2) limit cached lat/lng to 30
days — re-resolving through TomTom sidesteps both.

- `app/PlaceSearch.kt` is the shared entry point for phone and car search: Google when
  `GooglePlacesClient.enabled` (a `GOOGLE_PLACES_KEY` was built in) and the call succeeds, else
  TomTom. A failed/quota-exhausted Google call falls back to TomTom silently, not as an error.
  Addresses opened from another app ("Open with… HalfNav") go through TomTom only — they need a
  resolved position immediately, not a suggestions list.
  - Only a Google *Autocomplete* request is made from typing; no Place Details call is made (the
    resolve step uses TomTom, not Google, keeping Google usage to free-tier Autocomplete only).
- The Google Cloud project is `halfnav`. Its API key ("HalfNav Places") is restricted to
  Places API (New) and the Android app's package + signing cert. Daily Autocomplete quota is
  capped at 500/day; a $1 budget alert is set on the linked billing account. Other Maps Platform
  APIs on that project (Routes, Geocoding, Navigation SDK, Street View, etc.) are deliberately
  disabled — HalfNav doesn't use them, so a leaked key couldn't be used for them either.
- Tests for the parsing/matching logic are in `core/GoogleSearchTest.kt` and need no network.

## Release process (Android, Play internal testing)

The maintainer has no Android emulator that boots, and sideloading a debug build onto the test
phone requires uninstalling the Play version first (loses Home/Recents) — so release testing
happens by uploading to Play's internal testing track, which keeps app data across versions. Full
notes and hard-won lessons (version-code churn, bundle-vs-draft gotchas, targetSdk requirements)
are **not duplicated here** — ask for them if deep in a release, since they're sized for an
in-session memory, not this file. The short version:

1. Bump `versionCode`/`versionName` in `app/build.gradle.kts` **and** `CURRENT_PROJECT_VERSION`/
   `MARKETING_VERSION` in `ios/HalfNav.xcodeproj/project.pbxproj` (both Debug and Release configs)
   together, even when a release is Android-only — Play **permanently burns** a version code on
   every upload attempt, rejected or not, so never reuse one.
2. `./gradlew :core:allTests :app:bundleRelease :app:assembleRelease`.
3. Commit on `develop`, push, `gh pr create` into `main`.
4. **The maintainer merges the PR and creates the GitHub release/tag themselves** — auto-mode
   permissions block `gh pr merge` and `gh release create` for the assistant. Tell them explicitly
   when both of those are ready for them to run (`! gh pr merge ...`, `! gh release create ...`).
5. The maintainer uploads `app/build/outputs/bundle/release/app-release.aab` to Play themselves.

Release builds restrict the Android Auto host to Google's allow-list; debug builds allow any
host, including the Desktop Head Unit (DHU) emulator used for local Android Auto testing.

## Conventions

- KDoc comments explain *why*, not just what (see any file in `core/`) — match that style.
- `core/` stays dependency-free of platform APIs so its tests run identically on JVM and iOS.
- Prefer `Edit`/`Write` over shell heredocs/`sed` for file changes in this repo.
- Never commit secrets: `local.properties`, `ios/Config/Secrets.xcconfig`, and the release
  keystore all stay out of git (already gitignored) — double-check before any broad `git add`.
