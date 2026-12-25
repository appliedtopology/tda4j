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
  alpha values off it. Comparisons that rounding could get wrong are made in exact arithmetic, so degenerate inputs are
  triangulated validly here too, and up to 4 dimensions the result is that of Bowyer-Watson.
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

### Cospherical points: grids, spheres, circles

`d + 2` or more points on a common sphere with no point inside it are *cospherical*: the corners of a square or a cube, or any points
sampled from a sphere. They have many Delaunay triangulations, all equally valid, and the alpha complex as it is usually
defined takes none of them: it contains the whole simplex that the points span. Four corners of a square in the plane
span a 3-simplex, 60 points on a sphere in space a 59-simplex.

* **Bowyer-Watson and Helix** choose one of the triangulations, by one rule for the whole point set: they triangulate the
  points as if each had been moved by an infinitesimal amount that depends on its index. So neighbouring clusters always
  agree about the faces they share, and the result has no simplices above the ambient dimension. A different order of the
  points can give different simplices, but not a different barcode.
* **DQP** makes no choice, and keeps the higher-dimensional simplices up to the dimension it was asked for.

The persistent homology is the same, and it is that of the Čech complex. Representatives may differ, because they are
made of different simplices.

All the cells of a cospherical cluster have the radius of the common sphere. The triangulating backends treat values that
differ by a relative `1e-12` or less as equal, so rounding leaves no bars between such cells. DQP does not, and on points
sampled from a unit sphere it can give extra bars of length up to about `1e-7`. Drop them with a threshold well
below the features you care about:

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val rng = scala.util.Random(1)
def onSphere(coordinates: Int): Array[Double] =
  val v = Array.fill(coordinates)(rng.nextGaussian())
  val length = math.sqrt(v.map(x => x * x).sum)
  v.map(_ / length)

val points = Array.fill(18)(onSphere(5))
val diagram = Persistence(points, complex = AlphaShapes)

val stream = AlphaShapes.upToEnclosingRadius(points, AlphaBackend.DQP, maxDimension = 2)
val byDQP = Persistence(stream, maxDimension = 2).longerThan(1e-6)
```

For large point clouds, the [fast alpha engine](../homology-computation/fast-alpha-complexes.md) computes the diagram
of a triangulated (Bowyer-Watson or Helix) alpha complex without general matrix reduction.
