### Added

- `Persistence.Engine.VelocechGeneral` computes the Cech filtration of points in any degree, over any coefficient field, from the uncrowded simplices alone (the
  Morse complex of the matching of every simplex with the one that adds or removes the smallest point inside its ball), where `Engine.Velocech` stops at degree 2. The
  bars equal `Engine.Cohomology`'s on `complex = Cech`, with cycles; cocycles, zero-length bars and clouds with ties (lattices, duplicates, cocircular points) are refused by
  name. In six dimensions, 60 points in degrees 0 to 3 take 0.6 s against 7.3 s for the cohomology engine, 100 points take 4.5 s where it runs out of a 2 GB heap, and 150
  points 15 s; under a small `maxFiltrationValue` the two are level, and in degrees up to 2 `Engine.Velocech` is 4 to 10 times faster. `Engine.Auto` never chooses it.
  `engine=velocech-general` in MATLAB, `--engine velocech-general` on the command line, `engine="velocech-general"` in Python.
- `UncrowdedLister` is the plug-in that finds the uncrowded simplices: `Persistence(..., engine = Persistence.Engine.VelocechGeneral, lister = ...)`, or `VelocechGeneral.run`.
  `UncrowdedLister.CoreBall()` (default: only the facets that no point is close inside of are grown, with a proved ratio) and `UncrowdedLister.BruteForce` (the reference) are
  provided; a lister of one's own extends `UncrowdedLister` or `UncrowdedLister.CofacetLister` and is tested by extending the spec `UncrowdedListerContract`.
