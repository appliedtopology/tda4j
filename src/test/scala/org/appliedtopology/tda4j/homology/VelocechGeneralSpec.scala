package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable

/** [[VelocechGeneral]]: the bars of the Cech filtration in any degree from the Morse complex of the uncrowded
  * simplices.
  *
  * The oracle is `Engine.Cohomology` on the Cech stream, bar for bar (the bars of degrees 0 to 3, over three finite
  * fields, the rationals and the doubles, with and without a threshold). The engine's own claims are checked against
  * code that shares nothing with it: the matching of crowded simplices by the library's `MinimumEnclosingBall` (same
  * ball, an involution, the unmatched ones are the oracle's uncrowded simplices); the representatives by what makes a
  * cycle a representative (closed, no later than the birth, not a boundary before the death, one at it). The plug-in is
  * checked by listers that break the contract in the ways the engine can see.
  */
class VelocechGeneralSpec extends mutable.Specification:

  private def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] = UncrowdedOracle.cloud(n, dim, seed)

  /** Points near the unit sphere of R^dim: exactly on it they are cospherical, and every top simplex has the same ball.
    */
  private def sphere(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    cloud(n, dim, seed).map { p =>
      val length = math.sqrt(p.map(x => x * x).sum) / (1 + 0.1 * (rng.nextDouble() - 0.5))
      p.map(_ / length)
    }

  private type Bars = Seq[(Int, Double, Double)]

  private def tidy(raw: Seq[(Int, Double, Double)]): Bars =
    raw
      .filter((_, b, d) => d - b > 1e-9)
      .map((k, b, d) => (k, math.rint(b * 1e8), math.rint(d * 1e8)))
      .sortBy(_.toString)

  private def oracle(points: Array[Array[Double]], degree: Int, ring: Coefficients, max: Option[Double] = None): Bars =
    val diagram = Persistence(
      points,
      maxDimension = degree,
      complex = Cech,
      coefficients = ring,
      maxFiltrationValue = max,
      engine = Persistence.Engine.Cohomology,
      representatives = Representatives.Cycles
    )
    tidy(diagram.bars.map(bar => bar.toTriple).map((k, b, d) => (k, b, d)))

  private def general(
    points: Array[Array[Double]],
    degree: Int,
    ring: Coefficients,
    max: Option[Double] = None,
    lister: UncrowdedLister = UncrowdedLister.CoreBall()
  ): Bars =
    import ring.given
    tidy(VelocechGeneral.run[ring.C](points, degree, max, lister).bars.map(b => (b.dim, b.birth, b.death)))

  private def difference(a: Bars, b: Bars): Option[String] =
    if a == b then None
    else Some(s"${a.size} bars against ${b.size}: ${a.diff(b).take(2)} against ${b.diff(a).take(2)}")

  // ---------------------------------------------------------------------------------------------------------
  // The bars.
  // ---------------------------------------------------------------------------------------------------------

  "random clouds in R^2 to R^5 have the cohomology engine's bars in degrees 0 to 3 over Z/2, Z/3 and Z/17, with and without a threshold" >> {
    val failures = for
      (dim, n) <- Seq((2, 14), (3, 13), (4, 12), (5, 12))
      seed <- 0L until TestPlatform.perPlatform(jvm = 4L, js = 1L)
      p <- Seq(2, 3, 17)
      degree <- 0 to 3
      max <- Seq(None, Some(0.9))
      points = cloud(n, dim, 100L * dim + seed)
      message <- difference(general(points, degree, Coefficients(p), max), oracle(points, degree, Coefficients(p), max))
    yield s"R^$dim, $n points, seed $seed, Z/$p, degrees 0..$degree, threshold $max: $message"
    failures.take(2) must beEmpty
  }

  "the brute-force lister and the core-ball lister give the same bars, and so does a core-ball lister on its own sources" >> {
    val failures = for
      (dim, n) <- Seq((3, 14), (4, 13))
      seed <- 0L until TestPlatform.perPlatform(jvm = 3L, js = 1L)
      points = cloud(n, dim, 500L * dim + seed)
      message <- difference(
        general(points, 3, Coefficients(17), None, UncrowdedLister.BruteForce),
        general(points, 3, Coefficients(17), None, UncrowdedLister.CoreBall())
      )
    yield s"R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "a sampled 2-sphere in R^3 has a long degree-2 bar, and spheres in R^3 and R^4 have the cohomology engine's bars" >> {
    val ring = Coefficients(17)
    val two = sphere(TestPlatform.perPlatform(jvm = 26, js = 16), 3, 3L)
    val ours = general(two, 2, ring)
    val three = sphere(TestPlatform.perPlatform(jvm = 16, js = 12), 4, 5L)
    (difference(ours, oracle(two, 2, ring)) must beNone) and
      (ours.count((k, b, d) => k == 2 && d - b > 0.05e8) must be_>=(1)) and
      (difference(general(three, 3, ring), oracle(three, 3, ring)) must beNone)
  }

  "over the rationals and the doubles, random clouds have the cohomology engine's bars" >> {
    val failures = for
      dim <- Seq(3, 5)
      seed <- 0L until TestPlatform.perPlatform(jvm = 3L, js = 1L)
      (name, ring) <- Seq("Q" -> Coefficients.Rationals, "R" -> Coefficients(0))
      points = cloud(11, dim, 800L * dim + seed)
      message <- difference(general(points, 3, ring), oracle(points, 3, ring))
    yield s"$name, R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "a degree above the dimension of the space, one point and two points are computed" >> {
    val plane = cloud(10, 2, 9L)
    val one = Array(Array(0.5, 1.5))
    val two = Array(Array(0.0, 0.0), Array(3.0, 4.0))
    (difference(general(plane, 3, Coefficients(17)), oracle(plane, 3, Coefficients(17))) must beNone) and
      (general(one, 2, Coefficients(17)) must beEqualTo(Seq((0, 0.0, Double.PositiveInfinity)))) and
      (general(two, 1, Coefficients(17)) must containTheSameElementsAs(
        Seq((0, 0.0, Double.PositiveInfinity), (0, 0.0, 2.5e8))
      ))
  }

  // ---------------------------------------------------------------------------------------------------------
  // The matching, by code of its own.
  // ---------------------------------------------------------------------------------------------------------

  "the crowded simplices are matched in pairs with one ball, an involution, and what is left over is the oracle's uncrowded set" >> {
    val failures = for
      (dim, n) <- Seq((2, 9), (3, 10), (4, 9))
      seed <- 0L until TestPlatform.perPlatform(jvm = 3L, js = 1L)
      points = cloud(n, dim, 40L * dim + seed)
      vertices <- (1 to n).flatMap(size => points.indices.combinations(size)).map(_.toSeq)
      message <- inconsistent(points, vertices)
    yield s"R^$dim, seed $seed: $message"
    val critical = for
      (dim, n) <- Seq((3, 10), (4, 9))
      points = cloud(n, dim, 40L * dim)
      size <- 2 to dim + 1
      all = points.indices.combinations(size).map(_.toSeq).toSet
      unmatched = all.filter(s => smallestInside(points, s) < 0)
      if unmatched != UncrowdedOracle.uncrowded(points, size)
    yield s"R^$dim, $size vertices"
    (failures.take(2) must beEmpty) and (critical.take(2) must beEmpty)
  }

  private def squared(p: Array[Double], q: Array[Double]): Double =
    p.indices.map(k => (p(k) - q(k)) * (p(k) - q(k))).sum

  /** The smallest point strictly inside the minimum enclosing ball of the vertices, -1 if none. */
  private def smallestInside(points: Array[Array[Double]], vertices: Seq[Int]): Int =
    val ball = MinimumEnclosingBall(PointCloud(vertices.map(points(_)).toArray))
    points.indices.find(j => squared(points(j), ball.center) < ball.squaredRadius * (1 - 1e-9)).getOrElse(-1)

  private def inconsistent(points: Array[Array[Double]], vertices: Seq[Int]): Option[String] =
    val m = smallestInside(points, vertices)
    if m < 0 then None
    else
      val partner = if vertices.contains(m) then vertices.filterNot(_ == m) else (vertices :+ m).sorted
      if partner.isEmpty then Some(s"$vertices is matched with the empty set")
      else
        val own = UncrowdedOracle.radius(points, vertices)
        val theirs = UncrowdedOracle.radius(points, partner)
        if math.abs(own - theirs) > 1e-9 * (1 + own) then Some(s"$vertices and $partner have radii $own and $theirs")
        else if smallestInside(points, partner) != m then Some(s"$partner does not pick $m as $vertices does")
        else None

  // ---------------------------------------------------------------------------------------------------------
  // Representatives.
  // ---------------------------------------------------------------------------------------------------------

  private def boundary[C: Field as field](terms: Seq[(Seq[Int], C)]): Map[Seq[Int], C] =
    val acc = scala.collection.mutable.Map.empty[Seq[Int], C]
    for
      (vertices, c) <- terms
      i <- vertices.indices
    do
      val face = vertices.patch(i, Nil, 1)
      val term = if i % 2 == 0 then c else field.negate(c)
      acc(face) = acc.get(face).fold(term)(field.plus(_, term))
    acc.filterNot((_, c) => field.isEqual(c, field.zero)).toMap

  /** Whether the chain is in the span of the boundaries of the simplices of one more vertex whose Cech value is at most
    * `t`.
    */
  private def isBoundaryAt[C: Field as field](
    ms: EuclideanMetricSpace,
    cycle: Seq[(Seq[Int], C)],
    size: Int,
    t: Double
  ): Boolean =
    val value = CechFiltration(ms)
    val bigger = (0 until ms.size).combinations(size + 1).filter(s => value(Simplex(s*)) <= t).toSeq
    val boundaries = bigger.map(s => boundary(Seq(s -> field.one)))
    val basis = (boundaries.flatMap(_.keys) ++ cycle.map(_._1)).distinct.toIndexedSeq
    def row(m: Map[Seq[Int], C]): Seq[C] = basis.map(m.getOrElse(_, field.zero))
    val rows = boundaries.map(row)
    LinearAlgebra.rank(rows :+ row(cycle.toMap)) == LinearAlgebra.rank(rows)

  private def middlesOfBars(points: Array[Array[Double]], degree: Int): Seq[Double] =
    val ring = Coefficients(17)
    import ring.given
    VelocechGeneral
      .run[ring.C](points, degree)
      .bars
      .filter(b => b.dim == degree && b.death - b.birth > 0.03)
      .sortBy(_.birth)
      .map(b => (b.birth + b.death) / 2)

  /** The first bar of the degree whose cycle is not closed, has a simplex later than the birth, is a boundary before
    * the death or is not one at it, and how many bars were looked at.
    */
  private def faithful(points: Array[Array[Double]], degree: Int, p: Int, max: Option[Double]): (Option[String], Int) =
    val ring = Coefficients(p)
    import ring.given
    val ms = EuclideanMetricSpace(points)
    val value = CechFiltration(ms)
    val ofCycles = (0 until ms.size).combinations(degree + 1).map(s => value(Simplex(s*))).toSeq
    val bars = VelocechGeneral.run[ring.C](points, degree, max).bars.filter(_.dim == degree)
    val problem = bars.iterator
      .flatMap { bar =>
        val terms = bar.cycle().toSeq.map((vertices, c) => (vertices.toSeq, c))
        val finite = bar.death.isFinite
        val limit = if finite then bar.death else max.get
        val before = (ofCycles.filter(_ < limit - 1e-9) :+ bar.birth).max
        val later = terms.filter((vertices, _) => value(Simplex(vertices*)) > bar.birth + 1e-9)
        if terms.isEmpty then Some(s"${bar.birth}..${bar.death}: empty representative")
        else if boundary(terms).nonEmpty then Some(s"${bar.birth}..${bar.death}: not a cycle")
        else if later.nonEmpty then Some(s"${bar.birth}..${bar.death}: ${later.map(_._1)} are later than the birth")
        else if isBoundaryAt(ms, terms, degree + 1, if finite then before else limit) then
          Some(s"${bar.birth}..${bar.death}: a boundary before its death")
        else if finite && !isBoundaryAt(ms, terms, degree + 1, bar.death + 1e-9) then
          Some(s"${bar.birth}..${bar.death}: not a boundary at its death")
        else None
      }
      .nextOption()
    (problem, bars.size)

  "every representative of degrees 1, 2 and 3 is a cycle no later than the birth, not a boundary before the death and a boundary at it, " +
    "for the finite bars and for the bars that a threshold in the middle of them makes essential" >> {
      val looked = scala.collection.mutable.Map.empty[Int, Int].withDefaultValue(0)
      val failures = for
        (degree, dim, n) <- Seq((1, 2, 12), (1, 3, 12), (2, 3, 11), (2, 4, 11), (3, 4, 10), (3, 5, 10))
        seed <- 0L until TestPlatform.perPlatform(jvm = 4L, js = 1L)
        p <- Seq(2, 17)
        points = cloud(n, dim, 100L * dim + seed)
        max <- None +: middlesOfBars(points, degree).take(2).map(Some(_))
        (problem, count) = faithful(points, degree, p, max)
        _ = looked(degree) += count
        message <- problem
      yield s"degree $degree, R^$dim, seed $seed, Z/$p, $max: $message"
      (failures.take(2) must beEmpty) and (looked(1) must be_>(10)) and (looked(2) must be_>(3))
    }

  "the representatives of degree 0 are points: a finite bar's has coefficients summing to zero and is a boundary at the death and " +
    "not before, an essential bar's has a coefficient sum that is not zero" >> {
      val ring = Coefficients(17)
      import ring.given
      val failures = for
        seed <- 0L until TestPlatform.perPlatform(jvm = 6L, js = 2L)
        points = cloud(12, 3, 70L + seed)
        ms = EuclideanMetricSpace(points)
        bar <- VelocechGeneral.run[ring.C](points, 0).bars
        terms = bar.cycle().toSeq.map((vertices, c) => (vertices.toSeq, c))
        sum = terms.map(_._2).foldLeft(summon[ring.C is Field].zero)(summon[ring.C is Field].plus)
        zero = summon[ring.C is Field].isEqual(sum, summon[ring.C is Field].zero)
        message <-
          if terms.isEmpty then Some("empty representative")
          else if bar.death.isInfinite then Option.when(zero)("an essential bar with coefficient sum zero")
          else if !zero then Some(s"${bar.birth}..${bar.death}: coefficient sum is not zero")
          else if !isBoundaryAt(ms, terms, 1, bar.death + 1e-9) then
            Some(s"${bar.birth}..${bar.death}: not a boundary at its death")
          else if isBoundaryAt(ms, terms, 1, bar.death - 1e-9) then
            Some(s"${bar.birth}..${bar.death}: a boundary before its death")
          else None
      yield s"seed $seed: $message"
      failures.take(2) must beEmpty
    }

  // ---------------------------------------------------------------------------------------------------------
  // The plug-in: what the engine asks of a lister, and what it can tell when the lister fails.
  // ---------------------------------------------------------------------------------------------------------

  private class Recording(inner: UncrowdedLister) extends UncrowdedLister:
    val asked = scala.collection.mutable.ArrayBuffer.empty[(Int, Double)]
    def list(geometry: CechGeometry, size: Int, maxRadius: Double): Array[Array[Int]] =
      asked += ((size, maxRadius))
      inner.list(geometry, size, maxRadius)

  "the engine asks the lister once for each size from 2 to the degree plus 2 vertices, with the threshold as the radius" >> {
    val recording = new Recording(UncrowdedLister.BruteForce)
    general(cloud(10, 4, 5L), 2, Coefficients(17), Some(0.8), recording)
    recording.asked.toSeq must beEqualTo(Seq((2, 0.8), (3, 0.8), (4, 0.8)))
  }

  "a lister that lists no edges is caught when a gradient path ends at one, naming the lister" >> {
    val noEdges = new UncrowdedLister:
      override def name = "NoEdges"
      def list(geometry: CechGeometry, size: Int, maxRadius: Double) =
        if size == 2 then Array.empty[Array[Int]] else UncrowdedLister.BruteForce.list(geometry, size, maxRadius)
    general(cloud(10, 3, 2L), 2, Coefficients(17), None, noEdges) must throwWith[IllegalStateException](
      "NoEdges did not list"
    )
  }

  "a lister that lists a crowded simplex is caught" >> {
    val crowded = new UncrowdedLister:
      override def name = "Crowded"
      def list(geometry: CechGeometry, size: Int, maxRadius: Double) =
        val real = UncrowdedLister.BruteForce.list(geometry, size, maxRadius)
        if size != 2 then real
        else
          // The longest pair of points has other points in its ball.
          val longest = (for a <- 0 until geometry.size; b <- a + 1 until geometry.size yield Array(a, b))
            .maxBy(e => geometry.squaredDistance(e(0), geometry.points(e(1))))
          real :+ longest
    general(cloud(10, 3, 2L), 2, Coefficients(17), None, crowded) must throwWith[IllegalStateException](
      "Crowded listed"
    )
  }

  // ---------------------------------------------------------------------------------------------------------
  // Clouds with ties.
  // ---------------------------------------------------------------------------------------------------------

  "a lattice, equal points and cocircular points are refused by name" >> {
    val grid = Array.tabulate(9)(i => Array((i % 3).toDouble, (i / 3).toDouble))
    val square = Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(1.0, 1.0), Array(0.0, 1.0), Array(0.4, 0.3))
    val twins = Array(Array(0.0, 0.0), Array(1.0, 0.5), Array(1.0, 0.5), Array(0.3, 0.9))
    val ring = Coefficients(17)
    import ring.given
    (VelocechGeneral.run[ring.C](grid, 2) must throwA[Velocech.DegenerateInput]) and
      (VelocechGeneral.run[ring.C](square, 2) must throwA[Velocech.DegenerateInput]) and
      (VelocechGeneral.run[ring.C](twins, 1) must throwA[Velocech.DegenerateInput])
  }

  "a threshold keeps the simplices that are born by it, and the essential bars are cut off at it" >> {
    val points = cloud(12, 3, 4L)
    val ring = Coefficients(17)
    val all = general(points, 2, ring)
    val cut = general(points, 2, ring, Some(0.6))
    val essentialAtCut = cut.filter(_._3.isInfinite)
    (cut.forall((_, b, _) => b <= 0.6e8 + 1) must beTrue) and (essentialAtCut.nonEmpty must beTrue) and
      (all.count(_._3.isInfinite) must be_<=(essentialAtCut.size))
  }
