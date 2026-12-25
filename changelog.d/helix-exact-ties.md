### Breaking

- `HelixDelaunay.sphereScanFallbacks` and `HelixDelaunay.smallestCircumradii` are gone, with the parts of the algorithm they
  described. `HelixDelaunay.exactFacets` says how many facets needed exact arithmetic (#389).

### Added

- `HelixTriangulation`: the Delaunay triangulation behind `HelixDelaunay`, in any dimension, without the alpha values.

### Changed

- The Helix triangulation is always valid, so `requireValidTriangulation` has no effect. It is still accepted.
- Alpha values that differ by a relative `1e-12` or less are made equal with the Bowyer-Watson and Helix backends, so points on a
  sphere no longer leave bars of rounding-error length.

### Fixed

- `AlphaShapes` with the Helix backend, the default above 4 coordinates, could return wrong long bars for points on a sphere,
  with no error (#389), and extra bars for points near a common sphere (#380). It now breaks ties between cospherical points by one rule
  for the whole point set, in exact arithmetic where rounding matters (#68). If you computed alpha complexes of such
  points above 4 coordinates, compute them again.
- `AlphaShapes` failed, or gave wrong bars, on a grid that is rotated, with both the Bowyer-Watson and the Helix backend: the radii
  of flat cells were lost to rounding.
- `HelixDelaunay` takes repeated points and points on a line, as `BowyerWatsonDelaunay` does.
