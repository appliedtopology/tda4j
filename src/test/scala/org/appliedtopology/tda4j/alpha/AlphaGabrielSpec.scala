package org.appliedtopology.tda4j

import org.specs2.mutable

/** The Gabriel test of the triangulation-based alpha complexes: a simplex takes its own circumradius only if no vertex
  * of a coface lies strictly inside its smallest circumsphere. A vertex a little inside it (well above rounding error,
  * far below the triangulations' geometric tolerance) makes the simplex take its coface's value, and in a sliver that
  * value is not close to the circumradius: the tolerance must not decide it.
  */
class AlphaGabrielSpec extends mutable.Specification:

  // An equilateral triangle on the unit circle in the plane z = 0, and a fourth point `depth` inside the circle's
  // sphere and `height` above the plane: the tetrahedron's circumsphere sits at h = (height^2 - 2 depth) / (2 height)
  // above the plane, so its radius exceeds the triangle's by about h^2 / 2.
  private def sliver(depth: Double, height: Double): Array[Array[Double]] =
    val theta = math.Pi / 6
    val r = 1 - depth
    Array(
      Array(1.0, 0.0, 0.0),
      Array(-0.5, math.sqrt(3) / 2, 0.0),
      Array(-0.5, -math.sqrt(3) / 2, 0.0),
      Array(r * math.cos(theta), r * math.sin(theta), height)
    )

  private val depth = 5e-6
  private val height = 1e-3

  private def values(backend: AlphaBackend): (Double, Double) =
    val alpha = AlphaShapes(sliver(depth, height), backend)
    (alpha.filtrationValue(Simplex(0, 1, 2)), alpha.filtrationValue(Simplex(0, 1, 2, 3)))

  "a triangle with a coface vertex strictly inside its circumsphere takes the coface's value, however shallow" >> {
    val circumsphereOffset = (height * height - 2 * depth) / (2 * height)
    val expectedRadius = math.sqrt(1 + circumsphereOffset * circumsphereOffset)
    (for backend <- Seq(AlphaBackend.BowyerWatson, AlphaBackend.Helix) yield
      val (triangle, tetrahedron) = values(backend)
      (math.abs(tetrahedron - expectedRadius) must beLessThan(1e-9)) and
        (math.abs(triangle - tetrahedron) must beLessThan(1e-12)) and
        (triangle must beGreaterThan(1 + 5e-6))
    ).reduce(_ and _)
  }

  "a triangle with the coface vertex on its circumsphere keeps its circumradius up to rounding" >>
    (for backend <- Seq(AlphaBackend.BowyerWatson, AlphaBackend.Helix) yield
      val alpha = AlphaShapes(sliver(0.0, height), backend)
      alpha.filtrationValue(Simplex(0, 1, 2)) must beCloseTo(1.0, 1e-9)
    ).reduce(_ and _)
