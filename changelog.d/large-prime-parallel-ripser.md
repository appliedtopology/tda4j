### Changed

- `ParallelRipser` is no longer limited to primes up to 46,000. Products of residues were formed in `Int` (so `p <= 46,340`
  at best); they are `Long` now, and above 2^20 the inverse is computed by the extended Euclidean algorithm instead of a
  table, so the engine takes any prime below 2^31 (`ParallelPackedCohomology.MaxPrime`). Through `Persistence` the
  characteristic is still at most 10^6 (`FiniteField.MaxPrime`), so `Engine.Auto` now picks the parallel engine for
  primes between 46,000 and 10^6 instead of falling back to `Ripser`.
