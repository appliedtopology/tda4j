---
layout: main
title: The fast alpha engine
---

#### A faster engine for alpha complexes

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

given Double is Field = Field.DoubleApproximated(1e-9)

val points = Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(0.5, 0.8), Array(0.2, 0.5))
val delaunay = BowyerWatsonDelaunay(points)  // or HelixDelaunay(points) above 4 dimensions
val bars = FastAlphaHomologyEngine[Double]().persistentHomology(delaunay)
```

`FastAlphaHomologyEngine` gives the same bars, with representatives, as the general engines on the alpha complex of a
Delaunay triangulation (the Bowyer-Watson or Helix backend), by union-find on the vertices (degree 0) and on the dual
graph of the top-dimensional simplices (the top degree). In the plane those two cover everything; in 3-D and above,
the cohomology engine computes the degrees in between. It does not work with the DQP backend, which builds no triangulation.

`persistentHomology(delaunay, maxDimension = 2)` stops at that degree: only the simplices up to dimension
`maxDimension + 1` are built and the dual graph is walked only when `maxDimension` reaches the top degree `d - 1`.
`persistentHomologyTopDegree(delaunay)` gives the top degree alone, by the dual union-find with no matrix reduction.

It relies on the triangulation being valid, which those of Bowyer-Watson and Helix always are, on grids and points on a
sphere too.

From MATLAB and the command line: `complex=alpha` with `engine=fast-alpha`.
