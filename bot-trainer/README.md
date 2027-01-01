# `:bot-trainer`

Offline JVM training and evaluation pipeline for the **Expert** Yahtzee bot
(`BotIntelligence.EXPERT`). This module is never packaged into `:app` or `:bot`; it produces compact
`.ymodel` weights and a JSON provenance manifest consumed by `:bot` at runtime.

## Subdirectories

Code lives under `src/main/kotlin/com/yahtzeedice/trainer/`:

- **`Main.kt`** — CLI entrypoint (`train`, `eval`, `help`) wiring DP, Stage 1, Stage 2, paired-dice
  evaluation, and atomic artifact/manifest export.
- **`dp/`** — Exact 13-category solo dynamic-programming solver and visit-count collector
  (`ExactSoloDpSolver`, `~245.87` theoretical optimum under this app's rules).
- **`nn/`** — Pure-Kotlin trainable MLP and DeepSets layers, AdamW optimizer, cosine LR schedule,
  MSE/BCE losses, and deterministic PRNG.
- **`solo/`** — Stage 1 visit-weighted distillation trainer (`SoloDistillationTrainer`) and
  zero-variance exact solo policy evaluator (`ExactSoloPolicyEvaluator`).
- **`multiplayer/`** — Stage 2 multiplayer simulator, mixed opponent pool, and `TD(lambda)` RL
  trainer (`MultiplayerRlTrainer`) across 2–6 player tables.
- **`eval/`** — Common Random Numbers (CRN) paired-dice benchmark suite (`PairedDiceBenchmark`) and
  JSON provenance manifest (`ExpertProvenanceManifest`).

## Module & Artifact Integration

- **Dependencies**: Depends on `:engine` for authoritative rules (`YahtzeeRules`, `YahtzeeCategory`,
  `YahtzeeGameState`) and on `:bot` for baseline strategies (`BotStrategies`), inference networks,
  and `.ymodel` serialization (`ExpertModelFormat`). Neither `:app` nor `:bot` depends on
  `:bot-trainer`.
- **Weights & Provenance**: Production runs export `expert_solo.ymodel`, `expert_multi.ymodel`, and
  `expert_manifest.json` into `bot/src/main/resources/com/yahtzeedice/app/bot/expert/` (with
  `.ymodel` tracked via Git LFS in `/.gitattributes`). `--preset smoke` defaults output to
  `bot-trainer/build/smoke-expert-output` so smoke runs never overwrite production weights. `:bot`
  loads the bundled `.ymodel` resources on-device, `:app` ships `:bot`, and Android CI fetches LFS
  weights via `actions/checkout` with `lfs: true`.

## Commands

Run from the repository root:

```bash
# Train production Expert models (16 GB max heap; defaults to "train --preset thorough")
./gradlew :bot-trainer:trainExpert
./gradlew :bot-trainer:trainExpert -PtrainArgs="train --preset smoke"
./gradlew :bot-trainer:trainExpert -PtrainArgs="train --help"

# Evaluate Expert models against the paired-dice suite (8 GB max heap; defaults to "eval")
./gradlew :bot-trainer:evalExpert
./gradlew :bot-trainer:evalExpert -PevalArgs="eval --verify-manifest"
./gradlew :bot-trainer:evalExpert -PevalArgs="eval --help"

# Run trainer unit and integration tests (4 GB max heap)
./gradlew :bot-trainer:check
```
