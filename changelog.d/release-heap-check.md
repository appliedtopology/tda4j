### Build, CI and Documentation

- `sbt release` stops before it changes anything when sbt's heap is under 2 GB (an IDE starts sbt with a heap of its own
  and ignores `.jvmopts`; a small heap gave compile errors that differed from run to run) or when a local tag differs
  from the remote's (`git push --tags` rejected it after the release was already on Central). The release process no
  longer runs `sonaUpload` before `sonaRelease`, which uploaded the bundle twice. `RELEASE.md` says what the release
  needs and how to release through a pull request.
