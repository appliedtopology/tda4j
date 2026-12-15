# Gabriel tolerance in the triangulation-based alpha values (2026-12-13, #378)

Found while checking `Engine.Velocech` (`WORKLOG-velocech.md`): on points sampled on a torus (tube radius 1, so every
meridian is near-cospherical about the tube axis) `AlphaShapes` with Bowyer-Watson or Helix reported H1 bars the exact Cech
stream does not (8 extra at 700 points, 76 at 1,500, 149 at 2,000; one of length 0.127), and the set changed under a
rotation of the cloud.

## Isolation (700 points, `Random(3)`)

- The Delaunay complex of Bowyer-Watson with Cech (smallest-enclosing-ball) values has exactly the Cech barcode: the
  triangulation is right and complete.
- `AlphaShapes(points, DQP, maxRadius = 1.5)` has exactly the Cech barcode; Bowyer-Watson and Helix have the same 8 extra bars.
  BW and Helix agree with each other and with an exact (60-digit) circumradius on every simplex where they differ from DQP;
  DQP's values on those are the approximate ones.
- So the decision, not the arithmetic: 8 of the triangles whose values differ are NOT Gabriel (an exact test finds a point
  strictly inside their smallest circumsphere, by 1e-5 to 3e-4 of the radius), and `DelaunayAlphaShapes` called them Gabriel.
- Cause: the Gabriel test read `sqrt(d2) < radius - epsilon.epsilon`, the geometric tolerance of the triangulations
  (`EpsilonFactor(1e-5)` times the extent, 6e-5 here). A coface vertex inside by less than that counted as on the sphere, the
  simplex kept its own circumradius, and in a sliver (the vertex nearly in the plane) the coface's sphere is far from it:
  an offset `h` of the tetrahedron's centre along the normal changes the radius by about `h^2 / 2`, while the depth of a
  vertex at height `z` above the plane is only about `|h| z`.
- With `EpsilonFactor` 1e-7 down to 1e-13 BW and Helix equal Cech exactly (700 and 1,500 points).

## Fix

`DelaunayAlphaShapes.GabrielTolerance = 1e-12` (relative to the radius) replaces `epsilon` in the Gabriel test: the same
tolerance as the existing "Gabriel value within 1e-12 of its coface value is that value" rule. `AlphaGabrielSpec`: an
equilateral triangle on the unit circle and a fourth point 5e-6 inside its sphere and 1e-3 above its plane; before the
change the triangle kept its circumradius, 1.0e-5 below the tetrahedron's value; after, it takes the tetrahedron's value.
24 alpha specs (`*Alpha*`, `*Delaunay*`, `*BowyerWatson*`, `*Helix*`, `*ScaleInvariance*`) pass; Bowyer-Watson equals the
Cech stream on 700 and 1,500 torus points.

## Left

- Helix at the default epsilon still has 2 extra bars at 1,500 torus points (exact at 1e-7): its triangulation differs from
  the exact one in 9 of about 21,000 tetrahedra (its own `epsilon` in the predicates). #380.
- `AlphaShapes` with the DQP backend and no radius reports extra zero-length-ish bars at huge values (hull slivers; 22 at 700
  torus points): the documented "truncate DQP".
