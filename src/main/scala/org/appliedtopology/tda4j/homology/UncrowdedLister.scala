package org.appliedtopology.tda4j

import scala.compiletime.asMatchable
import scala.language.experimental.modularity

/** The geometry of one point cloud as [[VelocechGeneral]] and the listers of uncrowded simplices read it: every ball
  * question the Cech filtration asks about a set of vertices, answered from the coordinates, with the near-ties it
  * meets remembered.
  *
  * A simplex is ''uncrowded'' when its vertices are affinely independent, lie on a ball whose centre is strictly inside
  * their convex hull (so the ball is their minimum enclosing ball) and no other point of the cloud is in that ball,
  * even on its boundary. A simplex that is not uncrowded has a point of the cloud strictly inside its minimum enclosing
  * ball (possibly one of its own vertices).
  *
  * '''Near-ties.''' A point within a relative `1e-9` of a ball's boundary that is not meant to be there (a fifth point
  * on the circle through three, a right angle, two equal radii) makes the answer depend on rounding. The geometry sets
  * [[hasTies]] when it meets one, and [[VelocechGeneral]] then refuses the cloud with [[Velocech.DegenerateInput]]
  * instead of returning bars that depend on the rounding.
  *
  * Safe to use from several threads at once.
  *
  * @param points
  *   the cloud, one row per point, all rows of one length
  */
open class CechGeometry(val points: Array[Array[Double]]):
  import CechGeometry.*

  /** The number of points. */
  val size: Int = points.length

  /** The ambient dimension. */
  val dimension: Int = if points.isEmpty then 0 else points(0).length

  @volatile private var tiedFlag = false

  /** Whether any ball evaluated so far had a point where only rounding decides whether it is inside. */
  def hasTies: Boolean = tiedFlag

  /** Records a near-tie. A lister that tests a candidate by its own means and meets one should call this. */
  def markTie(): Unit = tiedFlag = true

  /** The squared distance from point `index` to `centre`. */
  def squaredDistance(index: Int, centre: Array[Double]): Double =
    val p = points(index)
    var sum = 0.0
    var k = 0
    while k < dimension do
      val t = p(k) - centre(k)
      sum += t * t
      k += 1
    sum

  @volatile private var neighbourCache: (Double, Array[Array[Int]]) = (Double.NaN, Array.empty)

  /** For every point, the points after it (larger numbers, ascending) within `2 * maxRadius`: the only ones that can be
    * in a simplex of circumradius at most `maxRadius` with it, whose vertices are all that close (the diameter of a
    * simplex is at most twice its circumradius). Empty when `maxRadius` is not finite, which stands for every pair. The
    * lists of the last radius asked are kept.
    */
  def laterNeighbours(maxRadius: Double): Array[Array[Int]] =
    if !maxRadius.isFinite then Array.empty
    else
      val (kept, lists) = neighbourCache
      if kept == maxRadius then lists
      else
        val reach = 4.0 * maxRadius * maxRadius * (1 + 1e-9)
        val built = new Array[Array[Int]](size)
        Parallel.tasks(size) { i =>
          val here = Array.newBuilder[Int]
          var j = i + 1
          while j < size do
            if squaredDistance(j, points(i)) <= reach then here += j
            j += 1
          built(i) = here.result()
        }
        neighbourCache = (maxRadius, built)
        built

  /** The circumscribed ball of the vertices in their affine hull (the smallest ball with all of them on its boundary
    * whose centre is in that hull), by solving the Gram system. `ok` is false when the vertices are affinely dependent.
    */
  def circum(vertices: Array[Int]): Circum =
    val m = vertices.length - 1
    val origin = points(vertices(0))
    if m == 0 then Circum(origin.clone(), 0.0, Array(1.0), true)
    else if m > dimension then Circum(origin.clone(), Double.NaN, Array.fill(m + 1)(Double.NaN), false)
    else
      val v = Array.tabulate(m)(i => Array.tabulate(dimension)(k => points(vertices(i + 1))(k) - origin(k)))
      val g = Array.ofDim[Double](m, m + 1)
      var scale = 0.0
      var i = 0
      while i < m do
        var j = 0
        while j < m do
          var dot = 0.0
          var k = 0
          while k < dimension do
            dot += v(i)(k) * v(j)(k)
            k += 1
          g(i)(j) = dot
          j += 1
        g(i)(m) = 0.5 * g(i)(i)
        scale = math.max(scale, g(i)(i))
        i += 1
      var ok = true
      i = 0
      while ok && i < m do
        var p = i
        var r = i + 1
        while r < m do
          if math.abs(g(r)(i)) > math.abs(g(p)(i)) then p = r
          r += 1
        if math.abs(g(p)(i)) <= SingularTolerance * scale then ok = false
        else
          val swap = g(i)
          g(i) = g(p)
          g(p) = swap
          r = 0
          while r < m do
            if r != i then
              val f = g(r)(i) / g(i)(i)
              var c = i
              while c <= m do
                g(r)(c) -= f * g(i)(c)
                c += 1
            r += 1
        i += 1
      if !ok then Circum(origin.clone(), Double.NaN, Array.fill(m + 1)(Double.NaN), false)
      else
        val alpha = Array.tabulate(m)(i => g(i)(m) / g(i)(i))
        val centre = origin.clone()
        var radius2 = 0.0
        var k = 0
        while k < dimension do
          var w = 0.0
          var j = 0
          while j < m do
            w += alpha(j) * v(j)(k)
            j += 1
          centre(k) += w
          radius2 += w * w
          k += 1
        Circum(centre, radius2, Array(1.0 - alpha.sum) ++ alpha, true)

  /** The radius of the circumscribed ball of the vertices (their Cech value when they are uncrowded), `NaN` when they
    * are affinely dependent.
    */
  def circumradius(vertices: Array[Int]): Double = math.sqrt(circum(vertices).squaredRadius)

  /** Whether the vertices (strictly increasing point numbers) form an uncrowded simplex; a near-tie met on the way is
    * recorded by [[markTie]] and counts as "no".
    */
  def isUncrowded(vertices: Array[Int]): Boolean =
    if vertices.length == 1 then true
    else
      val c = circum(vertices)
      if !c.ok then false
      else
        var smallest = Double.MaxValue
        for b <- c.barycentric do smallest = math.min(smallest, b)
        if smallest < -Tolerance then false
        else if smallest <= Tolerance then
          markTie()
          false
        else
          var uncrowded = true
          var tie = false
          var j = 0
          while uncrowded && j < size do
            if java.util.Arrays.binarySearch(vertices, j) < 0 then
              val relative = squaredDistance(j, c.centre) / c.squaredRadius
              if relative < 1 - Tolerance then uncrowded = false
              else if relative <= 1 + Tolerance then tie = true
            j += 1
          if uncrowded && tie then
            markTie()
            false
          else uncrowded

  /** Whether no point of the cloud is strictly inside the concentric ball of the circumscribed ball of `vertices`
    * shrunk to `ratio` times its radius: the core-ball test of [[UncrowdedLister.CoreBall]]. False for affinely
    * dependent vertices (they are no facet of an uncrowded simplex).
    */
  def passesCore(vertices: Array[Int], ratio: Double): Boolean =
    val c = circum(vertices)
    if !c.ok then false
    else
      val limit = c.squaredRadius * ratio * ratio * (1 - Tolerance)
      var empty = true
      var j = 0
      while empty && j < size do
        if squaredDistance(j, c.centre) < limit then empty = false
        j += 1
      empty

  /** The minimum enclosing ball of the vertices with the smallest-numbered point strictly inside it, `-1` if none. Near
    * ties are recorded ([[hasTies]]): a point that is not a vertex on the boundary, or a boundary that is not carried
    * by affinely independent points with the centre strictly between them.
    */
  def ball(vertices: Array[Int]): Ball =
    val enclosing = MinimumEnclosingBall(PointCloud(vertices.map(points(_))))
    val radius2 = enclosing.squaredRadius
    var inside = -1
    val boundary = Array.newBuilder[Int]
    var j = 0
    if radius2 == 0.0 then
      // A single point (or equal points): nothing is strictly inside, and a second point on it is a duplicate.
      while j < size do
        if squaredDistance(j, enclosing.center) == 0.0 && java.util.Arrays.binarySearch(vertices, j) < 0 then markTie()
        j += 1
      Ball(enclosing.center, radius2, -1)
    else
      var extra = false
      while j < size do
        val relative = squaredDistance(j, enclosing.center) / radius2
        if relative < 1 - Tolerance then
          if inside < 0 then inside = j
        else if relative <= 1 + Tolerance then
          boundary += j
          if java.util.Arrays.binarySearch(vertices, j) < 0 then extra = true
        j += 1
      val onBoundary = boundary.result()
      if extra || onBoundary.length < 2 then markTie()
      else
        val c = circum(onBoundary)
        if !c.ok || c.barycentric.exists(_ <= Tolerance) then markTie()
        else
          var gap = 0.0
          var k = 0
          while k < dimension do
            val t = c.centre(k) - enclosing.center(k)
            gap += t * t
            k += 1
          if gap > 1e-8 * radius2 then markTie()
      Ball(enclosing.center, radius2, inside)

object CechGeometry:

  /** The relative width of the band around a ball's boundary where a point is neither inside nor outside. */
  val Tolerance: Double = 1e-9

  private val SingularTolerance = 1e-13

  /** The circumscribed ball of some vertices in their affine hull: `centre`, `squaredRadius`, the barycentric
    * coordinates of the centre in the vertices, and whether the vertices were affinely independent.
    */
  final case class Circum(centre: Array[Double], squaredRadius: Double, barycentric: Array[Double], ok: Boolean)

  /** A minimum enclosing ball, and the smallest point strictly inside it (`-1` when there is none). */
  final case class Ball(centre: Array[Double], squaredRadius: Double, smallestInside: Int)

/** Finds the uncrowded simplices of one size: the part of [[VelocechGeneral]] that is plugged in. The engine asks for
  * every size from 2 to `maxDimension + 2` vertices and trusts the answer: a missing simplex gives wrong bars, which
  * the engine notices only when a gradient path ends at one (`IllegalStateException`).
  *
  * To write one, extend [[UncrowdedLister.CofacetLister]] (list the facets to grow from and the template does the rest)
  * or implement `list` directly, and run the contract in `UncrowdedListerContract` (the test tree) against it: the
  * brute-force list on random clouds, the alternating count, a radius threshold.
  */
trait UncrowdedLister:

  /** A name for messages and benchmark tables. */
  def name: String = getClass.getSimpleName.stripSuffix("$")

  /** Every uncrowded simplex with `size` vertices (`size >= 2`) and circumradius at most `maxRadius`, each as strictly
    * increasing point numbers, once, in any order. `geometry.isUncrowded` is the reference test.
    */
  def list(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]]

object UncrowdedLister:

  /** The sets of `count` strictly increasing point numbers that `keep` accepts, found in parallel over the smallest
    * one. Only sets whose points are all within `2 * maxRadius` of one another are tried (a simplex of circumradius at
    * most `maxRadius` is no wider), so under a threshold the work is that of the cliques of the neighbour graph, not of
    * all subsets. The building block of the listers below.
    */
  def subsets(geometry: CechGeometry, count: Int, maxRadius: Double)(keep: Array[Int] => Boolean): Array[Array[Int]] =
    val n = geometry.size
    if count < 1 || count > n then Array.empty
    else
      val dense = !maxRadius.isFinite
      val later = geometry.laterNeighbours(maxRadius)
      def after(v: Int): Array[Int] = if dense then Array.range(v + 1, n) else later(v)
      val found = new Array[Array[Array[Int]]](n)
      Parallel.tasks(n) { first =>
        val here = Array.newBuilder[Array[Int]]
        val chosen = new Array[Int](count)
        chosen(0) = first
        // `candidates` are the points after the last chosen one that are within reach of every chosen one, ascending.
        def extend(filled: Int, candidates: Array[Int]): Unit =
          var i = 0
          while i < candidates.length && candidates.length - i >= count - filled do
            val v = candidates(i)
            chosen(filled) = v
            if filled + 1 == count then
              if keep(chosen) then here += chosen.clone()
            else extend(filled + 1, meet(candidates, i + 1, after(v), dense))
            i += 1
        if count == 1 then
          if keep(chosen) then here += chosen.clone()
        else extend(1, after(first))
        found(first) = here.result()
      }
      found.flatMap(identity)

  /** The elements of `a` from `from` on that are also in `b`; both ascending (`b` is everything after some point when
    * `dense`, and then so is the result a suffix of `a`).
    */
  private def meet(a: Array[Int], from: Int, b: Array[Int], dense: Boolean): Array[Int] =
    if dense then java.util.Arrays.copyOfRange(a, from, a.length)
    else
      val out = new Array[Int](math.max(0, math.min(a.length - from, b.length)))
      var i = from
      var j = 0
      var k = 0
      while i < a.length && j < b.length do
        if a(i) < b(j) then i += 1
        else if a(i) > b(j) then j += 1
        else
          out(k) = a(i)
          k += 1
          i += 1
          j += 1
      java.util.Arrays.copyOf(out, k)

  /** Tests every set of `size` points. Exact and the reference for the others; the work is `n^size / size!`. */
  object BruteForce extends UncrowdedLister:
    def list(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]] =
      if size < 2 || size > geometry.dimension + 1 then Array.empty
      else
        subsets(geometry, size, maxRadius) { vertices =>
          geometry.isUncrowded(vertices) && geometry.circumradius(vertices) <= maxRadius * (1 + 1e-12)
        }

  /** A lister that grows the simplices it finds as cofacets of a shorter list. `sources(size)` must contain, for every
    * uncrowded simplex with `size` vertices and radius at most `maxRadius`, at least one of its facets; it may contain
    * more, and each extra costs `n` cofacet tests, so the lister is as fast as its sources are few. `list` adds every
    * point to every source, keeps the uncrowded results and drops repeats.
    *
    * This is the template for a lister of one's own: [[CoreBall]] is an instance, with the proof of why its sources are
    * enough.
    */
  abstract class CofacetLister extends UncrowdedLister:

    /** The `size - 1` vertex sets to grow from, each strictly increasing. */
    def sources(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]]

    def list(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]] =
      if size < 2 || size > geometry.dimension + 1 then Array.empty
      else
        val from = sources(geometry, size, maxRadius)
        val found = new Array[Array[Array[Int]]](from.length)
        Parallel.tasks(from.length) { s =>
          val facet = from(s)
          val here = Array.newBuilder[Array[Int]]
          // Only points within `2 * maxRadius` of every vertex of the facet can complete it to a simplex of radius at most
          // `maxRadius`; the facet's first vertex's list is the cheap cut, the distances to the rest the exact one.
          val reach = 4.0 * maxRadius * maxRadius * (1 + 1e-9)
          def near(v: Int): Boolean =
            var k = 1
            while k < facet.length && geometry.squaredDistance(v, geometry.points(facet(k))) <= reach do k += 1
            k == facet.length
          def test(v: Int): Unit =
            if java.util.Arrays.binarySearch(facet, v) < 0 && near(v) then
              val candidate = insert(facet, v)
              if geometry.isUncrowded(candidate) && geometry.circumradius(candidate) <= maxRadius * (1 + 1e-12) then
                here += candidate
          if maxRadius.isFinite then
            // Every neighbour of the first vertex, before it or after it.
            var v = 0
            while v < geometry.size do
              if geometry.squaredDistance(v, geometry.points(facet(0))) <= reach then test(v)
              v += 1
          else
            var v = 0
            while v < geometry.size do
              test(v)
              v += 1
          found(s) = here.result()
        }
        val seen = scala.collection.mutable.HashSet.empty[VertexKey]
        val out = Array.newBuilder[Array[Int]]
        for batch <- found; simplex <- batch do if seen.add(new VertexKey(simplex)) then out += simplex
        out.result()

  /** The vertices of `facet` with `v` added, in order. */
  private[tda4j] def insert(facet: Array[Int], v: Int): Array[Int] =
    val at = -java.util.Arrays.binarySearch(facet, v) - 1
    val out = new Array[Int](facet.length + 1)
    System.arraycopy(facet, 0, out, 0, at)
    out(at) = v
    System.arraycopy(facet, at, out, at + 1, facet.length - at)
    out

  /** The core-ball lister: a facet is a source when the ball around its circumcentre of `ratio(k)` times its
    * circumradius holds no point of the cloud, `k` being the dimension of the simplices wanted.
    *
    * '''Why those sources are enough''' (for `ratio(k) = sqrt((k - 1) / (k + 1))`, [[CoreBall.Proven]]). Let `S` be
    * uncrowded with circumscribed ball `B(c, R)`, and `F` a facet with circumscribed ball `B(c', r)` in its own affine
    * hull, `t = |c - c'|`, the distance from `c` to that hull. Every point of the cloud is outside `B(c, R)`, so at
    * least `R - t` from `c'`, which is `r / (R + t)` times `r`, so `F` passes the test with ratio `r / (R + t)`. The
    * cones from `c` over the facets give `sum t_i V_i = k vol(S)`, so the distance to some facet is at most the
    * inradius, which is at most `R / k` (Euler's inequality for simplices). For that facet `r / (R + t) = sqrt((R - t)
    * / (R + t)) >= sqrt((k - 1) / (k + 1))`. The circumscribed ball is used, not the minimum enclosing ball, so facets
    * that are not centred are covered. The ratio is 0.577 for triangles, 0.707 for tetrahedra, 0.775 for 4-simplices;
    * it is the worst case (a regular simplex with a point in every crescent), and a larger ratio passes fewer sources
    * but is not proved: on random clouds the best facet always passed at 0.94 (`WORKLOG-velocech-general.md`).
    *
    * The sources are found by testing every set of `size - 1` points (`n^(size-1) / (size-1)!` tests, each stopping at
    * the first point in the core), so the lister is a gain over [[BruteForce]] of about `n` divided by the number of
    * sources per uncrowded simplex. A lister with a cheaper way to the sources replaces `sources`.
    *
    * @param ratio
    *   the fraction of the circumradius, as a function of the dimension `k` of the simplices wanted; `1` is exact
    *   uncrowded sources only and loses the simplices that have no uncrowded facet
    */
  open class CoreBall(val ratio: Int => Double = CoreBall.Proven) extends CofacetLister:

    def sources(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]] =
      if size == 2 then Array.tabulate(geometry.size)(Array(_))
      else
        val wanted = ratio(size - 1)
        subsets(geometry, size - 1, maxRadius) { facet =>
          // The circumradius of a face never exceeds that of a simplex containing it.
          geometry.passesCore(facet, wanted) && geometry.circumradius(facet) <= maxRadius * (1 + 1e-12)
        }

  object CoreBall:

    /** `sqrt((k - 1) / (k + 1))`: the ratio that loses no uncrowded simplex of dimension `k` (see
      * [[UncrowdedLister.CoreBall]]).
      */
    val Proven: Int => Double = k => if k <= 1 then 0.0 else math.sqrt((k - 1.0) / (k + 1.0))

    def apply(ratio: Int => Double = Proven): CoreBall = new CoreBall(ratio)

/** A set of vertices as a hash key. */
private[tda4j] final class VertexKey(val vertices: Array[Int]):
  private val hash = java.util.Arrays.hashCode(vertices)
  override def hashCode: Int = hash
  override def equals(other: Any): Boolean = other.asMatchable match
    case that: VertexKey => java.util.Arrays.equals(vertices, that.vertices)
    case _               => false
