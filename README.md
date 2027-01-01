# Hacker News for Android

Browse Hacker News, search the archive and save stories and comments on Android. A story's count shows how much the discussion has grown since your last visit. In the thread, choose **New since my last visit** to move branches with new comments up while keeping older branches available.

<p align="center">
  <a href="docs/screenshots/top.png"><img src="docs/screenshots/top.png" width="248" alt="Top stories with an Ask HN question about paper, its comment count and a bookmark button"></a>
  <a href="docs/screenshots/comments.png"><img src="docs/screenshots/comments.png" width="248" alt="The same discussion with Find, Newest first and a nested reply from the original poster"></a>
  <a href="docs/screenshots/search.png"><img src="docs/screenshots/search.png" width="248" alt="Search results for maps with matches highlighted in story titles and excerpts"></a>
</p>

*Android Layoutlib rendered these earlier examples in the Moksha theme with sample stories, comments and search results.*

## Reading and saving

On first launch, read as a guest or sign in on Hacker News. An upgrade opens directly. Finish any typing on the website before updating. Replacing the app can close the page and lose unfinished website input.

- **Stories.** Swipe between Top, New, Best, Ask, Show and Jobs. Tap a row for the discussion or the link button for the article. Hold a row for options. Find searches thread text and authors and can load more parts while you search. Open More lists for past front pages, comment lists and Leaders. Choose Who is hiring? for monthly posts and local filters.
- **Search.** Try `maps points>99` for stories about maps with at least 100 points. Choose Comments for replies. Algolia can receive partial queries as you type, even with recent history off. Name a search to keep it.
- **Saved.** Tap the bookmark or hold it for categories and a note. Search notes offline. Guests and signed-in readers share this installation's library. Saving does not vote or add a public favourite. Export a backup before uninstalling. Include notes explicitly to keep them in the file.
- **You.** Open replies, personal lists, drafts and settings. Private controls depend on a current account check. Opening discussions and replies changes local visits and unread counts. The site can also mark pages seen.

Tap the story title under an article to preview the discussion. Pull up the grip for the same view. Copy a comment link or save it to a category without closing the page. Back collapses the preview. Settings lets you open articles in reader view and show the story controls independently.

To pause reading after a set time, open Settings and choose **Time limit on this phone**. Set minutes per visit and minutes away. This optional timer works for guests, too. Only Hacker News can change a separate limit on your account.

Opening the applet can update its local library and run previously enabled imports and checks for replies, submission activity and saved searches. These checks run while open. Leaders reads public profiles for points. Opening Drafts can reconcile readable lists. Repair asks before replacing a damaged list.

## Writing and site actions

Points can be a vote button. Votes, public favourites, moderation, profile changes and sign-out open Hacker News for the final action. The applet sends none of those changes itself.

Write a comment or reply, choose **Copy and open**, then paste, review and send on the site. For Submit, the site form receives the title and link. Paste the copied body if present. Return to check whether the post appeared. If unsure, inspect your comments or submissions before trying again.

**Keep** saves locally. Wait for confirmation and use **View** to check Drafts. A sudden stop can lose edits still being saved. If a reply is missing from the list, try Reply on the same parent with the same account. **Leave anyway** can close an unlisted draft whose parent may later be unavailable. Copy is temporary. Repair can recover known entries but cannot guarantee finding every reply.

## For developers

This applet uses Kotlin and Compose. See the [source map](#source-map), [local build](#local-build) and [contribution guide](CONTRIBUTING.md).

[The product spec](SPEC.md) describes the current experience. [The task list](TODO.md) separates implemented behavior from open work and device checks.

## Source map

The [manifest](moksha.json), [Android build](build.gradle.kts) and [page entry](page.ts) share this repository root. The applet ID is `hn-bookmarks`.

| Start here | Responsibility |
| --- | --- |
| [MainActivity](src/main/java/applet/MainActivity.kt), [Reader](src/main/java/applet/Reader.kt), [Routes](src/main/java/applet/Routes.kt) | Open the session, select feeds, handle incoming links and restore visits. |
| [Shell](src/main/java/applet/Shell.kt), [Feed](src/main/java/applet/Feed.kt), [Thread](src/main/java/applet/Thread.kt), [Discussion](src/main/java/applet/Discussion.kt), [DiscussionTools](src/main/java/applet/DiscussionTools.kt) | Display stories, threads and hiring filters. |
| [Lists](src/main/java/applet/Lists.kt), [Hiring](src/main/java/applet/Hiring.kt), [You](src/main/java/applet/You.kt), [Person](src/main/java/applet/Person.kt) | Browse special lists, hiring months, personal lists and public profiles. |
| [SearchScreen](src/main/java/applet/SearchScreen.kt), [Search](src/main/java/applet/Search.kt), [Algolia reader](src/page/search.ts) | Keep the query, filters and result page together in a separate search context. |
| [ArticlePanel](src/main/java/applet/ArticlePanel.kt), [ReadingSheet](src/main/java/applet/ReadingSheet.kt), [public reader](src/page/reading.ts), [VisitLimit](src/main/java/applet/VisitLimit.kt) | Present article discussions and public texts. Track optional reading breaks on this phone. |
| [Draft](src/main/java/applet/Draft.kt), [DraftIndex](src/main/java/applet/DraftIndex.kt), [Posting](src/main/java/applet/Posting.kt) | Store words and targets separately and check publication on return. |
| [Composer](src/main/java/applet/Composer.kt), [Actions](src/main/java/applet/Actions.kt), [page module](src/page/module.ts) | Preserve drafts, check the site controls and reconcile action receipts. |
| [Library](src/main/java/applet/Library.kt), [LibraryFiles](src/main/java/applet/LibraryFiles.kt) | Store bookmarks, folders and notes locally. Export or restore through Android's file picker. |
| [Settings](src/main/java/applet/Settings.kt), [ActivityChecks](src/main/java/applet/ActivityChecks.kt), [Appearance](src/main/java/applet/Appearance.kt), [Reading](src/main/java/applet/Reading.kt) | Manage themes, reading preferences, history, mutes and foreground checks. |

See [site and storage decisions](docs/site.md) before changing readers, actions or Saved.

See the [icon source](docs/site.md#provenance-and-comparisons) and the font licenses for [Zen Maru Gothic](src/main/assets/licenses/zenmarugothic-OFL.txt) and [IBM Plex Mono](src/main/assets/licenses/ibmplexmono-OFL.txt).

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

The Android build needs Moksha's object feeds, browser settings, `BatchReader`, `reconcileLatest`, `ExpandableLinkPanel.isExpanded` and the five-argument `Session.openLink`. The npm source check alone cannot establish Android compatibility. Use a matching [Moksha checkout](https://github.com/nirvanacp/moksha), JDK 17, Android SDK Platform 37 and Go 1.26.2. Set `ANDROID_HOME` to the Android SDK directory. Follow the platform's build guide for the native toolchain.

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
