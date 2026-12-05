# Working on Vesqen

Rules that a check enforces (GitHub-only features and Play permissions, Baseline Profile devices, branch
names, production logging, UI imports) live in that check, and its failure message says what to do. This
file keeps what checks cannot decide.

## Product
- Scope and milestone acceptance: `docs/PRD.md` (long; search it). Users, purpose and accessibility
  targets: `PRODUCT.md`. Visual and interaction baseline: `DESIGN.md`. Audio Proof terms: `CONTEXT.md`.
- Playback, the library and Chain work offline. Network use stays within what `docs/PRD.md` lists.
- Anything Google Play's policies do not allow (self-updates, outside payment links, website activation,
  all-files access) goes in `src/github`, with a `src/play` counterpart (`docs/VERSIONING.md`).
- Library data users cannot rebuild (stable catalog IDs, user metadata, recovery state) survives every
  change. Only a completed scan may prune rows it did not see.
- Queue checkpoints and listening history belong to `PlaybackService` and the application, not to a screen.
- An Audio Proof claim keeps its confidence, provenance, observation time, unavailable reason and privacy
  filtering. Source format, route selection, direct support, an active bit-perfect request and external
  verification are distinct claims; never present one as another.

## Workflow
- Check `git status` first and keep changes you did not make. Do not push, publish, merge or change
  releases unless the owner asks.
- In this personal repository, small, low-risk maintenance (docs, renames, spacing, localized fixes) goes
  in as direct commits unless the owner asks for a PR. Open a PR for changes with real review value: new
  subsystems, concurrency fixes, migrations, measured performance work or broad behavior changes, using
  Issue -> PR -> tests -> review description -> merge. Never open a PR to move contribution or activity
  metrics.
- Branch names describe the change and never name an agent, model or vendor. Before the first push, run
  `python3 -I tools/check_branch_name.py`.
- With JDK 25, run focused tests first, then `./gradlew :app:testDebugUnitTest :usb-engine:testDebugUnitTest
  :app:lintDebug :app:assembleDebug` for substantial changes. Compile instrumentation tests you touch;
  build Release when shared playback or storage code changes.
- Report local tests and builds, executed instrumentation, device QA, remote CI and milestone acceptance
  separately. Device-dependent claims need the evidence the `docs/M*_DEVICE_ACCEPTANCE.md` files describe.
- End each turn's final user-facing response with a sentence naming the current model version, as
  specific as the session states; if it does not state one, say so instead of guessing.
