package org.appliedtopology.tda4j

import java.math.{BigDecimal, BigInteger, MathContext}

/** Integer arithmetic for the geometric decisions that floating point cannot make: coordinates are doubles, so binary
  * fractions, and scaling them all by one power of two makes them integers.
  */
// Restricted for the flat namespace: helpers that would join every user's wildcard import.
private[tda4j] object ExactArithmetic:
  /** The numbers multiplied by the smallest common power of two that makes them all integers. */
  def toIntegers(coordinates: Array[Array[Double]]): Array[Array[BigInteger]] =
    // x = mantissa * 2^exponent, with the mantissa odd (or 0).
    def split(x: Double): (Long, Int) =
      if x == 0.0 then (0L, Int.MaxValue)
      else
        val exponent = math.max(math.getExponent(x), -1022) - 52
        val mantissa = (x / math.pow(2, exponent / 2) / math.pow(2, exponent - exponent / 2)).toLong
        val zeros = java.lang.Long.numberOfTrailingZeros(mantissa)
        (mantissa >> zeros, exponent + zeros)
    val parts = coordinates.map(_.map(split))
    val lowest = parts.iterator.flatMap(_.iterator.map(_._2)).min
    parts.map(
      _.map((mantissa, exponent) =>
        if mantissa == 0 then BigInteger.ZERO else BigInteger.valueOf(mantissa).shiftLeft(exponent - lowest)
      )
    )

  /** Fraction-free Gauss-Jordan elimination of `rows` in place, with pivots in the first `columns` columns. Returns the
    * pivot column of each row and the determinant of the pivot columns (up to the sign of their order): afterwards row
    * `i` has that determinant in its own pivot column and 0 in the others', and every division on the way was exact
    * (Bareiss). Fewer pivots than rows if the rows are dependent.
    */
  def eliminate(rows: Array[Array[BigInteger]], columns: Int): (Array[Int], BigInteger) =
    val pivots = collection.mutable.ArrayBuffer.empty[Int]
    var previous = BigInteger.ONE
    var k = 0
    while k < rows.length do
      val row = rows(k)
      val c = (0 until columns).indexWhere(row(_).signum != 0)
      if c < 0 then return (pivots.toArray, BigInteger.ZERO)
      pivots += c
      val pivot = row(c)
      var i = 0
      while i < rows.length do
        if i != k then
          val other = rows(i)
          val factor = other(c)
          var j = 0
          while j < row.length do
            other(j) = other(j).multiply(pivot).subtract(factor.multiply(row(j))).divide(previous)
            j += 1
        i += 1
      previous = pivot
      k += 1
    (pivots.toArray, previous)

  /** `DelaunayAlphaShapes.circumsphere` with the linear system solved exactly and only the result rounded: for
    * simplices so flat that floating point loses the centre. Returns the radius, or NaN (and leaves `center` alone) if
    * the vertices are affinely dependent.
    */
  def circumsphere(coords: Array[Array[Double]], vs: Array[Int], center: Array[Double], at: Int): Double =
    val p = toIntegers(vs.map(coords))
    val dim = p(0).length
    val k = vs.length - 1
    val edges = Array.tabulate(k, dim)((i, r) => p(i + 1)(r).subtract(p(0)(r)))
    def dot(x: Array[BigInteger], y: Array[BigInteger]): BigInteger =
      var s = BigInteger.ZERO
      for r <- 0 until dim do s = s.add(x(r).multiply(y(r)))
      s
    // The centre is p0 + sum y_i e_i with (e_i . e_j) y = (|e_i|^2) / 2.
    val rows = Array.tabulate(k)(i => Array.tabulate(k + 1)(j => dot(edges(i), edges(if j < k then j else i))))
    val (columns, determinant) = eliminate(rows, k)
    if columns.length < k then Double.NaN
    else
      val offset = Array.fill(dim)(BigInteger.ZERO) // times 2 determinant
      for i <- 0 until k; r <- 0 until dim do offset(r) = offset(r).add(rows(i)(k).multiply(edges(columns(i))(r)))
      // The common scale of the integers cancels in the ratio of an offset to an edge.
      val unit = edges.iterator.flatMap(_.iterator).maxBy(_.abs)
      val (edge, coordinate) =
        (for i <- 0 until k; r <- 0 until dim if edges(i)(r) == unit yield (i, r)).head
      val scale = new BigDecimal(coords(vs(edge + 1))(coordinate)).subtract(new BigDecimal(coords(vs(0))(coordinate)))
      val divisor = new BigDecimal(determinant.shiftLeft(1).multiply(unit))
      val exact = offset.map(o => new BigDecimal(o).multiply(scale).divide(divisor, MathContext.DECIMAL64))
      var largest = BigDecimal.ZERO
      for r <- 0 until dim do
        center(at + r) = new BigDecimal(coords(vs(0))(r)).add(exact(r)).doubleValue
        largest = largest.max(exact(r).abs)
      if largest.signum == 0 then 0.0
      else
        // Scaled by the largest, so that no square overflows.
        val size = largest.doubleValue
        size * math.sqrt(exact.iterator.map(x => math.pow(x.doubleValue / size, 2)).sum)
