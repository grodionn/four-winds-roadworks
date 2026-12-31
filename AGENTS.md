# Working in this repository

- Check the current branch and local edits first. Keep unrelated changes intact. Continue on the user’s task branch. For new work, branch from the target version’s development branch (for example, `0.8.1/dev`), or from `main` for a fix to the current release. Use a short name such as `fix/bridge-landing`. Merge back into the same target.
- Before changing game code, identify the affected builds with `./gradlew -q roadSources -ProadFile=ClassName`. State the behaviour to preserve and a case that could break it. Keep moves separate from gameplay changes.
- Add a regression check for a fix, or record the steps for reproducing it in game. Run the root checks and build the affected projects one at a time. For source moves include previous consumers. Report failures and untested cases.
- For startup, recurring work, queue or cache changes, record a baseline first. Compare the same phases and output on the same device. Report slower phases. A single run cannot establish a speedup.
- After every patch follow [Checking the README](CONTRIBUTING.md#checking-the-readme).
- Commit only when asked. Use the user's existing Git identity for both author and committer. Check `git var GIT_AUTHOR_IDENT` and `git var GIT_COMMITTER_IDENT`. If either is missing or unexpected, ask the user. Never change Git identity, sign as an agent or add tool attribution trailers.
- Ask before publishing, rewriting history or deleting branches or tags unless explicitly requested.
