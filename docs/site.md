# Hacker News integration

## Pages and navigation

[page.ts](../page.ts) starts the [page module](../src/page/module.ts) once. It uses [adapter functions](../src/adapter) and publishes keyed feeds through [start.ts](../src/page/start.ts). [src/page.ts](../src/page.ts) adds direct DOM readers for tests only. Keep extraction and command guards in the page module. Render only data the site supplies or the applet can derive locally.

The primary context owns Hacker News. Match list paths and queries, discussion IDs and part numbers before accepting rows. Preserve parent and depth when paging. A long comment can arrive truncated. Keep the link to its full text and the website fallback for the rest of a thread. Find and hiring filters work on the rows read so far. Find can request more parts. [The item feed](../src/page/hn.ts) separates parts of one document from the site's next page. A reading ID ties the parts together. Treat `tops` as page-local. Zero can mean unknown. A first page with no omitted comments and no next page can establish a whole-thread count. A repeated next page stops automatic paging and leaves Load more available.

Search starts a separate Algolia context on demand. [Archive reads](../src/page/archive.ts) publish counts and hits together. [The page reader](../src/main/java/applet/ReaderRows.kt) requires a complete, fresh answer and limits the search document to two concurrent reads. Every attempt gets a distinct feed key. The token stays out of the request to Algolia. [The original search page](../src/page/search.ts) checks the endpoint, index, query, filters and page before using a copied search response.

Search never proves a Hacker News identity. Partial words can reach Algolia after a pause. Cancel a pending read when the words, filters, view or proof change. Submitting unchanged words reuses the same request. A return within two minutes can reuse matching results in memory under the same owner. Never renew their age on return. [Earlier discussions](../src/main/java/applet/Earlier.kt) checks up to 50 results per query for title and eligible link, excludes the current story and merges by ID. A missing response leaves the search incomplete. An empty result does not rule out older matches.

Keep the discussion and article targets separate. The text reader displays Hacker News posts. Outside articles open without the Hacker News session, with optional story context or in the system browser. The [article panel](../src/main/java/applet/ArticlePanel.kt) belongs to one original story. It reads a short public preview only when expanded. The preview request omits credentials, checks the story ID and accepts at most 14 comments. The presence of a reply link or form can offer the composer. Only the current live document can authorise an action. The reader setting requests an initial text size for article links independently of the panel. Each open has its own progress and return target. A failed open can still offer the discussion. Back collapses the preview, then leaves the website before moving through applet history. A shared URL is a suggestion. Require a tap before changing a draft. Incoming links may open public reads only. A numeric comment fragment selects a row after opening the validated thread. The fragment never reaches the page request. In-app archive links must name a supported search route with bounded fields and no repeated keys. An unresolved post can lead to the current owner’s submissions list. Review never counts as publication.

[Reader](../src/main/java/applet/Reader.kt) can restore a visit at its scroll position while refreshing. In-memory visit previews require the same owner and path and expire after 15 minutes. The separate public list preview lasts up to five minutes and is unavailable to a verified account. The launch feed allows only selected public fields. Exclude private routes, form contents and action permissions from previews.

### Website pages and form exits

[Fixed text handling](../src/page/fixed.ts) recognises seven Hacker News paths. They are `/newsguidelines.html`, `/newsfaq.html`, `/formatdoc`, `/newswelcome.html`, `/showhn.html`, `/security.html` and `/bookmarklet.html`. It adds a missing mobile viewport and limits wide content only on plain documents without forms, fields, frames, embedded content, editors or custom or shadow elements. The [public reader](../src/page/reading.ts) fetches these paths and individual long comments without credentials or redirects. It rejects a comment whose parent ID differs and keeps text chunks in order within feed limits. The [reading sheet](../src/main/java/applet/ReadingSheet.kt) requires the full answer. Done, Close and Back leave the underlying list or draft in place. A failed read offers Retry and the original page. This read never establishes a session or an action permission.

The reading sheet can reuse one complete in-memory copy each of Show HN rules, Guidelines and FAQ for five minutes. Each copy has at most 1,000 parts and 96 KiB of encoded text. The batch reader builds it off the UI thread. The sheet checks the exact target, foreground and cache generation before accepting it. Dismissal cancels the read. Account changes, site interruptions and Clear these pages invalidate copies. Comments and failures never enter the cache.

[Form checks](../src/page/forms.ts) compare the completed document with the original or known filled values. The applet asks before leaving if the page could hold edits or the check is inconclusive. A replacement process cannot restore text typed only on the website.

## Account proof and actions

A username identifies the current account, `false` means signed out and `null` means the site has supplied no proof. Keep credentials and challenges on the visible site. Recheck ownership on return and after document replacement. Hide private data and reject stale deliveries immediately when proof changes.

A page without an account header cannot establish sign-out. The applet can return to a page that identifies the reader. When proof and rows come from different documents, it can read the page again. [Profile reads](../src/page/people.ts) check both the foreground and fetched pages for private settings. Latest reads a separate public comments page. Leaders reads only public names and karma. Neither establishes foreground identity. A publication lookup on an unnamed form needs the fetched page to prove its own owner and rejects conflicting foreground proof.

### Reading limits

A standalone Hacker News break interrupts navigation. Only a clear wait or remaining duration gives a return time. A visit length alone cannot establish when reading resumes. A retry still needs a new response. Only Hacker News can change the account setting.

[VisitLimit](../src/main/java/applet/VisitLimit.kt) keeps an optional timer in this installation’s appearance preferences. It counts visible time across short absences and counts down a break even while the applet is closed. It uses elapsed time in the current process and a wall clock checkpoint after restart. A forced exit before Android reports that the applet stopped can count time away as part of the visit. The timer stores durations and timestamps without an account name, page, draft or website control. It never edits the site or dismisses a site notice.

### Where changes happen

Every site effect in [Actions](../src/main/java/applet/Actions.kt) is off. Dispatch checks the switch again. The separate movement commands only scroll. Adapter handlers and synthetic tests do not enable live changes. Story and comment votes, poll choices, favourites, Hide, flags, downvotes, vouching and reversals go to Hacker News. The reader also finishes replies, posts, edits, deletions, profile changes, password changes and logout there.

The November 9, 2026 phone record in `fc35ccf:.specs/acceptance.archive.md` covered votes in both directions, one story submission and sign-out followed by sign-in. It recorded outcomes without the markup. No comment was submitted. It cannot establish a current vote or inverse control. In particular, distinguish unvote from undoing a downvote.

Before enabling any operation, review that direction separately. Require an explicit choice, matching account and document, exact target, unique visible control, starting state and a single recorded attempt. For a poll, identify the option as well as the story. Require positive resulting state for the same target. [Toggle evidence](../src/page/evidence.ts) checks the inverse control. A missing row, a redirect or a timeout proves nothing. Keep all authorisation values on the page.

### Hide controls observed on December 29, 2026

[The strict reader](../src/adapter/moderation.ts) uses `seenHide` to recognise these controls. All use the same-origin `/hide` path. The query has one matching item ID, one nonempty authorisation field and one nonempty return destination. Only the reverse direction adds `un=t`. No other or repeated parameters qualify.

| Document | Visible label | Classes | What was observed |
| --- | --- | --- | --- |
| Front page without a query | `hide` | `clicky hider` | Forward link only. Nobody verified the result of pressing it. |
| Exact item page | `hide` or `un-hide` | None | Manual website action and reversal, including the return to the item. |
| Current owner's Hidden list | `un-hide` | None | The matching row agreed with the hidden item. |

The document must have one visible account name, no base override and one matching submission row. Its following metadata row must contain one visible candidate without an inline click handler. Ambiguous or concealed alternatives fail the check. A front-page reverse link and a separate `/unhide` path do not qualify. The prepared one-use press is restricted to a fresh, uncovered front-page control in the same document. No caller arms it. The item and Hidden observations do not establish an in-place front-page change or a native Undo.

### Interrupted actions and drafts

An earlier action can leave an owner-specific record. While dispatch or lookup is unsettled, a delay can start again after another lookup or a proof change. There is no fixed deadline measured from the tap. A failed record lookup can keep actions on hold until retry. Review an unreadable or older record explicitly. Opening the exact story or checking Hidden can supply fresh evidence. A reader acknowledging review does not establish that the site changed. Recovery never replays a write.

[Drafts](../src/main/java/applet/Draft.kt) store revisions separately from the [target list](../src/main/java/applet/DraftIndex.kt). Healthy copies can reconcile automatically. Repair of a damaged list requires a tap and preserves a copy. Damaged files share a 1 MiB limit. If the new copy would exceed it, repair stops. If both copies lack a new reply when the process stops, reopening its parent can rediscover it. A missing or closed parent can prevent that route. The latest unconfirmed edit can be lost.

[Formatting preview](../src/main/java/applet/DraftPreview.kt) treats two leading spaces as code. It approximates rendering locally. [Composer](../src/main/java/applet/Composer.kt) copies a reply for the matching form. [Posting](../src/main/java/applet/Posting.kt) opens the site's submission form with title and link and copies any body. A loose duplicate match can warn before opening. It cannot confirm publication.

A new matching submission or direct reply under the same owner can resolve a recorded attempt. Compare the baseline, target and full content. The text comparison preserves paragraph breaks, emphasis and link destinations. Code or strong emphasis cannot prove a match. The site’s treatment of code indentation is unverified. Missing coverage, ambiguous matches or incomplete text call for review. Identical publications cannot establish which attempt produced them. Only an explicit untouched marker and matching fields allow confirmed publication to clear the words. Later edits and legacy words without that marker survive.

## Private data

Saved uses the bundled `library` service, SQLite and the `hn` namespace. A decimal item ID identifies a bookmark. Guests and signed-in readers share this installation's library. Saving cannot vote or favorite. Search history has separate guest and verified account scopes. Reading marks and mute rules stay on the device.

Folders implement the spec's categories. Removing a membership keeps the item and its note. Deleting a folder keeps its items. Preserve service revisions on edits. Read short notes from the service note field and longer notes from the same item's snapshot. Include the longer note in local search text. Notes never go to the site.

Exports are readable files. Omit notes by default. Only the backup format supports restore. Treat imported fields and links as untrusted. Reuse folders by name, skip saved IDs and retain completed rows if interrupted. Selecting the file again resumes by skipping those rows. Uninstalling or clearing app data erases the local library. The retired computer backend supplies no migration.

## Provenance and comparisons

The [icon artwork](../assets/icon.png) uses Y Combinator's favicon tile. Preserve the original [source image](../assets/yc.png) and the historical [published artifacts](../published) byte for byte.

The web reference at `589d188` used the shipped bundle with SHA-256 `066e7cf8fa4e92a49e72e1f14bf341a2a790d28468a821330d5acfbec6a02625`. A local rebuild differed in the build timestamp. Use the shipped bytes for comparisons. Retrieve the original case IDs and observations with `git show 865101f:.specs/acceptance.archive.md`. Run paired cases with the same synthetic inputs, viewport, theme and font scale. Earlier public reads, offline saves and fixture passes apply only to the builds observed.
