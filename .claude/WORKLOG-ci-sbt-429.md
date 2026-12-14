# CI: the sbt launcher hits Maven Central's 429 on a cold cache (2026-12-14)

Two red jobs on `scala`, both the same failure: `[launcher] could not retrieve sbt <v>`, HTTP 429 from
repo1.maven.org and repo.scala-sbt.org, after about 17 minutes of coursier's own retries.

- `npm-package` of the v0.7.0 release merge (2026-11-29, sbt 2.1.0).
- the scheduled `Coverage` run (2026-12-14, sbt 2.1.1).

Cause: setup-sbt's cache is keyed on `**/*.sbt` and `**/*.properties`, so every sbt or plugin bump starts cold, and the
first jobs that run after it fetch sbt and its dependencies in one burst. A cloud session hit the same throttle
(`rules/scalajs.md` environment notes, memory `cloud-env-sbt-limits`).

Fix: `.github/actions/setup-sbt` wraps `sbt/setup-sbt@v1` and then runs `sbt --server update` up to 6 times (300 s each, a
pause of 30 s x attempt between them). Every attempt keeps what it downloaded, which is what made
`.claude/scripts/install-sbt.sh` work; one long attempt does not get through, several short ones do. All 12 setup steps
in `.github/workflows/` use it. Locally: `update` on a warm cache exits 0 in 8 s.

Not done: a Maven Central mirror in front. With `-Dsbt.repository.config` the launcher fetched sbt from the Google mirror,
but the build's own plugin resolution still reached repo1.maven.org and failed with 429, so a mirror needs more than the
launcher flags; retry was the smaller change. Unverified until the next cold-cache run: the action was only run on a warm
cache here.
