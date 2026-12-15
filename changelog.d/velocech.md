### Added

- `Persistence.Engine.Velocech` computes degrees 0, 1 and 2 of the Cech filtration of points, over any coefficient field (`Z/p`, `Q`, the doubles), without listing the
  triangles or tetrahedra, by the method of Bjerkevik, Giunti, Schenfisch and Scolamiero (arXiv:2612.07128; the paper gives degree 1, degree 2 is the same
  idea one dimension up): only edges and triangles with no point in their ball, and the simplices that can end a bar, are reduced. The bars equal
  `Engine.Cohomology`'s on `complex = Cech`, with cycles that are boundaries from the bar's death on (also for a bar a
  `maxFiltrationValue` leaves open) and the birth cell and death cell of each bar. In degrees 0 to 2, 300 points take 0.1 to 0.8 s in two to eight
  dimensions where the Cech stream takes 5.5 to 6 s for 100 points; 1,000 Gaussian points take 4.5 s in six dimensions against 55 s for the alpha complex,
  and 10 s in eight, where the alpha complex did not finish in four minutes, while `AlphaShapes` stays level in three and four dimensions and faster on a noisy
  torus. `engine=velocech` in MATLAB, `--engine velocech` on the command line, `engine="velocech"` in Python.
- `Engine.Auto` computes the Cech complex of points with `Velocech` when `maxDimension` is at most 2, the default degrees included (with
  no zero-length bars; up to 8,000 points, 4,000 in degree 2), and with `Cohomology` when `Velocech` finds a cloud degenerate; the MATLAB, command line
  and Python interface choose it the same way when no engine is named. The cycles it returns are other valid cycles than
  the cohomology engine derives; the bars are the same. In degrees 0 and 1 a cloud with ties (lattices, duplicates, cocircular points) is
  computed on a slightly moved copy and valued at the original points; in degree 2 it is not (a moved grid gave classes the plane does not have), so
  `Velocech` by name refuses it and `Auto` computes it by `Cohomology`. Degree 3 and up are `Cohomology`'s.
- `Persistence(..., engine = Velocech, representatives = Representatives.Cocycles)` (and `representativeType=cocycles` in
  the facade) gives the cohomology engine's cocycles in degrees 0 to 2, cell for cell, from the coboundaries of the birth cells alone: 300
  points take 0.2 to 0.9 s up to degree 2. A cloud with ties is refused by name and computed by `Cohomology` under `Auto`; a cloud
  of low intrinsic dimension whose reduction would need a working column of over 8 million entries in degree 1, or 32 million in degree 2
  (1,000 points on a noisy torus in R^4), is refused with a pointer to `AlphaShapes`.

### Changed

- `Fp` arithmetic (`FiniteField`: addition, subtraction, negation, products, equality) no longer divides when the result is
  already in the symmetric residue range; the values are the same for every operand an `Fp` can hold.
