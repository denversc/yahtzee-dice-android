# Intermediate Bot Intelligence

This document describes the behavior and recorded design decisions for the **Intermediate** bot
intelligence tier (`BotIntelligence.INTERMEDIATE`), implemented in `IntermediateBotStrategy` (`:bot`
subproject).

## Overview & 5-Tier Bot Intelligence Ladder (`FiveTiers`)

Yahtzee rules in this app use standard 13-category scoring with the `+35` Upper Bonus at `63+`
(without `+100` Yahtzee Bonus or Joker rules). **Intermediate** is Tier 3 of the 5-tier bot
intelligence ladder:

| Tier | Name             | Setup Subtitle                             | Target Avg Score      | Play-Style Identity                                                                                                                          | Implementation Approach                                                               |
| ---- | ---------------- | ------------------------------------------ | --------------------- | -------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| 1    | **Monkey**       | `"Rolls and picks randomly"`               | `~80–90`              | Pure random holds and category picks                                                                                                         | Implemented (`MonkeyBotStrategy`)                                                     |
| 2    | **Beginner**     | `"Chases patterns with playful quirks"`    | `~170–180`            | Casual one-turn-at-a-time player; ignores Upper Bonus, `Chance` safety net, gapped straights, and scoreboard                                 | Implemented (`BeginnerBotStrategy`; see [bot-beginner.md](bot-beginner.md))           |
| 3    | **Intermediate** | `"Protects key boxes and plays the score"` | `~195–210` (`Solid`)  | Smart regular player: tracks the `+35` Upper Bonus, protects `Chance`, spots gapped straights, makes smart Roll 3 dumps, and plays the score | Implemented (`IntermediateBotStrategy`, pure logic)                                   |
| 4    | **Advanced**     | `"Weighs sharp odds and bold tradeoffs"`   | `~220–235` (`Strong`) | Seasoned tabletop veteran: sharper odds weighing across every turn, bolder plays (e.g., breaking made Full Houses), deeper tradeoffs         | Future (pure logic; routes to `MonkeyBotStrategy` via `KeepMonkey` until implemented) |
| 5    | **Expert**       | `"Wields AI to dominate the board"`        | `~245–254`            | Full 13-round mastery                                                                                                                        | Future (trained on-device AI model; routes to `MonkeyBotStrategy` via `KeepMonkey`)   |

### Design Philosophy

- **Target strength (`Solid`, `~195–210` avg)**: Clearly stronger than Beginner (`~170–180`), yet
  rewarding and beatable by experienced human players. Monte Carlo benchmarks in `BotBenchmarkTest`
  verify that all four hidden temperaments land cleanly in the `Solid` single-player band and
  visibly improve late-game rank finishes across 2–6 player tables.
- **Full-game awareness**: Unlike Beginner's greedy single-turn play, Intermediate tracks pace
  toward the `+35` Upper Bonus, preserves `Chance` as an early/mid-game bailout, avoids
  self-inflicted Roll 3 damage, and adapts its risk appetite to multiplayer standings late in the
  game.
- **Reproducibility**: Given the same `(state, temperament, random)` seed,
  `IntermediateBotStrategy.decide` is reproducible, using `random` only for light equal-call tie
  variety so multi-bot games feel distinct without drifting outside the `Solid` strength band.

## Decision Flow

On each decision step (`rollCount` in `1..3`):

1. **Turn Context & Strategic Assessment**: Validates `BotTurnContext`, evaluates Upper Bonus pace
   and reachability (`PaceAware`), and—during Rounds 9–13—evaluates the multiplayer scoreboard mode
   (`LateGame` `BothWays` `Realistic`).
2. **Roll 3**: Always commits a score using Upper Bonus priorities, `Chance` `SafetyNet` discipline,
   `SmartDumps` opportunity-cost checks, and `LateGame` mode adjustments.
3. **Rolls 1 & 2 — Early Stopping**: Commits immediately on completed hands that should not be
   risked (accounting for defensive `ProtectLead` banking, `ComebackSwing` upside chasing, and
   `TemperamentBased` final-turn tie logic).
4. **Rolls 1 & 2 — Die Holding**: Evaluates Beginner's core patterns alongside `GappedStraights`,
   `PreferHighSingles`, `UpperOverTwoPair`, `PaceAware` upper nudges, and `LateGame` risk overrides,
   building hold masks via `BotHoldMasks` (`Sticky`).
5. **Enriched Annotation**: Attaches `BotDecisionPacing` (`EnrichedSuspense`) and semantic
   `BotIntent` (`Enriched` Telegraph with `HandPriority`) for `BotTurnRunner` and `BotStatusCard`.

## Upper Bonus Strategy (`PaceAware`)

Intermediate tracks both **par** (`3×` each face sums to `63`: `3 + 6 + 9 + 12 + 15 + 18 = 63`) and
whether `63` remains **reachable** from the remaining open upper categories:

- **While the bonus is alive and not yet clinched (`upperSubtotal < 63`)**:
  - Prefers banking `3+` of `4`s, `5`s, or `6`s in their Upper Section box (`Fours`, `Fives`,
    `Sixes`) over `Three of a Kind` or `Chance`.
  - When behind pace, nudges Roll 1–2 holds toward open high upper faces (`5`s and `6`s) and avoids
    damaging low scores or zeroes in `Fours`, `Fives`, or `Sixes`.
  - Emits `BotIntent.ChaseUpperBonus` when holding dice specifically to push toward `+35`, and
    `BotIntent.ClinchUpperBonus` when committing the box that crosses `63+`.
- **Once clinched (`>= 63`) or unreachable**:
  - Drops special Upper Bonus weighting and optimizes straightforwardly for total score (or target
    rank in `LateGame`).
  - Restores `Ones` and `Twos` as cheap dump/scratch targets without upper-pace penalty.

## `Chance` Discipline (`SafetyNet`)

Unlike Beginner—which spends `Chance` whenever it has the highest immediate sum—Intermediate treats
`Chance` as a mid-game safety net:

- **Early & mid-game**: Avoids burning `Chance` on mediocre totals (roughly `< 22`) whenever another
  sensible open box or a cheap low-upper dump (`Ones`/`Twos`) is available.
- **Bailout rule**: Spends `Chance` early only for a genuinely strong sum (`22+`) with no better
  open box, or to rescue a decent junk roll (`~15+`) when every other open box would score `0`.
- **Closing turns**: Uses `Chance` freely in the final few turns (and proactively when locking down
  a late-game lead).

## Smarter Holding Patterns (Rolls 1 & 2)

Intermediate builds on Beginner's standard hold patterns (`Multiples`, `Two Pair` → `Full House`,
and consecutive `3`- and `4`-die straights) and adds three focused tabletop upgrades:

- **`GappedStraights`**: Recognizes inside 4-die straight draws (`1-2-4-5`, `2-3-5-6`, `1-3-4-5`,
  `2-4-5-6`) whenever `Small Straight` or `Large Straight` is still open.
- **`PreferHighSingles`**: Drops weak pairs of `1`s or `2`s when an open-ended 3-die straight draw
  (`2-3-4` or `3-4-5`) or an open `6` (especially while chasing the Upper Bonus) offers stronger
  upside.
- **`UpperOverTwoPair`**: On Roll 1 Two Pair (e.g., `6-6-2-2-4`), prefers keeping only the high open
  upper pair (`6-6` or `5-5`) over chasing `Full House` when that upper box is needed for the `+35`
  Upper Bonus.

### Sticky Holds (`Sticky`, `LeftToRight`, `UnholdFirst`)

Intermediate inherits Beginner's `Sticky` hold-mask behavior through `BotHoldMasks`:

- When keeping a subset of matching dice (straight runs, 3 of 4 matching dice for `Full House`, or
  partial 5-of-a-kind holds), already-held indices in `state.held` are preserved left-to-right
  before selecting unheld dice left-to-right.
- Equivalent pair choices respect already-held dice so dice never shuffle pointlessly between rolls.
- `BotTurnRunner` animates all unholds left-to-right first, then all holds left-to-right
  (`UnholdFirst`), preventing all 5 dice from ever appearing held simultaneously.

### Why `BreakFullHouse` Is Deferred to `Advanced`

Breaking a completed `Full House` (such as holding `6-6-6` from `6-6-6-2-2` to hunt
`Four of a Kind`, `Yahtzee`, or a massive `Sixes` total) is intentionally **excluded** from
Intermediate. Keeping made Full Houses intact preserves a crisp, intuitive strategic boundary below
**Advanced** (`~220–235` `Strong`), where sharper odds calculations and bolder tradeoffs live.

## Ugly Roll 3 Handling (`SmartDumps`)

On a busted Roll 3 where every positive option is weak, Intermediate evaluates the **opportunity
cost** of burning a prime open box rather than blindly taking the highest non-zero score:

- **Protects prime boxes**: Refuses to ruin open `Fours`, `Fives`, or `Sixes` while the Upper Bonus
  is still alive—or waste `Chance` on a poor sum—just to collect a tiny score (such as a single `6`
  in `Sixes`).
- **Cheap dumps first**: Prefers parking ugly rolls in cheap low-upper boxes (`Ones` or `Twos`) when
  open.
- **Strategic `0` scratches**: When no cheap dump is open and every positive option damages a prime
  box or kills an achievable Upper Bonus, Intermediate deliberately scratches a low-odds longshot
  (`Yahtzee` or `Large Straight`) for `0` instead.
- **Post-bonus cleanup**: Once the Upper Bonus is clinched (`>= 63`) or unreachable, `Ones` and
  `Twos` become low-cost dump/scratch targets again.

Deliberate damage-control dumps and strategic scratches emit `BotIntent.SmartDump(category)` so the
player can see the tactical intent behind the move.

## Multiplayer Scoreboard Awareness (`LateGame`, `BothWays`, `Realistic`)

### Activation Window (`LateGame`)

- **Rounds 1–8**: Plays standard smart Intermediate Yahtzee focused on long-term personal score.
- **Rounds 9–13**: Activates scoreboard-aware risk adjustments, sharpening progressively in the
  final 1–3 rounds (Rounds 11–13).

### Opponent Finish Projections (`Realistic`)

To compare standings accurately even mid-round (when players have taken different numbers of turns),
Intermediate projects every opponent's realistic finish:

- **Finished opponents**: Uses their exact locked final score.
- **Opponents with turns remaining**: Projects
  `currentScore + typicalOpenBoxPoints + projectedUpperBonus`, naturally accounting for turn order
  and valuable remaining open boxes (such as `Chance`, `Sixes`, and `Full House`).

### Rank-Ladder Targeting

Intermediate estimates its own realistic strong-finish ceiling from its remaining open boxes and
targets the **highest rank that is realistically reachable** rather than blindly chasing 1st place:

- For example, if the bot is in 6th place and 1st–4th are projected beyond its realistic upside
  ceiling while 5th is catchable, it targets **5th** (climbing 6th → 5th) instead of throwing away
  5th on an impossible mirage.

### Mode Selection (`BothWays` & Stranded/Solo Fallback)

| Scoreboard Situation                                                          | Mode                          | Strategic Adjustment                                                                                                                      |
| ----------------------------------------------------------------------------- | ----------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| Trailing a reachable target rank where safe play falls short                  | **Comeback / Swing**          | Takes higher-upside risks: chases `Yahtzee`, `Large Straight`, `Four of a Kind`, or big upper totals instead of banking losing safe hands |
| Ahead late in the game with a challenger close enough to pass                 | **Defensive / Protect**       | Banks guaranteed points (`Small Straight` `30`, solid `Full House`, safe `Chance`, sure upper totals) to lock down the rank               |
| Solo game, or unable to catch anyone ahead _and_ safe from challengers behind | **Neutral / Stranded / Solo** | Reverts to normal smart Intermediate Yahtzee optimizing purely for maximum personal score                                                 |

### Final-Turn Exact Tie Attitude (`TemperamentBased`)

When a final-turn decision offers a guaranteed exact tie with a target opponent versus rolling or
switching to swing for a `+1` outright win, Intermediate consults its hidden temperament:

- **`CONSERVATIVE`**: Locks in the guaranteed shared tie.
- **`AGGRESSIVE`**: Swings to win outright (`+1`) whenever a realistic upgrade box is open.
- **`BALANCED` / `BONUS_MINDED`**: Locks in the tie unless a high-probability upgrade is immediately
  available (such as rolling 1 die on a `Small Straight` for `Large Straight`).

## Hidden Risk Temperaments (`Temperaments`, `PerGamePersisted`)

To keep multi-bot Intermediate tables varied without altering the `Solid` strength band, each
Intermediate seat receives one of four subtle hidden temperaments (`IntermediateTemperament`):

| Temperament    | Play-Style Tilt                                                                                                            |
| -------------- | -------------------------------------------------------------------------------------------------------------------------- |
| `BALANCED`     | Standard Intermediate thresholds; locks in final-turn ties unless a high-probability upgrade is immediately available      |
| `AGGRESSIVE`   | Enters Comeback / Swing mode slightly earlier and swings for outright `+1` wins on final-turn ties when an upgrade is open |
| `CONSERVATIVE` | Enters Defensive / Protect mode slightly earlier and locks in guaranteed final-turn ties                                   |
| `BONUS_MINDED` | Leans slightly harder into securing the `+35` Upper Bonus; shares `BALANCED`'s final-turn tie attitude                     |

- **Light equal-call tie variety**: Uses `random` to add subtle variety on close equal-call choices
  while keeping all four temperaments squarely inside the `~195–210` `Solid` band.
- **Hidden & persisted via `BotProfile.Intermediate`**:
  - Temperaments remain invisible in Setup and Game UI (zero clutter).
  - On each new game and `Play Again`, `BotStrategies.assignProfiles` deals unique temperaments
    without replacement across Intermediate seats (wrapping cleanly if more than 4 Intermediate bots
    sit at the same table).
  - Persisted via `BotStrategies.encodeProfile` / `BotStrategies.decodeProfile` inside `:app`'s
    existing `GameSession` JSON field (`bot_personalities`, via `GameStateCodec`)—requiring zero
    persistence schema changes and keeping `:engine` untouched.

## Telegraph Commentary & Suspense Pacing (`Enriched`, `HandPriority`, `EnrichedSuspense`)

Intermediate builds directly on Beginner's `BotStatusCard` (`TonalCard`),
`CuratedBotIntentFormatter` (20 phrases per situation with no immediate back-to-back repeats),
`KeepDuringRoll` persistence across tumbles, `BorderTrace` / `SurfaceSweep` turn visuals, and
Settings toggles (**Settings → Bots → Bot Commentary** and **Settings → Appearance → Dice Animation
/ Bot Thinking Animation**).

### `Enriched` Telegraph Situations (5 New Cues, 100 Curated Phrases)

Intermediate reuses all 13 Beginner `BotIntent` cues and adds **5 Intermediate-specific situations**
(20 single-line phrases each in `BotIntentPhrases`, written to remain accurate for any board state
or rank battle):

| `BotIntent`        | Trigger                                                                               | Placeholders              | Example Phrases                                                                  |
| ------------------ | ------------------------------------------------------------------------------------- | ------------------------- | -------------------------------------------------------------------------------- |
| `ChaseUpperBonus`  | Holding dice specifically to push toward the `+35` Upper Bonus                        | `{face}` (`Ones`–`Sixes`) | `"Hunting Sixes for +35"`, `"Eyes on the +35 bonus"`, `"Stacking Fives for +35"` |
| `ClinchUpperBonus` | Scoring a box that pushes Upper Subtotal to `63+` and locks in `+35`                  | _(none)_                  | `"Upper Bonus locked in!"`, `"Clinching the +35!"`, `"Hit 63—+35 bonus!"`        |
| `SmartDump`        | Deliberate cheap dump (`Ones`/`Twos`) or strategic `0` scratch to protect prime boxes | `{category}`              | `"Smart dump: Ones"`, `"Protecting prime boxes"`, `"Strategic sacrifice"`        |
| `ComebackSwing`    | High-upside `LateGame` swing when trailing a reachable rank                           | _(none)_                  | `"Going for the comeback!"`, `"Chasing the next spot"`, `"Swinging big!"`        |
| `ProtectLead`      | Defensive `LateGame` play locking in guaranteed points to defend a lead or rank       | _(none)_                  | `"Protecting the lead"`, `"Locking in sure points"`, `"Defending the spot"`      |

### `HandPriority` Precedence

When a `LateGame` scoreboard mode (`ComebackSwing` or `ProtectLead`) overlaps with a dramatic hand
or Upper Bonus cue, **hand and bonus cues take priority**:

- **Scoring**: Jackpots (`ScoreYahtzee`, `ScoreLargeStraight`, `ScoreFullHouse`) and
  `ClinchUpperBonus` always outrank `ProtectLead`; deliberate damage-control moves emit `SmartDump`
  rather than generic `ScratchZero`.
- **Rerolling**: High-drama hand chases (`ChaseYahtzee`, `ChaseLargeStraight`, `ChaseFullHouse`)
  stay on top when overlapping with `ComebackSwing`, ensuring unmistakable dice drama is never
  masked by generic scoreboard commentary.

### `EnrichedSuspense` Pacing (`BeforeOnly`, `KeepSnappy`)

Intermediate pairs its new dramatic moments with the existing `BotDecisionPacing` tiers alongside
Beginner's inherited jackpot and chase delays:

| Intermediate Moment                                          | Pacing Tier | Extra Delay |
| ------------------------------------------------------------ | ----------- | ----------- |
| `ChaseUpperBonus` hold                                       | `ROUTINE`   | `+0 ms`     |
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

## Tier Routing (`KeepMonkey`)

All five tiers appear on the Setup screen via `BotTierPresentation` with their finalized subtitles.
In `BotStrategies.resolve`:

- `BotIntelligence.MONKEY` → `MonkeyBotStrategy`
- `BotIntelligence.BEGINNER` → `BeginnerBotStrategy` _(configured with optional
  `BotProfile.Beginner`)_
- `BotIntelligence.INTERMEDIATE` → `IntermediateBotStrategy` _(configured with optional
  `BotProfile.Intermediate`)_
- `BotIntelligence.ADVANCED` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Advanced is
  implemented)_
- `BotIntelligence.EXPERT` → `MonkeyBotStrategy` _(placeholder via `KeepMonkey` until Expert is
  implemented)_
