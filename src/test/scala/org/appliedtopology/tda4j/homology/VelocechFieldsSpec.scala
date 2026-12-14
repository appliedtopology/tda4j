package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.specs2.mutable

/** `Engine.Velocech` over every coefficient field, not only `Z/p`: the rationals and the doubles, which the engine
  * reaches through `C is Field`. The oracle is `Engine.Cohomology` on the Cech stream, bar for bar and cocycle for
  * cocycle (a field is the same on both sides).
  *
  * A sampled projective plane tells fields apart: its first homology has a `Z/2` in it, so the barcode over `Z/2` is
  * not the one over `Z/3`, `Z/5` or `Q`, which agree. An engine that computed in a fixed `Z/p` whatever the field said,
  * or inverted a pivot as `1`, would give the same barcode for every field or a wrong one for `Z/3` and `Q`.
  */
class VelocechFieldsSpec extends mutable.Specification:

  private def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

  /** `n` random points of the projective plane, embedded in R^5 by the Veronese map. */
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
    representatives: Representatives = Representatives.Cocycles
  ) =
    Persistence(
      points,
      maxDimension = 1,
      complex = Cech,
      coefficients = coefficients,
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

  private def barsOnly(k: Keyed) = k.map(_._1)

  private def sameAsCohomology(points: Array[Array[Double]], coefficients: Coefficients): Option[String] =
    val v = keyed(diagram(points, coefficients, Persistence.Engine.Velocech))
    val c = keyed(diagram(points, coefficients, Persistence.Engine.Cohomology))
    if v.size != c.size then Some(s"${v.size} bars against ${c.size}")
    else
      v.zip(c)
        .find((a, b) => a != b)
        .map((a, b) => s"${points.length} points, bar ${a._1}:\n  velocech   ${a._2}\n  cohomology ${b._2}")

  "over the rationals and the doubles, random clouds have the cohomology engine's bars and cocycles" >> {
    val failures = for
      dim <- Seq(2, 3, 5)
      seed <- 0L until TestPlatform.perPlatform(jvm = 10L, js = 2L)
      (name, field) <- Seq("Q" -> Coefficients.Rationals, "R" -> Coefficients(0))
      message <- sameAsCohomology(cloud(8 + (seed % 9).toInt, dim, 700 * dim + seed), field)
    yield s"$name, R^$dim, seed $seed: $message"
    failures.take(2) must beEmpty
  }

  "a sampled projective plane has another barcode over Z/2 than over Z/3, Z/5 and Q, which agree, and the engine finds each" >> {
    val seeds = TestPlatform.perPlatform(jvm = Seq(1L, 2L, 3L), js = Seq(1L))
    val failures = for
      seed <- seeds
      points = projectivePlane(60, seed)
      (name, field) <- Seq(
        "Z/2" -> Coefficients(2),
        "Z/3" -> Coefficients(3),
        "Z/5" -> Coefficients(5),
        "Q" -> Coefficients.Rationals
      )
      message <- sameAsCohomology(points, field)
    yield s"$name, seed $seed: $message"
    val differences = for
      seed <- seeds
      points = projectivePlane(60, seed)
      by = (field: Coefficients) => barsOnly(keyed(diagram(points, field, Persistence.Engine.Velocech)))
      (z2, z3, z5, q) = (by(Coefficients(2)), by(Coefficients(3)), by(Coefficients(5)), by(Coefficients.Rationals))
      wrong <-
        (if z2 == z3 then Some(s"seed $seed: Z/2 and Z/3 gave the same bars") else None).toSeq ++
          (if z3 != z5 then Some(s"seed $seed: Z/3 and Z/5 gave different bars") else None).toSeq ++
          (if z3 != q then Some(s"seed $seed: Z/3 and Q gave different bars") else None).toSeq
    yield wrong
    (failures.take(2) must beEmpty).and(differences.take(2) must beEmpty)
  }

  "cycles over the rationals are exact: a bar of degree 1 is a cycle, a finite bar of degree 0 a difference of points" >> {
    val failures = for
      seed <- 0L until TestPlatform.perPlatform(jvm = 8L, js = 2L)
      points = cloud(14, 3, 900 + seed)
      d = diagram(points, Coefficients.Rationals, Persistence.Engine.Velocech, Representatives.Cycles)
      wrong <- unclosed(d).map(m => s"seed $seed: $m")
    yield wrong
    failures.take(2) must beEmpty
  }

  /** The first bar of a diagram whose chain is not closed: the boundary at some vertex is not zero in the field. */
  private def unclosed(d: PersistenceDiagram[Simplex[Int]]): Option[String] =
    import d.given
    val field = summon[d.Coefficient is Field]
    d.bars.iterator
      .filter(bar => bar.dim == 1 || bar.toTriple._3.isFinite)
      .flatMap { bar =>
        val net = scala.collection.mutable.Map.empty[Int, d.Coefficient]
        def add(v: Int, c: d.Coefficient): Unit = net(v) = net.get(v).fold(c)(field.plus(_, c))
        bar.representative.terms.foreach { (cell, c) =>
          val vs = cell.underlying.toSeq
          if vs.size == 2 then
            add(vs(1), c)
            add(vs(0), field.negate(c))
          else add(-1, c) // a vertex: the total of the coefficients is what must vanish
        }
        if net.values.forall(field.isEqual(_, field.zero)) then None
        else Some(s"bar ${bar.toTriple} has the boundary ${net.filterNot((_, c) => field.isEqual(c, field.zero))}")
      }
      .nextOption()
