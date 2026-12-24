---
layout: main
title: Which persistence engine?
---

## Which persistence engine?

All engines compute the same bars; they differ in speed, in what they accept, and in their representatives.
`Persistence` picks one for you (`Engine.Auto`): Ripser for the Vietoris-Rips complex of points or a metric space (its
[parallel version](#parallel-ripser) where there is more than one thread), the fast cubical engine for images of two or more dimensions, [Velocech](#velocech) for the Čech complex of points up to degree 2 (the default degrees), and the cohomology engine for everything else. Ripser and the
cohomology engine compute cohomology, which is much faster than homology in degree 2 (most cells of the top dimension
are cleared without work).

Every engine but the two fast ones gives **cycles** or **cocycles**, whichever `representatives` asks for. Each
computes one kind natively, and that kind is the faster one; the other is derived from the engine's pairing by one more
reduction (involuted persistent homology), which adds a little in degrees 0 and 1 and more in degree 2. The table
marks the native kind in bold. The fast cubical and fast alpha engines give cycles only; for cocycles of an image or
an alpha complex, `Persistence` uses the cohomology engine.

| engine | `Persistence.Engine` / MATLAB `engine=` | takes | representatives | use it for |
|---|---|---|---|---|
| chunks (`CellularPersistenceInChunksEngine`) | `Chunks` / `chunks` | any stream | **cycles**, cocycles | queries at intermediate scales (`diagramAt`); degrees 0 and 1 |
| naive (`CellularHomologyEngine`) | `Naive` / `naive` | any stream | **cycles**, cocycles | stepping through a computation, reference results |
| cohomology (`CellularCohomologyEngine`) | `Cohomology` / `cohomology` | any stream | cycles, **cocycles** | the default for everything but Vietoris-Rips, images and the Čech complex in degrees 0 and 1 |
| Ripser (`PackedRipserCohomologyEngine`) | `Ripser` / `ripser` | a metric space | cycles, **cocycles** | Vietoris-Rips: the fastest there, and the default |
| fast cubical (`FastCubicalHomologyEngine`) | `FastCubical` / `fast-cubical` | a cubical grid, 2-D and up | cycles | large images ([details](fast-cubical.md)) |
| fast alpha (`FastAlphaHomologyEngine`) | MATLAB `fast-alpha` | a Helix alpha complex | cycles | large planar point clouds ([details](fast-alpha-complexes.md)) |
| parallel Ripser | `ParallelRipser` | a metric space, `Z/p` | **cocycles**, cycles | Vietoris-Rips on several threads; what `Auto` picks there ([below](#parallel-ripser)) |
| Velocech | `Velocech` / `velocech` | points, any field | cycles or cocycles | the Čech complex of points in degrees 0 to 2; what `Auto` picks there ([below](#velocech)) |
| Velocech in any degree | `VelocechGeneral` / `velocech-general` | points, any field | cycles | the Čech complex of points in degree 3 and up, or in degree 2 and below when you want to try a lister of your own ([below](#velocech-in-any-degree)) |

What each complex allows:

* **Ripser** needs the Vietoris-Rips complex of points or a metric space (including a lazy witness complex, through
  `WitnessMetricSpace`): its shortcuts rely on a filtration by diameter.
* **Chunks** takes any stream; the MATLAB facade does not offer it for alpha, DTM-alpha, the general witness complex and
  relations.
* **Naive** and **cohomology** take every complex.

The naive and chunks engines take any stream and answer queries at intermediate scales (`diagramAt(f)`); the naive
engine also advances step by step (`advanceTo`, `advanceFor`). The cohomology and Ripser engines run to the end in one
call. Over a field, homology and cohomology have the same bars, so the choice between cycles and cocycles is only about
the representatives you need (`representatives`, or MATLAB's `representativeType`): cocycles for [circular coordinates](../circular-coordinates.md), cycles to see where a
hole is. The [scaling up](../../tutorials/scaling-up.md) tutorial compares the four general engines on one data set.

### Parallel Ripser

`Engine.ParallelRipser` cuts Ripser's reduction into blocks that run on every processor. `Engine.Auto` chooses it
instead of `Ripser` for the Vietoris-Rips complex of points or a metric space whenever there is more than one thread
(a machine with one processor has one), and ask for it by name to use it on one thread too.
`Persistence(points, threads = 4)` limits one call to four threads (`threads = 1` is plain `Ripser` under `Auto`);
`-Djava.util.concurrent.ForkJoinPool.common.parallelism=N` sets the default for the whole program: `N` worker threads
beside the one that calls, so `0` is one thread. MATLAB and Java take the option `threads` and `engine=parallel-ripser`,
the command line `--threads` and `--engine parallel-ripser`, and an unset engine goes parallel there too ([MATLAB](../matlab.md#threads)).

* The bars are those of `Engine.Ripser`. The representatives are valid but need not be the same chains: simplices of
  equal diameter are ordered differently, so a cycle can differ from one machine to the next.
* Cocycles are what it computes natively and are much faster than `Ripser`'s; cycles take one more pass over the
  pairing, which also shares its work between the threads.
* Each representative is built before `Persistence` returns. With `computeAllRepresentatives = false` each is built when
  you first read it (`bar.representative.terms`), and the ones you never read cost nothing. Cycles are found all at once
  by the first one read.
* It works over `Z/p` for a prime `p` up to 1,000,000, drops zero-length bars (`includeZeroLength = true` is an error with
  the engine by name, and `Auto` uses `Ripser` for it), and its memory follows the number of edges within the
  threshold, not the square of the number of points. The distance of every pair is still computed once to find those
  edges, so a very large cloud wants a small `maxFiltrationValue`. `Auto` uses `Ripser` where it does not apply.
* JavaScript has one thread: `Auto` never chooses it there, and the engine by name runs on that one thread with the same bars.

### Velocech

`Engine.Velocech` computes degrees 0, 1 and 2 of the Cech filtration of points without building its triangles or
tetrahedra. A triangle can end a bar only where no other point lies inside its smallest ball, and an edge is in the
reduction only where none lies inside the ball on it as diameter, so the reduction touches a small part of the complex that
`Cech` with the cohomology engine would list (the method of Bjerkevik, Giunti, Schenfisch and Scolamiero,
[arXiv:2612.07128](https://arxiv.org/abs/2612.07128), which gives degree 1; degree 2 is the same idea one dimension
up). `Auto` chooses it for `complex = Cech` on points when `maxDimension` is at most 2, which includes giving none (the
default degrees are 0 to 2), for bars of positive length, over any coefficient field, up to 8,000 points (4,000 in
degree 2). A cloud it cannot order (see below) is handed to the cohomology engine.

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val rng = new scala.util.Random(1)
val points = Array.fill(200)(Array.fill(8)(rng.nextGaussian()))  // 200 points in R^8
val diagram = Persistence(points, complex = Cech, characteristic = 17)
val loops = diagram.longest(3)
```

* The bars are the Cech filtration's, the same as `Engine.Cohomology` on `complex = Cech`, with no `maxDimension`
  above 2 (degree 3 and up are the cohomology engine's). Each bar carries a cycle (of edges in degree 1, of triangles in
  degree 2) that is a boundary from the bar's death on, and the bar's birth cell and death cell (`birthCell`, `deathCell`).
  The cycles are not the ones the cohomology engine derives, so a program that reads them gets other (valid) cycles.
* It works over every coefficient field the library has, `Z/p` (the `characteristic`), the exact rationals
  (`coefficients = Coefficients.Rationals`) and the doubles (`characteristic = 0`, equal within a tolerance), with up to
  32,767 points. The field changes the bars where the cloud has torsion: points sampled from a projective plane have another
  barcode over `Z/2` than over `Z/3` and `Q`, which agree. The arithmetic is the field's own, so the cost of a field is the
  cost of its `Field` instance. Zero-length bars are dropped (`includeZeroLength = true` is an error by name, and
  `Auto` uses the cohomology engine for it).
* `representatives = Representatives.Cocycles` gives the cohomology engine's cocycles, cell for cell, in degrees 0 to 2,
  without building the triangles: they come from the coboundaries of the birth cells, reduced against each other, and
  each costs one pass over the points. Up to degree 2, 300 points take 0.2 to 0.9 s (a noisy torus in R^4: 1.8 s), and
  asking for every cycle of the diagram instead costs 0.5 to 1.8 s. They need points without ties among distances or
  points on a sphere (a lattice is refused by name, and `Auto` gives it to the cohomology engine), because a cocycle is a
  statement about the cells in their order. In few dimensions the reduction slows with the number of crowded simplices:
  1,000 points on a noisy torus in R^4 need a working column of more than 8 million entries in degree 1, and of more than
  32 million in degree 2, which the engine refuses with a pointer to `AlphaShapes` (the cycles of degree 1 have no
  such cost).
* It is far faster than the Cech stream under the cohomology engine, which lists every simplex: in degrees 0 to 2, 100
  points take 5.5 s (R^3) and 6 s (R^6) there, where Velocech takes 0.1 to 0.8 s for 300 points in two to eight
  dimensions (4 cores, one engine per JVM). Against the alpha complex, which has the same barcode for points, it wins
  from five dimensions and on spheres: 1,000 Gaussian points in degrees 0 to 2 take 4.5 s in R^6 against 55 s, and 10 s in
  R^8, where alpha did not finish in four minutes; 1,000 points on a sphere in R^4 take 4.4 s against 8.9 s. In three and
  four dimensions the two are level at 1,000 points (R^3: 1.9 s against 1.2 s; R^4: 2.6 s against 2.6 s), and
  `AlphaShapes` is faster on a noisy torus in R^4 (300 points: 0.8 s against 0.3 s; at 1,000 points Velocech refuses
  degree 2, which alpha computes in 2.3 s). Pass `complex = AlphaShapes` for those. Vietoris-Rips is a different
  complex, but for scale: Ripser (as `Auto` runs it here) takes 4 to 7.5 s for 300 points in degrees 0 to 2, which the
  Cech complex takes in a sixth of the time or less in four or more dimensions. Ripser's speed comes from a flag complex
  (the value of a cell is its largest edge, so cofaces are listed implicitly and apparent pairs are read off the sorted
  edges); the Cech complex has neither, and Velocech's crowded simplices are the Cech counterpart of the apparent pairs.
* Memory is one number per pair of points (about `7 n^2` bytes: 450 MB at 8,000 points, which is as far as `Auto` goes
  in degree 1; a named `Velocech` takes up to 32,767 points if the heap holds them). Degree 2 reads a table of `8 n^2` bytes
  more, so `Auto` stops at 4,000 points there. Points in general position (no four on a sphere, no two equal distances) are
  what the method is proved for; a cloud with ties, such as a lattice or duplicated points, is detected and, in degrees 0
  and 1, computed on a copy moved by a relative `1e-9` to `1e-7`, with the bars valued at the original points. Degree 2
  is not computed on a moved cloud (the corners of a square, which are on a circle, gave classes the plane does not have):
  it, and degree 1 if the ties survive the move, are refused by `Engine.Velocech` by name with `Engine.Cohomology` as the way
  out, and `Auto` takes it.
* MATLAB and the command line take `engine=velocech` / `--engine velocech` with `complex=cech`, and use it without
  naming an engine when `maxDimension` is at most 2.

### Velocech in any degree

`Engine.VelocechGeneral` computes the Cech filtration of points in any degree by the same idea as `Velocech`, in
a form that does not stop at degree 2: it reduces only the *uncrowded* simplices (those with no other point of the cloud in
their smallest enclosing ball), which a lister finds from the coordinates, and treats every other simplex through the
partner it has with the same ball. It reads points, over any coefficient field, and gives cycles and the bar's birth and
death cell. `Auto` never chooses it.

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val rng = new scala.util.Random(1)
val points = Array.fill(60)(Array.fill(6)(rng.nextGaussian()))  // 60 points in R^6
val diagram = Persistence(points, maxDimension = 3, complex = Cech, engine = Persistence.Engine.VelocechGeneral)
val classes = diagram.longest(3)
```

* The bars are those of `Engine.Cohomology` on `complex = Cech`, in every degree up to `maxDimension` (checked from
  degree 0 to 3 over `Z/2`, `Z/3`, `Z/17`, the rationals and the doubles). Zero-length bars are dropped
  (`includeZeroLength = true` is an error by name), and so are cocycles: `representatives = Representatives.Cocycles` is an
  error that names `Engine.Velocech` (degrees 0 to 2) and `Engine.Cohomology`.
* It is the engine for a Cech complex that is too large to list: in six dimensions, 60 Gaussian points in degrees 0 to 3
  take 0.6 s against 7.3 s for `Cohomology`; 100 points take 4.5 s, where `Cohomology` runs out of a 2 GB heap, and 150
  points take 15 s (4 cores, one engine per JVM). Under a small `maxFiltrationValue` the Cech stream is small as well
  and the two are level (200 points in R^6 up to radius 1: 0.9 s against 1.0 s; 400 points: 3.4 s each). In degrees up to 2,
  `Velocech` is faster, by a factor of 4 to 10 on these clouds; use it there.
* Its cost is the number of uncrowded simplices of up to `maxDimension + 2` vertices (it lists the simplices that can
  end a bar, which is one size above the degree asked for) and the work of finding them. It does not need a threshold,
  but it benefits from one: only points within twice the radius of each other are combined.
* A cloud with ties (a lattice, duplicated points, cocircular points, points exactly on one sphere once `maxDimension`
  is at least the ambient dimension less one) is refused by name, with `Engine.Cohomology` as the way out; it is never
  computed on a moved copy.
* What finds the uncrowded simplices is an `UncrowdedLister`: the engine uses `UncrowdedLister.CoreBall()`, and
  `Persistence.velocechGeneral(points, maxDimension, lister = ...)` takes another, such as `UncrowdedLister.BruteForce`, the
  reference that tests every set of points. The
  bars do not depend on it, as long as it lists every uncrowded simplex. A lister of your own is a class with a `list` method,
  or a `CofacetLister` that names the facets to grow from:

  ```scala 3
  import scala.language.experimental.modularity
  import org.appliedtopology.tda4j.*

  // Every set of points within reach of each other as a source: correct, and no faster than BruteForce.
  class EveryFacet extends UncrowdedLister.CofacetLister:
    def sources(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]] =
      UncrowdedLister.subsets(geometry, size - 1, maxRadius)(_ => true)

  val rng = new scala.util.Random(2)
  val cloud = Array.fill(30)(Array.fill(5)(rng.nextGaussian()))
  val checked = Persistence.velocechGeneral(cloud, maxDimension = 2, lister = new EveryFacet)
  ```

  The developers guide (section 9) has the contract a lister must meet and the spec to extend to test one.
* MATLAB and the command line take `engine=velocech-general` / `--engine velocech-general` with `complex=cech`; they
  use the default lister.

### Equal edge lengths: `edgeTies`

When many distances are equal (points on a grid, a graph metric, integer distances), the order of equal edges decides
how many pairs Ripser finds as apparent pairs, which are paired without any reduction. Both Ripser engines take
`edgeTies` (`Persistence.EdgeTies`; MATLAB and Java `edgeTies`, the command line `--edge-ties`, spelled
`reverse-colexicographic` there) to order simplices by their last edge, the last in this order of its longest edges. An
edge is `{a, b}` with `a < b`, and its index is `C(b, 2) + a`:

| `edgeTies` | the order of the edges of one length | also known as |
|---|---|---|
| `Lexicographic` | by `a`, then by `b` | the default of `ParallelRipser` |
| `ReverseLexicographic` | by `a`, then by `b`, descending | |
| `Colexicographic` | by index, ascending | Bauer's `ripser-forest` and hybrid default, `--ties increasing` |
| `ReverseColexicographic` | by index, descending | `ripser.cpp` built with `EDGE_LEXICOGRAPHIC`, `--ties decreasing` |
| `Shuffled` | by a fixed hash of the index | a control with no structure, `--ties random` |

The bars never depend on it; the representatives can, and are valid either way. Unset, `ParallelRipser` uses
`Lexicographic` and `Ripser` orders simplices by diameter alone (the same as asking for no edge order at all). On inputs
without equal distances (random points) no setting changes anything. On a lattice the reverse orders leave fewer columns to reduce, and the sequential engine runs faster with them;
whether a different order is worth the change on your input is a question for a trial run, since the bars are the same.
The [developer's guide](../../developers-guide/persistence-engines.md) says what each order does.

### Which simplex of a block is older: `blockOrder`

The simplices filed under one edge (a block) are ordered by combinatorial index, and `blockOrder`
(`Persistence.BlockOrder`; MATLAB and Java `blockOrder`, the command line `--block-order`) says which way. With
`LargerIndexFirst`, the default and Ripser's own convention, the simplex of larger index is the older; with
`SmallerIndexFirst` the one of smaller index is. The two are different orders of the same simplices: the bars are the
same, the apparent pairs and the representatives can differ, and so can the number of columns left to reduce. It is
read by `ParallelRipser` only; `Auto` goes there when you ask for `SmallerIndexFirst` and the input allows it, and
`Ripser` by name refuses it. Together with `edgeTies` it reaches every order of the Ripser family that Ripser's
`EDGE_LEXICOGRAPHIC` build and Bauer's `ripser-forest` and hybrid code use (see the developer's guide for which pair is
which); like `edgeTies` it does nothing on inputs without equal distances.