# Velocech: Cech degrees 0 and 1 from the uncrowded edges (2026-12-13)

Mikael asked for the algorithm of arXiv:2612.07128 (Bjerkevik, Giunti, Schenfisch, Scolamiero, "Velocech: fast computation
of Cech persistent homology in high dimension", submitted 4 Dec 2026). Implemented from the paper alone (the authors'
repository was not read): `homology/Velocech.scala`, `Persistence.Engine.Velocech`, MATLAB/CLI/Python `engine=velocech`.
Rule file: `.claude/rules/velocech.md`; developers guide `persistence-engines.md` section 8.

## What the paper does and does not show

- Cech grade = radius of the smallest enclosing ball (MEB). A simplex is *uncrowded* when no other point lies in its MEB's
  interior; crowded simplices pair with a coface of the same ball (an apparent pair, Lemma 3.6) and never matter, so only
  uncrowded edges are columns and only triangles that can kill a class are reduced. Alternating order inside the set of
  simplices that share one ball (Assumption 1: genericity).
- H1 over Z/2 only, one C++ implementation. Its benchmark times velocech (which computes the barcode) against baselines
  that only BUILD the filtration (an LLM-written port of Carlsson-Carlsson's dual-active-set alpha, GUDHI alpha, GUDHI
  Cech); there is no Ripser or Delaunay-Cech comparison. GUDHI alpha is faster in ambient dimension 3-4 (0.6 s against
  9.3 s at 10,000 points in R^3), the abstract's "two orders of magnitude" is "two or three" in Section 5 and the speed-up
  threshold differs between sections (6 against 5). The worst case is not improved; the gain is the expected number of
  Gabriel simplices (about 2^(d-1) n edges). Intrinsic dimension matters (their 19-sphere times out at ~7,000 points).
- tda4j already has `AlphaShapes` (Helix triangulation, `AlphaComplexDQP` = the Carlsson-Carlsson algorithm) with the same
  barcode as Cech. So velocech is a new engine in the regime where alpha is too slow, not a new capability.

## Design (own derivations; the paper gives pseudocode only)

H0: Prim minimum spanning tree, Kruskal along it, the component with the larger oldest vertex dies. H1: `d2`, a triangular
table of squared distances (edge id `b(b-1)/2 + a`); `witness`, a `Short` per pair (tree edge / unknown / uncrowded / the
first point strictly inside the diametral ball, scanning the shorter prefix of the sorted neighbour lists). Stored columns
(HashMap by pivot) hold uncrowded pivots only; the reduction pops edges from a heap, eliminates tree edges (unit columns)
and crowded edges (by the triangle `abw`), and reduces against stored columns that come before in (value, triangle index).
Outer loop: every non-tree edge, shortest first; `deadGrade(rho)` is the smallest value at which `rho` reduces to zero
(the paper's upper threshold); cofacets by distance from `a` until `deadGrade`; obtuse/right triangles skipped. Cycle =
stored column + the tree path that closes it. The paper's lower threshold (Lemma 4.2) and k+2 column copies are not done.

Facts found on the way: the death triangle of a bar need not contain the birth edge; skipping crowded `rho` in the outer
loop is not valid (kept, `deadGrade` decides); a triangle's value must be forced above its longest edge's value (see below).

## Degenerate inputs

The argument needs a unique order. `tied` is set by equal squared distances (MST, heap order), a point within a relative
1e-12 of a diametral sphere, a nearly right triangle, equal values with different simplices. Then `Solver.Degenerate`, and
`Velocech.run` repeats on points moved by a relative 1e-9, 1e-8, 1e-7 (random), valuing everything on the original
coordinates. A moved copy of the hexagon first failed with "a pivot that is a tree or a crowded edge": a nearly right
triangle's circumdiameter differs from its longest edge by a second-order amount (1e-18 relative), which rounds to the
edge's own value, putting the crowded edge after its coface. Fix: the value of an acute triangle is `max(circumdiameter,
nextUp(longest edge))`. A zero-length H0 bar (duplicate points) is dropped. One of 1,500 random lattice subsets in Z^3
(seed 685, n = 17) stays degenerate at 1e-7 and throws a message that names `Engine.Cohomology`.

## Correctness evidence

`VelocechSpec` (11 examples) against `Engine.Cohomology` on `Cech`: unit square, hexagon, equilateral triangle, n = 1..3,
random clouds in R^2, R^3, R^5, R^8 over Z/2, 3, 17, clustered/thin/noisy circles, nine degenerate inputs, thresholds,
representatives (cycle at the birth, not a boundary just before the death, a boundary at it, over Z/17 and Z/2), cells,
refusals. Outside the spec: 1,500 random clouds (R^2..R^5, 4-15 points) and 1,500 random lattice subsets, bars equal to
1e-7 after dropping bars shorter than 1e-9 (the oracle itself returns a few "bars" of length 1e-16 on lattices). Mutants:
non-uniform sign flip in `pushBoundary` (killed, 2 failures), obtuse triangles processed (killed, error), no tree
correction in `cycleOf` (killed), sign flip in `eliminateCrowded` (survived the first spec; killed once the
representatives example got eleven-point noisy circles). Torus (R^3, 600-700 points): equal to the Cech stream; on 1,500
points equal under a random rotation.

**AlphaShapes disagrees with Cech on near-cospherical clouds.** On the torus (tube radius 1, all of a meridian cocircular
about the tube axis) alpha reports 8-14 extra bars at 600-700 points (one of length 0.127), 76 at 1,500, 149 at 2,000, and
a different set after a random rotation; the Cech stream and velocech agree with each other. On Gaussian clouds alpha
differs by 1-13 bars of length 2e-9..1e-8 (rounding, zero length in exact arithmetic). Left as an issue.

## Timings (one trial each, one engine per JVM, 4 cores, -Xmx8g, Z/2, Gaussian clouds, seconds)

| d | n | velocech | alpha (Auto path) | Cech stream, cohomology |
|---|---|---|---|---|
| 3 | 300 | 0.22 | 0.48 | 4.4 |
| 3 | 1000 | 1.9 | 0.9 | out of memory |
| 3 | 3000 | 31 | 1.6 | |
| 3 | 6000 | 191 | | |
| 4 | 1000 | 1.5 | 1.7 | |
| 5 | 1000 | 1.4 | 7.6 (3 GB) | |
| 6 | 1000 | 1.5 | 34 (6 GB) | |
| 8 | 300 | 0.27 | 10 (3.5 GB) | 5.0 |
| 8 | 1000 | 1.6 | over 240 | out of memory |
| 8 | 3000 | 17 (0.8 GB) | | |
| 20 | 1000 | 7.9 | | |
| 20 | 3000 | 145 (2.8 GB) | | |
| 50 | 1000 | 34 | | |
| torus R^3 | 2000 | 68 (1.8 GB) | 1.4 | |

Verdict: in ambient dimension 5 and up it does what the paper says (the Cech stream cannot run, alpha is 5x to over 150x
slower), and below four dimensions alpha is 20-40x faster at a few thousand points, as the paper concedes. Time grows
about n^2.6 in R^3 (n = 3000 to 6000: 6x); a surface in R^3 is slower than a Gaussian cloud. Memory is `5 n^2` bytes for the
tables plus the heap. JFR at n = 2500, d = 3: `Heap.push` 31 %, HashMap lookups of stored columns 23 %, `rankIn` (witness
scan) 17 %, `Heap.removeTop` 14 %, `deadGrade` 8 %. Single trials: differences under about 20 % are unconfirmed.

## Left (issues #376, #377, #378)

Speed and `Auto` (#376): memoising each crowded edge's expansion into uncrowded edges (the cascade `deadGrade` and `reduceWork` redo for every edge);
the paper's lower threshold; an open-addressed int map for stored columns; degrees 2 and up, cocycles, `Q` (#377); `Auto` choosing
`Velocech` for `complex = Cech` in five or more dimensions (a rule would need the n-sweep on a second data family);
Scala.js timings; the alpha disagreement above (#378).
