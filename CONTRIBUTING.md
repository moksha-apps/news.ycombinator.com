# Contributing to Hacker News

Keep Saved local to the `hn` namespace. Verify the companion pin before packaging. A local save must never trigger a vote or favorite on the site.

## Start a change

Run these commands from the repository root. Replace the example branch and folder with names for your task. A worktree keeps your current checkout and its uncommitted work in place.

```sh
git fetch origin
git worktree add -b docs/local-setup ../news.ycombinator.com-local-setup origin/develop
cd ../news.ycombinator.com-local-setup
```

Use a short lowercase name such as `feat/search`, `fix/restore-scroll` or `docs/local-setup`. In a paired Moksha workspace, put this worktree in the corresponding applet directory of the other checkout instead. Never copy a working tree or link one checkout into another.

## Check your change

Follow [the local build guide](README.md#local-build). Run `npm run verify:source` for readers and manifest changes. Check Saved with a synthetic story, move it to a folder and reopen it after restart. For account writes use the existing controlled emulator fixture.

For a docs change, check the links and commands you touched. Review `git diff --check` and stage only your own paths. Keep private data, local paths, credentials and generated build outputs out of commits.

## Share the result

Use one focused commit per change, for example `docs/(setup): explain the local check`. Push the task branch and open a pull request against `develop`. Describe what changed, how to reproduce it and what you verified. Put deferred work in [TODO.md](TODO.md) with an observable completion condition.

Leave `main` to the maintainers. A direct change on `develop` needs a specific maintainer request and a clean, current checkout. If a push is refused, stop and report it. Never force-push.
