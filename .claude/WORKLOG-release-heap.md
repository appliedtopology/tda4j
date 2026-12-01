# Release run on a small sbt heap, the redundant `sonaUpload`, and the tag push (2026-11-29)

Point-in-time record. Mikael's `sbt release` from IntelliJ, on `mikael` (== `scala` 998cda4, sbt 2.1.0, Temurin 21.0.1),
gave a new error on every run, and was finally run to the end after the sbt heap was raised to 4 GB. The rules that came
out of it are in `RELEASE.md` ("3. Run the release") and `release.sbt` (two checks).

## The errors

| run | what Mikael saw |
|---|---|
| 2026-11-26 | `value BufferedWriter is not a member of java.io` and `Expected a type, but found a term: BufferedWriter` in `src/main/scalajvm/.../io/FileAccess.scala` |
| 2026-11-29, 1st | `package.scala:40:4 no eligible member BruteForce at org.appliedtopology.tda4j`, ending `(tda4j / Compile / compileIncremental) Compilation failed` after the Scala.js row's tests had run |
| 2026-11-29, 2nd | `java.lang.OutOfMemoryError: Java heap space` in the compiler's class writer, test-compile of 309 sources, `[launcher] error during sbt launcher: OutOfMemoryError` |
| 2026-11-29, 3rd | (the 1st error absent) |
| 2026-11-29, 4th, heap 4 GB | `publishSigned`, `sonaUpload`, `sonaRelease` went through; the last step failed on a tag (below) |

The JVM row's compile failing does not stop the Scala.js row's tests: the two rows are independent tasks of the root's
`test`, so "tests are scrolling" did not mean the compile had passed. The release stops at the end, before any
commit (`runTest` comes before `setReleaseVersion`).

## What was ruled out, here (cloud container, 4 cores)

- The sources: a clean `clean ; compile` of both rows at 998cda4 passes with 168 (JVM) and 169 (JS) sources, the counts of
  Mikael's log. `BruteForce` is one `open class` in `streams/FiniteMetricSpace.scala`, exported once, unchanged since
  2026-10-24. No two class files differ only by case.
- His JDK: Temurin 21.0.1 (Linux build), 8 clean compiles with the sbt disk cache emptied each time, all green.
- A second sbt JVM on the same checkout (two `sbt-launch.jar` processes, one running `clean ; compile`, the other
  `compile` started 8, 25 and 40 s later): all green. The rule "never two sbts on one checkout" stays, this was not
  the cause.
- `set ... Compile / sources ~= ...` with a different source order: the `set` expressions were wrong, not run.

## What reproduces: the heap

`clean ; Test/compile` at `-Xmx1024m` and `-Xmx1536m` (JDK 21.0.1): all three runs fail, with `OutOfMemoryError`s (3, 8 and
5 of them) and 36, 5 and 40 `[error]` lines. The two lookup errors ("no eligible member", "not a member of java.io") did
NOT appear in these runs. `clean ; test` (the release's own `runTest`, root aggregate, both rows, 724 specs) passes at
`-Xmx2g` in 6 min 50 s, no OutOfMemoryError. IntelliJ starts sbt with its own heap and does not read `.jvmopts`; Mikael's
runs failed there, and went through after he set 4 GB in the IDE's sbt settings (the launch command showed it).

Inference, not a measurement: a starved JVM loses classpath/package lookups intermittently before it throws, and the two
lookup errors were that. The OOM is reproduced; the lookup errors on a small heap are not.

## What `sonaUpload` and `sonaRelease` do (sbt 2.1.0, read from `Publishing`, `SonaClient`, `Defaults`)

- Both commands go through the same action, which uploads a bundle: `sonaUpload` with `UserManaged` (stops at
  `VALIDATED`, to be published by hand), `sonaRelease` with `Automatic` (waits for `PUBLISHED`). `release.sbt` ran both, so
  the bundle was uploaded twice (Mikael's log has two `uploading bundle` lines). `sonaRelease` alone is enough: removed.
- The bundle is `sonaBundle`: the zip of `stagingDirectory` (`target/sona-staging`, what every row's `publishSigned`
  writes), with `sonaBundle / aggregate := false`. The deployment is named by the root project (`tda4j-root`); the
  contents were `tda4j_3` and `tda4j_sjs1_3` (Mikael saw both `Publishing to Maven repo: ...` lines).
- The `PUBLISHING k/n` lines count status checks, `n` is a literal letter; `waitForDeploy` loops until a terminal state.
  No cap was found in the code. A single status request times out after 10 minutes.

## The tag push

`pushChanges` ends with `git push --tags`, which pushes every local tag. Mikael's local `v0.7.0-preview` (the
hand-made trial tag of 2026-10-20) differs from the remote's: git rejected it and sbt exited non-zero AFTER the branch
and the new `v0.7.0` tag had gone up and the bundle was published. The release was complete, the exit code said not.

`release.yml` runs on any pushed `v*` tag, but its second step fails the run unless the tagged commit is reachable from
`origin/scala`. A release made on `mikael` therefore turns that first run red until the pull request is merged with a
MERGE commit (squash and rebase create new commits; the tagged one is never reachable). Then re-run it.

## What changed in the repo

- `release.sbt`: `checkHeap` (stops under 2000 MB of max heap, message with the fix), `checkTags` (stops when a local tag
  differs from the remote's of the same name), both run as the `check` of a step, which sbt-release runs before any step
  acts; `sonaUpload` removed.
- `RELEASE.md`: "Before you start" points, the deployment label, the `PUBLISHING` lines, releasing through a pull request,
  the reachability check in `release.yml`'s description.

Tried in a scratch clone with a local bare remote: 1 GB heap stops with the message; 4 GB and a diverging
`v0.7.0-preview` stops naming the tag; 4 GB with agreeing tags (plus tags only on one side) passes both checks and changes
nothing. One trap: in a `.sbt` file `Runtime` is sbt's configuration, so `java.lang.Runtime` is spelled out; scalafmt's
sbt dialect cannot parse a braceless `match` there.

## Not done / not verified

- The minimum of 2000 MB is the heap at which the whole `clean ; test` passed here on 4 cores; a many-core machine may need
  more. Mikael's run was at 4 GB.
- The two lookup errors were not reproduced on a small heap (see above).
- `release.yml`'s run for `v0.7.0`, the Portal state after `PUBLISHED`, and the leftover `VALIDATED` deployment from the
  first `sonaUpload` are on Mikael's side.
