# CI: what the shared sbt cache lacked (2026-12-24, #393)

The merge-queue run of #390 failed in `npm-package` on HTTP 429 for `scalajs-linker_3:1.22.0`, with the shared cache restored.
The cache was saved after `sbt update`, which does not fetch everything the jobs use, and an existing key is never saved again.

Audit, run locally: set every cached file's access time back, run one command without sbt's disk cache, list the files read, and
compare by module with what `sbt update` reads.

| job | beyond `sbt update` |
|---|---|
| test, python-package, interactive-pages (JVM compile, assembly) | nothing |
| Scala.js compile | nothing |
| link (`npm-package`, `test-js`) | `scalajs-linker` and what it needs; `Global / scalaJSLinkerImpl / fullClasspath` resolves it |
| `docs-build`, Docs | Scala 3.8.4 (with 3.9.0 the docs build needs nothing more) |
| `lint` | scalafmt 3.11.1 and scalameta, 23 modules |
| Coverage (`coverage ; tda4j/update`) | nothing |
| `mima` | the released jar: own cache, `WORKLOG-ci-mima-baseline-cache.md` |

Not covered on purpose: `demo/`, a separate build with its own sbt (2.0.10), built only by `demo.yml` and `release.yml`; and what
npm, pip and Playwright download, which is not Maven Central's.

`setup-sbt` fetches the three, saves under a new key (`sbt-deps-v2-`, `.scalafmt.conf` included), and skips the resolve step on
an exact match. `report-downloads` lists by change time what a job fetched after setup-sbt, so the next gap shows without a
failure.

Not checked locally: a complete resolve, because Maven Central answered 404 for the linker and 3.8.4 in the session. Checked: the
step refuses when one of them, or scalafmt, cannot be downloaded, and the rest of it runs.
