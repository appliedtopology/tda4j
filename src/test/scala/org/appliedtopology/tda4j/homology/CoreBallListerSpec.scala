package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.specs2.mutable

/** The core-ball lister: the contract of every lister, and the claims of its own proof (`UncrowdedLister.CoreBall`).
  *
  * The proof says that every uncrowded simplex of dimension `k` has a facet whose circumscribed ball, shrunk to
  * `sqrt((k - 1) / (k + 1))` of its radius, holds no point of the cloud. The examples check it on the brute-force sets,
  * check the inequality it rests on (a centred simplex has a facet within `R / k` of its circumcentre) on random and on
  * nearly regular simplices, and check that a ratio above the proved one loses simplices, which the contract catches:
  * an unsound lister is a failing spec, not a quiet error.
  */
class CoreBallListerSpec extends UncrowdedListerContract:
  def lister: UncrowdedLister = UncrowdedLister.CoreBall()

  private val coreBall = UncrowdedLister.CoreBall()

  private def clouds: Seq[Array[Array[Double]]] =
    for
      (dim, n) <- Seq((3, 40), (4, 36), (6, 30))
      seed <- 0L until TestPlatform.perPlatform(jvm = 2L, js = 1L)
    yield UncrowdedOracle.cloud(n, dim, 31L * dim + seed)

  "every uncrowded simplex has a facet among the sources" >> {
    val failures = for
      points <- clouds
      size <- 3 to math.min(points(0).length + 1, 5)
      geometry = new CechGeometry(points)
      sources = coreBall.sources(geometry, size, Double.PositiveInfinity).map(_.toSeq).toSet
      simplex <- UncrowdedOracle.uncrowded(points, size)
      if !simplex.indices.exists(i => sources.contains(simplex.patch(i, Nil, 1)))
    yield s"R^${points(0).length}, $size vertices: $simplex has no facet among ${sources.size} sources"
    failures.take(2) must beEmpty
  }

  "the best facet of an uncrowded simplex passes the core test at the proved ratio, and the sources are far fewer than all facets" >> {
    val points = UncrowdedOracle.cloud(60, 6, 5L)
    val geometry = new CechGeometry(points)
    val all = (0 until 60).combinations(3).size
    val sources = coreBall.sources(geometry, 4, Double.PositiveInfinity)
    val uncrowded = UncrowdedOracle.uncrowded(points, 4)
    // Tetrahedra: ratio sqrt(2/4); every one has a facet that passes, and fewer than a third of the triangles do.
    val covered =
      uncrowded.forall(s => s.indices.exists(i => geometry.passesCore(s.patch(i, Nil, 1).toArray, math.sqrt(0.5))))
    (covered must beTrue) and (sources.length must be_<(all / 3))
  }

  "a centred simplex has a facet within R / k of its circumcentre (Euler's inequality, which the ratio rests on)" >> {
    val rng = new scala.util.Random(3)
    val failures = for
      k <- 2 to 6
      sigma <- Seq(1.0, 0.0, 0.05, 0.3)
      trial <- 0 until TestPlatform.perPlatform(jvm = 4000, js = 400)
      points =
        if sigma == 1.0 then Array.fill(k + 1)(Array.fill(k)(rng.nextGaussian()))
        else
          Array.tabulate(k + 1)(i =>
            Array.tabulate(k + 1)(j => (if i == j then 1.0 else 0.0) + sigma * rng.nextGaussian())
          )
      geometry = new CechGeometry(points)
      vertices = Array.tabulate(k + 1)(identity)
      c = geometry.circum(vertices)
      if c.ok && c.barycentric.forall(_ > 1e-9)
      closest = vertices.indices.map { i =>
        val facet = geometry.circum(vertices.patch(i, Nil, 1))
        math.sqrt(c.centre.indices.map(a => (c.centre(a) - facet.centre(a)) * (c.centre(a) - facet.centre(a))).sum)
      }.min
      if closest * k > math.sqrt(c.squaredRadius) * (1 + 1e-9)
    yield s"k = $k, sigma = $sigma: nearest facet at $closest, R / k = ${math.sqrt(c.squaredRadius) / k}"
    failures.take(2) must beEmpty
  }

  "a ratio above the proved one loses simplices, and the contract's oracle sees it" >> {
    val tooLarge = UncrowdedLister.CoreBall(_ => 0.995)
    val lost = for
      points <- clouds
      size <- 3 to math.min(points(0).length + 1, 4)
      geometry = new CechGeometry(points)
      found = tooLarge.list(geometry, size, Double.PositiveInfinity).map(_.toSeq).toSet
      missing = UncrowdedOracle.uncrowded(points, size) -- found
      if missing.nonEmpty
    yield missing.size
    lost must not(beEmpty)
  }

  "a simplex whose facets are all crowded is still listed: the equilateral triangle with a point beyond each edge" >> {
    val triangle = Array.tabulate(3)(i => Array(math.cos(2 * math.Pi * i / 3), math.sin(2 * math.Pi * i / 3)))
    val outside = Array.tabulate(3)(i =>
      Array(1.2 * math.cos(2 * math.Pi * i / 3 + math.Pi / 3), 1.2 * math.sin(2 * math.Pi * i / 3 + math.Pi / 3))
    )
    val geometry = new CechGeometry(triangle ++ outside)
    val edges = Seq(Array(0, 1), Array(1, 2), Array(0, 2))
    val listed = coreBall.list(geometry, 3, Double.PositiveInfinity).map(_.toSeq).toSet
    (edges.map(geometry.isUncrowded) must beEqualTo(Seq(false, false, false))) and
      (geometry.isUncrowded(Array(0, 1, 2)) must beTrue) and
      (listed must contain(Seq(0, 1, 2)))
  }
