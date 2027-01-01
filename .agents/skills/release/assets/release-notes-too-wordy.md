## What's Changed

<!-- Drafted user-facing release notes (deduplicate before publishing) -->

- **3D dice & refreshed tray:** Replaced flat 2D dice with glossy, rounded 3D ivory dice featuring
  carved pips, tumbling and bouncing physics, subtle rolling shadows, and a theme-matched recessed
  dice tray (in both light and dark modes). Held dice stay at full size inside a highlighted outer
  ring with a **HELD** badge, and the setup screen shows matching 3D preview dice.
  (https://github.com/denversc/yahtzee-dice-android/pull/12)
- **Redesigned scorecard:** Reorganized the scorecard into three clean cards—Upper (with the +35
  bonus), Lower, and Total—using compact category icons, a side-by-side layout for solo games, a
  continuous highlight outline around the active player's column, uniform score preview pills, and
  full-row tap-to-score. (https://github.com/denversc/yahtzee-dice-android/pull/13,
  https://github.com/denversc/yahtzee-dice-android/issues/8)
- **Smoother turn flow & visual feedback:** Sped up dice rolls, delayed score previews until the
  dice finish settling, kept the just-recorded score highlighted until your next roll (even if you
  close and reopen the app), added a confetti pop when you earn the +35 upper-section bonus, and
  refreshed turn prompts (hiding remaining-roll dots before your first roll).
  (https://github.com/denversc/yahtzee-dice-android/pull/14)
- **Built-in scoring help:** Added a **How to Score** guide in the menu and long-press help sheets
  on every category row—including **Upper Bonus (+35)**—with short rule explanations and example
  dice. (https://github.com/denversc/yahtzee-dice-android/pull/15)
- **Streamlined menu & game-over banner:** Combined the top-bar actions into a single menu (**Undo
  Last Score**, **New Game**, **How to Score**, and **Settings**), removed the extra confirmation
  prompt when starting a new game (pressing Back on the setup screen returns to your active game),
  and replaced the end-of-game pop-up with a compact **Game Complete!** banner at the bottom that
  highlights the winning column(s) (or none on an all-way tie) and includes **Play Again**.
  (https://github.com/denversc/yahtzee-dice-android/pull/16)
- **Vibration, sound & animation controls:** Added dedicated **Vibration** and **Sound** pages in
  Settings with separate toggles for **Roll Dice**, **Hold / Unhold Die**, **Score Category**, and
  **Undo Score** (all enabled by default), plus a **Dice Animation** toggle under **Appearance**.
  (https://github.com/denversc/yahtzee-dice-android/pull/17)
- **Updated Hide Status Bar & About label:** Changed full-screen mode to **Hide Status Bar** so the
  navigation bar stays visible while playing, and updated the About version label to "Yahtzee Dice
  v1.1.0". (https://github.com/denversc/yahtzee-dice-android/pull/18)
- **Better display & font scaling:** Improved layout and text scaling across large font and display
  sizes so scores, icons, the **HELD** badge, buttons, scoring examples, and the **Game Complete!**
  banner fit cleanly without clipping or overlapping.
  (https://github.com/denversc/yahtzee-dice-android/pull/18)

**Full Changelog**: https://github.com/denversc/yahtzee-dice-android/compare/v1.0.0...v1.1.0
