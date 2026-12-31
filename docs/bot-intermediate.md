# Intermediate Bot Intelligence

This document describes the behavior and recorded design decisions for the **Intermediate** bot
intelligence tier (`BotIntelligence.INTERMEDIATE`), implemented in `IntermediateBotStrategy` (`:bot`
subproject).

## Overview & 5-Tier Bot Intelligence Ladder (`FiveTiers`)

Yahtzee rules in this app use standard 13-category scoring with the `+35` Upper Bonus at `63+`
(without `+100` Yahtzee Bonus or Joker rules, where the theoretical 13-box optimum is `~246–248`).
**Intermediate** is Tier 3 of the 5-tier bot intelligence ladder:

| Tier | Name             | Setup Subtitle                               | Avg Score (Measured / Target)             | Play-Style Identity                                                                                                                            | Implementation Approach                                                               |
| ---- | ---------------- | -------------------------------------------- | ----------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| 1    | **Monkey**       | `"Rolls and picks randomly"`                 | `~97` _(measured: `97.2`)_                | Pure random holds and category picks                                                                                                           | Implemented (`MonkeyBotStrategy`)                                                     |
| 2    | **Beginner**     | `"Chases simple matches and plays casually"` | `~165` _(measured: `165.1`)_              | Casual, impatient one-turn-at-a-time player chasing simple matches; ignores Upper Bonus, `Chance` safety net, gapped straights, and scoreboard | Implemented (`BeginnerBotStrategy`; see [bot-beginner.md](bot-beginner.md))           |
| 3    | **Intermediate** | `"Protects key boxes and plays the score"`   | `~225–229` (`Solid`; `BALANCED`: `226.4`) | Smart regular player: tracks the `+35` Upper Bonus, protects `Chance`, spots gapped straights, makes smart Roll 3 dumps, and plays the score   | Implemented (`IntermediateBotStrategy`, pure logic)                                   |
| 4    | **Advanced**     | `"Weighs sharp odds and bold tradeoffs"`     | `~235–240` (`Strong`, target)             | Seasoned tabletop veteran: sharper odds weighing across every turn, bolder plays (e.g., breaking made Full Houses), deeper tradeoffs           | Future (pure logic; routes to `MonkeyBotStrategy` via `KeepMonkey` until implemented) |
| 5    | **Expert**       | `"Wields AI to dominate the board"`          | `~245–248` _(13-box optimum, target)_     | Full 13-round mastery                                                                                                                          | Future (trained on-device AI model; routes to `MonkeyBotStrategy` via `KeepMonkey`)   |

### Design Philosophy

- **Calibrated strength (`Solid`, `~225–229` avg)**: Clearly stronger than Beginner (`165.1` avg) by
  `+60.2` to `+64.3` points, yet rewarding and beatable by experienced human players—leaving clean
  headroom below the standard 13-box optimum (`~246–248`) for **Advanced** (`~235–240`) and
  **Expert** (`~245–248`). See
  [Calibrated Monte Carlo Benchmarks](#calibrated-monte-carlo-benchmarks) for exact
  `BotBenchmarkTest` measurements across all four hidden temperaments and multiplayer tables.
- **Full-game awareness**: Unlike Beginner's casual single-turn play, Intermediate tracks pace
  toward the `+35` Upper Bonus, preserves `Chance` as an early/mid-game bailout, avoids
  self-inflicted Roll 3 damage, and adapts its risk appetite to multiplayer standings late in the
  game.
- **Reproducibility**: Given the same `(state, temperament, random)` seed,
  `IntermediateBotStrategy.decide` is reproducible, using `random` only for light equal-call tie
  variety so multi-bot games feel distinct while keeping every temperament tightly clustered within
  `±3.0` points of `BALANCED`.

## Decision Flow

On each decision step (`rollCount` in `1..3`):

1. **Turn Context & Strategic Assessment**: Validates `BotTurnContext`, evaluates Upper Bonus pace
   and reachability (`UpperBonusPace.analyze`, `PaceAware`), and—during the final 4–5 rounds (Rounds
   10–13 for `BALANCED`/`BONUS_MINDED`, Rounds 9–13 for `AGGRESSIVE`/`CONSERVATIVE`)—evaluates the
   multiplayer scoreboard posture (`IntermediateScoreboardAnalyzer.analyze`, `LateGame` `BothWays`
   `Realistic`).
2. **Roll 3**: Always commits a score via `IntermediateScoringPolicy.chooseCategory` using Upper
   Bonus priorities, `Chance` `SafetyNet` discipline, `SmartDumps` opportunity-cost checks, and
   `LateGame` mode adjustments.
3. **Rolls 1 & 2 — Early Stopping**: Checks `IntermediateScoringPolicy.earlyStop` and commits
   immediately on completed hands or defensive floors that should not be risked (accounting for the
   Round 13 `PROTECT_LEAD` first-mover guard, defensive `ProtectLead` banking, `ComebackSwing`
   upside chasing, and `TemperamentBased` final-turn tie logic).
4. **Rolls 1 & 2 — Die Holding**: Evaluates `IntermediateHoldPolicy.chooseHold` (dedicated
   single-category logic on Round 13, or standard core patterns—multiples, `Two Pair` →
   `Full House`, and consecutive `3`- and `4`-die straights—upgraded with `GappedStraights`,
   `PreferHighSingles`, `UpperOverTwoPair`, `PaceAware` upper nudges, and `LateGame` risk
   overrides), building hold masks via `BotHoldMasks` (`Sticky`). If every die would be held
   (`null`), falls back to committing a score immediately.
5. **Enriched Annotation**: Layers Intermediate's 5 semantic cues and `BotDecisionPacing`
   (`EnrichedSuspense`) over `BotDecisionAnnotator` with `HandPriority` precedence for
   `BotTurnRunner` and `BotStatusCard`.

## Upper Bonus Strategy (`PaceAware`)

`UpperBonusPace` tracks `3×` **par** (`3 + 6 + 9 + 12 + 15 + 18 = 63`), `parDelta` (cumulative
surplus/deficit versus `3×` par on already-scored upper boxes), mathematical reachability (`5×` on
each open upper face), and **realistic reachability (`ParPlusTopTwoUpside`)**:

- **Realistic reachability (`realisticRemainingUpperPoints`)**: Computes `3×` par across every
  remaining open upper box plus `+1` extra die (`4×` total) on up to the 2 highest open upper faces
  (`parRemainingUpperPoints + top2FacesSum`, yielding `74` on a fresh card and guaranteeing
  `realisticRemainingUpperPoints <= maxRemainingUpperPoints`).
- **Clinch detection (`wouldClinch`)**: Requires
  `!isClinched && category in openUpperCategories && currentUpperSubtotal + points >= 63`, guarding
  against closed-category false positives.
- **While realistically reachable and not yet clinched (`bonusAlive`)**:
  - Prefers banking `3+` of `4`s, `5`s, or `6`s in their Upper Section box (`Fours`, `Fives`,
    `Sixes`) over `Three of a Kind` or `Chance`, rewards par surpluses, penalizes below-par fills,
    and applies a steep penalty to any score that would kill realistic bonus reachability.
  - When behind pace (`parDelta < 0` or `BONUS_MINDED`), nudges Roll 1–2 holds toward high open
    upper faces (`4`s–`6`s, and `3`s on triples/fallback) and avoids damaging low scores or zeroes
    in `Fours`, `Fives`, or `Sixes`.
  - Emits `BotIntent.ChaseUpperBonus(face)` when holding dice specifically to push toward `+35`, and
    `BotIntent.ClinchUpperBonus` when committing the open upper box that crosses `63+`.
- **Once clinched (`>= 63`) or no longer realistically reachable**:
  - Drops special Upper Bonus weighting and optimizes straightforwardly for total score (or target
    rank in `LateGame`).
  - Restores `Ones` and `Twos` as cheap dump/scratch targets without upper-pace penalty.

## `Chance` Discipline (`SafetyNet`)

Unlike Beginner—which spends `Chance` casually with no conservation (including impatient Rolls 1–2
stops and plausible-band picks)—Intermediate treats `Chance` as an early/mid-game safety net
(`turnsRemaining > 3`, i.e., Rounds 1–10):

- **Early & mid-game protection**: Penalizes spending `Chance` below the temperament's voluntary
  threshold (`22` for `BALANCED`/`BONUS_MINDED`, `23` for `AGGRESSIVE`, `20` for `CONSERVATIVE`)
  whenever any other open box scores positive points or a cheap low-upper dump is available.
- **Bailout rule**: Spends `Chance` early only for a genuinely strong sum (`>= voluntaryThreshold`)
  with no better open box, or to rescue a decent junk roll (`>= 15`) when every other open box would
  score `0`.
- **Closing turns**: Drops the safety-net penalty during the final 3 turns (`turnsRemaining <= 3`,
  Rounds 11–13) and uses `Chance` proactively in `PROTECT_LEAD` once a defensive floor is reached
  (`>= 21` for `CONSERVATIVE`, `>= 23` otherwise).

## Smarter Holding Patterns (Rolls 1 & 2)

Intermediate extends Beginner's simple multiple and `4`-in-a-row holds with `Two Pair` →
`Full House`, consecutive `3`-die straights, dedicated single-category hold logic on Round 13
(`isFinalTurn`), and three focused tabletop upgrades:

- **`GappedStraights`**: Recognizes inside 4-distinct-face straight draws inside a 5-face window
  (`1..5` or `2..6`, such as `1-2-4-5`, `2-3-5-6`, `1-3-4-5`, `2-4-5-6`) whenever `Large Straight`
  or `Small Straight` is open.
  - **Open-ended 3-straight yield when only `Small Straight` is open**: When `Large Straight` is
    already closed and the dice also contain an open-ended 3-straight (`2-3-4` or `3-4-5`, e.g.,
    `1-1-3-4-5` or `2-2-3-4-6`), `GappedStraights` yields to the 3-straight tier—rolling 2 dice for
    2 outs (`55.6%`) instead of 1 die for 2 outs (`33.3%`). When `Large Straight` is open (or no
    open-ended 3-straight exists, e.g., `1-2-4-5-2`), Intermediate holds the 4-die gapped straight.
  - Also respects already-held high pairs (`>= 4`) on Roll 2 (`Sticky`), lets `BONUS_MINDED` keep an
    open `5`s/`6`s pair while the Upper Bonus is alive, and (when only `Small Straight` is open)
    preserves an open `5`s/`6`s pair for the bonus or a `4`s+ pair in `PROTECT_LEAD`.
- **`PreferHighSingles`**: Drops weak unheld pairs of `1`s or `2`s (never disturbing an already-held
  pair on Roll 2) when an open-ended 3-die straight draw (`2-3-4` or `3-4-5`) or an open `6` (on
  Roll 1, or on Roll 2 with bonus alive and `Full House` closed, outside `PROTECT_LEAD`) offers
  stronger upside; when behind bonus pace on Roll 1 without a `6`, also pivots off a pair of `1`s to
  an open `5`.
- **`UpperOverTwoPair`**: On Roll 1 Two Pair (e.g., `6-6-2-2-4`), prefers keeping only the high open
  upper pair (`5-5` or `6-6`; also `4-4` for `BONUS_MINDED`) over chasing `Full House` when that
  upper box is needed for the `+35` Upper Bonus and the bot is not in `PROTECT_LEAD`.

### Sticky Holds (`Sticky`, `LeftToRight`, `UnholdFirst`)

Intermediate inherits Beginner's `Sticky` hold-mask behavior through `BotHoldMasks`:

- When keeping a subset of matching dice (straight runs, 3 of 4 matching dice for `Full House`, or
  partial 5-of-a-kind holds), already-held indices in `state.held` are preserved left-to-right
  before selecting unheld dice left-to-right.
- Equivalent pair choices respect already-held dice so dice never shuffle pointlessly between rolls.
- `BotTurnRunner` animates all unholds left-to-right first, then all holds left-to-right
  (`UnholdFirst`), preventing all 5 dice from ever appearing held simultaneously.

### Why `BreakFullHouse` Is Deferred to `Advanced` (and Sole `COMEBACK_SWING` Exception)

Breaking a completed `Full House` (such as holding `6-6-6` from `6-6-6-2-2` to hunt
`Four of a Kind`, `Yahtzee`, or a massive `Sixes` total) is intentionally **excluded** from normal
play (`NEUTRAL`) and defensive play (`PROTECT_LEAD`), preserving a crisp strategic boundary below
**Advanced** (`~235–240` `Strong`).

- **Sole `COMEBACK_SWING` exception**: Intermediate refuses the early stop on a made `Full House`
  only in `COMEBACK_SWING` when `{FULL_HOUSE, YAHTZEE}` are the final 2 open boxes (`open.size == 2`
  and `YAHTZEE in open`) and `pointsNeededToTieTarget in 26..50`. In that exact scenario, banking
  `Full House (25)` cannot tie the target, whereas holding the triple now gives 2 extra immediate
  shots at `Yahtzee (50)` while still preserving next turn's full attempt if it misses.

## Ugly Roll 3 Handling (`SmartDumps`)

On a busted Roll 3 where every positive option is weak, Intermediate evaluates the **opportunity
cost** of burning a prime open box rather than blindly taking the highest non-zero score:

- **Protects prime boxes**: Uses category reservation costs (scaled down in the final 2–3 turns and
  in `PROTECT_LEAD`) plus Upper Bonus reachability checks so it refuses to ruin open `Fours`,
  `Fives`, or `Sixes`—or waste `Chance` on a poor sum—just to collect a tiny score (such as a single
  `6` in `Sixes`).
- **Cheap dumps first**: Prefers parking ugly rolls in cheap low-upper boxes (`Ones` or `Twos`) when
  open.
- **Strategic `0` scratches**: When no cheap dump is open and every positive option damages a prime
  box or kills an achievable Upper Bonus, Intermediate deliberately scratches a low-odds longshot
  (`Yahtzee` or `Large Straight`) for `0` instead. In `COMEBACK_SWING`, it avoids scratching a box
  still required to keep the target rank mathematically reachable when another sacrifice preserves
  that path.
- **Post-bonus cleanup**: Once the Upper Bonus is clinched (`>= 63`) or unreachable, `Ones` and
  `Twos` become low-cost dump/scratch targets again.

### `SmartDump` vs. `ScratchZero` Telegraph Boundary

Intermediate distinguishes deliberate damage-control moves from unavoidable zero rolls:

- **`BotIntent.SmartDump(category)`**: Emitted **only** when Intermediate deliberately passes up a
  higher raw-point open box (`maxRawPoints > 0`)—specifically when taking a strategic `0` scratch
  while positive points were available (`chosenPoints == 0 && maxRawPoints > 0`), or when dumping a
  below-par low-upper score (`Ones` `1..2`, `Twos` `1..4`, or `Threes == 3`) with
  `chosenPoints < maxRawPoints`.
- **`BotIntent.ScratchZero(category)`**: Emitted on unavoidable all-zero rolls where every open box
  scores `0` (`maxRawPoints == 0`) and no positive score was sacrificed.
- **`BotIntent.ClinchUpperBonus`**: Always takes priority if the chosen upper box clinches `63+`.

## Multiplayer Scoreboard Awareness (`LateGame`, `BothWays`, `Realistic`)

### Activation Window (`LateGame`)

- **Early & mid-game**: Plays standard smart Intermediate Yahtzee focused on long-term personal
  score.
- **Late-game window**: Activates scoreboard-aware risk adjustments during the final 4 turns (Rounds
  10–13) for `BALANCED` and `BONUS_MINDED`, and during the final 5 turns (Rounds 9–13) for
  `AGGRESSIVE` and `CONSERVATIVE`, sharpening progressively in the final 1–3 rounds.

### Opponent Finish Projections (`Realistic`)

To compare standings accurately even mid-round (when players have taken different numbers of turns),
`IntermediateScoreboardAnalyzer` projects every player's typical finish and realistic upside
ceiling:

- **Finished opponents**: Uses their exact locked `grandTotal`.
- **Typical finish (`projectTypicalFinish`)**: Projects
  `currentScore + typicalOpenBoxPoints + projectedUpperBonus`, naturally accounting for turn order
  and valuable remaining open boxes. `projectedUpperBonus` uses a smooth piecewise-linear
  probability-weighted ramp (`0` if already clinched or not realistically reachable; `6..24`
  linearly from realistic reachability up to `projectedUpper == 63`; `24..35` linearly across
  `63..69`; full `35` at margin `>= 6`), eliminating artificial 35-point cliffs around `62` vs.
  `63`.
- **Upside ceiling (`projectUpsideCeiling`)**: Uses exact single-turn category maximums (plus `+35`
  if it clinches) when `turnsRemaining == 1`. Across multi-turn windows (`2+` turns), damps only the
  upside delta above typical (`typicalOpenSum + factor * (hotOpenSum - typicalOpenSum)` with factors
  `1.0`, `0.85`, `0.75`, `0.65` for `2`, `3`, `4`, `5+` turns) plus `+35` if mathematically
  reachable, guaranteeing `projectUpsideCeiling >= projectTypicalFinish >= grandTotal`.

### Rank-Ladder Targeting & Live-Challenger Guard

Intermediate compares its own `myUpsideCeiling` against opponents' projected finishes and targets
the **highest rank strictly ahead that is realistically reachable** rather than blindly chasing 1st
place:

- For example, if the bot is in 6th place and 1st–4th are projected beyond `myUpsideCeiling` while
  5th is catchable, it targets **5th** (climbing 6th → 5th) instead of throwing away 5th on an
  impossible mirage. `targetRank`, `targetProjectedScore`, `pointsNeededToTieTarget`, and
  `pointsNeededToPassTarget` are populated strictly when `mode == COMEBACK_SWING`.
- **Live-challenger guard (`PROTECT_LEAD`)**: Triggers defensive play only when at least one _live_
  behind/tied opponent (`upsideCeiling >= myCurrentScore`, i.e., `grandTotal >= myCurrentScore` for
  finished opponents) sits within the protect margin (`BASE_PROTECT_LEAD_MARGIN = 15` plus
  `protectLeadMarginBias`). Finished opponents already locked below `myCurrentScore` never trigger
  pointless defense.

### Mode Selection (`BothWays` & Stranded/Solo Fallback)

| Scoreboard Situation                                                        | Mode                          | Strategic Adjustment                                                                                                                      |
| --------------------------------------------------------------------------- | ----------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| Trailing a reachable target rank where safe play falls short                | **Comeback / Swing**          | Takes higher-upside risks: chases `Yahtzee`, `Large Straight`, `Four of a Kind`, or big upper totals instead of banking losing safe hands |
| Ahead of or tied with a close live challenger late in the game              | **Defensive / Protect**       | Banks guaranteed points (`Small Straight` `30`, solid `Full House`, safe `Chance`, sure upper totals) to lock down the rank               |
| Solo game, or unable to catch anyone ahead _and_ safe from live challengers | **Neutral / Stranded / Solo** | Reverts to normal smart Intermediate Yahtzee optimizing purely for maximum personal score                                                 |

### Round 13 `PROTECT_LEAD` First-Mover Guard & Exact-Tie Attitude (`TemperamentBased`)

On Round 13 (`isFinalTurn`), Intermediate guards against premature locks against unfinished
opponents and applies its temperament's tie attitude when an exact tie is offered:

- **Round 13 `PROTECT_LEAD` first-mover guard**: Intermediate locks in an arbitrary positive winning
  score (or applies exact-tie logic against `closestChallengerProjected`) **only when all opponents
  have already completed Round 13** (`allOpponentsComplete`). If any opponent still has Round 13
  left to roll, Intermediate treats their projection as unfinalized and keeps rolling unless a
  strong defensive floor is already met (`Small Straight 30`, `Full House 25`, 4-of-a-kind Upper
  Bonus clinch with `Yahtzee` closed, `Four of a Kind >= 22` with `Yahtzee` closed,
  `Three of a Kind >= 25` with `4oK`/`Yahtzee` closed, or `Chance >= 21` for `CONSERVATIVE` /
  `>= 23` otherwise).
- **Final-turn exact-tie attitude (`FinalTurnTieAttitude`)**:
  - **`CONSERVATIVE` (`LOCK_TIE`)**: Locks in the guaranteed shared tie.
  - **`AGGRESSIVE` (`PUSH_FOR_WIN`)**: Swings to win outright (`+1`) whenever a realistic upgrade is
    open.
  - **`BALANCED` / `BONUS_MINDED` (`HIGH_ODDS_UPGRADE_ONLY`)**: Locks in the tie unless a safe or
    high-odds upgrade is immediately available (a `Small Straight` with `Large Straight` open, a
    4-of-a-kind in an open upper box whose floor already ties, or a 4-of-a-kind in `4oK`/`3oK`/
    `Chance` with a `1` kicker that cannot lower the score).

## Hidden Risk Temperaments (`Temperaments`, `PerGamePersisted`)

To keep multi-bot Intermediate tables varied without altering the `Solid` strength band, each
Intermediate seat receives one of four subtle hidden temperaments (`IntermediateTemperament`), tuned
via `IntermediateTemperamentProfile` (where positive `comebackMarginBias` and
`protectLeadMarginBias` values mean entering that mode _more readily_):

| Temperament    | Late-Game Window | Margin Bias (Comeback / Protect) | `Chance` Voluntary Min | Upper Weight | Final-Turn Tie Attitude                                                      |
| -------------- | ---------------- | -------------------------------- | ---------------------- | ------------ | ---------------------------------------------------------------------------- |
| `BALANCED`     | Final 4 turns    | `0` / `0`                        | `22`                   | `1.0×`       | Locks in ties unless a safe/high-odds upgrade is immediately available       |
| `AGGRESSIVE`   | Final 5 turns    | `+3` / `-4`                      | `23`                   | `1.0×`       | Swings for outright `+1` wins on final-turn ties whenever an upgrade is open |
| `CONSERVATIVE` | Final 5 turns    | `-2` / `+5`                      | `20`                   | `1.0×`       | Locks in guaranteed final-turn ties                                          |
| `BONUS_MINDED` | Final 4 turns    | `0` / `0`                        | `22`                   | `1.25×`      | Locks in ties unless a safe/high-odds upgrade is immediately available       |

- **Light equal-call tie variety**: Uses `random` to add subtle variety on close equal-call choices
  while keeping all four temperaments squarely inside the `~225–229` `Solid` band (within `±3.0` pts
  of `BALANCED`).
- **Hidden & persisted via `BotProfile.Intermediate`**:
  - `BotProfile` now holds `BotProfile.Intermediate` exclusively (since `BotProfile.Beginner` was
    retired under `SimplifyToBalanced`; legacy Beginner tokens in `"bot_personalities"` decode
    safely to `null` via `BotStrategies.decodeProfile`).
  - Temperaments remain invisible in Setup and Game UI (zero clutter).
  - On each new game and `Play Again`, `BotStrategies.assignProfiles` deals unique temperaments
    without replacement across Intermediate seats (wrapping cleanly if more than 4 Intermediate bots
    sit at the same table).
  - Stored in `:app`'s `GameSession.botProfiles` via `BotStrategies.encodeProfile` /
    `BotStrategies.decodeProfile` and serialized under the existing JSON key `"bot_personalities"`
    in `GameStateCodec` (`@SerialName("bot_personalities") val botProfiles`)—requiring zero
    persistence schema changes and keeping `:engine` untouched.

## Telegraph Commentary & Suspense Pacing (`Enriched`, `HandPriority`, `EnrichedSuspense`)

Intermediate builds directly on Beginner's `BotStatusCard` (`TonalCard`),
`CuratedBotIntentFormatter` (20 phrases per situation with no immediate back-to-back repeats),
`KeepDuringRoll` persistence across tumbles, `BorderTrace` / `SurfaceSweep` turn visuals, and
Settings toggles (**Settings → Bots → Bot Commentary** and **Settings → Appearance → Dice Animation
/ Turn Transition Animation / Bot Thinking Animation**).

### `Enriched` Telegraph Situations (5 New Cues, 100 Curated Phrases)

Intermediate reuses all 13 base `BotIntent` cues classified by `BotDecisionAnnotator` and adds **5
Intermediate-specific situations** (20 single-line phrases each in `BotIntentPhrases`, written to
remain accurate for any board state or rank battle):

| `BotIntent`        | Trigger                                                                         | Placeholders                               | Example Phrases                                                                  |
| ------------------ | ------------------------------------------------------------------------------- | ------------------------------------------ | -------------------------------------------------------------------------------- |
| `ChaseUpperBonus`  | Holding dice specifically to push toward the `+35` Upper Bonus                  | `{face}` (`Ones`–`Sixes`, in `7/20` lines) | `"Hunting Sixes for +35"`, `"Eyes on the +35 bonus"`, `"Stacking Fives for +35"` |
| `ClinchUpperBonus` | Scoring a box that pushes Upper Subtotal to `63+` and locks in `+35`            | _(none)_                                   | `"Upper Bonus locked in!"`, `"Clinching the +35!"`, `"Hit 63—+35 bonus!"`        |
| `SmartDump`        | Deliberate cheap dump (`Ones`/`Twos`/`Threes`) or strategic `0` scratch         | `{category}` (in `9/20` lines)             | `"Smart dump: Ones"`, `"Protecting prime boxes"`, `"Strategic sacrifice"`        |
| `ComebackSwing`    | High-upside `LateGame` swing when trailing a reachable rank                     | _(none)_                                   | `"Going for the comeback!"`, `"Chasing the next spot"`, `"Swinging big!"`        |
| `ProtectLead`      | Defensive `LateGame` play locking in guaranteed points to defend a lead or rank | _(none)_                                   | `"Protecting the lead"`, `"Locking in sure points"`, `"Defending the spot"`      |

### `HandPriority` Precedence

When a `LateGame` scoreboard mode (`ComebackSwing` or `ProtectLead`) or `ChaseUpperBonus` overlaps
with a dramatic hand or Upper Bonus cue, **hand and bonus cues take priority**:

- **Scoring**: `ScoreYahtzee`, `ScoreLargeStraight`, `ClinchUpperBonus`, and `ScoreFullHouse` always
  outrank `SmartDump` and `ProtectLead`. Deliberate opportunity-cost damage control emits
  `SmartDump`, while unavoidable all-zero rolls fall back to `ScratchZero`.
- **Rerolling**: High-drama hand chases—`ChaseYahtzee`, `ChaseLargeStraight`, and **1-die-away
  `ChaseFullHouse` (`pacing >= MODERATE`, i.e., Two Pair or `3+1` with `Full House` open)**—stay on
  top whenever they overlap with `ComebackSwing`, `ChaseUpperBonus`, or `ProtectLead`, ensuring
  unmistakable dice drama is never masked by generic scoreboard or bonus commentary.
- **`ProtectLead` hold guard**: `ProtectLead` only tags holds that keep **at least one die**
  (`targetHeld.any { it }`), leaving 5-die rerolls as `RerollAll`.

### `EnrichedSuspense` Pacing (`BeforeOnly`, `KeepSnappy`)

Intermediate pairs its new dramatic moments with the existing `BotDecisionPacing` tiers alongside
Beginner's inherited jackpot and chase delays:

| Intermediate Moment                                          | Pacing Tier | Extra Delay |
| ------------------------------------------------------------ | ----------- | ----------- |
| `ChaseUpperBonus` or `ProtectLead` hold                      | `ROUTINE`   | `+0 ms`     |
| `ProtectLead` defensive score                                | `MODERATE`  | `+250 ms`   |
| `SmartDump` (ordinary cheap dump or standard scratch)        | `MODERATE`  | `+250 ms`   |
| `SmartDump` (strategic `Yahtzee` / `Large Straight` scratch) | `HIGH`      | `+400 ms`   |
| `ComebackSwing` reroll (Roll 1→2)                            | `MODERATE`  | `+250 ms`   |
| `ComebackSwing` reroll (final roll, Roll 2→3)                | `HIGH`      | `+400 ms`   |
| `ClinchUpperBonus` score (`63+`)                             | `HIGH`      | `+400 ms`   |

- Inherits Beginner's existing suspense tiers (including `PEAK` `+600 ms` for scoring `Yahtzee` or
  final-roll `Yahtzee`/`Large Straight` chases).
- **Placement (`BeforeOnly`)**: Runs right before rolling on `HoldAndRoll` and right before
  committing the score on `Score`.
- **Dice Animation disabled (`KeepSnappy`)**: When `AppSettings.rollAnimationEnabled == false`, all
  suspense delays drop to `0 ms`.

## Calibrated Monte Carlo Benchmarks

Measured via `BotBenchmarkTest` (`:bot`) under standard 13-category Yahtzee rules (with `+35` Upper
Bonus at `63+` and no `+100` Yahtzee bonuses / Joker rules, where the mathematical 13-box optimum is
`~246–248`).

### Solo Benchmarks (`2,000` Games per Strategy, `Random(2026)`)

| Strategy                      | Avg Grand Total | vs. Beginner | Upper Bonus (`+35`) Rate | Notes                                       |
| ----------------------------- | --------------- | ------------ | ------------------------ | ------------------------------------------- |
| `Monkey`                      | `97.2`          | `-67.9`      | `0.0%`                   | `17.4` avg `Chance`                         |
| `Beginner`                    | `165.1`         | `—`          | `0.3%`                   | `17.8` avg `Chance`, `2.02` avg zeroes      |
| `Intermediate (BALANCED)`     | `226.4`         | `+61.3`      | `41.3%`                  | `21.4` avg `Chance` (reference temperament) |
| `Intermediate (AGGRESSIVE)`   | `225.3`         | `+60.2`      | `39.4%`                  | `-1.1` vs. `BALANCED`                       |
| `Intermediate (CONSERVATIVE)` | `229.4`         | `+64.3`      | `43.4%`                  | `+3.0` vs. `BALANCED`                       |
| `Intermediate (BONUS_MINDED)` | `228.0`         | `+62.9`      | `43.3%`                  | `+1.6` vs. `BALANCED`                       |

- Every Intermediate temperament outscores Beginner (`165.1`) by `+60.2` to `+64.3` points, stays
  tightly grouped within `±3.0` points of `BALANCED`, earns the `+35` Upper Bonus over `130×` more
  often (`39.4%–43.4%` vs. `0.3%`), and preserves `Chance` (`+3.6` avg on `BALANCED`, verified
  `> +2.5` across all temperaments).
- Sitting at `~225–229` leaves clean, distinct headroom below the `~246–248` 13-box ceiling for
  **Advanced** (`~235–240`) and **Expert** (`~245–248`).

### Multiplayer Head-to-Head Matchups

| Format                                                      | Sample Size    | Seed           | Result                                                             |
| ----------------------------------------------------------- | -------------- | -------------- | ------------------------------------------------------------------ |
| 2-Player (`1 Intermediate` vs. `1 Beginner`, alt. 1st turn) | `1,500` games  | `Random(4040)` | **85.6%** Intermediate win rate (`1,284/1,500`)                    |
| 4-Player 2v2 (`2 Intermediate` vs. `2 Beginner`)            | `1,000` tables | `Random(8080)` | **91.8%** Intermediate 1st-place (or tied 1st-place) (`918/1,000`) |
| 2-Player (`1 Beginner` vs. `1 Monkey`, alt. 1st turn)       | `1,500` games  | `Random(3030)` | **94.1%** Beginner win rate (`1,411/1,500`)                        |

## Tier Routing (`KeepMonkey`)

All five tiers appear on the Setup screen via `BotTierPresentation` with their finalized subtitles.
In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy` _(unified singleton; `BotProfile.Beginner`
  retired under `SimplifyToBalanced`)_
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(configured with optional
  `BotProfile.Intermediate`—currently the sole `BotProfile` variant)_
- `BotIntelligence.ADVANCED` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Advanced is
  implemented)_
- `BotIntelligence.EXPERT` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Expert is
  implemented)_
