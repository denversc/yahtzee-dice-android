# Yahtzee Dice

A Kotlin and Jetpack Compose Android app for rolling 5 standard 6-sided dice and playing pass-and-play Yahtzee with official scoring rules.

## Features

- **Classic 5-dice rolling**: Fixed 5 dice slots, tap to hold/unhold between rolls, 3-roll turn counter, tumble/bounce animations, and subtle haptic feedback.
- **Official Hasbro Yahtzee rules**:
  - Upper section bonus (+35 points at 63+)
  - Yahtzee bonus (+100 points for each additional Yahtzee after scoring 50)
  - Full Joker placement rules
- **Multiplayer pass-and-play (1–6 players)**:
  - Player setup screen on first launch to choose 1–6 players and custom names
  - Side-by-side horizontally scrollable scorecard with pinned category column and highlighted active player
  - Live potential-score previews on eligible open cells; instant scoring with Undo
  - Final podium/standings screen with Play Again and New Game actions
- **Persistence & Theme**:
  - Auto-saves the current game (including undo history and last player names) using DataStore Preferences
  - Material 3 light/dark theme with dynamic color and ivory vector dice
  - Portrait-locked layout targeting `minSdk = 37` (`compileSdk = 37`, `targetSdk = 37`)

## Build & Verify

```bash
./gradlew check assembleDebug
```

Build a release APK signed with the local debug key:

```bash
./gradlew --init-script "$PWD/scripts/sign_release_with_debug.gradle" assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.
