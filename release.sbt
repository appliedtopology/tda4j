import ReleaseTransformations.*

// sbt-release runs the `check` of every step before the first step acts, so a release that cannot finish stops here,
// before it bumps, commits or tags anything. RELEASE.md, "Before you start", says how to fix each.

// The release compiles and tests both platforms in sbt's own JVM. A heap that is too small does not fail cleanly:
// before it runs out of memory the compiler loses lookups ("no eligible member BruteForce at
// org.appliedtopology.tda4j", "value BufferedWriter is not a member of java.io"), a different one on each run. An IDE
// starts sbt with a heap of its own and ignores `.jvmopts` (`.claude/WORKLOG-release-heap.md`).
val minReleaseHeapMB = 2000L

val checkHeap: ReleaseStep = ReleaseStep(
  action = (st: State) => st,
  check = { (st: State) =>
    val mb = java.lang.Runtime.getRuntime.maxMemory / (1024 * 1024) // sbt's own `Runtime` is a configuration
    if (mb < minReleaseHeapMB)
      sys.error(
        s"The release needs an sbt heap of at least $minReleaseHeapMB MB (4096 is comfortable); this one has $mb MB. " +
          "From a terminal: `sbt -J-Xmx4G release` (run `sbt shutdown` first, a running sbt keeps its heap). " +
          "In IntelliJ: raise the maximum heap in Settings > Build Tools > sbt."
      )
    st
  }
)

// `pushChanges` runs `git push --tags`, which pushes EVERY local tag. A local tag that differs from the remote's of the
// same name (a trial tag moved or re-made locally) is rejected, and the step fails after the bundle is already live on
// Central: the release is done, the exit code says it is not.
val checkTags: ReleaseStep = ReleaseStep(
  action = (st: State) => st,
  check = { (st: State) =>
    val vcs = Project.extract(st).get(releaseVcs).getOrElse(sys.error("The release needs a git checkout."))
    // tag name -> object id, from lines of the form `<id><separator>refs/tags/<name>`
    def tags(lines: Seq[String], separator: Char): Map[String, String] =
      lines.flatMap { line =>
        line.split(separator) match {
          case Array(id, ref) if ref.startsWith("refs/tags/") => Some(ref.stripPrefix("refs/tags/") -> id.trim)
          case _                                              => None
        }
      }.toMap
    val local = tags(vcs.cmd("for-each-ref", "--format=%(objectname) %(refname)", "refs/tags").lineStream.toList, ' ')
    val remote = tags(vcs.cmd("ls-remote", "--tags", "--refs", vcs.trackingRemote).lineStream.toList, '\t')
    val differing = local.keys.filter(name => remote.get(name).exists(_ != local(name))).toList.sorted
    if (differing.nonEmpty)
      sys.error(
        s"These local tags differ from the ones on ${vcs.trackingRemote}, and `git push --tags` would be rejected " +
          s"at the last step: ${differing.mkString(", ")}. Replace each with the remote's: " +
          differing.map(t => s"`git tag -d $t && git fetch ${vcs.trackingRemote} tag $t`").mkString(" and ") + "."
      )
    st
  }
)

// `runTest` is the release's one local run of the suite, and it stays: it runs on the checkout that is about to be
// published, before any commit or tag, and what comes after it (Central) cannot be undone. The pre-flight in RELEASE.md
// therefore does not run the suite by hand, and CI skips the push to `scala` that the merge queue has already tested.
//
// `sonaRelease` uploads the staged bundle itself and waits until Central has published it. A `sonaUpload` before it
// uploads the same bundle a first time (and stops at "validated", to be published by hand in the Portal), which leaves
// a second deployment waiting there.
releaseProcess := Seq[ReleaseStep](
  checkHeap,
  checkTags,
  checkSnapshotDependencies,
  inquireVersions,
  runClean,
  runTest,
  setReleaseVersion,
  commitReleaseVersion,
  tagRelease,
  releaseStepCommand("publishSigned"),
  releaseStepCommand("sonaRelease"),
  setNextVersion,
  commitNextVersion,
  pushChanges
)

releaseIgnoreUntrackedFiles := true
