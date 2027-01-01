# Advanced Bot Intelligence

This document describes the behavior and recorded design decisions for the **Advanced** bot
intelligence tier (`BotIntelligence.ADVANCED`), implemented in `AdvancedBotStrategy` alongside
`AdvancedHoldPolicy`, `AdvancedScoringPolicy`, `AdvancedTemperamentProfile`, `UpperBonusPace`,
`BotScoreboardAnalyzer`, `BotHoldMasks`, `BotDecisionAnnotator`, and `BotEnrichedAnnotator` (`:bot`
subproject).

## Overview & 5-Tier Bot Intelligence Ladder (`FiveTiers`)

Yahtzee rules in this app use standard 13-category scoring with the `+35` Upper Bonus at `63+`
(without `+100` Yahtzee Bonus or Joker rules, where the exact mathematical 13-box optimum is
`245.87`). **Advanced** is Tier 4 of the 5-tier bot intelligence ladder:

| Tier | Name             | Setup Subtitle                               | Avg Score (Measured / Exact)                           | Play-Style Identity                                                                                                                                                          | Implementation Approach                                                                             |
| ---- | ---------------- | -------------------------------------------- | ------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- |
| 1    | **Monkey**       | `"Rolls and picks randomly"`                 | `~97` _(measured: `97.2`)_                             | Pure random holds and category picks                                                                                                                                         | Implemented (`MonkeyBotStrategy`)                                                                   |
| 2    | **Beginner**     | `"Chases simple matches and plays casually"` | `~165` _(measured: `165.1`)_                           | Casual, impatient one-turn-at-a-time player chasing simple matches; ignores Upper Bonus, `Chance` safety net, gapped straights, and scoreboard                               | Implemented (`BeginnerBotStrategy`; see [bot-beginner.md](bot-beginner.md))                         |
| 3    | **Intermediate** | `"Protects key boxes and plays the score"`   | `~201–204` _(`BALANCED`: `202.1`)_                     | Regular adult tabletop player: protects `Chance` early, tracks the `+35` Upper Bonus on holds/clinches, makes smart zero scratches, and plays the score                      | Implemented (`IntermediateBotStrategy`, pure logic; see [bot-intermediate.md](bot-intermediate.md)) |
| 4    | **Advanced**     | `"Weighs sharp odds and bold tradeoffs"`     | `~231.4–232.0` _(`BALANCED`: `232.0`)_                 | Seasoned tabletop veteran: reclaims sharp holds, breaks made Full Houses for upside, tosses weak Roll 1 pairs, weighs full Roll 3 opportunity costs, and squeezes every roll | Implemented (`AdvancedBotStrategy`, pure logic)                                                     |
| 5    | **Expert**       | `"Wields AI to dominate the board"`          | `~245.5` _(exact solo NN: `245.46`; DP opt: `245.87`)_ | Full 13-round mastery: exact intra-turn Bellman lookahead paired with neural afterstate value networks optimizing 1P score, 2P win probability, and 3–6P finish rank         | Implemented (`ExpertBotStrategy`, on-device Float32 NNs; see [bot-expert.md](bot-expert.md))        |

### Design Philosophy

- **Calibrated veteran strength (`UpgradedHeuristics`, `~231.4–232.0` avg)**: Clearly stronger than
  **Intermediate** (`202.1` `BALANCED`) by `+29.3` to `+29.9` points (`+29.9` on `BALANCED`),
  securing the `+35` Upper Bonus in `53.1%–56.8%` of solo games (`53.1%` `BALANCED` vs.
  Intermediate's `4.5%`) while leaving crisp headroom below **Expert** (`245.46` exact solo policy /
  `245.87` DP optimum; see [bot-expert.md](bot-expert.md)). See
  [Calibrated Monte Carlo Benchmarks](#calibrated-monte-carlo-benchmarks) for exact
  `BotBenchmarkTest` results across all four hidden temperaments and multiplayer matchups.
- **Five core veteran pillars**: Advanced upgrades Intermediate's tabletop fundamentals across five
  distinct areas—`ReclaimSharpHolds`, `BreakFullHouse` (`CalculatedBreak`), `RerollAllWeakPairs`,
  `ClinicalRoll3AndBonus`, and `SqueezeEveryRoll`—while reusing Intermediate's `LateGame`
  multiplayer scoreboard engine and four hidden risk temperaments.
- **Reproducibility**: Given the same `(state, temperament, random)` seed,
  `AdvancedBotStrategy.decide` is reproducible, using `random` only on razor-thin utility ties
  (`TIE_EPSILON = 0.05f`, preferring a lone positive upper box while the Upper Bonus is alive) and
  equivalent `Yahtzee`/`Full House` pair ties (`selectBestPairFace`). All four temperaments stay
  tightly clustered within `0.6` points of `BALANCED` (`231.4–232.0`).

## Decision Flow (`UpgradedHeuristics`, `SqueezeEveryRoll`)

On each decision step (`rollCount` in `1..3`):

1. **Turn Context & Strategic Assessment**: Validates `BotTurnContext`, evaluates Upper Bonus pace
   and reachability (`UpperBonusPace.analyze`, `PaceAware`), and—during the final 4–5 rounds (Rounds
   10–13 for `BALANCED`/`BONUS_MINDED`, Rounds 9–13 for `AGGRESSIVE`/`CONSERVATIVE`)—evaluates the
   multiplayer scoreboard posture (`BotScoreboardAnalyzer.analyze`, `LateGame`, `BothWays`,
   `Realistic`, `ReuseIntermediate`).
2. **Roll 3**: Always commits a score via `AdvancedScoringPolicy.chooseCategory` using
   `ClinicalRoll3AndBonus` (full opportunity-cost reservation costs, turn-scaled `Yahtzee`,
   par-relative Upper Bonus split, smooth `Chance` `SafetyNet` ramp through Round 10, ruthless
   `SmartDumps`, and `LateGame` mode adjustments).
3. **Rolls 1 & 2 — Early Stopping (`SqueezeEveryRoll`, `CalculatedBreak`)**: Evaluates
   `AdvancedScoringPolicy.earlyStop`. Commits immediately only on completed jackpots (`Yahtzee 50`,
   `Large Straight 40`), Round 13 (`isFinalTurn`) exact-max/pass/tie locks, made `Full House (25)`
   not broken by `CalculatedBreak`, made `Small Straight (30)` when `Large Straight` is closed or in
   `PROTECT_LEAD`, unimprovable/high five-of-a-kinds when `Yahtzee` is closed, multi-turn late-game
   `PROTECT_LEAD` defensive high-floor stops, or the single-remaining-`Chance` all-`5`s/`6`s guard.
   Unlike Intermediate, **no Roll 2 "good enough" stops exist**.
4. **Rolls 1 & 2 — Die Holding (`ReclaimSharpHolds`, `RerollAllWeakPairs`)**: Evaluates
   `AdvancedHoldPolicy.chooseHold` (dedicated Round 13 single-category holds, `BreakFullHouse`
   triple holds, 5-of-a-kind splits, 4-of-a-kind & low-quad splits, guarded consecutive 4-straights,
   3-of-a-kind & kicker holds, `GappedStraights`, `Two Pair` + `UpperOverTwoPair`, single pair /
   open-ended 3-straight / `PreferHighSingles` / `RerollAllWeakPairs`, and fallback with Roll 1
   `6`-only `Chance` discipline and `2-die` straight seeds), building hold masks via `BotHoldMasks`
   (`Sticky`). Returns a type-safe `AdvancedHoldOutcome` (`Hold` or `ScoreImmediate`), committing
   unimprovable or EV-dominant hands (such as five `5`s or Roll 2 five `4`s for `4oK`/`3oK` when
   `Full House` is closed, a 4-of-a-kind + `6` kicker, high `Three of a Kind` with two qualifying
   kickers, or EV-dominant Round 13 `4oK`/`3oK`/`Chance` hands) directly to their target category
   without falling through.
5. **Enriched Annotation (`AddBreakFullHouseCue`, `HandPriority`)**: Delegates to shared
   `BotEnrichedAnnotator` (shared with Intermediate) to layer `BotIntent.BreakFullHouse(face)`
   (`HIGH`, `+400 ms`) and the 5 shared strategic cues over `BotDecisionAnnotator` with
   `HandPriority` precedence for `BotTurnRunner` and `BotStatusCard`.

## Pillar 1: Sharp Holds (`ReclaimSharpHolds`)

`AdvancedHoldPolicy` reclaims every high-EV Roll 1–2 hold optimization intentionally deferred from
Intermediate:

- **`GappedStraights` (with 3-straight yield when `Small Straight` is open)**:
  - Recognizes 4 distinct faces inside a 5-face straight window (`2..6` or `1..5`) whenever
    `Large Straight` or `Small Straight` is open (`chooseGappedFourStraightHold`).
  - Respects `Sticky` on Roll 2 if a `4`s+ pair is already held.
  - **3-straight yield**: When `Small Straight` is open and the dice also contain an embedded
    consecutive 3-straight (`3..5`, `2..4`, `4..6`, or `1..3`), Advanced yields to the 3-straight /
    pair tier because rolling 2 dice off the 3-straight has strictly higher EV than holding a 4-die
    gapped draw (e.g., `3-4-5` = `26.7` EV vs. `1-3-4-5` = `19.7` EV; `4-5-6` = `16.9` EV vs.
    `2-4-5-6` = `12.2` EV). True double-gap 4-straights (`1-2-4-5`, `2-3-5-6`) and all gapped
    4-straights when only `Large Straight` is open are kept directly.
  - Any remaining gapped 4-straight is a 1-out draw, so Advanced explicitly excludes consecutive
    4-straights from `chooseGappedFourStraightHold` (preserving
    `chooseConsecutiveFourStraightHold`'s 1-out guards), protects an open `5`s/`6`s pair while the
    Upper Bonus is alive (`bonusAlive`), protects an open `4`s+ pair on Roll 2 when `Small Straight`
    is closed, and protects an eligible `4`s+ pair in `PROTECT_LEAD` when `Large Straight` is
    closed.
  - Consecutive outer 4-straights (`1-2-3-4` and `3-4-5-6`) carry the same 1-out guard when
    `Small Straight` is already closed, preserving an open `5`s/`6`s pair while `bonusAlive` or an
    open `4`s+ pair on Roll 2.
- **Open-ended 3-straights & `PreferHighSingles`**:
  - Open-ended 3-straights (`2-3-4` or `3-4-5`, ~`80%` hit rate) with `Small Straight` open beat
    unheld `3`s pairs (unless behind bonus pace with `Threes` open or clinching `+35`), closed-upper
    `4`s/`5`s pairs, and Roll 1 closed-upper `6`s pairs when `Large Straight` is also open.
  - `PreferHighSingles` drops weak unheld pairs (`1`s/`2`s, or `3`s when `Threes` is closed)—unless
    the pair already clinches the `+35` Upper Bonus (`pairClinchesBonus`) or `Ones` is the sole
    remaining open upper category while `bonusAlive` (`keepLastOpenOnesForBonus`), both of which are
    kept with `ChaseUpperBonus`—for:
    - An open-ended 3-straight (`2-3-4` / `3-4-5`), or any Roll 1/2 3-straight (`1-2-3` / `4-5-6`)
      off `1`s/`2`s when `Small Straight` is open (receiving Roll 2 handoffs cleanly from
      `GappedStraights`' 3-straight yield);
    - A lone open `6` (outside `PROTECT_LEAD`, when `pair <= 2` or `bonusAlive`, on Roll 1 or on
      Roll 2 when `bonusAlive` and `Full House` is closed); or
    - A lone open `5` on Roll 1 while `bonusAlive` (outside `PROTECT_LEAD`, off `1`s or behind-pace
      `2`s).
  - In `COMEBACK_SWING` (`COMEBACK_DROP_WEAK_PAIR_DEFICIT = 12`), drops an unheld `1`s–`3`s pair
    (unless `pairClinchesBonus`) for a 3-straight toward open `Large Straight` or an open `6` on
    Roll 1.
- **`UpperOverTwoPair`**:
  - On Roll 1 while `bonusAlive` (and outside `PROTECT_LEAD`), splits `Two Pair` to hold only the
    highest open high upper pair (`5`s or `6`s; also `4`s for `BONUS_MINDED`) rather than holding
    both pairs for `Full House (25)`, emitting `ChaseUpperBonus`.
  - In `COMEBACK_SWING` (`COMEBACK_SPLIT_TWO_PAIR_DEFICIT = 10`), splits `Two Pair` to swing on a
    `5`s/`6`s pair whenever the low pair isn't already held and `Upper`, `3oK`, `4oK`, or `Yahtzee`
    is open.
- **Five-of-a-kind EV-dominant commits & low `4-of-a-kind` `Full House` splits**:
  - When holding a five-of-a-kind with `Yahtzee`, matching Upper, and `Full House` closed and
    `Four of a Kind` or `Three of a Kind` open, commits five `5`s (`25`) immediately on Rolls 1–2
    and five `4`s (`20`) immediately on Roll 2 via `ScoreImmediate` (unless `COMEBACK_SWING` needs a
    higher total to reach `pointsNeededToTieTarget`); on Roll 1, five `4`s rerolls 1 die for
    `Four of a Kind` (`20.25` EV) or 2 dice for `Three of a Kind` (`20.50` EV).
  - When holding four `1`s or `2`s with `Yahtzee` and the matching upper box closed but `Full House`
    open, keeps 3 of the 4 dice (`BotHoldMasks.stickyHoldFace(..., count = 3)`) to roll a pair for
    `25` instead of settling for low `3oK`/`4oK` points.
  - In `COMEBACK_SWING`, avoids locking or holding an unwinnable low quad when even the maximum
    score reachable from keeping those 4 dice leaves `pointsNeededToTieTarget` unreachable—splitting
    the quad to 3 dice (`ComebackSwing`) when `Full House` is open and keeps the target reachable
    (`25 + maxRemainingGainExcluding({FULL_HOUSE}) >= needed`).
  - When holding an unimprovable 4-of-a-kind plus a `6` kicker with `Yahtzee`, matching Upper, and
    `Full House` all closed, commits `Four of a Kind` immediately via
    `AdvancedHoldOutcome.ScoreImmediate` instead of discarding the `6` or falling through; when only
    `Three of a Kind` applies, commits `3`s–`5`s quads immediately (and falls through on Roll 1 for
    weak `1`s/`2`s quads when high-value boxes remain open, committing on Roll 2 or when no high
    boxes remain).
- **`Three of a Kind` kicker holds**:
  - When only `Three of a Kind` applies (matching Upper, `Full House`, and `Yahtzee` closed, and
    either `Four of a Kind` is closed or the triple is `1`s/`2`s), holds **all** qualifying kickers
    (`6` on Roll 1; `5` or `6` on Roll 2) alongside the triple (`BoostKickers`). When both kickers
    qualify, commits `Three of a Kind` immediately via `ScoreImmediate` (except on Roll 1 for weak
    `1`s/`2`s triples with `6-6` kickers when `Sixes` or `Four of a Kind` is open, where it pivots
    to the pair of `6`s, and with `COMEBACK_SWING` target guards).
- **`Chance` Roll 1 discipline & `2-die` straight seeds**:
  - In fallback, when `Chance` is open on Roll 1 (outside `PROTECT_LEAD`) alongside
    `Four of a Kind`, `Full House`, or `Yahtzee`, holds only `6`s rather than locking mixed
    `5`s+`6`s into `Chance`; on Roll 2 or `PROTECT_LEAD` keeps `>= 4`, otherwise `>= 5`.
  - When only straight boxes remain applicable in fallback, keeps a tight `2-die` straight seed
    (`findBestStraightWindow(minDistinct = 2, maxSpan = 2)` over `3..5`, `2..4`, `4..6`, `1..3`),
    ranking interior adjacent pairs (`2-3`, `3-4`, `4-5`) above 2-way interior seeds (`2-4`, `3-5`),
    which in turn outrank 1-way end-caps (`1-2`, `1-3`, `4-6`, `5-6`); when only straight scoring
    applies, `BotDecisionAnnotator` tags straight-only `[5, 6]` seeds as `ChaseStraight`.
- **Round 13 exact `finalTurnChanceMask` (and dedicated final-turn holds)**:
  - On Round 13 (`isFinalTurn`), runs dedicated single-category logic for every category:
    - `finalTurnFourOfAKindMask` guards quads by target feasibility (`4 * face + 6 >= needed`) so
      unwinnable low quads drop down to high singles/rerolls, and commits immediately when a
      feasible quad holds an EV-dominant kicker (`>= 5` on Roll 1, `>= 4` on Roll 2) and already
      meets any `COMEBACK_SWING` target.
    - `finalTurnThreeOfAKindMask` boosts all qualifying kickers (`>= 6` when
      `3 * face + 11 < needed`, `>= 4` on Roll 2 without a comeback target, else `>= 5`), committing
      immediately when all 5 dice qualify and meet target—or unholding only the minimum lowest `< 6`
      kicker(s) needed so `sumHeld + 6 * unheldCount >= needed`.
    - `finalTurnChanceMask`, when `COMEBACK_SWING` needs `26..30`, keeps every `6` plus at most
      `30 - needed` `5`s via `BotHoldMasks.stickyHoldMask` so the remaining unheld dice can still
      sum to `needed` (for example, needing `27` on `5-5-5-5-6` keeps three `5`s + the `6` and
      rerolls one `5`). Otherwise keeps `>= 5` on Roll 1 or when needing `>= 24`, else `>= 4`; if
      all 5 dice meet `minKeep` (without being all `6`s), rerolls a single lowest die (preferring an
      unheld die, right-to-left), and then whenever `needed != null` runs a reachability loop
      unholding the lowest held die(s) until `sumHeld + 6 * unheldCount >= needed` (so Roll 2
      `4-4-4-4-1` or `4-4-4-4-4` needing `23` keeps `4-4-4` and rerolls 2 dice).

### Sticky Holds (`Sticky`, `LeftToRight`, `UnholdFirst`)

Like Beginner and Intermediate, Advanced builds every subset hold mask through `BotHoldMasks`,
preserving already-held indices left-to-right before filling unheld slots left-to-right, and
`BotTurnRunner` animates all unholds before holds (`UnholdFirst`).

## Pillar 2: Breaking Made Full Houses (`BreakFullHouse`, `CalculatedBreak`)

Unlike Intermediate—which only refuses a made `Full House (25)` in a narrow 2-box `Yahtzee` comeback
spot—Advanced actively breaks made Full Houses whenever holding the 3 matching triple dice yields
stronger expected value or is needed to climb the scoreboard
(`AdvancedScoringPolicy.shouldBreakFullHouse`):

| Context          | Roll   | Triple Face  | Condition to Break Made `Full House (25)`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| ---------------- | ------ | ------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `PROTECT_LEAD`   | Any    | Any          | **Never breaks** — always banks the guaranteed `25`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| `COMEBACK_SWING` | 1 or 2 | `1`s–`6`s    | `pointsNeededToTieTarget > 25`, banking `25` still leaves `projectTypicalFinish(cardAfterFullHouse) < targetScore`, **and** a live higher-upside box (`> 25` from the triple: `Yahtzee 50`, `4oK` for `5`s/`6`s, or matching Upper via realistic `4×`—allowing `5×` only when banking `25` + `4×` cannot reach `needed`) satisfies the non-mandatory-leg theorem (reaches `needed` **without** `Full House (25)` while banking `25` cannot reach `needed` without that box). Otherwise falls through monotonically to the `NEUTRAL` rules below (allowing EV-positive `5`s/`6`s breaks in Rounds 9–10 when `turnsRemaining >= 4`, while returning `false` in Rounds 11–13 to preserve mandatory-leg protections) |
| `NEUTRAL`        | 1      | `5`s or `6`s | `turnsRemaining >= 4` (Rounds 1–10) **and** any of: (a) matching Upper open & `bonusAlive`; (b) `6`s with `Sixes` open & (`4oK` or `Yahtzee` open); or (c) `6`s with `4oK` & `Yahtzee` open                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| `NEUTRAL`        | 2      | `6`s only    | `turnsRemaining >= 4`, `Sixes` open, `bonusAlive`, **and** (`pace.parDelta < 0`, **or** `BONUS_MINDED`, **or** `AGGRESSIVE` with both `Four of a Kind` & `Yahtzee` open)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| `NEUTRAL`        | 1 or 2 | `1`s–`4`s    | **Never breaks** in normal play                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |

- Whenever `shouldBreakFullHouse` triggers, `earlyStop` declines `Full House (25)` and
  `AdvancedHoldPolicy` holds the 3 matching triple dice (`context.dice.map { it == tripleFace }`)
  with `BotHoldReason.BREAK_FULL_HOUSE`, emitting `BotIntent.BreakFullHouse(tripleFace)` at
  `BotDecisionPacing.HIGH` (`+400 ms`).

## Pillar 3: Dropping Dead Low Pairs (`RerollAllWeakPairs`)

When `Full House` is already closed, clinging to a weak low pair on Roll 1 wastes a full turn
chasing low-ceiling scores. On Roll 1 (outside `PROTECT_LEAD`, with an unheld pair) when
`Full House` is closed, Advanced treats `1`s, `2`s (subject to the bonus exceptions below), and
closed-`Threes` `3`s as dead low pairs:

1. Pivots to any 3-straight draw (`3..5`, `2..4`, `4..6`, `1..3`) if present;
2. Else holds an open `6` or `5` single (tagged `ChaseUpperBonus` when `bonusAlive`);
3. Else tosses all 5 dice (`YahtzeeRules.INITIAL_HELD`, `RerollAll`) whenever at least one
   high-value box remains open (`HIGH_VALUE_REROLL_BOXES`: `Fours`, `Fives`, `Sixes`,
   `Small Straight`, `Large Straight`, `Four of a Kind`).

- **Upper Bonus low-pair protections**: A low pair is **never** tossed (or dropped in
  `PreferHighSingles`) when it immediately clinches the `+35` Upper Bonus (`pairClinchesBonus`),
  when `Ones` is the sole open upper box while `bonusAlive` (`keepLastOpenOnesForBonus`), or for an
  open `Twos` pair once `Fours`, `Fives`, and `Sixes` are all filled while `bonusAlive`
  (`keepOpenTwosForBonus`)—keeping clinching pairs and last-open `Ones` tagged `ChaseUpperBonus`.

## Pillar 4: Clinical Roll 3 Valuation, Upper Bonus & `Chance` (`ClinicalRoll3AndBonus`)

On Roll 3, `AdvancedScoringPolicy.chooseCategory` replaces Intermediate's raw-point `GreedyRoll3`
heuristic with full opportunity-cost utility
(`points - scaledReservation + bonusAndModeAdjustments`):

### Opportunity-Cost Reservation Costs (`baseReservationCost`)

Every open category carries an expected-value reservation cost so Advanced avoids burning prime
boxes for weak totals:

| Category           | Base Cost                  | Notes                                                                                                                       |
| ------------------ | -------------------------- | --------------------------------------------------------------------------------------------------------------------------- |
| `Ones` / `Twos`    | `2.2` / `5.2`              | Cheap early/mid-game dump valves                                                                                            |
| `Threes` / `Fours` | `8.5` / `11.5`             | Moderate upper reservation                                                                                                  |
| `Fives` / `Sixes`  | `14.5` / `17.5`            | Protects prime upper boxes from weak 1-die/2-die scores                                                                     |
| `Three of a Kind`  | `18.5`                     | High raw-point box                                                                                                          |
| `Four of a Kind`   | `13.0`                     | Balanced lower-section upside                                                                                               |
| `Full House`       | `15.5`                     | Preserved until naturally filled                                                                                            |
| `Small Straight`   | `20.5`                     | High-reliability `30`-point box                                                                                             |
| `Large Straight`   | `13.0`                     | Valuable `40`-point upside                                                                                                  |
| `Chance`           | `21.0`                     | Protected alongside the Round 1–10 `SafetyNet` ramp                                                                         |
| `Yahtzee`          | **`10.5` → `7.5` → `4.5`** | **Turn-scaled**: `10.5` (`>= 9` turns left, Rounds 1–5), `7.5` (`6–8` turns, Rounds 6–8), `4.5` (`<= 5` turns, Rounds 9–13) |

- **Late-game tapering (`lateReservationScale`)**: Reservation costs scale by `1.0×` for `4+` turns
  left, `0.70×` at `3` turns left, `0.45×` at `2` turns left, and `0.0×` on Round 13 (`1` turn
  left). In `PROTECT_LEAD`, reservation costs also scale by `PROTECT_LEAD_RESERVATION_SCALE = 0.70f`
  to prioritize guaranteed points over future upside.

### Par-Relative Upper Bonus Split (`upperBonusPaceAdjustment`)

Built on shared `UpperBonusPace` (`ParPlusTopTwoUpside`), Advanced values every open upper score
relative to `3×` par (`deltaFromPar = points - 3 * face`):

- **Clinch (`pace.wouldClinch`)**: Immediately adds `+35` (`ClinchUpperBonus`).
- **At or above par (`deltaFromPar >= 0`)**: Adds
  `(par * 0.28 + deltaFromPar * 1.75) * cushionScale * upperBonusWeight`
  (`UPPER_PAR_LOCK_VALUE = 0.28f`, `UPPER_PAR_SURPLUS_REWARD = 1.75f`). Once comfortably ahead of
  par (`pace.parDelta >= 8`), `cushionScale` drops from `1.0f` to `0.60f` so diminishing marginal
  cushion stops overriding strong `Four of a Kind` / `Three of a Kind` totals.
- **Below par (`deltaFromPar < 0`)**: Penalizes `deltaFromPar * 1.35 * deficitScale`
  (`UPPER_PAR_DEFICIT_PENALTY = 1.35f`). When existing surplus cleanly absorbs the deficit
  (`pace.parDelta + deltaFromPar >= 0`, such as taking `Twos = 4` after `4× Sixes`), `deficitScale`
  softens to `0.45f` (`UPPER_SURPLUS_ABSORBED_DEFICIT_SCALE`); otherwise it scales by
  `upperBonusWeight` for `3`s–`6`s and `1.0f` for `1`s–`2`s.
- **Behind-pace high upper nudge**: Adds `+3.0 * upperBonusWeight` (`BEHIND_PACE_HIGH_UPPER_NUDGE`)
  when `pace.parDelta < 0` and hitting `3×+` par in `Fours`, `Fives`, or `Sixes`.
- **Bonus-kill penalty**: Subtracts `-12.0 * upperBonusWeight` (`KILL_UPPER_BONUS_PENALTY`) when a
  score eliminates realistic reachability (`wouldKillRealisticBonus`).

### Smooth `Chance` `SafetyNet` Ramp Through Round 10

Advanced guards `Chance` through **Round 10** (`turnsRemaining > 3`,
`CHANCE_FREE_TURNS_REMAINING = 3`), three rounds deeper than Intermediate's Round 7 window, and
raises the voluntary spend floor:

- **Voluntary thresholds**: `23` for `BALANCED`/`BONUS_MINDED`, `24` for `AGGRESSIVE`, `21` for
  `CONSERVATIVE` (no extra penalty beyond `Chance`'s reservation cost at or above threshold).
- **All-other-zero bailout**: When every other open box scores `0` and `Chance >= 15`
  (`CHANCE_BAILOUT_MIN_POINTS = 15`), applies `+2.5` (`CHANCE_BAILOUT_NUDGE = 2.5f`) to rescue the
  roll.
- **Smooth linear penalty**: Otherwise subtracts `0.5 + 1.15 * deficit`
  (`CHANCE_SAFETY_NET_BASE_PENALTY = 0.5f`, `CHANCE_SAFETY_NET_PER_POINT_PENALTY = 1.15f`), where
  `deficit = (chanceVoluntaryThreshold - points).coerceAtLeast(1)`.
- **Closing rounds (Rounds 11–13)**: Drops the safety-net penalty (`turnsRemaining <= 3`).

### Ruthless `SmartDumps` & `ScratchZero` Boundary

- Because prime upper boxes (`11.5–17.5` plus par-deficit/bonus-kill penalties) and `Chance` (`21.0`
  plus the Round 1–10 safety-net ramp) carry explicit opportunity costs, Advanced proactively dumps
  weak rolls into `Ones`/`Twos`/`Threes` or strategically scratches `Yahtzee = 0` (`4.5–10.5` cost)
  rather than crippling `Sixes` or burning a weak `Chance`.
- In `COMEBACK_SWING` (`turnsRemaining >= 2`), subtracts `-25.0` (`COMEBACK_NEEDED_OUT_PENALTY`)
  from any `0` scratch that leaves `pointsNeededToTieTarget` mathematically unreachable on the
  remaining turns.
- **Telegraph boundary**: `classifyScoreReason` emits `BotIntent.SmartDump(category)` whenever
  Advanced deliberately passes up higher raw points (`chosenPoints == 0 && maxRawPoints > 0`, or a
  cheap low-upper dump in `Ones` `1..2`, `Twos` `1..4`, or `Threes == 3` with
  `chosenPoints < maxRawPoints`). Unavoidable all-zero rolls (`maxRawPoints == 0`) fall back to
  `BotIntent.ScratchZero(category)`.

## Pillar 5: No Roll 2 Good-Enough Stops (`SqueezeEveryRoll`)

Advanced completely removes Intermediate's `Roll2GoodEnoughStops` (`4oK >= 20`, `3oK >= 20`, or `3×`
of `4`s/`5`s/`6`s on Roll 2). On Roll 2, Advanced always squeezes Roll 3 for `4×`/`5×` upper totals,
stronger kickers, `Full House`, `Large Straight`, or `Yahtzee`, stopping early **only** on:

1. Open `Yahtzee (50)` or `Large Straight (40)`;
2. Round 13 (`isFinalTurn`) category-maximum scores, plus outright-pass or `FinalTurnTieAttitude`
   locks **only when `allOpponentsComplete`** (both `PROTECT_LEAD` and `COMEBACK_SWING`, with
   zero-risk tie upgrades for any open Upper count in `1..4`, any non-`1` quad + `1` kicker in
   `Four of a Kind`, and `5`s/`6`s quads + `1` kicker in `Three of a Kind` / `Chance`);
3. Made `Full House (25)` not broken by `CalculatedBreak`;
4. Made `Small Straight (30)` when `Large Straight` is closed or in `PROTECT_LEAD`;
5. Unimprovable / high five-of-a-kinds when `Yahtzee` is closed (`4`s/`5`s/`6`s matching upper, any
   upper `+35` clinch, matching upper with `Full House`/`4oK`/`3oK` closed, or five `6`s = `30` with
   `4oK`/`3oK`/`Chance` open);
6. Multi-turn late-game `PROTECT_LEAD` defensive high-floor stops (`!isFinalTurn`; Round 13 lock,
   tie, and first-mover decisions are governed exclusively by `finalTurnEarlyStop`,
   `chooseFinalTurnHold`, and the single-remaining-`Chance` guard below): any open Upper `+35`
   clinch takes priority over `Chance`/`3oK`/`4oK` (locking `4×+` clinches when `Yahtzee` is closed,
   rolling zero-risk `3+`-die clinches for free upgrades, and locking `< 3`-die clinches
   immediately), followed by `4oK >= 22` (`Yahtzee` closed, no bonus-alive matching `4`s–`6`s upper
   open), `3oK >= 25` (`4oK`/`Yahtzee` closed, no bonus-alive `5`s–`6`s upper open), or safe
   `Chance >= 21` for `CONSERVATIVE` / `>= 23` otherwise (preferring equal `Four of a Kind` with
   `Yahtzee` closed or equal `Three of a Kind` over burning `Chance` when no live `Yahtzee` quad
   chase exists);
7. Single-remaining-`Chance` all-`5`s/`6`s guard (unless `COMEBACK_SWING` still needs more points
   and at least one `5` can be rerolled); or
8. A type-safe `AdvancedHoldOutcome.ScoreImmediate` commit from `AdvancedHoldPolicy.chooseHold`
   (such as EV-dominant five `5`s or Roll 2 five `4`s for `4oK`/`3oK`, an unimprovable 4-of-a-kind +
   `6` kicker, high `Three of a Kind` with two qualifying kickers, or EV-dominant Round 13
   `4oK`/`3oK`/`Chance` hands).

## Multiplayer Scoreboard Awareness (`LateGame`, `ReuseIntermediate`)

Advanced reuses the shared `BotScoreboardAnalyzer` via `BotScoreboardConfig` (`LateGame`,
`BothWays`, `Realistic`):

- **Shared projection & targeting engine**: Activates in the final 4–5 rounds (`4` for
  `BALANCED`/`BONUS_MINDED`, `5` for `AGGRESSIVE`/`CONSERVATIVE`), projects typical finishes (with
  the smooth piecewise-linear Upper Bonus ramp) and damped multi-turn upside ceilings, targets the
  highest realistically reachable rank ahead (`COMEBACK_SWING`), enforces the live-challenger guard
  for `PROTECT_LEAD` (`BASE_PROTECT_LEAD_MARGIN = 15`), and applies the Round 13
  `allOpponentsComplete` first-mover guard and `FinalTurnTieAttitude`. See
  [bot-intermediate.md](bot-intermediate.md#multiplayer-scoreboard-awareness-lategame-bothways-realistic)
  for full projection formulas.
- **Advanced late-game upgrades**: Layers arbitrary-face comeback `BreakFullHouse` (`1`s–`6`s),
  comeback `Two Pair` and weak-pair splits, exact `26..30` `finalTurnChanceMask` hold math, and
  bonus-preserving `PROTECT_LEAD` early-stop guards on top of the shared scoreboard signals.

## Hidden Risk Temperaments (`ReuseIntermediate`, `PerGamePersisted`)

Advanced shares the same 4-value `BotTemperament` enum as Intermediate, mapped to Advanced-tuned
parameters via `AdvancedTemperamentProfile.forAdvanced(temperament)` (implementing
`BotScoreboardConfig`):

| Temperament    | Late-Game Window | Margin Bias (Comeback / Protect) | `Chance` Voluntary Min | Upper Weight | Roll 2 `BreakFullHouse` (`6-6-6-x-x`, `Sixes` open & `bonusAlive`) | Final-Turn Tie Attitude                                                      |
| -------------- | ---------------- | -------------------------------- | ---------------------- | ------------ | ------------------------------------------------------------------ | ---------------------------------------------------------------------------- |
| `BALANCED`     | Final 4 turns    | `0` / `0`                        | `23`                   | `1.15×`      | When behind pace (`parDelta < 0`)                                  | Locks in ties unless a safe/high-odds upgrade is immediately available       |
| `AGGRESSIVE`   | Final 5 turns    | `+3` / `-4`                      | `24`                   | `1.15×`      | When behind pace **or** both `4oK` and `Yahtzee` are open          | Swings for outright `+1` wins on final-turn ties whenever an upgrade is open |
| `CONSERVATIVE` | Final 5 turns    | `-2` / `+5`                      | `21`                   | `1.15×`      | When behind pace (`parDelta < 0`)                                  | Locks in guaranteed final-turn ties                                          |
| `BONUS_MINDED` | Final 4 turns    | `0` / `0`                        | `23`                   | `1.40×`      | Always (`isBonusMinded`, `upperBonusWeight > 1.2×`)                | Locks in ties unless a safe/high-odds upgrade is immediately available       |

- **Hidden & persisted via `BotProfile.Temperament`**:
  - `BotProfile.Temperament(temperament)` is shared across both `INTERMEDIATE` and `ADVANCED` seats
    and remains invisible in Setup and Game UI.
  - On each new game and `Play Again`, `BotStrategies.assignProfiles` delegates to
    `BotTemperament.assignForPlayers` independently per temperament-backed tier (`INTERMEDIATE` and
    `ADVANCED`), dealing unique temperaments without replacement within each tier (wrapping from a
    fresh shuffled deck if more than 4 seats of a tier sit at the same table).
  - Stored in `:app`'s `GameSession.botProfiles` via `BotStrategies.encodeProfile` /
    `BotStrategies.decodeProfile` and serialized under the JSON key `"bot_profiles"` in
    `GameStateCodec` (`@SerialName("bot_profiles") val botProfiles`), keeping `:engine` untouched.

## Telegraph Commentary & Suspense Pacing (`AddBreakFullHouseCue`, `HandPriority`, `EnrichedSuspense`)

Advanced builds directly on `BotStatusCard` (`TonalCard`), `CuratedBotIntentFormatter` (20 phrases
per situation with no immediate back-to-back repeats), `KeepDuringRoll`, `BorderTrace` /
`SurfaceSweep`, and Settings toggles (**Settings → Bots → Bot Commentary / Animate Bot Turns** and
**Settings → Appearance → Dice Animation / Turn Transition Animation / Bot Thinking Animation**).

### New `BreakFullHouse` Cue & 18 Inherited Cues (19 Total `BotIntent` Cues)

Advanced adds **1 veteran-signature cue** (`BotIntent.BreakFullHouse(face)`, 20 curated phrases in
`BotIntentPhrases`) on top of all **18 inherited cues** (the 13 base cues from
`BotDecisionAnnotator`—including `BoostKickers`, actively triggered by Advanced's `Three of a Kind`
kicker holds and 5-of-a-kind splits—plus Intermediate's 5 strategic cues: `ChaseUpperBonus`,
`ClinchUpperBonus`, `SmartDump`, `ComebackSwing`, and `ProtectLead`):

| `BotIntent`            | Trigger                                                                 | Placeholders                               | Pacing / Extra Delay | Example Phrases                                                                          |
| ---------------------- | ----------------------------------------------------------------------- | ------------------------------------------ | -------------------- | ---------------------------------------------------------------------------------------- |
| `BreakFullHouse(face)` | Intentionally breaking a made open `Full House (25)` to hold the triple | `{face}` (`Ones`–`Sixes`, in `8/20` lines) | `HIGH` (`+400 ms`)   | `"Breaking Full House!"`, `"Passing on 25 for Sixes"`, `"Holding Fives over Full House"` |

### `HandPriority` Precedence & Suspense Pacing (`BeforeOnly`, `KeepSnappy`)

Implemented once in shared `BotEnrichedAnnotator` for both Intermediate and Advanced:

- **Holding precedence**:
  1. `BreakFullHouse(face)` (`HIGH`, `+400 ms`) always takes top priority whenever `CalculatedBreak`
     breaks a made Full House—even during `COMEBACK_SWING`—so the bold break is unmistakably
     telegraphed.
  2. High-drama hand chases—`ChaseYahtzee` (`HIGH`/`PEAK`), `ChaseLargeStraight` (`HIGH`/`PEAK`),
     and 1-die-away `ChaseFullHouse` (`pacing >= MODERATE`)—stay on top of `ComebackSwing`,
     `ChaseUpperBonus`, and `ProtectLead`.
  3. `ComebackSwing` (`MODERATE` `+250 ms` on Roll 1→2; `HIGH` `+400 ms` on Roll 2→3),
     `ChaseUpperBonus` (`ROUTINE`), and `ProtectLead` (`ROUTINE`, only when `targetHeld.any { it }`)
     layer over ordinary holds.
- **Scoring precedence**: `ScoreYahtzee` (`PEAK` `+600 ms`) → `ScoreLargeStraight` (`HIGH`
  `+400 ms`) → `ClinchUpperBonus` (`HIGH` `+400 ms`) → `ScoreFullHouse` (`MODERATE` `+250 ms`) →
  `SmartDump` (`HIGH` `+400 ms` on `Yahtzee`/`Large Straight`, `MODERATE` `+250 ms` otherwise) →
  `ProtectLead` (`MODERATE` `+250 ms`) → `BotDecisionAnnotator.annotateScore` (`ScratchZero` or
  routine `intent = null`).
- **Placement (`BeforeOnly`) & Animation-off (`KeepSnappy`)**: Suspense beats run right before
  rolling (`HoldAndRoll`) or right before committing (`Score`), and drop to `0 ms` whenever
  `AppSettings.rollAnimationEnabled == false`.

## Calibrated Monte Carlo Benchmarks

Measured via `BotBenchmarkTest` (`:bot`) under standard 13-category Yahtzee rules (with `+35` Upper
Bonus at `63+` and no `+100` Yahtzee bonuses / Joker rules, where the exact mathematical 13-box
optimum is `245.87`).

### Solo Benchmarks (`2,000` Games per Strategy, `Random(2026)`)

| Strategy                  | Avg Grand Total | vs. Intermediate (`BALANCED`) | Upper Bonus (`+35`) Rate | Avg `Chance` | Avg Zeroes | `BreakFullHouse` Triggers |
| ------------------------- | --------------- | ----------------------------- | ------------------------ | ------------ | ---------- | ------------------------- |
| `Monkey`                  | `97.2`          | `-104.9`                      | `0.0%`                   | `17.4`       | `—`        | `0`                       |
| `Beginner`                | `165.1`         | `-37.0`                       | `0.3%`                   | `17.8`       | `2.02`     | `0`                       |
| `Intermediate (BALANCED)` | `202.1`         | `—`                           | `4.5%`                   | `21.7`       | `1.47`     | `0`                       |
| `Advanced (BALANCED)`     | **`232.0`**     | **`+29.9`**                   | **`53.1%`**              | `21.5`       | `1.72`     | `131`                     |
| `Advanced (AGGRESSIVE)`   | **`231.7`**     | **`+29.7`**                   | **`54.8%`**              | `21.5`       | `1.76`     | `209`                     |
| `Advanced (CONSERVATIVE)` | **`231.4`**     | **`+29.3`**                   | **`53.4%`**              | `21.2`       | `1.77`     | `105`                     |
| `Advanced (BONUS_MINDED)` | **`231.9`**     | **`+29.8`**                   | **`56.8%`**              | `21.4`       | `1.78`     | `233`                     |

- Every Advanced temperament decisively outscores Intermediate (`202.1`) by `+29.3` to `+29.9`
  points, stays tightly clustered within `0.6` points of `BALANCED`, earns the `+35` Upper Bonus in
  over half of all games (`53.1%–56.8%` vs. Intermediate's `4.5%`), and fires `BreakFullHouse`
  naturally (`105–233` triggers per `2,000` solo games).
- Notice Advanced's higher average zero count (`1.72–1.78` vs. Intermediate's `1.47`): that reflects
  ruthless `SmartDumps`—deliberately sacrificing `Yahtzee = 0` or a cheap upper box to protect high
  upper boxes (`+35` bonus) and `Chance`.
- Sitting cleanly at `~231.4–232.0` delivers crisp, well-spaced progression across the entire 5-tier
  ladder: `97 → 165 (+68) → 202 (+37) → 232 (+30) → 245.5 (+13.5)` (see
  [bot-expert.md](bot-expert.md#verified-benchmarks) for **Expert** solo and multiplayer
  benchmarks).

### Multiplayer Head-to-Head Matchups

| Format                                                      | Sample Size    | Seed           | Result                                                         |
| ----------------------------------------------------------- | -------------- | -------------- | -------------------------------------------------------------- |
| 2-Player (`1 Advanced` vs. `1 Intermediate`, alt. 1st turn) | `1,500` games  | `Random(5050)` | **70.9%** Advanced win rate (`1,063/1,500`, `15` ties)         |
| 4-Player 2v2 (`2 Advanced` vs. `2 Intermediate`)            | `1,000` tables | `Random(9090)` | **74.6%** Advanced 1st-place (or tied 1st-place) (`746/1,000`) |

## Tier Routing

All five tiers appear on the Setup screen via `BotTierPresentation` with their finalized subtitles.
In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy` _(unified singleton; no `BotProfile`)_
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(configured with optional
  `BotProfile.Temperament`; see [bot-intermediate.md](bot-intermediate.md))_
- `BotIntelligence.ADVANCED` → `AdvancedBotStrategy` _(configured with optional
  `BotProfile.Temperament`)_
- `BotIntelligence.EXPERT` → `ExpertBotStrategy` _(unified optimal AI singleton; no `BotProfile`;
  see [bot-expert.md](bot-expert.md))_
