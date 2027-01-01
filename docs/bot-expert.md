# Expert Bot Intelligence

This document describes the architecture, commentary & pacing system, training pipeline, verified
benchmarks, and recorded design decisions for the **Expert** bot intelligence tier
(`BotIntelligence.EXPERT`), implemented in `ExpertBotStrategy` alongside `YahtzeeDiceMath`,
`ExpertTurnEvaluator`, `ExpertDecisionAnnotator`, `SoloFeatures`, `MultiplayerFeatures`, `MlpModel`,
`DeepSetsValueModel`, `ExpertModelFormat`, `TopHeavyRewards`, and `BotDecisionAnnotator` (`:bot`
subproject) and trained offline in `:bot-trainer`.

## Overview & 5-Tier Bot Intelligence Ladder (`FiveTiers`)

Yahtzee rules in this app use standard 13-category scoring with the `+35` Upper Bonus at `63+`
(without `+100` Yahtzee Bonus or Joker rules), where `ExactSoloDpSolver` establishes the exact
mathematical 13-box optimum at **`245.8708`** points across `357,632` reachable states. **Expert**
is Tier 5—the apex tier—of the 5-tier bot intelligence ladder, with all five tiers implemented:

| Tier | Name             | Setup Subtitle                               | Avg Score (Measured / Exact)                           | Play-Style Identity                                                                                                                                                          | Implementation Approach                                                                             |
| ---- | ---------------- | -------------------------------------------- | ------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- |
| 1    | **Monkey**       | `"Rolls and picks randomly"`                 | `~97` _(measured: `97.2`)_                             | Pure random holds and category picks                                                                                                                                         | Implemented (`MonkeyBotStrategy`)                                                                   |
| 2    | **Beginner**     | `"Chases simple matches and plays casually"` | `~165` _(measured: `165.1`)_                           | Casual, impatient one-turn-at-a-time player chasing simple matches; ignores Upper Bonus, `Chance` safety net, gapped straights, and scoreboard                               | Implemented (`BeginnerBotStrategy`; see [bot-beginner.md](bot-beginner.md))                         |
| 3    | **Intermediate** | `"Protects key boxes and plays the score"`   | `~201–204` _(`BALANCED`: `202.1`)_                     | Regular adult tabletop player: protects `Chance` early, tracks the `+35` Upper Bonus on holds/clinches, makes smart zero scratches, and plays the score                      | Implemented (`IntermediateBotStrategy`, pure logic; see [bot-intermediate.md](bot-intermediate.md)) |
| 4    | **Advanced**     | `"Weighs sharp odds and bold tradeoffs"`     | `~231.4–232.0` _(`BALANCED`: `232.0`)_                 | Seasoned tabletop veteran: reclaims sharp holds, breaks made Full Houses for upside, tosses weak Roll 1 pairs, weighs full Roll 3 opportunity costs, and squeezes every roll | Implemented (`AdvancedBotStrategy`, pure logic; see [bot-advanced.md](bot-advanced.md))             |
| 5    | **Expert**       | `"Wields AI to dominate the board"`          | `~245.5` _(exact solo NN: `245.46`; DP opt: `245.87`)_ | Full 13-round mastery: exact intra-turn Bellman lookahead paired with neural afterstate value networks optimizing 1P score, 2P win probability, and 3–6P finish rank         | Implemented (`ExpertBotStrategy`, on-device Float32 neural networks)                                |

### Design Philosophy & Key Decisions

- **Per-mode objectives (`1P Score`, `2P WinProb`, `3–6P TopHeavy`)**:
  - **1-Player (Solo)**: Maximizes expected final grand total (`V_solo`), achieving `99.83%` of
    exact 13-round mathematical perfection (`245.4617` vs. `245.8708` exact DP).
  - **2-Player**: Maximizes win probability directly—a `1`-point win carries the exact same `1.0`
    terminal utility as a `100`-point win (`1.0` win, `0.5` tie, `0.0` loss).
  - **3–6 Player**: Maximizes final rank under `TopHeavyRewards`, a scale-invariant `~2:1` geometric
    decay curve (`alpha = 0.5`): for `N >= 2` players and 0-based finish rank `r in 0 until N`,
    `raw[r] = 0.5^r` and `reward[r] = (raw[r] - raw[N - 1]) / (1.0 - raw[N - 1])`, normalized so
    `1st = 1.0` and `Nth = 0.0`, splitting tied rank rewards evenly across tied players. At `N = 2`,
    `TopHeavyRewards` reduces identically to 2P win probability.
- **`Split` two-model architecture (`PureKotlin`, `ZeroDep`)**:
  - Separates solo and multiplayer weights into two compact Float32 files—`expert_solo.ymodel`
    (`169,016` bytes) and `expert_multi.ymodel` (`240,100` bytes)—totaling **`409 KB`** (`409,116`
    bytes) combined.
  - Lazy-loaded independently per model: solo games load only `expert_solo.ymodel`; multiplayer
    games load `expert_solo.ymodel` (for self/opponent solo remaining-score projections) plus
    `expert_multi.ymodel`.
  - Implemented in 100% pure Kotlin (`:bot` depends solely on `:engine`), with **zero** native `.so`
    binaries or external ML runtime dependencies and zero-allocation runtime scratch buffers.
- **`Afterstate` value networks + exact within-turn Bellman expectation**:
  - Rather than approximating dice-holding decisions inside a policy network, Expert evaluates only
    post-turn scorecard **afterstates** via neural networks (`V_solo` and `W_multi`) and solves
    every Roll 1–3 hold, early-stop, and category choice **exactly** over `YahtzeeDiceMath`'s `252`
    sorted 5-dice multisets, `462` held multisets, and `4,368` sparse CSR hold-to-roll transitions
    (`ExpertTurnEvaluator`).
  - On Round 13 (`openCount == 1`) when `allOpponentsComplete`, bypasses neural utility estimation
    entirely and evaluates exact terminal `TopHeavyRewards` for every achievable final score.
- **`Unified` optimal AI**:
  - Ships as a single optimal strategy (`ExpertBotStrategy`) with no hidden `BotProfile` or
    `BotTemperament` variants (`BotStrategies.assignProfiles` assigns no profile for Expert seats,
    and `BotStrategies.decodeProfile(BotIntelligence.EXPERT, token)` returns `null`).
  - Deterministic given `(state, random)`, using `random` solely for uniform reservoir tie-breaking
    within scale-aware `TIE_EPSILON = 1e-6f`.
- **Post-hoc telegraph commentary & suspense pacing (`SharedVoice`, `ExpertOnly`,
  `MatchEnriched`)**:
  - `ExpertDecisionAnnotator` layers semantic `BotIntent` cues (all 19 inherited cues plus 2
    Expert-only cues—`SealWin` and `BreakSmallStraight`—bringing `BotIntent` to 21 total cues) and
    `BotDecisionPacing` (`0 / 250 / 400 / 600 ms`) purely post-hoc onto the raw `targetHeld` or
    `category` chosen by `ExpertTurnEvaluator`, guaranteeing zero gameplay drift and zero `random`
    consumption. See
    [Telegraph Commentary & Suspense Pacing](#telegraph-commentary--suspense-pacing-sharedvoice-expertonly-matchenriched)
    for full precedence rules, counterfactual thresholds, and lazy per-turn caching.

### Scale-Invariant `TopHeavy` Rank Reward Curve (`TopHeavyRewards`, `alpha = 0.5`)

Every step up the leaderboard yields an exact `2:1` marginal reward ratio relative to the step
below, keeping 1st place paramount while still fighting hard for 2nd, 3rd, and every climb from the
bottom:

| Players (`N`) | 1st (`r = 0`) | 2nd (`r = 1`)        | 3rd (`r = 2`)       | 4th (`r = 3`)       | 5th (`r = 4`)       | 6th (`r = 5`) |
| ------------- | ------------- | -------------------- | ------------------- | ------------------- | ------------------- | ------------- |
| `2P`          | `1.0000`      | `0.0000`             | `—`                 | `—`                 | `—`                 | `—`           |
| `3P`          | `1.0000`      | `0.3333` _(`1/3`)_   | `0.0000`            | `—`                 | `—`                 | `—`           |
| `4P`          | `1.0000`      | `0.4286` _(`3/7`)_   | `0.1429` _(`1/7`)_  | `0.0000`            | `—`                 | `—`           |
| `5P`          | `1.0000`      | `0.4667` _(`7/15`)_  | `0.2000` _(`3/15`)_ | `0.0667` _(`1/15`)_ | `0.0000`            | `—`           |
| `6P`          | `1.0000`      | `0.4839` _(`15/31`)_ | `0.2258` _(`7/31`)_ | `0.0968` _(`3/31`)_ | `0.0323` _(`1/31`)_ | `0.0000`      |

## Decision Flow (`Afterstate` + Exact Bellman Lookahead)

On each decision step (`rollCount` in `1..3`), `ExpertBotStrategy` delegates to
`ExpertTurnEvaluator` and `YahtzeeDiceMath`:

1. **Scorecard State Extraction**: Reads the active player's `openMask` (13-bit open-category mask),
   `cappedUpper` (`upperSubtotal.coerceAtMost(63)`), and `grandTotal`. In 2–6P games, also snapshots
   each opponent's visible scorecard (`OpponentSnapshot`: `openMask`, `cappedUpper`, `grandTotal`,
   and `soloExpectedRemaining` from `V_solo`).
2. **Per-Turn Outcome Table (`13 × 32`, Cached Across Rolls 1–3)**: Populates `outcomeValues` for
   every `(categoryOrdinal, scoreSlot)` achievable on open categories (reused unchanged across Rolls
   1, 2, and 3 of the same turn):
   - **1-Player (`soloOutcomeTable`)**: Evaluates
     `points + upperBonusDelta + V_solo(nextMask, nextUpper)` (with terminal `nextMask == 0`
     remaining value hardcoded to exact `0f`).
   - **2–6 Player (`multiplayerOutcomeTable`)**:
     - **Round 13 exact terminal override (`openCount == 1 && allOpponentsComplete`)**: Evaluates
       exact `TopHeavyRewards.computePlayerTerminalRewardFromCounts` against opponents' locked final
       totals—zero neural approximation.
     - **Non-terminal multiplayer turns**: Evaluates `W_multi` (`DeepSetsValueModel`) over each
       afterstate's `(nextMask, nextUpper, nextTotal, nextSoloRemaining)` alongside the opponent
       snapshots and global scoreboard features.
3. **Exact Intra-Turn Bellman Lookahead (`decideFromOutcomeTable`)**:
   - **Roll 3**: Picks the highest-value open category from `outcomeValues` (`chooseBestCategory`),
     breaking ties within `max(1e-6f, |best| * 1e-6f)` uniformly via `random`.
   - **Roll 2**: Computes exact 1-roll expectation (`holdEv2`) for every non-full held sub-multiset
     of the current dice via `YahtzeeDiceMath`'s sparse CSR transition table (`holdTransOffsets`,
     `holdTransDice`, `holdTransProbs`). Commits immediately whenever
     `stopVal >= bestHoldVal - tieTolerance(bestHoldVal)`; otherwise holds the optimal multiset.
   - **Roll 1**: Runs exact 2-roll backward induction (`roll3Val → holdEv2 → roll2Val → holdEv1`)
     across all `252` dice outcomes and non-full hold multisets (`210` of `462`), comparing the
     immediate stop value against the exact 2-roll optimal hold value.
4. **Sticky Hold Resolution & Raw Decision**: Maps the canonical held multiset back to die positions
   via `YahtzeeDiceMath.resolveStickyHoldMask` (delegating to `BotHoldMasks.stickyHoldMask` for
   `Sticky`, `LeftToRight`, `UnholdFirst` compatibility) and produces a raw
   `BotDecision.HoldAndRoll` or `BotDecision.Score` from
   `ExpertTurnEvaluator.decideFromOutcomeTable`.
5. **Post-Hoc Commentary & Suspense Annotation (`ExpertDecisionAnnotator`)**: Passes the raw
   decision through `ExpertDecisionAnnotator.annotate` to attach `(pacing, intent)` for
   `BotTurnRunner` and `BotStatusCard` without altering `targetHeld` or `category` and without
   consuming `random`. Counterfactual solo tables (`V_solo` and bonus-clinched
   `V_solo(openMask, 63)`) are computed lazily and cached per turn in the same `ThreadLocal` state
   only when higher-priority cues and fast checks do not already resolve the intent.

## Telegraph Commentary & Suspense Pacing (`SharedVoice`, `ExpertOnly`, `MatchEnriched`)

Expert builds directly on `BotStatusCard` (`TonalCard`), `CuratedBotIntentFormatter` (20 curated
phrases per situation with no immediate back-to-back repeats), `KeepDuringRoll` persistence across
tumbles, and `BorderTrace` / `SurfaceSweep` turn visuals.

### Zero Gameplay Drift

`ExpertTurnEvaluator.decideFromOutcomeTable` selects the exact optimal `targetHeld` mask or
`category` first. `ExpertDecisionAnnotator.annotate` runs purely post-hoc on that raw `BotDecision`
to attach `(pacing, intent)`: it **never** modifies `targetHeld` or `category`, **never** overwrites
the primary Bellman scratch buffers, and **never** consumes `random` (counterfactual helpers
`ExpertTurnEvaluator.evaluateScoreCounterfactual` and `evaluateHoldCounterfactual` are deterministic
and take no `Random`). Hold masks and scored categories therefore stay bit-for-bit identical to
unannotated `ExpertTurnEvaluator.decideSolo` / `decideMultiplayer`.

### New `SharedVoice` Cues (`ExpertOnly`, 21 Total `BotIntent` Cues)

Expert adds **2 Expert-only cues** (`BotIntent.SealWin` and `BotIntent.BreakSmallStraight`, 20
curated `SharedVoice` phrases each in `BotIntentPhrases`) on top of all **19 inherited cues**—the 13
base cues from `BotDecisionAnnotator` (`ChaseYahtzee`, `ChaseLargeStraight`, `ChaseFullHouse`,
`ChaseStraight`, `KeepFace`, `KeepHighDice`, `ChaseChance`, `BoostKickers`, `RerollAll`,
`ScoreYahtzee`, `ScoreLargeStraight`, `ScoreFullHouse`, `ScratchZero`), Intermediate's 5 strategic
cues (`ChaseUpperBonus`, `ClinchUpperBonus`, `SmartDump`, `ComebackSwing`, `ProtectLead`), and
Advanced's 1 veteran cue (`BreakFullHouse`)—for **21 total `BotIntent` cues** across the app:

| `BotIntent`          | Trigger                                                                                                                                       | Placeholders | Pacing / Extra Delay | Example Phrases                                                                             |
| -------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- | ------------ | -------------------- | ------------------------------------------------------------------------------------------- |
| `SealWin`            | Multiplayer Round 13 (`openCount == 1`, `allOpponentsComplete`) where the final score (including any `+35` clinch) strictly beats every rival | _(none)_     | `PEAK` (`+600 ms`)   | `"Sealing the win!"`, `"Locking in 1st place!"`, `"Game, set, match!"`                      |
| `BreakSmallStraight` | Holding a non-straight line (`intent != ChaseLargeStraight` and `!= ChaseStraight`) while an open made `Small Straight (30)` exists           | _(none)_     | `HIGH` (`+400 ms`)   | `"Breaking Small Straight!"`, `"Skipping 30 for more!"`, `"Small Straight? Aiming higher!"` |

### Scoring Precedence (`JackpotFirst`, `QuietFinish`, `ModelPlusBoard`)

`ExpertDecisionAnnotator.annotateScore` resolves `BotDecision.Score` strictly through 9 ordered
levels:

1. **`ScoreYahtzee`** (`JackpotFirst`, `PEAK` `+600 ms`): `category == YAHTZEE && points > 0`.
2. **`ScoreLargeStraight`** (`JackpotFirst`, `HIGH` `+400 ms`):
   `category == LARGE_STRAIGHT && points > 0`.
3. **`SealWin`** (`PEAK` `+600 ms`): Terminal multiplayer Round 13
   (`state.players.size >= 2 && openCount == 1 && allOpponentsComplete`) where
   `grandTotal + points + bonusDelta > maxOpponentGrandTotal` (strict outright 1st place, counting
   `bonusDelta = +35` if `pace.wouldClinch(category, points)`). Outranks `ClinchUpperBonus` and
   `ScoreFullHouse` while keeping `ScoreYahtzee` and `ScoreLargeStraight` on top (`JackpotFirst`).
4. **`ClinchUpperBonus`** (`HIGH` `+400 ms`): `pace.wouldClinch(category, points)` (crosses `63+`
   for `+35`).
5. **`ScoreFullHouse`** (`MODERATE` `+250 ms`): `category == FULL_HOUSE && points > 0`.
6. **`QuietFinish`** (`ROUTINE` `+0 ms`, `intent = null`): Terminal multiplayer Round 13
   (`openCount == 1 && allOpponentsComplete`) where `hasUniformTerminalOutcome` holds across all
   achievable score slots of the chosen category in `primaryOutcomeValues`
   (`maxOutcome - minOutcome <= ExpertTurnEvaluator.TIE_EPSILON`, `1e-6f`). Because every possible
   score in that final box yields the exact same terminal `TopHeavyRewards` rank reward (such as a
   locked non-1st finish or mathematically unreachable loss), Expert commits quietly instead of
   flashing misleading `SmartDump`, `ScratchZero`, or `ProtectLead` cues.
7. **`SmartDump(category)`** (`HIGH` `+400 ms` on `Yahtzee` or `Large Straight`, `MODERATE`
   `+250 ms` otherwise): Deliberately passing up higher raw points
   (`maxRawPoints = eligibleScores.values.max()`): either a strategic zero scratch
   (`points == 0 && maxRawPoints > 0`) or a cheap low-upper dump (`points < maxRawPoints` with
   `Ones` in `1..2`, `Twos` in `1..4`, or `Threes == 3`).
8. **`ProtectLead`** (`ModelPlusBoard`, `MODERATE` `+250 ms`): Multiplayer (`>= 2` players) with
   `points > 0` inside the late-game window (`openCount <= 4`, Rounds 10–13, using
   `DEFAULT_SCOREBOARD_CONFIG = BotTemperamentProfile.forIntermediate(BotTemperament.BALANCED)`),
   when `BotScoreboardAnalyzer.analyze` reports `ScoreboardMode.PROTECT_LEAD` **and** a lazy
   `V_solo` counterfactual (`ExpertTurnEvaluator.evaluateScoreCounterfactual`) confirms defensive
   divergence from solo EV via either:
   - **Early-stop divergence (`rollCount < 3`, Rolls 1–2)**: `V_solo` wanted to keep rolling rather
     than stop early (`cf.bestHoldEv > cf.stopVal + SOLO_STOP_DIVERGENCE_MIN_PTS` [`0.25f`]); or
   - **Category-switch divergence (any roll, Rolls 1–3)**: `V_solo` preferred a different category
     (`cf.bestCatOrdinal != category.ordinal`) by more than `SOLO_DIVERGENCE_MIN_PTS` (`1.0f` pts:
     `cf.bestCatEv > cf.chosenCatEv + 1.0f`) **and** the chosen box banks strictly more immediate
     raw points (`points > YahtzeeDiceMath.score(diceIndex, cf.bestCatOrdinal)`).
9. **`BotDecisionAnnotator.annotateScore` fallback**: Unavoidable all-zero rolls emit
   `ScratchZero(category)` (`HIGH` `+400 ms` on `Yahtzee`/`Large Straight`, `MODERATE` `+250 ms`
   otherwise); routine positive scores emit `ROUTINE` (`+0 ms`) with `intent = null`.

### Holding Precedence (`HandPriority`, `NonStraightOnly`, `ModelPlusBoard`, `HybridBonus`)

`ExpertDecisionAnnotator.annotateHold` resolves `BotDecision.HoldAndRoll` strictly through 6 ordered
levels:

1. **`BreakFullHouse(face)`** (`HIGH` `+400 ms`): Holding a single distinct face
   (`heldCounts.size == 1`) while an open made `Full House (25)` is available
   (`(eligibleScores[FULL_HOUSE] ?: 0) > 0`).
2. **High-drama hand chases (`HandPriority`)**: Evaluates
   `base = BotDecisionAnnotator.annotateHold(context, targetHeld)` and returns `base` immediately
   for `ChaseYahtzee` (`HIGH`/`PEAK`), `ChaseLargeStraight` (`HIGH`/`PEAK`), or 1-die-away
   `ChaseFullHouse` (`base.pacing >= MODERATE`, i.e., Two Pair or `3+1` with `Full House` open),
   ensuring unmistakable dice drama stays on top of strategic cues.
3. **`BreakSmallStraight`** (`NonStraightOnly`, `HIGH` `+400 ms`): An open made
   `Small Straight (30)` is available (`(eligibleScores[SMALL_STRAIGHT] ?: 0) > 0`) **and**
   `base.intent != BotIntent.ChaseStraight`. Because chasing `Large Straight` already returned at
   Level 2, `BreakSmallStraight` fires strictly when Expert abandons `30` for a non-straight line.
4. **`ModelPlusBoard` (`ComebackSwing` / `ProtectLead`)**: Multiplayer (`>= 2` players) inside the
   late-game window (`openCount <= 4`, Rounds 10–13, via `DEFAULT_SCOREBOARD_CONFIG`), when
   `BotScoreboardAnalyzer.analyze` reports `COMEBACK_SWING`, or `PROTECT_LEAD` with at least one
   held die (`targetHeld.any { it }`, leaving 5-die rerolls as `RerollAll`), **and** a lazy `V_solo`
   counterfactual (`ExpertTurnEvaluator.evaluateHoldCounterfactual`) confirms divergence from solo
   EV via either:
   - **Solo wanted an early stop**:
     `cf.stopVal >= cf.bestHoldEv - ExpertTurnEvaluator.tieTolerance(cf.bestHoldEv)` **and**
     `cf.stopVal > cf.chosenHoldEv + SOLO_STOP_DIVERGENCE_MIN_PTS` (`0.25f` pts); or
   - **Solo preferred a different hold**:
     `cf.bestHoldEv > cf.chosenHoldEv + SOLO_DIVERGENCE_MIN_PTS` (`1.0f` pts).
   - Confirmed `COMEBACK_SWING` holds emit `BotIntent.ComebackSwing` at `MODERATE` (`+250 ms`) on
     Roll 1→2 and `HIGH` (`+400 ms`) on Roll 2→3 (`maxOf(base.pacing, comebackPacing)`); confirmed
     `PROTECT_LEAD` holds emit `BotIntent.ProtectLead` at `ROUTINE` (`+0 ms`).
5. **`HybridBonus` (`ChaseUpperBonus(face)`, `ROUTINE` `+0 ms`)**: Applies when holding a single
   distinct face (`heldCounts.size == 1`), keeping all dice showing that face
   (`faceCounts[face] == heldDice.size`), its matching upper category is open, and
   `UpperBonusPace.analyze(context.player).isRealisticallyReachable` is `true`:
   - **Fast high-salience checks (zero counterfactual cost)**: Immediately tags
     `ChaseUpperBonus(face)` if `pace.wouldClinch(upperCat, heldDice.size * face)`,
     `heldDice.size >= 3`, or `face >= 4 && pace.parDelta < 0`.
   - **Lazy counterfactual pivot check (`V_solo(openMask, 63)`)**: Otherwise, when
     `cappedUpper < 63` (`YahtzeeDiceMath.UPPER_BONUS_CAP`), evaluates `evaluateHoldCounterfactual`
     against `clinchedSoloOutcomeValues()` (the solo outcome table with Upper Bonus already clinched
     at `63`) and tags `ChaseUpperBonus(face)` when
     `maxOf(cf.stopVal, cf.bestHoldEv) > cf.chosenHoldEv + BONUS_PIVOT_MIN_PTS` (`0.5f` pts).
6. **`BotDecisionAnnotator.annotateHold` fallback**: Returns `base` (`ChaseStraight`, `KeepFace`,
   `KeepHighDice`, `ChaseChance`, `BoostKickers`, `RerollAll`, or non-1-away `ChaseFullHouse`, all
   at `ROUTINE` `+0 ms`).

### Counterfactual Thresholds & Lazy Per-Turn `ThreadLocal` Caching

| Constant                       | Value   | Purpose                                                                                               |
| ------------------------------ | ------- | ----------------------------------------------------------------------------------------------------- |
| `SOLO_DIVERGENCE_MIN_PTS`      | `1.0f`  | Minimum `V_solo` EV sacrifice (pts) for hold-vs-hold or category-switch divergence (`ModelPlusBoard`) |
| `SOLO_STOP_DIVERGENCE_MIN_PTS` | `0.25f` | Minimum `V_solo` EV gap (pts) for early-stop vs. roll-on divergence (`ModelPlusBoard`)                |
| `BONUS_PIVOT_MIN_PTS`          | `0.5f`  | Minimum `V_solo(openMask, 63)` EV gain (pts) to confirm an upper-bonus hold pivot (`HybridBonus`)     |

- **Lazy per-turn `ThreadLocal` caching (`ExpertBotStrategy.TurnScratchAndCache`)**: Counterfactual
  tables (`counterfactualSoloOutcomes` for multiplayer `V_solo`, `counterfactualClinchedOutcomes`
  for `V_solo(openMask, 63)`) and the dedicated `counterfactualTurnScratch` (`ExpertTurnScratch`)
  are allocated and computed **only** when `ExpertDecisionAnnotator` reaches Scoring Level 8 or
  Holding Levels 4–5 and fails fast checks. Once computed, each table is cached in `ThreadLocal` for
  the rest of that turn and invalidated alongside the primary turn outcome table
  (`invalidateCache()`) whenever active seat or scorecards change. In 1-player Solo games,
  `ModelPlusBoard` is bypassed and `soloOutcomeValues` reuses the already-computed primary outcome
  table directly.

### Suspense Pacing (`MatchEnriched`) & Settings

Expert maps its dramatic moments directly onto the shared `BotDecisionPacing` tiers in
`BotTurnTiming.suspenseDelayMs` (`BeforeOnly` placement—running right before rolling on
`HoldAndRoll` and right before committing on `Score`):

| Pacing Tier | Extra Delay | Expert Triggers                                                                                                                                                                                                                                                    |
| ----------- | ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ROUTINE`   | `+0 ms`     | Ordinary holds (`KeepFace`, `KeepHighDice`, `ChaseChance`, `BoostKickers`, `RerollAll`, `ChaseStraight`, non-1-away `ChaseFullHouse`, `ChaseUpperBonus`, `ProtectLead` hold), routine positive scores (`intent = null`), and `QuietFinish`                         |
| `MODERATE`  | `+250 ms`   | `ScoreFullHouse` (`25`), `SmartDump` (ordinary cheap dump or standard scratch), `ProtectLead` defensive score, forced `ScratchZero` (ordinary boxes), `ComebackSwing` reroll (Roll 1→2), and 1-die-away `ChaseFullHouse` (Roll 1→2)                                |
| `HIGH`      | `+400 ms`   | `BreakFullHouse`, `BreakSmallStraight`, `ScoreLargeStraight` (`40`), `ClinchUpperBonus` (`63+`), `SmartDump`/`ScratchZero` on `Yahtzee`/`Large Straight`, `ComebackSwing` / 1-away `ChaseFullHouse` (Roll 2→3), and `ChaseYahtzee`/`ChaseLargeStraight` (Roll 1→2) |
| `PEAK`      | `+600 ms`   | `ScoreYahtzee` (`50`), `SealWin` (Round 13 outright 1st-place lock), and final-roll `ChaseYahtzee` / `ChaseLargeStraight` (Roll 2→3)                                                                                                                               |

- **Dice Animation disabled (`KeepSnappy`)**: When `AppSettings.rollAnimationEnabled == false`
  (**Settings → Appearance → Dice Animation**), all extra suspense delays drop to `0 ms`.
- **Settings toggles**: Honors **Settings → Bots → Bot Commentary**
  (`AppSettings.bots.commentaryEnabled`, falling back to `"<Bot> is playing..."` when off),
  **Settings → Bots → Animate Bot Turns** (`AppSettings.bots.animateTurns`, executing instant
  off-Main bot turns without commentary or suspense beats when off), and **Settings → Appearance →
  Bot Thinking Animation** (`AppSettings.botThinkingAnimationEnabled`, toggling `BorderTrace` /
  `SurfaceSweep`).

## Model Architectures, Features & Binary `.ymodel` Format

Both models are exported as compact big-endian IEEE-754 Float32 `.ymodel` files (`409,116` bytes
combined) under `bot/src/main/resources/com/yahtzeedice/app/bot/expert/`:

| Artifact              | `.ymodel` Kind                       | Architecture                                                       | Activations      | Parameters | File Size   | SHA-256                                                            |
| --------------------- | ------------------------------------ | ------------------------------------------------------------------ | ---------------- | ---------- | ----------- | ------------------------------------------------------------------ |
| `expert_solo.ymodel`  | `KIND_SOLO_MLP` (`1`)                | `25 → 192 → 192 → 1`                                               | `SiLU`, `Linear` | `42,241`   | `169,016` B | `827a912376f6e5fafc33927f952a9603547f91992e8e763fcdf23c41e48716b2` |
| `expert_multi.ymodel` | `KIND_MULTI_RESIDUAL_DEEPSETS` (`3`) | Opp encoder `29 → 64 → 64` (mean+max) + head `174 → 160 → 160 → 1` | `SiLU`, `Linear` | `60,001`   | `240,100` B | `220b112f3d22e4d47ec0392c21b697839a11f1c0a40559824418dd7bcd9ed5af` |

### Stage 1 Solo Network (`expert_solo.ymodel`)

- **Topology**: 3-layer dense MLP (`25 → 192 → 192 → 1`, `SiLU` hidden layers, `Linear` output;
  `4,992 + 37,056 + 193 = 42,241` parameters).
- **Output scaling**: Raw scalar prediction is multiplied by `SoloFeatures.VALUE_SCALE` (`250.0f`)
  to yield expected remaining points from `(openMask, cappedUpper)`. Terminal `openMask == 0` is
  always exact `0f`.
- **Input features (`SoloFeatures`, `DIM = 25`)**:
  - `0..12`: Binary open-category flags (`1f` open, `0f` closed) for all 13 `YahtzeeCategory`
    entries.
  - `13..24`: Normalized upper-bonus & progress signals (`cappedUpper / 63`, `bonusClinched`,
    `pointsNeeded / 63`, `openUpperCount / 6`, `openLowerCount / 7`, `openCount / 13`,
    `maxRemainingUpper / 105`, `bonusReachable`, `(cappedUpper - closedUpperPar) / 30`, clamped
    `pointsNeeded / maxRemainingUpper`, `bonusAlive` flag, and per-open-upper points needed).

### Stage 2 Multiplayer Network (`expert_multi.ymodel`)

- **Residual Logit DeepSets (`KIND_MULTI_RESIDUAL_DEEPSETS`, `residualBaseGlobalIndex = 16`)**:
  - **Opponent encoder (`oppEncoder`)**: `29 → 64 → 64` (`SiLU`, `SiLU`; `6,080` parameters),
    applied identically to each of the `1..5` opponents and aggregated via permutation-invariant
    **mean pooling (`64`) + elementwise max pooling (`64`)** so a single network handles all `2–6P`
    table sizes regardless of seat ordering.
  - **Value head (`valueHead`)**: Concatenates
    `[selfFeatures (29), meanEmb (64), maxEmb (64), globalFeatures (17)]` (`174` dims) through
    `174 → 160 → 160 → 1` (`SiLU`, `SiLU`, `Linear`; `53,921` parameters, zero-initialized final
    layer) to predict a residual logit `deltaLogit`:
    `W_multi(s) = sigmoid(logit(approxExpectedTopHeavy) + deltaLogit)`, where
    `approxExpectedTopHeavy` (`globalFeatures[16]`) is clamped to `[1e-4, 1 - 1e-4]` before taking
    `logit`.
- **Analytical Poisson-binomial residual base (`baseTurnVariance = 115 * turnsLeft`)**:
  - `MultiplayerFeatures.fillGlobal` computes pairwise Gaussian win probabilities against every
    opponent using category-invariant `baseTurnVariance(turnsLeft) = 115.0f * turnsLeft` (`0f` at
    game end; `1,495f`, `std ≈ 38.66` at Round 0; exact `1.0 / 0.5 / 0.0` step when both players
    have `0` turns left) and runs an exact zero-allocation Poisson-binomial DP over `k = 0..5`
    opponents finishing ahead to produce `approxExpectedTopHeavy`.
  - Using category-invariant turn variance in the residual base keeps `zScore`, `pairwiseWinProb`,
    and `approxExpectedTopHeavy` strictly monotonic in projected final total across all open
    categories on the same turn, while `selfFeatures[28]` and `oppFeatures[26]` continue exposing
    exact category-specific remaining standard deviations from
    `YahtzeeDiceMath.remainingScoreVariance` so the DeepSets residual can still learn variance-aware
    risk swings.

| Feature Block        | Dim  | Contents                                                                                                                                                                                                                                                                            |
| -------------------- | ---- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `selfFeatures`       | `29` | All `25` `SoloFeatures` of the candidate afterstate, plus `grandTotal / 300`, `soloExpectedRemaining / 250`, projected finish `(grandTotal + soloExpectedRemaining) / 300`, and category-specific `remainingStd / 45`                                                               |
| `oppFeatures` (×1–5) | `29` | `13` open-category flags, upper cap/clinched/reachable flags, turns left & finished flag, total/remaining/projected scores, raw & projected margins vs. self, ahead/tied/turns-ahead flags, `remainingStd / 45`, `zScore`, `pairwiseWinProb`                                        |
| `globalFeatures`     | `17` | Player count (`N / 6`, `is2P`, `is3PlusP`), self turns left, completed-opponent flags/fraction, margins vs. leader & closest ahead/behind (raw & projected), normalized current & projected rank, exact `P(1st)` (`dp0`), mean loss prob, and `approxExpectedTopHeavy` (`index 16`) |

### Binary `.ymodel` Format (`ExpertModelFormat`) & Pure-Kotlin Inference

- **Big-endian IEEE-754 Float32 binary layout**:
  - Header: 4-byte magic `"YMDL"`, `FORMAT_VERSION: Int` (`1`), `kind: Int` (`1` = `KIND_SOLO_MLP`,
    `2` = `KIND_MULTI_DEEPSETS`, `3` = `KIND_MULTI_RESIDUAL_DEEPSETS`).
  - Multiplayer metadata (kinds `2` & `3`): `selfDim`, `oppDim`, `globalDim`, plus
    `residualBaseGlobalIndex` for kind `3`.
  - `mlpBlock` (`oppEncoder` & `valueHead`, or sole MLP for kind `1`): `layerCount: Int` followed by
    each layer's `inDim`, `outDim`, `activationId` (`0=LINEAR`, `1=RELU`, `2=SILU`, `3=TANH`,
    `4=SIGMOID`), row-major `weights[outDim * inDim]`, and `biases[outDim]`.
- **Strict validation & zero-allocation inference**: `ExpertModelFormat` validates magic, version,
  schema invariants, layer dimension caps, cumulative parameter limits, finite float values, and
  exact end-of-stream on load. `DenseLayer.forward` executes a deterministic 4-way unrolled dot
  product matching `TrainableDenseLayer.forward` bit-for-bit, with ping-pong scratch arrays
  (`SoloEvalScratch`, `MultiplayerEvalScratch`, `DeepSetsScratch`) eliminating per-turn heap
  allocations.

## Training Pipeline (`:bot-trainer`)

Offline JVM training lives in `:bot-trainer` (never packaged into `:app` or `:bot`; depends on
`:engine` and `:bot`) using deterministic SplitMix64-derived PRNG streams and fixed-order parallel
reductions:

- **Worker-count-invariant stages**: Exact DP solving, visit collection, exact solo policy
  evaluation, multiplayer game rollouts/validation, and paired CRN benchmarks are bit-for-bit
  identical regardless of `--workers`.
- **Fixed-`--workers` training reproducibility**: Stage 1 and Stage 2 neural minibatch training is
  bit-for-bit identical regardless of thread scheduling **for a fixed `--workers` count** (each
  minibatch sums Float32 gradient chunks per worker in fixed index order `0 until effectiveWorkers`,
  so changing `--workers` changes Float32 addition associativity by `~1e-5f` per step; pass a fixed
  `--workers <N>`—default `availableProcessors().coerceIn(1, 64)`—to reproduce exact `.ymodel`
  digests).

| Stage                           | Component                 | Scope / Scale                                                                            | Key Metric / Output                                                                                  |
| ------------------------------- | ------------------------- | ---------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| 0. Exact 13-Box Solo DP         | `ExactSoloDpSolver`       | `357,632` reachable states (`popcount` `0..13`, exact bonus-dead symmetry)               | Exact optimum **`245.8708`** in **`~0.58 s`** (`581 ms`)                                             |
| 1. Solo Supervised Distillation | `SoloDistillationTrainer` | `120` epochs, batch `1,024`, AdamW + cosine LR, `50,000`-game visit-weighted MSE         | **`245.4617`** exact solo policy (`dpGap = 0.4092`, **`99.83%`** of DP; `~3.9 min`, seed `20260101`) |
| 2a. Multiplayer MC Warm-Start   | `MultiplayerRlTrainer`    | `60,000` games (`λ = 1.0`), `10` epochs, BCE-with-logits, `50%` clean / `50%` noisy solo | Final warm-start BCE **`0.4581`** (starts from zero-init analytical baseline `bestIter = -1`)        |
| 2b. Multiplayer `TD(λ)` RL Loop | `MultiplayerRlTrainer`    | `16 × 16,000` = `256,000` RL games (`316,000` total), `TD(λ = 0.85)`, `4`-iter replay    | Best at iter **`16`**, final BCE **`0.5277`** (`~28.6 min`, seed `20260202`)                         |

- **Stage 1 visit-weighted distillation**: Collects optimal-play state visit counts across `50,000`
  solo games (`epsilonExplore = 0.05`) and weights each reachable state by
  `0.25 + 2.0 * ln(1 + visits)` so rare unreachable-bonus states do not dilute accuracy on
  high-leverage early/mid-game states. Checkpoints are selected with **zero Monte Carlo variance**
  via `ExactSoloPolicyEvaluator` (weighted RMSE `1.079` pts, uniform RMSE `0.693` pts; best at epoch
  `120`).
- **Stage 2 `TD(λ = 0.85)` self-play & `Mixed` opponent pool (visible scorecards only)**:
  - Opponent identities are strictly private to the simulator—`W_multi` observes visible scorecards
    only.
  - Each RL iteration simulates `16,000` multiplayer games across `2–6P` (`35% 2P`, `20% 3P`,
    `25% 4P`, `10% 5P`, `10% 6P`), computes `TD(λ = 0.85)` targets from a frozen target network,
    trains `3` epochs over a `4`-iteration rolling replay window with BCE-with-logits + AdamW
    (cosine LR `2.5e-4 → 1.5e-5`, batch `1,024`), validates every `4` iterations on paired-dice 2P
    (`2,400` games) and 4P (`1,600` games) matches, and admits validated checkpoints
    (`val2pVsSolo >= 0.48`, up to `8` entries) into the league.
  - **`MixedOpponentPool` sampling mix**:
    - **60% League / Self-Play**: `35%` current `W_multi`, `15%` past league checkpoints, `10%`
      clean `V_solo`.
    - **40% Varied `:bot` & Noisy Opponents**: `14%` `Advanced` (random temperament), `10%`
      `Intermediate` (random temperament), `5%` `Beginner`, `1%` `Monkey`, and `10%` noisy `V_solo`
      (`noiseStdPoints ∈ {3, 8, 15}` pts).

## Verified Benchmarks

All benchmarks run through `:engine`'s authoritative `YahtzeeRules` using variance-reduced Common
Random Numbers (CRN) paired-dice deals (`PairedDiceBenchmark`): symmetric splits (`2P 1v1`,
`4P 2v2`) run 2 mirrored games per deal swapping roles on identical dice streams, while asymmetric
tables (`3P 1v2`, `4P 1v3`, `6P 1v5`) run full `N`-game Latin rotations so every seat position and
dice stream is balanced equally.

### Provenance Manifest Benchmarks (`expert_manifest.json`, `seed = 20260303`)

Measured over **`5,000` paired solo games** plus **`29,500` paired multiplayer games** recorded in
`bot/src/main/resources/com/yahtzeedice/app/bot/expert/expert_manifest.json`:

#### Solo Performance (`5,000` Paired Games + Exact Zero-Variance Evaluations)

| Evaluator / Policy                          | Avg Grand Total          | vs. Paired `Advanced` | Upper Bonus (`+35`) Rate         | Avg `Chance` | Avg Zeroes |
| ------------------------------------------- | ------------------------ | --------------------- | -------------------------------- | ------------ | ---------- |
| Exact DP Optimum (`ExactSoloDpSolver`)      | **`245.8708`** _(exact)_ | `—`                   | `—`                              | `—`          | `—`        |
| Expert Solo NN (`ExactSoloPolicyEvaluator`) | **`245.4617`** _(exact)_ | `—`                   | `—` (`dpGap = 0.4092`, `99.83%`) | `—`          | `—`        |
| Expert Solo NN (`5,000` CRN paired games)   | **`244.75 ± 0.57`**      | **`+12.93`**          | **`67.4%`** _(`67.36%`)_         | `22.30`      | `1.50`     |
| `Advanced (BALANCED)` (same `5,000` deals)  | `231.82`                 | `—`                   | `—`                              | `—`          | `—`        |

#### Multiplayer CRN Paired-Dice Matchups (`29,500` Total Games)

| Matchup                       | Deals / Games   | Win / 1st Rate | Tie 1st | Avg Rank (Cand vs. Base) | TopHeavy `Δ` (`± SE`)    | `z`-Score     | Avg Score (Cand vs. Base) |
| ----------------------------- | --------------- | -------------- | ------- | ------------------------ | ------------------------ | ------------- | ------------------------- |
| `2P Expert vs Advanced (1v1)` | `2,500 / 5,000` | **`60.28%`**   | `0.60%` | `1.400` vs. `1.600`      | **`+0.1996`** `± 0.0113` | **`+17.67σ`** | `238.00` vs. `230.24`     |
| `4P Expert vs Advanced (2v2)` | `1,500 / 3,000` | **`61.43%`**   | `0.67%` | `2.294` vs. `2.706`      | **`+0.1303`** `± 0.0062` | **`+21.06σ`** | `242.55` vs. `230.14`     |
| `2P Multi vs Solo (1v1)`      | `2,500 / 5,000` | `49.80%`       | `0.72%` | `1.506` vs. `1.494`      | `-0.0112` `± 0.0090`     | `-1.24σ`      | `239.20` vs. `246.75`     |
| `3P Multi vs Solo (1v2)`      | `1,500 / 4,500` | **`34.02%`**   | `0.76%` | `1.986` vs. `2.007`      | `+0.0085` `± 0.0059`     | `+1.45σ`      | `242.54` vs. `245.60`     |
| `4P Multi vs Solo (1v3)`      | `1,500 / 6,000` | **`25.30%`**   | `0.53%` | `2.502` vs. `2.499`      | `+0.0001` `± 0.0043`     | `+0.02σ`      | `242.77` vs. `245.48`     |
| `6P Multi vs Solo (1v5)`      | `1,000 / 6,000` | **`16.98%`**   | `0.57%` | `3.524` vs. `3.495`      | `-0.0007` `± 0.0034`     | `-0.21σ`      | `243.50` vs. `245.79`     |

### Independent Out-of-Sample Cross-Check (`seed = 999999`)

An independent out-of-sample evaluation on an unseen seed (`seed = 999999`, `59,000` paired
multiplayer games at `2×` deal scale alongside `5,000` solo games) confirms generalization without
seed overfitting:

| Benchmark                                                 | Sample Size       | Result                                                                                                                                                                            |
| --------------------------------------------------------- | ----------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Solo Expert vs. `Advanced`                                | `5,000` games     | **`245.51 ± 0.57`** vs. `231.48` (**`+14.03`** pts; **`68.9%`** Upper Bonus)                                                                                                      |
| `2P Expert vs Advanced (1v1)`                             | `10,000` games    | **`59.20%`** win/1st rate (**`+22.44σ`**)                                                                                                                                         |
| `4P Expert vs Advanced (2v2)`                             | `6,000` games     | **`61.57%`** 1st-place rate (**`+28.53σ`**)                                                                                                                                       |
| `Multi` (`W_multi`) vs. `Solo` (`V_solo`) 1st-place rates | All 4 table sizes | Beats `V_solo` fair share across every table size: **`2P 50.31%`** (vs. `50.00%`), **`3P 33.70%`** (vs. `33.33%`), **`4P 25.28%`** (vs. `25.00%`), **`6P 16.78%`** (vs. `16.67%`) |

### Round 13 Seat 1 Garbage-Time Stopping Effect

Notice that in 2-player games, Expert averages `~238–239` raw points (`238.00` vs. `Advanced`,
`239.20` vs. `V_solo`) despite averaging `~245.5` in solo and winning `~60%` against `Advanced`.
This is an intentional consequence of exact terminal win-probability optimization:

- On Round 13 when `allOpponentsComplete` (Seat 1 in 2P, acting last in `50%` of games),
  `ExpertTurnEvaluator` populates `outcomeValues` with exact `TopHeavyRewards` (`1.0` for any
  strictly winning total, `0.5` tie, `0.0` loss) and prefers stopping early whenever
  `stopVal >= bestHoldVal - tieTolerance`.
- Whenever Seat 1's outcome is already mathematically locked on Roll 1 or Roll 2—either a locked win
  (even by 1 point, since a `1`-pt win equals a `100`-pt win) or a mathematically unreachable
  loss—Expert stops immediately instead of rolling for meaningless garbage-time points. This trims
  `~7` raw points from 2P score averages while preserving `100%` of win probability (and diminishes
  naturally in 3–6P where only `1/N` of seats act last and intermediate rank steps keep marginal
  utility positive). In the UI, `ExpertDecisionAnnotator` complements this exact stopping behavior
  by celebrating outright 1st-place locks with `SealWin` (`PEAK`, `+600 ms`) while keeping locked
  non-1st or unreachable-loss commits silent via `QuietFinish` (`ROUTINE`, `intent = null`).

## Reproducibility, Storage & Tier Routing

### Training & Verification Commands

Run from the repository root:

```bash
# Run exact DP, Stage 1 solo, Stage 2 multiplayer RL, benchmarks, and manifest (16 GB heap; pass
# --workers <N> for bit-exact neural weight reproduction across machines with different CPU counts)
./gradlew :bot-trainer:trainExpert

# Verify bundled .ymodel SHA-256 & byte sizes against expert_manifest.json and re-run benchmarks
./gradlew :bot-trainer:evalExpert -PevalArgs="eval --verify-manifest"

# Fast pipeline smoke test (writes to bot-trainer/build/smoke-expert-output; never overwrites weights)
./gradlew :bot-trainer:trainExpert -PtrainArgs="train --preset smoke"

# Run :bot-trainer unit and integration tests
./gradlew :bot-trainer:check
```

### Artifact Storage & Git LFS

- **Weights**: `expert_solo.ymodel` and `expert_multi.ymodel` live under
  `bot/src/main/resources/com/yahtzeedice/app/bot/expert/` and are tracked via Git LFS
  (`/.gitattributes`: `bot/src/main/resources/**/*.ymodel filter=lfs diff=lfs merge=lfs -text`).
  Android CI fetches LFS weights via `actions/checkout` with `lfs: true`.
- **Provenance manifest**: `expert_manifest.json` is committed as plain JSON in git alongside the
  weights, recording exact DP baselines, training hyperparameters, SHA-256 digests, byte sizes, and
  paired-dice benchmark results.

### Tier Routing

All five tiers appear on the Setup screen via `BotTierPresentation` with their finalized subtitles.
In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy` _(unified singleton; no `BotProfile`; see
  [bot-beginner.md](bot-beginner.md))_
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(configured with optional
  `BotProfile.Temperament`; see [bot-intermediate.md](bot-intermediate.md))_
- `BotIntelligence.ADVANCED` → `AdvancedBotStrategy` _(configured with optional
  `BotProfile.Temperament`; see [bot-advanced.md](bot-advanced.md))_
- `BotIntelligence.EXPERT` → `ExpertBotStrategy` _(unified optimal AI singleton; no `BotProfile`)_
