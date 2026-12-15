package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable

/** `Persistence(..., engine = Engine.VelocechGeneral)`: the diagram of the general-degree engine, the `lister` argument
  * that plugs a lister into it, and the refusals that name what to change. The engine is `VelocechGeneralSpec`'s.
  */
class VelocechGeneralVerbSpec extends mutable.Specification:

  private val points = UncrowdedOracle.cloud(12, 4, 21L)

  private def barsOf(d: PersistenceDiagram[Simplex[Int]]): Seq[(Int, Double, Double)] =
    d.bars.map(_.toTriple).map((k, b, e) => (k, math.rint(b * 1e8), math.rint(e * 1e8))).sortBy(_.toString)

  private def run(
    engine: Persistence.Engine,
    degree: Int = 3,
    lister: Optional[UncrowdedLister] = Optional.empty,
    representatives: Representatives = Representatives.Cycles
  ) =
    Persistence(
      points,
      maxDimension = degree,
      complex = Cech,
      characteristic = 3,
      engine = engine,
      representatives = representatives,
      lister = lister
    )

  "the verb gives the bars of the cohomology engine in degree 3, with a cycle for every bar" >> {
    val ours = run(Persistence.Engine.VelocechGeneral)
    (barsOf(ours) must beEqualTo(barsOf(run(Persistence.Engine.Cohomology)))) and
      (ours.bars.forall(_.annotation.isDefined) must beTrue) and
      (ours.bars.exists(_.dim == 3) must beTrue) and
      (ours.representatives must beSome(Representatives.Cycles))
  }

  "the representatives of the verb's diagram are cycles: their boundary is zero, over the field of the request" >> {
    val ours = run(Persistence.Engine.VelocechGeneral, degree = 2)
    import ours.given
    val closed = ours.bars.filter(_.dim >= 1).forall { bar =>
      val cycle = bar.annotation.get
      val boundary = cycle.terms.toSeq.flatMap { (cell, c) =>
        cell.underlying.toSeq.indices.map { i =>
          (
            cell.underlying.toSeq.patch(i, Nil, 1),
            if i % 2 == 0 then c else summon[ours.Coefficient is Field].negate(c)
          )
        }
      }
      boundary
        .groupMapReduce(_._1)(_._2)(summon[ours.Coefficient is Field].plus)
        .values
        .forall(
          summon[ours.Coefficient is Field].isEqual(_, summon[ours.Coefficient is Field].zero)
        )
    }
    closed must beTrue
  }

  "the lister argument chooses the lister: the brute-force reference and a recording one give the same bars, the second is asked" >> {
    val asked = scala.collection.mutable.ArrayBuffer.empty[Int]
    val recording = new UncrowdedLister:
      override def name = "Recording"
      def list(geometry: CechGeometry, size: Int, maxRadius: Double) =
        asked += size
        UncrowdedLister.BruteForce.list(geometry, size, maxRadius)
    val reference = barsOf(run(Persistence.Engine.VelocechGeneral, lister = UncrowdedLister.BruteForce))
    val plugged = barsOf(run(Persistence.Engine.VelocechGeneral, degree = 2, lister = recording))
    (reference must beEqualTo(barsOf(run(Persistence.Engine.VelocechGeneral)))) and
      (asked.toSeq must beEqualTo(Seq(2, 3, 4))) and
      (plugged must beEqualTo(barsOf(run(Persistence.Engine.Cohomology, degree = 2))))
  }

  "Auto never chooses it: degree 3 on a Cech complex is the cohomology engine's, cycle for cycle" >> {
    def cycles(d: PersistenceDiagram[Simplex[Int]]): Seq[Option[String]] = d.bars.map(_.annotation.map(_.toString))
    (cycles(run(Persistence.Engine.Auto)) == cycles(run(Persistence.Engine.Cohomology))) must beTrue
  }

  "it refuses what it cannot do, naming what to change" >> {
    (run(Persistence.Engine.VelocechGeneral, representatives = Representatives.Cocycles) must
      throwWith[IllegalArgumentException]("cycles only")) and
      (Persistence(points, maxDimension = 2, engine = Persistence.Engine.VelocechGeneral) must
        throwWith[IllegalArgumentException]("complex = Cech")) and
      (Persistence(
        points,
        maxDimension = 2,
        complex = Cech,
        engine = Persistence.Engine.VelocechGeneral,
        includeZeroLength = true
      ) must throwWith[IllegalArgumentException]("zero-length")) and
      (run(Persistence.Engine.Cohomology, lister = UncrowdedLister.BruteForce) must
        throwWith[IllegalArgumentException]("Engine.VelocechGeneral")) and
      (Persistence(
        EuclideanMetricSpace(points),
        maxDimension = 2,
        engine = Persistence.Engine.VelocechGeneral
      ) must throwA[IllegalArgumentException])
  }
