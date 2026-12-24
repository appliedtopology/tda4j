package org.appliedtopology.tda4j

import java.math.BigInteger

import DelaunayAlphaShapes.FaceTable

/** The triangulation behind [[HelixDelaunay]]: the Delaunay triangulation of `coordinates` (points spanning their
  * coordinate space, of any dimension), built one cell at a time. From a first cell, it takes the facets that have a
  * cell on one side only, in the order they were made, and finds the cell on the other side: among the points beyond
  * the facet, the one whose sphere through the facet is met first. A facet with no point beyond it is on the hull.
  *
  * Every comparison is made in floating point with an error bound, and again in exact integer arithmetic when the bound
  * does not settle it. Points exactly on a common sphere are decided by a symbolic perturbation: the squared norm of
  * point `i` is taken to be larger by an infinitesimal `e(i)`, with `e(i)` infinitely larger than `e(j)` for `i > j`.
  * So the cells are those of the Delaunay triangulation of one perturbed point set, whichever facet they are reached
  * from. They fit together on any input, grids and points on a sphere included, and depend on neither `seed` nor the
  * number of threads. It is the rule of [[DelaunayPredicates]], so up to 4 dimensions the triangulation is that of
  * [[BowyerWatsonTriangulation]].
  *
  * Of points that coincide exactly only the first is triangulated; the others are in [[duplicates]].
  *
  * @param seed
  *   seeds the search for the first cell, which affects only the running time and the order of the cells
  */
open class HelixTriangulation(coordinates: Array[Array[Double]], seed: Long = 0L):
  import HelixTriangulation.*
  import ExactArithmetic.{eliminate, toIntegers}

  val n: Int = coordinates.length
  val d: Int = coordinates.headOption.fold(0)(_.length)

  /** Points that coincide exactly with an earlier one, which is the one in the triangulation. */
  val duplicates: Map[Int, Int] =
    val first = collection.mutable.HashMap.empty[Seq[Double], Int]
    val repeated = Map.newBuilder[Int, Int]
    for i <- 0 until n do
      // `+ 0.0` makes -0.0 and 0.0 the same coordinate.
      val key = coordinates(i).toSeq.map(_ + 0.0)
      first.get(key) match
        case Some(kept) => repeated += i -> kept
        case None       => first(key) = i
    repeated.result()

  // The points to triangulate, ascending.
  private val sites: Array[Int] = (0 until n).filterNot(duplicates.contains).toArray

  // The coordinates as integers, all multiplied by the same power of two.
  private lazy val integers: Array[Array[BigInteger]] = toIntegers(coordinates)

  private val width = d + 1
  private val cells = FaceTable(width, math.max(4 * n, 16))
  private var _exactFacets = 0

  /** How many facets needed exact arithmetic to find the cell beyond them: near-ties within rounding error, exactly
    * cospherical points, and points on a facet's hyperplane. Zero, or nearly, in general position.
    */
  def exactFacets: Int = _exactFacets

  /** The cells, as simplices, in the order they were found. */
  lazy val topSimplices: IndexedSeq[Simplex[Int]] =
    if n == 0 then Vector.empty
    else (0 until cells.size).map(c => Simplex.from((0 until width).map(cells.vertex(c, _))))

  // ---- one facet, in floating point ----------------------------------------------------------------------------------

  /** The pencil of spheres through the facet `f` (`d` points): `plane(x)`, the signed distance of `x` from the facet's
    * hyperplane, and `power(x) = |x - f0|^2 - 2 z.(x - f0)`, the power of `x` with respect to the smallest sphere
    * through the facet. The sphere of the pencil that passes through `x` has its centre at `power(x) / (2 plane(x))`
    * from the facet's circumcentre, along the normal. `at(x)` computes both, with bounds on their errors.
    *
    * The bounds. Let `D` have the edge vectors `e_i = f_i - f0` as columns, and let `a` be a computed normal with
    * residuals `r_i = a.e_i`. Then `a - w` is orthogonal to the facet exactly, for the `w` in the span of `D` with `D^T
    * w = r`, and `|w| <= |D^+| |r|`. So the computed plane differs from an exact one by at most `|D^+| |r| |x - f0|` at
    * `x`, plus the rounding in the evaluation. The same holds for `power`. `|D^+|` is bounded by the norm of the
    * inverse of the triangular factor, which is accurate to a quarter when the facet is not too flat; when it is,
    * nothing is `trusted`, and the caller decides exactly.
    */
  private class Pencil(f: Array[Int]):
    private val p0 = coordinates(f(0))
    private val normal = new Array[Double](d)
    private val z = new Array[Double](d)
    private var planeSlack = 0.0
    private var powerSlack = 0.0
    private var zNorm = 0.0
    private val g = 1.1 * (d + 6) * Roundoff
    val trusted: Boolean = solve()

    // Results of the last `at`.
    var plane, planeError, power, powerError = 0.0

    private def solve(): Boolean =
      val k = d - 1
      val edges = new Array[Array[Double]](k)
      val a = new Array[Array[Double]](k) // a(c): column c of D, then R above the diagonal
      val squares = new Array[Double](k)
      var total = 0.0
      var c = 0
      while c < k do
        val q = coordinates(f(c + 1))
        val e = new Array[Double](d)
        var sq = 0.0
        var r = 0
        while r < d do
          e(r) = q(r) - p0(r)
          sq += e(r) * e(r)
          r += 1
        edges(c) = e
        a(c) = e.clone()
        squares(c) = sq
        if !(sq > Tiny) then return false
        total += sq
        c += 1
      // Householder QR.
      val diagonal = new Array[Double](k)
      val reflectors = new Array[Array[Double]](k)
      val scales = new Array[Double](k)
      c = 0
      while c < k do
        val v = new Array[Double](d)
        var sq = 0.0
        var r = c
        while r < d do
          v(r) = a(c)(r)
          sq += v(r) * v(r)
          r += 1
        val alpha = if v(c) > 0 then -math.sqrt(sq) else math.sqrt(sq)
        val vv = 2 * (sq - alpha * v(c)) // |v - alpha e_c|^2
        v(c) -= alpha
        if !(vv > 0) then return false
        diagonal(c) = alpha
        reflectors(c) = v
        scales(c) = 2 / vv
        var other = c + 1
        while other < k do
          reflect(a(other), v, scales(c), c)
          other += 1
        c += 1
      // The Frobenius norm of the inverse of R, a column at a time.
      var inverse = 0.0
      val column = new Array[Double](k)
      c = 0
      while c < k do
        column(c) = 1 / diagonal(c)
        inverse += column(c) * column(c)
        var i = c - 1
        while i >= 0 do
          var s = 0.0
          var j = i + 1
          while j <= c do
            s += a(j)(i) * column(j)
            j += 1
          column(i) = -s / diagonal(i)
          inverse += column(i) * column(i)
          i -= 1
        c += 1
      inverse = math.sqrt(inverse)
      if !(inverse * math.sqrt(total) * 100 * d * d * Roundoff < 0.1) then return false
      // The normal is Q's last column; z = Q y with R^T y = |e_i|^2 / 2.
      normal(d - 1) = 1.0
      var i = 0
      while i < k do
        var s = squares(i) / 2
        var j = 0
        while j < i do
          s -= a(i)(j) * z(j)
          j += 1
        z(i) = s / diagonal(i)
        i += 1
      c = k - 1
      while c >= 0 do
        reflect(normal, reflectors(c), scales(c), c)
        reflect(z, reflectors(c), scales(c), c)
        c -= 1
      zNorm = math.sqrt(dot(z, z))
      var planeResidual, powerResidual = 0.0
      c = 0
      while c < k do
        val length = math.sqrt(squares(c))
        val r1 = math.abs(dot(normal, edges(c))) + g * length
        val r2 = math.abs(squares(c) - 2 * dot(z, edges(c))) + g * length * (length + 2 * zNorm)
        planeResidual += r1 * r1
        powerResidual += r2 * r2
        c += 1
      planeSlack = 1.25 * inverse * math.sqrt(planeResidual) + g
      powerSlack = 1.25 * inverse * math.sqrt(powerResidual)
      true

    private def reflect(x: Array[Double], v: Array[Double], scale: Double, from: Int): Unit =
      var s = 0.0
      var r = from
      while r < d do
        s += v(r) * x(r)
        r += 1
      s *= scale
      r = from
      while r < d do
        x(r) -= s * v(r)
        r += 1

    private def dot(x: Array[Double], y: Array[Double]): Double =
      var s = 0.0
      var r = 0
      while r < d do
        s += x(r) * y(r)
        r += 1
      s

    def at(x: Int): Unit =
      val p = coordinates(x)
      var o, m, sq = 0.0
      var r = 0
      while r < d do
        val v = p(r) - p0(r)
        o += normal(r) * v
        m += z(r) * v
        sq += v * v
        r += 1
      val length = math.sqrt(sq)
      plane = o
      power = sq - 2 * m
      // Below `Tiny` squares lose digits to underflow, which the bounds do not count.
      planeError = if sq > Tiny then 1.01 * planeSlack * length else Double.PositiveInfinity
      powerError =
        if sq > Tiny then 1.01 * (powerSlack + g * (length + 2 * zNorm)) * length else Double.PositiveInfinity

  // ---- one facet, exactly --------------------------------------------------------------------------------------------

  /** The pencil of spheres through the facet `f`, exactly: positive multiples of `plane` and `power`, integers, with
    * the side of the hyperplane on which `reference` lies made negative.
    */
  private class ExactPencil(f: Array[Int], reference: Int):
    private val p0 = integers(f(0))
    private val normal = new Array[BigInteger](d)
    private val z = new Array[BigInteger](d)
    private var scale = BigInteger.ONE
    // The coordinates that determine a point of the facet's hyperplane.
    private val pivots: Array[Int] =
      val rows = Array.tabulate(d - 1) { i =>
        val e = Array.tabulate(d)(r => integers(f(i + 1))(r).subtract(p0(r)))
        e :+ e.foldLeft(BigInteger.ZERO)((s, x) => s.add(x.multiply(x)))
      }
      val (columns, determinant) = eliminate(rows, d)
      val free = (0 until d).find(!columns.contains(_)).get
      normal(free) = determinant.negate
      z(free) = BigInteger.ZERO
      val negative = determinant.signum < 0
      for i <- columns.indices do
        normal(columns(i)) = rows(i)(free)
        z(columns(i)) = if negative then rows(i)(d).negate else rows(i)(d)
      scale = determinant.abs
      columns
    if plane(reference).signum > 0 then for r <- 0 until d do normal(r) = normal(r).negate

    def plane(x: Int): BigInteger =
      val p = integers(x)
      var s = BigInteger.ZERO
      for r <- 0 until d do s = s.add(normal(r).multiply(p(r).subtract(p0(r))))
      s

    def power(x: Int): BigInteger =
      val p = integers(x)
      var s = BigInteger.ZERO
      for r <- 0 until d do
        val v = p(r).subtract(p0(r))
        s = s.add(v.multiply(scale.multiply(v).subtract(z(r))))
      s

    /** Whether `p` is strictly inside the sphere through the facet and `q`, where `planeQ` is positive: the sign of
      * `power(p) plane(q) - power(q) plane(p)`, and for cospherical points of its perturbation. For `planeP` positive
      * too: whether the sphere through `p` is met before the sphere through `q`.
      */
    def before(
      p: Int,
      planeP: BigInteger,
      powerP: BigInteger,
      q: Int,
      planeQ: BigInteger,
      powerQ: BigInteger
    ): Boolean =
      val left = powerP.multiply(planeQ).compareTo(powerQ.multiply(planeP))
      if left != 0 then left < 0 else tieCoefficient(p, planeP, q, planeQ) < 0

    // The expression of `before` is a positive multiple of `sum c(r) h(r)` over the facet, `p` and `q`, where `h(r)` is
    // the squared norm of `r` and `c` the affine dependency (`sum c(r) r = 0`, `sum c(r) = 0`) with `c(p) = plane(q)`. The
    // perturbation adds `e(r)` to `h(r)`, so the largest index with a non-zero coefficient decides.
    private def tieCoefficient(p: Int, planeP: BigInteger, q: Int, planeQ: BigInteger): Int =
      val last = f.max
      if p > q && p > last then planeQ.signum
      else if q > p && q > last && planeP.signum != 0 then -planeP.signum
      else
        // c(q) = -plane(p), and the facet's coefficients solve sum c(f_i) e_i = plane(p)(q - f0) - plane(q)(p - f0).
        val rows = Array.tabulate(d - 1) { i =>
          val r = pivots(i)
          val target = planeP
            .multiply(integers(q)(r).subtract(p0(r)))
            .subtract(planeQ.multiply(integers(p)(r).subtract(p0(r))))
          Array.tabulate(d)(j => if j < d - 1 then integers(f(j + 1))(r).subtract(p0(r)) else target)
        }
        val (columns, determinant) = eliminate(rows, d - 1)
        val side = determinant.signum
        val coefficients = new Array[BigInteger](d) // of the facet's vertices, times |determinant|
        var sum = planeQ.subtract(planeP).multiply(determinant.abs)
        for i <- columns.indices do
          val c = if side < 0 then rows(i)(d - 1).negate else rows(i)(d - 1)
          coefficients(columns(i) + 1) = c
          sum = sum.add(c)
        coefficients(0) = sum.negate
        val signs = f.indices.map(i => f(i) -> coefficients(i).signum) :+ (p -> planeQ.signum) :+ (q -> -planeP.signum)
        signs.filter(_._2 != 0).maxBy(_._1)._2

  // ---- the walk ------------------------------------------------------------------------------------------------------

  // The answer for a facet: the vertex of the cell beyond it (-1 on the hull), and whether it took exact arithmetic.
  private class Beyond(val vertex: Int, val exact: Boolean)

  /** The point that spans, with the facet `f`, the cell on the other side from `apex`. It depends on the points alone,
    * so several facets can be decided at the same time.
    */
  private def beyond(f: Array[Int], apex: Int): Beyond =
    val pencil = Pencil(f)
    var side = 0.0
    if pencil.trusted then
      pencil.at(apex)
      if pencil.plane > pencil.planeError then side = -1.0
      else if pencil.plane < -pencil.planeError then side = 1.0
    if side == 0.0 then Beyond(exactlyBeyond(f, apex, sites.filter(q => q != apex && !f.contains(q))), true)
    else
      // For each point the smallest value its position on the pencil can have, and the smallest of the largest values
      // among the points certainly beyond the facet: whatever can be below that is a candidate.
      val low = new Array[Double](sites.length)
      var best = -1
      var bestHigh = Double.PositiveInfinity
      var i = 0
      while i < sites.length do
        val q = sites(i)
        if q == apex || f.contains(q) then low(i) = Double.PositiveInfinity
        else
          pencil.at(q)
          val plane = side * pencil.plane
          if plane < -pencil.planeError then low(i) = Double.PositiveInfinity
          else
            val planeLow = plane - pencil.planeError
            val planeHigh = plane + pencil.planeError
            val powerLow = pencil.power - pencil.powerError
            val powerHigh = pencil.power + pencil.powerError
            low(i) =
              if powerLow >= 0 then powerLow / planeHigh * Below
              else if planeLow > 0 then powerLow / planeLow * Above
              else Double.NegativeInfinity
            if planeLow > 0 then
              val high = if powerHigh >= 0 then powerHigh / planeLow * Above else powerHigh / planeHigh * Below
              if high < bestHigh then
                bestHigh = high
                best = q
        i += 1
      val candidates = Array.newBuilder[Int]
      var count = 0
      i = 0
      while i < sites.length do
        // Written so that a NaN is a candidate. (Two infinities, a point not beyond the facet and no point certainly
        // beyond it, are told apart by the first test.)
        if low(i) != Double.PositiveInfinity && !(low(i) > bestHigh) then
          candidates += sites(i)
          count += 1
        i += 1
      if count == 0 then Beyond(-1, false)
      else if count == 1 && best >= 0 then Beyond(best, false)
      else Beyond(exactlyBeyond(f, apex, candidates.result()), true)

  private def exactlyBeyond(f: Array[Int], apex: Int, candidates: Array[Int]): Int =
    val pencil = ExactPencil(f, apex)
    var best = -1
    var bestPlane, bestPower = BigInteger.ZERO
    var bestRatio = Double.NaN
    for q <- candidates do
      val plane = pencil.plane(q)
      if plane.signum > 0 then
        val power = pencil.power(q)
        // The quotients of the rounded integers settle all but the closest comparisons. An integer too large for a
        // double makes its quotient NaN, which settles nothing.
        val (powerRounded, planeRounded) = (power.doubleValue, plane.doubleValue)
        val ratio =
          if planeRounded.isInfinite || powerRounded.isInfinite then Double.NaN else powerRounded / planeRounded
        val gap = 8 * Roundoff * (math.abs(ratio) + math.abs(bestRatio))
        val earlier =
          if best < 0 || ratio < bestRatio - gap then true
          else if ratio > bestRatio + gap then false
          else pencil.before(q, plane, power, best, bestPlane, bestPower)
        if earlier then
          best = q
          bestPlane = plane
          bestPower = power
          bestRatio = ratio
    best

  /** `d + 1` affinely independent sites, each as far as possible from the span of those before it. */
  private def independentSites(): Array[Int] =
    val chosen = collection.mutable.ArrayBuffer(sites(0))
    val residual = sites.map(q => Array.tabulate(d)(r => coordinates(q)(r) - coordinates(sites(0))(r)))
    def size(v: Array[Double]): Double = v.iterator.map(x => x * x).sum
    while chosen.size < width do
      val far = residual.indices.maxBy(i => if chosen.contains(sites(i)) then -1.0 else size(residual(i)))
      val length = math.sqrt(size(residual(far)))
      val unit = residual(far).map(_ / length)
      chosen += sites(far)
      residual.foreach { v =>
        var s = 0.0
        for r <- 0 until d do s += v(r) * unit(r)
        for r <- 0 until d do v(r) -= s * unit(r)
      }
    chosen.toArray

  /** The cell that contains a random point: start from any simplex, and while a site lies inside its circumsphere, put
    * that site in the place of the vertex that keeps the random point inside. Each exchange lowers the simplex, lifted
    * to the paraboloid, above the random point, so no simplex comes back and the last one is a Delaunay cell.
    */
  private def firstCell(): Array[Int] =
    val rng = new scala.util.Random(seed)
    val cell = independentSites()
    def edges(q: Array[BigInteger]*): Array[Array[BigInteger]] =
      val base = integers(cell(0))
      Array.tabulate(d) { r =>
        Array.tabulate(d)(i => integers(cell(i + 1))(r).subtract(base(r))) ++ q.map(_(r))
      }
    require(
      sites.length >= width && eliminate(edges(), d)._1.length == d,
      "HelixTriangulation: the points do not span their coordinate space; use HelixDelaunay, which projects them first."
    )
    // The target is `target / weight`, strictly inside the cell.
    var target = Array.empty[BigInteger]
    var weight = BigInteger.ONE
    def aim(): Unit =
      val weights = cell.map(_ => BigInteger.valueOf(rng.between(1L << 20, 1L << 21)))
      weight = weights.reduce(_.add(_))
      target = Array.tabulate(d)(r => cell.indices.map(i => weights(i).multiply(integers(cell(i))(r))).reduce(_.add(_)))
    aim()
    var inside = siteInside(cell)
    while inside >= 0 do
      val base = integers(cell(0))
      val rows = edges(
        Array.tabulate(d)(r => target(r).subtract(weight.multiply(base(r)))),
        Array.tabulate(d)(r => integers(inside)(r).subtract(base(r)))
      )
      val (columns, determinant) = eliminate(rows, d)
      // Barycentric coordinates of the target and of the new site, each up to a positive factor of its own.
      val ofTarget, ofSite = new Array[BigInteger](width)
      ofTarget(0) = weight.multiply(determinant.abs)
      ofSite(0) = determinant.abs
      for i <- columns.indices do
        def signed(x: BigInteger) = if determinant.signum < 0 then x.negate else x
        ofTarget(columns(i) + 1) = signed(rows(i)(d))
        ofSite(columns(i) + 1) = signed(rows(i)(d + 1))
        ofTarget(0) = ofTarget(0).subtract(ofTarget(columns(i) + 1))
        ofSite(0) = ofSite(0).subtract(ofSite(columns(i) + 1))
      def compare(i: Int, j: Int): Int =
        ofTarget(i).multiply(ofSite(j)).compareTo(ofTarget(j).multiply(ofSite(i)))
      val leaving = cell.indices.filter(ofSite(_).signum > 0)
      val out = leaving.reduce((i, j) => if compare(j, i) < 0 then j else i)
      if leaving.exists(i => i != out && compare(i, out) == 0) then aim() // it would be on a face of the new cell
      else
        cell(out) = inside
        inside = siteInside(cell)
    cell.sorted

  /** A site inside the circumsphere of `cell`, the one deepest below the lifted cell if floating point can tell; -1 if
    * there is none.
    */
  private def siteInside(cell: Array[Int]): Int =
    val apex = cell(0)
    val f = cell.tail
    val pencil = Pencil(f)
    val unsure = collection.mutable.ArrayBuffer.empty[Int]
    var found = -1
    var side = 0.0
    if pencil.trusted then
      pencil.at(apex)
      if pencil.plane > pencil.planeError then side = 1.0
      else if pencil.plane < -pencil.planeError then side = -1.0
    if side == 0.0 then unsure ++= sites.filterNot(cell.contains)
    else
      val apexPlane = side * pencil.plane
      val (apexPlaneError, apexPower, apexPowerError) = (pencil.planeError, pencil.power, pencil.powerError)
      var deepest = 0.0
      for q <- sites if !cell.contains(q) do
        pencil.at(q)
        val plane = side * pencil.plane
        val value = pencil.power * apexPlane - apexPower * plane
        val error = 1.01 * (pencil.powerError * (apexPlane + apexPlaneError) + math.abs(pencil.power) * apexPlaneError +
          apexPowerError * (math.abs(plane) + pencil.planeError) + math.abs(apexPower) * pencil.planeError) +
          4 * Roundoff * (math.abs(pencil.power) * apexPlane + math.abs(apexPower * plane))
        if value < -error then
          if value < deepest then
            deepest = value
            found = q
        else if !(value > error) then unsure += q
    if found >= 0 || unsure.isEmpty then found
    else
      // The reference side of an ExactPencil is negative, so its planes are negated here.
      val exact = ExactPencil(f, apex)
      val apexPlane = exact.plane(apex).negate
      val apexPower = exact.power(apex)
      unsure
        .find(q => exact.before(q, exact.plane(q).negate, exact.power(q), apex, apexPlane, apexPower))
        .getOrElse(-1)

  private def walk(): Unit =
    val facets = FaceTable(d, math.max(8 * n, 16))
    // For each facet, the vertex opposite it in its first cell, and how many cells it is in.
    var opposite = new Array[Int](64)
    var cofaces = new Array[Byte](64)
    val face = new Array[Int](d)
    def addCell(vertices: Array[Int]): Unit =
      if !cells.add(vertices)._2 then inconsistent(vertices)
      var drop = 0
      while drop < width do
        System.arraycopy(vertices, 0, face, 0, drop)
        System.arraycopy(vertices, drop + 1, face, drop, d - drop)
        val (row, fresh) = facets.add(face)
        if row == opposite.length then
          opposite = java.util.Arrays.copyOf(opposite, 2 * row)
          cofaces = java.util.Arrays.copyOf(cofaces, 2 * row)
        if fresh then opposite(row) = vertices(drop)
        cofaces(row) = (cofaces(row) + 1).toByte
        if cofaces(row) > 2 then inconsistent(vertices)
        drop += 1
    addCell(firstCell())
    // A facet's answer does not depend on the walk, so the next few open facets are decided at the same time; the walk
    // takes them in order, and one that has got its second cell in the meantime was decided for nothing. A batch only
    // when a facet costs more than handing it to another thread.
    val batchSize = if Parallel.threads > 1 && n.toLong * d >= 500 then Parallel.threads * 8 else 1
    val batch = new Array[Int](batchSize)
    val answers = new Array[Beyond](batchSize)
    var next = 0
    while next < facets.size do
      var count = 0
      while count < batchSize && next < facets.size do
        if cofaces(next) == 1 then
          batch(count) = next
          count += 1
        next += 1
      def decide(i: Int): Unit =
        answers(i) = beyond(Array.tabulate(d)(facets.vertex(batch(i), _)), opposite(batch(i)))
      if count == 1 then decide(0)
      else
        Parallel.ranges(count, 1) { (from, until) =>
          for i <- from until until do decide(i)
        }
      var i = 0
      while i < count do
        if cofaces(batch(i)) == 1 then
          val answer = answers(i)
          if answer.exact then _exactFacets += 1
          if answer.vertex >= 0 then
            val vertices = new Array[Int](width)
            for j <- 0 until d do vertices(j) = facets.vertex(batch(i), j)
            vertices(d) = answer.vertex
            java.util.Arrays.sort(vertices)
            addCell(vertices)
        i += 1

  private def inconsistent(vertices: Array[Int]): Nothing =
    throw new IllegalStateException(
      s"HelixTriangulation: the cell ${vertices.mkString(",")} does not fit the cells found before it. This is a bug, " +
        "not an input error: please report it with the point cloud."
    )

  if n > 0 then
    require(
      coordinates.forall(p => p.length == d && p.forall(_.isFinite)),
      s"HelixTriangulation: every point needs $d finite coordinates"
    )
    if d == 0 then cells.add(Array(0)) else walk()

object HelixTriangulation:
  private val Roundoff = math.ulp(1.0) / 2
  // Factors that move a quotient outwards by more than the rounding in it and in the ends of its interval.
  private val Above = 1 + 8 * Roundoff
  private val Below = 1 - 8 * Roundoff
  private val Tiny = 1e-280
