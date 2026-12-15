package org.appliedtopology.tda4j.matlab

import org.appliedtopology.tda4j.SpecThrows.throwWith
import org.specs2.mutable.Specification

/** The facade's `engine=velocech`: the bars of degrees 0, 1 and 2 of the Cech filtration, the same as
  * `engine=cohomology` on the Cech stream, with cycles that close, and a refusal (naming the option to change) wherever
  * the engine does not apply. The engine itself is `VelocechSpec`'s.
  */
class VelocechFacadeSpec extends Specification:
  private val prime = 17

  private val cloud: Array[Array[Double]] =
    val rng = new scala.util.Random(8)
    Array.fill(12)(Array.fill(3)(rng.nextGaussian()))

  private def compute(extra: String*): PersistenceResult =
    TDA4j.computeFromPoints(cloud, Array("complex", "cech", "minPersistence", "0", "prime", prime.toString) ++ extra)

  private def bars(r: PersistenceResult): List[(Int, Double, Double)] =
    r.toArray().toList.map(row => (row(0).toInt, row(1), row(2))).sortBy(t => (t._1, t._2, t._3))

  private def sameBars(actual: List[(Int, Double, Double)], expected: List[(Int, Double, Double)]): Boolean =
    actual.size == expected.size && actual.zip(expected).forall { case ((d1, b1, e1), (d2, b2, e2)) =>
      d1 == d2 && math.abs(b1 - b2) < 1e-9 && (e1 == e2 || math.abs(e1 - e2) < 1e-9)
    }

  "engine=velocech" should {
    "give the bars of the cohomology engine on the Cech stream, in degrees 0 to 2 and with no degree asked for" >> {
      val expected = bars(compute("engine", "cohomology"))
      val actual = bars(compute("engine", "velocech"))
      val upToOne = bars(compute("engine", "velocech", "maxDimension", "1"))
      sameBars(actual, expected) must beTrue
      (actual.exists(_._1 == 1) must beTrue) and (actual.exists(_._1 == 2) must beTrue) and
        sameBars(upToOne, expected.filter(_._1 <= 1)) and (upToOne.exists(_._1 == 2) must beFalse)
    }
    "give cycles of edges that close, one for each bar of degree 1" >> {
      val r = compute("engine", "velocech")
      val loops = (0 until r.size()).filter(r.dimension(_) == 1)
      loops must not(beEmpty)
      loops.forall { i =>
        val net = scala.collection.mutable.Map.empty[Int, Long].withDefaultValue(0L)
        for (edge, c) <- r.cycleVertices(i).zip(r.cycleCoefficients(i)) do
          net(edge(0)) -= c.round
          net(edge(1)) += c.round
        r.cycleVertices(i).nonEmpty && net.values.forall(v => ((v % prime) + prime) % prime == 0)
      } must beTrue
    }
    "stop at maxFiltrationValue, a Cech radius, as the cohomology engine does" >> {
      val expected = bars(compute("engine", "cohomology", "maxFiltrationValue", "0.7"))
      sameBars(bars(compute("engine", "velocech", "maxFiltrationValue", "0.7")), expected) must beTrue
    }
    "be what the facade picks for the Cech complex when the degrees asked for are at most 2 and no engine is named" >> {
      def cycles(r: PersistenceResult) =
        (0 until r.size()).map(i => (r.cycleVertices(i).map(_.toList).toList, r.cycleCoefficients(i).toList)).toList
      val velocech = compute("engine", "velocech")
      val cohomology = compute("engine", "cohomology")
      val auto = compute()
      // Same bars, different cycles: the cycles say which engine ran.
      (cycles(velocech) must not(beEqualTo(cycles(cohomology)))) and
        (cycles(auto) must beEqualTo(cycles(velocech))) and
        (cycles(compute("maxDimension", "0")).size must beGreaterThan(0)) and
        (cycles(compute("maxDimension", "1")) must beEqualTo(
          cycles(compute("maxDimension", "1", "engine", "velocech"))
        )) and
        (bars(compute()).exists(_._1 == 2) must beTrue) and
        (cycles(compute("engine", "cohomology")) must beEqualTo(cycles(cohomology))) and
        (cycles(compute("includeZeroLength", "true")) must not(beEqualTo(cycles(velocech)))) and
        // Degree 3 is the cohomology engine's.
        (cycles(compute("maxDimension", "3")) must beEqualTo(
          cycles(compute("maxDimension", "3", "engine", "cohomology"))
        ))
    }
    "give the cocycles of the cohomology engine with representativeType=cocycles, by name and when the facade picks it" >> {
      def keyed(r: PersistenceResult) =
        r.toArray()
          .toList
          .zipWithIndex
          .map { (row, i) =>
            val terms = r
              .cycleVertices(i)
              .zip(r.cycleCoefficients(i))
              .map((v, c) => (v.toList, Math.floorMod(c.round.toInt, prime)))
              .filter(_._2 != 0)
              .toList
              .sortBy(_._1.toString)
            ((row(0).toInt, math.rint(row(1) * 1e8), math.rint(row(2) * 1e8)), terms)
          }
          .sortBy(x => (x._1.toString, x._2.toString))
      val cohomology = keyed(compute("engine", "cohomology", "representativeType", "cocycles"))
      val named = keyed(compute("engine", "velocech", "representativeType", "cocycles"))
      val auto = keyed(compute("representativeType", "cocycles"))
      (named.size must beGreaterThan(0)) and (named.exists(
        _._1._1 == 2
      ) must beTrue) and (named == cohomology must beTrue) and
        (auto == cohomology must beTrue)
    }
    "give the bars of the cohomology engine over the rationals and the doubles, by name and when the facade picks it" >> {
      def sameAs(field: String): Boolean =
        val expected = bars(compute("engine", "cohomology", "field", field))
        val named = bars(compute("engine", "velocech", "field", field))
        val auto = bars(compute("field", field))
        sameBars(named, expected) && sameBars(auto, expected) && expected.exists(_._1 == 2)
      (sameAs("Q") must beTrue) and (sameAs("R") must beTrue)
    }
    "refuse what it cannot do, naming what to change" >> {
      (compute("engine", "velocech", "maxDimension", "3") must throwWith[IllegalArgumentException]("maxDimension")) and
        (TDA4j.computeFromPoints(cloud, Array("complex", "vr", "engine", "velocech")) must
          throwWith[IllegalArgumentException]("complex=cech"))
    }
  }

  "engine=velocech-general" should {
    "give the bars of the cohomology engine on the Cech stream in degrees 0 to 3, over Z, Q and R" >> {
      def sameAs(field: String, degree: String): Boolean =
        val expected = bars(compute("engine", "cohomology", "field", field, "maxDimension", degree))
        sameBars(bars(compute("engine", "velocech-general", "field", field, "maxDimension", degree)), expected)
      (sameAs("Z", "3") must beTrue) and (sameAs("Z", "1") must beTrue) and (sameAs("Q", "3") must beTrue) and
        (sameAs("R", "2") must beTrue)
    }
    "give cycles that close, and stop at maxFiltrationValue as the cohomology engine does" >> {
      val r = compute("engine", "velocech-general", "maxDimension", "3")
      val expected = bars(compute("engine", "cohomology", "maxFiltrationValue", "0.7", "maxDimension", "3"))
      val cut = bars(compute("engine", "velocech-general", "maxFiltrationValue", "0.7", "maxDimension", "3"))
      (r.size() must beGreaterThan(0)) and
        ((0 until r.size()).forall(i => r.cycleVertices(i).nonEmpty) must beTrue) and
        (sameBars(cut, expected) must beTrue)
    }
    "refuse what it cannot do, naming what to change" >> {
      (compute("engine", "velocech-general", "representativeType", "cocycles") must
        throwWith[IllegalArgumentException]("cycles only")) and
        (compute("engine", "velocech-general", "includeZeroLength", "true") must
          throwWith[IllegalArgumentException]("includeZeroLength")) and
        (TDA4j.computeFromPoints(cloud, Array("complex", "vr", "engine", "velocech-general")) must
          throwWith[IllegalArgumentException]("complex=cech"))
    }
  }
