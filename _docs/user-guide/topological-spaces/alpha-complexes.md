---
layout: main
title: Alpha complexes
---

### Alpha complexes

The alpha complex is the part of the Delaunay triangulation of the points that lies inside the union of balls of
radius `r`. It has the same persistent homology as the [Čech complex](cech-complexes.md), with far fewer simplices: on
the 60-point circle of the [tutorials](../../tutorials/choosing-a-complex.md), 325 against 36,050. It needs coordinates,
in a low-dimensional space.

The two barcodes agree up to rounding, not to the last digit, because the radii are computed in different ways. When you
compare them, allow a tolerance (a relative `1e-9` is ample for points in general position) instead of using `==`.

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val points = Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(0.5, 0.8), Array(0.2, 0.5))
val diagram = Persistence(points, complex = AlphaShapes)

val stream = AlphaShapes(points, AlphaBackend.Helix)     // the complex itself
val upTo = Persistence(points, complex = AlphaShapes, maxFiltrationValue = 0.4)  // only radii up to 0.4
```

Filtration values are radii. Unless you give it a `maxFiltrationValue`, `Persistence` stops at the points' *minimum
enclosing radius* (the smallest `r` at which some point is within `r` of all others). Past it the union of the balls is
contractible and nothing new is born, so the diagram is the same, and the long thin simplices along the hull of the
triangulation are never built. `AlphaShapes(points)` is the whole complex, and `AlphaShapes.upToEnclosingRadius(points)`
the one `Persistence` builds. A smaller `maxFiltrationValue` keeps only the simplices of radius at most that value (also
`AlphaShapes(points, maxRadius = r)`), and for a small radius that is much cheaper; pass `Double.PositiveInfinity` for
the whole complex.

### Backends

* **`AlphaBackend.BowyerWatson`** (`BowyerWatsonDelaunay`): builds the whole Delaunay triangulation incrementally
  with exact geometric predicates, then reads the alpha values off it. Degenerate inputs such as grids are triangulated
  validly, and the result does not depend on the order of the points. For points spanning at most 4 dimensions; in 2-D
  and 3-D it is the fastest backend by far.
* **`AlphaBackend.Helix`** (`HelixDelaunay`): builds the whole Delaunay triangulation in any dimension, then reads the
  alpha values off it. It checks every triangulation it builds and repairs one that fails, which makes grids
  come out valid. The repair can fail for points on a sphere (see [below](#points-on-a-sphere)).
* **`AlphaBackend.DQP`** (`AlphaShapeDQP`): decides each simplex by a dual active-set quadratic program (Carlsson and
  Carlsson 2024), dimension by dimension, among points within twice the radius of each other. It never builds the
  whole triangulation, so a small radius makes it cheap, and in high ambient dimension it reaches the low-dimensional
  simplices where a Delaunay triangulation is out of reach. Without a radius it is much slower than a triangulation.
* **`AlphaBackend.Default`** (the default): Bowyer-Watson for points in at most 4 dimensions, Helix above; with a radius,
  DQP instead when it is expected to be faster, judged from how many points lie within twice the radius of a point.
  `Persistence` without a radius stops at the enclosing radius and uses DQP when the points have at least 8
  coordinates and `maxDimension` is at most two below that: its cost follows `maxDimension` and a triangulation's does
  not (with 40 points in 12 dimensions and `maxDimension = 4`, 25 seconds against 12 minutes, and in 15 dimensions it is
  the only one that finishes). In general position the result is the same whichever is used.

In degenerate position the alpha complex contains higher-dimensional simplices than a triangulation would: four
cospherical points span a 3-simplex, so a square grid in the plane produces 3-simplices with DQP. Bowyer-Watson and
Helix triangulate such a cluster instead (not necessarily the same way). The persistent homology of a valid triangulation is the same, up to
bars of rounding-error length.

### Points on a sphere

Points on a common sphere or circle are not in general position: every top-dimensional cell has the radius of the sphere.
The computed radii differ in their last digits, so pairs of cells that should cancel at the same value leave very short
bars at that radius, which the Čech complex does not have. On the unit sphere they are shorter than `1e-12` with
Bowyer-Watson, and up to about `1e-7` with DQP. Drop them with a threshold well below the features you care about:

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val rng = scala.util.Random(1)
def onSphere(coordinates: Int): Array[Double] =
  val v = Array.fill(coordinates)(rng.nextGaussian())
  val length = math.sqrt(v.map(x => x * x).sum)
  v.map(_ / length)

val inSpace = Array.fill(25)(onSphere(3))
val diagram = Persistence(inSpace, complex = AlphaShapes).longerThan(1e-6)

val inFiveDimensions = Array.fill(18)(onSphere(5))
val stream = AlphaShapes.upToEnclosingRadius(inFiveDimensions, AlphaBackend.DQP, maxDimension = 2)
val higher = Persistence(stream, maxDimension = 2).longerThan(1e-6)
```

> **Helix can give wrong long bars on a sphere.** Its triangulation of such points is sometimes invalid, and then bars of
> any length can be missing or added, without an error ([issue 389](https://github.com/appliedtopology/tda4j/issues/389)).
> Helix is usually the default above 4 coordinates, so choose `AlphaBackend.DQP` there, as above (`alphaBackend` `DQP` in MATLAB
> and Python, `--alpha-backend DQP` on the command line), or use `complex = Cech`. `requireValidTriangulation = true`
> turns most of these cases into an error, but not all. Up to 4 coordinates the default, Bowyer-Watson, is not affected.

For large point clouds, the [fast alpha engine](../homology-computation/fast-alpha-complexes.md) computes the diagram
of a triangulated (Bowyer-Watson or Helix) alpha complex without general matrix reduction.
