---
layout: main
title: Čech complexes
---

### Čech complexes

At scale `r`, the Čech complex has a simplex for every set of points whose balls of radius `r` have a common point; a
simplex enters at the radius of its smallest enclosing ball. By the nerve theorem it has the shape of the union of the
balls at every scale. It needs coordinates.

```scala 3
import scala.language.experimental.modularity
import org.appliedtopology.tda4j.*

val points = Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(0.5, 0.8), Array(0.2, 0.5))
val diagram = Persistence(points, complex = Cech, maxFiltrationValue = 2.0)

val stream = Cech(EuclideanMetricSpace(points), maxDimension = 1, maxFiltrationValue = 2.0)   // the complex itself
```

Filtration values are radii, not diameters: a loop born at diameter `d` in Vietoris-Rips is born near radius `d / 2`
here. `maxFiltrationValue` defaults to the points' minimum enclosing radius, as for [Vietoris-Rips](vietoris-rips.md):
past it the balls have a point in common and nothing new is born. The Čech complex is larger than the Vietoris-Rips
complex at the same scale; the [alpha complex](alpha-complexes.md) has the same diagram, up to rounding, at a fraction of
the size, for points in low dimension. The radii are computed on several threads where there are some (`parallelFiltrationValue =
false` keeps them on one; the output is the same).

The Čech complex is not a flag complex, so the Ripser engine does not apply. For points up to degree 2 (the default
degrees) the default is [Velocech](../homology-computation/choosing-engine.md#velocech), which does not list the
complex; the cohomology, chunks and naive engines list it, which is expensive: each simplex needs its own smallest
enclosing ball, and it has many more simplices than the Vietoris-Rips complex at the same scale. Pass `maxDimension = 1`
when you only need components and loops with those, and use the chunks engine only with `maxDimension = 1`.
