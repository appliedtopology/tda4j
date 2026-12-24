# CI: the sbt launcher hits Maven Central's 429 on a cold cache (2026-12-14)

Two red jobs on `scala`, both the same failure: `[launcher] could not retrieve sbt <v>`, HTTP 429 from
repo1.maven.org and repo.scala-sbt.org, after about 17 minutes of coursier's own retries.

- `npm-package` of the v0.7.0 release merge (2026-11-29, sbt 2.1.0).
- the scheduled `Coverage` run (2026-12-14, sbt 2.1.1).

Cause: setup-sbt's cache is keyed on `**/*.sbt` and `**/*.properties`, so every sbt or plugin bump starts cold, and the
first jobs that run after it fetch sbt and its dependencies in one burst. A cloud session hit the same throttle
(`rules/scalajs.md` environment notes, memory `cloud-env-sbt-limits`).

First fix, withdrawn the same day: `.github/actions/setup-sbt` ran `sbt update` up to 6 times with a 300 s limit and a pause
between attempts. A dispatched `test.yml` run on the PR branch showed it fails where it matters: the jobs with a warm cache
took 40 s, but `interactive-pages` started cold, every attempt hit its 300 s limit inside coursier's wait for Maven Central's
`Retry-After` (about 60 s per file, restarted each time), and the step failed after 40 minutes, worse than the 17 minutes
before.

Fix: the same action now restores `~/.sbt/boot`, `~/.cache/coursier` and `~/.ivy2/cache` with `actions/cache` under a key of the
build files and a restore key without them, so a bump starts from the previous bump's downloads and only the new sbt jars
come from Maven Central, then runs `sbt update` (3 attempts, no per-attempt limit). All 12 setup steps in `.github/workflows/`
use it.

Not done: a Maven Central mirror in front. With `-Dsbt.repository.config` the launcher fetched sbt from the Google mirror,
but the build's own plugin resolution still reached repo1.maven.org and failed with 429, so a mirror needs more than the
launcher flags.

Unverified until a real bump: the restore-key path is exercised here by changing a `.sbt` file between two dispatched runs.
