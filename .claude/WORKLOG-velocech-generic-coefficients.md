# Velocech: what generic coefficients cost (#377, 2026-12-14)

Question (Mikael): measure what the extra allocation does when `Velocech` stops using `Int` arithmetic mod p and takes a
`C is Field`; R means IEEE doubles (`Coefficients(0)`, equality within a precision), and the library already has exact
rationals (`Coefficients.Rationals`, `BigInt` numerator and denominator). So Q and R are not missing arithmetic: the engine
simply does not use the library's fields yet (`Persistence`'s Velocech branch needs `characteristic != 0`).

Machine: 4 cores, `-Xmx8g`, one JVM per variant, median of 5 trials inside the JVM, trials after the first are warm.
Noise between two passes of one variant was 3-8%; differences under about 10% are unconfirmed.

## Where the time goes (JFR, top frame, `settings=profile`)

Cycles (`Bar.cycle()` taken for every bar): Gaussian R^3 n = 3,000: `sortPairs` 34%, `listOf` 19%, `boundOf` 7%, heap and
arithmetic (`Heap.push/removeTop`, `addm`) about 12%. Noisy torus R^4 n = 1,000: `listOf` 24%, `degreeOne` 18%, `LongSet.add`
17%, heap and `reduceWork` about 31%. Gaussian R^8 n = 1,000 (many short bars): `degreeOne` 19%, `sortPairs` 19%,
`ClassTag.apply` 12% and `Integer.valueOf` 8% (cycle extraction), heap about 6%.

Cocycles: the structures that carry coefficients (`LongIntMap` slot/update/grow, `Work.push/pop`, `powm`) take about 63% on the
torus (R^4, n = 500), 33% on Gaussian R^3 (n = 2,000) and 25% on Gaussian R^12 (n = 1,000). Most of that is hashing and
probing the ids, not arithmetic, so it is an upper bound on what a boxed coefficient could add. NOT A/B'd: a generic cocycle
path needs a `LongObjMap` in place of `LongIntMap`.

Side find: `Tuple3.apply` was 6-12% of the cocycle profiles: `triangleIndex` sorted its three vertices through a tuple, once per
entry of a reduction. Replaced by min, max and the sum (`Velocech.scala`). Same bars and cocycle terms; torus cocycles (n = 500)
6.63 s to 5.78 s, Gaussian R^3 cocycles (n = 2,000) 5.91 s to 5.53 s, torus cycles (n = 1,000) 4.22 s to 4.04 s (one pair of
runs each: the torus cocycle gain, 13%, is the only one above noise).

## The A/B

A scratch copy of `Velocech.scala` (not kept; about 30 edits by script): the cocycle section cut, `Col`/`Heap`/`outCs` coefficient
arrays `Array[AnyRef]`, `addm/mulm/negm/inv` and the zero test through `C is Field`, `cycleOf` and the H0 cycles rewritten
over `C`, `Solver[C](using C is Field)`. Checked equal to the primitive engine before timing: same bar count and same number of
cycle terms on Gaussian R^3 n = 1,000 for Z/17, Z/999,983 and Double, on the torus n = 500 for Q, and on Gaussian R^3 n = 3,000,
the torus n = 1,000 and Gaussian R^8 n = 1,000 for Q (bars 11,409, 2,118 and 28,984 the same as Z/17).

Seconds, `Bar.cycle()` taken for every bar (the cycles request):

| cloud | primitive Z/17 | generic Z/17 | primitive Z/999,983 | generic Z/999,983 | generic Double | generic Q |
|---|---|---|---|---|---|---|
| Gaussian R^3, n = 3,000 | 5.04, 4.82 | 6.02, 6.06 | 5.14 | 6.16, 6.36 | 5.58, 5.45 | 6.07 (3 trials) |
| noisy torus R^4, n = 1,000 | 3.84, 3.90 | 4.51, 4.43 | 4.07 | 4.88 | 4.25 | 4.74 (3 trials) |
| Gaussian R^8, n = 1,000 | 0.91 | 1.57 | | | 1.28 | 1.38 (3 trials) |

(two numbers are two passes in reversed order.)

Reading:
- Generic costs 11-26% on R^3 and the torus: Z/17 +14 to +26%, Z/999,983 +20%, Double +11 to +13%. R^8 +72% (Z/17) and +41%
  (Double): there the cycle extraction (`cycleOf` allocates and maps an n-array per bar) is the profile and boxes every entry. The
  generic copy was not tuned for that (an `Array.fill` of fresh zeros, a `map`), so R^8 is the pessimistic case.
- Allocation is the smaller part. Z/17 boxes into the `Integer` cache (no allocation) and is still +14-26%; Z/999,983 allocates
  and costs about 3-5 points more; Double allocates on every operation and is the cheapest generic field (+11%). The library's
  `Fp` does two `%` per addition (`norm(Fp(x + y))`) where the engine does a compare and a subtraction, so most of the Z/p
  overhead is that, not the boxing. A prime above 10^6 is not available as an `Fp` at all.
- Rationals cost nothing beyond the generic overhead (6.07 s against 6.02 s for Z/17 on R^3, 4.74 against 4.51 on the torus, 1.38
  against 1.57 on R^8): the coefficients of a degree-1 reduction stay tiny integers on these clouds, so the `BigInt` arithmetic
  is never large. Not shown for other clouds or for cocycles.
- Doubles gave the same bars and cycle supports as Z/17 here; the zero test is the field's epsilon (1e-9) and a column that
  cancels only approximately could end up kept. Checked on three clouds, not a proof.

## What it means for the choice

The generic engine is about 15-25% slower for Z/p cycles in R^3 and R^4. That does not move any comparison with alpha recorded
in `WORKLOG-velocech-speed-and-auto.md` out of its order of magnitude (alpha is 6x faster at R^3 n = 3,000 and 2.6x on the
noisy torus; Velocech is 100x faster in R^6: 0.32 s against 32 s), though those runs were bars without the cycles. The
number for Z/p can be won back by keeping the `Int` path for `Fp` (the default and what `Auto` picks) and using the generic one
for Q and R only, at the price of two copies of about 800 lines, or by tuning the generic one (shared zero, no `map` in
`cycleOf`) and measuring again. Not decided; the card is Mikael's.
