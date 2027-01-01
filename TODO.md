# Hacker News delivery and checks

The [product spec](SPEC.md) describes what readers can do. The [interaction priorities](docs/interaction-priorities.md) rank the 93 journeys. The screen and flow tables compare the current source with the full design. A screen can be built while a gesture or a recovery path still needs a phone check.

## Work in priority order

### 1. Protect existing writing and private data

- [ ] Reopen an older reply without a saved author while offline. Confirm that [You.kt](src/main/java/applet/You.kt), [Composer.kt](src/main/java/applet/Composer.kt) and the Keep question call it a draft. Load the parent. A story should produce Comment and a comment should produce Reply. The editor retains that distinction in memory. Recheck the words and target after eviction.
- [ ] Check [Draft.kt](src/main/java/applet/Draft.kt) and [DraftIndex.kt](src/main/java/applet/DraftIndex.kt) with controlled old records, damaged copies, a concurrent first save, disk failure and eviction. Test both sides of the 1 MiB repair limit. Interrupt Keep, Repair, discard, Undo and publication checks before and after each write. Recover the right words by reopening the same parent even when the list lost the entry. Verify that failed saves stay visible, newer edits survive and an interrupted delete cannot silently resurrect or erase another draft.
- [ ] Change account proof before and after a delayed result in [Reader.kt](src/main/java/applet/Reader.kt) and [Stage.kt](src/main/java/applet/Stage.kt). Repeat during Back, a tab swipe, rotation, a lookup, an import and a return from a page without an account header. No private row, badge, preview, action or draft should cross accounts. Public reading and local Saved should still work.
- [ ] Exercise [Posting.kt](src/main/java/applet/Posting.kt), Composer and [Actions.kt](src/main/java/applet/Actions.kt) with delayed, identical, edited, missing and truncated candidates. Kill the process during dispatch, lookup, review and acknowledgement. Require explicit review of uncertain results. Never resend or clear changed or unproven words.

### 2. Finish the editor and check input

- [ ] Open a thread URL with a numeric comment fragment from another app and from a comment. Check a later part, a missing comment, a drag interruption, Back, and a second link to the open thread. Follow an archive link with type, order, page and dates. On controlled pages, return to an unresolved submission after reviewing submissions. Change the owner while a form is open and verify that no review carries over.
- [ ] Tap Top, Show, Best and Top consecutively. Check that distant taps go directly to the selected list. Swipe one tab and reverse the swipe. Load three pages and return to the same row. Open another list during a page request and check that it cannot append to the new list. Verify that an older discussion and job display an absolute date without a second "ago".
- [ ] Repeat an archive search after changing its words and filters. Confirm that only the final attempt supplies suggestions, results and errors. Leave during Show more, return within two minutes and verify the same page and position. Try a site filter that excludes every result from one page. Change accounts during a pending search and check that no earlier rows or words reappear.

- [ ] In landscape at 200% text with the keyboard open, confirm that the reply editor shows a full editable line after scrolling to the top. Tap the shortened parent row and return. In very short windows check the parent and formatting controls below the field. Return to portrait and check selection and cursor position.
- [ ] Confirm on a phone that a swipe starting on the fixed hint scrolls the words. Check short and long text, paste near the limit, whole parent, Keep and View at 88%, 100%, 130% and 200% in portrait and landscape. Verify the bottom edge, focus, selection, keyboard dismissal and hardware keys. The source fixes for the hint and Keep wording have only host evidence.
- [ ] In [Gestures.kt](src/main/java/applet/Gestures.kt), [Overlays.kt](src/main/java/applet/Overlays.kt) and Stage, try double taps on More, delayed sheets, a missing opening control, taps on the shade during entry, drags, interrupted turns and predictive Back. Check short pages and pages with a keyboard. Only the intended control should fire. Check TalkBack focus after movement, accessible exits and individual fades with motion off.

### 3. Verify the reading sheet, leaders and alerts

- [ ] **02/07 and 05/13.** Use Done, Close and Back on the [reading sheet](src/main/java/applet/ReadingSheet.kt). Verify that each returns to Show, About or the same unfinished submission without a leave question. Interrupt a long comment read and try the original page when no text is available. See [Feed.kt](src/main/java/applet/Feed.kt), [Submit.kt](src/main/java/applet/Submit.kt) and [Settings.kt](src/main/java/applet/Settings.kt).
- [ ] **03/15.** Capture one completed phone reading of Leaders with points for all ten leading rows together. An earlier observation described ten but the available image showed four during loading. Check the missing count and ten-minute pause after a failed read in [People.kt](src/main/java/applet/People.kt).
- [ ] **09/08 and 09/09.** [ActivityChecks.kt](src/main/java/applet/ActivityChecks.kt) and Settings offer checks while open. System notification permission is missing. Verify the Android request, denial, later grant and revocation before claiming system alerts. Separately demonstrate delivery with the applet closed, cancellation on account loss and no repeated alerts for the baseline.

### 4. Respect website and platform limits

- [ ] Keep every site write on Hacker News until its exact markup and result have been observed and reviewed, one operation and direction at a time. Record only structural evidence. Require a current owner, document, target, visible unique control, attempt and positive result. Exercise duplicates, delayed dispatch, missing rows and account changes on controlled pages. The [site notes](docs/site.md) explain why even Hide stays off.
- [ ] Reconcile the [Android interaction suite](src/androidTest/java/applet/InteractionTest.kt) with the disabled Hide and vote paths before treating it as acceptance evidence. Decide whether those cases should assert website handoff or run against separately enabled fixtures. Keep account creation, recovery, challenges, submissions, edits and deletions on the visible site. Check real eligibility through supplied controls, never assumed karma or time limits.
- [ ] For **2.3** on a controlled article, check that one tap shows Saved and Add to category in the panel. Open the category picker, check a stored membership and repeat while offline. A failed save should explain the problem there. No receipt for another story should appear.
- [ ] For **4.9**, open a comment menu over the article and in the full discussion. Copy text, cancel Android sharing and reopen the same menu. Check that the private category picker leaves the article open. Open the same comment or its parent in the full discussion. Use a controlled page to check the public favourite handoff.
- [ ] Open an outside article from Stories and Search with the panel on, then off. Send a public item link or share plain text containing one link to the applet. Confirm the outside page disappears before the destination or suggestion opens. Repeat while the page is opening. Back or Stop should leave no failure notice. After changing the article target, verify the earlier request cannot cover the new screen.
- [ ] Reopen an older search result and tap the publisher while the discussion loads. The reply notice should appear below the story actions without moving the link. Check the notice with TalkBack and confirm Reply stays disabled for closed discussions.
- [ ] Open a public article while the first account check is pending. On a controlled fixture, confirm the first guest or verified account can expand the panel and open the full discussion. Lose proof, then verify a different account. The new account must reopen the article to see controls. Check that the first account check leaves an open public guide in place. Send a link to the current item while a guide or whole comment covers it. The sheet should close without adding another Back step.
- [ ] Interrupt a slow article with Back or Stop and repeat with a failed load. Check that Read the discussion opens the right item only when tapped. There should be no second discussion offer when the original discussion is already on screen.
- [ ] Retry a failed article and tap Read the discussion before the page appears. Check the same thread stays in front after the retry settles. Fail two articles in quick succession and check only the second shortcut remains. Changing articles must leave unrelated save confirmations alone.
- [ ] In a controlled account check, open a public article while the previous account is being verified again. Confirm the public discussion shortcut works during the check. Interrupt an action in the panel by losing proof while it closes. The applet should wait for proof before accepting another account action and report a changed account only after confirming a different reader.
- [ ] Repeat the same Top, Show, Rules, Back and Top route twice. On the second pass check the complete guide without a loading frame. Check Guidelines and FAQ, then repeat after five minutes, a change of account, an interruption from the site and Clear these pages. Dismiss a delayed response and open another guide. No text or link from the previous one should appear.
- [ ] Leave during the initial load of Rules and a whole comment. Return and check that the read finishes or offers Retry. Scroll the article preview, leave the applet briefly and verify that account checks hide the controls until the original reader returns. With a different reader keep them hidden.
- [ ] Share to the applet while editing a phone limit or during a timed break. Close the settings page or wait for the break. Confirm the latest suggestion appears once, nothing is submitted and any existing draft stays in place.
- [ ] For **02/19 to 02/30 and 09/05**, check [the story panel](src/main/java/applet/ArticlePanel.kt) on a linked page, an archive, a reader page and a PDF offer. Follow a publisher link before opening the comments, then confirm the original story is still the target. Check Fold, expand, Save, Share, the full thread and Back. Repeat the upward grip gesture while expanded and tap the title to collapse. Exercise an interrupted preview and a failed page. Check that the story shows progress on a slow open and still offers the discussion on failure. Try reader view first with and without the story. Check the initial text size and return from an unreadable page. For **09/10 and 09/11**, report reader storage only if the platform actually keeps and measures those pages.
- [ ] For **03/16, 08/01, 08/11 and 08/15**, show totals only if the site supplies reliable counts. A page of results cannot establish lifetime submissions, comments or accounts per colour.

## Decisions for the developer

- [ ] What, if anything, may remain visible during a sign-in re-check? Private content currently disappears at once. Keep that rule until a decision defines the allowed content and when to remove it.
- [ ] Keep the exact query first in 06/02, New category in 07/33 and both Stories and Comments in 08/14? These preserve exact search, category creation during bulk filing and access to favourite comments. They count as implemented.
- [ ] Decide whether healthy draft indexes that disagree should still reconcile automatically. Damaged copies require explicit repair. Keep the recovery route for unlisted replies either way.

## Screen and flow inventory

Each screen number follows its area number. ✅ means the screen is implemented in source. Partial means a remaining limitation described in the row. Website means the applet prepares or displays the action and the reader finishes it on the site. Blocked means the design requires a site-owned step, unavailable data or a platform capability. A working list can contain a website button. A menu specifically offering that action counts as Website.

Of 246 screens, 173 are built, 8 partial, 42 website handoffs and 23 blocked. Of 93 flows, 60 have the requested route, 27 require a website step and 6 have a remaining limitation. Flows count the final action once. Authentication and owner edits therefore count as website journeys even where their native screens are blocked. A draft flow covers keeping or reopening local words. Posting is a separate flow.

### 01 Start and account

See [Welcome.kt](src/main/java/applet/Welcome.kt), [You.kt](src/main/java/applet/You.kt), [Reader.kt](src/main/java/applet/Reader.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 01/01 | First open | ✅ |
| 01/02 | Sign in | Blocked · Site authentication. |
| 01/03 | Ready | Blocked · Site authentication. |
| 01/04 | Signing in | Blocked · Site authentication. |
| 01/05 | Wrong password | Blocked · Site authentication. |
| 01/06 | Create account | Blocked · Site authentication. |
| 01/07 | Name taken | Blocked · Site authentication. |
| 01/08 | Reset password | Blocked · Site authentication. |
| 01/09 | Reset sent | Blocked · Site authentication. |
| 01/10 | Check on the site | Blocked · Site authentication. |
| 01/11 | Signed in | ✅ |
| 01/12 | Reading signed out | ✅ |
| 01/13 | Needs an account | ✅ |
| 01/14 | Session ended | ✅ |
| 01/15 | Sign out | Website · Log out on the profile page. |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 1.1 | Sign in | Website |
| 1.2 | Create an account | Website |
| 1.3 | Reset a forgotten password | Website |
| 1.4 | Pass a check on the site | Website |
| 1.5 | Read without an account, then sign in when needed | Partial · Sign in and choose the action again. |
| 1.6 | Sign in again after being signed out by the site | ✅ |
| 1.7 | Sign out | Website |

### 02 Stories

See [Shell.kt](src/main/java/applet/Shell.kt), [Feed.kt](src/main/java/applet/Feed.kt), [StoryRow.kt](src/main/java/applet/StoryRow.kt), [Menus.kt](src/main/java/applet/Menus.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 02/01 | Top | ✅ |
| 02/02 | New | ✅ |
| 02/03 | Best | ✅ |
| 02/04 | Ask | ✅ |
| 02/05 | Show | ✅ |
| 02/06 | Jobs | ✅ |
| 02/07 | Show HN rules | ✅ · Native reading sheet with Done. |
| 02/08 | Story menu | Website |
| 02/09 | Upvoted | Website · Points change only on site evidence. |
| 02/10 | Vote taken back | Website |
| 02/11 | Saved from the list | ✅ |
| 02/12 | Favorited | Website |
| 02/13 | Hidden | Website · Front-page result unknown. |
| 02/14 | Flag | Website |
| 02/15 | Flagged | Website |
| 02/16 | Share | ✅ |
| 02/17 | Copied | ✅ |
| 02/18 | More from a site | ✅ |
| 02/19 | Page with the story | ✅ · The original story stays over the linked page. |
| 02/20 | Pulled up for the comments | ✅ · Expand for a public preview and open the full thread. |
| 02/21 | Tucked while reading | ✅ · A tap on the line restores story actions. |
| 02/22 | Page loading | Partial · The applet marks a slow open on the story. The browser handles Stop. |
| 02/23 | Upvoted from the page | Website · The site must confirm a vote. |
| 02/24 | Saved from the page | ✅ · Uses the local library. |
| 02/25 | Page options | Partial · Archive lookup is in the story menu. |
| 02/26 | Page won’t open | Partial · Failed opens offer the discussion. The story menu offers an archive. |
| 02/27 | Reader view | ✅ · Available where the platform finds an article. |
| 02/28 | Text size | Partial · Reader starts at the preferred size. Page changes do not update the applet. |
| 02/29 | Archived copy | ✅ · The original story stays with the archive. |
| 02/30 | PDF | Partial · File details and viewer handoff depend on the browser. |
| 02/31 | Loading | ✅ |
| 02/32 | Refreshed | ✅ |
| 02/33 | End of the list | ✅ |
| 02/34 | No connection | ✅ · Connection and site failures can look alike. |
| 02/35 | Couldn’t load | ✅ |
| 02/36 | Asked to slow down | ✅ |
| 02/37 | Time’s up | ✅ · Site and phone breaks show separate notices. Only a known return time starts a countdown. |
| 02/38 | Applet needs an update | ✅ |
| 02/39 | Original page | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 2.1 | Browse the six lists | ✅ |
| 2.2 | Upvote a story, or take the vote back | Website |
| 2.3 | Save a story from a list or page | ✅ |
| 2.4 | Add a story to public favorites | Website |
| 2.5 | Hide a story | Website |
| 2.6 | Flag a story | Website |
| 2.7 | Share a story or its discussion | ✅ |
| 2.8 | See more from the same site | ✅ |
| 2.9 | Read the linked page with the story at hand | ✅ · Preview up to 14 comments, then open the thread. |
| 2.10 | Read in reader view and change text size | Partial · Reader can open first at the applet size. Page adjustments stay local. |
| 2.11 | Find an archived copy | Partial · Use the story menu to open an archive with the same story. |
| 2.12 | Read the rules for Show HN | ✅ · Done returns to the same screen. |

### 03 More lists

See [Lists.kt](src/main/java/applet/Lists.kt), [Hiring.kt](src/main/java/applet/Hiring.kt), [People.kt](src/main/java/applet/People.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 03/01 | More lists | ✅ |
| 03/02 | Front page by day | ✅ |
| 03/03 | Choose a day | ✅ |
| 03/04 | Active | ✅ |
| 03/05 | Second chance | ✅ |
| 03/06 | Show HN, newest | ✅ |
| 03/07 | Ask HN, newest | ✅ |
| 03/08 | New accounts | ✅ |
| 03/09 | Classic | ✅ |
| 03/10 | Launches | ✅ |
| 03/11 | New comments | ✅ |
| 03/12 | Best comments | ✅ |
| 03/13 | Highlights | ✅ |
| 03/14 | From new accounts | ✅ |
| 03/15 | Leaders | Partial · Need all ten scores together on a phone. |
| 03/16 | Top colours | Blocked · No counts per colour. |
| 03/17 | List with nothing | ✅ |
| 03/18 | This month | ✅ |
| 03/19 | Narrowed | ✅ |
| 03/20 | Narrow the list | ✅ |
| 03/21 | One post | ✅ · Thread jump awaits a phone check. |
| 03/22 | No match | ✅ |
| 03/23 | Other months | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 3.1 | Open another list | ✅ |
| 3.2 | See the front page on another day | ✅ |
| 3.3 | Read a comment from a list in its place | ✅ |
| 3.4 | Narrow the hiring list | ✅ |
| 3.5 | Read and act on a hiring post | ✅ |
| 3.6 | Open another monthly thread | ✅ |

### 04 Threads and writing

See [Thread.kt](src/main/java/applet/Thread.kt), [Comment.kt](src/main/java/applet/Comment.kt), [DiscussionTools.kt](src/main/java/applet/DiscussionTools.kt), [Composer.kt](src/main/java/applet/Composer.kt), [Draft.kt](src/main/java/applet/Draft.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 04/01 | Thread | ✅ |
| 04/02 | Upvoted | Website |
| 04/03 | Vote taken back | Website |
| 04/04 | One branch folded | ✅ |
| 04/05 | All folded | ✅ · Folds are local. |
| 04/06 | Jumped to the next | ✅ |
| 04/07 | One comment | ✅ |
| 04/08 | Ask HN | ✅ |
| 04/09 | Poll | Website |
| 04/10 | Voted in a poll | Website · Opens the poll, not a preselected choice. |
| 04/11 | Job post | ✅ |
| 04/12 | No comments yet | ✅ |
| 04/13 | Closed to comments | ✅ |
| 04/14 | Flagged or dead | Website · The notice is native. Vouch opens the comment. |
| 04/15 | Vouched | Website |
| 04/16 | Deleted or missing | ✅ |
| 04/17 | Story menu | Website |
| 04/18 | Order | ✅ |
| 04/19 | Earlier discussions | ✅ · Up to 50 results per query. |
| 04/20 | Search this thread | ✅ |
| 04/21 | No match in thread | ✅ |
| 04/22 | Comment menu | Website · Local copy, share and save. Votes, flags and public favourites open the site. |
| 04/23 | Comment upvoted | Website |
| 04/24 | Downvoted | Website |
| 04/25 | Flag a comment | Website |
| 04/26 | Text copied | ✅ |
| 04/27 | Reply | Website |
| 04/28 | Written | Website |
| 04/29 | Whole parent | ✅ |
| 04/30 | How text looks | ✅ |
| 04/31 | Comment on a story | Website |
| 04/32 | Leave a reply | Website |
| 04/33 | Draft kept | ✅ · A damaged index can prevent listing. |
| 04/34 | Sending | Blocked · Site form and result. |
| 04/35 | Reply posted | Website |
| 04/36 | Couldn’t post | Website |
| 04/37 | Posting too fast | Blocked · Site refusal. Draft stays. |
| 04/38 | Not sure it sent | Website |
| 04/39 | Your comment | Website |
| 04/40 | Edit comment | Blocked · Site form and result. |
| 04/41 | Saved | Blocked · Site form and result. |
| 04/42 | Delete comment | Blocked · Site form and result. |
| 04/43 | Deleted | Blocked · Site form and result. |
| 04/44 | Too late to edit | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 4.1 | Read a thread and fold branches | ✅ |
| 4.2 | Jump between top comments | ✅ |
| 4.3 | Change the order of comments | ✅ |
| 4.4 | Search inside a thread | ✅ |
| 4.5 | Open one comment in context | ✅ · Follow a comment link in its thread or open it separately. |
| 4.6 | See earlier discussions of a story | ✅ |
| 4.7 | Vote in a poll | Website |
| 4.8 | Upvote or downvote a comment | Website |
| 4.9 | Copy, share, save or favorite a comment | Website · Copy text or link, share with Android and save locally without leaving an article. Only a public favourite needs Hacker News. |
| 4.10 | Flag a comment | Website |
| 4.11 | Vouch for a hidden comment | Website |
| 4.12 | Reply to a comment or story | Website |
| 4.13 | Start the comments on a story | Website |
| 4.14 | Leave a reply and keep the draft | ✅ |
| 4.15 | Check whether a reply was sent | ✅ |
| 4.16 | Learn how to format text | ✅ |
| 4.17 | Edit your comment | Website |
| 4.18 | Delete your comment | Website |

### 05 Submit

See [Submit.kt](src/main/java/applet/Submit.kt), [Posting.kt](src/main/java/applet/Posting.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 05/01 | Submit | Website |
| 05/02 | A link | Website |
| 05/03 | A question | Website |
| 05/04 | Title too long | ✅ |
| 05/05 | Already here | Website |
| 05/06 | Submitted | Website |
| 05/07 | Couldn’t submit | Website · Review your submissions within the applet. Submit on the site. |
| 05/08 | Leave the form | ✅ |
| 05/09 | Shared from another app | ✅ |
| 05/10 | Your story | Website |
| 05/11 | Edit | Blocked · Site form and result. |
| 05/12 | Delete story | Blocked · Site form and result. |
| 05/13 | Guidelines | ✅ · Native reading sheet with Done. |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 5.1 | Submit a link | Website |
| 5.2 | Ask a question | Website |
| 5.3 | Leave the form | ✅ |
| 5.4 | Share a link in from another app | ✅ |
| 5.5 | Edit a story's title | Website |
| 5.6 | Delete a story | Website |
| 5.7 | Read the guidelines | ✅ · Done returns to the same screen. |

### 06 Search

See [SearchScreen.kt](src/main/java/applet/SearchScreen.kt), [ArchiveFilters.kt](src/main/java/applet/ArchiveFilters.kt), [SavedSearch.kt](src/main/java/applet/SavedSearch.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 06/01 | Search | ✅ |
| 06/02 | Typing | ✅ · Exact query first. |
| 06/03 | Searching | ✅ |
| 06/04 | Results | ✅ |
| 06/05 | No results | ✅ |
| 06/06 | Search is down | ✅ |
| 06/07 | Search without a connection | ✅ |
| 06/08 | Type | ✅ |
| 06/09 | Order | ✅ |
| 06/10 | Dates | ✅ |
| 06/11 | Choose dates | ✅ |
| 06/12 | More filters | ✅ |
| 06/13 | Search options | ✅ |
| 06/14 | Search better | ✅ |
| 06/15 | Comments | ✅ |
| 06/16 | All | ✅ |
| 06/17 | Ask HN | ✅ |
| 06/18 | Show HN | ✅ |
| 06/19 | Launch HN | ✅ · Word match, not a strict prefix. |
| 06/20 | Jobs | ✅ |
| 06/21 | Polls | ✅ |
| 06/22 | By one person | ✅ |
| 06/23 | With filters on | ✅ |
| 06/24 | Past 24 hours | ✅ |
| 06/25 | Past week | ✅ |
| 06/26 | Chosen dates | ✅ |
| 06/27 | More pages | ✅ |
| 06/28 | Save a search | ✅ · While open only. |
| 06/29 | Search saved | ✅ |
| 06/30 | Saved search menu | ✅ |
| 06/31 | Clear recent | ✅ |
| 06/32 | Search settings | ✅ |
| 06/33 | Results at a time | ✅ |
| 06/34 | Original search page | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 6.1 | Search Hacker News | ✅ · Supported archive links open in Search. |
| 6.2 | Choose what kind of thing to search | ✅ |
| 6.3 | Change order or dates | ✅ |
| 6.4 | Add more filters | ✅ |
| 6.5 | Find what one person wrote | ✅ |
| 6.6 | Look back at top stories | ✅ |
| 6.7 | Learn special search words | ✅ |
| 6.8 | Save a search and hear about new results | Partial · While open only. |
| 6.9 | Change or delete a saved search | ✅ |
| 6.10 | Clear recent searches | ✅ |
| 6.11 | Open the original search page | ✅ |

### 07 Saved and categories

See [SavedHome.kt](src/main/java/applet/SavedHome.kt), [SavedList.kt](src/main/java/applet/SavedList.kt), [SavedSheets.kt](src/main/java/applet/SavedSheets.kt), [SavedSettings.kt](src/main/java/applet/SavedSettings.kt), [LibraryFiles.kt](src/main/java/applet/LibraryFiles.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 07/01 | Saved | ✅ |
| 07/02 | Save to categories | ✅ |
| 07/03 | Two chosen | ✅ |
| 07/04 | Find or make one | ✅ |
| 07/05 | New category | ✅ |
| 07/06 | Ready to make | ✅ |
| 07/07 | Name in use | ✅ |
| 07/08 | Add a note | ✅ |
| 07/09 | Saved to two | ✅ |
| 07/10 | Remove a saved story | ✅ |
| 07/11 | Saved | ✅ |
| 07/12 | All saved | ✅ |
| 07/13 | Sort | ✅ |
| 07/14 | List options | ✅ |
| 07/15 | No category | ✅ |
| 07/16 | Loading | ✅ |
| 07/17 | Nothing saved | ✅ |
| 07/18 | Trains and maps | ✅ |
| 07/19 | Empty category | ✅ |
| 07/20 | Category menu | ✅ |
| 07/21 | Rename and recolour | ✅ |
| 07/22 | New category | ✅ |
| 07/23 | Reorder | ✅ |
| 07/24 | Move everything | ✅ |
| 07/25 | Delete category | ✅ |
| 07/26 | Category deleted | ✅ |
| 07/27 | Saved item menu | ✅ |
| 07/28 | Change categories | ✅ |
| 07/29 | Edit note | ✅ |
| 07/30 | Taken out | ✅ |
| 07/31 | Removed | ✅ |
| 07/32 | Select several | ✅ |
| 07/33 | Sort several | ✅ · Includes New category. |
| 07/34 | Remove several | ✅ |
| 07/35 | Deleted on Hacker News | ✅ |
| 07/36 | Search saved | ✅ |
| 07/37 | Results | ✅ |
| 07/38 | No results | ✅ |
| 07/39 | Saved settings | ✅ |
| 07/40 | Bring over | ✅ |
| 07/41 | Bringing over | ✅ |
| 07/42 | Brought over | ✅ |
| 07/43 | Stopped part way | ✅ |
| 07/44 | Save a copy | ✅ · Notes excluded by default. |
| 07/45 | Changed twice | ✅ |
| 07/46 | Delete everything | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 7.1 | Save a story and put it in categories | ✅ |
| 7.2 | Make a category | ✅ |
| 7.3 | Add, edit or delete a note | ✅ |
| 7.4 | Browse and sort saved stories | ✅ |
| 7.5 | Change a story's categories | ✅ |
| 7.6 | Remove a saved story | ✅ |
| 7.7 | Sort or remove several stories | ✅ |
| 7.8 | Rename or recolour a category | ✅ |
| 7.9 | Reorder categories | ✅ |
| 7.10 | Move everything to another category | ✅ |
| 7.11 | Delete a category | ✅ |
| 7.12 | Search saved stories | ✅ |
| 7.13 | Bring over favorites and upvoted stories | ✅ |
| 7.14 | Save a copy as a file | ✅ |
| 7.15 | Bring in a file | ✅ |
| 7.16 | Delete everything saved | ✅ |

### 08 You and other people

See [You.kt](src/main/java/applet/You.kt), [Person.kt](src/main/java/applet/Person.kt), [ActivityChecks.kt](src/main/java/applet/ActivityChecks.kt), [DraftIndex.kt](src/main/java/applet/DraftIndex.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 08/01 | You | Blocked · No submission total. |
| 08/02 | Replies to you | ✅ |
| 08/03 | No replies | ✅ |
| 08/04 | Your submissions | ✅ |
| 08/05 | Upvoted | ✅ |
| 08/06 | Favorites | ✅ |
| 08/07 | Favorite options | Website |
| 08/08 | Hidden stories | Website |
| 08/09 | Drafts | ✅ · A draft with an unknown parent uses a neutral label. |
| 08/10 | No drafts | ✅ |
| 08/11 | User | Blocked · No submission or comment totals. |
| 08/12 | Submissions | ✅ |
| 08/13 | Comments | ✅ |
| 08/14 | Favorites | ✅ · Includes comment favourites. |
| 08/15 | User options | Blocked · Profile totals unavailable. |
| 08/16 | Muted | ✅ |
| 08/17 | No such user | ✅ |
| 08/18 | Edit profile | Website |
| 08/19 | Profile saved | Website |
| 08/20 | Change password | Website |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 8.1 | Read replies to you | ✅ |
| 8.2 | Look through your own posts | ✅ |
| 8.3 | Turn on reply alerts | Partial · While open only. |
| 8.4 | Manage favorites | Website |
| 8.5 | See what you upvoted | ✅ |
| 8.6 | Show a hidden story again | Website |
| 8.7 | Finish or delete a draft | ✅ · Local editing and deletion. Send on site. |
| 8.8 | Look at someone's profile | ✅ · Profile opens without lifetime counts. |
| 8.9 | Mute a person | ✅ |
| 8.10 | Edit your profile | Website |
| 8.11 | Change your password | Website |

### 09 Settings

See [Settings.kt](src/main/java/applet/Settings.kt), [VisitLimit.kt](src/main/java/applet/VisitLimit.kt), [Reading.kt](src/main/java/applet/Reading.kt), [Appearance.kt](src/main/java/applet/Appearance.kt).

| Screen | Name | Delivery |
| --- | --- | --- |
| 09/01 | Settings | ✅ |
| 09/02 | Time limit | Website · The account limit changes on the site. A separate applet timer works on this phone. |
| 09/03 | Comment delay | Website |
| 09/04 | Start on | ✅ |
| 09/05 | Open links | ✅ · Article reader view, the story panel and text posts have separate settings. |
| 09/06 | Muted | ✅ |
| 09/07 | Mute a word | ✅ |
| 09/08 | Reply alerts | Partial · No system permission. |
| 09/09 | Allow alerts | Partial · No Android prompt. |
| 09/10 | Space used | Blocked · Saved estimate and memory counts only. |
| 09/11 | Cleared | Blocked · No reader files to clear. |
| 09/12 | About | ✅ |

| Flow | Journey | Delivery |
| --- | --- | --- |
| 9.1 | Limit your time on Hacker News | Website · Account settings stay on Hacker News. The optional local timer pauses reading without a website step. |
| 9.2 | Mute words, or unmute anything | ✅ |
| 9.3 | Free up space | Partial · No reader files to clear. |
| 9.4 | Check for an update, or contact the site | ✅ |
| 9.5 | Use the original page | ✅ |

## Checks still due by area

### 1. Identity and guest access

- [ ] Check registration constraints, password recovery and human verification on the visible site. Keep credentials out of the applet.
- [ ] Verify expiry, reauthentication and sign-out. Return to the intended item without replaying an action. Hide private lists and keep local saves available.

### 2. Story lists and reading

- [ ] Verify New page order and the site's actual page boundaries. Do not assume a fixed page size.
- [ ] Check the job details against the original listing, verify where Comments leads and confirm that Jobs omits unavailable actions.
- [ ] Check unreadable articles and browser handoff when shared GeckoView cannot open an isolated link.
- [ ] Check PDF handoff and cancellation with and without a viewer. Verify that returning restores the original discussion and vote target.

### 3. Special lists and hiring

- [ ] Verify directory destinations and comment context. Check employer and role extraction on varied headings.

### 4. Discussion and writing

- [ ] Verify that repeated taps cannot skip a part and that a failed load can retry without losing filters.
- [ ] Check poll handoff through the Android UI and use fixtures for unavailable choices and inconclusive results.
- [ ] Check the proposed two-hour edit limit, deletion after a reply and final confirmation on the site.

### 5. Submission

- [ ] Verify link and question submission through controlled forms, including title limits, rejection and recovery.

### 6. Archive search

- [ ] Verify the original comment in context, delayed responses, page changes and Back after changing filters.

### 7. Private library

- [ ] Verify offline reopen, concurrent edits and note removal. Check sort order after writes and measure large-list latency on Android.
- [ ] On Android, check folder counts against the saved items after a restore finishes, stops or fails partway through. Reopen the backup and verify that completed items count as duplicates.
- [ ] Verify backup round trips with and without notes, malformed files and duplicate IDs. Check existing notes and folder colors after restore.
- [ ] Verify signed-in imports, duplicate note preservation, stop and resume, launch checks and account changes mid-import.

### 8. People and replies

- [ ] Verify access to drafts and private lists after an account switch. Check profile and password handoff.

### 9. Site and phone preferences

- [ ] Restart the app after changing the theme. Check that Settings, Stories and Search retain the selected background.
- [ ] On a controlled installation turn on Time limit on this phone for one minute with one minute away. Leave briefly and return. Check the remaining visit, automatic pause over a list, an editor and an article, Back during the pause, editing and cancelling, restart during a break and automatic return. Restore the prior preference.
- [ ] On controlled pages verify the account limit with and without a known return time. Try a second tab and a link during an account break. Changing the phone timer must leave the site notice in place. Check recovery on the website and delayed comment visibility.
- [ ] Verify populated results, repeat checks, new matches and cancellation on account loss.

## What has and has not run on a device

- [x] ✅ On the same Samsung phone, `47b4826` retained results after the same search, exact suggestion, first discussion, Fold all and Back journey. Android reported 141 janky frames of 259, compared with 199 of 294 on `5ae92d5`. The median was 17 ms and the 95th percentile was 150 ms on this run. Tapping the domain left the article in place. The comment count expanded the panel with the toolbar visible. Comment options included Save, Copy text, Copy link and Share. Back dismissed the menu, collapsed the discussion and returned through the same article to the same folded thread. No menu effect was selected. These results precede panel save confirmations and guide reuse.
- [x] ✅ On the same Samsung phone, `2d44f24` showed separate account and phone time limits. Both were off. Reader-first opened from a discussion with the story and toolbar in view. Show original page, manual Reader and two Back presses returned through the article to the discussion. After reopening the article, Return to applet went directly to the same discussion and Back kept the search. Restored the Reader preference. The warm Top, Show, Rules, Back and Top route measured 99 janky frames of 111. The original run measured 157 of 192. The route still drops frames. These checks preceded changes to incoming links, guide recovery and comment preview restoration.
- [x] ✅ On the same Samsung phone, `f3138d6` kept search results through opening a discussion and following its article. The panel tucked on scroll, restored on tap, opened public comments and collapsed on Back. Opening the full discussion kept the fold state. Reader-first displayed the article with its original story controls. Restored the previous preference. The native Show HN rules sheet returned through Done and Back. About's Guidelines and FAQ sheets returned through Close and Back.
- [x] ✅ One warm run of Top, Show, Rules, Back and Top on `5ae92d5` recorded 157 janky frames out of 192. The same route on `f3138d6` recorded 75 of 111. From a settled Top to a submitted archive search, the same query recorded 105 of 148 and 80 of 119 respectively. These are Android frame counter differences on one phone. They do not measure network latency or establish a typical speedup.
- [x] ✅ On `0706254` the settled Reader view no longer listed the covered Search field and Back button. The same older discussion showed the absolute date correctly. The same search, first discussion, Fold all and Back route measured 209 janky frames of 282 against 199 of 294 on `5ae92d5`. The warm rules route measured 95 of 117. Continue measuring search and tab changes. These samples still show substantial jank.

- [x] ✅ On December 29, `6ee5a3b` showed lists, rules, Back, Saved and You. At `03215fa`, Show rules and About Guidelines fit and closed to their starting pages. The dated front page and calendar worked. These checks predate the new sheet titles.
- [x] ✅ On December 30, `8d12cc3` kept and deleted a local submission draft and offered Undo. Public search worked. The first launch of `a23a49e` was reclaimed under memory pressure. A restart worked.
- [x] ✅ An earlier phone check used `231806e`. Sign-in survived the upgrade. First display took 3,564 ms immediately after installation. The keyboard left the hint visible. A story comment was kept, listed, reopened and deleted with Undo offered. Three consecutive searches returned the expected results. No comment was sent. The short editor clipped and the list said Reply while the editor said Comment.
- [x] ✅ The build report for `b88f38d` records 33 passing page tests, TypeScript, the applet check, the default build and simulated input and layout checks. Seven sampled layouts still hid the editor edge after scrolling back to the top. Host samples do not measure Android touch dispatch, real keyboard space or frame times.
- [ ] Run the final code on an authorised device after correcting the older draft label. Check the new titles, short editor, Keep wording, hint swipe and large type. Repeat with both a story and a nested reply. Verify the right target after Keep, View, reopen, delete and Undo.
- [ ] Check New comments pagination without a header, short and repeated pages, a shorter refreshed thread, final counts and deep jumps cancelled by dragging. Verify the hiring post jump, other months, dead-comment explanation, formatting sheet, search Type and Order, saved search menu, deleted saved copy and profile options.
- [ ] Check old search aliases, duplicate names, interrupted Clear, legacy alert intervals, independent unread cutoffs and muted previews. Repeat with delayed results for the same query and different accounts. Check populated personal lists and imports on controlled data.
- [ ] Compare matched cold starts, first visits to New and Best, scrolling, Back, tab changes and typing. Record memory pressure and frame times separately from first live content. Repeat after a real upgrade. Post-install runs alone cannot show a speedup.

## Earlier evidence by revision

- [x] ✅ On Dev build `7180a0a`, signing in on the site returned to You and allowed access to My comments.
- [x] ✅ On the [Samsung Dev build](#samsung-dev-check), Jobs loaded live hiring rows. Tapping the second title opened its discussion with Read and Comments. Read opened the corresponding external job page.
- [x] ✅ On Dev build `7180a0a`, Reader opened an outside HTTPS article and A+ enlarged the text. Back restored the original page, then Top.
- [x] ✅ On the Samsung phone, the external job page had an `AppletSheet` header that measured 1080 × 180 px before scrolling, 1080 × 127 px after scrolling down and 1080 × 180 px after a reverse swipe. Tapping the expanded header restored the original discussion.
- [x] ✅ Back from the job page restored the discussion, then Jobs at the same position. The external link icon on the same Jobs row opened the same page directly. Pressing Back once restored Jobs without shifting the visible rows.
- [x] ✅ Earlier adapter fixtures covered votes, moderation and favourites. Missing rows could not confirm a change. In synthetic polls the adapter identified each choice separately and disabled voting when its link was absent. Only a visible, unambiguous Undo for the selected option confirmed a vote.
- [x] ✅ The ranked results matched a stable full sort in all three ranked orders at eight synthetic sizes. At 5,000 items, the host model counted 50 service reads instead of 190 to load the first page of each order.
- [x] ✅ The extracted Kotlin test ran on the host with the production [SavedIds](src/main/java/applet/Library.kt) class. A duplicate left 2,500 unique IDs. Single and bulk removal left 2,497. Earlier snapshots stayed unchanged after replacement and clearing.
- [x] ✅ After four warmups, the median time to add 2,500 synthetic IDs across 11 timed host runs fell from 42.45 ms to 0.79 ms. This measured only index operations and excluded storage and Android rendering.
- [x] ✅ On Samsung Dev build `ba65017`, sampled Settings background pixels matched Moksha, Classic Dark, Classic Light and then Moksha again.
- [x] ✅ A live reply check on Dev build `7180a0a` completed with no entries.

## Recovery and verification

- [x] ✅ The synthetic account switch persisted across reload in `voteAndSwitchAccount`. The earlier nine-case Standalone run verified dismissal of the original review and proof of the new owner.
- [x] ✅ At `ba65017`, source checks, all 33 page tests and the default Dev build passed. The packaged service and browser trust file matched their inputs.
- [x] ✅ All 25 Android interaction cases compiled at `246f91f`. The earlier 15-case suite passed on Android.
- [x] ✅ The packaged bookmarks Wasm and digest, browser trust file, Reader script, four font files and both font licenses matched their inputs byte for byte.
- [x] ✅ Visual inspection covered isolated Layoutlib host renders of Top, Search and a discussion at 390 × 844 dp with synthetic stories.
- [x] ✅ The Standalone Dev lint report before the narrow-tab fix showed 0 errors and 29 warnings.
- [ ] Run the [25-case interaction suite](src/androidTest/java/applet/InteractionTest.kt) on Android, including saved ID snapshots, Find and narrow tabs. At 160 dp, check that selecting Top, Jobs and Top again keeps the selected tab visible.
- [ ] Verify swiping both ways and resizing with large text in all three themes. Check the selected tab and underline, header menu and story controls.
- [x] ✅ Earlier development checks used the default Android WebView with debug mode off. Check that an upgrade preserves the selected browser.
- [x] ✅ On Samsung, Dev build `6cbd688` with the default WebView exposed the Top, Stories, Comments, Search, Saved and Settings labels within 10 seconds. This check covered label visibility only.
- [x] ✅ Earlier phone checks covered signed-out Top in both engines, switching both ways and archive search in shared GeckoView. After the list import update, Dev build `7180a0a` loaded guest stories in WebView and returned matching archive results for `Linux`.
- [ ] Verify browser recovery, signed-out settings, Back, rotation, TalkBack and reduced motion.
- [x] ✅ Recognize standalone break, rate-limit and flagged-item notices. Clear previews and stop imports and activity checks. Source tests distinguish breaks and rate limits from quoted text.
- [ ] Check signed-out You, FAQ and Comments destinations, refresh, offline retry and expired previews. Verify that delays, missing items, closed discussions and site changes remain distinct from site notices.
- [ ] Check that a failed record lookup blocks a second attempt until retry. Verify acknowledgement after manual review without treating review as proof.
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
