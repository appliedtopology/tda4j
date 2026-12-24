# Velocech degree 2 (#377, second part), 2026-12-14

Point-in-time record. The rules that come out of it are in `rules/velocech.md`. Open: #381 (a death bound for low intrinsic
dimension), #382 (lattices), #376 (sparse tables), degree 3 and up.

## What was asked

Mikael (2026-12-14): "Let's do degree 2, and some measurements to see whether it beats our other approaches", expecting it to, since most of
Ripser's optimisations are tuned for flag complexes. The paper implements degree 1 only (its method is stated for degree `k`, its code is H1 over
`Z/2`); degree 2 here is ours, built from the paper's crowded-simplex idea.

## The construction

- **Births**: the uncrowded acute triangles (no point strictly inside their circumscribed ball) that no degree-1 bar dies at. Counts from the
  earlier brute-force worklog (`WORKLOG-velocech-uncrowded-counts.md`) said they are few; `uncrowdedTriangles` finds them with an `n^3` loop per
  first vertex (parallel over it), stopping through the sorted neighbour list of the first vertex at the ball's diameter. It equals brute force
  (R^3 n=80 219 triangles, R^6 n=80 1,308, torus n=100 171, R^2 n=60 34). 1,000 points in R^6: 53,193 triangles in 1.05 s on 4 cores
  (2.9 s on one), R^8 156,145 in 1.4 s.
- **Reduction**: Ripser-style cohomology, births youngest first, the column the coboundary of the triangle (a tetrahedron for every other point, sign
  `(-1)^p` by where the new point stands). The leading tetrahedron `q` is (a) the upper cell of a crowded triangle (`upperPartner`: its ball's smallest
  interior point `m` is a vertex of `q`; add that triangle's coboundary), (b) a stored pivot (add the stored column, kept as a generator, `R = delta V`), or (c)
  the death. No tetrahedron is ever listed: a column is a heap of lazy cursors with `Float` lower bounds rounded down (`Cursor`, `Column`).
  The first version materialised coboundaries; the cursors were what made 1,000 points in R^6 fit.
- **The pairing rule**: the simplices with one ball are `S + A` (`S` the support, `A` a subset of the points strictly inside), matched `A <-> A xor {m}`.
  `m` = the smallest-numbered interior point, and among equal values the **smaller colexicographic number is older** (the Cech stream's order).
  The other direction gives the same bars and other cocycles in 12 of 1,440 clouds (R^3 n=16 seeds 4 and 37, R^5 n=18 seed 30, each over Z/2, Z/3, Z/17);
  `VelocechDegree2Spec` has those by seed and the flipped rule fails three of its examples.
- **Cycles**: a finite bar's is the reduced boundary of its death tetrahedron (`computeCycles2`, lazy: death tetrahedra in order, a crowded face
  replaced by its partner's boundary, the pivot must be the birth, else `IllegalStateException`). An essential bar's (a threshold cut off its death) is
  `beta - T`: its triangle less the chain the degree-1 reduction made of its boundary. That needs the chains of the stored columns, so the engine builds a
  second solver with `trackChains` on the first request (`essentialCycles`); the tree-edge entries the degree-1 reduction drops add nothing, since a cycle
  supported on a forest is zero. A sign mutant in the chain bookkeeping fails the essential-cycle check (2 of 44 essential bars on small clouds;
  larger clouds reach the crowded-elimination path more).
- **Order of equal-valued triangles**: the degree-1 reduction compared them by lexicographic number, the degree-1 cocycle heap by "larger colex older"
  and the degree-2 pass by neither. One order now (`colexBefore`, smaller colex older); degrees 1 and 2 cocycles still equal in 1,440 runs, the existing
  specs pass, and the degree-1 mutant that flipped it still changes nothing observable.
- **Tetrahedron value** (`tetraGrade`): the circumdiameter when the circumcentre is strictly inside (all barycentric coordinates above `1e-9`), else the
  largest of its four faces' values (`nextUp` when the centre is within the tetrahedron). Faces are skipped on the fast path.

## Checks

- Bars and cocycles (degrees 1 and 2) against `Engine.Cohomology` on `Cech`: 1,440 runs (R^2, R^3, R^4, R^5, R^6, R^8; n 16 to 20; 40 seeds; Z/2, Z/3,
  Z/17; with and without a threshold of 0.9), all equal, cell for cell, rerun after the parallel lister, the lazy cursors, the `smallestInside`
  refactor, the unified tie order and the cleanup.
- Cycles: 432 degree-2 bars on small clouds (R^2 to R^5, Z/2 and Z/17, no threshold and a threshold in the middle of up to three bars, 44 essential): each is
  a cycle of triangles no later than its birth, not a boundary just before its death and a boundary at it. A sign mutant in the reduction (`computeCycles2`) fails
  with the pivot check, a sign mutant in `chainAdd` with "not a cycle".
- `VelocechDegree2Spec` (committed): random clouds over three fields with and without a threshold, the three tie-direction clouds, clustered/thin/torus/
  sphere clouds, degenerate inputs (refused or equal; `Auto` equal), Q and doubles, the Veronese projective plane (long degree-2 bar over Z/2 only),
  cycles, `Auto` and the degree-3 refusal. It runs in 3 s on the JVM.
- The three existing Velocech specs and the facade spec were written for degrees 0 and 1 (default degree, `Auto` rule, the refusal of degree 2); they now
  say 0 to 2 and refuse degree 3.

## Traps found on the way

- **A tie flag on original-point values**: `originalRadius` of a tetrahedron called `tetraGrade`, which flags a tie when the circumcentre lies on a face. On
  the original points of a lattice that is exact, so every moved attempt was refused (cube corners, cross-polytope). Not an issue now: degree 2 makes one
  attempt, so the original and the used points coincide and the flag is the run's own.
- **A moved run of degree 2 gives wrong bars**: a 3 x 3 grid moved by `1e-9` gave two essential bars of degree 2 from radius 0.7071 (the plane has none).
  The four corners of a square are cocircular; after the move they are nearly cocircular and flat as a tetrahedron, and its circumdiameter and its faces'
  differ by less than a rounding, so the tetrahedron's value is below a face's while the pairing of crowded triangles with tetrahedra follows the exact
  geometry. The cube corners (flat rectangles on the circumscribed sphere) failed as a degree-2 boundary that reduced to zero where a death was expected.
  Decision: `Velocech.run` makes one attempt for `maxDimension >= 2`, a tie is `DegenerateInput`, `Auto` computes it by `Cohomology` (#382).
  An eager check of the degree-2 cycles in moved runs was tried and dropped: it cannot catch spurious bars, which appear in the bars, not the cycles.
- A forced `keyed` representative comparison in a spec hides which part failed: compare bars without reading the representatives first.

## Measurements

4 cores, one engine per JVM, Z/17, degrees 0 to 2, median of 3 (n = 300) or one run (n = 1,000); Gaussian points unless named; seconds. The Ripser column is
Vietoris-Rips, a different complex (and our Ripser, run by `Auto`), for scale only; Ripser at 1,000 points ran out of memory at 6 GB in the first sweep
and was not repeated. Alpha is `AlphaShapes`, the same barcode for points.

| cloud | n | Velocech | alpha | Ripser (VR) |
|---|---|---|---|---|
| R^3 | 300 | 0.10 | 0.20 | 5.97 |
| R^3 | 1,000 | 1.94 | 1.19 | |
| R^4 | 300 | 0.11 | 0.35 | 4.22 |
| R^4 | 1,000 | 2.60 | 2.58 | |
| noisy torus in R^4 | 300 | 0.76 | 0.34 | 7.54 |
| noisy torus in R^4 | 1,000 | refused (`TooExpensive`) | 2.33 | |
| sphere in R^5 (noise 0.02) | 300 | 0.30 | 1.37 | 5.33 |
| sphere in R^5 | 1,000 | 4.39 | 8.89 | |
| R^6 | 300 | 0.32 | 8.92 | 4.33 |
| R^6 | 1,000 | 4.47 | 55.2 | |
| R^8 | 300 | 0.78 | 36.7 | 4.50 |
| R^8 | 1,000 | 10.0 | >240 (first sweep) | |

`Engine.Cohomology` on the Cech stream, 100 points: R^3 5.5 s, R^6 6.0 s (150 points in R^6 took 37.8 s in the first sweep). Velocech with cocycles, 300 points:
0.17 (R^3), 0.22 (R^4), 1.78 (torus), 0.57 (S^4), 0.68 (R^6), 0.91 s (R^8). With every cycle of the diagram read: 0.51, 1.26, 1.44, 1.14, 1.46, 1.83 s.
The medians at 300 points include the JIT warm-up (the minimum is a few times smaller). The noisy torus at 1,000 points with the cap lifted took 134 s
(220,413 apparent steps in the longest column, 159 births).

Not measured: Q and doubles in degree 2 (correctness only), the cost of a threshold, scaling beyond 1,000 points (the lister is `n^3`), Scala.js timings,
`Auto`'s 4,000-point cap (a guess from the table sizes: `8 n^2` bytes in the lister, `7 n^2` in the pair tables).

## On Mikael's question about Ripser

Ripser's speed is tied to flag complexes: a cell's value is its largest edge, so cofaces are listed implicitly in order and the apparent pairs are read off
the sorted edge list. A Cech value is a minimal enclosing ball, so none of that carries over, and the cohomology engine on the Cech stream lists and evaluates
every simplex. The crowded-simplex pairing is the Cech analogue of the apparent pair (a simplex and a coface of the same value), and it is what the measurements
above rest on. The measured result is not "Velocech beats everything": it wins from five dimensions and on spheres, is level with alpha in R^3 and R^4 at
1,000 points, and loses on low-intrinsic-dimension data (the noisy torus), where degree 2 has no death bound (#381).

## Open

- #381 a death bound for degree 2; #382 degree 2 on lattices; #376 sparse tables; degree 3 and up (the method is the same, the code is degree 2).
- A rounding tie that the exact pairing does not see (near-right triangles, flat tetrahedra) would show in a non-moved run as an `IllegalStateException` when a cycle
  is first read; no unmoved cloud tried produced one (432 bars, 1,440 cocycle runs).
