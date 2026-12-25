---
paths:
  - "src/**/alpha/**"
  - "src/**/*Alpha*.scala"
---

# Alpha complexes: Bowyer-Watson, Helix and DQP, and the fast alpha engine

Loads when you work in `alpha/` or on an alpha file. Project-wide rules are in `.claude/CLAUDE.md`.

## Alpha complex: Bowyer-Watson, Helix, DQP

**`BowyerWatsonDelaunay`** (`alpha/BowyerWatson.scala`, `WORKLOG-bowyer-watson.md`) is the default for points at most
4 coordinates wide. Exact predicates (`DelaunayPredicates`: permutation-expansion determinants, float filter then
`BigDecimal`; in-sphere ties broken by perturbing the lifted coordinate in descending point index), so the
triangulation is valid on grids and the SAME for every insertion order (`BowyerWatsonSpec` pins both; don't weaken it to
Betti numbers). Exactly repeated points: smallest index kept, others joined by a value-0 edge. Refuses an affine span
above 4-D (n! expansion); never raise the cap without a different determinant. Equal to Helix within 1e-9 in general
position. Both triangulators extend `DelaunayAlphaShapes` (faces/values/sort on flat arrays, Householder circumspheres:
never the Gram system, it lost 5e-5 on a 4-D sliver). The Gabriel test is up to rounding (`GabrielTolerance`), never `epsilon`: a vertex
inside by 1e-5 of the extent made slivers take circumradii (#378, `WORKLOG-alpha-gabriel-tolerance.md`). A Gabriel value
within it of its smallest coface value is set to it (same sphere; else a ~1e-16 bar).

`WORKLOG-alpha-complex.md`. `AlphaShapes(points, backend)`: `Default` → BowyerWatson
(width <= 4) or Helix; DQP only with a radius via `prefersDQP`, or explicitly. Alpha and VR/Ripser are separate sections (project lead's call). Never resurrect the ripped-out Miniball-Delaunay backend.

`AlphaComplexDQP` implements Carlsson & Carlsson (Sci. Rep. 14:19824, 2024), DAQP-style dual active-set QP;
`CholeskyWorkspace` hand-rolled incremental Cholesky. Filtration values are squared radii internally; `radiusOf`
takes sqrt. `AlphaShapeDQP` always untruncated; `AlphaComplexDQP.euclidean(points, maxRadius, ...)` for truncation.
It keeps a `FaceTable` per dimension with value/witness rows (no `Simplex`-keyed maps); `keepWitnesses = false`, which
the streams use, drops the witness arrays. From d = 10 Helix beats DQP on time and memory (`WORKLOG-dqp-table-backed-complex.md`).

**`DualQP.solve` numerics**: `rankTolerance=1e-6` (a lower one admits a poisoned factor); ratio-test ties broken
by global constraint index (Bland's rule). A pivot under it rules a candidate out, which in high dimension dropped
valid simplices of large circumradius and their cofaces: such a candidate is retried at `rescueRankTolerance=1e-11`
and kept only if its multipliers are certified against the data (`WORKLOG-dqp-ill-conditioned-cells.md`). Values past
about 100 times the point spacing stay approximate: truncate DQP. Vertex filtration value is `-space.weight(x)` only
when `x` is inside its own restricted power cell `V_x`, else the min over `x`'s own incident already-solved
edges (dim 1 before 0), and a vertex with no incident edges is dropped entirely
(`AlphaComplexDQPVertexAttachmentSpec`, `WORKLOG-dtm-filtrations.md`). Regressions in
`AlphaComplexDQPRegressionSpec`/`AlphaValidationSpec` (`minTestsOk=2000`).

**Points on a sphere, grids** (`AlphaSphereSpec`, `AlphaCosphericalSpec`, `WORKLOG-helix-exact-walk.md`): the triangulating
backends have Cech's bars and no others. Three rules on VALUES do that; keep all three. A flat simplex (`FlatSine`) with a
vertex on the circumsphere of its opposite facet takes that sphere (`flatCircumsphere`: its own exact one is arbitrary, while the
facet counts as Gabriel; without this a rotated grid has long false bars), any other flat one is solved exactly
(`ExactArithmetic.circumsphere`), and values within `ValueTolerance` (1e-12) are merged over all dimensions
(`mergeRoundedValues`). DQP still leaves rounding-length bars (`isZeroLength` is exact on purpose).

**`Hyperplane.from` returns a canonically signed normal** (the first coordinate of size at least `0.5/sqrt(d)` is
positive); every use that needs a side orients it itself (`reverse`; `WORKLOG-scalajs-numerics-linear-algebra.md`).

**Helix alpha values are computed top-down** (`built`, read by `valueOf`): top cells take their circumradius;
below that a simplex takes its own smallest circumradius (centre in its affine hull, `smallestCircumsphere`, never
`Hypersphere.apply`) if Gabriel w.r.t. its cofaces' opposite vertices, else the min over its immediate cofaces. **In general position
Helix must equal DQP bar for bar** (`HelixDqpAgreementSpec`, a CI gate in 2-D to 4-D, and cell for cell in 7-D within
a radius); only degenerate inputs stay diagnostic.

**`DelaunayAlphaShapes` keeps faces and values in flat tables, read per dimension** (`WORKLOG-helix-alpha-speed.md`): `built`
is a `FaceTable` per dimension plus value arrays; the `Simplex` objects, the sorted order of a dimension
(`simplicesOfDimension`, `sortedDimension`) are made when it is first asked for (the verb reads up to `maxDimension + 1`,
never the millions of faces above), and `filtrationValue` probes the table, not a `HashMap[Simplex, Double]`. Nothing in
here may be per-simplex hash sets or a scan of the cells per top simplex (`topValue` was once quadratic in the cells); no `tabulate`/`map`/`sum` in
`circumsphere` (boxing, once per face). Any change here is checked by a before/after dump of every simplex, value (hex
doubles) and stream order (`AlphaProfileDriver dump=`), not by Betti numbers. DQP and Cech pay for the
3-skeleton only (at most C(n, <= 4)) when capped.

**Helix walk** (`alpha/HelixTriangulation.scala`, `WORKLOG-helix-exact-walk.md`): across each open facet the new vertex is the point
beyond it with the smallest centre parameter `t`. Interval arithmetic decides (`Pencil`, bounds from QR residuals); unsettled
candidates go to integers (`ExactPencil`, one Bareiss elimination a facet, O(d) a point, any dimension). Exact ties:
the perturbation of `DelaunayPredicates` (largest index dominates). **Every comparison refers to that one perturbed point set**,
so the result is valid on any input, order- and seed-independent, and equal to Bowyer-Watson's cell for cell up to 4-D: that
equality is the test to keep (`AlphaCosphericalSpec`). Never decide a tie per facet or per cluster, never by a tolerance, and
never bring back a repair by jitter: the old cluster tiling was invalid on every sphere cloud, and the repair hid it. No
`epsilon` in the walk; it only decides the affine rank (`projectToAffineRank`). `requireValidTriangulation` has no effect
(kept for the 0.7 series). `exactFacets` is 0 in general position (`HelixWalkSpec`).
**Dispatch with a radius** (`AlphaShapes(points, maxRadius = r)`, the verb's and facade's `maxFiltrationValue`):
`Default` = the triangulation without a radius, else `prefersDQP` (mean of `k^1.6`, k = neighbours within `2r`, 64
samples, vs a fitted cost model in `dqpNeighbourThreshold`; d >= 6 always DQP). Triangulations are filtered (`RadiusLimitedAlphaShapes`), DQP truncated (`AlphaComplexDQPStream`, top dim `maxDimension + 1`); the
results must be identical in general position (`AlphaDispatchSpec`; cospherical: DQP keeps the spanned simplex, Helix
triangulates). The facade passes no `Epsilon`: alpha uses `AlphaShapes`' default `1e-5` (the `epsilon` option is `field=R`). Untruncated DQP is ~100x slower than Helix. fast-alpha refuses a
radius and takes either triangulation.
**Without a radius** the verb (`AlphaShapes.fromPoints` -> `upToEnclosingRadius`) cuts at `minimumEnclosingRadius` (the union of balls
is contractible past it, so the barcode is unchanged) and picks by the degree cap, not `prefersDQP` (every point is a neighbour there):
DQP iff d >= 8 and `maxDimension <= d - 2` (`prefersDQPAtEnclosingRadius`; the top degree stays Helix, where DQP needs 1.5-2.5x
the memory; caps between 4 and d - 2 and n >= 100 unmeasured, `WORKLOG-dqp-degree-cap.md`), else BowyerWatson/Helix
(`PersistenceVerbSpec`); the facade's `complex=alpha` does the same except `engine=fast-alpha` (#215, `MatlabTabsSpec`).
`WORKLOG-enclosing-radius.md`.

**Helix and DQP disagree cell for cell on degenerate input, WONTFIX** (project lead): DQP keeps the spanned simplex. The barcodes
agree; compare those. `AlphaCrossValidationSpec`'s degenerate cell comparisons stay diagnostic (`unsafeCompare`/`unsafeFuzzCompare`).

**`FastAlphaHomologyEngine`**: `FastCubicalHomologyEngine`'s dual union-find on a `DelaunayAlphaShapes`' top simplices (BowyerWatson
or Helix); any ambient dim>=2, never DQP (no adjacency). The "every facet has <=2 cofaces" precondition holds for both;
it is validated all the same (any `DelaunayAlphaShapes` is accepted), throwing `FastAlphaTriangulationException`. Facet
dual-edge value comes from `HelixDelaunay.filtrationValue`, never a min over top simplices. At dim>=3 the cubical cohomology
hybrid on `LimitedAlphaShapesStream`, capped by `maxDimension` (the dual graph only when the cap reaches `d - 1`;
`persistentHomologyTopDegree` is the dual pass alone; `WORKLOG-fastalpha-degree-cap.md`). Wired as `engine="fast-alpha"`. Representatives use `SignedUnionFind[C]`
(`WORKLOG-fast-cubical-representatives.md`, `WORKLOG-cubical-performance.md`). `WORKLOG-alpha-dual-unionfind.md`, `DESIGN-alpha-dual-unionfind.md`.

**Validity checks** for a triangulation from anywhere: `HelixDelaunay.looksValid`, `badFacetsOf`, `interiorVoidVertices` (the full
complex is contractible: `H_{d-1}` trivial). A facet count alone, or the Euler characteristic, misses cavities.

**Degeneracy hazard**: cospherical `k` sites give a `(k-1)`-simplex (unit grid in R² → 3-simplices) — correct,
not a bug; truncating at ambient dimension gives the wrong homotopy type.

**Backend choice is typed** (`WORKLOG-cursor-and-verb.md`): `AlphaShapes(points: PointCloud, backend: AlphaBackend =
Default)`, `AlphaBackend.Default | Helix | DQP | BowyerWatson`; the facade's `alphaBackend` string goes
through `AlphaBackend.parse`. `AlphaShapes` is also a `PointCloudComplex` (`Persistence(points, complex = AlphaShapes)`),
which refuses `maxFiltrationValue` with a message pointing at `diagram.at(f)`.

## Parallelism in the alpha pipeline (`WORKLOG-parallelism.md`)

Everything shared between threads gives the same simplices, values to the bit and stream order as one thread (`ParallelAlphaSpec`
compares each against `Parallel.sequentially`; check a change with `AlphaProfileDriver dump=` before and after, `sequential=true`
for the reference). The Helix walk decides the next open facets (`beyond`, pure in the points) in batches and takes
them in order: never let `beyond` read the walk's tables. `FaceTable.facesOf` numbers faces by first occurrence, as
the sequential pass does; a face table made by it has no `add`. `DelaunayAlphaShapes.flatLayers` orders ties lexicographically
(not colex like the VR layers) and is `None` with repeated points. BowyerWatson insertion stays sequential.
