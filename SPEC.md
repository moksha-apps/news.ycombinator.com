# Hacker News product specification

Readers can scan stories, follow discussions, search the archive and keep a private reading list. Stories, Search, Saved and You are the main destinations. Stories also opens submission and a directory of additional lists.

These are target behaviors. Verify site permissions, account eligibility and device support before offering an action. The [task list](TODO.md) tracks delivery and open decisions.

## 1. Identity and guest access

Allow reading, searching and local saves before sign-in. Use a single Hacker News account at a time. Keep registration, password recovery, credentials and security checks on the site. Prompt for identity when a site action needs it. Return to the intended item after reconnecting without repeating a write. Keep local and public effects distinct on sign-out.

## 2. Story lists and reading

Swipe across Top, New, Best, Ask, Show and Jobs. Page New chronologically in groups of 30. Include Show guidelines and the monthly hiring thread. Fit title, source, age, points and discussion count into compact rows with read and new-reply marks. Separate the thread target from the external link. Jobs omit unavailable actions.

Hold a row or open its menu to vote, undo where permitted, save privately, favorite publicly, hide, flag, share the story or discussion, or find more from that domain. Keep the source available over linked pages, tuck it on scroll and expand for comments. Offer reader text sizing, browser handoff, archived copies, copy and share. PDFs need file and page context.

## 3. Special lists and hiring

Offer past front pages by date, active stories, second chances, unfiltered Ask and Show, new contributors, Classic, launches, new and best comments, highlights, leaders and top colors. Open comments within their original thread. Extract top-level monthly hiring entries once and filter locally by text, location, remote, on-site or contract. Show employer, role and summary with the original comment and other months accessible.

## 4. Discussion and writing

Start with story context, text, poll choices or job details as appropriate. Show new replies since the last visit. Fold branches by name, jump to the next root, search, reorder and open deep replies separately after five levels. Allow navigating to parents, authors and past discussions.

Offer poll voting and permitted votes, copy, share, local save, public favorite, flag and vouch. Reply to a story or comment with italic, code, links and preview. Preserve drafts on interruption, check for a matching reply after uncertain submission and respect the site's edit and deletion windows.

## 5. Submission

Accept an incoming shared URL or manual link. Suggest a title, count against the proposed 80-character limit, allow optional text and omit the link for a question. Surface guidelines, check for previous submissions and require a valid form. Preserve unfinished work. Offer owner title edits and confirmed removal only when available.

## 6. Archive search

Query Algolia separately from the main site. Offer recent and saved searches, historical top lists and search syntax help. Search stories, comments, Ask, Show, Launch, jobs and polls. Combine popularity or date order with date ranges, minimum points or comments, author, domain and thread. Allow clearing filters, sharing results, editing saved searches and opening the search site. Show new matches through optional on-device checks.

## 7. Private library

Store a story or comment locally in one tap. Hold Save to assign several categories and an optional note. Never turn that into a site vote or favorite. Support uncategorized items, full library and category views, search and ordering by save date, story date, points or author. Allow note edits, bulk filing and removal, category creation, rename, recoloring, drag ordering, content moves and category deletion.

Import public favorites and private upvotes by choice. Distinguish importing site items from exporting and restoring a backup file. Show progress and storage cost. Explain uninstall loss and confirm destructive clearing.

## 8. People and replies

Show karma, membership age, biography, submissions, comments, public favorites and latest activity. Reserve upvotes, hidden stories, drafts and account editing for their owner. Restore hidden items and finish or discard drafts. Group the user's comments with replies and story context. Filter new responses and check for replies locally. Support private muting and site password changes.

## 9. Site and phone preferences

Respect Hacker News time limits and delayed comment visibility. Show when a timed break ends. Keep reading preferences, mute lists, search defaults, local saves and alert checks on the phone. Provide storage cleanup, version checks, site contact, help and original-page access.

## Interaction and library details

Check account creation constraints on the site. Explain the proposed two-hour comment edit limit and deletion cutoff after a reply. Disable actions the current account cannot perform.

Offer date presets for the last day, week, month and year alongside all time and custom dates. Allow author, site and story qualifiers. Show the original context of each comment result.

Keep private local saves available to guests and distinct from public favorites. Use the story subject for PDF and reader actions even after navigation.

Allow one searchable private note of up to 1,000 characters per item. Offer six category colors and reject duplicate names regardless of case.

Let people choose uncategorized or a dedicated category for imports and opt into checks at launch. Count new and duplicate items, keep partial results and offer stop and resume without changing the site's list.

Export a readable web page, a CSV table or a restorable backup through the system file picker. Let the owner omit notes. Keep notes off the website.

Distinguish removing category membership from removing a saved item. Confirm the scope and irreversible loss before clearing the library.

## Preferences

Configure the opening list, text size, link destination, reader-first mode, source panel, read dimming and new-comment counts.

Manage muted people, domains and title words. Choose reply, submitted-story and saved-search alerts with a check frequency.

Set search type, order, dates, page size, body and username matching, typo tolerance and recent search retention. Set a default save category and whether to ask every time.

## Recovery and decisions

Keep local saves available when offline. Separate list, linked-page and search delays from rate limits, site changes, missing items, flagged stories and closed discussions.

Verify signed-in interactions, edit and deletion windows, the proposed 30-point flag and 500-point downvote thresholds and the availability of Undo.

Resolve title overrun arithmetic, backup restore, note-loss confirmation, domain muting entry, signed-out You and inactive voting on dead stories.

Decide category picker order, substring matches and import counts. Check FAQ and Comments destinations, PDF vote identity, refresh entry and an inconclusive reply lookup.
