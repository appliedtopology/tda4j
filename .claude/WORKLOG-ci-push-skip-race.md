# The push-run skip met a race on its first real use (2026-12-01)

Point-in-time record. `WORKLOG-ci-run-count.md` (PR #364) made `test.yml` and `lint.yml` skip the build jobs on a push to
`scala` when a successful `merge_group` run of the same workflow exists for the SHA. #364 merged on 2026-12-01 at 01:17 UTC,
batched in the queue with #367 and #365 (one push, head `3f88705`).

## What the first real push did

- `lint.yml` push run `46552114475`: `changes` found the queue's lint run finished and successful, `lint` was skipped.
- `test.yml` push run `46552114393`: created 01:17:11, `changes` looked up at 01:17:22 and found no successful queue run, so
  the whole suite ran. The queue's `merge_group` run `46551139988` (same SHA) finished at 01:17:32: its last job,
  `interactive-pages` (01:10:26 to 01:17:32), ended 21 s after the push began, while `test` had ended at 01:15:13 and
  `test-js` at 01:16:02. The queue merges when the required checks have passed, and the ruleset "All green before merge"
  (id 24376695, read with `gh api repos/appliedtopology/tda4j/rulesets/24376695`) requires `lint`, `test`, `test-js`, `mima`,
  `docs-build` and `npm-package`: `interactive-pages` (the slowest job, about 7 minutes) and `python-package` are not
  required, so the queue lands a commit while they can still be running.

So the lookup `status=success` meant "finished and passed", and a run that has not finished looked like "never tested".

## The change

The `changes` job now asks for every `merge_group` run of the workflow on the SHA, without a status filter, and classifies:
`passed` (a run concluded `success`), `running` (a run not completed, and none passed), `none` (no run, only failed ones, or a
failed lookup). `running` is polled every 30 s, at most 40 times; `passed` skips the build, anything else runs it. The job
timeout is 25 minutes (was 5).

Tried: the step extracted from the YAML and run against the real API (`3f88705` passed for test.yml and lint.yml;
`a1195c3`, a bypassed merge, `none`; `226f5b8`, a queue run that failed, `none`; `EVENT=merge_group` runs the build), and with
a `gh` shim returning canned runs plus a `sleep` shim: running, running, passed gives `code=false` after 3 lookups; running then
failed gives `code=true`; a failed rerun beside an in-progress one waits; no run gives `code=true` at once; running for good
stops at 40 lookups with `code=true`.

## Not verified

- The wait itself on a real push: the next merge through the queue that finishes its last job after the merge shows it. Look
  at the `changes` job of the push run (its duration, the notice line, the skipped jobs).
- A failure of `interactive-pages` or `python-package` after the merge: the push waits for the queue's run, sees no success,
  and runs the whole suite, so it shows on `scala`, but the commit has already landed. Adding the two to the ruleset's
  required checks would make the queue wait for them (the merge is then as slow as `interactive-pages`, about 2 minutes
  more than `test`) and every push skip at once. That is a repository setting and the project lead's call; not changed.
