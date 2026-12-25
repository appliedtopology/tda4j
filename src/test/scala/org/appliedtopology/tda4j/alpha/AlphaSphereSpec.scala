package org.appliedtopology.tda4j

import org.specs2.mutable

/** The alpha complex of points on a sphere, where every top cell has the same radius up to rounding: apart from bars of
  * rounding-error length its barcode is the Cech complex's, with the backends the user guide recommends there.
  */
class AlphaSphereSpec extends mutable.Specification:
  private type Bar = (Int, Double, Double)

  private def sphere(count: Int, coordinates: Int, seed: Long): PointCloud =
    val rng = new java.util.Random(seed)
    PointCloud(Array.fill(count) {
      val v = Array.fill(coordinates)(rng.nextGaussian())
      val norm = math.sqrt(v.map(x => x * x).sum)
      v.map(_ / norm)
    })

  private val short = 1e-6

  private def longBars(diagram: PersistenceDiagram[?]): Vector[Bar] =
    diagram.longerThan(short).triples.map((dim, birth, death) => (dim, birth, death)).toVector

  private def cech(points: PointCloud): Vector[Bar] =
    longBars(Persistence(Cech(points.metricSpace, 2), maxDimension = 2))

  private def alpha(points: PointCloud, backend: AlphaBackend): Vector[Bar] =
    longBars(Persistence(AlphaShapes.upToEnclosingRadius(points, backend, maxDimension = 2), maxDimension = 2))

  private def close(x: Double, y: Double): Boolean = x == y || math.abs(x - y) <= 1e-9

  // The bars of either list without a partner in the other.
  private def unmatched(a: Vector[Bar], b: Vector[Bar]): Vector[Bar] =
    val (onlyA, onlyB) = a.foldLeft((Vector.empty[Bar], b)) { case ((alone, rest), bar) =>
      rest.indexWhere(other => other._1 == bar._1 && close(other._2, bar._2) && close(other._3, bar._3)) match
        case -1 => (alone :+ bar, rest)
        case i  => (alone, rest.patch(i, Nil, 1))
    }
    onlyA ++ onlyB

  "on a sphere in R^3, alpha has Cech's bars and otherwise only bars of rounding-error length" >>
    (for seed <- 1L to 3L; backend <- Seq(AlphaBackend.Default, AlphaBackend.DQP) yield
      val points = sphere(25, 3, seed)
      unmatched(alpha(points, backend), cech(points)) must beEmpty
    ).reduce(_ and _)

  "on a sphere in R^5, the default and DQP backends and Persistence(points, complex = Cech) have the Cech stream's bars" >>
    (for seed <- Seq(5L, 12L) yield
      val points = sphere(18, 5, seed)
      val expected = cech(points)
      (unmatched(alpha(points, AlphaBackend.Default), expected) must beEmpty) and
        (unmatched(alpha(points, AlphaBackend.DQP), expected) must beEmpty) and
        (unmatched(longBars(Persistence(points, complex = Cech)), expected) must beEmpty)
    ).reduce(_ and _)
