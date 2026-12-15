# Velocech in any degree: the Morse complex of the uncrowded simplices, with a pluggable lister (2026-12-15, PR #379)

Mikael's call (2026-12-15): "add a general rewrite in parallel to the degree 0-2 code ... modular enough that if someone makes
progress on a more efficient lister of uncrowded simplices, we can plug in that new lister ... include the test you have discussed
here in a way that makes it work as a useful template for such future lister alternatives." Built as `Engine.VelocechGeneral`
(`homology/VelocechGeneral.scala`, `homology/UncrowdedLister.scala`); the degree 0 to 2 code is untouched and `Auto` never picks the new one.

## How it came about

1. Mikael asked whether Velocech generalises to any dimension. The mathematics has no degree in it (the paper states degree k; Bauer and
   Edelsbrunner, arXiv:1312.1231, make the Cech radius a generalized discrete Morse function in R^n; I read only that abstract). The obstacle is the lister:
   degree 2 is an `n^3` loop, degree 3 as `n^4` is 4e10 candidates at n = 1,000 (`velocech-degree-3` memory).
2. His idea, grow a simplex as a coface of its earliest uncrowded facet, is not exact: an uncrowded simplex can have every facet crowded (an
   equilateral triangle with a point at 1.2 R beyond each edge midpoint; 0 to 1.5 % of uncrowded simplices at 3 to 5 vertices in R^2..R^8,
   Gaussian, n 60 to 100). A facet is never crowded by its own opposite vertex (affine `phi`, centre in the relative interior).
3. His follow-up asked for a criterion close to uncrowded that keeps the extra sources few. **Core-ball relaxation**: a facet `F` with
   circumcentre `c'` in its hull and circumradius `r` is a source when no point is strictly inside `B(c', ratio * r)`. For an uncrowded `S`
   with circumsphere `(c, R)`, every point is at least `R - t` from `c'`, `t = dist(c, aff F)`, so `F` passes with `r / (R + t) = sqrt((R-t)/(R+t))`.
   Cone volumes give `sum t_i V_i = k vol(S)`, so some facet has `t <=` inradius `<= R / k` (Euler `R >= k r`), whence ratio
   `sqrt((k-1)/(k+1))`: 0.577, 0.707, 0.775 for k = 2, 3, 4. Circumsphere form, so non-centred facets are covered (the MEB form is not proved).
   Checked: max over 1.1M centred simplices (k = 2..7) of `min_i t_i k / R` = 1.000000 (the regular simplex), never above; on brute-force uncrowded
   sets (R^3, R^6, R^8, n 60 to 80) the best facet beat the bound by >= 0.003 in every cell, and by far more in practice (best-facet MEB ratio >= 0.94
   in ~1,000 simplices per cell). A ratio of 0.9 would work on those and is NOT proved (#386).
4. An oracle for any complete list: the alternating count of the uncrowded simplices over all sizes is 1 (they are the critical cells of a contractible
   complex). Checked on four clouds (R^2 n=24: 24,37,14; R^3 n=22: 22,45,28,4; R^4 n=20: 20,60,61,23,3; R^5 n=18: 18,60,65,23,1,0).
   `UncrowdedListerContract` makes it a spec.

## The engine

- Cells: every point (value 0) and the listed simplices of 2 to `maxDimension + 2` vertices (capped at `dimension + 1`), valued by circumradius,
  sorted by (value, size, vertices). The matching `A <-> A xor {m}` (`m` = smallest point strictly inside the ball) is read from the balls, never stored.
  The Morse boundary of a cell is the gradient flow of its boundary (`Matching.flow`, after `MorseComplex.flow` in `DiscreteMorse.scala`); the
  reduction is plain left to right with `V`; a finite bar's cycle is the lift of its reduced column, an essential one's the lift of its `V` column.
- Refuses by name (`Velocech.DegenerateInput`): duplicates, a near-tie in any ball (a point within a relative 1e-9 of the boundary that is not a vertex,
  a centre on a face of the hull), two cells at one value, an Up partner with another `smallestInside`. Never moved. Throws `IllegalStateException`
  (naming the lister) for a listed simplex with a point inside and for a gradient path that ends at a face nobody listed.
- Cycles only (`Bar.cocycle` throws), no zero-length bars, no cap on the number of points (the listers' cost is the cap).
- The lister reaches the user through `Persistence.velocechGeneral(points, maxDimension, ..., lister)`, not a new parameter of `Persistence.apply`: `mimaReportBinaryIssues`
  failed against 0.7.0 on the changed signature of the verb (0.7.1-SNAPSHOT), and the commented-filter-plus-Breaking-line route is for machinery, not the most used method.
  `Engine.VelocechGeneral` through the verb uses `CoreBall()`.

## Traps met

- **Degree-0 lift**: `flow` on a vertex looked at the boundary of a point, the empty set, and `MinimumEnclosingBall` of no points threw. The engine
  spec checked degrees 1 to 3 only; the MATLAB facade's `cycleVertices` read degree-0 cycles and found it. Now `VelocechGeneralSpec` has a degree-0
  example (finite bars: coefficient sum 0, a boundary at the death and not before; essential: sum not 0).
- **Points exactly on a sphere** tie in the top size (every `(d+1)`-subset has circumradius 1): the engine refused a 3-sphere sample in R^4. The
  spec samples near the sphere (radial noise 10 %). A 26-point 2-sphere sample has its H2 class from 0.85 to 0.96 (covering radius is larger than one expects).
- **A lister enumerating `n^(size-1)` ignores a threshold**: 400 points in R^6 up to radius 1, degree 3: 218 s. A simplex of circumradius `r` has diameter
  at most `2 r`, so only sets within `2 * maxRadius` of one another are enumerated (`CechGeometry.laterNeighbours`, `UncrowdedLister.subsets`): 3.4 s.
- `Coefficients` has a `given field`: a spec local named `field` next to `import coefficients.given` is ambiguous (E049). Name it `ring`.

## Measurements (4 cores, `-Xmx2G`, Gaussian clouds, one engine per JVM, `Persistence` verb, median of 3 unless one trial is listed; bars equal everywhere)

| degree, cloud | VelocechGeneral (CoreBall) | BruteForce lister | Cohomology | Velocech |
|---|---|---|---|---|
| 2, R^4 n=100 | 0.28 s | 0.58 s | 4.2 s | 0.05 s |
| 2, R^6 n=60 | 0.24 s | 0.22 s | 0.62 s | 0.04 s |
| 3, R^6 n=45 | 0.31 s | 0.37 s | 1.6 s | |
| 3, R^6 n=60 | 0.62 s | 1.1 s | 7.3 s | |
| 3, R^4 n=60 | 0.47 s | 0.94 s | 7.4 s | |
| 3, R^6 n=100 (1 trial) | 4.1 s | 15 s | out of memory at 2 GB | |
| 3, R^6 n=150 (1 trial) | 15 s | | | |
| 3, R^6 n=200, threshold 1.0 (1 trial) | 0.9 s | 0.8 s | 1.0 s | |
| 3, R^6 n=400, threshold 1.0 (1 trial) | 3.4 s | 3.2 s | 3.4 s | |
| 2, R^6 n=400, threshold 1.0 (1 trial) | 2.4 s | | 1.9 s | 0.67 s |

Read: a dense high-degree Cech complex is where it pays (10x and the only one that finishes at n = 100); under a small threshold the Cech stream is small too and
the engines are level; in degrees up to 2 `Velocech` is 4 to 10 times faster, and CoreBall over BruteForce is 2 to 4x once the cloud is dense (n >= 60) and
nothing under a threshold (few sets are within reach, so few sources anyway). Not measured: where the time goes (listing against reduction), Q or doubles timing,
JS timings, n > 150 without a threshold (the top size grows as `n^(maxDimension+1)`), several seeds or distributions other than Gaussian.

Driver (one engine per JVM; classpath from `export tda4j/Test/fullClasspath` with `${CSR_CACHE}` and `${SBT_BOOT}` rewritten): a `main(engine, n, dim, degree, seed,
trials[, threshold])` that builds `Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))`, calls `Persistence(points, maxDimension = degree, complex = Cech,
characteristic = 17, engine = ...)` (`lister = UncrowdedLister.BruteForce` for the brute-force row), times it and prints the bar counts per degree.

## Tests

`UncrowdedListerContract` (template, with `UncrowdedOracle`), `BruteForceListerSpec`, `CoreBallListerSpec`, `VelocechGeneralSpec` (13 examples against `Engine.Cohomology`:
degrees 0 to 3, Z/2, Z/3, Z/17, Q, doubles, thresholds, the two listers, spheres, tiny inputs, an independent matching validator, representatives, failing listers,
ties), `VelocechGeneralVerbSpec`, three examples in `VelocechFacadeSpec`.

## Left (issues)

#384 cocycles; #385 no listing of the top size (cofacet cohomology); #386 listers faster than `n^(size-1)` and the unproved ratio; #387 clouds with ties.
