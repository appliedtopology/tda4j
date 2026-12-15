### Fixed

- `AlphaShapes` with the Bowyer-Watson or Helix triangulation took a simplex for Gabriel when a coface vertex lay inside
  its smallest circumsphere by less than the triangulation's tolerance (`1e-5` of the extent by default). On clouds with many
  near-cospherical points (a torus) that put the wrong value on slivers and added short H1 bars the Cech filtration does not
  have (8 at 700 points, 76 at 1,500). The test is now exact up to rounding, and Bowyer-Watson equals the Cech stream there
  (#378). Helix's own triangulation still differs from the exact one on such clouds at the default tolerance (#380).
