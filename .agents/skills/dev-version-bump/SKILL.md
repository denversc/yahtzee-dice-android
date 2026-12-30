---
name: dev-version-bump
description: >-
  Bumps the -dev versionName suffix in app/build.gradle.kts (e.g., X.Y.Z-dev -> X.Y.Z-dev1 ->
  X.Y.Z-dev2) without changing versionCode or committing. Use when the user asks for a "dev version
  bump", asks to bump or increment the -dev version suffix, or invokes /dev-version-bump.
---

# Dev Version Bump

When the user requests a "dev version bump", asks to bump or increment the `-dev` version suffix, or
invokes `/dev-version-bump`, update `android.defaultConfig.versionName` in `app/build.gradle.kts` as
follows.

## Procedure

1. Read `android.defaultConfig.versionName` directly from the current working-tree
   `app/build.gradle.kts`.
   - Always operate on the working-tree value, even if `app/build.gradle.kts` already has
     uncommitted edits (including a prior uncommitted bump); preserve all other edits in the file.
2. Verify that `versionName` matches `^(\d+\.\d+\.\d+)-dev([1-9]\d*)?$` (i.e., `X.Y.Z-dev` or
   `X.Y.Z-dev<N>` where `<N>` is a positive integer with no leading zeros). If it does not, follow
   [Error Handling](#error-handling).
3. Increment the `-dev` suffix by `1` (or by another positive integer if the user explicitly
   specifies an amount):
   - Treat bare `-dev` as `0`: `X.Y.Z-dev` -> `X.Y.Z-dev1`
   - Otherwise increment `<N>`: `X.Y.Z-dev<N>` -> `X.Y.Z-dev<N+1>` (for example, `2.0.0-dev1` ->
     `2.0.0-dev2`)
4. Edit **only** the `versionName` line in `app/build.gradle.kts`.
   - Leave `versionCode` unchanged (`ExportReleaseMetadataTask` enforces
     `major * 1_000_000 + minor * 1_000 + patch`, which does not change when only the `-dev` suffix
     changes).
   - Do not modify any other files (`BuildConfig.VERSION_NAME` propagates `versionName`
     automatically).
5. Verify the change directly (e.g., via `git diff -- app/build.gradle.kts`). Do **not** run Gradle
   verification tasks (such as `:app:exportReleaseMetadata` or `spotlessCheck`) for a standalone dev
   version bump.

## Scope & Git Behavior

- **Any branch**: Allow editing `app/build.gradle.kts` regardless of the current git branch
  (including `main` or detached `HEAD`).
- **Edit only**: Leave the change uncommitted in the working tree; do **not** run `git commit` or
  `git push` unless the user explicitly asks.
  - If the user explicitly asks to commit the bump, stage only `app/build.gradle.kts` and use the
    repository's commit message format:
    `build.gradle.kts: change version to <newVersion> (was <previousVersion>)`
- **Paired with a build or install**: If the user requests a dev version bump alongside building or
  installing an APK, perform the `versionName` edit **before** running the Gradle build so the
  artifact reflects the bumped version.

## Error Handling

When reporting any error below, include the path of this skill
(`.agents/skills/dev-version-bump/SKILL.md`).

- If `app/build.gradle.kts` or `android.defaultConfig.versionName` cannot be found, **stop** and
  report the error to the user.
- If `versionName` does not match `X.Y.Z-dev` or `X.Y.Z-dev<N>` (for example, a plain release
  version like `2.0.0`, another pre-release suffix like `2.0.0-rc1`, `-dev0`, or leading zeros like
  `-dev01`), **stop** and report the current `versionName` to the user rather than guessing or
  bumping `X.Y.Z`.
