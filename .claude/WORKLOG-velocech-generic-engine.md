# Velocech over any Field, and a faster Fp (#377, 2026-12-14)

Mikael, after `WORKLOG-velocech-generic-coefficients.md`: asked whether `Fp` can add by compare and subtract, and said Velocech
should work with the generic coefficient unless it is spectacularly slow. Done in PR #379.

## Fp

`Fp` holds the symmetric residue in `lo .. hi` (`-(p-1)/2 .. p/2`) but an operand can be any integer of `(-p, p)` (`Fp(a)` is
`a % p`). `plus`, `minus`, `negate` and `times` now compute the plain sum or product and go through `canon`: inside the range it is
the answer, one `+- p` reaches the range from anywhere near it, and a value further out (two unnormalised operands) takes the old
`norm`. The residue in the range is unique, so the values are those of the old code for every operand. `isEqual` is
`xv == yv || (xv - yv) % p == 0` (it normalised both sides, four `%`).

`FiniteFieldFastPathSpec` checks every operation against a reference residue function for ALL operand pairs of p = 2, 3, 5, 7, 11,
17, 101, corners and 200,000 random pairs for four larger primes up to 999,983, comparing the raw value rather than `toInt`.
Mutants: one adjustment with no fallback fails (`p=5 plus(-4, -4)`), `isEqual` as `xv == yv` fails (`p=2 isEqual(-1, 1)`).

## The engine

`Velocech.run[C: Field](points, maxDimension, maxRadius, cocycles): Run[C]`; `Bar[C]` carries `cycle()` and `cocycle()` as
`Array[(Array[Int], C)]`. A coefficient is a boxed reference: `Col.cs`, the heap and `outCs` are `Array[AnyRef]` cast back with
`asInstanceOf[C]`, the cocycle working column is a `LongRefMap` (open addressing, the table of `LongIntMap` with `AnyRef`
values, a `Gone` object for a triangle that left the heap), `cycleOf` fills its balance array with one shared zero. `Persistence`
passes the `Coefficients` it was given (`Input.velocech(.., coefficients, ..)`), `Auto` no longer looks at the characteristic, and
the MATLAB facade builds the field from `field`, `prime`, `epsilon` (`coefficientsOf`) for `engine=velocech` and for its own
Auto rule. `Velocech.supports(points)` is only a point count now.

The cocycle loop stops when a triangle leads twice in a row (exact arithmetic removes it the first time): it threw nothing
before, and a wrong coefficient (the mutant below) made it loop for ever. It is an `IllegalStateException` naming the field.

## Checks

- Every earlier Velocech spec passes unchanged (cycles and cocycles over Z/2, 3, 17 against `Engine.Cohomology`), JVM and Scala.js.
- `VelocechFieldsSpec`: Q and doubles on random clouds in R^2, R^3, R^5, bars and cocycles equal to `Cohomology`'s; a sampled
  projective plane (60 points on the Veronese surface in R^5, 3 seeds on the JVM): `Velocech` equals `Cohomology` over Z/2, Z/3, Z/5
  and Q, the barcode over Z/2 differs from Z/3, and Z/3, Z/5 and Q agree (4 seeds checked in a scratch run: all the same); cycles over
  Q close exactly (the boundary at every vertex is zero in the field).
- Mutants of the engine against the new spec: pivot inverse taken as 1 (cycles): 2 errors; the H0 cycle's second term not negated:
  1 failure (a sum of 2 over Q, which Z/2 would accept); pivot inverse taken as 1 in the cocycle loop: hung before the guard above,
  an `IllegalStateException` in `VelocechFieldsSpec` and `VelocechCocycleSpec` after it.

## Timings against the Int engine

4 cores, `-Xmx8g`, one JVM per variant, median of 5 trials inside it, `Bar.cycle()` or `Bar.cocycle()` taken for every bar. The
`Int` engine is the file of commit d4d421ca copied under another name for the run (not kept).

| cloud | mode | Int mod 17 | generic Z/17 | generic Z/999,983 | generic doubles |
|---|---|---|---|---|---|
| Gaussian R^3, 3,000 points | cycles | 5.18 s | 5.94 s (+15%) | 5.85 s (+13%) | 5.73 s (+11%) |
| noisy torus R^4, 1,000 | cycles | 3.95 | 4.63 (+17%) | 4.38 (+11%) | 4.30 (+9%) |
| Gaussian R^8, 1,000 | cycles | 0.82 | 1.00 (+22%) | | 1.07 (+30%) |
| noisy torus R^4, 500 | cocycles | 5.96 | 7.43 (+25%) | | 8.98 (+51%) |
| Gaussian R^3, 2,000 | cocycles | 5.90 | 6.33 (+7%) | | 6.42 (+9%) |

Against the first generic copy (`WORKLOG-velocech-generic-coefficients.md`, with the old `Fp` and an untuned `cycleOf`): R^8 cycles
+72% (Z/17) and +41% (doubles) became +22% and +30%; Z/999,983 +20% became +13%; Z/17 on R^3 and the torus changed little
(+19..26% and +14..17% became +15% and +17%), doubles +11% stayed. Differences under about 10% are unconfirmed (two passes of one
variant differed by 3-8%). Rationals were not timed in the final engine (the first copy: no extra cost on these clouds).

Slowest cell: doubles on cocycles on a torus, +51%, where the working column is a `LongRefMap` of boxed `Double`s up to millions of
entries. Not tuned: a `LongRefMap` of the field's own representation (an `Array[Double]` for doubles, `Array[Int]` for `Fp`) would
need a type class for the storage.

## Left

Degree 2 and up and the sparse tables (#376, #377). A cocycle column that does not reduce is an error now; a field whose
arithmetic is inexact (doubles with a bad `epsilon`) is the plausible way to meet it: not seen on any cloud tried.
