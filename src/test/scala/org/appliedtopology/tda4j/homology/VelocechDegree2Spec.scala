package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable

/** `Engine.Velocech` in degree 2: the bars, cocycles and cycles of the Cech filtration up to tetrahedra, from the
  * uncrowded triangles.
  *
  * The oracle is `Engine.Cohomology` on the Cech stream, bar for bar and cocycle for cocycle. A crowded tetrahedron is
  * paired with one of the same value by a rule that picks one of the tied tetrahedra (the point of the ball with the
  * smallest number), and the other choice gives the same bars and different cocycles on a few clouds: those clouds are
  * here by seed, so that flipping the rule fails. A sampled projective plane has a degree-2 class over `Z/2` only,
  * which tells fields apart in degree 2 as `VelocechFieldsSpec` does in degree 1. Cycles are checked for what makes
  * them representatives: closed, no later than the birth, not a boundary before the death and one at it (or never, for
  * a bar the threshold cuts off).
  */
class VelocechDegree2Spec extends mutable.Specification:

  private def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

  private def projectivePlane(n: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n) {
      val g = Array.fill(3)(rng.nextGaussian())
      val s = math.sqrt(g.map(x => x * x).sum)
      val Array(x, y, z) = g.map(_ / s)
      Array(y * z, x * z, x * y, (x * x - y * y) / 2, (x * x + y * y - 2 * z * z) / (2 * math.sqrt(3.0)))
    }

  private def diagram(
    points: Array[Array[Double]],
    coefficients: Coefficients,
    engine: Persistence.Engine,
    max: Option[Double] = None,
    representatives: Representatives = Representatives.Cocycles
  ) =
    Persistence(
      points,
      maxDimension = 2,
      complex = Cech,
      coefficients = coefficients,
      maxFiltrationValue = max,
      engine = engine,
      representatives = representatives
    )

  private type Keyed = Seq[((Int, Double, Double), Seq[(Seq[Int], Double)])]

  /** Every bar by (dimension, birth, death) rounded to 1e-8, with its representative as (vertices, coefficient). */
  private def keyed(d: PersistenceDiagram[Simplex[Int]]): Keyed =
    import d.given
    val field = summon[d.Coefficient is Field]
    d.bars
      .map { bar =>
        val (_, birth, death) = bar.toTriple
        val terms = bar.representative.terms.toSeq
          .map((cell, c) => (cell.underlying.toSeq, math.rint(field.toDouble(c) * 1e6) / 1e6))
          .filter(_._2 != 0.0)
          .sortBy(_._1.toString)
        ((bar.dim, math.rint(birth * 1e8), math.rint(death * 1e8)), terms)
      }
      .sortBy(entry => (entry._1.toString, entry._2.toString))

  /** The bars by (dimension, birth, death) rounded to 1e-8, without reading the representatives. */
  private def bars(d: PersistenceDiagram[Simplex[Int]]): Seq[(Int, Double, Double)] =
    d.bars
      .map { bar =>
        val (_, birth, death) = bar.toTriple
        (bar.dim, math.rint(birth * 1e8), math.rint(death * 1e8))
      }
      .sortBy(_.toString)

  private def sameAsCohomology(
    points: Array[Array[Double]],
    coefficients: Coefficients,
    max: Option[Double] = None
  ): Option[String] =
    val v = keyed(diagram(points, coefficients, Persistence.Engine.Velocech, max))
    val c = keyed(diagram(points, coefficients, Persistence.Engine.Cohomology, max))
    if v.size != c.size then Some(s"${v.size} bars against ${c.size}")
    else
      v.zip(c)
        .find((a, b) => a != b)
        .map((a, b) => s"${points.length} points, bar ${a._1}:\n  velocech   ${a._2}\n  cohomology ${b._2}")

  /** The difference between the engines' bars, or `None`; `refused` when Velocech says the cloud stays degenerate. */
  private def sameBarsAsCohomology(
    points: Array[Array[Double]],
    p: Int,
    max: Option[Double] = None,
    refused: => Option[String] = Some("Velocech refused the cloud")
  ): Option[String] =
    val c = diagram(points, Coefficients(p), Persistence.Engine.Cohomology, max, Representatives.Cycles)
    try
      val v = diagram(points, Coefficients(p), Persistence.Engine.Velocech, max, Representatives.Cycles)
      if bars(v) == bars(c) then None else Some(s"p = $p, ${points.length} points: ${bars(v)} against ${bars(c)}")
    catch case _: Velocech.DegenerateInput => refused

  "random clouds in R^2 to R^6 have the cohomology engine's bars and cocycles over Z/2, Z/3 and Z/17, with and without a threshold" >> {
    val failures = for
      (dim, n) <- Seq((2, 12), (3, 14), (4, 14), (6, 14))
      seed <- 0L until TestPlatform.perPlatform(jvm = 6L, js = 1L)
      p <- Seq(2, 3, 17)
      max <- Seq(None, Some(0.9))
      message <- sameAsCohomology(cloud(n, dim, 100L * dim + seed), Coefficients(p), max)
    yield s"R^$dim, seed $seed, Z/$p, $max: $message"
    failures.take(2) must beEmpty
  }

  "the clouds where the other choice among tied tetrahedra gives other cocycles have the cohomology engine's" >> {
    // (dimension, points, seed): the seeds are `100 * dimension + s`, from a grid of 1,440 runs of which 12 told the
    // two rules apart.
    val pinned = Seq((3, 16, 304L), (3, 16, 337L), (5, 18, 530L))
    val failures = for
      (dim, n, seed) <- pinned
      p <- Seq(2, 3, 17)
      message <- sameAsCohomology(cloud(n, dim, seed), Coefficients(p))
    yield s"R^$dim, seed $seed, Z/$p: $message"
    failures.take(2) must beEmpty
  }

  "clustered, thin and surface clouds, where many triangles are crowded, have the cohomology engine's bars" >> {
    val rng = new scala.util.Random(31)
    val clustered = Array.tabulate(14)(i => Array.fill(3)(rng.nextGaussian() * 0.05 + (i % 3) * 2.0))
    val thin = Array.tabulate(12)(i => Array(i * 1.0 + rng.nextDouble() * 0.2, rng.nextDouble() * 0.3))
    def noisy(x: Double) = x + 0.02 * rng.nextGaussian()
    val torus = Array.fill(TestPlatform.perPlatform(jvm = 22, js = 14)) {
      val (a, b) = (rng.nextDouble() * 2 * math.Pi, rng.nextDouble() * 2 * math.Pi)
      Array(noisy(math.cos(a)), noisy(math.sin(a)), noisy(math.cos(b)), noisy(math.sin(b)))
    }
    val sphere = Array.fill(TestPlatform.perPlatform(jvm = 20, js = 14)) {
      val v = Array.fill(4)(rng.nextGaussian())
      val norm = math.sqrt(v.map(x => x * x).sum)
      v.map(_ / norm)
    }
    val failures = for
      (name, points) <- Seq(
        "clustered" -> clustered,
        "thin" -> thin,
        "torus in R^4" -> torus,
        "sphere in R^4" -> sphere
      )
      p <- Seq(2, 17)
      message <- sameBarsAsCohomology(points, p)
    yield s"$name: $message"
    failures must beEmpty
  }

  // Lattices have ties among distances and quadruples on a circle or a sphere. Degree 2 does not move the cloud (a moved
  // 3 x 3 grid gave two essential bars of degree 2 that the plane does not have), so the engine says so and `Auto`
  // computes it with the cohomology engine. Whatever it does say must be the cohomology engine's bars.
  "degenerate inputs are refused or have the cohomology engine's bars, and Auto gives the cohomology engine's" >> {
    def grid(w: Int, h: Int) = Array.tabulate(w * h)(k => Array((k % w).toDouble, (k / w).toDouble))
    val inputs: Seq[(String, Array[Array[Double]])] = Seq(
      "3 x 3 grid" -> grid(3, 3),
      "cube corners" -> Array.tabulate(8)(k =>
        Array((k & 1).toDouble, ((k >> 1) & 1).toDouble, ((k >> 2) & 1).toDouble)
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
      "two equal points and three more" ->
        Array(Array(0.0, 0.0), Array(0.0, 0.0), Array(1.0, 0.0), Array(0.5, 0.9), Array(2.0, 0.4)),
      "collinear and one off the line" ->
        Array(Array(0.0, 0.0), Array(1.0, 0.0), Array(2.0, 0.0), Array(3.0, 0.0), Array(1.5, 1.0)),
      "cross-polytope in R^4" -> Array.tabulate(8)(k =>
        Array.tabulate(4)(i => if i == k / 2 then if k % 2 == 0 then 1.0 else -1.0 else 0.0)
      )
    )
    val failures = for
      (name, points) <- inputs
      p <- Seq(2, 3, 17)
      message <- sameBarsAsCohomology(points, p, refused = None)
      if message.nonEmpty
    yield s"$name: $message"
    val autoFailures = for
      (name, points) <- inputs
      auto = Persistence(points, complex = Cech, characteristic = 17)
      cohomology = Persistence(points, complex = Cech, characteristic = 17, engine = Persistence.Engine.Cohomology)
      if bars(auto) != bars(cohomology)
    yield s"$name: Auto gave other bars than the cohomology engine"
    val refused = inputs.filter { (_, points) =>
      try
        diagram(points, Coefficients(17), Persistence.Engine.Velocech, None, Representatives.Cycles)
        false
      catch case _: Velocech.DegenerateInput => true
    }
    (failures must beEmpty) and (autoFailures must beEmpty) and
      // The grid is among those it refuses, and says what to do.
      (refused.map(_._1) must contain("3 x 3 grid"))
  }

  "over the rationals and the doubles, random clouds have the cohomology engine's bars and cocycles" >> {
    val failures = for
      dim <- Seq(3, 5)
      seed <- 0L until TestPlatform.perPlatform(jvm = 4L, js = 1L)
      (name, field) <- Seq("Q" -> Coefficients.Rationals, "R" -> Coefficients(0))
      message <- sameAsCohomology(cloud(12, dim, 800L * dim + seed), field)
    yield s"$name, R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "a sampled projective plane has a long bar of degree 2 over Z/2 only, and the engine finds it over each field" >> {
    val seeds = TestPlatform.perPlatform(jvm = Seq(1L, 2L, 3L), js = Seq(1L))
    def long2(points: Array[Array[Double]], field: Coefficients) =
      bars(diagram(points, field, Persistence.Engine.Velocech, None, Representatives.Cycles))
        .filter(b => b._1 == 2 && b._3 - b._2 > 0.02e8)
    val failures = for
      seed <- seeds
      points = projectivePlane(40, seed)
      (z2, z3, z5, q) = (
        long2(points, Coefficients(2)),
        long2(points, Coefficients(3)),
        long2(points, Coefficients(5)),
        long2(points, Coefficients.Rationals)
      )
      wrong <-
        (if z2.size != 1 then Some(s"seed $seed: Z/2 has ${z2.size} long bars of degree 2, not 1") else None).toSeq ++
          (if z3.nonEmpty then Some(s"seed $seed: Z/3 has a long bar of degree 2") else None).toSeq ++
          (if z5.nonEmpty then Some(s"seed $seed: Z/5 has a long bar of degree 2") else None).toSeq ++
          (if q.nonEmpty then Some(s"seed $seed: Q has a long bar of degree 2") else None).toSeq
    yield wrong
    // The oracle agrees with it, over Z/2 (the long bar) and over Q (none).
    val oracle = for
      field <- Seq(Coefficients(2), Coefficients.Rationals)
      message <- sameAsCohomology(projectivePlane(TestPlatform.perPlatform(jvm = 40, js = 30), 1L), field)
    yield message
    (failures.take(2) must beEmpty) and (oracle.take(1) must beEmpty)
  }

  // ---------------------------------------------------------------------------------------------------------
  // Cycles.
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

  /** Whether the triangle chain `cycle` is in the span of the boundaries of the tetrahedra of Cech value at most `t`.
    */
  private def isBoundaryAt[C: Field as field](ms: EuclideanMetricSpace, cycle: Seq[(Seq[Int], C)], t: Double): Boolean =
    val value = CechFiltration(ms)
    val tetrahedra = (0 until ms.size).combinations(4).filter(s => value(Simplex(s*)) <= t).toSeq
    val boundaries = tetrahedra.map(s => boundary(Seq(s -> field.one)))
    val basis = (boundaries.flatMap(_.keys) ++ cycle.map(_._1)).distinct.toIndexedSeq
    def row(m: Map[Seq[Int], C]): Seq[C] = basis.map(m.getOrElse(_, field.zero))
    val rows = boundaries.map(row)
    LinearAlgebra.rank(rows :+ row(cycle.toMap)) == LinearAlgebra.rank(rows)

  /** The middles of the degree-2 bars that are not tiny, by birth. */
  private def middlesOfBars(points: Array[Array[Double]]): Seq[Double] =
    val coefficients = Coefficients(17)
    import coefficients.given
    Velocech
      .run[coefficients.C](points, 2, None, cocycles = false)
      .bars
      .filter(b => b.dim == 2 && b.death - b.birth > 0.03)
      .sortBy(_.birth)
      .map(b => (b.birth + b.death) / 2)

  /** The first degree-2 bar of the run whose cycle is not a cycle of triangles no later than the birth, or is a
    * boundary before the death, or not one at it (when the bar is finite).
    */
  private def faithful(points: Array[Array[Double]], p: Int, max: Option[Double]): Option[String] =
    val coefficients = Coefficients(p)
    import coefficients.given
    val ms = EuclideanMetricSpace(points)
    val value = CechFiltration(ms)
    val triangles = (0 until ms.size).combinations(3).map(s => value(Simplex(s*))).toSeq
    Velocech
      .run[coefficients.C](points, 2, max, cocycles = false)
      .bars
      .iterator
      .filter(_.dim == 2)
      .flatMap { bar =>
        val terms = bar.cycle().toSeq.map((vertices, c) => (vertices.toSeq, c))
        val finite = bar.death.isFinite
        val limit = if finite then bar.death else max.get
        val before = (triangles.filter(_ < limit - 1e-9) :+ bar.birth).max
        val later = terms.filter((vertices, _) => value(Simplex(vertices*)) > bar.birth + 1e-9)
        if terms.isEmpty then Some(s"$bar: empty representative")
        else if boundary(terms).nonEmpty then Some(s"${bar.birth}..${bar.death}: not a cycle")
        else if later.nonEmpty then
          Some(s"${bar.birth}..${bar.death}: triangles ${later.map(_._1)} are later than the birth")
        else if isBoundaryAt(ms, terms, if finite then before else limit) then
          Some(s"${bar.birth}..${bar.death}: a boundary before its death")
        else if finite && !isBoundaryAt(ms, terms, bar.death + 1e-9) then
          Some(s"${bar.birth}..${bar.death}: not a boundary at its death")
        else None
      }
      .nextOption()

  "every degree-2 representative is a cycle of triangles no later than the birth, not a boundary before the death and a " +
    "boundary at it, over Z/17 and Z/2, for the finite bars and for the bars a threshold in the middle of them makes essential" >> {
      val failures = for
        (dim, n) <- Seq((2, 11), (3, 12), (4, 12))
        seed <- 0L until TestPlatform.perPlatform(jvm = 4L, js = 1L)
        p <- Seq(2, 17)
        points = cloud(n, dim, 100L * dim + seed)
        // Thresholds in the middle of the bars, so that those bars stay open; and none.
        middles = middlesOfBars(points)
        max <- None +: middles.take(2).map(Some(_))
        message <- faithful(points, p, max)
      yield s"R^$dim, seed $seed, Z/$p, $max: $message"
      failures.take(2) must beEmpty
    }

  // ---------------------------------------------------------------------------------------------------------
  // What Auto does with degree 2, and what the engine refuses.
  // ---------------------------------------------------------------------------------------------------------

  "Auto takes the Cech complex of points in degree 2 and by default, and gives the engine's cycles and cocycles" >> {
    val points = cloud(16, 3, 5)
    def representatives(d: PersistenceDiagram[?]) = d.bars.map(_.representative)
    val named = diagram(points, Coefficients(17), Persistence.Engine.Velocech, None, Representatives.Cycles)
    val cohomology = diagram(points, Coefficients(17), Persistence.Engine.Cohomology, None, Representatives.Cycles)
    val auto = Persistence(points, maxDimension = 2, complex = Cech, characteristic = 17)
    val byDefault = Persistence(points, complex = Cech, characteristic = 17)
    val cocycles = Persistence(points, complex = Cech, characteristic = 17, representatives = Representatives.Cocycles)
    (representatives(named) must not(beEqualTo(representatives(cohomology)))) and
      (representatives(auto) must beEqualTo(representatives(named))) and
      (representatives(byDefault) must beEqualTo(representatives(named))) and
      (keyed(cocycles) must beEqualTo(keyed(diagram(points, Coefficients(17), Persistence.Engine.Cohomology)))) and
      (named.bars.exists(_.dim == 2) must beTrue)
  }

  "degree 3 is refused by name and left to Cohomology by Auto" >> {
    val points = cloud(10, 3, 1)
    def run(f: => Any) = f
    val auto = Persistence(points, maxDimension = 3, complex = Cech, characteristic = 17)
    val cohomology =
      Persistence(points, maxDimension = 3, complex = Cech, characteristic = 17, engine = Persistence.Engine.Cohomology)
    (run(Persistence(points, maxDimension = 3, complex = Cech, engine = Persistence.Engine.Velocech)) must
      throwWith[IllegalArgumentException]("maxDimension")) and
      ((bars(auto) == bars(cohomology)) must beTrue)
  }
