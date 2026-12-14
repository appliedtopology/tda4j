package org.appliedtopology.tda4j

import cats.Show

import scala.collection.immutable.ArraySeq

open class FiniteField(val p: Int):
  require(
    p > 1 && BigInt(p).isProbablePrime(certainty = 100),
    s"tda4j: FiniteField needs a prime number, got $p (Z/$p is not a field)"
  )
  // Inverses are a table with one entry per residue, built on first use.
  require(
    p <= FiniteField.MaxPrime,
    s"tda4j: FiniteField supports primes up to ${FiniteField.MaxPrime}, got $p (an inverse table of $p entries); " +
      "for a larger prime, open an issue or a pull request"
  )

  opaque type Fp = Int

  object Fp:
    def apply(a: Int): Fp = a % p
    def unapply(a: Fp): Some[Int] = Some(a)
    // In the opaque type's companion = its implicit scope: `x.show` works with no import.
    given showFp: Show[Fp] = Show.show(x => summon[Fp is Field].showForSelf.show(x))

  // The symmetric residues `norm` maps into: `lo .. hi` (for p = 2, 0 .. 1).
  private val lo: Int = -(p - 1) / 2
  private val hi: Int = p / 2

  /** The symmetric residue of `s`, for an `s` produced by one operation on two operands from `(-p, p)` (`Fp(a)` is
    * `a % p`, so an operand need not be normalised). Adding or subtracting `p` once reaches the range from anywhere
    * near it, and no division is needed; an `s` further out (the sum of two unnormalised operands) takes `norm`.
    */
  private def canon(s: Int): Fp =
    if s > hi then if s - p <= hi then s - p else norm(Fp(s))
    else if s < lo then if s + p >= lo then s + p else norm(Fp(s))
    else s

  extension (fp: Fp)
    def norm: Fp =
      val aa: Int = fp
      val r: Int = aa % p

      Fp(r match
        case rr: Int if rr < -(p - 1) / 2 => rr + p
        case rr: Int if rr > p / 2        =>
          rr - p // p / 2, not (p - 1) / 2: identical for odd p, and stable at p = 2 (was 1 -> -1 -> 1)
        case rr: Int => rr)
    def toInt: Int = fp.norm
    def toUInt: Int = ((fp % p) + p) % p // Have to get to the interval (0,p-1)

  given fpField: (Fp is Field) = new (Fp is Field):
    override def showForSelf: Show[Fp] = Show.show[Fp] { fpx =>
      val Fp(x) = fpx.norm
      s"Fp(${x})"
    }

    def computeInverse(a: Fp): Fp =
      val aa: Int = a.toUInt
      var u: Int = aa % p
      var v: Int = p
      var x1: Int = 1
      var x2: Int = 0
      var q: Int = 0
      var r: Int = 0
      var x: Int = 0
      while u != 1 do
        q = v / u
        r = v - q * u
        x = x2 - q * x1
        v = u
        u = r
        x2 = x1
        x1 = x
      Fp(x1 % p).norm

    val inverses: ArraySeq[Fp] = ArraySeq.tabulate(p)(j =>
      if j == 0 then 0
      else computeInverse(Fp(j))
    )

    def inverse(fp: Fp): Fp =
      val ix: Int = fp.toUInt
      if ix == 0 then throw new ArithmeticException("Division by zero")
      else inverses(ix)

    def invert(x: Fp): Fp = inverse(x)
    // Congruent mod p: one division, or none for equal representations.
    def isEqual(x: Fp, y: Fp): Boolean =
      val xv: Int = x
      val yv: Int = y
      xv == yv || (xv - yv) % p == 0
    // The residue in 0 until p: `isEqual` holds exactly when two elements have the same residue, however written.
    override def hash(x: Fp): Int = x.toUInt
    def zero: Fp = Fp(0)
    def one: Fp = Fp(1)

    def divide(x: Fp, y: Fp): Fp = times(x, inverse(y))
    def minus(x: Fp, y: Fp): Fp = canon(x - y)
    def negate(x: Fp): Fp = canon(-x)
    def plus(x: Fp, y: Fp): Fp = canon(x + y)
    // Long product: inputs need not be normalized (`Fp(a)` and the inverse table are not), and for p > 46341 an Int
    // product of two residues overflows.
    def times(x: Fp, y: Fp): Fp = canon(((x.toLong * y.toLong) % p).toInt)

object FiniteField:
  /** The default characteristic of the library (the `Persistence` verb, the labs, MATLAB and the CLI): 17. Unlike F₂,
    * it shows signs and odd torsion.
    */
  val DefaultPrime: Int = 17

  /** The largest prime a `FiniteField` (and so a `characteristic`) accepts: the inverse table has one entry per
    * residue.
    */
  val MaxPrime: Int = 1000000
