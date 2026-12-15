---
paths:
  - "src/main/scala/org/appliedtopology/tda4j/homology/Velocech.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/VelocechSpec.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/VelocechDegree2Spec.scala"
  - "src/test/scala/org/appliedtopology/tda4j/matlab/VelocechFacadeSpec.scala"
  - "src/test/scalajvm/org/appliedtopology/tda4j/homology/VelocechBenchmarkSpec.scala"
  - "src/main/scala/org/appliedtopology/tda4j/homology/VelocechGeneral.scala"
  - "src/main/scala/org/appliedtopology/tda4j/homology/UncrowdedLister.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/VelocechGeneral*Spec.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/UncrowdedListerContract.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/CoreBallListerSpec.scala"
---

# Velocech: Cech degrees 0 to 2 from the uncrowded edges and triangles

`Engine.Velocech`, `Velocech.run` (`WORKLOG-velocech.md`, `WORKLOG-velocech-speed-and-auto.md`, `WORKLOG-velocech-degree-2.md`, arXiv:2612.07128,
written from the paper alone, which implements degree 1 only: degree 2 is ours). Points only, generic over `C is Field` (any `Coefficients`:
`Z/p`, `Q`, doubles; at most 32,767 points), degrees 0, 1 and 2, cycles or cocycles, no zero-length bars.
**`Engine.Auto` picks it** for `complex = Cech` on points when `maxDimension` is at most 2 or unset (the default is 0..2) and falls back to
`Cohomology` on `Velocech.DegenerateInput`; the MATLAB/CLI/Python facade does the same when no engine is named (`velocechAuto`). `Auto` stops
at `Velocech.AutoMaxPoints` = 8,000 points for degrees up to 1 (the tables are `7 n^2` bytes; beyond it a small `maxFiltrationValue` can make
the Cech stream the smaller computation; a sparse table is the open part of #376) and at `AutoMaxPointsDegree2` = 4,000 for degree 2 (the
lister reads another `8 n^2` bytes). Contract and the algorithm: developers guide, `persistence-engines.md` section 8.

- **Invariant**: a crowded edge `ab` (a point `w` strictly inside its diametral ball) is never a pivot; it is replaced by the
  other two edges of the triangle `abw`, which has its ball. A stored pivot that is crowded or a tree edge means a tie the
  run did not see: it throws `IllegalStateException` after `checkTies()`, never returns bars.
- **Crowded triangles are left out**: an acute triangle with a point strictly inside its circumscribed ball is the youngest facet
  of a tetrahedron of its own value (the other facets are strictly smaller unless the triangle is right, which is skipped
  already), so it is an apparent pair and positive: its column reduces to zero. `crowdedTriangle` tries `Probe` points nearest
  to one vertex; finding none proves nothing, so a miss only costs a reduction. Without it a noisy torus in R^4 reduced 3.4M
  columns for 1,100 stored ones. Test strictly inside by `1 - Tol`, never on the boundary.
- **Never skip a crowded *edge* in the outer loop**: its class can still be alive through the cascade (the fuzz shows a different
  death). The loop keeps every non-tree edge; `untilOf` shortcuts only the ones whose two shorter edges are bounded by their own
  grade (`bound`, a `Float` rounded UP). The bound is an upper bound on `deadGrade` at the time it was taken, and the true value
  only falls as columns are stored, so a cached bound is never too small. Do not round it down or reset it to a smaller guess.
- **Ties are detected, not resolved** (`tied`, relative `1e-12`) and the run repeats on a moved copy (`1e-9`, `1e-8`, `1e-7` of the
  extent, the three sizes twice with other draws), valued on the original points. A new comparison of two values needs the same:
  set `tied` on a near-equal pair, except an edge and an acute triangle that has it (the triangle's value is raised one `Double`
  above the edge's). In a *moved* run two triangles on one nearly right hypotenuse still round to the same value; `tie()` then
  takes the order by number (the rounding, not the geometry) where the first attempt would refuse. Lattices, cube corners and
  polygons in any order run (12,000 random cases, 0 refusals) and equal the oracle. **Degree 2 never runs on a moved cloud** (below).
- **Witness scan**: the lists of `a` and `b` are read side by side until one reaches its other endpoint (a point inside the ball is
  before `b` in `a`'s list and before `a` in `b`'s); scanning one list only misses witnesses. No rank is looked up.
- Tests: the oracle is `Engine.Cohomology` on `Cech`. A sign mutation in the boundary or in `eliminateCrowded` only shows in
  the representatives example on noisy circles (cycles are closed by the tree path by construction, so "is a cycle" cannot
  fail; "not a boundary before the death, a boundary at it" does). Compare bar lists by values rounded to `1e-8` and drop bars
  shorter than `1e-9`: a one-`ULP` difference in a birth reorders two bars sorted by `(dim, birth, death)` and looks like a
  mismatch. Auto's choice is read from the representatives (the engines have the same bars and different cycles). A Bowyer-Watson alpha
  complex equals Cech now (#378, `WORKLOG-alpha-gabriel-tolerance.md`); Helix still differs on near-cospherical clouds at the
  default epsilon (#380), so use Velocech or the Cech stream as the oracle for alpha there.
- **Cocycles** (`computeCocycles`, only on an unmoved run): the births' coboundaries reduced youngest first, a crowded edge's column is
  its coboundary (apparent pair with the oldest triangle of its own value, `oldestOnEdge`), so the heap order and `oldestOnEdge`
  must agree (an inverted partner refuses 0.5 % of small clouds); the death value found must be the bar's, else `Degenerate`.
  A reduced column is kept as its generator (`R = delta V`) and rebuilt on use: stored columns were nearly all the memory and
  rebuilding was faster than reading them. The working column is capped (`MaxWorkEntries`, `Velocech.TooExpensive`, which `Auto` does
  not catch: a noisy torus in R^4 at 1,000 points hits it; no spec reaches it). They equal `Engine.Cohomology`'s cell for cell
  (245,000 bars in 26,000 runs, with and without a threshold, Z/3 and Z/17). The tie order among triangles of one
  value is the stream's (smaller colex older, `colexBefore`); in degree 1 flipping it changes nothing observable, in degree 2 it does (below). A lattice is refused.
- **Generic over `Field`** (Mikael, 2026-12-14): coefficients boxed in an `Array[AnyRef]`, the cocycle column a `LongRefMap`; against the earlier
  `Int` engine 10-17% on cycles, 7-25% on cocycles (`WORKLOG-velocech-generic-coefficients.md`); `Fp` takes a compare-and-adjust
  (`FiniteFieldFastPathSpec`). `VelocechFieldsSpec` holds the Q/R oracle and a projective plane whose barcode differs between Z/2 and Z/3.
- Memory is `7 n^2` bytes (`d2` 8, `witness` 2 and `bound` 4 per pair); `Velocech.MaxPoints` is the `Short` of the witness.
- **Degree 2** (`degreeTwo`, `WORKLOG-velocech-degree-2.md`; counts in `WORKLOG-velocech-uncrowded-counts.md`): Ripser-style cohomology on the
  uncrowded acute triangles that no degree-1 bar dies at; crowded simplices are implicit. The simplices with one ball are `S + A`, `A` a subset
  of the points strictly inside; the matching is `A <-> A xor {m}` with **`m` the smallest-numbered point inside and the stream's tie order, the
  smaller colexicographic number older** (`colexBefore`, one order for the triangles of degrees 1 and 2 and for the tetrahedra). The other direction
  gives the same bars and other cocycles on 12 of 1,440 clouds: `VelocechDegree2Spec` pins three by seed, and a mutant that flips it fails three
  examples. `upperPartner`, `lowerPartner` and `smallestInside` decide it from the neighbour lists (no coordinates). The lister is an `n^3` loop with
  early exits through the sorted lists, parallel per vertex (53,000 triangles from 1,000 points in R^6 in 1 s). A column is lazy cursors over cofaces
  (`Cursor`, `Column`, `Float` lower bounds rounded down), never a materialised coboundary. A tetrahedron's value is the circumdiameter when the
  centre is strictly inside, else its faces' largest (`tetraGrade`). Cycles: a finite bar's is the reduced boundary of its death tetrahedron
  (`computeCycles2`: only death columns, a crowded face replaced by its partner's boundary, the pivot must be the birth); an essential bar's (a
  threshold) is its triangle less the chain that the degree-1 reduction made of its boundary (`trackChains`: a second degree-1 run, on the first request).
- **Degree 2 makes one attempt**: a cloud with ties is refused (`DegenerateInput`, `Auto` goes to `Cohomology`). Flat, nearly cospherical quadruples
  (a lattice) have a tetrahedron whose value rounds below a face's, and a moved 3 x 3 grid gave two spurious essential bars (#382).
- Degree 2 limits: a column whose cursors stand for more than 32 million entries throws `TooExpensive(entries, 2)` (noisy torus in R^4 at 1,000
  points; no death bound exists for degree 2, #381). The cycles of a finite bar are not read until asked for; a rounding tie that the geometric
  pairing does not see would surface then as an `IllegalStateException`, which no cloud tried has produced outside a moved run.
- Not done: degrees 3 and up (the paper's method is stated for any degree; the code is degree 2), the paper's lower threshold and k+2 column
  copies (the crowded-triangle test took their place); a sparse form for a small `maxFiltrationValue` (#376).

## `VelocechGeneral`: any degree, a pluggable lister (`WORKLOG-velocech-general.md`, #384 to #387)

`Engine.VelocechGeneral` / `VelocechGeneral.run(points, maxDimension, maxRadius, lister)`: the Morse complex of the uncrowded simplices in any degree,
beside the code above (`Auto` never picks it). Cycles only; ties refused (`DegenerateInput`, no moved runs); plain left-to-right reduction. The verb
uses `CoreBall()`; `Persistence.velocechGeneral(points, ..., lister = ...)` takes another (a new parameter on `Persistence.apply` fails MiMa against 0.7.0:
no change of the verb's binary signature for a research hook); MATLAB, CLI and Python take `engine=velocech-general` and the default lister. Contract and costs: developers guide section 9.

- **Matching** `A <-> A xor {m}`, `m` the smallest point strictly inside (`Matching.flow`, after `MorseComplex.flow`): a face with `m` outside goes UP
  (eliminated by `d(a + m)`, coefficient `(-1)^position of m`), one with `m` in it goes DOWN and is dropped; a face neither listed nor matched is a
  missed simplex (`IllegalStateException` naming the lister). **A point has no boundary**: `flow` on a vertex must not look at the empty set.
- **Lister contract** (`UncrowdedLister`): exactly the uncrowded simplices of the size with circumradius at most `maxRadius`, once, increasing. The
  engine refuses a listed cell with a point inside, but **a lister that misses simplices gives wrong bars silently** unless a gradient path reaches
  the missing face: every lister extends `UncrowdedListerContract` (oracle per size, threshold, nothing above `dimension + 1`, alternating count 1);
  `CoreBallListerSpec` is the example for one with sources (a facet of every uncrowded simplex is a source; a ratio above the proved one is caught).
- **Core-ball ratio `sqrt((k-1)/(k+1))`** is proved (Euler `R >= k r`, circumsphere form, so non-centred facets too; proof in `CoreBall`'s scaladoc).
  Do not raise the default: 0.9 loses nothing on random clouds and is not proved (#386).
- **Reach**: a simplex of circumradius `r` has diameter at most `2 r`, so both listers enumerate only sets within `2 * maxRadius`
  (`CechGeometry.laterNeighbours`, `UncrowdedLister.subsets`): 400 points in R^6 under a threshold, degree 3, 218 s without it, 3.4 s with.
- **Tests**: oracle `Engine.Cohomology` on `Cech`; points exactly on a sphere tie in the top size (`VelocechGeneralSpec.sphere` adds radial noise).
- **Speed**: 4 to 10 times slower than `Velocech` in degrees 0 to 2; level with `Cohomology` under a small threshold; 10 times faster on a dense
  degree-3 complex (R^6, n = 60: 0.6 s against 7.3 s), and the only engine that finishes n = 100 in 2 GB.
