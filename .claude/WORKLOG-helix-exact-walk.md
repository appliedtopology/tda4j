# Helix: one exact, global tie-break in place of cluster tiling and jitter (2026-12-24)

Issues #389 (wrong long bars on spheres), #380 (near-cospherical torus), #68 (symbolic perturbation). Baseline: `scala` at 0f62a66.

## What was wrong

`handleCosphericalPoints` tiled a cospherical cluster greedily, using each point ONCE and testing no overlap. n points gave n - d
cells whatever the dimension. Measured on the raw walk, before the repair, 20 clouds each: 60 points on S^2 gave 57 cells with total
volume 3.6 to 5.3 against the hull's 3.3 to 3.5 (overlaps); 18 points on S^4 gave 13 cells with about a tenth of the hull's volume.
`looksValid` failed on all 40. So every right answer came from `repairByJitterRetriangulation`, whose jitter (`100 epsilon`, 2e-3 on a
unit sphere) is larger than some near-ties on the hull: 8 tries could fail, and then the raw tiling was returned silently, or a
hull facet was flipped and the result passed (60 points on S^2, seeds 1 and 3 of #389).

The guess that neighbouring clusters split shared faces differently is the grid case. On one sphere there is one cluster, and
it was inconsistent with itself.

## Alternatives

- Repair the heuristic: a tiling needs a tie-break that is consistent over all faces, which is the perturbation. Nothing simpler.
- Hand degenerate input to DQP: exact ties are seen only after the walk, near-ties not at all, and fast-alpha needs a triangulation.
- `DelaunayPredicates` above 4-D: n! expansion. Not needed: per facet one elimination gives plane and sphere as integer vectors,
  and each point then costs O(d).

## What it is now

`HelixTriangulation` (walk), `ExactArithmetic` (Bareiss, exact circumsphere). Rules: `rules/alpha.md`. Derivation of the error
bounds: comments of `Pencil`. Tie coefficient: the affine dependency of facet + p + q, solved in the coordinates of the pivots.

## Values, found on the way

Rotated grids (3^3, 2^4) crashed BOTH backends' pipelines at the baseline (Bowyer-Watson: NaN values from flat cells, then
`Involution` throws) or gave wrong bars (Helix). In order tried:
1. One value per cluster of cells joined across facets: removes the ~1e-14 bars on spheres, does nothing for flat cells.
2. Exact circumspheres for flat cells: no NaN, but long false H_2 bars (0.7071 to anything): the exact sphere of four corners of a square
   moved by rounding is an arbitrary member of the pencil, while the four triangles are Gabriel up to rounding.
3. A flat cell with a vertex on its facet's sphere takes that sphere: rotated grids have exactly the grid's barcode.
Then merging values within 1e-12 over all dimensions does what 1 did, and more simply, so 1 was dropped.

The Cech stream itself leaves ~1e-17 bars on rotated grids; the reference there is DQP on the unrotated grid.

## Checks

- The table of #389 (210 clouds): no unmatched bar of any length (before: 23 clouds wrong).
- Bowyer-Watson, cells + values + order equal: 40 clouds of 60 points on S^2, 10 on S^3, 20 on S^1, grids up to 6^3 and 3^4 (plain and shuffled), the
  torus of #380 at 700 and 1,500 points.
- GUDHI 3.13 (`precision='exact'`), all degrees, bars over 1e-6 within 1e-7: equal on 18 clouds (S^2 300 points, S^4 80, S^5 35, noisy
  S^4 at 1e-10, two concentric S^4, uniform in R^5).
- Shifted by 1000, scaled by 1e-7, noise 1e-9 and 1e-13, cube 2^5, cross-polytope in R^6, a circle in R^5 plus a sphere: equal to Cech
  up to ~1e-16. (The old walk failed on tiny spheres too.)

## Time

One JVM per run, 4 cores, median of the later trials. Triangulation: uniform n=200 d=5 0.55 to 0.21 s, n=40 d=7 0.65 to 0.17 s, n=1000 d=3 equal;
sphere n=60 d=3 0.17 to 0.011 s, n=60 d=5 5.6 to 0.14 s, n=40 d=6 14.6 to 0.21 s. Whole complex: d=5 0.85 to 0.33 s. Bowyer-Watson's
pipeline pays for the merging of values: between nothing and 10%, within the noise (n = 5,000 and 20,000 in 3-D, 2,000 in 4-D).

## Open

The cost models that choose between DQP and Helix (`dqpNeighbourThreshold` in 5-D, `dqpMinAmbientDimension`) were fitted to the slower walk
and may now choose DQP too often. The choice affects time, not results. Issue #395.
