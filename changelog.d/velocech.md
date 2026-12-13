### Added

- `Persistence.Engine.Velocech` computes degrees 0 and 1 of the Cech filtration of points over `Z/p` without listing the
  triangles, by the method of Bjerkevik, Giunti, Schenfisch and Scolamiero (arXiv:2612.07128): only edges with no point
  in their diametral ball and the triangles that can end a bar are reduced. The bars equal `Engine.Cohomology`'s on
  `complex = Cech`, with cycles that are boundaries from the bar's death on and the birth edge and death triangle of each
  bar. It is for points in five or more dimensions (1,000 points in six dimensions in 1.5 s, where the Cech stream runs
  out of memory and the alpha complex takes 34 s); in two or three dimensions `AlphaShapes` is faster. Ask for it by
  name: `engine=velocech` in MATLAB, `--engine velocech` on the command line, `engine="velocech"` in Python. `Auto`
  does not choose it. Clouds with ties (lattices, duplicates, cocircular points) are computed on a slightly moved copy
  and valued at the original points. Degrees 2 and up, cocycles, and `Q` or the reals are not offered.
