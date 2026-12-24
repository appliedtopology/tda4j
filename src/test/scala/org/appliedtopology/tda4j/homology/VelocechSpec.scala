package org.appliedtopology.tda4j

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable

/** `Engine.Velocech` (degrees 0 and 1 of the Cech filtration by reducing only the uncrowded edges and the triangles
  * that can end a bar) against the cohomology engine on the same Cech stream, which builds every triangle.
  *
  * The inputs are chosen so that the plausible wrong answers fail: a Vietoris-Rips or alpha-complex shortcut (a Cech
  * radius is not half the diameter of a triangle), a pairing that drops a bar whose death is a right or obtuse triangle
  * (the unit square: its bar dies at a right triangle that is "self-crowded"), a sign error in a column (only a
  * coefficient field with -1 /= 1 shows it, and only a cycle check sees it when every bar is a single edge), and
  * degenerate positions (lattices, cocircular points, a point on a diametral sphere, duplicates), where the
  * general-position argument of the algorithm does not apply and the engine must still return the right bars.
  */
class VelocechSpec extends mutable.Specification:

  private def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

  private def byCech(points: Array[Array[Double]], p: Int, max: Option[Double] = None) =
    Persistence(
      points,
      maxDimension = 1,
      complex = Cech,
      characteristic = p,
      maxFiltrationValue = max,
      engine = Persistence.Engine.Cohomology
    )

  private def byVelocech(points: Array[Array[Double]], p: Int, max: Option[Double] = None) =
    Persistence(
      points,
      maxDimension = 1,
      complex = Cech,
      characteristic = p,
      maxFiltrationValue = max,
      engine = Persistence.Engine.Velocech
    )

  private val order: Ordering[(Int, Double, Double)] = Ordering.by(t => (t._1, t._2, t._3))

  /** The first difference between two diagrams' bars as numbers, or `None`: same count, the same (dim, birth, death) up
    * to `tol` once both are sorted.
    */
  private def firstDifference(a: PersistenceDiagram[?], b: PersistenceDiagram[?], tol: Double = 1e-9): Option[String] =
    val (x, y) = (a.bars.map(_.toTriple).sorted(using order), b.bars.map(_.toTriple).sorted(using order))
    if x.size != y.size then Some(s"${x.size} bars against ${y.size}:\n  $x\n  $y")
    else
      x.zip(y)
        .find { case ((d1, b1, e1), (d2, b2, e2)) =>
          d1 != d2 || math.abs(b1 - b2) > tol || (e1 != e2 && math.abs(e1 - e2) > tol)
        }
        .map(pair => s"first difference $pair")

  private def agrees(points: Array[Array[Double]], p: Int, max: Option[Double] = None): Option[String] =
    firstDifference(byVelocech(points, p, max), byCech(points, p, max)).map(m => s"p = $p, ${points.length} points: $m")

  // ---------------------------------------------------------------------------------------------------------
  // Hand-derived: the corners of the unit square. H1 is born at 1/2 (the last side) and dies at sqrt(2)/2, when
  // the two right triangles on a diagonal enter. Both triangles are "self-crowded" (a diagonal's ball has the other
  // corners on its boundary), so an implementation that skips every obtuse or right triangle loses the bar.
  // ---------------------------------------------------------------------------------------------------------

  "the unit square has the bar [1/2, sqrt(2)/2) in degree 1 and no other" >> {
    val square = Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(1.0, 1.0), Array(0.0, 1.0))
    val h1 = byVelocech(square, 17).bars.filter(_.dim == 1).map(_.toTriple)
    (h1.size must beEqualTo(1)) and (h1.head._2 must beCloseTo(0.5, 1e-9)) and
      (h1.head._3 must beCloseTo(math.sqrt(2) / 2, 1e-9))
  }

  "a regular hexagon of side 1 has the bar [1/2, 1): five cocircular acute-or-right triples share one ball" >> {
    val hexagon = Array.tabulate(6)(k => Array(math.cos(k * math.Pi / 3), math.sin(k * math.Pi / 3)))
    val h1 = byVelocech(hexagon, 17).bars.filter(_.dim == 1).map(_.toTriple)
    (h1.size must beEqualTo(1)) and (h1.head._2 must beCloseTo(0.5, 1e-9)) and (h1.head._3 must beCloseTo(1.0, 1e-9))
  }

  "an equilateral triangle's loop dies at the circumradius, not at half a side" >> {
    val s = 1.0
    val triangle = Array(Array(0.0, 0.0), Array(s, 0.0), Array(s / 2, s * math.sqrt(3) / 2))
    val h1 = byVelocech(triangle, 17).bars.filter(_.dim == 1).map(_.toTriple)
    (h1.size must beEqualTo(1)) and (h1.head._2 must beCloseTo(0.5, 1e-9)) and
      (h1.head._3 must beCloseTo(s / math.sqrt(3), 1e-9))
  }

  "one, two and three points: H0 only for fewer than three, one loop-free triangle with a short side" >> {
    val one = byVelocech(Array(Array(0.0, 0.0)), 17).bars.map(_.toTriple)
    val two = byVelocech(Array(Array(0.0, 0.0), Array(2.0, 0.0)), 17).bars.map(_.toTriple).sorted(using order)
    val line = byVelocech(Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(2.0, 0.0)), 17).bars.filter(_.dim == 1)
    (one must beEqualTo(List((0, 0.0, Double.PositiveInfinity)))) and
      (two must beEqualTo(List((0, 0.0, 1.0), (0, 0.0, Double.PositiveInfinity)))) and
      (line must beEmpty)
  }

  // ---------------------------------------------------------------------------------------------------------
  // The same bars as the cohomology engine on the Cech stream.
  // ---------------------------------------------------------------------------------------------------------

  "random clouds in R^2, R^3, R^5 and R^8 have the cohomology engine's bars over Z/2, Z/3 and Z/17" >> {
    val failures = for
      dim <- Seq(2, 3, 5, 8)
      seed <- 0L until TestPlatform.perPlatform(jvm = 14L, js = 2L)
      p <- Seq(2, 3, 17)
      n = 6 + (seed % 9).toInt
      message <- agrees(cloud(n, dim, 1000 * dim + seed), p)
    yield s"R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "clustered clouds, where almost every edge is crowded, and thin ones, where almost none is" >> {
    val rng = new scala.util.Random(11)
    val clustered = Array.tabulate(14)(i => Array.fill(3)(rng.nextGaussian() * 0.05 + (i % 3) * 2.0))
    val thin = Array.tabulate(12)(i => Array(i * 1.0 + rng.nextDouble() * 0.2, rng.nextDouble() * 0.3))
    val noisyCircle = Array.tabulate(16)(i =>
      Array(math.cos(i * 0.39) + 0.02 * rng.nextGaussian(), math.sin(i * 0.39) + 0.02 * rng.nextGaussian())
    )
    val failures = for
      (name, points) <- Seq("clustered" -> clustered, "thin" -> thin, "noisy circle" -> noisyCircle)
      p <- Seq(2, 17)
      message <- agrees(points, p)
    yield s"$name: $message"
    failures must beEmpty
  }

  // Points on a surface in a higher-dimensional space: past the spacing of the sample almost every triangle has a point
  // inside its ball, and such a triangle is left out of the reduction because it cannot end a class.
  "clouds on a surface, where most triangles have a point inside their ball" >> {
    val rng = new scala.util.Random(21)
    def noisy(x: Double) = x + 0.02 * rng.nextGaussian()
    val torus = Array.fill(TestPlatform.perPlatform(jvm = 70, js = 40)) {
      val (a, b) = (rng.nextDouble() * 2 * math.Pi, rng.nextDouble() * 2 * math.Pi)
      Array(noisy(math.cos(a)), noisy(math.sin(a)), noisy(math.cos(b)), noisy(math.sin(b)))
    }
    val sphere = Array.fill(TestPlatform.perPlatform(jvm = 60, js = 35)) {
      val v = Array.fill(4)(rng.nextGaussian())
      val norm = math.sqrt(v.map(x => x * x).sum)
      v.map(_ / norm)
    }
    val plane = Array.fill(TestPlatform.perPlatform(jvm = 60, js = 35))(
      Array(rng.nextDouble(), rng.nextDouble(), 0.0, 0.0, 0.0)
    )
    val failures = for
      (name, points) <- Seq("torus in R^4" -> torus, "sphere in R^4" -> sphere, "plane in R^5" -> plane)
      p <- Seq(2, 17)
      message <- agrees(points, p)
    yield s"$name: $message"
    failures must beEmpty
  }

  // Degenerate positions: ties in lengths, points on the boundary of a diametral ball, cocircular and cospherical
  // sets, duplicates, collinear points. The algorithm's own argument assumes general position; the engine must not.
  private val degenerate: Seq[(String, Array[Array[Double]])] =
    def grid(w: Int, h: Int) = Array.tabulate(w * h)(k => Array((k % w).toDouble, (k / w).toDouble))
    Seq(
      "unit square" -> grid(2, 2),
      "3 x 3 grid" -> grid(3, 3),
      "4 x 3 grid" -> grid(4, 3),
      "cube corners" -> Array.tabulate(8)(k =>
        Array((k & 1).toDouble, ((k >> 1) & 1).toDouble, ((k >> 2) & 1).toDouble)
      ),
      // In another order the same right triangles on a common hypotenuse meet in the other order, and their rounded
      // values are the same number even after the points are moved: ties of the rounding, not of the geometry.
      "cube corners in another order" -> Array(
        Array(0.0, 0.0, 0.0),
        Array(0.0, 0.0, 1.0),
        Array(0.0, 1.0, 0.0),
        Array(0.0, 1.0, 1.0),
        Array(1.0, 1.0, 1.0),
        Array(1.0, 0.0, 0.0),
        Array(1.0, 1.0, 0.0),
        Array(1.0, 0.0, 1.0)
      ),
      "five cube corners" -> Array(
        Array(1.0, 0.0, 1.0),
        Array(1.0, 0.0, 0.0),
        Array(1.0, 1.0, 1.0),
        Array(1.0, 1.0, 0.0),
        Array(0.0, 0.0, 1.0)
      ),
      "octagon and its centre" ->
        (Array.tabulate(8)(k => Array(math.cos(k * math.Pi / 4), math.sin(k * math.Pi / 4))) :+ Array(0.0, 0.0)),
      "right angles on a diametral circle" -> Array(
        Array(0.0, 0.0),
        Array(2.0, 0.0),
        Array(1.0, 1.0),
        Array(1.0, -1.0)
      ),
      "two equal points and three more" ->
        Array(Array(0.0, 0.0), Array(0.0, 0.0), Array(1.0, 0.0), Array(0.5, 0.9), Array(2.0, 0.4)),
      "collinear and one off the line" ->
        Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(2.0, 0.0), Array(3.0, 0.0), Array(1.5, 1.0)),
      "cross-polytope in R^4" -> Array.tabulate(8)(k =>
        Array.tabulate(4)(i => if i == k / 2 then if k % 2 == 0 then 1.0 else -1.0 else 0.0)
      )
    )

  "degenerate inputs have the cohomology engine's bars over Z/2, Z/3, Z/5 and Z/17" >> {
    val failures = for
      (name, points) <- degenerate
      p <- Seq(2, 3, 5, 17)
      message <- agrees(points, p)
    yield s"$name: $message"
    failures must beEmpty
  }

  "a threshold below some deaths leaves those bars essential, and agrees with the cohomology engine" >> {
    val failures = for
      seed <- 0L until TestPlatform.perPlatform(jvm = 8L, js = 2L)
      points = cloud(12, 3, 70 + seed)
      max <- Seq(0.3, 0.6, 0.9)
      message <- agrees(points, 17, Some(max))
    yield s"seed $seed, radius $max: $message"
    failures.take(2) must beEmpty
  }

  // ---------------------------------------------------------------------------------------------------------
  // Representatives: a cycle at the birth of its bar that is a boundary exactly from the death on.
  // ---------------------------------------------------------------------------------------------------------

  private def boundary[C: Field as field](terms: Seq[(Simplex[Int], C)]): Map[Simplex[Int], C] =
    val acc = scala.collection.mutable.Map.empty[Simplex[Int], C]
    for
      (sigma, c) <- terms if sigma.underlying.size > 1
      (v, i) <- sigma.underlying.iterator.zipWithIndex
    do
      val face = (sigma.underlying - v).asSimplex
      val term = if i % 2 == 0 then c else field.negate(c)
      acc(face) = acc.get(face).fold(term)(field.plus(_, term))
    acc.filterNot((_, c) => field.isEqual(c, field.zero)).toMap

  /** Whether the edge chain `cycle` is in the span of the boundaries of the triangles of Cech value at most `t`. */
  private def isBoundaryAt[C: Field as field](
    ms: EuclideanMetricSpace,
    cycle: Seq[(Simplex[Int], C)],
    t: Double
  ): Boolean =
    val value = CechFiltration(ms)
    val triangles = (0 until ms.size).combinations(3).filter(s => value(Simplex(s*)) <= t).toSeq
    val boundaries = triangles.map(s => boundary(Seq(Simplex(s*) -> field.one)))
    val basis = (boundaries.flatMap(_.keys) ++ cycle.map(_._1)).distinct.toIndexedSeq
    def row(m: Map[Simplex[Int], C]): Seq[C] = basis.map(m.getOrElse(_, field.zero))
    val rows = boundaries.map(row)
    LinearAlgebra.rank(rows :+ row(cycle.toMap)) == LinearAlgebra.rank(rows)

  private def faithful(points: Array[Array[Double]], p: Int): Option[String] =
    val ms = EuclideanMetricSpace(points)
    val diagram = byVelocech(points, p)
    import diagram.given
    val value = CechFiltration(ms)
    if !diagram.representativesDieWithTheirBars then Some("the cycles do not die with their bars")
    else
      diagram.bars
        .filter(b => b.dim == 1)
        .iterator
        .flatMap { bar =>
          val terms = bar.representative.terms.toSeq
          val wrongEdges = terms.filterNot((e, _) => e.underlying.size == 2 && value(e) <= bar.birth + 1e-9)
          val triangleValues =
            (0 until ms.size).combinations(3).map(s => value(Simplex(s*))).filter(_ < bar.death - 1e-9)
          val justBeforeDeath = (triangleValues ++ Iterator(bar.birth)).max
          if terms.isEmpty then Some(s"$bar: empty representative")
          else if boundary(terms).nonEmpty then Some(s"$bar: not a cycle")
          else if wrongEdges.nonEmpty then Some(s"$bar: edges ${wrongEdges.map(_._1)} are later than the birth")
          else if isBoundaryAt(ms, terms, justBeforeDeath) then Some(s"$bar: a boundary at $justBeforeDeath")
          else if !isBoundaryAt(ms, terms, bar.death + 1e-9) then Some(s"$bar: not a boundary at its death")
          else None
        }
        .nextOption()

  "every degree-1 representative is a cycle of edges no later than the birth, not a boundary just before the " +
    "death and a boundary at it, over Z/17 (a sign error in a column fails here) and Z/2" >> {
      // Noisy circles carry several loops that are born and die at different places: a wrong coefficient on one edge of
      // a column changes a class there, and a cycle that looks fine as a chain stops being a boundary at the death.
      def noisyCircle(n: Int, seed: Long) =
        val rng = new scala.util.Random(seed)
        Array.tabulate(n) { i =>
          val angle = 2 * math.Pi * i / n + 0.2 * rng.nextGaussian()
          val radius = 1 + 0.35 * rng.nextGaussian()
          Array(radius * math.cos(angle), radius * math.sin(angle))
        }
      val inputs =
        (for
          seed <- 0L until TestPlatform.perPlatform(jvm = 10L, js = 2L)
          dim <- Seq(2, 3)
        yield cloud(7 + (seed % 3).toInt, dim, 50 + seed + 10 * dim)) ++
          (for seed <- 0L until TestPlatform.perPlatform(jvm = 16L, js = 3L)
          yield noisyCircle(10 + (seed % 3).toInt, 300 + seed))
      val failures = for
        points <- inputs ++ degenerate.map(_._2).filter(_.length <= 9)
        p <- Seq(2, 17)
        message <- faithful(points, p)
      yield message
      failures.take(2) must beEmpty
    }

  "the bar's cells are its birth edge and the triangle that kills it, valued at the bar's endpoints" >> {
    val points = cloud(10, 3, 5)
    val ms = EuclideanMetricSpace(points)
    val value = CechFiltration(ms)
    val diagram = byVelocech(points, 17)
    val wrong = diagram.bars.filter(_.dim == 1).flatMap { bar =>
      (bar.birthCell, bar.deathCell) match
        case (Some(e), Some(t)) =>
          if e.underlying.size == 2 && t.underlying.size == 3 && math.abs(value(e) - bar.birth) < 1e-9 &&
            math.abs(value(t) - bar.death) < 1e-9
          then None
          else Some(bar)
        case _ => Some(bar)
    }
    wrong must beEmpty
  }

  // ---------------------------------------------------------------------------------------------------------
  // What the engine refuses, and says what to do.
  // ---------------------------------------------------------------------------------------------------------

  "degrees above 2, zero-length bars and other complexes are refused with a pointer" >> {
    val points = cloud(8, 3, 1)
    def run(f: => Any) = f
    (run(Persistence(points, maxDimension = 3, complex = Cech, engine = Persistence.Engine.Velocech)) must
      throwWith[IllegalArgumentException]("maxDimension")) and
      (run(
        Persistence(
          points,
          maxDimension = 1,
          complex = Cech,
          includeZeroLength = true,
          engine = Persistence.Engine.Velocech
        )
      ) must throwWith[IllegalArgumentException]("zero-length")) and
      (run(Persistence(points, maxDimension = 1, engine = Persistence.Engine.Velocech)) must
        throwWith[IllegalArgumentException]("Cech"))
  }

  // ---------------------------------------------------------------------------------------------------------
  // Engine.Auto: the Cech complex of points in degrees 0 and 1 goes to Velocech, anything else to Cohomology.
  // ---------------------------------------------------------------------------------------------------------

  private def representatives(d: PersistenceDiagram[?]) = d.bars.map(_.representative)

  "Auto computes degrees 0 to 2 of the Cech complex of points with Velocech and every other request with Cohomology" >> {
    val points = cloud(18, 3, 5)
    val velocech = byVelocech(points, 17)
    val cohomology = byCech(points, 17)
    // The two engines have the same bars and different cycles on this cloud, which is what tells them apart here.
    val different = representatives(velocech) != representatives(cohomology)
    val auto = Persistence(points, maxDimension = 1, complex = Cech, characteristic = 17)
    val h0 = Persistence(points, maxDimension = 0, complex = Cech, characteristic = 17)
    val byDefault = Persistence(points, complex = Cech, characteristic = 17)
    val zeroLength =
      Persistence(points, maxDimension = 1, complex = Cech, characteristic = 17, includeZeroLength = true)
    val reals = Persistence(points, maxDimension = 1, complex = Cech, characteristic = 0)
    val cocycles = Persistence(
      points,
      maxDimension = 1,
      complex = Cech,
      characteristic = 17,
      representatives = Representatives.Cocycles
    )
    (different must beTrue) and
      (representatives(auto) must beEqualTo(representatives(velocech))) and
      (h0.bars.map(_.toTriple).sorted(using order) must
        beEqualTo(velocech.bars.map(_.toTriple).filter(_._1 == 0).sorted(using order))) and
      // No degree asked for: the default degrees 0..2, which Velocech does too.
      (byDefault.bars.exists(_.dim == 2) must beTrue) and
      (representatives(byDefault) must beEqualTo(
        representatives(
          Persistence(points, complex = Cech, characteristic = 17, engine = Persistence.Engine.Velocech)
        )
      )) and
      (representatives(byDefault).take(5) must not(
        beEqualTo(
          representatives(
            Persistence(points, complex = Cech, characteristic = 17, engine = Persistence.Engine.Cohomology)
          ).take(5)
        )
      )) and
      // Degree 3 is not Velocech's.
      (representatives(Persistence(points, maxDimension = 3, complex = Cech, characteristic = 17))
        .take(5) must beEqualTo(
        representatives(
          Persistence(
            points,
            maxDimension = 3,
            complex = Cech,
            characteristic = 17,
            engine = Persistence.Engine.Cohomology
          )
        ).take(5)
      )) and
      (zeroLength.bars.size must beGreaterThan(auto.bars.size)) and
      (reals.bars.nonEmpty must beTrue) and
      (cocycles.bars.nonEmpty must beTrue)
  }

  "Auto leaves a cloud above the table budget to Cohomology, a named Velocech still takes it" >> {
    def input(n: Int): Persistence.Input[Simplex[Int]] =
      Array.tabulate(n)(i => Array(i.toDouble, (i * 7 % 13).toDouble))
    def applies(n: Int) = input(n).velocechApplies(Cech, Some(1), false)
    def appliesTo(n: Int, degree: Option[Int]) = input(n).velocechApplies(Cech, degree, false)
    (applies(Velocech.AutoMaxPoints) must beTrue) and
      (applies(Velocech.AutoMaxPoints + 1) must beFalse) and
      // Degree 2 (also the default) reads a table of `8 n^2` bytes more, so it stops sooner.
      (appliesTo(Velocech.AutoMaxPointsDegree2, Some(2)) must beTrue) and
      (appliesTo(Velocech.AutoMaxPointsDegree2 + 1, Some(2)) must beFalse) and
      (appliesTo(Velocech.AutoMaxPointsDegree2, None) must beTrue) and
      (appliesTo(Velocech.AutoMaxPointsDegree2 + 1, None) must beFalse) and
      (appliesTo(10, Some(3)) must beFalse) and
      (Velocech.supports(Velocech.AutoMaxPoints + 1) must beTrue) and
      (Velocech.supports(Velocech.MaxPoints + 1) must beFalse)
  }

  /** An input of the cloud `real` whose Velocech is chosen by `Auto` and always fails with `error`. */
  private def failingVelocech(real: Persistence.Input[Simplex[Int]])(error: => Nothing) =
    new Persistence.Input[Simplex[Int]]:
      def stream(maxDimension: Int, maxFiltrationValue: Option[Double], complex: PointCloudComplex) =
        real.stream(maxDimension, maxFiltrationValue, complex)
      def scale = real.scale
      def cells = real.cells
      override def velocechApplies(
        complex: PointCloudComplex,
        maxDimension: Option[Int],
        includeZeroLength: Boolean
      ) = true
      override def velocech(
        maxDimension: Int,
        maxFiltrationValue: Option[Double],
        complex: PointCloudComplex,
        coefficients: Coefficients,
        includeZeroLength: Boolean,
        cycles: Boolean
      ) = error

  "Auto hands a cloud that Velocech finds degenerate to Cohomology, a named Velocech reports it" >> {
    val points = cloud(10, 3, 9)
    val real: Persistence.Input[Simplex[Int]] = points
    // An input whose Velocech always meets a degenerate cloud, otherwise the cloud's own.
    val refusing = failingVelocech(real)(throw new Velocech.DegenerateInput("degenerate"))
    // One that shows Auto asking Velocech for cocycles as well as cycles.
    val marked = failingVelocech(real)(throw new IllegalStateException("Velocech was asked"))
    val auto = Persistence(refusing, maxDimension = 1, complex = Cech, characteristic = 3)
    (firstDifference(auto, byCech(points, 3)) must beNone) and
      (representatives(auto) must beEqualTo(representatives(byCech(points, 3)))) and
      (Persistence(
        refusing,
        maxDimension = 1,
        complex = Cech,
        characteristic = 3,
        engine = Persistence.Engine.Velocech
      ) must throwA[Velocech.DegenerateInput]) and
      (Persistence(
        marked,
        maxDimension = 1,
        complex = Cech,
        characteristic = 3,
        representatives = Representatives.Cocycles
      ) must throwWith[IllegalStateException]("Velocech was asked"))
  }
