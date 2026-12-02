# Version management

`version.properties` is the single source of truth for Vesqen application versions.

- `versionName` follows semantic versioning (`MAJOR.MINOR.PATCH`, with an optional pre-release suffix). The major version starts at `1`.
- Gradle reserves a block of 1,000 version codes for each major version (Q11, #430). Valid codes are `1–999` for `1.x`, `1000–1999` for `2.x`, and `2000–2999` for `3.x`. This keeps Android from installing a `1.x` build over a `2.x` build with the same signing identity.
- Product milestones and visual-system document versions are independent from the installable application version.

The first public release line starts at `1.0.0-beta.1`; it is a pre-release of, not a substitute for, the first stable `1.0.0` release. Subsequent Beta builds on this line increment the suffix (`beta.2`, `beta.3`, and so on). After stability, compatible fixes increment `PATCH`, compatible features increment `MINOR`, and incompatible product changes increment `MAJOR`.

For every build distributed through GitHub Releases, Google Play, or another public/test channel:

- update `versionName` and `versionCode` together with the release notes;
- use a monotonically increasing `versionCode` within the range for the major version;
- create the matching annotated Git tag `v<versionName>` only for the reviewed release commit;
- record the artifact hash and signing identity against that tag.

## Build flavors and channels

One version is built as two product flavors (#47). Both carry the same `versionName` and `versionCode` and are signed with the same application signing identity, so either can be installed over the other and keep its data.

| Flavor | Channel | Artifact | Updates |
| --- | --- | --- | --- |
| `github` | GitHub Releases and the website | `assembleGithubRelease` APK, signed by the release workflow | Built-in updater (`REQUEST_INSTALL_PACKAGES`) |
| `play` | Google Play | `bundlePlayRelease` AAB, signed locally with the Play upload key | Google Play only; `checkPlayReleasePermissions` rejects any permission outside the Play allowlist |

Both flavors send the same usage statistics and device report uploads; the usage message's `channel` field tells them apart. The GitHub release workflow builds both from the same commit and keeps the unsigned AAB as the `unsigned-play-bundle` artifact.

CI runs the shared unit tests once, on `githubDebug`. The Play flavor has no unit tests of its own: CI compiles the shared ones for it and runs only `ThirdPartyLicensesTest`, whose input is that flavor's dependency list, then lints and builds it like the GitHub flavor. Locally, `:app:testDebugUnitTest` still runs the unit tests on both flavors.

The long-lived application certificate, replaceable Play upload certificate,
local and approved CI custody boundaries, and per-release signing ledger are defined in
[`RELEASE_SIGNING.md`](RELEASE_SIGNING.md). Signing passwords and private keys
must never be added to version properties or repository files.

A push to `master` that changes `version.properties` starts the
[GitHub release workflow](GITHUB_RELEASE_CI.md). It checks that `versionName`
changes and `versionCode` increases together before building a candidate.
Signing waits for owner approval; public publication requires the exact APK's
device acceptance record and a separate manual publish action. A version bump
alone does not publish a release. Frozen `release/<versionName>` commits can be
selected explicitly from the workflow on `master`.

A published version, tag, APK, or AAB is immutable. A blocker discovered after publication is released under a new version and a larger `versionCode`; for example, `1.0.0-beta.1` / `10` is followed by `1.0.0-beta.2` / `11`, never by a replacement `beta.1` binary. The first `2.x` build, `2.0.0-beta.1`, uses `1000`. Local builds that are not distributed do not consume a `versionCode`, but they must not be presented as a published release.
