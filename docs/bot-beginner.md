# Beginner Bot Intelligence

This document describes the behavior and recorded design decisions for the **Beginner** bot
intelligence tier (`BotIntelligence.BEGINNER`), implemented in `BeginnerBotStrategy` (`:bot`
subproject).

## Overview & Design Philosophy

**Beginner** is Tier 2 of the 5-tier bot intelligence ladder (**Monkey**, **Beginner**,
**Intermediate**, **Advanced**, **Expert**), sitting above **Monkey** (pure random play) and below
**Intermediate** (see [bot-intermediate.md](bot-intermediate.md)) and future **Advanced** and
**Expert** tiers.

- **Archetype (`Greedy`)**: Plays like an intuitive casual player focused purely on maximizing the
  current turn's hand and immediate score. It does **not** perform long-term planning—specifically,
  it ignores the +35 Upper Bonus threshold, does not conserve `Chance` for later turns, and does not
  compute expected values across future turns.
- **Scorecard awareness (`Aware`)**: Before holding dice toward any pattern, Beginner checks whether
  at least one category that rewards that pattern is still open on its scorecard, so it never wastes
  rolls chasing already-filled categories.
- **Measured strength (`~198–206` avg)**: In 2,000-game solo Monte Carlo benchmarks
  (`BotBenchmarkTest`, `Random(2026)`), `Beginner (BALANCED)` averages **`204.3`** (`5.9%` Upper
  Bonus rate, `18.3` avg `Chance`; `198.2–205.6` across all six personalities)—decisively ahead of
  **Monkey** (`97.2`) while sitting cleanly below **Intermediate** (`225.3–229.4`; see
  [Calibrated Monte Carlo Benchmarks](bot-intermediate.md#calibrated-monte-carlo-benchmarks)).
- **Reproducibility**: Given the same `(state, personality, random)` seed,
  `BeginnerBotStrategy.decide` is reproducible—using `random` only for subtle near-tie randomization
  (see [Personality](#personality-tiebreaks--quirks-hidden-pergamepersisted-nearties) below) so
  multi-bot games stay varied without drifting out of the Beginner strength band.

## Decision Flow

On each decision step (`rollCount` in `1..3`):

1. **Roll 3**: Always commits a score using [Category Selection](#category-selection).
2. **Rolls 1 & 2 — Early Stopping**: Checks [Early Stopping Rules](#early-stopping-rules-madehands).
   If a made hand applies, commits that score immediately.
3. **Rolls 1 & 2 — Die Holding**: Otherwise evaluates the
   [Die-Holding Priority Ladder](#die-holding-strategy-rolls-1--2) from top to bottom and returns
   the first matching `BotDecision.HoldAndRoll` (or `BotDecision.Score(CHANCE)` in the all-5-high
   `Chance` fallback guard).

## Early Stopping Rules (`MadeHands`)

On Rolls 1 and 2, Beginner stops early and scores immediately only when holding a completed hand
that cannot be improved further:

1. **Yahtzee (`50`)** when `Yahtzee` is open → score `Yahtzee`.
2. **Large Straight (`40`)** when `Large Straight` is open → score `Large Straight`.
3. **Full House (`25`)** when `Full House` is open → score `Full House` (locks in the completed Full
   House even if `Three of a Kind` sums higher, such as `6, 6, 6, 5, 5`).
4. **Small Straight (`30`)** when `Small Straight` is open **and** `Large Straight` is already
   filled → score `Small Straight`.
   - If `Large Straight` is still open, Beginner does **not** stop early; it holds the 4 straight
     dice and rolls the 5th die for a risk-free shot at `40`.
5. **Five of a Kind (when `Yahtzee` is already filled)**: Stops early and scores via
   [Category Selection](#category-selection) when either:
   - The matching upper category (`Ones`–`Sixes`) is still open, or
   - All five dice are `6`s and any of `Four of a Kind`, `Three of a Kind`, or `Chance` is open.

## Die-Holding Strategy (Rolls 1 & 2)

### Recognized Patterns (`Standard`)

Beginner recognizes intuitive patterns most casual players spot immediately:

- **Multiples** (pairs, triples, four-of-a-kind, or matching an open upper face)
- **Two Pair → Full House** (holding both pairs and rerolling the odd die when `Full House` is open)
- **Consecutive Straights** (3-in-a-row and 4-in-a-row consecutive runs)

Subtle patterns such as gapped 4-die straights (e.g., `1-2-4-5`) are intentionally omitted and
reserved for **Intermediate** and above.

### Hold Priority Order (`PairsFirst`)

Patterns are evaluated strictly in this order, skipping any pattern whose rewarding categories are
all closed:

| Priority | Pattern                                                                | Required Open Categories                                          | Held Dice                                                                                                                                                                                     |
| -------- | ---------------------------------------------------------------------- | ----------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 0        | **5-of-a-kind** _(when `Yahtzee` & matching upper closed, face `< 6`)_ | `Full House`, `Four of a Kind`, or `Three of a Kind`              | First 3 dice (`Full House` or `3×`) or first 4 dice (`4×`) so at least 1 die rerolls; otherwise falls through to Fallback                                                                     |
| 1        | **4-of-a-kind**                                                        | Matching upper, `3×`, `4×`, or `Yahtzee` _(or `Full House` only)_ | All 4 matching dice _(or 3 of the 4 when only `Full House` is open, leaving 2 dice to roll a pair)_                                                                                           |
| 2        | **4-in-a-row straight**                                                | `Large Straight` or `Small Straight`                              | Exactly 1 die per face in the run (`3-4-5-6`, `2-3-4-5`, or `1-2-3-4`), leaving any duplicate unheld                                                                                          |
| 3        | **3-of-a-kind**                                                        | Matching upper, `3×`, `4×`, `Full House`, or `Yahtzee`            | All 3 matching dice                                                                                                                                                                           |
| 4        | **Two Pair**                                                           | `Full House`                                                      | All 4 dice of both pairs (rerolling the 1 odd die)                                                                                                                                            |
| 5        | **Single Pair**                                                        | Matching upper, `3×`, `4×`, `Full House`, or `Yahtzee`            | Both dice of the best pair: prefers a face with an open upper category first, then the pair with more already-held dice when only `Yahtzee` applies, then higher face value (`6` down to `1`) |
| 6        | **3-in-a-row straight**                                                | `Small Straight` or `Large Straight`                              | Exactly 1 die per face in the run; prefers open-ended middle runs (`3-4-5`, `2-3-4`) over edge runs (`4-5-6`, `1-2-3`)                                                                        |
| 7        | **Fallback (`HighestOpen`)**                                           | Any open upper box, else `Chance`, else none                      | See below                                                                                                                                                                                     |

### Sticky Holds (`Sticky`, `IncludePairs`, `LeftToRight`, `UnholdFirst`)

To avoid unnecessary visual hold/unhold shuffling between rolls without changing expected score:

- **Duplicate-face subsets**: When selecting a subset of matching dice (runs, 3-of-4 matching dice
  for `Full House`, or 3/4 of a 5-of-a-kind), Beginner prefers indices that are already held in
  `state.held` (left-to-right), then fills any remaining slots left-to-right among unheld matching
  indices (`LeftToRight`).
- **Equivalent Yahtzee-only pairs (`IncludePairs`)**: When two pairs are strictly equivalent
  (neither has an open upper box and `Full House`, `Three of a Kind`, and `Four of a Kind` are all
  closed, leaving only `Yahtzee`), Beginner prefers the pair with more already-held dice before
  falling back to higher face value.
- **Hold-transition ordering (`UnholdFirst`)**: When a bot's `HoldAndRoll` both unholds and holds
  dice (such as pivoting from a pair to a straight), `YahtzeeViewModel` animates all unholds
  left-to-right first, then all holds left-to-right, so all 5 dice never briefly appear held at
  once.

### Fallback Hold (`HighestOpen`)

When no multiple or consecutive straight pattern applies:

1. Find the highest die face (`6` down to `1`) present in the current dice whose upper category is
   still open, and hold all dice showing that face.
2. Otherwise, if `Chance` is open, hold all dice showing `5` or `6`.
   - **All-5-held guard**: If all 5 dice are already `>= 5`, stop early and score `Chance` instead
     of rerolling a `5` or violating `BotDecision.HoldAndRoll`'s at-least-one-unheld invariant.
3. Otherwise, hold nothing (`[false, false, false, false, false]`) and reroll all 5 dice.

## Category Selection

- **Positive scores (`Allow` Chance)**: Always picks the open category with the highest immediate
  score. `Chance` is treated identically to any other open category and taken whenever it scores
  strictly higher than every other open box.
- **Exact tie-breaking (`SpecificFirst`)**: When multiple open categories tie for the highest
  positive score (e.g., `4, 4, 4, 4, 2` scoring `18` in `Four of a Kind`, `Three of a Kind`, and
  `Chance`), Beginner picks the first tied category in this order:
  1. `Yahtzee`
  2. `Large Straight`
  3. `Small Straight`
  4. `Full House`
  5. `Four of a Kind`
  6. `Three of a Kind`
  7. `Sixes` → `Fives` → `Fours` → `Threes` → `Twos` → `Ones`
  8. `Chance`
- **Zero-score sacrifice order (`LowValue`)**: When every open category scores `0` on Roll 3,
  Beginner scratches the first open category in this fixed order:
  1. `Ones`
  2. `Twos`
  3. `Yahtzee`
  4. `Threes`
  5. `Large Straight`
  6. `Four of a Kind`
  7. `Fours`
  8. `Small Straight`
  9. `Full House`
  10. `Fives`
  11. `Three of a Kind`
  12. `Sixes`
  13. `Chance`

## Stakes-Aware Suspense Pacing (`Tiered`, `KeepSnappy`, `BeforeOnly`)

To give animated bot turns natural tabletop tension without changing Beginner's decisions,
`BeginnerBotStrategy` attaches a `BotDecisionPacing` tier to each `BotDecision`:

| Pacing Tier | Extra Delay | Triggers                                                                                                                                                                                                                                         |
| ----------- | ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ROUTINE`   | `+0 ms`     | All ordinary holds and non-jackpot positive scores                                                                                                                                                                                               |
| `MODERATE`  | `+250 ms`   | Two Pair chasing open `Full House` (Roll 1→2); scoring `Full House` (`25`); forced `0` scratch on ordinary categories                                                                                                                            |
| `HIGH`      | `+400 ms`   | 4-of-a-kind chasing open `Yahtzee` or 4-in-a-row chasing open `Large Straight` (Roll 1→2); Two Pair chasing open `Full House` on the final roll (Roll 2→3); scoring `Large Straight` (`40`); forced `0` scratch on `Yahtzee` or `Large Straight` |
| `PEAK`      | `+600 ms`   | 4-of-a-kind chasing open `Yahtzee` or 4-in-a-row chasing open `Large Straight` on the final roll (Roll 2→3); scoring `Yahtzee` (`50`)                                                                                                            |

- **Placement (`BeforeOnly`)**: On `HoldAndRoll`, the extra beat runs right before rolling (even
  when **Sticky** leaves holds unchanged). On `Score`, it runs right before committing the score
  (leaving the normal `450 ms` turn-start gap before a consecutive bot turn).
- **Roll Animations disabled (`KeepSnappy`)**: When `rollAnimationEnabled == false`, extra suspense
  delays are skipped so animation-off turns remain as fast as possible.

## Telegraph Intent Cues (`TonalCard`, `HoldsAndSuspense`, `Varied`, `KeepDuringRoll`, `Toggleable`)

To make Beginner's plans immediately legible and fun to watch without changing its decisions:

- **Typed intents (`:bot`)**: `BeginnerBotStrategy` attaches a typed `BotIntent` to every
  `HoldAndRoll` (12 situations covering Yahtzee/Large Straight/Full House/Straight chases, keeping
  faces, high dice for `Chance`, kicker rerolls, and full rerolls) plus every suspenseful `Score`
  (Jackpots: `Yahtzee`, `Large Straight`, `Full House`; and forced zero scratches). Routine `0 ms`
  positive scores emit `intent = null` so cues never flash unreadably.
- **Curated varied phrasing (`:app`)**: `CuratedBotIntentFormatter` maps each `BotIntent` to a
  curated 20-phrase pool (concise + playful mix), avoiding immediate back-to-back repeats.
- **Non-interactive `TonalCard` status strip**: During bot turns, `GameScreen` replaces the disabled
  `RollButton` inside its exact vertical box height (zero layout shift) with `BotStatusCard`
  (`surfaceContainerHigh` fill, `outlineVariant` border, `primary` robot icon, high-contrast
  `onSurface` text with crossfade transitions).
- **Lifecycle (`KeepDuringRoll`)**: Hold intent phrases stay visible while the next roll tumbles and
  settles; if the exact same `BotIntent` persists on the next roll of the turn, the same phrase is
  reused unchanged, updating only when the intent changes and clearing when the turn ends.
- **Settings (`Toggleable` + `BotsSubpage`)**: Controlled by **Settings → Bots → Bot Commentary**
  (`AppSettings.botCommentaryEnabled`, default `true`). When disabled (or on Monkey turns / before
  Roll 1), `BotStatusCard` shows `"<Bot> is playing..."`.
- **Bot Turn Animation (`BorderTrace`, `Shader + Ribbon`, `Steady`, `Resume`)**: While any bot turn
  is active, a single-pass AGSL `RuntimeShader` (`BotBorderTraceShader`) glides a wide, continuous
  ribbon of light (~`42%` perimeter span, `5 s` per constant-speed orbit) directly along the `1.dp`
  rounded perimeter of `BotStatusCard` with a smooth Gaussian halo, resuming from its last perimeter
  position across human turns. Toggleable independently via **Settings → Bots → Bot Turn Animation**
  (`AppSettings.botTurnAnimationEnabled`, default `true`).
- **Bot-to-Bot Turn Handoffs (`TurnBeat` + `SurfaceSweep` + Per-Bot `Harmonized` Accents)**: When
  one bot hands off directly to another bot, `YahtzeeViewModel` uses a slightly longer `850 ms`
  start beat (`botToBotTurnStartDelayMs`, versus `450 ms` after a human turn) so the previous bot's
  final dice and the next bot's `"<Bot> is playing..."` header register clearly, paired with a
  one-time `1.0 s` angled raised-cosine sheen sweeping left-to-right across the interior of
  `BotStatusCard` (honoring `AppSettings.botTurnAnimationEnabled`). Each bot seat (`0..5`, indexed
  among bots) also receives a consistent Material You–harmonized accent color (`BotAccentColors`:
  Bot 1 uses `primary`; Bots 2–6 rotate perceptual OKLCH hue by `120°`, `240°`, `60°`, `180°`,
  `300°` at matched lightness and chroma, with a chroma floor for monochrome wallpapers) applied
  `CardWide` across `BorderTrace`, `SurfaceSweep`, and the `SmartToy` icon; on consecutive bot
  handoffs, `SurfaceSweep` enters immediately in the incoming bot's color while `BorderTrace` and
  the `SmartToy` icon crossfade smoothly (`SmoothFade`, `450 ms`).

## Personality (`TieBreaks` + `Quirks`, `Hidden`, `PerGamePersisted`, `NearTies`)

To make multi-bot games feel like playing with distinct casual players rather than cloned flowcharts
(without shifting average scores out of the Beginner band), `BeginnerBotStrategy` combines hidden
per-bot quirks with near-tie randomization:

- **Six hidden quirks (`BeginnerPersonality`)**:
  - `BALANCED` — Standard Beginner priorities with `NearTies` randomization.
  - `STRAIGHT_FAN` — Checks 3-in-a-row straight draws before low single pairs (`1`s–`3`s) while a
    straight category is open (respecting already-held pairs on Roll 2).
  - `SAFE_SCORER` — Locks in a made `Small Straight` (`30`) early on Roll 1–2 even while
    `Large Straight` is open, and scratches low-odds longshots (`Yahtzee`, `Large Straight`,
    `Four of a Kind`) before upper boxes.
  - `YAHTZEE_DREAMER` — Moves `Yahtzee` near the bottom of zero-scratches (just above `Sixes` /
    `Chance`) and, on Roll 1 Two Pair with a `5`s or `6`s pair while `Yahtzee` is open, holds just
    that high pair instead of both pairs for `Full House`.
  - `UPPER_HUNTER` — Breaks equal positive score ties toward upper categories over
    `Three`/`Four of a Kind`, prefers keeping an open high upper pair (`4`s–`6`s) over a Two-Pair
    `Full House` chase, and scratches lower-section longshots before `Fours`+.
  - `HIGH_ROLLER` — Snubs low single pairs (`1`s–`2`s) in favor of holding a single `6` whenever
    `Sixes`, `Three of a Kind`, or `Four of a Kind` is open (respecting already-held pairs on Roll
    2).
- **Near-tie randomization (`NearTies`)**: Uses `random` to break strict Yahtzee-only pair ties,
  pick randomly within tight zero-scratch tiers (such as `[Ones, Twos]`,
  `[Large Straight, Four of a Kind]`, and `[Small Straight, Full House]`), and apply a `25%` Roll 1
  wobble on close hold forks (low single pair vs. open-ended `2-3-4`/`3-4-5` straight draw; Two Pair
  vs. an open `5`s/`6`s upper pair) without disturbing Sticky holds on Roll 2.
- **Hidden & `PerGamePersisted`**: Personalities stay completely under the hood (zero Setup or Game
  UI clutter). On each new game and `Play Again`, `BotStrategies.assignProfiles` deals unique
  personalities without replacement across Beginner seats (up to 6 distinct quirks), stored in
  `:app`'s `GameSession.botProfiles` (`BotProfile.Beginner`) and serialized via `GameStateCodec`
  under the `"bot_personalities"` JSON key (`@SerialName("bot_personalities") val botProfiles`,
  keeping `:engine` untouched) so every bot retains its exact quirk across app restarts.

## Tier Routing

In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy`
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(see
  [bot-intermediate.md](bot-intermediate.md))_
- `BotIntelligence.ADVANCED` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Advanced is
  implemented)_
- `BotIntelligence.EXPERT` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Expert is
  implemented)_
