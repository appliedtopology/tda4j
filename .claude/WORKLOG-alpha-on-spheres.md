# Alpha against Cech, in general position and on spheres (2026-12-24)

Question: after the Gabriel fix (#378, PR #379), what is still true of "alpha and Cech have the same bars", for the docs?
Checked on `scala` at 0f62a66 with a scratch driver (not kept): normalised Gaussian vectors from `java.util.Random(seed)`,
`AlphaShapes.upToEnclosingRadius(points, backend, maxDimension = k)` against `Cech(points.metricSpace, k)`, both through
`Persistence(stream)`, bars paired greedily by degree within a relative 1e-6.

## General position

No unmatched bar in 800 clouds (400 of 30 uniform points in R^3, 150 of 25 Gaussian in R^4, 60 of 100 uniform in R^2, 150 of 14
Gaussian in R^5, 40 of 14 Gaussian in R^8; about 74,000 bars, `Default` backend). Worst relative endpoint difference 7.5e-14.
Reported against 0.7.0: up to a relative 1e-9 and one unmatched bar of length 4e-9. Not reproduced here; 0.7.0 itself was not
rerun (its jar could not be downloaded). The docs say "up to rounding" and suggest a relative 1e-9 as the tolerance.

## Spheres

- 25 points on S^2, degrees 0..2, 60 seeds, 2,847 Cech bars: Bowyer-Watson has 519 extra bars (longest 5.2e-14), Helix 450
  (8.2e-14), DQP 819 (1.2e-10). Nothing missing. So #379 did not remove them, and could not: the top cells all have the
  sphere's radius, computed cell by cell. DQP's extra bars reach 2.8e-8 (25 points on S^4).
- Helix also gives wrong long bars, silently (#389): 17 of 40 clouds of 60 points on S^2, 2 of 25 of 18 points and 3 of 40 of 25
  points on S^4, 1 of 15 of 14 points on S^5. `requireValidTriangulation` throws on most, but accepts 60 points on S^2 with
  seeds 1 (one bar of 0.26) and 3. Bowyer-Watson and DQP were right on every cloud they were run on.

## Not checked

Noisy spheres, other radii than 1, clouds of more than 100 points. The extra bars should scale with the radius.
