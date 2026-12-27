# Hacker News tasks

Use the matching sections of the [product specification](SPEC.md) for scope. An unmarked task can still need assessment.

## 1. Identity and guest access

- [ ] Sign in.
- [ ] Create an account.
- [ ] Reset a forgotten password.
- [ ] Pass a check on the site.
- [ ] Read without an account, then sign in when needed.
- [ ] Sign in again after being signed out by the site.
- [ ] Sign out.

## 2. Story lists and reading

- [ ] Browse the six lists.
- [ ] Upvote a story, or take the vote back.
- [ ] Save a story from a list or page.
- [ ] Add a story to public favorites.
- [ ] Hide a story.
- [ ] Flag a story.
- [ ] Share a story or its discussion.
- [ ] See more from the same site.
- [ ] Read the linked page with the story at hand.
- [ ] Read in reader view and change text size.
- [ ] Find an archived copy.
- [ ] Read the rules for Show HN.

## 3. Special lists and hiring

- [ ] Open another list.
- [ ] See the front page on another day.
- [ ] Read a comment from a list in its place.
- [ ] Narrow the hiring list.
- [ ] Read and act on a hiring post.
- [ ] Open another monthly thread.

## 4. Discussion and writing

- [ ] Read a thread and fold branches.
- [ ] Jump between top comments.
- [ ] Change the order of comments.
- [ ] Search inside a thread.
- [ ] Open one comment in context.
- [ ] See earlier discussions of a story.
- [ ] Vote in a poll.
- [ ] Upvote or downvote a comment.
- [ ] Copy, share, save or favorite a comment.
- [ ] Flag a comment.
- [ ] Vouch for a hidden comment.
- [ ] Reply to a comment or story.
- [ ] Start the comments on a story.
- [ ] Leave a reply and keep the draft.
- [ ] Check whether a reply was sent.
- [ ] Learn how to format text.
- [ ] Edit your comment.
- [ ] Delete your comment.

## 5. Submission

- [ ] Submit a link.
- [ ] Ask a question.
- [ ] Leave the form.
- [ ] Share a link in from another app.
- [ ] Edit a story's title.
- [ ] Delete a story.
- [ ] Read the guidelines.

## 6. Archive search

- [ ] Search Hacker News.
- [ ] Choose what kind of thing to search.
- [ ] Change order or dates.
- [ ] Add more filters.
- [ ] Find what one person wrote.
- [ ] Look back at top stories.
- [ ] Learn special search words.
- [ ] Save a search and hear about new results.
- [ ] Change or delete a saved search.
- [ ] Clear recent searches.
- [ ] Open the original search page.

## 7. Private library

- [ ] Save a story and put it in categories.
- [ ] Make a category.
- [ ] Add, edit or delete a note.
- [ ] Browse and sort saved stories.
- [ ] Change a story's categories.
- [ ] Remove a saved story.
- [ ] Sort or remove several stories.
- [ ] Rename or recolour a category.
- [ ] Reorder categories.
- [ ] Move everything to another category.
- [ ] Delete a category.
- [ ] Search saved stories.
- [ ] Bring over favorites and upvoted stories.
- [ ] Save a copy as a file.
- [ ] Bring in a file.
- [ ] Delete everything saved.

## 8. People and replies

- [ ] Read replies to you.
- [ ] Look through your own posts.
- [ ] Turn on reply alerts.
- [ ] Manage favorites.
- [ ] See what you upvoted.
- [ ] Show a hidden story again.
- [ ] Finish or delete a draft.
- [ ] Look at someone's profile.
- [ ] Mute a person.
- [ ] Edit your profile.
- [ ] Change your password.

## 9. Site and phone preferences

- [ ] Limit your time on Hacker News.
- [ ] Mute words, or unmute anything.
- [ ] Free up space.
- [ ] Check for an update, or contact the site.
- [ ] Use the original page.

## Interaction and library details

- [ ] Check account creation constraints on the site.
- [ ] Explain the proposed two-hour comment edit limit and deletion cutoff after a reply. Disable actions the current account cannot perform.
- [ ] Offer date presets for the last day, week, month and year alongside all time and custom dates.
- [ ] Allow author, site and story qualifiers.
- [ ] Show the original context of each comment result.
- [ ] Keep private local saves available to guests and distinct from public favorites.
- [ ] Use the story subject for PDF and reader actions even after navigation.
- [ ] Allow one searchable private note of up to 1,000 characters per item.
- [ ] Offer six category colors and reject duplicate names regardless of case.
- [ ] Let people choose uncategorized or a dedicated category for imports and opt into checks at launch. Count new and duplicate items, keep partial results and offer stop and resume without changing the site's list.
- [ ] Export a readable web page, a CSV table or a restorable backup through the system file picker. Let the owner omit notes.
- [ ] Keep notes off the website.
- [ ] Distinguish removing category membership from removing a saved item.
- [ ] Confirm the scope and irreversible loss before clearing the library.

## Preferences

- [ ] Configure the opening list, text size, link destination, reader-first mode, source panel, read dimming and new-comment counts.
- [ ] Manage muted people, domains and title words.
- [ ] Choose reply, submitted-story and saved-search alerts with a check frequency.
- [ ] Set search type, order, dates, page size, body and username matching, typo tolerance and recent search retention.
- [ ] Set a default save category and whether to ask every time.

## Recovery and decisions

- [ ] Keep local saves available when offline.
- [ ] Separate list, linked-page and search delays from rate limits, site changes, missing items, flagged stories and closed discussions.
- [ ] Verify signed-in interactions, edit and deletion windows, the proposed 30-point flag and 500-point downvote thresholds and the availability of Undo.
- [ ] Resolve title overrun arithmetic, backup restore, note-loss confirmation, domain muting entry, signed-out You and inactive voting on dead stories.
- [ ] Decide category picker order, substring matches and import counts.
- [ ] Check FAQ and Comments destinations, PDF vote identity, refresh entry and an inconclusive reply lookup.

## Follow-up work

- [x] Make the synthetic account switch persist across the page reload in `voteAndSwitchAccount`. Check that the original review disappears, the new owner is verified and all nine Standalone interaction cases pass.
