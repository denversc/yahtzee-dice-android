# Beginner Bot Intelligence

This document describes the behavior and recorded design decisions for the **Beginner** bot
intelligence tier (`BotIntelligence.BEGINNER`), implemented as the unified singleton
`object BeginnerBotStrategy : BotStrategy` alongside `BeginnerScoringPolicy` and
`BotDecisionAnnotator` (`:bot` subproject).

## Overview & Design Philosophy

**Beginner** is Tier 2 of the 5-tier bot intelligence ladder (**Monkey**, **Beginner**,
**Intermediate**, **Advanced**, **Expert**), sitting squarely at the midpoint between **Monkey**
(pure random play) and **Intermediate** (see [bot-intermediate.md](bot-intermediate.md)), below
**Advanced** (see [bot-advanced.md](bot-advanced.md)) and **Expert** (see
[bot-expert.md](bot-expert.md)).

- **Setup subtitle (`SimpleMatches`)**: `"Chases simple matches and plays casually"`.
- **Archetype (`Midpoint`, casual & impatient)**: Plays like a relaxed beginner who spots simple
  matches and made jackpots one turn at a time without long-term planning—it ignores the `+35` Upper
  Bonus threshold, does not conserve `Chance`, often stops early on Rolls 1–2 when a "good enough"
  hand lands (`ImpatientStops`), picks loosely among plausible top boxes (`PlausibleTop`), and
  scratches randomly when forced to take a zero (`NaiveScratches`).
- **Scorecard awareness (`Aware`)**: Before holding dice toward any multiple or 4-in-a-row straight,
  Beginner checks whether at least one category that rewards that pattern is still open on its
  scorecard, so it never wastes rolls chasing already-filled categories.
- **Measured strength (`Midpoint`, `~165.1` avg)**: In 2,000-game solo Monte Carlo benchmarks
  (`BotBenchmarkTest`, `Random(2026)`), **Beginner** averages **`165.1`** (`0.3%` Upper Bonus rate,
  `17.8` avg `Chance`, `2.02` avg zeroes)—decisively ahead of **Monkey** (`97.2`; `94.1%` 2-player
  Beginner win rate) while sitting cleanly below **Intermediate** (`201.3–204.0`; `75.9%` 2-player
  and `82.9%` 4-player 2v2 Intermediate win rates; see
  [Calibrated Monte Carlo Benchmarks](#calibrated-monte-carlo-benchmarks) and
  [bot-intermediate.md](bot-intermediate.md#calibrated-monte-carlo-benchmarks)).
- **Reproducibility & built-in variety**: Given the same `(state, random)` seed,
  `BeginnerBotStrategy.decide` is reproducible. Probabilistic early stopping, plausible-band
  category picks, random zero scratches, and strict pair tie-breaks provide natural tabletop variety
  across multi-bot games without requiring separate hidden personalities.

## Decision Flow

On each decision step (`rollCount` in `1..3`):

1. **Roll 3**: Always commits a score using `BeginnerScoringPolicy.chooseCategory`
   ([Category Selection](#category-selection-plausibletop--naivescratches)), annotated via
   `BotDecisionAnnotator.annotateScore`.
2. **Rolls 1 & 2 — Early Stopping**: Checks `BeginnerScoringPolicy.earlyStopCategory`
   ([Early Stopping Rules](#early-stopping-rules-impatientstops-probabilistic)). If an always-stop
   jackpot, rewarding five-of-a-kind, or probabilistic impatient stop triggers, commits that score
   immediately.
3. **Rolls 1 & 2 — Die Holding**: Otherwise evaluates the
   [Die-Holding Priority Ladder](#die-holding-strategy-rolls-1--2) (`SimplerPatterns`) from top to
   bottom and routes the target hold mask through `BotDecisionAnnotator.annotateHold` (or commits
   `BotDecision.Score(CHANCE)` in the all-5-high `Chance` fallback guard).

## Early Stopping Rules (`ImpatientStops`, `Probabilistic`)

On Rolls 1 and 2, `BeginnerScoringPolicy.earlyStopCategory` evaluates stopping rules in this order:

1. **Always-stop made jackpots** _(highest-scoring open box first)_:
   - **Yahtzee (`50`)** when `Yahtzee` is open → score `Yahtzee`.
   - **Large Straight (`40`)** when `Large Straight` is open → score `Large Straight`.
   - **Small Straight (`30`)** when `Small Straight` is open → score `Small Straight` (**even when
     `Large Straight` is also still open**, banking the guaranteed `30` rather than risking a roll).
   - **Full House (`25`)** when `Full House` is open → score `Full House`.
2. **Five of a Kind (when `Yahtzee` is already closed)**:
   - If at least one rewarding box is open (the matching upper category, `Four of a Kind`,
     `Three of a Kind`, or `Chance`), stops early and commits via
     [Category Selection](#category-selection-plausibletop--naivescratches).
   - If none of those boxes are open, does **not** stop early and falls through to Fallback.
3. **Dramatic 1-die jackpot chase exemptions** _(never impatiently stopped)_:
   - **4-of-a-kind** while `Yahtzee` is still open → keeps rolling for `Yahtzee`.
   - **4-in-a-row straight** (`1..4`, `2..5`, or `3..6`) while `Large Straight` is still open
     (`Small Straight` is already closed if reached here) → keeps rolling for `Large Straight`.
4. **Zero-only roll guard**:
   - Never stops early when every open category scores `0`.
5. **Probabilistic impatient stops (`Probabilistic`)**:
   - **Roll 1 (`55%`, `IMPATIENT_STOP_ROLL_1_PROBABILITY = 0.55f`)**: Stops early and commits via
     [Category Selection](#category-selection-plausibletop--naivescratches) when holding a "good
     enough" open hand:
     - `Four of a Kind` (`maxCount >= 4`) with `Four of a Kind` open (`Yahtzee` is already closed),
     - `Three of a Kind` (`maxCount >= 3`) with `Three of a Kind` open,
     - `2+` matching dice for an open upper category (`Ones`–`Sixes`), or
     - Open `Chance` scoring `>= 18` (`SOLID_CHANCE_THRESHOLD = 18`).
   - **Roll 2 (`85%`, `IMPATIENT_STOP_ROLL_2_PROBABILITY = 0.85f`)**: Stops early and commits via
     [Category Selection](#category-selection-plausibletop--naivescratches) whenever **any** open
     category scores `> 0`.

## Die-Holding Strategy (Rolls 1 & 2)

### Recognized Patterns (`SimplerPatterns`)

Beginner recognizes only the most obvious tabletop holds:

- **Obvious multiples**: single pairs, triples, and four-of-a-kind.
- **Made 4-in-a-row straights**: consecutive runs (`3-4-5-6`, `2-3-4-5`, `1-2-3-4`) when
  `Large Straight` is open and `Small Straight` is already closed.

More involved draws are intentionally dropped from Beginner and reserved for **Intermediate** and
above:

- **Dropped `Two Pair → Full House`**: Two Pair is treated simply as choosing a single pair rather
  than holding 4 dice for a `Full House` draw.
- **Dropped `3-in-a-row` straight draws**: Beginner does not spot partial 3-die straight draws.
- **Dropped `5-of-a-kind` kicker splits**: When `Yahtzee` and all rewarding boxes are closed, a
  five-of-a-kind falls cleanly through to Fallback instead of splitting dice for `Full House` or
  kickers.
- **No gapped straights**: Inside 4-die gapped straight draws (e.g., `1-2-4-5`) belong to
  **Advanced** and above (see [bot-advanced.md](bot-advanced.md)).

### Hold Priority Order

Patterns are evaluated strictly in this order, skipping any pattern whose rewarding categories are
all closed:

| Priority | Pattern                                                                    | Required Open Categories                                          | Held Dice                                                                                                                                                                                                                           |
| -------- | -------------------------------------------------------------------------- | ----------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 0        | **5-of-a-kind** _(only reached if `Yahtzee` & all rewarding boxes closed)_ | _(none — routes directly to Fallback)_                            | Falls through directly to Fallback (`HighestOpen`), dropping `5-of-a-kind` kicker splits                                                                                                                                            |
| 1        | **4-of-a-kind**                                                            | Matching upper, `3×`, `4×`, or `Yahtzee` _(or `Full House` only)_ | All 4 matching dice _(or 3 of the 4 via `BotHoldMasks.stickyHoldFace` when only `Full House` is open, leaving 2 dice to roll a pair)_                                                                                               |
| 2        | **4-in-a-row straight** _(`Small Straight` closed; `Large Straight` open)_ | `Large Straight`                                                  | Exactly 1 die per face in the first matching run (`3-4-5-6`, `2-3-4-5`, or `1-2-3-4`) via `BotHoldMasks.stickyHoldFaces`, leaving any duplicate unheld                                                                              |
| 3        | **3-of-a-kind**                                                            | Matching upper, `3×`, `4×`, `Full House`, or `Yahtzee`            | All 3 matching dice                                                                                                                                                                                                                 |
| 4        | **Single Pair** _(including Two Pair, treated simply as picking one pair)_ | Matching upper, `3×`, `4×`, `Full House`, or `Yahtzee`            | Both dice of the selected eligible pair: prefers an already-held pair (`Sticky`), then open upper / higher face (`6` down to `1`) when an upper box or `3×`/`4×` is open, or uniformly random when only `Full House`/`Yahtzee` left |
| 5        | **Fallback (`HighestOpen`)**                                               | Any open upper box, else `Chance`, else none                      | See below                                                                                                                                                                                                                           |

### Sticky Holds (`Sticky`, `LeftToRight`, `UnholdFirst`)

To avoid unnecessary visual hold/unhold shuffling between rolls:

- **Duplicate-face subsets (`BotHoldMasks`)**: When selecting a subset of matching dice (4-in-a-row
  straight runs via `BotHoldMasks.stickyHoldFaces`, or 3 of 4 matching dice for `Full House` via
  `BotHoldMasks.stickyHoldFace`), Beginner preserves indices that are already held in `state.held`
  left-to-right before filling remaining slots left-to-right among unheld dice (`LeftToRight`).
- **Sticky pair selection**: When two eligible pairs exist, `selectBestPairFace` always prefers the
  pair that already has more held dice in `state.held` before breaking ties by open upper / higher
  face (when an upper box, `3×`, or `4×` is open) or uniformly at random.
- **Hold-transition ordering (`UnholdFirst`)**: When a bot's `HoldAndRoll` both unholds and holds
  dice (such as pivoting from a pair to a 4-straight), `BotTurnRunner` animates all unholds
  left-to-right first, then all holds left-to-right, so all 5 dice never briefly appear held at
  once.

### Fallback Hold (`HighestOpen`)

When no multiple or 4-in-a-row straight pattern applies:

1. Find the highest die face (`6` down to `1`) present in the current dice whose upper category is
   still open, and hold all dice showing that face.
2. Otherwise, if `Chance` is open, hold all dice showing `5` or `6`.
   - **All-5-held guard**: If all 5 dice are already `>= 5`, stop early and score `Chance` instead
     of rerolling a `5` or violating `BotDecision.HoldAndRoll`'s at-least-one-unheld invariant.
3. Otherwise, hold nothing (`YahtzeeRules.INITIAL_HELD`, all `false`) and reroll all 5 dice.

## Category Selection (`PlausibleTop` & `NaiveScratches`)

Used on Roll 3 and whenever an impatient or five-of-a-kind early stop commits a turn
(`BeginnerScoringPolicy.chooseCategory`):

- **Made jackpots always first**: When holding an open made jackpot, Beginner always takes the
  highest-scoring one in fixed order:
  1. `Yahtzee` (`50`)
  2. `Large Straight` (`40`)
  3. `Small Straight` (`30`)
  4. `Full House` (`25`)
- **Non-jackpot positive rolls (`PlausibleTop`, `SuboptimalScores`)**:
  - Computes `maxScore` across all open categories and sets the plausible floor to
    `ceil(maxScore * 0.60)` via integer arithmetic `(maxScore * 60 + 99) / 100`
    (`PLAUSIBLE_SCORE_PERCENT = 60`).
  - Picks **uniformly at random** among all open positive categories scoring `>= threshold`,
    dropping the old `SpecificFirst` deterministic tie-breaker so Beginner occasionally takes a
    plausible runner-up (e.g., `Chance` or a decent upper box) instead of always optimizing to the
    exact maximum. `Chance` receives no special protection.
- **All-zero rolls (`NaiveScratches`)**:
  - When every open category scores `0`, Beginner scratches **uniformly at random** among all open
    categories, dropping the old fixed `ZERO_SACRIFICE_ORDER` (`LowValue`) hierarchy.

## Stakes-Aware Suspense Pacing (`Tiered`, `KeepSnappy`, `BeforeOnly`, `PostHoc`)

To give animated bot turns natural tabletop tension without altering decisions,
`BeginnerBotStrategy` routes every hold mask and score through `BotDecisionAnnotator`, attaching a
`BotDecisionPacing` tier to each `BotDecision`:

| Pacing Tier | Extra Delay | Beginner Triggers                                                                                                                                                               |
| ----------- | ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ROUTINE`   | `+0 ms`     | All ordinary holds (pairs, triples, 3-of-4 `Full House` chase, fallback) and non-jackpot positive scores (including `Small Straight`)                                           |
| `MODERATE`  | `+250 ms`   | Scoring `Full House` (`25`); forced `0` scratch on ordinary categories                                                                                                          |
| `HIGH`      | `+400 ms`   | 4-of-a-kind chasing open `Yahtzee` or 4-in-a-row chasing open `Large Straight` (Roll 1→2); scoring `Large Straight` (`40`); forced `0` scratch on `Yahtzee` or `Large Straight` |
| `PEAK`      | `+600 ms`   | 4-of-a-kind chasing open `Yahtzee` or 4-in-a-row chasing open `Large Straight` on the final roll (Roll 2→3); scoring `Yahtzee` (`50`)                                           |

- **Placement (`BeforeOnly`)**: On `HoldAndRoll`, the extra beat runs right before rolling (even
  when **Sticky** leaves holds unchanged). On `Score`, it runs right before committing the score
  (leaving the normal `450 ms` turn-start gap before a consecutive bot turn).
- **Roll Animations disabled (`KeepSnappy`)**: When `rollAnimationEnabled == false`, extra suspense
  delays are skipped so animation-off turns remain as fast as possible.

## Telegraph Intent Cues (`TonalCard`, `HoldsAndSuspense`, `Varied`, `KeepDuringRoll`, `Toggleable`)

To make Beginner's plans immediately legible and fun to watch without changing its decisions:

- **Typed intents (`:bot`, `PostHoc`)**: `BotDecisionAnnotator` attaches a typed `BotIntent` to
  every `HoldAndRoll` (for Beginner: `ChaseYahtzee`, `ChaseLargeStraight`, `ChaseFullHouse`,
  `KeepFace`, `ChaseChance`, `KeepHighDice`, and `RerollAll`) plus every suspenseful `Score`
  (`ScoreYahtzee`, `ScoreLargeStraight`, `ScoreFullHouse`, and `ScratchZero`). Routine `0 ms`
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
  position across human turns. Toggleable independently via **Settings → Appearance → Bot Thinking
  Animation** (`AppSettings.botTurnAnimationEnabled`, default `true`).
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

## Unified Strategy & Profile Simplification (`SimplifyToBalanced`)

Beginner's earlier six hidden personalities (`BeginnerPersonality`, `BeginnerPersonalityProfile`,
and `BotProfile.Beginner`) have been **retired** in favor of the unified singleton
`object BeginnerBotStrategy : BotStrategy`:

- **Why simplified**: Under `ImpatientStops`, `PlausibleTop`, and `NaiveScratches`, natural per-turn
  randomness already makes multiple Beginner seats behave distinctly without maintaining six
  overlapping quirk profiles.
- **Hidden profiles belong to temperament-backed tiers**: Per-game `BotProfile.Temperament`
  assignments belong to `BotTemperament`-backed tiers (**Intermediate** and **Advanced**; see
  [bot-intermediate.md](bot-intermediate.md#hidden-risk-temperaments-temperaments-pergamepersisted)
  and
  [bot-advanced.md](bot-advanced.md#hidden-risk-temperaments-reuseintermediate-pergamepersisted)),
  persisted under `"bot_profiles"` in `GameStateCodec`. `BotStrategies.assignProfiles` assigns no
  `BotProfile` for Beginner seats, and
  `BotStrategies.decodeProfile(BotIntelligence.BEGINNER, token)` returns `null`.

## Calibrated Monte Carlo Benchmarks

Measured via `BotBenchmarkTest` (`:bot`) under standard 13-category Yahtzee rules (with `+35` Upper
Bonus at `63+` and no `+100` Yahtzee bonuses / Joker rules):

| Strategy                       | Avg Grand Total | Upper Bonus (`+35`) Rate | Avg `Chance`          | Notes                                                                     |
| ------------------------------ | --------------- | ------------------------ | --------------------- | ------------------------------------------------------------------------- |
| `Monkey`                       | `97.2`          | `0.0%`                   | `17.4`                | Baseline random play (`2,000` games, `Random(2026)`)                      |
| `Beginner`                     | `165.1`         | `0.3%`                   | `17.8`                | `2.02` avg zeroes; `+67.9` pts above Monkey (`2,000` games)               |
| `Intermediate` _(all 4 temp.)_ | `201.3–204.0`   | `4.0%–7.6%`              | `21.7` _(`BALANCED`)_ | `+36.2` to `+38.9` pts above Beginner (`2,000` games each)                |
| `Advanced` _(all 4 temp.)_     | `231.4–232.0`   | `53.1%–56.8%`            | `21.5` _(`BALANCED`)_ | `+29.3` to `+29.9` pts above Intermediate `BALANCED` (`2,000` games each) |

- **Head-to-head vs. Monkey**: In 1,500 alternating-start 2-player games (`Random(3030)`), Beginner
  beats Monkey **`94.1%`** of the time (`1,411/1,500`).
- **Head-to-head vs. Intermediate**: In 1,500 alternating-start 2-player games (`Random(4040)`),
  Intermediate beats Beginner **`75.9%`** of the time (`1,139/1,500`); in 1,000 4-player 2v2 tables
  (`Random(8080)`), an Intermediate bot finishes 1st (or tied 1st) **`82.9%`** of the time
  (`829/1,000`).

See [bot-intermediate.md](bot-intermediate.md#calibrated-monte-carlo-benchmarks) and
[bot-advanced.md](bot-advanced.md#calibrated-monte-carlo-benchmarks) for the full per-temperament
benchmark breakdowns.

## Tier Routing

In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy` _(unified singleton; no `BotProfile`)_
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(configured with optional
  `BotProfile.Temperament`; see [bot-intermediate.md](bot-intermediate.md))_
- `BotIntelligence.ADVANCED` → `AdvancedBotStrategy` _(configured with optional
  `BotProfile.Temperament`; see [bot-advanced.md](bot-advanced.md))_
- `BotIntelligence.EXPERT` → `ExpertBotStrategy` _(unified optimal AI singleton; no `BotProfile`;
  see [bot-expert.md](bot-expert.md))_
