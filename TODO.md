# Hacker News tasks

[The spec](SPEC.md) defines the target. Checked entries describe behavior confirmed in source or named checks. Android execution is tracked separately below. Site actions require current proof and controlled fixtures.

## 1. Identity and guest access

- [x] ✅ Distinguish a verified account, a signed-out page and missing proof in the page reader. The adapter tests cover all three.
- [x] ✅ Offer public reading, search and local saves without an account. Open site sign-in for protected actions and ask for confirmation on sign-out.
- [ ] Check registration constraints, password recovery and human verification on the visible site. Keep credentials out of the applet.
- [ ] Verify sign-in, expiry, reauthentication and sign-out. Return to the intended item without replaying an action. Hide private lists and keep local saves available.

## 2. Story lists and reading

- [x] ✅ Offer Top, New, Best, Ask, Show and Jobs as list selectors. Read story metadata by item ID and follow the site's More link.
- [x] ✅ Swipe between the six main lists without voting or saving a row.
- [ ] Verify New page order and 30-item boundaries. Check job details and unavailable actions on Jobs.
- [x] ✅ Open the discussion from the row and the article separately. Offer Show guidelines, monthly hiring, domain lists and earlier discussions.
- [x] ✅ Offer Save, copy and share for the appropriate item or link. Show upvote, unvote, hide or flag only where the site offers the action.
- [x] ✅ Add or remove public favorites for stories and comments. Source tests require the current owner, exact item and inverse control.
- [ ] Verify votes, favorites, hide, unhide and flag with synthetic controls, including missing evidence.
- [x] ✅ Offer a text reader for Hacker News posts, adjustable text size, optional context over outside pages and system browser handoff.
- [ ] Add reader view for outside articles, archived copies and a source panel that tucks on scroll and expands for comments.
- [ ] Show file and page context for PDFs. Keep votes and reader actions tied to the story after navigation.

## 3. Special lists and hiring

- [x] ✅ Offer dated front pages, Active, Second chance, all Ask and Show, new contributors, Classic, launches, comment lists and leaders. Open highlights and top colors on the site.
- [x] ✅ Keep directory feeds separate from the launch list. The source tests check route keys.
- [x] ✅ Filter loaded top-level hiring comments locally by text, location, remote, on-site or contract. Show a heading and excerpt with links to the comment and other months.
- [ ] Verify directory destinations and comment context. Check employer and role extraction on varied headings and make coverage of unloaded entries clear.

## 4. Discussion and writing

- [x] ✅ Read thread parts in order with parent IDs and depths. Mark oversized comments and offer the full text on the site.
- [x] ✅ Fold branches, jump between roots, open deep branches, visit parents and authors, search loaded text or authors and sort whole branches newest first.
- [x] ✅ Filter loaded replies by publication time since the previous visit. Leave undated replies unmarked.
- [ ] Decide how Find should cover unloaded parts.
- [x] ✅ Show poll options with their own vote targets. Source tests check choice IDs.
- [ ] Verify poll vote outcomes and unavailable choices on controlled pages.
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
- [x] ✅ Drag folders to reorder. Sort by save date, story date, points or author across matching pages. Put missing values last.
- [ ] Decide picker order and substring matching.
- [x] ✅ Edit or clear one searchable note up to 1,000 code points. Read older short notes and keep longer notes in the local snapshot.
- [x] ✅ File multiple items, remove a membership without deleting the item, undo a single removal and confirm permanent bulk removal or clearing. Warn about uninstall loss.
- [x] ✅ Confirm removal of a bookmark with a note. Estimate item and folder storage separately from database overhead.
- [ ] Verify offline reopen, concurrent edits, note removal and sorting on large paged lists.
- [x] ✅ Offer HTML, CSV and backup export through the system picker. Omit notes by default. Validate backup links, reuse folders, count restored and skipped items and skip existing IDs on restart.
- [ ] Verify file round trips with and without notes, malformed files, interruption and duplicate IDs. Confirm what happens to existing notes and folder colors.
- [x] ✅ Copy favorites or upvoted stories to Unfiled or a folder without changing the site. Count additions, duplicates and failures. Keep completed saves on stop and resume at the interrupted page. Offer first-page checks at launch.
- [ ] Verify signed-in imports, duplicate note preservation, stop and resume, launch checks and account changes mid-import.

## 8. People and replies

- [x] ✅ Show profile age, karma, biography, posts, comments and favorites. Offer the owner their submissions, comments, upvotes and hidden stories. Offer Unhide with fresh evidence.
- [x] ✅ Label replies to the current reader when the parent is loaded. Reopen or discard an individual draft.
- [x] ✅ Group direct replies with the reader's comment and available story context on the latest page. Offer all or new replies.
- [x] ✅ List drafts by owner and open the site for profile edits or password changes.
- [ ] Verify access to drafts and private lists after an account switch. Check profile and password handoff.

## 9. Site and phone preferences

- [x] ✅ Offer the Moksha theme, Classic Light and Classic Dark, opening list, text size, link destination, text-post reader preference and source panel setting.
- [x] ✅ Track up to 500 story counts locally. Toggle read dimming and new-comment counts and clear history. Mute or unmute people, domains and title terms.
- [x] ✅ Select a default folder or ask on each save. Offer Moksha Settings, Refresh, the original website, guidelines and FAQ.
- [ ] Respect site time limits and delayed comments. Show when a timed break ends. Offer storage cleanup, version checks and site contact.
- [x] ✅ Choose a frequency for per-account checks of replies, submission comment counts and saved searches. While the applet is open, establish a baseline and show changes on the latest page.
- [ ] Verify first and repeat checks, new matches and cancellation on account loss. Private activity remains unverified.

## Recovery and verification

- [x] ✅ Keep the synthetic account switch across reload in `voteAndSwitchAccount`. The earlier nine-case Standalone run verified dismissal of the original review and proof of the new owner.
- [x] ✅ Pass 30 source tests, the default Dev build and lint. Compile 20 Android cases. The earlier 15-case suite passed on an emulator.
- [ ] Run the current [20-case interaction suite](src/androidTest/java/applet/InteractionTest.kt) on an assigned emulator. Require a fresh report without failures or skips.
- [x] ✅ On a physical Dev install, load signed-out Top in Android WebView and shared GeckoView and switch both ways. A public Algolia search returned matching stories in GeckoView before the list import update.
- [ ] Recheck search after the import update. Verify browser recovery, signed-out settings, Back, rotation, narrow layouts, TalkBack, large text and reduced motion.
- [ ] Check signed-out You, FAQ and Comments destinations, refresh, offline retry and expired previews. Distinguish delays on lists, linked pages and search from rate limits, changed markup, missing or flagged items and closed discussions.
- [ ] Exercise account changes in flight, process death after dispatch, receipt acknowledgement and reply draft recreation. Verify no stale data or second write.
- [ ] Check eligibility against the controls on synthetic pages, including dead stories, Undo and proposed 30-point flag and 500-point downvote thresholds. Never infer permission from points alone.
- [ ] Before any combined private archive, verify that the platform tool reads the root manifest and APK output paths. Its current nested layout assumption blocks that workflow.
- [ ] For outstanding [historical comparisons](docs/site.md#provenance-and-comparisons), record paired outcomes by original case ID. Keep unmatched observations separate.
