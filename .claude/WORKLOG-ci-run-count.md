# How many times the suite runs for one release (2026-11-29)

Point-in-time record. Mikael counted six full runs of the 7-10 minute suite for one release: pre-flight, `sbt release`,
push of `mikael`, PR creation, merge queue, push to `scala` after the merge. Asked for the obvious cuts. Change is in PR #364.

## What actually ran

| step | ran the suite? | why |
|---|---|---|
| pre-flight, by hand (`RELEASE.md`) | yes, local | the documented pre-flight said `sbt "clean ; test"` |
| `sbt release` | yes, local | `runTest` in `releaseProcess` |
| push of `mikael` | no | `test.yml` and `lint.yml` list `push: branches: [scala]`; no other workflow triggers on a branch push (`docs.yml` is `scala` only, `demo.yml` and `release.yml` are dispatch/tags, `coverage.yml` and `snapshot.yml` are cron or PR-on-their-own-files) |
| PR creation | yes, CI (`pull_request`) | pushing to `mikael` and opening its PR is ONE run, the push alone starts nothing |
| merge queue | yes, CI (`merge_group`) | the run that gates the merge |
| push to `scala` after the merge | yes, CI (`push`) | on the same commit the queue had just passed |

So five full runs, not six: steps 3 and 4 of the count were one.

## Evidence that the push run repeats the queue's run

For the three most recent queue merges (`e91266c` #359, `998cda4` #361, `5591c57` #362) the `merge_group` run of
`test.yml` has `head_sha` equal to the SHA of the later `push` run, and succeeded. GitHub's queue fast-forwards the base
to the tested merge-group commit. The one push run with no queue run of its SHA is `a1195c3` (#301, 2026-11-04, actor
`michiexile`, not `github-merge-queue[bot]`): a merge that bypassed the queue does happen, so the push trigger stays and
the build jobs skip only when a successful queue run of that SHA exists.

The lookup, `gh api repos/R/actions/workflows/test.yml/runs?head_sha=SHA&event=merge_group&status=success --jq .total_count`,
answered 1 for `998cda4` and `5591c57` (test.yml) and `998cda4` (lint.yml), 0 for `a1195c3` and for a made-up SHA. The
step's script, extracted from the YAML and run with `EVENT=push` against those SHAs, wrote `code=false` for the first
three and `code=true` for the last two and for `EVENT=merge_group`; with a `gh` that exits 1, or prints garbage, it writes
`code=true` (the suite runs).

## What depends on the push run (nothing else reads it)

`docs.yml` deploys on a push to `scala` and builds the docs itself (no `needs`, no workflow_run); `snapshot.yml` decides by
`version.sbt` and its own last successful run (`gh run list --workflow snapshot.yml`); `release.yml` does not read test
results. The one reader is the README badge (`test.yml/badge.svg?branch=scala`, same for lint): it shows the latest run on
`scala`, so the trigger stays and the jobs skip (skipped jobs report as passed), instead of dropping `push`, which would
leave the badge on a stale run.

## The release side: why `runTest` stays

Dropping `runTest` instead of the pre-flight run was the alternative. It stays because it is the only check before the
irreversible step: Central cannot be undone, and in the release-through-a-PR flow CI sees the release commit only after
the publish. It runs before `setReleaseVersion`, so a failure changes nothing. The by-hand pre-flight run is the redundant
one: CI has run the commit already, sbt-release's own checks run before any step acts (`initialVcsChecks` refuses a dirty
working tree, untracked files being ignored here by `releaseIgnoreUntrackedFiles := true`; `checkUpstream` asks whether to
go on when the upstream branch has commits the local one lacks; both names and messages read from the 1.5.0 jar), and so do
`checkHeap` and `checkTags` (`release.sbt`).

## Not done / not verified

- The first push to `scala` after this PR merges is the first real run of the new step: look at its `changes` job (a
  `::notice::` line says the queue had passed the commit). The permission `actions: read` is set on the job, which also
  needs `contents: read` for the checkout (both are listed).
- Option left alone: skipping the PR run for a release PR that only moves `version.sbt` and the changelog. The queue runs
  everything anyway, but required checks that skip on a `version.sbt` change are a rule worth deciding, not slipping in.
- Moving the Central publish into `release.yml` (the coordinator's "later").
- A pre-flight credentials check (the `~/.sbt/sonatype_credentials` file, a signing key): not added; `publishSigned` and
  `sonaRelease` fail without them, after the tag exists locally.
