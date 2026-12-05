# Working on Vesqen

Rules that a check enforces (build flavors, Baseline Profile devices, branch names, production logging,
source boundaries) live in that check, and its failure message says what to do. This file keeps what
checks cannot decide.

## Product
- Scope and milestone acceptance: `docs/PRD.md` (long; search it). Visual and interaction baseline:
  `DESIGN.md` and `PRODUCT.md`. Audio Proof terms: `CONTEXT.md`.
- Playback, the library and Chain work offline. Network use stays within what `docs/PRD.md` lists.
- Library data users cannot rebuild (stable catalog IDs, user metadata, recovery state) survives every
  change. Only a completed scan may prune rows it did not see.
- Queue checkpoints and listening history belong to `PlaybackService` and the application, not to a screen.
- An Audio Proof claim keeps its confidence, provenance, observation time, unavailable reason and privacy
  filtering. Source format, route selection, direct support, an active bit-perfect request and external
  verification are distinct claims; never present one as another.

## Workflow
- Check `git status` first and keep changes you did not make. Do not push, publish, merge or change
  releases unless the owner asks.
- Small, low-risk maintenance (docs, renames, spacing, localized fixes) goes in as direct commits. Open a
  PR only for changes with real review value: new subsystems, concurrency fixes, migrations, measured
  performance work or broad behavior changes, using Issue -> PR -> tests -> review description -> merge.
  Never open a PR to move contribution or activity metrics.
- Before the first push of a branch, run `python3 -I tools/check_branch_name.py`.
- With JDK 25, run focused tests first, then `./gradlew :app:testDebugUnitTest :usb-engine:testDebugUnitTest
  :app:lintDebug :app:assembleDebug` for substantial changes. Compile instrumentation tests you touch;
  build Release when shared playback or storage code changes.
- Report local tests and builds, executed instrumentation, device QA, remote CI and milestone acceptance
  separately. Device-dependent claims need the evidence the `docs/M*_DEVICE_ACCEPTANCE.md` files describe.
- End each turn's final user-facing response with a sentence naming the current model version, as
  specific as the session states; if it does not state one, say so instead of guessing.
