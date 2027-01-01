# `:bot-trainer`

Offline JVM training and evaluation pipeline for the **Expert** Yahtzee bot
(`BotIntelligence.EXPERT`). This module is never packaged into `:app` or `:bot`; it produces compact
trained model weights consumed by `:bot` at runtime.

## Planned Subdirectories

Code lives under `src/main/kotlin/com/yahtzeedice/trainer/`:

- **`dp/`** — Exact dynamic-programming solver and value tables for 13-category solo Yahtzee
  (`~246–248` theoretical optimum under this app's rules).
- **`nn/`** — Compact neural-network layers, training loops, quantization, and `.ymodel` binary
  weight export.
- **`solo/`** — Solo-play training pipeline distilling exact DP / self-play targets into compact
  policy and value models.
- **`multiplayer/`** — Multi-player self-play and scoreboard-aware win-probability training across
  2–6 player tables.
- **`eval/`** — Solo and multiplayer Monte Carlo evaluation suites benchmarking Expert checkpoints
  against `Monkey`, `Beginner`, `Intermediate`, and `Advanced`.

## Module & Artifact Integration

- **Dependencies**: Depends on `:engine` for authoritative rules and state transitions
  (`YahtzeeRules`, `YahtzeeCategory`, `YahtzeeGameState`) and on `:bot` for baseline opponent
  strategies (`BotStrategies`) and inference parity. Neither `:app` nor `:bot` depends on
  `:bot-trainer`.
- **Weights & Provenance**: Trained `.ymodel` binaries are exported into `bot/src/main/resources/`
  and stored via Git LFS (configured in `/.gitattributes`), alongside provenance manifests recording
  training parameters, seeds, git revision, and evaluation metrics. `:bot` loads the bundled
  `.ymodel` resources on-device, `:app` ships `:bot`, and Android CI fetches LFS weights via
  `actions/checkout` with `lfs: true`.

## Commands

Run from the repository root:

```bash
# Train Expert models (16 GB max heap; defaults to "train")
./gradlew :bot-trainer:trainExpert
./gradlew :bot-trainer:trainExpert -PtrainArgs="train --help"

# Evaluate Expert models (8 GB max heap; defaults to "eval")
./gradlew :bot-trainer:evalExpert
./gradlew :bot-trainer:evalExpert -PevalArgs="eval --help"

# Run trainer unit tests (4 GB max heap)
./gradlew :bot-trainer:check
```
