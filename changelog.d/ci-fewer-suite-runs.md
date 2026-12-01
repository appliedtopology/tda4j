### Build, CI and Documentation

- A release no longer runs the whole suite by hand first: `RELEASE.md`'s pre-flight relies on the merge queue's run of the
  commit, and `sbt release`'s own `clean ; test` stays as the one local run, before anything is committed or published.
  The Test and Lint workflows skip the build jobs on the push to `scala` that follows a merge, when the merge queue has
  already passed that very commit (a merge the queue did not test still gets the full run). Pushing to a branch that has
  no pull request starts nothing, as before.
