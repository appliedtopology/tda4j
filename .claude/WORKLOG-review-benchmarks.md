# Benchmarks for the journal review: representatives inside the timing, bars-only ablation (2026-11-30)

Request (project lead, for his own 32-thread server): tune the harness so the remaining review benchmarks run as plain
`bench/run.sh` commands, without `final_run.sh` (he does not use it). The review asks (1) representatives built inside the
timing on the 9 VR cases, cycles and cocycles, F2 and F17; (2) the block-parallel engine with cocycles on: thread sweep and
the 9 cases on one thread; (3) default engine in Ripser order, bars-only, against the block-parallel engine, bars-only,
one thread, 9 cases; (4) three repeats of `cube10_40` for TDA4j, ripser.cpp, giotto-ph; (5) optional repeats of the
single-run cells.

## Findings

- **The verb has no bars-only switch** (#366): `Persistence` always attaches representatives. The smallest addition is a
  driver row on the engine's own entry point, `PackedRipserCohomologyEngine.pairedCohomology(cocycles = false,
  zeroLengthCocycles = false)`: `engine=ripser reps=none` in `PaperBenchmarkDriver`, `tda4j-ripser-bars` in the harness
  (an experiment row). Its bars equal the verb's (spec, both fields, with and without a threshold).
- **Representatives were already built inside the timer** of every verb row (`Persistence`'s Ripser engine builds them
  eagerly and decodes them to `Simplex` chains; `ParallelRipser`'s `LazyChain`s are forced by
  `computeAllRepresentatives = true`). What `read=true` adds is proof and the cost of walking the terms: the `-read` rows
  sum the term counts into `terms_read`. They have names of their own (`tda4j-read`, `tda4j-cocycles-read`,
  `tda4j-parallelverb-1t-read`, `tda4j-parallelverb-mt-read`) so the keys of an earlier summary are not overwritten.
- `bench-to-tex.py` (the paper's copy, not this repository) learned to read `sweep.csv`: it emits
  `threads/<case>/<tool>/<t>/{status,warm,mem}`.

## Not measured

Only toy data was run here (smoke runs on small clouds). One hint, unverified until item 3 runs at scale: on a 96-point
sphere the Ripser-order bars-only row was about as fast as the cocycles row, while the block-parallel bars-only row was
several times faster, i.e. the block order explains most of the one-thread gap of #223 and the skipped representatives
little. Wall times quoted for the server are the project lead's estimates scaled by the lane split, not measurements.
Three concurrent lanes share the L3 and memory bandwidth: the run script times two rows alone and during the lanes
(`bench.py anchors`) and writes the comparison next to the results.
