### Added

- `Persistence.Engine.Velocech` computes degrees 0 and 1 of the Cech filtration of points, over any coefficient field (`Z/p`, `Q`, the doubles), without listing the
  triangles, by the method of Bjerkevik, Giunti, Schenfisch and Scolamiero (arXiv:2612.07128): only edges with no point
  in their diametral ball and the triangles that can end a bar are reduced. The bars equal `Engine.Cohomology`'s on
  `complex = Cech`, with cycles that are boundaries from the bar's death on and the birth edge and death triangle of each
  bar. 300 points take 0.02 to 0.08 s where the Cech stream takes 3 to 7 s, and 1,000 points run in under four seconds
  in up to twelve dimensions; from five dimensions it also beats the alpha complex (1,000 points in six dimensions: 0.3 s
  against 32 s), while `AlphaShapes` stays faster in two and three dimensions. `engine=velocech` in MATLAB,
  `--engine velocech` on the command line, `engine="velocech"` in Python.
- `Engine.Auto` computes the Cech complex of points with `Velocech` when `maxDimension` is given as 0 or 1 (with
  no zero-length bars; up to 8,000 points), and with `Cohomology` when `Velocech` finds a cloud degenerate; the MATLAB, command line
  and Python interface choose it the same way when no engine is named. The cycles it returns are other valid cycles than
  the cohomology engine derives; the bars are the same. Clouds with ties (lattices, duplicates, cocircular points) are
  computed on a slightly moved copy and valued at the original points. Degrees 2 and up are not offered.
- `Persistence(..., engine = Velocech, representatives = Representatives.Cocycles)` (and `representativeType=cocycles` in
  the facade) gives the cohomology engine's cocycles, cell for cell, from the coboundaries of the birth edges alone: 300
  points take 0.4 s against 4 s. A cloud with ties is refused by name and computed by `Cohomology` under `Auto`; a cloud
  in few dimensions whose reduction would need a working column of over 8 million entries (1,000 points on a noisy torus in
  R^4) is refused with a pointer to `AlphaShapes`.

### Changed

- `Fp` arithmetic (`FiniteField`: addition, subtraction, negation, products, equality) no longer divides when the result is
  already in the symmetric residue range; the values are the same for every operand an `Fp` can hold.
