# Hacker News integration

## Pages and navigation

[page.ts](../page.ts) starts the [page module](../src/page/module.ts) once. It uses [adapter functions](../src/adapter) and publishes keyed feeds through [start.ts](../src/page/start.ts). [src/page.ts](../src/page.ts) adds direct DOM readers for tests only. Keep extraction and command guards in the page module. Render only data the site supplies or the applet can derive locally.

The primary context owns Hacker News. Match list paths and queries, discussion IDs and part numbers before accepting rows. Preserve parent and depth when paging. A long comment can arrive truncated. Keep the link to its full text and the website fallback for the rest of a thread. Find and the hiring filters cover loaded rows only.

Search starts a separate Algolia context on demand. [The search reader](../src/page/search.ts) checks the endpoint, index, query, filters and page before using a copied search response. Use the rendered results when the response cannot establish the filters. Discard late results when the query changes. Search never proves a Hacker News identity.

Keep the discussion and article targets separate. The text reader displays Hacker News posts. Outside articles open without the Hacker News session, with optional story context or in the system browser. Back leaves the website before moving through applet history. A shared URL is a suggestion. Require a tap before changing a draft. Incoming links may open public reads only.

[Reader](../src/main/java/applet/Reader.kt) can restore a visit at its scroll position while refreshing. In-memory visit previews require the same owner and path and expire after 15 minutes. The separate public list preview lasts up to five minutes. The launch feed allows only selected public fields. Exclude private routes, form contents and action permissions from previews.

## Account proof and actions

A username identifies the current account, `false` means signed out and `null` means the site has supplied no proof. Keep credentials and challenges on the visible site. Recheck ownership on return and after document replacement. Hide private data and reject stale deliveries immediately when proof changes.

Require an explicit action, the current owner, the exact target and the site's own control. Keep tokens on the page. A missing row cannot confirm a vote or hide. Check [toggle evidence](../src/page/evidence.ts) for the matching inverse control. Offer Unhide only with current evidence for that owner and item.

[Actions](../src/main/java/applet/Actions.kt) records the operation key under the verified owner before dispatch, including scroll commands. Reconcile the receipt before another attempt. Save the review decision before acknowledging it. Retry only the acknowledgement after an interrupted review. Never replay a write on restoration.

[Drafts](../src/main/java/applet/Draft.kt) preserve local edits on revision conflicts. Compare a post with the current form before submitting. A reply goes to Hacker News for final review and submission. Opening the form cannot establish that the reply was sent.

## Private data

Saved uses the bundled `library` service, SQLite and the `hn` namespace. A decimal item ID identifies a bookmark. Guests and signed-in readers share this installation's library. Saving cannot vote or favorite. Search history has separate guest and verified account scopes. Reading marks and mute rules stay on the device.

Folders implement the spec's categories. Removing a membership keeps the item and its note. Deleting a folder keeps its items. Preserve service revisions on edits. Read short notes from the service note field and longer notes from the same item's snapshot. Include the longer note in local search text. Notes never go to the site.

Exports are readable files. Omit notes by default. Only the backup format supports restore. Treat imported fields and links as untrusted. Reuse folders by name, skip saved IDs and retain completed rows if interrupted. Selecting the file again resumes by skipping those rows. Uninstalling or clearing app data erases the local library. The retired computer backend supplies no migration.

## Provenance and comparisons

The [icon artwork](../assets/icon.png) uses Y Combinator's favicon tile. Preserve the original [source image](../assets/yc.png) and the historical [published artifacts](../published) byte for byte.

The web reference at `589d188` used the shipped bundle with SHA-256 `066e7cf8fa4e92a49e72e1f14bf341a2a790d28468a821330d5acfbec6a02625`. A local rebuild differed in the build timestamp. Use the shipped bytes for comparisons. Retrieve the original case IDs and observations with `git show 865101f:.specs/acceptance.archive.md`. Run paired cases with the same synthetic inputs, viewport, theme and font scale. Earlier public reads, offline saves and fixture passes apply only to the builds observed.
