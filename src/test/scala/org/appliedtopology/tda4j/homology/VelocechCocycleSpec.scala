package org.appliedtopology.tda4j

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable

/** Cocycle representatives of `Engine.Velocech` (degrees 0 and 1). They come from the coboundaries of the birth edges,
  * reduced youngest first, with the crowded edges as apparent pairs, and must be what persistent cohomology of the Cech
  * stream gives, cell for cell and coefficient for coefficient: a wrong sign, a wrong order of two triangles of one
  * value, or a crowded edge left out of the reduction changes a coefficient or a cell somewhere.
  */
class VelocechCocycleSpec extends mutable.Specification:

  private def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

  private def noisyCircle(n: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.tabulate(n) { i =>
      val angle = 2 * math.Pi * i / n + 0.2 * rng.nextGaussian()
      val radius = 1 + 0.35 * rng.nextGaussian()
      Array(radius * math.cos(angle), radius * math.sin(angle))
    }

  private def diagram(
    points: Array[Array[Double]],
    p: Int,
    engine: Persistence.Engine,
    max: Option[Double] = None
  ) =
    Persistence(
      points,
      maxDimension = 1,
      complex = Cech,
      characteristic = p,
      maxFiltrationValue = max,
      engine = engine,
      representatives = Representatives.Cocycles
    )

  private def residues[C: Field as field](terms: Seq[(Simplex[Int], C)], p: Int): Seq[(Seq[Int], Int)] =
    terms
      .map((cell, c) => (cell.underlying.toSeq, Math.floorMod(math.rint(field.toDouble(c)).toInt, p)))
      .filter(_._2 != 0)
      .sortBy(_._1.toString)

  /** Every bar by (dimension, birth, death) rounded to 1e-8, with its cocycle as (vertices, coefficient mod p). */
  private def keyed(d: PersistenceDiagram[Simplex[Int]], p: Int) =
    import d.given
    d.bars
      .map { bar =>
        val (_, birth, death) = bar.toTriple
        ((bar.dim, math.rint(birth * 1e8), math.rint(death * 1e8)), residues(bar.representative.terms.toSeq, p))
      }
      .sortBy(entry => (entry._1.toString, entry._2.toString))

  private def sameAsCohomology(points: Array[Array[Double]], p: Int, max: Option[Double] = None): Option[String] =
    val (velocech, cohomology) =
      (diagram(points, p, Persistence.Engine.Velocech, max), diagram(points, p, Persistence.Engine.Cohomology, max))
    val (v, c) = (keyed(velocech, p), keyed(cohomology, p))
    if v.size != c.size then Some(s"${v.size} bars against ${c.size}")
    else
      v.zip(c)
        .find((a, b) => a != b)
        .map((a, b) => s"p = $p, ${points.length} points, bar ${a._1}:\n  velocech   ${a._2}\n  cohomology ${b._2}")

  "random clouds in R^2, R^3, R^5 and R^8 have the cohomology engine's cocycles over Z/2, Z/3 and Z/17" >> {
    val failures = for
      dim <- Seq(2, 3, 5, 8)
      seed <- 0L until TestPlatform.perPlatform(jvm = 12L, js = 2L)
      p <- Seq(2, 3, 17)
      message <- sameAsCohomology(cloud(8 + (seed % 9).toInt, dim, 500 * dim + seed), p)
    yield s"R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "small planar clouds, where several points lie in the ball on one edge and the triangles on it tie" >> {
    // A crowded edge pairs with the oldest of the triangles of its own value; the reduction must take that triangle
    // as the one its coboundary leads with. A refusal counts as a failure here, since these clouds have no ties.
    val failures = for
      seed <- 0L until TestPlatform.perPlatform(jvm = 300L, js = 12L)
      n = 6 + (seed % 3).toInt
      message <-
        try sameAsCohomology(cloud(n, 2, 7L * seed + n + 2000), 17)
        catch case e: Velocech.DegenerateInput => Some(e.getMessage)
    yield s"seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "noisy circles, which have several loops born and dying in different places, and a threshold" >> {
    val failures = for
      seed <- 0L until TestPlatform.perPlatform(jvm = 14L, js = 3L)
      p <- Seq(3, 17)
      max <- Seq(None, Some(0.45))
      message <- sameAsCohomology(noisyCircle(12 + (seed % 5).toInt, 900 + seed), p, max)
    yield s"seed $seed, max $max: $message"
    failures.take(2) must beEmpty
  }

  // ---------------------------------------------------------------------------------------------------------
  // What a cocycle has to be, checked on every triangle of the Cech stream's own values: the coboundary of the
  // cocycle of a bar [b, d) is zero on every triangle before d and not zero on one of value d, its edges are no
  // older than the birth edge, and an essential cocycle is a cocycle of the whole complex.
  // ---------------------------------------------------------------------------------------------------------

  private def isCocycle(
    points: Array[Array[Double]],
    p: Int,
    tamper: (Map[Vector[Int], Int], Int, Double, Simplex[Int] => Double) => Map[Vector[Int], Int] = (phi, _, _, _) =>
      phi
  ): Option[String] =
    val ms = EuclideanMetricSpace(points)
    val value = CechFiltration(ms)
    val d = diagram(points, p, Persistence.Engine.Velocech)
    import d.given
    val n = points.length
    d.bars.iterator
      .flatMap { bar =>
        val phi = tamper(
          residues(bar.representative.terms.toSeq, p).map((v, c) => (v.toVector, c)).toMap,
          n,
          bar.death,
          value
        )
        def edge(a: Int, b: Int) = phi.getOrElse(Vector(a, b), 0)
        def vertex(a: Int) = phi.getOrElse(Vector(a), 0)
        val deaths = bar.upper.toString
        val finite = bar.death.isFinite
        if bar.dim == 0 then
          val edges = for a <- 0 until n; b <- a + 1 until n yield (a, b, value(Simplex(a, b)))
          val before = edges.filter(_._3 < bar.death - 1e-9)
          val atDeath = edges.filter(e => math.abs(e._3 - bar.death) <= 1e-9)
          if before.exists((a, b, _) => Math.floorMod(vertex(b) - vertex(a), p) != 0) then
            Some(s"$bar: the coboundary is not zero before the death")
          else if finite && !atDeath.exists((a, b, _) => Math.floorMod(vertex(b) - vertex(a), p) != 0) then
            Some(s"$bar: the coboundary is zero at the death")
          else None
        else
          val triangles = for a <- 0 until n; b <- a + 1 until n; c <- b + 1 until n
          yield (a, b, c, value(Simplex(a, b, c)))
          def coboundary(a: Int, b: Int, c: Int) = Math.floorMod(edge(b, c) - edge(a, c) + edge(a, b), p)
          val before = triangles.filter(_._4 < bar.death - 1e-9)
          val atDeath = triangles.filter(t => math.abs(t._4 - bar.death) <= 1e-9)
          val early = phi.keys.filter(v => v.size == 2 && value(Simplex(v*)) < bar.birth - 1e-9)
          if before.exists((a, b, c, _) => coboundary(a, b, c) != 0) then
            Some(s"$bar: the coboundary is not zero before the death")
          else if finite && !atDeath.exists((a, b, c, _) => coboundary(a, b, c) != 0) then
            Some(s"$bar: the coboundary is zero at the death $deaths")
          else if early.nonEmpty then Some(s"$bar: edges $early are older than the birth")
          else None
      }
      .nextOption()

  "every cocycle has a zero coboundary before its bar's death and a nonzero one at it, over Z/3 and Z/17" >> {
    val inputs =
      (for
        seed <- 0L until TestPlatform.perPlatform(jvm = 10L, js = 2L)
        dim <- Seq(2, 3, 4)
      yield cloud(7 + (seed % 3).toInt, dim, 70 + seed + 10 * dim)) ++
        (for seed <- 0L until TestPlatform.perPlatform(jvm = 12L, js = 2L)
        yield noisyCircle(10 + (seed % 3).toInt, 40 + seed))
    val failures = for
      points <- inputs
      p <- Seq(3, 17)
      message <- isCocycle(points, p)
    yield message
    failures.take(2) must beEmpty
  }

  "the checker sees a cocycle with the coefficient of one edge changed, on every input" >> {
    // A mutation of the checker's own input: without it a checker that accepts everything would pass the example above.
    // The edge is one of a triangle that exists before the death, so the changed cocycle has a coboundary there.
    val inputs = (0L until 12L).map(seed => noisyCircle(10 + (seed % 3).toInt, 40 + seed))
    def bump(phi: Map[Vector[Int], Int], n: Int, death: Double, value: Simplex[Int] => Double) =
      val triangle = (for a <- 0 until n; b <- a + 1 until n; c <- b + 1 until n yield (a, b, c))
        .find((a, b, c) => value(Simplex(a, b, c)) < death - 1e-9)
      triangle.fold(phi)((a, b, _) => phi.updated(Vector(a, b), Math.floorMod(phi.getOrElse(Vector(a, b), 0) + 1, 17)))
    inputs.count(points => isCocycle(points, 17, bump).isEmpty) must beEqualTo(0)
  }

  // ---------------------------------------------------------------------------------------------------------
  // Refusals and the fallback.
  // ---------------------------------------------------------------------------------------------------------

  "a lattice, which has ties, is refused by name and computed by Auto with the cohomology engine's cocycles" >> {
    val lattice = Array.tabulate(9)(i => Array((i % 3).toDouble, (i / 3).toDouble))
    def named() = Persistence(
      lattice,
      maxDimension = 1,
      complex = Cech,
      characteristic = 17,
      engine = Persistence.Engine.Velocech,
      representatives = Representatives.Cocycles
    )
    val auto = Persistence(
      lattice,
      maxDimension = 1,
      complex = Cech,
      characteristic = 17,
      representatives = Representatives.Cocycles
    )
    (named() must throwA[Velocech.DegenerateInput]) and
      (keyed(auto, 17) must beEqualTo(keyed(diagram(lattice, 17, Persistence.Engine.Cohomology), 17)))
  }
