# Match the package name to the repository

The repository is `moksha-apps/news.ycombinator.com`. The private npm package now uses `@moksha-apps/news.ycombinator.com` in `package.json` and the lockfile, in place of the earlier organization and name. The worktree example in `CONTRIBUTING.md` uses the same name.

The app version, applet ID, Android package and SDK versions did not change. Dated specs and earlier records keep the names that were true when they were written.

Type checking, the source tests and the manifest check passed. No APK was built because no app source or build input changed.
