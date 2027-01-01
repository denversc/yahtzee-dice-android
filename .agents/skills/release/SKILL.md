---
name: release
description: >-
  Executes the end-to-end GitHub release process for yahtzee-dice-android directly via file edits,
  git, PRs, workflow dispatch, and human-in-the-loop publishing. Use when the user asks to perform a
  release or invokes /release.
---

# Yahtzee Dice Android GitHub Release

Runs the Android release process against `origin/main`, keeping `app/build.gradle.kts` versions in
sync via PRs, dispatching `release.yml`, and coordinating draft release publication with the user.

## Conventions & Guardrails

- **Version Source of Truth**: `android.defaultConfig.versionName` and
  `android.defaultConfig.versionCode` in `app/build.gradle.kts`.
- **`versionCode` Formula**: `versionCode` must always equal
  `major * 1_000_000 + minor * 1_000 + patch` (written with underscore separators in Kotlin, e.g.
  `1.0.0-dev` and `1.0.0` both use `1_000_000`). Both `minor` and `patch` must be `< 1000`.
  `:app:exportReleaseMetadata` enforces this formula and fails if they diverge.
- **Merge Policy**: This repository uses squash-merge only and auto-deletes head branches.
- **Polling Cadence**: Poll both PR checks and workflow runs every **2 minutes** until completion.
- **Version-Bump PR Lifecycle**: Always create a dedicated git worktree branched from `origin/main`
  using `git worktree add --no-track` for PR creation. In that worktree, update `versionName` and
  `versionCode` in `app/build.gradle.kts`, verify locally with `:app:exportReleaseMetadata`, commit,
  push explicitly via `${branch}:${branch}` (so `push.default=upstream` cannot target `main`), and
  open a PR against `main`, poll checks every 2 minutes until all pass (applying `StopAndReport` if
  any check fails or is cancelled), squash-merge, delete the worktree and the local branch after the
  PR is successfully merged, and record the outcome in the checklist artifact.
- **Failure Policy (`StopAndReport`)**: If `release.yml` fails (`conclusion != "success"`) or any PR
  check in Step 2 or Step 5 fails or is cancelled, update the checklist artifact with the failure
  status and run/PR URL, stop immediately, report the failed job/check/logs and URL to the user, and
  wait for instructions.

---

## Procedure

### 1. Present Pre-Flight Checklist and Confirm

Before creating any branch, editing any file, opening any PR, or dispatching any workflow:

1.  Fetch `origin/main` (read-only) and read `android.defaultConfig.versionName` and
    `android.defaultConfig.versionCode` from `origin/main:app/build.gradle.kts`.
2.  Resolve the target release version `X.Y.Z` (explicit user override if provided, otherwise strip
    `-dev` from the current `versionName`), its `versionCode`, whether Step 2 will run or be skipped
    (skip if `origin/main` already matches the exact strict `X.Y.Z` and `versionCode`), and the
    post-release `X.Y.(Z+1)-dev` version and `versionCode`.
3.  Present a Markdown checklist in chat covering all tasks with those concrete values: current and
    target `versionName`/`versionCode`, whether Step 2's PR will run or be skipped, dispatching and
    polling `release.yml`, asking the user to publish draft release `v<X.Y.Z>` at
    `https://github.com/denversc/yahtzee-dice-android/releases`, and bumping to `X.Y.(Z+1)-dev`.
4.  Wait for the user's explicit confirmation before starting Step 2.
5.  Once confirmed, create a Markdown checklist artifact whose filename includes the release version
    (e.g., `release-v<X.Y.Z>-checklist.md`) and keep it updated as each step starts and completes,
    recording key details (PR URLs, the 40-char merge commit SHA, `release.yml` run URL, and
    published release URL).

### 2. Strip `-dev` Suffix from `app/build.gradle.kts` via PR

Follow the **Version-Bump PR Lifecycle** to set `versionName` to `"<X.Y.Z>"` and matching
`versionCode`, verifying locally with `:app:exportReleaseMetadata --release-metadata-forbid-dev`:

- **Branch**: `build_gradle_kts_version_<newVersion>` (replacing `.` and `-` with `_`, e.g.,
  `build_gradle_kts_version_1_0_0`)
- **Commit message & PR title**:
  `build.gradle.kts: change version to <newVersion> (was <previousVersion>)`
- **PR body**: empty (`""`)

After squash-merging (and deleting the worktree and local branch), capture the full 40-character
merge commit SHA on `origin/main`.

_(If `origin/main` already has the exact target strict `X.Y.Z` with a matching `versionCode`, skip
the PR, capture the current 40-character `origin/main` commit SHA, and mark Step 2 skipped in the
checklist artifact.)_

### 3. Run and Poll `release.yml`

1.  Dispatch `.github/workflows/release.yml` from `main` with the 40-character merge commit SHA as
    the `commit` input.
2.  In parallel while polling `release.yml`, delegate drafting the user-facing release-note bullets
    for `v<X.Y.Z>` to a **background subagent** (all of this release-notes drafting must run in the
    subagent):
    - Inspect previous published GitHub releases for `denversc/yahtzee-dice-android`
      (`gh release list` / `gh release view`) to match their exact style, tone, formatting, and
      level of detail.
    - Review all commits and PRs between the most recent prior published release tag and the
      40-character release commit SHA (excluding internal-only changes such as version bumps,
      CI/workflow updates, refactors, and tests), along with any GitHub issues explicitly referenced
      or closed by those PRs or commits.
    - Write **much terser, scannable one-line bullets** (using `- `) strictly for **end users of the
      app** (not developers — avoid code identifiers, Gradle flags, CI internals, or test names).
      Elide fine-grained implementation details, individual sub-toggles, and edge-case behaviors so
      the list is quick for a human to digest. Follow the contrastive examples below (match the
      terse style and avoid the wordy style):
      - **Good (terse, preferred)**:
        [`assets/release-notes-good-terse.md`](assets/release-notes-good-terse.md)
      - **Too wordy (avoid)**:
        [`assets/release-notes-too-wordy.md`](assets/release-notes-too-wordy.md)
    - Append **bare full GitHub PR and issue URLs** in parentheses at the end of each bullet,
      matching GitHub's auto-generated bare-URL hyperlink style (no `[#N](...)` Markdown links and
      no `by @author` text):
      - PRs: `https://github.com/denversc/yahtzee-dice-android/pull/<N>`
      - Referenced/closed issues: `https://github.com/denversc/yahtzee-dice-android/issues/<N>`
      - Separate multiple URLs with `, ` (for example,
        `(https://github.com/denversc/yahtzee-dice-android/pull/12, https://github.com/denversc/yahtzee-dice-android/issues/8)`).
      - Omit the parentheses if a bullet has no associated PR or issue.
    - Return the drafted bullet list directly to the parent agent without creating a
      `release-notes-v<X.Y.Z>.md` artifact, modifying any repository files, touching `release.yml`,
      or editing the GitHub draft release itself.
3.  Locate the dispatched workflow run and poll every **2 minutes** until it completes.
4.  If `conclusion != "success"`, follow `StopAndReport`.
5.  Once both `release.yml` succeeds and the drafting subagent returns its bullets, append the
    drafted bullets to the draft release's `## What's Changed` section (do **not** create a separate
    `release-notes-v<X.Y.Z>.md` artifact):
    - Fetch the draft release
      (`gh release view v<X.Y.Z> --repo denversc/yahtzee-dice-android --json body,isDraft`) and
      confirm `isDraft` is `true`.
    - Preserve all existing auto-generated bullets and the `**Full Changelog**: ...` line intact.
    - Inside `## What's Changed` (immediately **after** the last auto-generated bullet and **above**
      `**Full Changelog**: ...`), insert a blank line, the marker comment
      `<!-- Drafted user-facing release notes (deduplicate before publishing) -->`, and then the
      subagent's drafted `- ` bullets. (If the draft body lacks a `## What's Changed` heading,
      insert `## What's Changed` plus the marker comment and bullets before `**Full Changelog**:` or
      at the end of the body.)
    - Write the updated body to a temporary file outside the repository (e.g., in the artifact
      scratch directory) and apply it with
      `gh release edit v<X.Y.Z> --repo denversc/yahtzee-dice-android --draft --notes-file <temp_file>`.
    - Re-read the draft release with `gh release view` to verify `isDraft` is still `true` and the
      appended marker comment, drafted bullets (with bare URLs), and `**Full Changelog**:` line are
      present.
    - Mark Step 3 done in the checklist artifact with the `release.yml` run URL and note that the
      drafted notes were appended to the draft release.

### 4. Publish Draft Release (Human-in-the-Loop)

1.  Instruct the user to browse to `https://github.com/denversc/yahtzee-dice-android/releases`,
    review and deduplicate the `## What's Changed` list in draft release `v<X.Y.Z>` (combining or
    trimming GitHub's auto-generated bullets and the appended drafted bullets below the marker
    comment), and publish the draft release.
2.  Wait for the user's confirmation that the release has been published.
3.  Verify on GitHub that `v<X.Y.Z>` is published (no longer a draft), then mark Step 4 done in the
    checklist artifact with the published release URL.

### 5. Bump `app/build.gradle.kts` to Next `-dev` Version via PR

Follow the **Version-Bump PR Lifecycle** to set `versionName` to `"<X.Y.(Z+1)>-dev"` and
`versionCode` to `major * 1_000_000 + minor * 1_000 + (patch + 1)`:

- **Branch**: `build_gradle_kts_version_<newVersion>` (replacing `.` and `-` with `_`, e.g.,
  `build_gradle_kts_version_1_0_1_dev`)
- **Commit message & PR title**:
  `build.gradle.kts: change version to <newVersion> (was <previousVersion>)`
- **PR body**: empty (`""`)
