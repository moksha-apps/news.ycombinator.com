# Hacker News for Android

Hacker News is a Kotlin and Compose applet. A story row opens its discussion. The separate article button opens the linked page. Save keeps an item on this installation. Voting uses the signed-in account on Hacker News.

[The product spec](SPEC.md) describes the intended experience. [The task list](TODO.md) separates implemented behavior from open work and device checks.

## Source map

The [manifest](moksha.json), [Android build](build.gradle.kts) and [page entry](page.ts) share this repository root. The applet ID is `hn-bookmarks`.

| Start here | Responsibility |
| --- | --- |
| [MainActivity](src/main/java/applet/MainActivity.kt), [Reader](src/main/java/applet/Reader.kt), [Routes](src/main/java/applet/Routes.kt) | Open the session, select feeds, handle incoming links and restore visits. |
| [News](src/main/java/applet/News.kt), [Discussion](src/main/java/applet/Discussion.kt), [DiscussionTools](src/main/java/applet/DiscussionTools.kt) | Display stories, threads, profiles and hiring filters. |
| [Search](src/main/java/applet/Search.kt), [Algolia reader](src/page/search.ts) | Keep the query, filters and result page together in a separate search context. |
| [Composer](src/main/java/applet/Composer.kt), [Actions](src/main/java/applet/Actions.kt), [page module](src/page/module.ts) | Preserve drafts, check the site controls and reconcile action receipts. |
| [Library](src/main/java/applet/Library.kt), [LibraryFiles](src/main/java/applet/LibraryFiles.kt) | Store bookmarks, folders and notes locally. Export or restore through Android's file picker. |
| [Appearance](src/main/java/applet/Appearance.kt), [Reading](src/main/java/applet/Reading.kt) | Manage themes, reading preferences, history and mutes. |

See [site and storage decisions](docs/site.md) before changing readers, actions or Saved.

## Local build

### Check the sources

Use Node 24.15.0 and npm 11.14.1. From a fresh applet clone, run the same check as the [source workflow](.github/workflows/android-check.yml).

```sh
unset MOKSHA_HOME
npm ci
npm run verify:source
```

This runs TypeScript, the Node tests and the manifest and page checks. It needs neither a platform checkout nor the bookmarks repository. In a nested workspace [tsconfig.json](tsconfig.json) can resolve local declarations first. Use an independent clone to verify published dependencies alone.

### Prepare the APK inputs

The current Android code uses newer Moksha APIs, including object feeds and browser settings. The npm source check alone cannot establish Android compatibility. Use a matching [Moksha checkout](https://github.com/nirvanacp/moksha), JDK 17, Android SDK Platform 37 and Go 1.26.2. Set `ANDROID_HOME` to the Android SDK directory. Follow the platform's build guide for the native toolchain.

In the Moksha root, run setup on first use and rebuild local packages after SDK changes. Build the Moksha (Dev) APK there to supply the signing certificate for GeckoView trust. This step requires no installation.

```sh
export MOKSHA_HOME="$PWD"
npm run setup
npm run build:local
android/gradlew -p android :app:assembleDeveloper
```

Return to this applet root in the same shell. [The CLI wrapper](tools/moksha.mjs) uses the workspace CLI and Gradle wrapper when `MOKSHA_HOME` is set. Otherwise it uses the installed npm CLI. Record the platform revision alongside build results.

[The service builder](tools/service.mjs) requires a clean [bookmarks checkout](https://github.com/moksha-apps/servelet.generic-bookmarks) at its exact pin. It looks for `../../servelets/bookmarks` by default. For a fresh external checkout, use an unused directory and point `MOKSHA_SERVELETS_DIR` at the parent of `bookmarks/`.

```sh
export MOKSHA_SERVELETS_DIR="$HOME/moksha-bookmarks"
git clone https://github.com/moksha-apps/servelet.generic-bookmarks.git "$MOKSHA_SERVELETS_DIR"
git -C "$MOKSHA_SERVELETS_DIR" switch --detach 2bfa5dda92df6035be260908bfe0d289071e4949
```

For an existing checkout, compare its HEAD and status with the pin. Keep local service changes in another worktree.

### Build Hacker News (Dev)

From this applet root with dependencies installed and the workspace environment above, run

```sh
npm run verify:source
npm run build
```

The npm prebuild checks the service and packages its Wasm and SHA-256 digest. The build generates bindings and produces `build/outputs/apk/standalone/developer/applet-standalone-developer.apk`. Avoid direct Gradle assembly against stale generated files. Check [the packaged assets](CONTRIBUTING.md#check-your-change) before relying on browser support.

Standalone runs independently. Experimental Lite uses Moksha's renderer after consent. Both share the same source. Each package has its own session, drafts, settings and Saved data. Use only the default Standalone Dev build for development.

## Verify an emulator

Set `ANDROID_SERIAL` to the assigned emulator's serial. Use empty fixture and test package slots. From the applet root run

```sh
npm run verify:android -- --suite hn --device "$ANDROID_SERIAL" --application computer.nirvana.moksha.dev
```

[The verifier](tools/verify.mjs) repeats the source checks and build, inspects the app identity and service assets, and runs [the interaction suite](src/androidTest/java/applet/InteractionTest.kt) under a separate fixture ID. It requires a fresh report with every case passing. Leave occupied slots intact. Use only synthetic accounts and forms for writes.

See [Contributing](CONTRIBUTING.md) for manual checks and [project instructions](AGENTS.md) for private release limits. No workflow here signs or publishes releases.
