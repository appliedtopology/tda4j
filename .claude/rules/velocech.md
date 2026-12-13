---
paths:
  - "src/main/scala/org/appliedtopology/tda4j/homology/Velocech.scala"
  - "src/test/scala/org/appliedtopology/tda4j/homology/VelocechSpec.scala"
  - "src/test/scala/org/appliedtopology/tda4j/matlab/VelocechFacadeSpec.scala"
  - "src/test/scalajvm/org/appliedtopology/tda4j/homology/VelocechBenchmarkSpec.scala"
---

# Velocech: Cech degrees 0 and 1 from the uncrowded edges

`Engine.Velocech`, `Velocech.run` (`WORKLOG-velocech.md`, arXiv:2612.07128, written from the paper alone). Points only, `Z/p`
(p prime below 2^30, at most 32,767 points), degrees 0 and 1, cycles, no zero-length bars; `Auto` never picks it. Contract
and the algorithm: developers guide, `persistence-engines.md` section 8.

- **Invariant**: a crowded edge `ab` (a point `w` strictly inside its diametral ball) is never a pivot; it is replaced by the
  other two edges of the triangle `abw`, which has its ball. A stored pivot that is crowded or a tree edge means a tie the
  run did not see: it throws `IllegalStateException` after `checkTies()`, never returns bars.
- **Ties are not resolved, they are detected** (`tied`, relative `1e-12`) and the run repeats on a moved copy (`1e-9`, `1e-8`,
  `1e-7` of the extent), valued on the original points. A new comparison of two values needs the same: set `tied` on a
  near-equal pair, except an edge and an acute triangle that has it (the triangle's value is raised one `Double` above the
  edge's, so a nearly right triangle cannot round below its own face).
- Skipping a *crowded* edge in the outer loop is not valid in general (its class can still be alive through the cascade): the
  loop keeps every non-tree edge and `deadGrade` decides.
- Tests: the oracle is `Engine.Cohomology` on `Cech`. A sign mutation in the boundary or in `eliminateCrowded` only shows in
  the representatives example on noisy circles (cycles are closed by the tree path by construction, so "is a cycle" cannot
  fail; "not a boundary before the death, a boundary at it" does). A Bowyer-Watson alpha complex equals Cech now
  (#378, `WORKLOG-alpha-gabriel-tolerance.md`); Helix still differs on near-cospherical clouds at the default epsilon (#380),
  so use Velocech or the Cech stream as the oracle for alpha there.
- Not done: degrees 2 and up, cocycles, `Q`/reals (#377); Lemma 4.2's lower threshold, memoised expansion of crowded
  edges (the hot spot at low ambient dimension), `Auto` choosing it (#376).
