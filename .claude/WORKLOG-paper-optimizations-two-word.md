# Forest columns and cofacet streams with two-word keys (2026-12-02)

PR #373; what it leaves open: #372.

Request (Mikael, relaying a benchmark of the edge-block paper's patches on a 64 x 64 lattice): TDA4j was not faster there (546 s
against 581 s), because the patch (`WORKLOG-paper-optimizations.md`) applied only where a simplex key fits one 64-bit word, and
4,096 points to degree 4 need more. Can the optimizations also run with the two-word keys? Timings below are local (4 cores,
JVM 21, `-Xmx6g`, one thread, `PaperBenchmarkDriver engine=parallel`, one JVM per measurement); the benchmark's own server numbers
are not ours.

## Which two words

`ParallelRipser`'s key is one `Long` (`block << bits | index`) when `bits + bitlen(edges + 1) <= 63`, with `bits` the width of the
largest `C(n, q)`, `q <= maxDim + 2`. Otherwise (`Space.wide`) the key is the index part alone and the block is an `Int` beside it
in every array that orders keys. It is NOT a 126-bit index: `Space` still requires `bits <= 63`, and the 126-bit index
(`WideSimplexIndexing`, `WORKLOG-two-word-indices.md`) belongs to the sequential `PackedRipserCohomologyEngine`.

For 4,096 points: `C(4096, 4)` takes 44 bits, `C(4096, 5)` 54, `C(4096, 6)` 63 (6.5e18 < 2^63). A 64 x 64 lattice has 8,064 edges
at threshold 1 (13 bits), 16,002 at 1.5 (14 bits), so degree 3 (54 + 13) and degree 4 (63 + 13) are both two-word, and only
degree 2 (44 + 13) was one word. Degree 5 and up on 4,096 points still fails the `bits <= 63` requirement (`C(4096, 7)` is 3.8e21).

## What the forest and the streams assumed, and what changed

- **`ForestColumns`**: `applies` no longer asks for one-word keys. `columns(space, threads)` returns `Found(keys, blocks)`; the
  sweep records each emitted key's block (the edge `r + 1` it is filed under) and the tasks' parts are concatenated in edge order,
  so the blocks ascend and only the runs of one block are sorted by key. `compute` keeps returning the keys.
- **`CofacetStream`**: takes `startBlock` beside `startKey` (the pivot a stream starts after: its key does not hold its block any
  more, so "after" is `block > startBlock || block == startBlock && key > startKey`); keeps `headBlock` beside `headKey`; a
  stream that is a `Bound` has key -1 in the two-word layout, below every key of its block (the one-word bound is
  `block << bits`).
- **`StreamColumn`**: with `wide` the heap holds each stream's block next to its key and orders by block, then key. Equal keys are
  one simplex, so one block: the sum of the coefficients at a key (and `advanceKey`) compare keys only. `pivotBlock` is the pivot's
  block. `ModMap` (the column `V` of a reduced column) keeps the blocks of its keys, and `Owner.vBlocks` stores them, so a stream
  for an entry of `V` knows its block.
- **The engine**: `byStreams` and `byForest` no longer exclude `wide`; `persistence` takes `levelBlocks` from the forest's blocks.
- No change to the heap-based path, to apparent-pair finding, or to the cleared set (a pivot's key names the simplex).

## Verification

- `ParallelForestColumnsSpec` and `ParallelCofacetStreamsSpec` run each of their checks with `forceWide` as well: the columns
  against the brute-force definition on `(block, key)` cells, the same columns from tasks over edge ranges, a whole run against the
  run that lists the simplices / keeps heaps (pairs, bars, essential columns, logs, additions, cocycles, term for term),
  `R = delta V` against the heap run's stored column, over 9 inputs x 10 edge/block orders x F_17, F_3, F_2 x 1 and 3 threads.
  New: the two layouts against each other (the forest's cells by `(block, index)`, and bars and cocycles by combinatorial index).
  Every other spec with a `wide` switch (`ParallelPackedCohomologySpec`, `ParallelEdgeTiesSpec`, `ParallelBlockOrderSpec`) now runs
  forest and streams in its two-word cases too.
- Mutants (one change at a time, run the two specs): block ignored in the heap order, `afterStart` without the block, `afterStart`
  inclusive, the `Bound` entered only when the start block is earlier, `swap` or `pop` forgetting the blocks, the block lost in
  `ModMap`, a wrong `vBlocks` entry, a wrong block recorded by the forest, the per-block sort of the forest dropped, a stream
  started with `startBlock = -1`: all die (the one that forgets the block in `pop` by a hang of the reduction, stopped by hand).
  One survives and is equivalent: comparing the block as well as the key in the sum of a key's
  coefficients (equal key, equal simplex).
- MiMa against 0.7.0 flags two constructors (`Owner` gets `vBlocks`, `CofacetStream` gets `startBlock`); both have commented
  `mimaBinaryIssueFilters` entries and a Breaking line, as the rule for a break inside a series asks.

## Timings (64 x 64 integer lattice, `dim=4`, one thread, `-Xmx6g`; old = the code before this change, two-word keys as it ran them)

| threshold | old | new | barcodes |
|---|---|---|---|
| 3.1 | 10.57 s (median of 3 after 1 warm-up) | 0.45 s (median of 5 after 2) | identical (`cmp` of the written bars) |
| 4.1 | 79.0 s (median of 2, no warm-up; 2.4 GB heap peak) | 1.08 s (median of 5 after 2; 1.4 GB) | identical |
| 5.1 | out of memory at `-Xmx6g` (not re-run with more) | 4.17 s (median of 3 after 1; 0.9 GB) | not comparable |

The bars of this lattice are only H0 and H1 (4,096 and 3,969): the higher degrees are all zero-length, so the identical bars say
little about degrees 2 to 4; the specs are what check the reduction there, term for term. The threshold of the benchmark that
prompted this is not known here; the ratio at 3.1 to 4.1 is 24x to 73x on this machine. Heap peaks are the pools' maxima in a
JVM that grows to its limit: read them as ordering.

## The one-word path, for regressions

`base` (the code before) against `new`, alternating JVMs, medians of 7 to 15 trials after warm-ups, one thread:

| input | base | new |
|---|---|---|
| 32 x 32 lattice, t 5.1, `dim=3` | 0.057 to 0.062 s | 0.070 to 0.076 s (3 rounds) |
| 200 random points in R^4, `dim=2` | 0.027 to 0.031 s | 0.030 to 0.035 s |
| torus of 1,000 points, `dim=2` | 2.30 to 2.34 s | 2.37 to 2.42 s |
| 192 points on a sphere, `dim=2` | 0.52 to 0.54 s | 0.55 to 0.56 s |

The first three rounds had the new code 2 to 5% slower in every pair, and the minima equal. A second set of three rounds with a
third variant (the original `StreamColumn`, so no `wide` test in the heap) had base, new and the variant inside each other's
scatter (the base's own median moved 0.53 to 0.61 s on the sphere between rounds). A variant with `before` out of line was no
better. So: a difference of at most about 5% on the one-word path, not separated from noise, with the cause not isolated. Not
confirmed, not ruled out: the extra `wide` tests in `StreamColumn`'s heap operations and `CofacetStream.afterStart` are the
candidates. The two layouts could be two final classes if it matters.

## Left

- Degree 5 and up on 4,096 points (`C(n, q) >= 2^63`): `ParallelRipser` refuses; a 126-bit index there is a different piece of work
  (`WORKLOG-two-word-indices.md`).
- Above 4,096 points (sparse ranks) the forest does not apply and the columns are listed, as before; the streams cover sparse ranks.
- A run that keeps its pairs (cycles) lists the simplices, as before.
- Scala.js: `tda4jJS/Test/compile`, `fastLinkJS` and the shared `ParallelRipserSpec` and `PersistenceVerbSpec` pass on Node 22; the
  rest of `tda4jJS/test` is CI's `test-js` (nothing in the change is JVM-only).
