# Hacker News

Use this applet's pinned MStack guide when present, otherwise the matching Moksha checkout's `mstack/START.md`. Without either, start with the [reviewed guide](https://github.com/nirvanacp/mstack/blob/0741e89aeea8ad0f4dba74dba16e1a16ac786705/START.md). Follow its repository and safety guidance. In a platform workspace also follow the workspace branch and device rules.

Read the relevant [product spec](SPEC.md) and [tasks](TODO.md) alongside the [build guide](README.md) and [contribution guide](CONTRIBUTING.md). The spec defines the target. Check the source for current behavior. A target grants no permission to edit or perform a site action.

## Feature tracking

When interpreting the spec, implementing a feature or finding existing support, reconcile the affected tasks with current decisions and evidence. Split partial work, add missing checks and remove duplicates or superseded tasks. Preserve unrelated verification notes. For read-only work report proposed changes.

Keep status marks in TODO.md only. Check verified features or completed notes with ✅. Leave ordinary open or unassessed tasks unchecked and unmarked. Use ❌ for a direct conflict with the applet's goals and ⚠️ for a partial or uncertain conflict. Explain each conflict and what would resolve it. Revisit marks as evidence changes.

## Project constraints

- Work at this Git root. [moksha.json](moksha.json) declares `hn-bookmarks`, its Kotlin entry, contexts, feeds, commands and service. Keep provider choice out of product code. Preserve the current themes for local fixes. Follow MStack's theme skill for theme changes and its redesign workflow for redesigns.
- Follow [the source map](README.md#source-map) and [site boundaries](docs/site.md). Use controlled fixtures for account changes and writes. Keep credentials, session data and personal content out of Git, logs and evidence.
- Keep Saved local to the `hn` namespace. Build only with a clean companion checkout at the full revision in [tools/service.mjs](tools/service.mjs). Verify the packaged Wasm and digest. Leave generated bindings and the historical files under `published/` untouched.
- Run the [relevant checks](CONTRIBUTING.md#check-your-change). Use only the default Dev APK for development. Report revisions, checks and gaps. Use an assigned emulator and explicit serial. Pass `--application computer.nirvana.moksha.dev` to applet device commands. Never use untargeted adb commands.
- Production operations require an explicit request naming the target and operation. Use a phone only on explicit request. Follow MStack's device safety rules. Reuse approval for routine in-place Dev updates on the same phone and package only for the agreed scope of this thread. Ask separately for removal, a different target or any risk to data or sessions. Verify the signer and version before updates. Stop on mismatch. Never uninstall, erase data or risk a session without informed approval.

## Applet commits

Verify the Git root, remote, branch, HEAD and working tree before editing and again before committing. Follow [the branch workflow](CONTRIBUTING.md#start-a-change) and the selected guide's `skills/mstack-commit/SKILL.md` for every applet commit. The detailed commit body is the change record. Preserve `.changelog/` as history. Keep commits local unless publication is requested. Leave merges to the maintainer.

## Private Android releases on macOS

Only on a release request, locate the matching Moksha checkout and read its `AGENTS.md`, `.agents/skills/moksha-release/SKILL.md` and `docs/building.md`. Work from that platform root for the release commands. Set `APPLET` to the absolute Git root of this applet. Verify clean reviewed sources, the companion pin and both providers on controlled fixtures. Report missing checks, including performance and upgrades.

Only the developer chooses versions. Obtain exact `versionName` and `versionCode` values for [build.gradle.kts](build.gradle.kts). Check remote tags and signed builds for a fresh name and a code higher than every distributed code for this package. Match the name in package.json and the root package metadata in package-lock.json. Preserve the applet ID, production package and signer. Keep npm and Gradle SDK pins aligned. Change dependencies, formats or protocols only with explicit values and compatibility checks.

Agents may run only release help and unsigned check modes. Never install their outputs. Resolve failures and report revisions, IDs, versions and gaps before handing off the exact commands. Only the developer runs setup and signing personally in Terminal. Never access release keys, signing settings, passwords or Keychain, enter confirmations, schedule or delegate these actions, or publish releases. Keep APKs private and passwords separate from encrypted backups.

### Standalone archive

Export `APPLET` and set `MOKSHA_REFERENCE_APK` to a trusted signed production Moksha APK. Export it too. Run `npm run release:applet -- help` and `npm run release:applet -- check "$APPLET"`. This checks both variants and archives only Standalone at signing.

The developer runs `npm run release:applet -- sign "$APPLET"` with the same environment, reviews the inputs and types `SIGN`. This app already has a signing identity. Never use `--first`. If enrollment is missing, the developer restores the existing key and runs `npm run release:applet -- setup "$APPLET" "$TRUSTED_APK"` with a trusted previous signed Standalone APK.

### Combined archive

The platform's combined archive tool still expects a nested Android project. Stop and report the incompatibility if it cannot read this repository's root manifest and root APK output directory. Never create a second manifest or copy build products into the old layout.

Only after the tool supports this layout and the developer requests Moksha and Lite as well, use the combined workflow. Set `REFERENCES` to the developer's trusted directory containing `Moksha.apk` and `HN-Standalone.apk` or a completed combined archive. Run `npm run release:private -- check "$APPLET" "$REFERENCES" HN`. Both HN variants share a certificate. Moksha uses a separate certificate.

For initial enrollment the developer runs `npm run release:private -- setup "$APPLET" "$REFERENCES" HN`. For each archive the developer runs `npm run release:private` and reviews the inputs before signing.

### Verify the result

Ask only for the completed archive directory. Verify `SHA256SUMS`, manifests, revisions, version, code, package IDs, existing signers and the embedded bookmarks digest. For combined archives verify the Moksha certificate pinned in Lite. Signing grants no installation or upload permission. Open a release PR from `develop` to `main` only on request.

### After the release merge

1. Run `git fetch origin main` in the applet repository and identify the actual release merge even if the branch advanced. Check ancestry and compare its Git tree with the applet revision in the signed archive. Stop on mismatch.
2. Check `git ls-remote --tags origin` for `v<versionName>` in the applet repository. If missing, give the developer exact annotated tag and single-tag push commands with the verified full merge SHA. Only the developer creates or pushes tags. Never move, delete or reuse a published tag.
3. Verify the remote tag resolves to that SHA. For an annotated tag read the line ending in `^{}`. Report version, code, merge SHA, tag target and missing checks. Keep the release open if the tag is missing or points elsewhere.
