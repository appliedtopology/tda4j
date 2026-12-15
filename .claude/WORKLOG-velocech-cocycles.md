# Velocech: cocycles in degrees 0 and 1 (#377, first part), 2026-12-13

Point-in-time record. The rule that comes out of it is in `rules/velocech.md`. Open: degree 2 and up, `Q`/reals, a sparse table (#376, #377).

## What was asked and what was built

`Engine.Velocech` gave cycles only; `Persistence(..., engine = Velocech, representatives = Cocycles)` was refused. It now gives
the cohomology engine's cocycles, cell for cell and coefficient for coefficient, in degrees 0 and 1, and `Auto` chooses it for
cocycles under the same rule as for cycles.

## The construction

The cocycle of a bar is `V_sigma` of persistent cohomology: reduce `delta sigma` of the birth edge against the reduced columns
of the younger births, youngest first (`Involution.cocycles` does this with every cell in hand). Velocech has no stream, so
the cells are made on demand from the points:

- A column is `delta e` of an edge: the triangle `abc` for every other point, value from the squared distances (the engine's own
  rule: a right or obtuse triangle has its longest edge's ball, an acute one the circumscribed ball, never below the number
  after its longest edge), sign `+, -, +` by where `e` stands in the sorted triple. The working column is a heap in the order
  (value ascending, then larger colexicographic number older) over a primitive coefficient map.
- **A crowded edge `ab` needs no reduction.** Its oldest coface is the triangle `abw` of the same value (the oldest of those with
  a point in the closed ball on `ab`, `oldestOnEdge`); `ab` is the youngest facet of `abw` (the other two are strictly shorter) and
  `abw` is the oldest coface of `ab`, so no younger column has that pivot and the reduced column of `ab` is `delta ab`. When
  the leading triangle is such a partner, add `-(c / sign) delta ab` and move on; the generator gains `ab`. Tree edges have
  zero columns (they are pivots of degree 0); every uncrowded non-tree edge is a birth, so the births are the bars' birth cells.
- **A birth's reduced column is `delta` of its generator** (`R = delta V`), so only the generator (a few edges) is stored and the
  column rebuilt on use. First version stored the columns: 6.8M entries at 500 noisy-torus points, OOM at 1,000; the implicit
  form is 3x faster and the memory is the working column alone.
- Degree 0: the indicator of the component that dies (the final component for an essential bar), by replaying the Kruskal merges.
- The pivot found for each birth must have the bar's death value (1e-9), else the run is refused (`Degenerate`). Only an unmoved
  run: a moved copy has the order of the moved points, so `run(cocycles = true)` tries the original points once.
- A working column over 8M entries throws `Velocech.TooExpensive` (a noisy torus in R^4 at 1,000 points: many crowded edges,
  thousands of eliminations per birth). `Auto` does not catch it: the cohomology engine needs more.

## Checks

- Against `Engine.Cohomology` on `Cech`, cocycles compared as (cell, coefficient mod p) and bars by values rounded to 1e-8:
  3,774 of 3,774 bars on a first sweep; then 26,052 runs (16 cloud families from 5 to 100 points in R^2 to R^4, Z/3 and Z/17,
  with and without `maxFiltrationValue = 0.6`), 245,350 bars, 0 differences, 0 refusals. Coefficients differ in representation
  only (`-1` against `p - 1`), so the comparison reduces mod p.
- `VelocechCocycleSpec` (6 examples): the sweep in the suite; noisy circles with a threshold; every cocycle checked against the
  Cech stream's own values on every triangle (zero coboundary before the death, nonzero at it, edges no older than the birth);
  that checker run on a cocycle with one edge changed, which it must flag on every input; 300 small planar clouds (triangles
  tie on one edge there); a lattice (refused by name, `Auto` gives the cohomology engine's). `VelocechSpec`: an input whose
  Velocech throws a marker shows `Auto` asks for cocycles too. `VelocechFacadeSpec`: `representativeType=cocycles` by name and
  chosen.
- Mutants: the middle sign of the coboundary flipped (killed), the partner step off (killed), the inverted partner choice (killed,
  refuses 0.5 % of small clouds), degree 0 as a single vertex (killed), **the tie direction flipped everywhere (survives)**: no
  cloud of 6,100 small planar ones, 776 mixed, 60 larger, or the 26,052 of the sweep distinguishes it. So the claim "cell for
  cell" holds on everything tried, and the order among tied triangles is chosen to be consistent (heap and partner agree), not
  shown to be the cohomology engine's. A cloud where it matters needs a birth whose reduced coboundary leads with one of two
  tied triangles; none turned up.

## Timings (4 cores, `Z/17`, JIT-warmed, all cocycles read)

| cloud | cycles | cocycles | cohomology engine |
|---|---|---|---|
| 300 pts R^3 | 0.07 s | 0.41 s | 4.05 s |
| 300 pts R^6 | 0.04 s | 0.27 s | 3.68 s |
| 1,000 pts R^3 (first version) | 0.30 s | 1.85 s | out of memory |
| 1,000 pts R^6 (15,110 bars, first version) | 0.32 s | 3.86 s | |
| 2,000 pts R^3 | | 4.6 s | |
| 2,000 pts R^2 | | 2.8 s | |
| 1,000 pts R^12 (72,599 bars) | | 9.6 s | |
| noisy torus R^4, 500 pts | | 2.1 s | |
| noisy torus R^4, 1,000 pts | | refused (`TooExpensive`) | |

The first-version numbers (columns stored) are 2-3x slower than the implicit form that is committed.

## Not done

- Degree 2 and up (#377): the crowded-triangle apparent pair extends to tetrahedra, but the candidate (k+1)-simplices must be
  enumerated without an n^(k+2) loop; the paper only implements H1.
- `Q` and the reals: the arithmetic is `Z/p` in `Int`. A large prime (1,073,741,789) gives the ranks over `Q` unless it divides a
  torsion order, but the representatives are mod p; documented in the user guide.
- No spec reaches `TooExpensive` (it takes a 20 s cloud); the refusal was seen on the noisy torus at 1,000 points.
