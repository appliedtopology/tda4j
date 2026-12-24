package org.appliedtopology.tda4j

import collection.mutable

/** An absolute numerical tolerance of the triangulation's geometric tests (near-zero singular values and circumsphere
  * margins), in the units of the coordinates. The triangulations ([[HelixDelaunay]], [[BowyerWatsonDelaunay]]) take an
  * [[EpsilonFactor]] instead and derive this from the extent of their points, so that a barcode does not depend on the
  * units of the data.
  */
final case class Epsilon(epsilon: Double)

/** The tolerance of the triangulation's geometric tests as a fraction of the extent of the point set (its largest
  * coordinate range), so the same cloud in metres or in micrometres gives the same complex. `EpsilonFactor(1e-5)` is
  * the default, found without an import; pass a `given EpsilonFactor` to change it. The tolerance is `factor * extent`
  * (an extent of 0, a single point, counts as 1).
  */
final case class EpsilonFactor(factor: Double):
  require(factor > 0.0 && factor.isFinite, s"EpsilonFactor must be a positive number, got $factor")

  /** The absolute [[Epsilon]] for `points`. */
  def forPoints(points: Array[Array[Double]]): Epsilon =
    var extent = 0.0
    if points.nonEmpty then
      var k = 0
      while k < points.head.length do
        var lo = Double.PositiveInfinity
        var hi = Double.NegativeInfinity
        for p <- points do
          lo = math.min(lo, p(k))
          hi = math.max(hi, p(k))
        extent = math.max(extent, hi - lo)
        k += 1
    Epsilon(factor * (if extent > 0.0 && extent.isFinite then extent else 1.0))

object EpsilonFactor:
  given default: EpsilonFactor = EpsilonFactor(1e-5)

/** Which alpha-complex construction `AlphaShapes(points, backend)` uses: `BowyerWatson` (incremental Delaunay with
  * exact predicates, points spanning at most 4 dimensions), `Helix` (Delaunay by the Helix algorithm, any dimension),
  * `DQP` (dual quadratic programs, any dimension, built only up to a radius), or `Default` (whichever the library
  * expects to be fastest: see `AlphaShapes.apply`).
  */
enum AlphaBackend:
  case Default, Helix, DQP, BowyerWatson

object AlphaBackend:
  /** The facade's string spelling (`"default"`, `"helix"`, `"dqp"`, `"bowyer-watson"`, any case). */
  def parse(name: String): AlphaBackend = name.toLowerCase match
    case "default"                               => Default
    case "helix"                                 => Helix
    case "dqp"                                   => DQP
    case "bowyer-watson" | "bowyerwatson" | "bw" => BowyerWatson
    case other                                   =>
      throw IllegalArgumentException(
        s"Unknown alpha complex backend: '$other' (expected default, bowyer-watson, helix or DQP)"
      )

abstract class AlphaShapes extends LevelwiseSimplexStream[Int, Double]() with DoubleFiltration[Simplex[Int]]():
  val metricSpace: FiniteMetricSpace[Int]

/** Alpha complexes of point clouds: `AlphaShapes(points)`, or `Persistence(points, complex = AlphaShapes)`.
  *
  * The barcode is the Čech complex's ([[Cech]]) up to rounding: compare the two with a tolerance (a relative `1e-9`,
  * say), never with `==`.
  *
  * '''Points on a common sphere''' (or circle, or a grid) have many Delaunay triangulations. `BowyerWatson` and `Helix`
  * build one of them, chosen by one rule for the whole point set, and the barcode does not depend on the choice. `DQP`
  * keeps the simplices that all the points of such a sphere span; there the cells' radii can differ by rounding, which
  * leaves very short bars, and `diagram.longerThan(1e-6)`, for a sphere of radius about 1, removes them.
  */
object AlphaShapes extends PointCloudComplex:
  /** The alpha complex up to the alpha value `maxFiltrationValue`. Without one, up to the points' minimum enclosing
    * radius (see [[upToEnclosingRadius]]).
    */
  def fromPoints(points: PointCloud, maxDimension: Int, maxFiltrationValue: Option[Double]) =
    Truncated(upToEnclosingRadius(points, maxRadius = maxFiltrationValue, maxDimension = maxDimension), maxDimension)

  /** [[apply]], except that without a `maxRadius` the complex is cut at the points' minimum enclosing radius
    * (`FiniteMetricSpace.minimumEnclosingRadius`) rather than left whole: past it the union of balls is contractible,
    * so the barcode is the same, and the simplices of large circumradius that a triangulation has along its hull are
    * never built. This is what `Persistence(points, complex = AlphaShapes)` runs on.
    *
    * `AlphaBackend.Default` picks the backend by the degree cap instead of the radius, which here leaves every point in
    * every neighbourhood: DQP when `maxDimension` is given and low in high ambient dimension
    * ([[prefersDQPAtEnclosingRadius]]), else the triangulation `apply` builds without a radius.
    */
  def upToEnclosingRadius(
    points: PointCloud,
    backend: AlphaBackend = AlphaBackend.Default,
    requireValidTriangulation: Boolean = false,
    maxRadius: Optional[Double] = Optional.empty,
    maxDimension: Optional[Int] = Optional.empty
  )(using factor: EpsilonFactor): AlphaShapes =
    if maxRadius.toOption.isDefined || points.size == 0 then
      apply(points, backend, requireValidTriangulation, maxRadius, maxDimension)
    else
      val chosen =
        if backend != AlphaBackend.Default then backend
        else if !requireValidTriangulation && prefersDQPAtEnclosingRadius(points, maxDimension) then AlphaBackend.DQP
        else triangulation(points)
      apply(points, chosen, requireValidTriangulation, points.metricSpace.minimumEnclosingRadius, maxDimension)

  /** The alpha complex of `points`, built by `backend` (see [[AlphaBackend]]).
    *
    *   - `BowyerWatson` triangulates the whole point set (Delaunay, exact predicates: valid on grids and other
    *     degenerate input, and the same whatever the point order) and reads the alpha values off the triangulation.
    *     Points spanning at most 4 dimensions only; the fastest in 2-D and 3-D by far.
    *   - `Helix` triangulates the whole point set too, in any dimension, with exact comparisons: just as valid, and up
    *     to 4 dimensions the same triangulation.
    *   - `DQP` decides each simplex on its own, dimension by dimension, among points within `2 maxRadius` of each
    *     other: it never builds the whole triangulation, so a small `maxRadius` (or a low `maxDimension` in high
    *     ambient dimension) makes it much cheaper, while without a radius it is far slower than a triangulation.
    *   - `Default` picks: without a `maxRadius`, BowyerWatson for points in at most 4 dimensions and Helix above; with
    *     one, DQP instead when it is expected to be faster for this radius, from the average number of points within
    *     `2 maxRadius` of a point (`AlphaShapes.prefersDQP`). ([[upToEnclosingRadius]], which the verb runs on, picks
    *     DQP without a radius when the degree cap is low in high dimension.)
    *
    * In general position every backend gives the same complex: the simplices whose alpha value (radius) is at most
    * `maxRadius`, with the same values. On cospherical points DQP keeps the higher-dimensional simplex they span where
    * BowyerWatson and Helix triangulate it; the barcode is the same, up to bars of rounding-error length with DQP (see
    * [[AlphaShapes]]).
    *
    * @param maxRadius
    *   keep only simplices with alpha value (radius) at most this. Default: no limit.
    * @param maxDimension
    *   the highest homological degree needed: `DQP` builds simplices up to dimension `maxDimension + 1` only. Default:
    *   all dimensions. (BowyerWatson and Helix always build every dimension; truncate the stream with [[Truncated]].)
    * @param requireValidTriangulation
    *   has no effect with a triangulating backend, whose triangulation is always valid; not accepted with `DQP`.
    */
  def apply(
    points: PointCloud,
    backend: AlphaBackend = AlphaBackend.Default,
    requireValidTriangulation: Boolean = false,
    maxRadius: Optional[Double] = Optional.empty,
    maxDimension: Optional[Int] = Optional.empty
  )(using
    factor: EpsilonFactor
  ): AlphaShapes =
    val radius = maxRadius.toOption.filter(_.isFinite)
    backend match
      case AlphaBackend.Default =>
        val chosen =
          if points.size > 0 && radius.exists(r => !requireValidTriangulation && prefersDQP(points, r))
          then AlphaBackend.DQP
          else triangulation(points)
        apply(points, chosen, requireValidTriangulation, maxRadius, maxDimension)
      case AlphaBackend.Helix =>
        val helix = HelixDelaunay(points.points, requireValidTriangulation = requireValidTriangulation)
        radius.fold[AlphaShapes](helix)(r => RadiusLimitedAlphaShapes(helix, r))
      case AlphaBackend.BowyerWatson =>
        val delaunay = BowyerWatsonDelaunay(points.points)
        radius.fold[AlphaShapes](delaunay)(r => RadiusLimitedAlphaShapes(delaunay, r))
      case AlphaBackend.DQP =>
        require(
          !requireValidTriangulation,
          "requireValidTriangulation=true is not valid for backend = AlphaBackend.DQP: AlphaShapeDQP has no facet-" +
            "multiplicity precondition to repair (FastAlphaHomologyEngine takes a Delaunay triangulation and never " +
            "consumes AlphaShapeDQP's output) -- this option would be a silent no-op there."
        )
        val ambient = points.points.headOption.map(_.length).getOrElse(0)
        // The streams never read the witness map; not keeping it saves a row of doubles a simplex.
        val noWitnesses = AlphaDQPSettings(keepWitnesses = false)
        val topDimension = maxDimension.toOption.fold(ambient)(k => math.min(ambient, k + 1))
        radius match
          case None =>
            if topDimension == ambient then AlphaShapeDQP(points.points, AlphaDQPSettings(keepWitnesses = false))
            else
              AlphaComplexDQPStream(
                points.points,
                AlphaComplexDQP.euclidean(points.points, Double.PositiveInfinity, topDimension, noWitnesses)
              )
          case Some(r) =>
            AlphaComplexDQPStream(points.points, AlphaComplexDQP.euclidean(points.points, r, topDimension, noWitnesses))

  /** The backend that triangulates all the points: BowyerWatson up to 4 dimensions, Helix above. */
  def triangulation(points: PointCloud): AlphaBackend =
    if points.points.headOption.forall(_.length <= 4) then AlphaBackend.BowyerWatson else AlphaBackend.Helix

  /** The lowest ambient dimension in which [[prefersDQPAtEnclosingRadius]] says DQP. */
  val dqpMinAmbientDimension: Int = 8

  /** Whether `DQP` is expected to build the alpha complex up to the enclosing radius, and homological degree
    * `maxDimension`, faster than a triangulation (`Helix` above 4 dimensions) builds the whole one: in at least
    * [[dqpMinAmbientDimension]] dimensions, and with `maxDimension` at most 2 below the ambient dimension (the top
    * degree `d - 1` stays on the triangulation: DQP's memory is 1.5 to 2.5 times Helix's there from 10 dimensions). DQP
    * builds only the candidates up to dimension `maxDimension + 1`, a triangulation every dimension: at 40 points with
    * `maxDimension = 4` DQP was 3 times faster in 8 dimensions, 8 times in 10 and 28 times in 12 (with a fifth of the
    * memory), and the only backend to finish in 15; at 5 dimensions it was slightly slower and at 6 a tie. Measured for
    * 40 and 60 uniform points, `maxDimension` 4 and `d - 1`; the caps in between are interpolated.
    */
  def prefersDQPAtEnclosingRadius(points: PointCloud, maxDimension: Optional[Int]): Boolean =
    val ambient = points.points.headOption.map(_.length).getOrElse(0)
    ambient >= dqpMinAmbientDimension && maxDimension.toOption.exists(_ <= ambient - 2)

  /** Whether `DQP` is expected to build the alpha complex truncated at radius `r` faster than a triangulation
    * (`BowyerWatson` up to 4 dimensions, `Helix` above) builds the whole one. DQP's cost grows with the number of
    * points within `2r` of each point (its neighbour graph); a triangulation's with the point count and the ambient
    * dimension. The thresholds are measured: the largest average neighbour count at which DQP was still faster, by
    * point count and ambient dimension.
    */
  def prefersDQP(points: PointCloud, r: Double): Boolean =
    val pts = points.points
    val n = pts.length
    val d = pts.head.length
    // DQP's cost is a sum over points of k_i^1.6, so the sampled k_i^1.6 are averaged, not k_i: on clustered data the
    // mean of k would understate it.
    meanNeighbourCost(pts, 2 * r) <= math.pow(dqpNeighbourThreshold(n, d), 1.6)

  /** The average of `k^1.6` over up to 64 evenly spaced sample points, `k` a point's number of other points within
    * `distance`.
    */
  def meanNeighbourCost(pts: Array[Array[Double]], distance: Double): Double =
    val n = pts.length
    val samples = math.min(n, 64)
    val limit = distance * distance
    var total = 0.0
    for s <- 0 until samples do
      val i = (s.toLong * n / samples).toInt
      var count = 0
      var j = 0
      while j < n do
        if j != i then
          var sq = 0.0
          var a = 0
          while a < pts(i).length do
            val diff = pts(i)(a) - pts(j)(a)
            sq += diff * diff
            a += 1
          if sq <= limit then count += 1
        j += 1
      total += math.pow(count, 1.6)
    total / samples

  /** The average neighbour count (within `2r`) up to which DQP is expected to be faster than the triangulation
    * `Default` would use, for `n` points in ambient dimension `d`. Per point, DQP took about `c_d k^1.6` ms (`c_d =
    * 0.004 * 2.35^(d-2)`, the constant from 1000-point clouds, the more expensive ones); BowyerWatson about
    * `b_d (n/1000)^0.2` ms, `b_d` = 0.03, 0.1, 1.1 for `d` = 2..4; Helix in 5-D about `150 (n/1000)^0.4` ms (uniform
    * clouds of 1000-10000 points, this library's own measurements). In dimension 6 and up Helix's triangulation grows
    * so fast that DQP is preferred whenever a radius is given.
    */
  def dqpNeighbourThreshold(n: Int, d: Int): Double =
    val growth = n / 1000.0
    val triangulationPerPoint = math.max(d, 2) match
      case 2 => 0.03 * math.pow(growth, 0.2)
      case 3 => 0.1 * math.pow(growth, 0.2)
      case 4 => 1.1 * math.pow(growth, 0.2)
      case 5 => 150.0 * math.pow(growth, 0.4)
      case _ => Double.PositiveInfinity
    val dqpConstant = 0.004 * math.pow(2.35, math.max(d, 2) - 2)
    math.pow(triangulationPerPoint / dqpConstant, 1 / 1.6)

  // utilities for Delaunay computations
  type Point = DenseVector
  object Point:
    def apply(coords: Array[Double]): Point = DenseVector.fromArray(coords)

import AlphaShapes.Point

/** The hyperplane `{ x : normal . x = offset }`; its "light" side is where `normal . x >= offset`. */
case class Hyperplane(normal: Point, offset: Double):
  def isLight(point: Point): Boolean = normal.dot(point) >= offset

  /** The signed distance of `point` from the plane (positive on the light side) when `normal` has length 1. */
  def dist(point: Point): Double = normal.dot(point) - offset

  /** The same plane with light and dark sides exchanged. */
  def reverse: Hyperplane = Hyperplane(-normal, -offset)

object Hyperplane:
  /** The hyperplane through `pointSet` (at least as many points as the dimension, spanning a hyperplane): its normal is
    * the unit vector orthogonal to the points' differences from the first. Which of the two unit normals is returned is
    * fixed (the first coordinate of absolute value at least `0.5 / sqrt(dimension)` is positive), so that the plane
    * does not depend on the order of the points or on the decomposition that found it; callers that need a particular
    * side `reverse` it.
    */
  def from(pointSet: Seq[Point])(using epsilon: Epsilon): Hyperplane =
    assert(pointSet.size >= pointSet.head.size)
    val points = pointSet.map(p => p - pointSet.head)
    // now we need to find a basis of orthogonal complement to the space spanned by these
    val A = DenseMatrix(points.toSeq.map(_.toArray).toArray)
    val svdA = A.transpose.svd
    val nullSV = svdA.singularValues.zipWithIndex.filter(_._1.abs < epsilon.epsilon)
    val found =
      nullSV.map((s, i) => svdA.u.column(i)).head // should leave out head if we want higher codimensions
    // A unit vector has a coordinate of absolute value at least 1 / sqrt(dimension), so one is found.
    val threshold = 0.5 / math.sqrt(found.size.toDouble)
    val n =
      if (0 until found.size).find(i => math.abs(found(i)) >= threshold).exists(found(_) < 0.0) then -found else found
    val offset = n.dot(pointSet.head)
    Hyperplane(n, offset)

case class Hypersphere(center: Point, radius: Double)(using epsilon: Epsilon):
  def contains(point: Point): Boolean = (point - center).norm < radius - epsilon.epsilon

  def onSphere(point: Point): Boolean = math.abs((point - center).norm - radius) < epsilon.epsilon

object Hypersphere:
  def apply(pointSet: Seq[Point])(using epsilon: Epsilon): Hypersphere =
    val vvs = for
      v1 <- pointSet.indices
      v2 <- pointSet.indices
      if v1 < v2
    yield (pointSet(v1) - pointSet(v2), math.pow(pointSet(v1).norm, 2) - math.pow(pointSet(v2).norm, 2))
    val V = DenseMatrix(vvs.map(_._1.toArray).toArray)
    val b = DenseVector.fromArray(vvs.map(_._2).toArray) * 0.5
    val c = V.svd.solve(b)
    new Hypersphere(c, c.distance(pointSet.head))

case class DelaunaySimplex(simplex: Simplex[Int], circumsphere: Hypersphere)

/** Rank of `matrix`'s own row space, at THIS codebase's own `epsilon` tolerance -- not the decomposition's own `rank`,
  * whose internal tolerance (machine-epsilon-scale, relative to the matrix's own norm) is far tighter than
  * `epsilon.epsilon` (typically `1e-5`) and so treats near-but-not-exactly-degenerate input (e.g. points jittered at
  * the `1e-7` scale) as full rank when every OTHER degeneracy check in this file -- `Hyperplane. from`'s own `nullSV`
  * filter included -- would already call that same input degenerate. Used everywhere this file needs "how many
  * affinely-independent directions does this set of points actually span," so all of them agree on where the line is.
  */
// File-private: a public top-level def would join every user's `import org.appliedtopology.tda4j.*`.
private def rankAtEpsilon(matrix: DenseMatrix)(using epsilon: Epsilon): Int =
  matrix.svd.singularValues.count(_.abs > epsilon.epsilon)

/** An alpha complex read off a Delaunay triangulation of `points`: the faces of the top-dimensional simplices, with
  * alpha values computed top-down (see `valueOf`). A subclass supplies the triangulation (`topSimplices`, distinct) and
  * the value of each top simplex (`topValue`, its circumradius); [[HelixDelaunay]] is one. [[FastAlphaHomologyEngine]]
  * works on any of them.
  */
abstract class DelaunayAlphaShapes(using epsilon: Epsilon) extends AlphaShapes with FlatLayerStream:
  /** The dimension of the triangulation (of the points' affine span). */
  def ambientDimension: Int

  /** The points, in the coordinates the triangulation was built in. */
  def points: Seq[Point]

  /** The top-dimensional simplices, each once. */
  protected def topSimplices: Iterable[Simplex[Int]]

  /** The alpha value of a top-dimensional simplex. */
  protected def topValue(s: Simplex[Int]): Double

  /** Points that coincide exactly with another one (the key), which is the one in the triangulation. Each becomes a
    * vertex joined to it by an edge of value 0, so every input point is in the complex and none adds an `H_0` class.
    */
  protected def duplicates: Map[Int, Int] = Map.empty

  // Every simplex once, per dimension, with its alpha value: flat arrays (a face table per dimension, faces found from
  // their immediate cofaces). The `Simplex` objects of a dimension are made when that dimension is asked for
  // (`simplicesOfDimension`) and a value is looked up in the tables, so a run that reads the first few dimensions
  // (the verb cuts the stream at `maxDimension + 1`) never pays for the millions of faces above them.
  private lazy val built: (Array[DelaunayAlphaShapes.FaceTable], Array[Array[Double]]) =
    val coords = points.map(_.toArray).toArray
    val top = ambientDimension
    val tops = topSimplices.toArray
    // Level `top`: the (top + 1)-subsets of the top simplices (the top simplices themselves when they have that size).
    val levels = new Array[DelaunayAlphaShapes.FaceTable](top + 1)
    val values = new Array[Array[Double]](top + 1)
    levels(top) = DelaunayAlphaShapes.FaceTable(top + 1, tops.length)
    val topIndex = mutable.ArrayBuffer.empty[(Int, Simplex[Int])]
    tops.foreach { t =>
      val vs = t.toArray
      if vs.length == top + 1 then
        val (i, fresh) = levels(top).add(vs)
        if fresh then topIndex += ((i, t))
      else
        vs.combinations(top + 1).foreach { c =>
          val (i, fresh) = levels(top).add(c)
          if fresh then topIndex += ((i, Simplex.from(c.toSeq)))
        }
    }
    values(top) = new Array[Double](levels(top).size)
    val topRows = topIndex.toArray
    // The values are independent of each other (`topValue` reads tables made before this point).
    Parallel.ranges(topRows.length, DelaunayAlphaShapes.ParallelGrain) { (from, until) =>
      var t = from
      while t < until do
        values(top)(topRows(t)._1) = topValue(topRows(t)._2)
        t += 1
    }
    // Each lower level: its faces with the cofaces' values and the Gabriel test against their opposite vertices.
    for k <- (top - 1) to 0 by -1 do
      val upper = levels(k + 1)
      // The faces of dimension `k` with `pf(p)` the row of pair `p` = (coface row `p / (k + 2)`, its vertex `p % (k + 2)`
      // dropped); the vertex dropped is the coface's one opposite the face.
      val (faces, pf) = DelaunayAlphaShapes.FaceTable.facesOf(upper)
      val cofaceWidth = k + 2
      val m = faces.size
      val vals = new Array[Double](m)
      if k == 0 then java.util.Arrays.fill(vals, 0.0)
      else
        val dim = coords.head.length
        val center = new Array[Double](m * dim)
        val radius = new Array[Double](m)
        Parallel.ranges(m, DelaunayAlphaShapes.ParallelGrain) { (from, until) =>
          val vs = new Array[Int](k + 1)
          var f = from
          while f < until do
            for i <- 0 to k do vs(i) = faces.vertex(f, i)
            radius(f) = DelaunayAlphaShapes.circumsphere(coords, vs, center, f * dim)
            f += 1
        }
        // The pairs grouped by face (a counting sort), so that the faces can be judged independently of each other.
        val first = new Array[Int](m + 1)
        for p <- pf.indices do first(pf(p) + 1) += 1
        for f <- 0 until m do first(f + 1) += first(f)
        val byFace = new Array[Int](pf.length)
        val filled = first.clone()
        for p <- pf.indices do
          byFace(filled(pf(p))) = p
          filled(pf(p)) += 1
        val upperValues = values(k + 1)
        // A Gabriel simplex with a coface vertex exactly on its sphere has exactly that coface's value (the same
        // sphere); computed separately the two differ in the last bits and would leave a bar of length ~1e-16.
        // "On the sphere" is up to rounding, not up to `epsilon`: a vertex inside by a few 1e-5 of the extent makes the
        // simplex take the coface's value, which in a sliver is far from the circumradius (WORKLOG-velocech.md, #378).
        Parallel.ranges(m, DelaunayAlphaShapes.ParallelGrain) { (from, until) =>
          var f = from
          while f < until do
            var cofaceMin = Double.PositiveInfinity
            var gabriel = true
            var e = first(f)
            while e < first(f + 1) do
              val p = byFace(e)
              cofaceMin = math.min(cofaceMin, upperValues(p / cofaceWidth))
              val q = coords(upper.vertex(p / cofaceWidth, p % cofaceWidth))
              var d2 = 0.0
              var r = 0
              while r < dim do
                val x = q(r) - center(f * dim + r)
                d2 += x * x
                r += 1
              if math.sqrt(d2) < radius(f) * (1 - DelaunayAlphaShapes.GabrielTolerance) then gabriel = false
              e += 1
            vals(f) = if gabriel && radius(f) < cofaceMin * (1 - 1e-12) then radius(f) else cofaceMin
            f += 1
        }
      levels(k) = faces
      values(k) = vals
    DelaunayAlphaShapes.mergeRoundedValues(values)
    (levels, values)

  // Dimension 1 exists even for points spanning nothing when some of them are repeated (their value-0 edges).
  private lazy val highest: Int = if duplicates.nonEmpty then math.max(ambientDimension, 1) else ambientDimension

  // The simplices of dimension `k` in table order, then the repeated points' extras (value 0).
  private val unsorted: mutable.HashMap[Int, Seq[Simplex[Int]]] = mutable.HashMap.empty
  private def simplicesOfDimension(k: Int): Seq[Simplex[Int]] = synchronized {
    unsorted.getOrElseUpdate(
      k, {
        val level = if k <= ambientDimension then built._1(k) else DelaunayAlphaShapes.FaceTable(k + 1, 0)
        val simplices = new Array[Simplex[Int]](level.size)
        Parallel.ranges(simplices.length, DelaunayAlphaShapes.ParallelGrain) { (from, until) =>
          var f = from
          while f < until do
            simplices(f) = Simplex.from(Seq.tabulate(k + 1)(i => level.vertex(f, i)))
            f += 1
        }
        val extra: Seq[Simplex[Int]] = k match
          case 0 => duplicates.keys.toSeq.map(Simplex(_))
          case 1 => duplicates.toSeq.map((dup, kept) => Simplex(dup, kept))
          case _ => Nil
        simplices.toSeq ++ extra
      }
    )
  }

  lazy val simplicesMap: Map[Int, Seq[Simplex[Int]]] = (0 to highest).map(k => k -> simplicesOfDimension(k)).toMap

  /** The smallest sphere through every vertex of `s`: its centre lies in `s`'s own affine hull (`Hypersphere.apply` is
    * for full-dimensional simplices only).
    */
  def smallestCircumsphere(s: Simplex[Int]): (Point, Double) =
    val coords = s.toSeq.map(points(_).toArray).toArray
    val center = new Array[Double](coords.head.length)
    val r = DelaunayAlphaShapes.circumsphere(coords, coords.indices.toArray, center, 0)
    (Point(center), r)

  /** Alpha values, top dimension first:
    *   - a top-dimensional simplex: `topValue` (its circumradius);
    *   - a lower simplex `σ`: if `σ` is Gabriel -- no vertex of a coface strictly inside its smallest circumsphere --
    *     that sphere's radius, otherwise the smallest value among its immediate cofaces. A Gabriel radius within a
    *     relative `1e-12` of that smallest value is taken to be equal to it (a coface vertex on the sphere: the same
    *     sphere, computed twice), which also keeps the filtration monotone to the last bit.
    *   - a vertex: 0.
    *
    * Values that differ only by rounding are then made equal ([[DelaunayAlphaShapes.ValueTolerance]]), so the cells of
    * a cospherical cluster have one value and leave no bars between them.
    */
  private def valueOf(s: Simplex[Int]): Double =
    val vs = s.toArray
    val k = vs.length - 1
    val row = if k >= 0 && k <= ambientDimension then built._1(k).indexOf(vs) else -1
    if row >= 0 then built._2(k)(row)
    else if isRepeatedPointFace(vs) then 0.0
    else throw new NoSuchElementException(s"key not found: $s")

  // A repeated point (a vertex the triangulation does not have) or the edge joining it to the one that was kept.
  private def isRepeatedPointFace(vs: Array[Int]): Boolean =
    duplicates.nonEmpty && (vs.length match
      case 1 => duplicates.contains(vs(0))
      case 2 => duplicates.get(vs(0)).contains(vs(1)) || duplicates.get(vs(1)).contains(vs(0))
      case _ => false)

  override def filtrationValue: PartialFunction[Simplex[Int], Double] = { case spx => valueOf(spx) }

  // Must be the exact reverse of filtrationOrdering below, not merely "ascending by filtrationValue" --
  // sortBy(filtrationValue) alone has no explicit tie-break (falls back to simplicesMap's own insertion
  // order among ties), which doesn't match filtrationOrdering's simplexOrdering[Int] tie-break. This
  // passes VietorisRipsSpec-style sortedness checks (value-only) but breaks PersistenceInChunksEngine,
  // whose chunk-boundary logic (Homology.scala's PersistenceInChunksEngine.allCells) relies on
  // iterateDimension's own emission order standing in for filtrationOrdering position -- found via
  // EngineComparisonBenchmarkSpec / AlphaFiltrationOrderingRegressionSpec (see CLAUDE.md).
  // Values are read from the face tables once per simplex; only equal values fall through to the full ordering.
  private val sorted: mutable.HashMap[Int, Seq[Simplex[Int]]] = mutable.HashMap.empty
  private def sortedDimension(k: Int): Seq[Simplex[Int]] = synchronized {
    sorted.getOrElseUpdate(
      k, {
        val reverse = filtrationOrdering.reverse
        // The table's values in table order; the repeated points' extras after them have value 0.
        val tableValues = if k <= ambientDimension then built._2(k) else Array.emptyDoubleArray
        val keyed = simplicesOfDimension(k).iterator.zipWithIndex
          .map((s, i) => (if i < tableValues.length then tableValues(i) else 0.0, s))
          .toArray
        Parallel.sort(
          keyed,
          (a: (Double, Simplex[Int]), b: (Double, Simplex[Int])) =>
            java.lang.Double.compare(a._1, b._1) match
              case 0 => reverse.compare(a._2, b._2)
              case c => c
        )
        keyed.toSeq.map(_._2)
      }
    )
  }

  lazy val simplicesSortedMap: Map[Int, Seq[Simplex[Int]]] = (0 to highest).map(k => k -> sortedDimension(k)).toMap

  /** The dimensions straight from the face tables, without a [[Simplex]] per cell: each in the order the cohomology
    * engines take it in, ascending value and, among equal values, ascending lexicographic order (the reverse of the
    * stream's own listing of them). `None` when points are repeated: their extra cells are not in the tables.
    */
  override def flatLayers: Option[Iterator[FlatLayerStream.Layer]] =
    Option.when(duplicates.isEmpty && (0 to highest).forall(built._1(_).size > 0)) {
      (0 to highest).iterator.map { k =>
        val level = built._1(k)
        val width = k + 1
        val vertices = level.allVertices
        val values = built._2(k)
        val order = RipserCofaceSimplexStream.layerOrder(width, values, vertices, colex = false)
        val sortedVertices = new Array[Int](vertices.length)
        val sortedValues = new Array[Double](values.length)
        Parallel.ranges(order.length, DelaunayAlphaShapes.ParallelGrain) { (from, until) =>
          var i = from
          while i < until do
            System.arraycopy(vertices, order(i) * width, sortedVertices, i * width, width)
            sortedValues(i) = values(order(i))
            i += 1
        }
        FlatLayerStream.Layer(k, sortedVertices, sortedValues)
      }
    }

  def simplicesInDimension(d: Int): Iterator[Simplex[Int]] =
    if d < 0 || d > highest then throw new NoSuchElementException(s"key not found: $d") else sortedDimension(d).iterator

  def simplices(): Iterator[Simplex[Int]] = (0 to highest).iterator.flatMap(simplicesInDimension)

  override def iterateDimension: PartialFunction[Int, Iterator[Simplex[Int]]] = {
    case d if d >= 0 && d <= highest => sortedDimension(d).iterator
  }

  // The shared FiltrationOrdering.canonical shape: fv reversed, then dimension, then simplexOrdering.
  // `simplicesSortedMap` (above) is built as `.sorted(using filtrationOrdering.reverse)` specifically so it
  // stays the exact reverse of this ordering, tie-break included -- see RecursiveStackVietorisRipsSimplexStream's
  // identical fix (VietorisRips.scala) and CLAUDE.md for the full root-cause writeup. This used to have no
  // dimension key at all (`Ordering.by(filtrationValue).reverse.orElse(simplexOrdering[Int])`), which is wrong
  // for the cross-dimension comparisons `Chain.reduceBy` performs during reduction (see the identical fix's own
  // comment). Kept a `def`, not a `val`: `simplicesSortedMap` above uses it, and a `val` declared this late in the
  // class body could be read before it is initialized (see CLAUDE.md's `ExplicitStreamBuilder` NPE note).
  override def filtrationOrdering: Ordering[Simplex[Int]] =
    FiltrationOrdering.canonical(filtrationValue, _.size, simplexOrdering[Int])

/** The Delaunay triangulation of a point cloud in any dimension, built cell by cell across facets (the Helix algorithm,
  * https://ieeexplore.ieee.org/stamp/stamp.jsp?tp=&arnumber=10917453), filtered as an alpha complex.
  *
  * Points on a common sphere have many Delaunay triangulations. Which one is built is decided by one rule for the whole
  * point set, an infinitesimal perturbation that depends only on the order of the points, and every comparison that
  * rounding could get wrong is made in exact arithmetic ([[HelixTriangulation]]). So the result is a valid
  * triangulation for any input, grids and points on a sphere included. Up to 4 dimensions it is the one
  * [[BowyerWatsonDelaunay]] builds. Many near-ties make it slower: on points sampled from a sphere almost every facet
  * needs exact arithmetic.
  *
  * Points that do not span their coordinate space are projected onto their affine span first. Points that coincide
  * exactly with an earlier one are joined to it by an edge of value 0.
  *
  * @param pts
  *   the points to triangulate
  * @param seed
  *   seeds the search for the first cell, which affects only the running time
  * @param requireValidTriangulation
  *   has no effect: the triangulation is always valid
  */
open class HelixDelaunay(pts: Array[Array[Double]], seed: Long = 0L, requireValidTriangulation: Boolean = false)(using
  factor: EpsilonFactor
) extends DelaunayAlphaShapes(using factor.forPoints(pts)):
  private given epsilon: Epsilon = factor.forPoints(pts)
  // A single point (or none) spans nothing: zero coordinates, a lone vertex.
  private val coordinates: Array[Array[Double]] =
    if pts.length <= 1 then pts.map(_ => Array.empty[Double]) else HelixDelaunay.projectToAffineRank(pts)
  val ambientDimension: Int = coordinates.headOption.map(_.length).getOrElse(0)
  val points: Seq[Point] = coordinates.map(Point(_)).toIndexedSeq
  override val metricSpace: EuclideanMetricSpace = EuclideanMetricSpace(coordinates)

  private val triangulation = HelixTriangulation(coordinates, seed)

  /** How many facets needed exact arithmetic (see [[HelixTriangulation.exactFacets]]). */
  def exactFacets: Int = triangulation.exactFacets

  /** The cells with their circumspheres. */
  lazy val validated: Set[DelaunaySimplex] = triangulation.topSimplices.iterator.map { s =>
    val (center, radius) = smallestCircumsphere(s)
    DelaunaySimplex(s, Hypersphere(center, radius))
  }.toSet

  protected def topSimplices: Iterable[Simplex[Int]] = triangulation.topSimplices
  protected def topValue(s: Simplex[Int]): Double = smallestCircumsphere(s)._2
  override protected def duplicates: Map[Int, Int] = triangulation.duplicates

object HelixDelaunay:

  /** Points whose affine span has lower dimension than their coordinates, re-expressed in an orthonormal basis of that
    * span (distances are unchanged, so the triangulation is the true one); other point sets are returned as they are.
    */
  def projectToAffineRank(pts: Array[Array[Double]])(using epsilon: Epsilon): Array[Array[Double]] =
    if pts.length < 2 then pts
    else
      val dim = pts.head.length
      val base = pts.head
      val centered = pts.map(p => p.zip(base).map(_ - _))
      val matrix = DenseMatrix(centered)
      val rank = rankAtEpsilon(matrix)
      if rank >= dim then pts
      else
        val v = matrix.svd.v
        centered.map { row =>
          Array.tabulate(rank)(k => (0 until dim).map(j => row(j) * v(j, k)).sum)
        }

  private def facetsOf(ds: DelaunaySimplex): Seq[Simplex[Int]] = ds.simplex.toSeq.toSeq.map(v => ds.simplex - v)

  private def facetToSimplices(simps: Set[DelaunaySimplex]): Map[Simplex[Int], Vector[DelaunaySimplex]] =
    simps.toVector
      .flatMap(ds => facetsOf(ds).map(f => (f, ds)))
      .groupMap(_._1)(_._2)
      .view
      .mapValues(_.toVector)
      .toMap

  /** Cheap structural checks that a top-simplex set triangulates the convex hull of `points`: every point is a vertex,
    * no facet lies in more than two top simplices, and every facet in exactly one lies on the hull (all points on one
    * side of it). One pass over the points per boundary facet. A torn or partial walk fails the last.
    */
  def looksValid(simps: Set[DelaunaySimplex], points: Seq[Point])(using epsilon: Epsilon): Boolean =
    def onHull(facet: Simplex[Int]): Boolean =
      val plane = Hyperplane.from(facet.toSeq.map(points))
      var above = false
      var below = false
      val it = points.iterator
      while !(above && below) && it.hasNext do
        val s = plane.dist(it.next())
        if s > epsilon.epsilon then above = true
        if s < -epsilon.epsilon then below = true
      !(above && below)
    // The simplices with exactly `dimension + 1` vertices (all but the tiled cospherical clusters) are counted on flat
    // tables; a facet of a larger cell has more vertices than theirs, so the two kinds never share a facet.
    val dimension = points.headOption.fold(0)(_.size)
    val regular = DelaunayAlphaShapes.FaceTable(dimension + 1, simps.size)
    val clusters = mutable.ArrayBuffer.empty[Simplex[Int]]
    val seen = new Array[Boolean](points.size)
    var seenCount = 0
    simps.foreach { ds =>
      val vs = ds.simplex.toArray
      vs.foreach { v =>
        if !seen(v) then
          seen(v) = true
          seenCount += 1
      }
      if vs.length == dimension + 1 then regular.add(vs) else clusters += ds.simplex
    }
    lazy val regularFacets: Boolean =
      regular.size == 0 || {
        val (facets, facetOf) = DelaunayAlphaShapes.FaceTable.facesOf(regular)
        val counts = new Array[Int](facets.size)
        facetOf.foreach(f => counts(f) += 1)
        counts.forall(_ <= 2) &&
        counts.indices.forall(f =>
          counts(f) != 1 || onHull(Simplex.from(Seq.tabulate(dimension)(i => facets.vertex(f, i))))
        )
      }
    lazy val clusterFacets: Boolean =
      clusters.isEmpty || {
        val counts = clusters.toSeq.flatMap(t => t.toSeq.map(v => t - v)).groupMapReduce(identity)(_ => 1)(_ + _)
        counts.values.forall(_ <= 2) && counts.iterator.filter(_._2 == 1).forall((f, _) => onHull(f))
      }
    seenCount == points.size && regularFacets && clusterFacets

  /** The facets that more than two top simplices claim (a torn triangulation), with their claimants. */
  def badFacetsOf(simps: Set[DelaunaySimplex]): Map[Simplex[Int], Vector[DelaunaySimplex]] =
    // Distinct simplices: a cospherical tiling can record a simplex the walk also found, with the cluster's sphere
    // instead of its own; that is one simplex, not a third claimant.
    facetToSimplices(simps).filter { case (_, claimants) => claimants.map(_.simplex).distinct.size > 2 }

  /** A Delaunay triangulation fills its convex hull, so the whole complex has no homology in degree `d - 1`. `None` if
    * that holds; otherwise the vertices of the essential degree-`(d - 1)` representatives, the boundary of the hole,
    * which seed the repair. (A facet with one coface can be a missing simplex rather than a hull facet; only this
    * global check sees it.)
    */
  def interiorVoidVertices(simps: Set[DelaunaySimplex], ambientDimension: Int): Option[Set[Int]] =
    given Double is Field = Field.DoubleApproximated(1e-9)
    val builder = ExplicitStreamBuilder[Int, Double]()
    simps
      .flatMap(ds => ds.simplex.toSet.subsets().filter(_.nonEmpty).map(s => Simplex.from(s.toSeq)))
      .foreach(s => builder.addOne((0.0, s)))
    val bars = SimplicialHomologyEngine[Int, Double, Double]()
      .persistentHomology(builder.result())
      .barcodeAt(Double.PositiveInfinity)
    val voidBars = bars.filter { b =>
      b.dim == ambientDimension - 1 && (b.upper match
        case PositiveInfinity() => true
        case _                  => false)
    }
    if voidBars.isEmpty then None
    else Some(voidBars.flatMap(_.annotation).flatMap(_.rawEntries.map(_._1)).flatMap(_.toSet).toSet)

/** The simplices of `full` with alpha value at most `maxRadius`, in `full`'s order and with its values. Alpha values do
  * not decrease from a face to a coface, so this is a subcomplex.
  */
open class RadiusLimitedAlphaShapes(full: AlphaShapes, maxRadius: Double) extends AlphaShapes with FlatLayerStream:
  override val metricSpace: FiniteMetricSpace[Int] = full.metricSpace

  // The layers of `full` cut after the last cell of value at most `maxRadius` (a layer is ascending in value).
  override def flatLayers: Option[Iterator[FlatLayerStream.Layer]] = full match
    case flat: FlatLayerStream =>
      flat.flatLayers.map(_.map { layer =>
        var (low, high) = (0, layer.size)
        while low < high do
          val mid = (low + high) >>> 1
          if layer.values(mid) <= maxRadius then low = mid + 1 else high = mid
        FlatLayerStream.Layer(
          layer.dim,
          java.util.Arrays.copyOf(layer.vertices, low * (layer.dim + 1)),
          java.util.Arrays.copyOf(layer.values, low)
        )
      }.takeWhile(_.size > 0))
    case _ => None
  override def iterateDimension: PartialFunction[Int, Iterator[Simplex[Int]]] = {
    case d if full.iterateDimension.isDefinedAt(d) =>
      full.iterateDimension(d).filter(full.filtrationValue(_) <= maxRadius)
  }
  override def filtrationOrdering: Ordering[Simplex[Int]] = full.filtrationOrdering
  override def filtrationValue: PartialFunction[Simplex[Int], Double] = full.filtrationValue

/** `helix` without its simplices of dimension greater than `maxDim`: what the fast alpha engine hands the chunks engine
  * for the degrees between 0 and the top. Filtration values and order are those of `helix`.
  */
open class LimitedAlphaShapesStream(helix: DelaunayAlphaShapes, maxDim: Int)
    extends LevelwiseSimplexStream[Int, Double]
    with DoubleFiltration[Simplex[Int]]():
  override def iterateDimension: PartialFunction[Int, Iterator[Simplex[Int]]] = {
    case d: Int if d >= 0 && d <= maxDim && helix.iterateDimension.isDefinedAt(d) => helix.iterateDimension(d)
  }
  override def filtrationOrdering: Ordering[Simplex[Int]] = helix.filtrationOrdering
  override def filtrationValue: PartialFunction[Simplex[Int], Double] = helix.filtrationValue
  // Cells up to dimension maxDim: degrees above maxDim - 1 are truncation artifacts.
  override def homologyDegreeLimit: Option[Int] = Some(maxDim - 1)

object DelaunayAlphaShapes:
  /** How far inside a circumsphere (relative to its radius) a coface vertex may lie and still count as on it: rounding
    * in the circumcentre, not a geometric tolerance.
    */
  private[tda4j] val GabrielTolerance = 1e-12

  /** Values closer than this (relative) to the next smaller one are made equal to it. */
  private[tda4j] val ValueTolerance = 1e-12

  /** Makes values that differ only by rounding equal, over all dimensions: of the values in ascending order, each run
    * in which neighbours differ by at most [[ValueTolerance]] gets its smallest. The cells of a cospherical cluster
    * have one circumsphere computed from different vertices; without this they leave bars of rounding-error length. The
    * map is monotone, so a face still has at most the value of its cofaces.
    */
  private[tda4j] def mergeRoundedValues(values: Array[Array[Double]]): Unit =
    // The values are not negative, so their bits are in the same order as they are.
    val bits = new Array[Long](values.iterator.map(_.length).sum)
    var filled = 0
    for level <- values; v <- level do
      bits(filled) = java.lang.Double.doubleToLongBits(v)
      filled += 1
    Parallel.sortLongs(bits)
    inline def all(i: Int): Double = java.lang.Double.longBitsToDouble(bits(i))
    // starts(i), of the runs with more than one value: the ascending distinct values that move, and where to.
    val from = Array.newBuilder[Double]
    val to = Array.newBuilder[Double]
    var start = 0
    for i <- 1 until bits.length if bits(i) != bits(i - 1) do
      if all(i) - all(i - 1) <= ValueTolerance * all(i) then
        from += all(i)
        to += all(start)
      else start = i
    val (moved, target) = (from.result(), to.result())
    if moved.nonEmpty then
      for level <- values do
        Parallel.ranges(level.length, ParallelGrain) { (first, until) =>
          for i <- first until until do
            val at = java.util.Arrays.binarySearch(moved, level(i))
            if at >= 0 then level(i) = target(at)
        }

  /** The sine of the angle between an edge vector and the span of the others below which a simplex counts as flat. */
  private[tda4j] val FlatSine = 1e-4

  /** Faces handled by one task when the flat tables are filled in parallel (about 100 microseconds of work). */
  private[tda4j] val ParallelGrain = 512

  /** The simplices of one dimension, each a row of `width` sorted vertex indices, numbered as first added. */
  class FaceTable(val width: Int, expected: Int):
    private var rows = new Array[Int](math.max(expected, 4) * width)
    var size = 0
    // The slots of an open-addressing table: -1 or a row. One table, grown as rows are added, unless the table was made
    // by `facesOf`: then `1 << partitionBits` tables of a fixed size, a face in the one its hash's top bits select.
    private var tables = Array(Array.fill(Integer.highestOneBit(math.max(expected, 4) * 2) * 2)(-1))
    private var partitionBits = 0

    def vertex(row: Int, i: Int): Int = rows(row * width + i)

    /** The vertices of rows `0 until size`, `width` of each, in row order. */
    def allVertices: Array[Int] = java.util.Arrays.copyOf(rows, size * width)

    // The rows and tables that `facesOf` made, in place of the empty ones.
    private def install(newRows: Array[Int], newSize: Int, newTables: Array[Array[Int]], bits: Int): Unit =
      rows = newRows
      size = newSize
      tables = newTables
      partitionBits = bits

    private def hash(vs: Array[Int], at: Int): Int =
      var h = 0x9e3779b9
      for i <- 0 until width do h = (h ^ vs(at + i)) * 0x01000193 + (h >>> 15)
      h ^ (h >>> 16)

    private def tableOf(h: Int): Array[Int] =
      if partitionBits == 0 then tables(0) else tables(h >>> (32 - partitionBits))

    private def sameRow(row: Int, vs: Array[Int]): Boolean =
      var i = 0
      while i < width && rows(row * width + i) == vs(i) do i += 1
      i == width

    /** The row of the sorted vertices `vs`, or -1 if there is none. */
    def indexOf(vs: Array[Int]): Int =
      if vs.length != width then -1
      else
        val h = hash(vs, 0)
        val slots = tableOf(h)
        val mask = slots.length - 1
        var s = h & mask
        while slots(s) >= 0 && !sameRow(slots(s), vs) do s = (s + 1) & mask
        slots(s)

    /** The row of the sorted vertices `vs`, and whether it is new. Only for a table that was not made by `facesOf`. */
    def add(vs: Array[Int]): (Int, Boolean) =
      require(partitionBits == 0, "FaceTable.add: a table made by facesOf is complete")
      if size * 2 >= tables(0).length then grow()
      val slots = tables(0)
      val mask = slots.length - 1
      var s = hash(vs, 0) & mask
      while slots(s) >= 0 && !sameRow(slots(s), vs) do s = (s + 1) & mask
      if slots(s) >= 0 then (slots(s), false)
      else
        if (size + 1) * width > rows.length then rows = java.util.Arrays.copyOf(rows, rows.length * 2)
        System.arraycopy(vs, 0, rows, size * width, width)
        slots(s) = size
        size += 1
        (size - 1, true)

    private def grow(): Unit =
      val slots = Array.fill(tables(0).length * 2)(-1)
      val mask = slots.length - 1
      for row <- 0 until size do
        var s = hash(rows, row * width) & mask
        while slots(s) >= 0 do s = (s + 1) & mask
        slots(s) = row
      tables = Array(slots)

  object FaceTable:
    /** Below this many (face, coface) pairs `facesOf` adds them one at a time: sharing the work costs more than it
      * saves.
      */
    private val ParallelPairs = 1 << 16

    /** The faces of the rows of `upper` (each a sorted `width`-subset), numbered in the order in which they first occur
      * when the rows are taken in order and, in each row, the vertex omitted runs from the first to the last; and for
      * each of the `upper.size * upper.width` (row, omitted vertex) pairs, in that order, the row of its face. The
      * result is the same however many threads share the work: the faces are sorted into the partitions of a hash by
      * the thread that owns the partition, which finds the first occurrence of each of its faces, and the numbers are
      * the ranks of those first occurrences.
      */
    def facesOf(upper: FaceTable): (FaceTable, Array[Int]) =
      val w = upper.width
      val width = w - 1
      val pairs = upper.size * w
      val rowOf = new Array[Int](pairs)
      val threads = Parallel.threads
      if threads == 1 || pairs < ParallelPairs then
        val faces = FaceTable(width, upper.size * 2)
        val face = new Array[Int](width)
        var p = 0
        while p < pairs do
          val t = p / w
          val drop = p % w
          var j = 0
          for i <- 0 until w if i != drop do
            face(j) = upper.vertex(t, i)
            j += 1
          rowOf(p) = faces.add(face)._1
          p += 1
        (faces, rowOf)
      else
        val rows = upper.rows
        // The hash `hash` gives to the face of a pair, without making the face.
        val hashes = new Array[Int](pairs)
        Parallel.ranges(upper.size, 512) { (from, until) =>
          var t = from
          while t < until do
            var drop = 0
            while drop < w do
              var h = 0x9e3779b9
              var i = 0
              while i < w do
                if i != drop then h = (h ^ rows(t * w + i)) * 0x01000193 + (h >>> 15)
                i += 1
              hashes(t * w + drop) = h ^ (h >>> 16)
              drop += 1
            t += 1
        }
        def sameFace(p: Int, q: Int): Boolean =
          val (tp, dp, tq, dq) = (p / w, p % w, q / w, q % w)
          var i = 0
          var j = 0
          var same = true
          while same && i < w do
            if i == dp then i += 1
            else if j == dq then j += 1
            else
              same = rows(tp * w + i) == rows(tq * w + j)
              i += 1
              j += 1
          same
        val bits = math.max(1, 32 - Integer.numberOfLeadingZeros(threads - 1))
        val partitions = 1 << bits
        val firstOf = rowOf // reused: first the first occurrence of each pair's face, then the row
        val tables = new Array[Array[Int]](partitions)
        Parallel.foreach((0 until partitions).toVector) { part =>
          val slots = Array.fill(Integer.highestOneBit(math.max(pairs / partitions, 4)) * 4)(-1)
          val mask = slots.length - 1
          var used = 0
          var p = 0
          while p < pairs do
            val h = hashes(p)
            if (h >>> (32 - bits)) == part then
              var s = h & mask
              while slots(s) >= 0 && !sameFace(slots(s), p) do s = (s + 1) & mask
              if slots(s) < 0 then
                slots(s) = p
                used += 1
                // Far more faces in one partition than a hash gives: the table would fill and the probe never end.
                if used > slots.length / 4 * 3 then throw new IllegalStateException("FaceTable.facesOf: partition full")
              firstOf(p) = slots(s)
            p += 1
          tables(part) = slots
        }
        // The rank of each first occurrence among the first occurrences: the row of its face.
        val rank = new Array[Int](pairs)
        var count = 0
        var p = 0
        while p < pairs do
          if firstOf(p) == p then
            rank(p) = count
            count += 1
          p += 1
        val faceRows = new Array[Int](count * width)
        Parallel.ranges(pairs, 4096) { (from, until) =>
          var p = from
          while p < until do
            val first = firstOf(p)
            if first == p then
              val (t, drop) = (p / w, p % w)
              var j = 0
              var i = 0
              while i < w do
                if i != drop then
                  faceRows(rank(p) * width + j) = rows(t * w + i)
                  j += 1
                i += 1
            p += 1
        }
        Parallel.ranges(pairs, 4096) { (from, until) =>
          var p = from
          while p < until do
            firstOf(p) = rank(firstOf(p))
            p += 1
        }
        Parallel.foreach(tables.toVector) { slots =>
          var s = 0
          while s < slots.length do
            if slots(s) >= 0 then slots(s) = rank(slots(s))
            s += 1
        }
        val faces = FaceTable(width, 0)
        faces.install(faceRows, count, tables, bits)
        (faces, rowOf)

  /** The smallest sphere through the points `vs` (indices into `coords`): its centre, in their affine hull, is written
    * to `center` from `at`, and its radius returned. With `D` the matrix whose columns are the edge vectors `p_i - p0`
    * and `D = Q R` its Householder QR factorization, the centre is `p0 + Q y` with `R^T y = |p_i - p0|^2 / 2`. (The
    * Gram system `D^T D` squares the condition number, which on slivers loses about half the digits.) When an edge
    * vector is within [[FlatSine]] of the span of those before it, the simplex counts as flat, and see
    * `flatCircumsphere`.
    */
  def circumsphere(coords: Array[Array[Double]], vs: Array[Int], center: Array[Double], at: Int): Double =
    val p0 = coords(vs(0))
    val dim = p0.length
    val k = vs.length - 1
    if k == 0 then
      System.arraycopy(p0, 0, center, at, dim)
      0.0
    else
      // a(c)(r): column c of D, overwritten by R above the diagonal and the reflector below.
      // Plain loops: this runs once per face of the triangulation (millions in 9-D), and the `tabulate`/`map`/`sum`
      // closures box a Double per coordinate. The sums are taken in the same order, so the values are bit-for-bit the same.
      val a = new Array[Array[Double]](k)
      val rhs = new Array[Double](k)
      for c <- 0 until k do
        val q = coords(vs(c + 1))
        val col = new Array[Double](dim)
        var sq = 0.0
        for r <- 0 until dim do
          val x = q(r) - p0(r)
          col(r) = x
          sq += x * x
        a(c) = col
        rhs(c) = sq / 2
      val diag = new Array[Double](k)
      val reflectors = new Array[Array[Double]](k)
      var flat = false
      for c <- 0 until k do
        val col = a(c)
        var norm = 0.0
        for r <- c until dim do norm += col(r) * col(r)
        norm = math.sqrt(norm)
        if !(norm > FlatSine * math.sqrt(2 * rhs(c))) then flat = true
        val alpha = if col(c) > 0 then -norm else norm
        val v = new Array[Double](dim)
        for r <- c until dim do v(r) = col(r)
        v(c) -= alpha
        var vn = 0.0
        for r <- c until dim do vn += v(r) * v(r)
        if vn > 0 then
          for c2 <- c + 1 until k do
            var dot = 0.0
            for r <- c until dim do dot += v(r) * a(c2)(r)
            val f = 2 * dot / vn
            for r <- c until dim do a(c2)(r) -= f * v(r)
        reflectors(c) = v
        diag(c) = alpha
      // Forward substitution for R^T y = rhs; R(j, i) = a(i)(j) for j < i, R(i, i) = diag(i).
      val z = new Array[Double](dim)
      for i <- 0 until k do
        var acc = rhs(i)
        for j <- 0 until i do acc -= a(i)(j) * z(j)
        z(i) = acc / diag(i)
      // offset = Q (y, 0): apply the reflectors in reverse order.
      for c <- (k - 1) to 0 by -1 do
        val v = reflectors(c)
        var vn = 0.0
        var dot = 0.0
        for r <- c until dim do
          vn += v(r) * v(r)
          dot += v(r) * z(r)
        if vn > 0 then
          val f = 2 * dot / vn
          for r <- c until dim do z(r) -= f * v(r)
      var r2 = 0.0
      for r <- 0 until dim do
        center(at + r) = p0(r) + z(r)
        r2 += z(r) * z(r)
      if flat then flatCircumsphere(coords, vs, center, at).getOrElse(math.sqrt(r2)) else math.sqrt(r2)

  /** The circumsphere of a flat simplex. Four corners of a square, moved by rounding, are a flat tetrahedron whose
    * exact circumsphere can be any sphere through the square, while each of its triangles has the square's own circle.
    * So when a vertex is on the circumsphere of the facet opposite it, up to [[GabrielTolerance]], that sphere is the
    * answer: the same rule by which the facet counts as Gabriel. Otherwise the system is solved exactly, because
    * floating point loses too many digits; `None` if the vertices are affinely dependent.
    */
  private def flatCircumsphere(
    coords: Array[Array[Double]],
    vs: Array[Int],
    center: Array[Double],
    at: Int
  ): Option[Double] =
    val dim = coords(vs(0)).length
    val c = new Array[Double](dim)
    var found = Double.NaN
    var i = 0
    while found.isNaN && i < vs.length do
      val r = circumsphere(coords, vs.patch(i, Nil, 1), c, 0)
      val q = coords(vs(i))
      var sq = 0.0
      for a <- 0 until dim do sq += (q(a) - c(a)) * (q(a) - c(a))
      if math.abs(math.sqrt(sq) - r) <= r * GabrielTolerance then found = r
      i += 1
    if found.isNaN then found = ExactArithmetic.circumsphere(coords, vs, center, at)
    else System.arraycopy(c, 0, center, at, dim)
    Option.when(!found.isNaN)(found)
