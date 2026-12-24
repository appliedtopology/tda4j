# CI: the mima job downloaded its baseline in every run (2026-12-24, #391)

PR #390's `mima` job waited 8 minutes on Maven Central and failed: HTTP 429 for `tda4j_3-0.7.0.pom`. The step normally takes 31
to 87 s; a re-run passed.

- Why it was never cached: setup-sbt saves `~/.cache/coursier` under a key of the build files after `sbt update`, which does
  not fetch `mimaPreviousArtifacts`; once the key exists, later jobs do not save ("Cache hit occurred on the primary key").
- MiMa resolved the baseline with its dependencies, whose versions move with every bump. It reads the jar only, so
  `mimaPreviousArtifacts` is `intransitive()` now and the cache is one directory of about 6 MB.
- `.github/actions/mima-baseline`: own cache, key the newest plain `v*` tag. GitHub shows a pull request only the caches of its
  own ref and of the base branch, and `mima` is skipped on pushes the merge queue tested, so `docs.yml` fills it on `scala`.
- The fetch switches sbt's disk cache off: with it, `mimaPreviousClassfiles` reported success with the jar deleted.

Checked locally, with a 0.7.0 jar and POM built from the tag in coursier's cache (Maven Central answered 404 from the
session): the fetch succeeds with them and fails without them; the report passes, and finds the two filtered breaks when the filters are
removed. Not checked before the merge: a pull request reading the cache that `docs.yml` saved.
