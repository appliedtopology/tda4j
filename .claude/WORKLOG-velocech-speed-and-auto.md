# Velocech: speed, the Auto rule, ties (#376, 2026-12-13)

Second pass on `Engine.Velocech` (PR #379), after `WORKLOG-velocech.md`. Measurements: 4 cores, one JVM per run, `-Xmx12g`,
`VelocechBenchmarkSpec` (best of two trials inside one warmed JVM for `auto`, one trial for the others), machine noise 10-20%.

## Where the time went, and what was done

JFR and counters on Gaussian clouds, n = 1,500 in R^3: 1.13M `deadGrade` calls (one per non-tree edge, 98% of them crowded),
18M crowded pops and 8.7M stored pops in them, and only 26,700 triangles processed. So the cost was the cascade of crowded
edges that finds nothing.

1. **A bound on `deadGrade`** (`bound`, `untilOf`). Skipping every crowded edge in the outer loop is WRONG: the differential fuzz
   (old engine, same cloud) showed a different death for one bar (gauss seed 5, n = 36, R^3, Z/3: 0.7427 against 0.7852). What is
   valid: a crowded edge whose two shorter edges have a bound at most its own grade has `deadGrade` equal to it. The bound is
   a `Float` rounded up and is never too small because the true death grade only falls as columns are stored. R^3, n = 1,500:
   5.1 s to 1.45 s; n = 3,000: 31 s to 7.5 s.
2. **Witness scan without ranks** (`computeWitness`): the neighbour lists of `a` and `b` read side by side. `rankIn` was 40-50%
   of the profile at n = 3,000 (binary searches over a 36 MB table). Scanning only one list misses witnesses (mutant killed).
3. **An open-addressing `LongSet`** for the triangles met, no `Tuple3` in the triangle loop (at d = 20 the boxed set was 40%).
   R^3, n = 3,000: 3.9 s; R^8: 17 s to 6.6 s; d = 20, n = 1,000 unchanged (10 s) within noise.
4. **Triangles with a point inside their ball are left out** (`crowdedTriangle`, `Probe = 6` points nearest one vertex). A
   noisy torus in R^4, n = 1,000: 3.4M columns reduced, 1,143 stored, 99.7% of the reductions gave zero; with the test 3,900
   columns and 3.5M triangles skipped; 24 s to 2-3 s, same 2,143 bars. Cost where nothing is skipped: Gaussian R^3 n = 3,000
   2.7 s to 3.3 s (+20%), R^8 and R^12 within noise. Probing three lists instead of one: torus 25% faster, R^3 +45%; one list
   it is. The apparent-pair argument needs the triangle acute (a right one has another facet of its own value) and the point
   strictly inside; `1 - Tol` margin.

Not done on purpose: the paper's lower threshold (Lemma 4.2) and its k+2 column copies: after 1-4 `Heap`/`reduceWork` are no
longer the profile of the torus (1,000 points; the `seen` set and the witness scan are), and the Gaussian profiles were
the witness scan and the sort of the lists before that. An open-addressed map for the
stored columns: `HashMap.findNode` is 3-7%. A sparse form of the tables for a small `maxFiltrationValue` and Scala.js timing
rows are still open (#376 keeps them).

## Ties

Lattices, cube corners and polygons in a shuffled order were refused 3-4% of the time ("stayed degenerate when moved"). Cause:
after the move, two acute triangles on one nearly right hypotenuse take `max(circumdiameter, nextUp(edge))` and so the same
double; `storedPrecedes`/`crowdedPrecedes` then set `tied` in a moved run, three times in a row. In a moved run that is the
rounding, so `tie()` is a no-op there and the order by number stands. Checked against `Engine.Cohomology` (values rounded to
1e-8, bars shorter than 1e-9 dropped; sorting raw doubles gave 16 false mismatches from one-ULP births reordering the lists):
1,500 lattice subsets of {0..3}^2,3 (62 refused before, 0 after, 0 different), 2,400 from grids, triangular lattices, polygons
with and without centre, cube corners with duplicates, 3- and 4-dimensional lattices (38 refused before, 0 after), 300 noisy tori,
spheres and planes in R^5 (0 different). The retry list is now `1e-9, 1e-8, 1e-7` twice with other draws: one run in 3,000
met a near-tie within `1e-12` in each of the three moves.

## Auto

`Input.velocechApplies`: `complex eq Cech`, points, `maxDimension` GIVEN and <= 1, cycles, no zero-length bars, `characteristic
!= 0`, `Velocech.supports`. A degenerate cloud (`Velocech.DegenerateInput`, an `IllegalStateException`) goes to `Cohomology` only
under `Auto`. `generic(engine)` is the old last branch of `solve`. Facade: `velocechAuto` in `dispatchFull`, only with no `engine`
option; `TDA4jSpec`'s "default engine for every complex" example now asks for `maxDimension 2` for `cech`. The representatives
differ from the cohomology engine's (same bars), which is how `VelocechSpec` and `VelocechFacadeSpec` tell the engines apart.
Mutants: Auto never picking Velocech, no fallback, facade rule off: each killed by one example.

Rule of thumb behind it: against the Cech stream under `Cohomology` (the only alternative `Auto` had for this complex) Velocech
is 30x faster or more at n = 300 in every family, so there is nothing to sweep for a threshold. Against `AlphaShapes` (a
different `complex`, never `Auto`'s to choose) it is the user's call; the table the user guide quotes:

| 1,000 points | Velocech | alpha | note |
|---|---|---|---|
| Gaussian R^2, R^3 | 0.30, 0.28 s | 0.14, 0.18 s | alpha; at 3,000 points R^3 2.95 s against 0.47 s |
| Gaussian R^5, R^6 | 0.28, 0.32 s | 4.8, 32 s | Velocech |
| sphere in R^3, R^4 | 0.33, 0.30 s | 0.52, 5.5 s | Velocech |
| noisy torus in R^4 | 2.0 s | 0.76 s | alpha (was 18 s before the fourth item); at 2,000 points 21 s |
| Gaussian R^8, R^12 | 0.47, 1.0 s | not built | Velocech |

Cech stream (cohomology engine), 300 points: 3.0-3.4 s (gauss, sphere, R^2-R^8), 5.4-7.1 s (torus); Velocech 0.02-0.08 s.
Scala.js (node, fast link, same clouds, same bar counts as the JVM): about twice the JVM time (1,000 Gaussian points: R^3 0.57 s
against 0.29 s, R^6 0.76 against 0.35, R^8 1.17 against 0.48; 300 points 0.06-0.11 s). Unverified: memory at 20,000 points (the table
is 7 n^2 bytes, 2.8 GB).

## Still open

#376 (sparse tables for a small `maxFiltrationValue`, Scala.js rows; the torus in R^4 at 2,000 points is still 21 s; the profile at 1,000 points is the
`seen` set and the witness scan, not the reductions, and 2,000 was not profiled), #377 (degrees 2 and up, cocycles, `Q`), #380 (Helix on
near-cospherical clouds).
