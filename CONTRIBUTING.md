# Contributing to Hacker News

Start with the [spec](SPEC.md), [tasks](TODO.md) and [source map](README.md#source-map). Record product decisions in the spec and site constraints in [the integration notes](docs/site.md). Keep open work in the task list.

## Start a change

Check the Git root, remote, branch, HEAD and working tree. Start a short task branch from `origin/develop`. For example, run these commands at the applet root with a new worktree path.

```sh
git fetch origin
git worktree add -b docs/local-setup ../news.ycombinator.com-local-setup origin/develop
cd ../news.ycombinator.com-local-setup
```

In a paired Moksha workspace create the applet worktree under the matching checkout's `applets/moksha-apps/news.ycombinator.com/`. Never copy or symlink a worktree. Leave `main` and merges to the maintainer. Direct work on `develop` requires an explicit request and a clean, current checkout.

## Check your change

- For docs, check the links, paths and commands you touched. Run `git diff --check`.
- For source changes, follow [the local build guide](README.md#local-build). Run `npm run verify:source` at the applet root. After manifest changes regenerate bindings with `node tools/moksha.mjs applet prepare .`. Leave generated files alone.
- For executable changes, run `npm run build` and [the assigned emulator check](README.md#verify-an-emulator). Exercise entry, the result, Back and an interruption. Keep live public reads separate from controlled writes. Report untested journeys.

For packaging changes compare the default APK with the generated inputs from that build. From the applet root in a shell with `pipefail`, run

```sh
set -o pipefail
apk=build/outputs/apk/standalone/developer/applet-standalone-developer.apk
service=build/generated/services/moksha-services
unzip -p "$apk" assets/moksha-services/library.wasm | cmp - "$service/library.wasm"
unzip -p "$apk" assets/moksha-services/library.wasm.sha256 | cmp - "$service/library.wasm.sha256"
unzip -p "$apk" assets/moksha-runtime.txt | cmp - build/generated/moksha/standaloneDeveloperAssets/moksha-runtime.txt
```

Each comparison should exit successfully without output. If the trust file is absent, check the workspace Moksha (Dev) build and rebuild the applet. A matching asset alone cannot confirm that a browser is available or that switching works.

### Exercise changed journeys

- Open a story, load another thread part and return to the same row. Rotate during search and draft editing. Repeat with large text, TalkBack and motion disabled.
- Save a synthetic item with a note and two folders. Remove one membership, reopen offline and check the other folder and note. Remove and undo. Restore a backup twice and check the duplicate count.
- Check that posting, voting, moderation and sign-out open the website without a native write. Some Android cases still expect native votes or Hide. Report these separately. Keep the switches off. Use controlled fixtures for adapter commands, delayed account changes and interrupted dispatch. Check that private rows disappear and recovery never sends a second command.

## Share the result

Stage only your own paths. Keep private data, credentials, machine paths and generated outputs out of Git. Follow [the applet commit procedure](AGENTS.md#applet-commits). Give each independently checked change a focused subject such as `docs/(setup): explain the local check`. Explain the prior behavior, new behavior, checks and limits in the body. Update the affected tasks with observable completion criteria.

Publish only on request. Fetch first, inspect the full outgoing range and stop on divergence or rejection. Never force-push. Verify the remote SHA after pushing. Normally open the task branch's pull request against `develop`. A direct push to `develop` requires its own explicit request.
