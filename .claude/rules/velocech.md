---
paths:
  - "src/main/scala/org/appliedtopology/tda4j/homology/Velocech.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/VelocechSpec.scala"
  - "src/test/scala/org/appliedtopology/tda4j/matlab/VelocechFacadeSpec.scala"
  - "src/test/scalajvm/org/appliedtopology/tda4j/homology/VelocechBenchmarkSpec.scala"
---

# Velocech: Cech degrees 0 and 1 from the uncrowded edges

`Engine.Velocech`, `Velocech.run` (`WORKLOG-velocech.md`, `WORKLOG-velocech-speed-and-auto.md`, arXiv:2612.07128, written from the
paper alone). Points only, generic over `C is Field` (any `Coefficients`: `Z/p`, `Q`, doubles; at most 32,767 points), degrees 0 and 1, cycles or cocycles, no zero-length bars.
**`Engine.Auto` picks it** for `complex = Cech` on points when `maxDimension` is *given* as 0 or 1 (no degree asked for means
0..2, which it does not do) and falls back to `Cohomology` on `Velocech.DegenerateInput`; the MATLAB/CLI/Python facade does the same
when no engine is named (`velocechAuto`). `Auto` stops at `Velocech.AutoMaxPoints` = 8,000 points (the tables are `7 n^2` bytes;
beyond it a small `maxFiltrationValue` can make the Cech stream the smaller computation; a sparse table is the open part of #376). Contract and the algorithm: developers guide, `persistence-engines.md` section 8.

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
  polygons in any order run (12,000 random cases, 0 refusals) and equal the oracle.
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
  (245,000 bars in 26,000 runs, with and without a threshold, Z/3 and Z/17). The direction of the tie order
  (larger colex is older) is not pinned by any cloud tried: flipping it everywhere changed nothing. A lattice is refused.
- **Generic over `Field`** (Mikael, 2026-12-14: generic unless spectacularly slow): a coefficient is boxed in an `Array[AnyRef]` and cast back,
  the cocycle working column is a `LongRefMap`. Against the earlier `Int` engine it costs 10-17% on cycles (R^8 22-30%) and 7-25% on
  cocycles (doubles on a torus 51%): `WORKLOG-velocech-generic-coefficients.md`. `Fp`'s own arithmetic takes a compare-and-adjust
  (`FiniteFieldFastPathSpec`). `VelocechFieldsSpec` holds the oracle for Q and R and a sampled projective plane, whose barcode differs
  between Z/2 and Z/3: an engine blind to the field fails it.
- Memory is `7 n^2` bytes (`d2` 8, `witness` 2 and `bound` 4 per pair); `Velocech.MaxPoints` is the `Short` of the witness.
- Not done: degrees 2 and up (#377; uncrowded triangles and tetrahedra are few, 0.3% and 0.0075% of all at 240 points in R^6, but finding them
  without an n^3 loop is unmeasured: `WORKLOG-velocech-uncrowded-counts.md`), the paper's lower threshold and k+2 column copies (the crowded-triangle
  test took their place and the profile no longer asks for them); a sparse form for a small `maxFiltrationValue` (#376).
