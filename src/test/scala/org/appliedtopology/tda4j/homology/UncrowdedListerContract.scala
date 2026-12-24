package org.appliedtopology.tda4j

import scala.language.experimental.modularity

import org.specs2.mutable

/** What a lister of uncrowded simplices has to satisfy, as a spec to extend: this is the template for the next lister.
  *
  * {{{
  * class MyListerSpec extends UncrowdedListerContract:
  *   def lister = MyLister()
  * }}}
  *
  * The oracle is [[UncrowdedOracle]], which decides "uncrowded" by the library's `MinimumEnclosingBall` and shares no
  * code with [[CechGeometry]] or the listers. The contract asks for exactly the oracle's set (so nothing missing,
  * nothing crowded or doubled), for the same under a radius threshold, for nothing above the dimension of the space,
  * and for the identity that holds for a complete list over every size: the uncrowded simplices are the critical cells
  * of a discrete Morse function on the full simplex on the points, so `n - (edges) + (triangles) - ... = 1`. A lister
  * that misses a simplex fails the first example on some cloud and, when it misses every size at once, the last one.
  */
abstract class UncrowdedListerContract extends mutable.Specification:

  /** The lister under test. */
  def lister: UncrowdedLister

  private def clouds: Seq[(String, Array[Array[Double]])] =
    for
      (dim, n) <- Seq((2, 16), (3, 15), (4, 14), (5, 13))
      seed <- 0L until TestPlatform.perPlatform(jvm = 3L, js = 1L)
    yield (s"R^$dim, $n points, seed $seed", UncrowdedOracle.cloud(n, dim, 100L * dim + seed))

  private def keyed(found: Array[Array[Int]]): Seq[Seq[Int]] = found.toSeq.map(_.toSeq).sortBy(_.toString)

  "lists the uncrowded simplices of the oracle, each once, in increasing vertices, for every size up to the dimension" >> {
    val failures = for
      (name, points) <- clouds
      size <- 2 to math.min(points(0).length + 1, 5)
      expected = UncrowdedOracle.uncrowded(points, size)
      found = keyed(lister.list(new CechGeometry(points), size, Double.PositiveInfinity))
      if found != expected.toSeq.sortBy(_.toString)
    yield
      val extra = found.toSet -- expected
      val missing = expected -- found
      s"$name, $size vertices: ${found.size} listed, ${expected.size} expected; missing ${missing.take(2)}, extra ${extra.take(2)}"
    failures.take(2) must beEmpty
  }

  "lists those of radius at most a threshold, whatever the threshold" >> {
    val failures = for
      (name, points) <- clouds.take(4)
      size <- 2 to math.min(points(0).length + 1, 4)
      all = UncrowdedOracle.uncrowded(points, size).toSeq
      radii = all.map(s => UncrowdedOracle.radius(points, s)).sorted
      if radii.nonEmpty
      cut = radii(radii.size / 2)
      expected = all.filter(s => UncrowdedOracle.radius(points, s) <= cut).sortBy(_.toString)
      found = keyed(lister.list(new CechGeometry(points), size, cut))
      if found != expected
    yield s"$name, $size vertices, radius at most $cut: ${found.size} listed, ${expected.size} expected"
    failures.take(2) must beEmpty
  }

  "lists nothing for more vertices than the dimension of the space plus one, and says nothing about ties on a generic cloud" >> {
    val points = UncrowdedOracle.cloud(12, 2, 7L)
    val geometry = new CechGeometry(points)
    (lister.list(geometry, 4, Double.PositiveInfinity).toSeq must beEmpty) and
      (lister.list(geometry, 5, Double.PositiveInfinity).toSeq must beEmpty) and
      (geometry.hasTies must beFalse)
  }

  "lists a complete set: the alternating count of the uncrowded simplices over every size is 1" >> {
    val failures = for
      (name, points) <- clouds
      geometry = new CechGeometry(points)
      counts = (2 to points(0).length + 1).map(size => lister.list(geometry, size, Double.PositiveInfinity).length)
      alternating = points.length + counts.zipWithIndex.map((count, i) => if i % 2 == 0 then -count else count).sum
      if alternating != 1
    yield s"$name: $counts uncrowded simplices of 2, 3, ... vertices give an alternating count of $alternating"
    failures.take(2) must beEmpty
  }

/** The set of uncrowded simplices, decided by the library's `MinimumEnclosingBall` and no code of the engine: every
  * vertex on the boundary of the ball and no other point in the closed ball, up to a relative `1e-9`.
  */
object UncrowdedOracle:

  def cloud(n: Int, dim: Int, seed: Long): Array[Array[Double]] =
    val rng = new scala.util.Random(seed)
    Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

  private def squared(p: Array[Double], q: Array[Double]): Double =
    p.indices.map(k => (p(k) - q(k)) * (p(k) - q(k))).sum

  def radius(points: Array[Array[Double]], vertices: Seq[Int]): Double =
    math.sqrt(MinimumEnclosingBall(PointCloud(vertices.map(points(_)).toArray)).squaredRadius)

  /** The uncrowded simplices with `size` vertices. */
  def uncrowded(points: Array[Array[Double]], size: Int): Set[Seq[Int]] =
    points.indices
      .combinations(size)
      .filter { vertices =>
        val ball = MinimumEnclosingBall(PointCloud(vertices.map(points(_)).toArray))
        val r2 = ball.squaredRadius
        def relative(i: Int) = squared(points(i), ball.center) / r2
        r2 > 0 && vertices.forall(relative(_) >= 1 - 1e-9) &&
        points.indices.forall(j => vertices.contains(j) || relative(j) > 1 + 1e-9)
      }
      .map(_.toSeq)
      .toSet

/** The brute-force lister meets the contract: the reference the others are compared with is the oracle, not this. */
class BruteForceListerSpec extends UncrowdedListerContract:
  def lister: UncrowdedLister = UncrowdedLister.BruteForce
