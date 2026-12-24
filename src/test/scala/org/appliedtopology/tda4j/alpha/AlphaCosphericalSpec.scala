package org.appliedtopology.tda4j

import org.specs2.mutable

/** Cospherical points, which have many Delaunay triangulations: `HelixDelaunay` must build one of them, and its barcode
  * must be that of the point set.
  *   - Up to 4 dimensions the cells are those of `BowyerWatsonDelaunay`, which breaks ties by the same rule with
  *     different predicates.
  *   - Above, every bar is the Cech complex's, on clouds where a tiling chosen cluster by cluster is not a
  *     triangulation.
  *   - A rotated grid is cospherical and coplanar only up to rounding, so many cells are flat; its barcode is that of
  *     the grid.
  */
class AlphaCosphericalSpec extends mutable.Specification:
  private type Bar = (Int, Double, Double)

  private def sphere(count: Int, coordinates: Int, seed: Long): Array[Array[Double]] =
    val rng = new java.util.Random(seed)
    Array.fill(count) {
      val v = Array.fill(coordinates)(rng.nextGaussian())
      val norm = math.sqrt(v.map(x => x * x).sum)
      v.map(_ / norm)
    }

  private def grid(side: Int, dim: Int): Array[Array[Double]] =
    Array.tabulate(math.pow(side, dim).toInt)(k =>
      Array.tabulate(dim)(a => ((k / math.pow(side, a).toInt) % side).toDouble)
    )

  /** `points` rotated by a product of plane rotations, one for each pair of axes. */
  private def rotated(points: Array[Array[Double]], seed: Long): Array[Array[Double]] =
    val rng = new java.util.Random(seed)
    val dim = points.head.length
    val result = points.map(_.clone())
    for i <- 0 until dim; j <- i + 1 until dim do
      val angle = rng.nextDouble() * 2 * math.Pi
      val (c, s) = (math.cos(angle), math.sin(angle))
      result.foreach { p =>
        val (x, y) = (p(i), p(j))
        p(i) = c * x - s * y
        p(j) = s * x + c * y
      }
    result

  private def bars(stream: LevelwiseSimplexStream[Int, Double], degree: Int): Vector[Bar] =
    Persistence(stream, maxDimension = degree).triples.map((dim, birth, death) => (dim, birth, death)).toVector

  private def alpha(points: Array[Array[Double]], backend: AlphaBackend, degree: Int): Vector[Bar] =
    bars(AlphaShapes.upToEnclosingRadius(points, backend, maxDimension = degree), degree)

  private def close(x: Double, y: Double): Boolean = x == y || math.abs(x - y) <= 1e-9

  /** The bars of either list without a partner in the other, short ones included. */
  private def unmatched(a: Vector[Bar], b: Vector[Bar]): Vector[Bar] =
    val (onlyA, onlyB) = a.foldLeft((Vector.empty[Bar], b)) { case ((alone, rest), bar) =>
      rest.indexWhere(other => other._1 == bar._1 && close(other._2, bar._2) && close(other._3, bar._3)) match
        case -1 => (alone :+ bar, rest)
        case i  => (alone, rest.patch(i, Nil, 1))
    }
    onlyA ++ onlyB

  private def cells(complex: DelaunayAlphaShapes): Vector[(Simplex[Int], Double)] =
    complex.simplices().map(s => (s, complex.filtrationValue(s))).toVector

  "Helix has the cells, values and order of Bowyer-Watson on spheres, grids and tori" >> {
    val rng = new java.util.Random(1)
    val torus = Array.fill(300) {
      val (a, b) = (rng.nextDouble() * 2 * math.Pi, rng.nextDouble() * 2 * math.Pi)
      Array((2 + math.cos(b)) * math.cos(a), (2 + math.cos(b)) * math.sin(a), math.sin(b))
    }
    val inputs =
      (1L to 6L).map(seed => s"60 points on S^2, seed $seed" -> sphere(60, 3, seed)) ++
        (1L to 2L).map(seed => s"25 points on S^3, seed $seed" -> sphere(25, 4, seed)) ++
        Seq((6, 2), (4, 3), (3, 4)).flatMap { (side, dim) =>
          val points = grid(side, dim)
          Seq(
            s"grid $side^$dim" -> points,
            s"grid $side^$dim, shuffled" -> scala.util.Random(3).shuffle(points.toSeq).toArray,
            s"grid $side^$dim, rotated" -> rotated(points, 1)
          )
        } :+ ("a torus" -> torus)
    val different =
      for (name, points) <- inputs if cells(HelixDelaunay(points)) != cells(BowyerWatsonDelaunay(points)) yield name
    different must beEmpty
  }

  "On spheres in R^3, R^5 and R^6 Helix has the bars of the Cech complex, and no others" >> {
    // (points, coordinates, degree, seeds)
    val problems = for
      (count, coordinates, degree, seeds) <- Seq(
        (60, 3, 1, Seq(1L, 3L)),
        (18, 5, 2, Seq(5L, 12L)),
        (25, 5, 1, Seq(30L, 32L, 35L)),
        (14, 6, 2, Seq(9L))
      )
      seed <- seeds
      points = sphere(count, coordinates, seed)
      cech = bars(Cech(PointCloud(points).metricSpace, degree), degree)
      wrong = unmatched(alpha(points, AlphaBackend.Helix, degree), cech)
      if wrong.nonEmpty
    yield s"$count points in R^$coordinates, seed $seed: $wrong"
    problems must beEmpty
  }

  "A rotated grid has the barcode of the grid" >> {
    val problems = for
      (side, dim, degree) <- Seq((5, 2, 1), (3, 3, 2), (2, 4, 2), (2, 5, 2))
      expected = alpha(grid(side, dim), AlphaBackend.DQP, degree)
      backend <- Seq(AlphaBackend.Helix) ++ Option.when(dim <= 4)(AlphaBackend.BowyerWatson)
      seed <- 1L to 3L
      wrong = unmatched(alpha(rotated(grid(side, dim), seed), backend, degree), expected)
      if wrong.nonEmpty
    yield s"$side^$dim, $backend, seed $seed: ${wrong.size} bars, ${wrong.take(3)}"
    problems must beEmpty
  }

  "The cells do not depend on the seed" >> {
    def tops(points: Array[Array[Double]], seed: Long) = HelixDelaunay(points, seed).simplicesInDimension(5).toSet
    val points = grid(2, 5)
    (for seed <- 1L to 5L yield tops(points, seed) must be_==(tops(points, 0L))).reduce(_ and _)
  }

  "Repeated points on a sphere join the first of them at value 0" >> {
    val points = sphere(18, 5, 5)
    val helix = HelixDelaunay(points :+ points(3).clone())
    (helix.filtrationValue(Simplex(3, 18)) must be_==(0.0)) and
      (unmatched(
        Persistence(helix, maxDimension = 2).longerThan(0.0).triples.map((d, b, e) => (d, b, e)).toVector,
        bars(HelixDelaunay(points), 2)
      ) must beEmpty)
  }
