# Large primes in ParallelRipser (2026-12-02, PR #371, #370)

- The 46,000 cap: `ParallelPackedCohomology` kept residues as `Int` and formed `a * b` in `Int`, overflowing for
  (p-1)^2 >= 2^31, i.e. p > 46,340. Products and sums are `Long` now; inverses are a table up to 2^20 and the extended
  Euclidean algorithm above it (`euclidInverse`), so `MaxPrime = Int.MaxValue`.
- `Persistence` still stops at `FiniteField.MaxPrime` = 10^6 (p-entry inverse table, Int sums in `norm`/`plus`): #370.
- JVM A/B (cube3, 900 points, degree 2, p = 17, three alternating runs): medians 1654/1801/1671 ms after vs
  1624/1867/1573 ms before, noise. No Scala.js A/B.
- `BlockParallelReduction` (JVM experiment) keeps Int products and an O(p^2) inverse table.
