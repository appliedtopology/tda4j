package org.appliedtopology.tda4j

import org.specs2.mutable

import scala.util.Random

/** `Fp` arithmetic against a reference residue function, for every input an `Fp` can hold. `Fp(a)` is `a % p`, so an
  * operand is any integer in `(-p, p)`, normalised or not; the result of an operation must be the one symmetric residue
  * in `-(p-1)/2 .. p/2` that the value is congruent to, as the value itself and not only after `toInt`. The arithmetic
  * takes a short way when the plain sum or product already lands in that range; a short way that adjusts by `p` once is
  * wrong for an unnormalised operand (`(p-1) + (p-1)`), which the all-pairs run over small primes covers.
  */
class FiniteFieldFastPathSpec extends mutable.Specification:
  sequential

  /** The symmetric residue: `-(p-1)/2 .. p/2`, the range `norm` maps into. */
  private def reference(a: Long, p: Int): Int =
    val r = Math.floorMod(a, p.toLong).toInt
    if r > p / 2 then r - p else r

  /** The first operand pair (as raw integers in `(-p, p)`) for which an operation misses the reference, with what. */
  private def firstDifference(p: Int, pairs: Iterator[(Int, Int)]): Option[String] =
    val ff = new FiniteField(p)
    val field = ff.fpField
    def raw(x: ff.Fp): Int = ff.Fp.unapply(x).get
    var found: Option[String] = None
    while found.isEmpty && pairs.hasNext do
      val (x, y) = pairs.next()
      val (fx, fy) = (ff.Fp(x), ff.Fp(y))
      def check(name: String, got: Int, want: Int): Unit =
        if found.isEmpty && got != want then found = Some(s"p=$p $name($x, $y): got $got, want $want")
      check("plus", raw(field.plus(fx, fy)), reference(x.toLong + y, p))
      check("minus", raw(field.minus(fx, fy)), reference(x.toLong - y, p))
      check("times", raw(field.times(fx, fy)), reference(x.toLong * y, p))
      check("negate", raw(field.negate(fx)), reference(-x.toLong, p))
      val equal = Math.floorMod(x.toLong - y, p.toLong) == 0
      if found.isEmpty && field.isEqual(fx, fy) != equal then found = Some(s"p=$p isEqual($x, $y): want $equal")
      if found.isEmpty && field.isEqual(fx, field.zero) != (x % p == 0) then found = Some(s"p=$p zero test of $x")
    found

  private def allPairs(p: Int): Iterator[(Int, Int)] =
    for x <- ((1 - p) until p).iterator; y <- ((1 - p) until p).iterator yield (x, y)

  "Fp arithmetic" >> {
    "equals the reference residue on every pair of operands, for small primes" >> {
      for p <- Seq(2, 3, 5, 7, 11, 17, 101) do firstDifference(p, allPairs(p)) must beNone
      ok
    }

    "equals the reference at the edges and on random operands, for large primes" >> {
      for p <- Seq(46337, 46349, 65537, 999983) do
        val edges = Seq(0, 1, -1, p / 2, -(p / 2), (p - 1) / 2, -(p - 1) / 2, p - 1, 1 - p, p - 2, 2 - p)
        val rng = new Random(p)
        val randoms =
          Iterator.continually((rng.nextInt(2 * p - 1) - (p - 1), rng.nextInt(2 * p - 1) - (p - 1))).take(200000)
        val corners = for x <- edges.iterator; y <- edges.iterator yield (x, y)
        firstDifference(p, corners ++ randoms) must beNone
      ok
    }

    "the reference itself is what `norm` maps to" >> {
      // Ties the reference to the library's own definition, so a wrong reference cannot make the other examples pass.
      val bad = for
        p <- Seq(2, 3, 5, 17, 101).iterator
        ff = new FiniteField(p)
        a <- ((1 - p) until p).iterator
        if ff.Fp(a).toInt != reference(a.toLong, p)
      yield s"p=$p a=$a"
      bad.nextOption() must beNone
    }
  }
