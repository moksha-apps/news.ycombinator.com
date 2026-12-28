# Hacker News tasks

[The spec](SPEC.md) defines the target. Checked entries describe behavior confirmed in source or named checks. Android execution is tracked separately below. Site actions require current proof and controlled fixtures.

## 1. Identity and guest access

- [x] ✅ Distinguish a verified account, a signed-out page and missing proof in the page reader. The adapter tests cover all three.
- [x] ✅ Offer public reading, search and local saves without an account. Open site sign-in for protected actions and ask for confirmation on sign-out.
- [ ] Check registration constraints, password recovery and human verification on the visible site. Keep credentials out of the applet.
- [x] ✅ On Dev build `7180a0a`, signing in on the site returned to You and allowed access to My comments.
- [ ] Verify expiry, reauthentication and sign-out. Return to the intended item without replaying an action. Hide private lists and keep local saves available.

## 2. Story lists and reading

- [x] ✅ Mark the active destination in the bottom bar across Stories, Search, Saved and You. Open New post from the Stories header and More lists from its menu.
- [x] ✅ Underline the selected tab among Top, New, Best, Ask, Show and Jobs. When the tabs overflow, request a scroll to the active tab on selection or resize.
- [x] ✅ Read story metadata by item ID and follow the site's More link.
- [x] ✅ Swipe between the six main lists without voting or saving a row.
- [ ] Verify New page order and 30-item boundaries.
- [x] ✅ On the [Samsung Dev build](#samsung-dev-check), Jobs loaded live hiring rows. Tapping the second title opened its discussion with Read and Comments. Read opened the corresponding external job page.
- [ ] Check the job details against the original listing, verify where Comments leads and confirm that Jobs omits unavailable actions.
- [x] ✅ Show the title above the source, author and age when available. Show the number of new comments beside the discussion count. Open the discussion from the row and the article from its own button.
- [x] ✅ Offer Show guidelines, monthly hiring, domain lists and earlier discussions.
- [x] ✅ Offer Save, copy and share for the appropriate item or link. Show upvote, unvote, hide or flag only where the site offers the action.
- [x] ✅ Add or remove public favorites for stories and comments. Source tests require the current owner, exact item and inverse control.
- [x] ✅ In synthetic tests the adapter confirmed votes, Hide, Unhide and Flag only after the matching inverse control appeared. Duplicate or opposing moderation controls leave the outcome uncertain.
- [x] ✅ A missing story row leaves moderation and favorite results unconfirmed in the adapter tests.
- [ ] Check votes, favorites, Hide, Unhide and Flag through the Android UI on controlled pages. Verify recovery when evidence disappears. Live writes remain unverified.
- [x] ✅ Offer a text reader for Hacker News posts, adjustable text size, optional context over outside pages and system browser handoff.
- [x] ✅ Offer Wayback Machine lookup for eligible public links. Exclude URLs with credentials or queries and omit fragments.
- [x] ✅ Package Reader view and text sizing for readable HTTPS articles in isolated WebView pages.
- [x] ✅ On Dev build `7180a0a`, Reader opened an outside HTTPS article and A+ enlarged the text. Back restored the original page, then Top.
- [ ] Check unreadable articles and browser handoff when shared GeckoView cannot open an isolated link.
- [x] ✅ Keep a one-line source title while scrolling down an outside page in WebView. Restore the details on a reverse drag or at the top.
- [x] ✅ On the Samsung phone, the external job page had an `AppletSheet` header that measured 1080 × 180 px before scrolling, 1080 × 127 px after scrolling down and 1080 × 180 px after a reverse swipe. Tapping the expanded header restored the original discussion.
- [x] ✅ In a separate check, Android Back returned from the job page to the discussion. A second Back restored Jobs with the visible rows in their original positions.
- [x] ✅ The external link icon on the same Jobs row opened the same page directly. Pressing Back once restored Jobs without shifting the visible rows.
- [x] ✅ Show the PDF filename and linked page number when available. Offer browser handoff for PDF downloads.
- [ ] Check PDF handoff and cancellation with and without a viewer. Verify that returning restores the original discussion and vote target.

## 3. Special lists and hiring

- [x] ✅ Offer dated front pages, Active, Second chance, all Ask and Show, new contributors, Classic, launches, comment lists and leaders. Open highlights and top colors on the site.
- [x] ✅ Keep directory feeds separate from the launch list. The source tests check route keys.
- [x] ✅ Filter loaded top-level hiring comments locally by text, location, remote, on-site or contract. Show a heading and excerpt with links to the comment and other months.
- [ ] Verify directory destinations and comment context. Check employer and role extraction on varied headings.

## 4. Discussion and writing

- [x] ✅ Read thread parts in order with parent IDs and depths. Mark oversized comments and offer the full text on the site.
- [x] ✅ Fold branches, jump between roots, open deep branches, visit parents and authors, search loaded text or authors and sort whole branches newest first.
- [x] ✅ Filter loaded replies by publication time since the previous visit. Leave undated replies unmarked.
- [x] ✅ Show how many comments Find searches and distinguish previews from live results. Load one more part on request, retaining the query and hiring filters. Leave other pages outside the search.
- [ ] Verify that repeated taps cannot skip a part and that a failed load can retry without losing filters.
- [x] ✅ In synthetic polls the adapter identified each choice separately and disabled voting when its link was absent. Only a visible, unambiguous Undo for the selected option confirmed a vote.
- [ ] Check poll voting through the Android UI on controlled pages, including unavailable choices and inconclusive results.
- [x] ✅ Offer comment upvote or unvote when available, copy text, share a link and save a comment privately.
- [x] ✅ Open the item on Hacker News for downvote, flag or vouch review when the site offers that control.
- [x] ✅ Open a reply draft for a story or comment, including the first comment. Insert italics, code, links and paragraphs. Preserve interrupted edits and hand off to the site for final review.
- [x] ✅ Preview formatting locally and open formatting help. After site review, link to a single matching direct reply or explain that loaded replies are inconclusive. Keep the draft without resending.
- [x] ✅ Offer owners site review for editing or deleting their own stories and comments when the controls are present.
- [ ] Check the proposed two-hour edit limit, deletion after a reply and final confirmation on the site.

## 5. Submission

- [x] ✅ Prepare link and text-only posts, accept optional text, validate web links and show a title counter. Offer earlier submissions and guidelines.
- [x] ✅ Let readers accept or dismiss an incoming URL and use its supplied title when the draft title is empty. Save unfinished drafts and resolve conflicting edits explicitly.
- [x] ✅ Compare the draft with the site form before offering submission. Source tests cover form filling and a rejected post.
- [x] ✅ Suggest a title from a manual URL. Limit manual and shared titles to 80 UTF-16 units without splitting a surrogate pair.
- [ ] Verify link and question submission through controlled forms, including title limits, rejection and recovery.

## 6. Archive search

- [x] ✅ Use a separate Algolia context. Offer all results, stories, comments, Ask, Show, Launch, jobs and polls. Choose popularity or date, all time, day, week, month, year or custom dates.
- [x] ✅ Clear filters, page results, share a search and open the original site. Save, reopen and remove queries. Keep recent searches opt-in and clearable by owner.
- [x] ✅ Combine author, thread, points and comment filters. Check domains against links on each result page. Offer syntax examples and historical top lists.
- [x] ✅ Link comment hits to their story and parent when available.
- [ ] Verify the original comment in context, delayed responses, page changes and Back after changing filters.
- [x] ✅ Edit a saved query in place. Save search type, order, preset period, page size, body and username matching and typo preferences.

## 7. Private library

- [x] ✅ Save stories and comments locally. Hold Save on a story to edit folders and a private note. Browse All, Unfiled and individual folders. Search saved items.
- [x] ✅ Create, rename, recolor and delete folders. Reject case-insensitive duplicate names and offer six colors. Move folders up or down and move contents while retaining other memberships.
- [x] ✅ Drag folders to reorder. Sort by save date, story date, points or author. Reuse one index for the current folder and query across all three ranked orders. Keep ties in service order and missing values last.
- [x] ✅ Match a stable full sort in all three ranked orders at eight synthetic sizes. At 5,000 items, the host model counted 50 service reads instead of 190 to load the first page of each order.
- [x] ✅ Show folders in the user's manual order in the save, bulk filing, default folder and import pickers.
- [x] ✅ Match the trimmed Saved query as a literal substring of stored search text, notes or the item's folder names. Escape `%`, `_` and `\` so they match literally. The note field ignores case only for ASCII letters.
- [x] ✅ Edit or clear one searchable note up to 1,000 code points. Read older short notes and keep longer notes in the local snapshot.
- [x] ✅ File multiple items, remove a membership without deleting the item, undo a single removal and confirm permanent bulk removal or clearing. Warn about uninstall loss.
- [x] ✅ Confirm removal of a bookmark with a note. Estimate item and folder storage separately from database overhead.
- [ ] Verify offline reopen, concurrent edits and note removal. Check sort order after writes and measure large-list latency on Android.
- [x] ✅ Offer HTML, CSV and backup export through the system picker. Omit notes by default. Validate backup links, reuse folders, count restored and skipped items and skip existing IDs on restart.
- [x] ✅ Backup restore updates saved IDs after each successful write. It skips the per-item count refresh and requests a final reload on completion, cancellation or failure.
- [x] ✅ The extracted Kotlin test ran on the host with the production [SavedIds](src/main/java/applet/Library.kt) class. A duplicate left 2,500 unique IDs. Single and bulk removal left 2,497. Earlier snapshots stayed unchanged after replacement and clearing.
- [x] ✅ After four warmups, the median time to add 2,500 synthetic IDs across 11 timed host runs fell from 42.45 ms to 0.79 ms. This measured only index operations and excluded storage and Android rendering.
- [ ] On Android, check folder counts against the saved items after a restore finishes, stops or fails partway through. Reopen the backup and verify that completed items count as duplicates.
- [ ] Verify backup round trips with and without notes, malformed files and duplicate IDs. Check existing notes and folder colors after restore.
- [x] ✅ Copy favorites or upvoted stories to Unfiled or a folder without changing the site. Skip already saved item IDs and count them separately from additions and failed saves. Keep completed saves on stop and resume at the interrupted page. Offer first-page checks at launch.
- [ ] Verify signed-in imports, duplicate note preservation, stop and resume, launch checks and account changes mid-import.

## 8. People and replies

- [x] ✅ Show profile age, karma, biography, posts, comments and favorites. Offer the owner their submissions, comments, upvotes and hidden stories. Offer Unhide with fresh evidence.
- [x] ✅ Label replies to the current reader when the parent is loaded. Reopen or discard an individual draft.
- [x] ✅ Group direct replies with the reader's comment and available story context on the latest page. Offer all or new replies.
- [x] ✅ List drafts by owner and open the site for profile edits or password changes.
- [ ] Verify access to drafts and private lists after an account switch. Check profile and password handoff.

## 9. Site and phone preferences

- [x] ✅ Default to the Moksha theme and offer Classic Light and Classic Dark. Use Zen Maru Gothic for story titles and IBM Plex Mono for code.
- [x] ✅ On Samsung Dev build `ba65017`, sampled Settings background pixels matched Moksha, Classic Dark, Classic Light and then Moksha again.
- [ ] Restart the app after changing the theme. Check that Settings, Stories and Search retain the selected background.
- [x] ✅ Let readers choose the opening list, text size, link destination, text-post reader preference and source panel setting.
- [x] ✅ Track up to 500 story counts locally. Toggle read dimming and new-comment counts and clear history. Mute or unmute people, domains and title terms.
- [x] ✅ Select a default folder or ask on each save. Keep guidelines and FAQ accessible.
- [x] ✅ Offer Refresh, View website, Settings and Moksha Settings in the Stories header menu.
- [x] ✅ Link to the site profile for time limits and comment delay. Show a return time when a break notice gives a duration.
- [x] ✅ Clear in-memory previews without erasing bookmarks, notes or drafts. Show the installed version and link to releases and site contact.
- [ ] Verify timed breaks, retry after expiry and delayed comment visibility on controlled pages.
- [x] ✅ Choose a frequency for per-account checks of replies, submission comment counts and saved searches. While the applet is open, establish a baseline and show changes on the latest page.
- [x] ✅ A live reply check on Dev build `7180a0a` completed with no entries.
- [ ] Verify populated results, repeat checks, new matches and cancellation on account loss.

## Recovery and verification

- [x] ✅ Keep the synthetic account switch across reload in `voteAndSwitchAccount`. The earlier nine-case Standalone run verified dismissal of the original review and proof of the new owner.
- [x] ✅ At `ba65017`, source checks, all 33 page tests and the default Dev build passed. The packaged service and browser trust file matched their inputs.
- [x] ✅ All 25 Android interaction cases compiled at `246f91f`. The earlier 15-case suite passed on Android.
- [x] ✅ The packaged bookmarks Wasm and digest, browser trust file, Reader script, four font files and both font licenses matched their inputs byte for byte.
- [x] ✅ Visual inspection covered isolated Layoutlib host renders of Top, Search and a discussion at 390 × 844 dp with synthetic stories.
- [x] ✅ The Standalone Dev lint report before the narrow-tab fix showed 0 errors and 29 warnings.
- [ ] Run the [25-case interaction suite](src/androidTest/java/applet/InteractionTest.kt) on Android, including saved ID snapshots, Find and narrow tabs. At 160 dp, check that selecting Top, Jobs and Top again keeps the selected tab visible.
- [ ] Verify swiping both ways and resizing with large text in all three themes. Check the selected tab and underline, header menu and story controls.
- [x] ✅ Default to Android WebView with debug mode off. Preserve existing browser preferences.
- [x] ✅ On Samsung, Dev build `6cbd688` with the default WebView exposed the Top, Stories, Comments, Search, Saved and Settings labels within 10 seconds. This check covered label visibility only.
- [x] ✅ Earlier phone checks covered signed-out Top in both engines, switching both ways and archive search in shared GeckoView. After the list import update, Dev build `7180a0a` loaded guest stories in WebView and returned matching archive results for `Linux`.
- [ ] Verify browser recovery, signed-out settings, Back, rotation, TalkBack and reduced motion.
- [x] ✅ Recognize standalone break, rate-limit and flagged-item notices. Clear previews and stop imports and activity checks. Source tests distinguish breaks and rate limits from quoted text.
- [ ] Check signed-out You, FAQ and Comments destinations, refresh, offline retry and expired previews. Verify that delays, missing items, closed discussions and site changes remain distinct from site notices.
- [ ] Exercise account changes in flight, process death after dispatch, receipt acknowledgement and reply draft recreation. Verify no stale data or second write.
- [ ] Check eligibility against the controls on synthetic pages, including dead stories, Undo and proposed 30-point flag and 500-point downvote thresholds. Never infer permission from points alone.
- [ ] Before any combined private archive, verify that the platform tool reads the root manifest and APK output paths. Its current nested layout assumption blocks that workflow.
- [ ] For outstanding [historical comparisons](docs/site.md#provenance-and-comparisons), record paired outcomes by original case ID. Keep unmatched observations separate.

### Samsung Dev check

- [x] ✅ The Dev APK built from `65d8b93` with Moksha SDK `b996e3f` matched the installed signing certificate and updated in place. The applet code was unchanged since `246f91f`.
- [x] ✅ The home screen showed story rows and the Top, New, Best, Ask, Show and Jobs labels.
- [x] ✅ Moksha Settings listed WebView, GeckoView and both font licenses. Opening [Zen Maru Gothic](src/main/assets/licenses/zenmarugothic-OFL.txt) showed its copyright and the words "SIL Open Font". Back returned to Moksha Settings and then to Top.
- [ ] Open both notices offline, including [IBM Plex Mono](src/main/assets/licenses/ibmplexmono-OFL.txt). Scroll to the end of each and compare the text with the bundled files.
- [ ] Check which browser is active and whether GeckoView is available on this build. If available, switch both ways and verify live stories, discussion and article links after each switch.
- [x] ✅ In one cold launch of the debuggable Dev build, Android reported first display at 2,778 ms and classified 21 of 23 frames as janky in the first 10 seconds. Network conditions varied.
- [ ] Repeat cold launches under comparable conditions. Record first display, first live story and first enabled action separately. Keep the first launch after an update separate from later runs.

### Samsung Dev navigation and Jobs scrolling

- [x] ✅ Dev build `ba65017` updated in place with the same signing certificate. The check covered Jobs, Search, opening Settings from You and going Back. Returning to Stories showed Jobs.
- [x] ✅ Android `gfxinfo` recorded three runs per debuggable build after one warmup each. Each run used two pairs of up and down swipes on live Jobs, starting with the same visible rows on the same phone.

| Build | Janky frames / total by run | Median janky frame share | Median of reported 95th percentile frame times |
| --- | --- | ---: | ---: |
| `c32921a` | 177/223, 198/229, 188/234 | 80.34% | 36 ms |
| `ba65017` | 157/223, 180/224, 178/226 | 78.76% | 40 ms |

The results were mixed. The median share of janky frames fell while the 95th percentile measure rose. Tracing was off, network conditions varied and compilation state was uncontrolled. These runs establish no speedup.
