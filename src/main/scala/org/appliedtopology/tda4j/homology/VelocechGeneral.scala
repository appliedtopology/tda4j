package org.appliedtopology.tda4j

import scala.collection.mutable
import scala.language.experimental.modularity

/** Persistent homology of the Cech filtration of a Euclidean point cloud in any degree, on the discrete Morse complex
  * of the crowded simplices. The generalization of [[Velocech]] (degrees 0 to 2) that takes the list of uncrowded
  * simplices as a plug-in ([[UncrowdedLister]]).
  *
  * '''The Morse complex.''' A simplex is ''crowded'' when a point of the cloud lies strictly inside its minimum
  * enclosing ball. The simplices that have one ball `B` are `S + A`, with `S` the points on the boundary of `B` and `A`
  * any set of points strictly inside it. Within each such family, pair the simplices by adding or removing `m`, the
  * smallest-numbered point strictly inside `B`: that matches every simplex of the family except `S` itself when no
  * point is inside, and leaves exactly the ''uncrowded'' simplices (no point inside their ball) unmatched. Matched
  * simplices have one value and a gradient path stays in one ball or goes down in value, so the matching is acyclic and
  * filtration-compatible (Bauer and Edelsbrunner, "The Morse theory of Cech and Delaunay complexes", Trans. AMS 2017,
  * make the Cech radius a generalized discrete Morse function). The persistent homology of the Cech filtration is then
  * that of the Morse complex of the uncrowded simplices, which is far smaller, and a cycle of the Morse complex lifts
  * to a cycle of the Cech complex with the same class. This is the construction of the [[Velocech]] paper, stated for
  * every degree.
  *
  * '''What the engine does.''' It asks the [[UncrowdedLister]] for the uncrowded simplices of each size from 2 to
  * `maxDimension + 2` vertices; computes the Morse boundary of each by flowing its boundary down the matching, which it
  * finds from the minimum enclosing balls on the way and never stores; reduces the Morse boundary matrix in order of
  * value; and lifts the reduced columns to cycles. Nothing but the uncrowded simplices and the simplices a gradient
  * path visits is ever looked at.
  *
  * '''Plugging in a lister.''' `lister` is the only part that decides how fast the engine is on a large cloud, and a
  * lister that misses a simplex gives wrong bars (the engine notices a gradient path that ends at a missing simplex,
  * and a listed simplex that is crowded; it cannot notice the rest). [[UncrowdedLister.BruteForce]] is exact and slow;
  * [[UncrowdedLister.CoreBall]] (the default) is exact and tests far fewer candidates. A new lister is checked with the
  * contract spec `UncrowdedListerContract`.
  *
  * '''Limits.''' Cycles only (the cocycle of a bar is not computed: [[Velocech]] has them up to degree 2 and
  * `Engine.Cohomology` in every degree); no zero-length bars; a cloud with ties (a lattice, cocircular points, equal
  * radii, duplicates) ends in [[Velocech.DegenerateInput]], as degree 2 of [[Velocech]] does. The reduction is plain
  * (no clearing), and the Morse boundary of every uncrowded simplex of the largest size is computed, so the cost of the
  * list of `maxDimension + 2` vertices counts. Over any field `C is Field`; the bars equal `Engine.Cohomology`'s on
  * `Cech`.
  */
object VelocechGeneral:

  /** The bars of degrees `0 .. maxDimension` of the Cech filtration of `points` over `C`, up to radius `maxRadius`,
    * with a cycle for each. `lister` supplies the uncrowded simplices.
    *
    * @throws Velocech.DegenerateInput
    *   when the cloud has ties
    */
  def run[C: Field as field](
    points: Array[Array[Double]],
    maxDimension: Int = 2,
    maxRadius: Option[Double] = None,
    lister: UncrowdedLister = UncrowdedLister.CoreBall()
  ): Velocech.Run[C] =
    require(maxDimension >= 0, s"VelocechGeneral: maxDimension must be at least 0, got $maxDimension")
    require(points.nonEmpty, "VelocechGeneral: the cloud has no points")
    require(
      points.forall(_.length == points(0).length),
      "VelocechGeneral: the points have different numbers of coordinates"
    )
    require(
      points.forall(_.forall(x => !x.isNaN && !x.isInfinite)),
      "VelocechGeneral: a coordinate is not a finite number"
    )
    val limit = maxRadius.getOrElse(Double.PositiveInfinity)
    val geometry = new CechGeometry(points)
    if points.map(_.toVector).distinct.length != points.length then
      throw new Velocech.DegenerateInput("VelocechGeneral: the cloud has equal points; use Engine.Cohomology")
    val matching = new Matching[C](geometry)

    // The cells of the Morse complex: every point, and the uncrowded simplices of 2 to maxDimension + 2 vertices.
    val found = mutable.ArrayBuffer.empty[Cell]
    for v <- points.indices do found += new Cell(Array(v), 0.0)
    for size <- 2 to maxDimension + 2 if size <= geometry.dimension + 1 do
      for vertices <- lister.list(geometry, size, limit) do
        require(
          vertices.length == size && vertices.indices.forall(i => vertices(i) >= 0 && vertices(i) < points.length) &&
            (1 until size).forall(i => vertices(i - 1) < vertices(i)),
          s"VelocechGeneral: ${lister.name} returned ${vertices.mkString("[", ",", "]")} for $size vertices"
        )
        if matching.smallestInside(vertices) >= 0 then
          throw new IllegalStateException(
            s"VelocechGeneral: ${lister.name} listed ${vertices.mkString("[", ",", "]")}, which has a point inside its ball"
          )
        found += new Cell(vertices, geometry.circumradius(vertices))
    refuseTies(geometry)
    val cells = found.sortInPlaceWith(Cell.before).toArray
    val indexOf = mutable.HashMap.empty[VertexKey, Int]
    for (cell, i) <- cells.zipWithIndex do indexOf(new VertexKey(cell.vertices)) = i

    // The Morse boundary of each cell, by flowing its boundary down the matching.
    val columns = Array.tabulate(cells.length) { j =>
      val column = mutable.TreeMap.empty[Int, C]
      if cells(j).vertices.length >= 2 then
        val (chain, _) = matching.flow(cells(j).vertices)
        for (key, c) <- chain if matching.smallestInside(key.vertices) < 0 do
          val i = indexOf.getOrElse(
            key,
            throw new IllegalStateException(
              s"VelocechGeneral: a gradient path from ${cells(j).vertices.mkString("[", ",", "]")} ends at " +
                s"${key.vertices.mkString("[", ",", "]")}, which has no point inside its ball, but ${lister.name} did not " +
                "list it"
            )
          )
          if cells(i).value >= cells(j).value * (1 - 1e-12) then
            throw new Velocech.DegenerateInput(
              "VelocechGeneral: two simplices that meet have the same radius (a tie); use Engine.Cohomology"
            )
          column(i) = c
      column
    }
    refuseTies(geometry)

    // The reduction, left to right; `pivotOf(i)` is the column whose reduced pivot is cell `i`.
    val pivotOf = Array.fill(cells.length)(-1)
    val reduced = new Array[mutable.TreeMap[Int, C]](cells.length)
    val combination = new Array[mutable.HashMap[Int, C]](cells.length)
    for j <- cells.indices do
      val r = columns(j)
      val v = mutable.HashMap(j -> field.one)
      var live = r.nonEmpty
      while live do
        val p = r.lastKey
        val k = pivotOf(p)
        if k < 0 then live = false
        else
          val factor = field.divide(r(p), reduced(k)(p))
          for (i, c) <- reduced(k) do addTo(r, i, field.negate(field.times(factor, c)))
          for (i, c) <- combination(k) do addTo(v, i, field.negate(field.times(factor, c)))
          live = r.nonEmpty
      reduced(j) = r
      combination(j) = v
      if r.nonEmpty then pivotOf(r.lastKey) = j

    // The bars: a pair (pivot, column) is a finite bar, a cell with a zero column that is no pivot an essential one.
    def lift(chain: Iterable[(Int, C)]): Array[(Array[Int], C)] = matching.synchronized {
      val total = mutable.HashMap.empty[VertexKey, C]
      for (i, c) <- chain; (key, coefficient) <- matching.flow(cells(i).vertices)._2 do
        addTo(total, key, field.times(c, coefficient))
      total.iterator.map((key, c) => (key.vertices, c)).toArray
    }
    def unsupported(): Array[(Array[Int], C)] =
      throw new UnsupportedOperationException(
        "VelocechGeneral gives cycles only; Velocech (degrees up to 2) and Engine.Cohomology give cocycles"
      )
    val bars = mutable.ArrayBuffer.empty[Velocech.Bar[C]]
    for j <- cells.indices do
      if reduced(j).nonEmpty then
        val i = reduced(j).lastKey
        val dim = cells(i).vertices.length - 1
        if dim <= maxDimension then
          val chain = reduced(j).toSeq
          bars += new Velocech.Bar[C](
            dim,
            cells(i).value,
            cells(j).value,
            cells(i).vertices,
            Some(cells(j).vertices),
            () => lift(chain),
            () => unsupported()
          )
      else if pivotOf(j) < 0 then
        val dim = cells(j).vertices.length - 1
        if dim <= maxDimension then
          val chain = combination(j).toSeq
          bars += new Velocech.Bar[C](
            dim,
            cells(j).value,
            Double.PositiveInfinity,
            cells(j).vertices,
            None,
            () => lift(chain),
            () => unsupported()
          )
    val sorted = bars.toSeq.sortBy(b => (b.dim, b.birth, b.death)).toIndexedSeq
    val last = (sorted.map(_.birth) ++ sorted.map(_.death).filter(_.isFinite)).maxOption.getOrElse(0.0)
    new Velocech.Run[C](sorted, last, false)

  private def refuseTies(geometry: CechGeometry): Unit =
    if geometry.hasTies then
      throw new Velocech.DegenerateInput(
        "VelocechGeneral: a ball has a point on its boundary that is not a vertex, or two radii agree (a lattice, " +
          "cocircular points, a right angle); use Engine.Cohomology"
      )

  private def addTo[K, C: Field as field](into: mutable.Map[K, C], key: K, c: C): Unit =
    val updated = into.get(key).fold(c)(field.plus(_, c))
    if field.isEqual(updated, field.zero) then into.remove(key) else into(key) = updated

  /** A cell of the Morse complex: an uncrowded simplex and its radius. */
  private final class Cell(val vertices: Array[Int], val value: Double)

  /** Whether `a` precedes `b`, of equal length, in dictionary order (`java.util.Arrays.compare` is not in Scala.js). */
  private def lexicographicallyBefore(a: Array[Int], b: Array[Int]): Boolean =
    var i = 0
    while i < a.length && a(i) == b(i) do i += 1
    i < a.length && a(i) < b(i)

  private object Cell:
    /** The order of the filtration: radius, then size, then the vertices. */
    def before(a: Cell, b: Cell): Boolean =
      if a.value != b.value then a.value < b.value
      else if a.vertices.length != b.vertices.length then a.vertices.length < b.vertices.length
      else lexicographicallyBefore(a.vertices, b.vertices)

  /** The matching of crowded simplices, read from the balls, and the gradient flow along it. */
  private final class Matching[C: Field as field](geometry: CechGeometry):
    private val inside = mutable.HashMap.empty[VertexKey, Int]

    /** The smallest point strictly inside the minimum enclosing ball of the simplex, `-1` when it is uncrowded. */
    def smallestInside(vertices: Array[Int]): Int =
      inside.getOrElseUpdate(new VertexKey(vertices), geometry.ball(vertices).smallestInside)

    private def sign(i: Int): C = if i % 2 == 0 then field.one else field.negate(field.one)

    private def facet(vertices: Array[Int], i: Int): Array[Int] =
      val out = new Array[Int](vertices.length - 1)
      System.arraycopy(vertices, 0, out, 0, i)
      System.arraycopy(vertices, i + 1, out, i, vertices.length - 1 - i)
      out

    /** The flow of the boundary of `cell` down the matching: what is left of the boundary (the uncrowded simplices of
      * one vertex less with coefficients, and crowded ones that are matched with a face below them, which the caller
      * drops), and the lift, `cell` less the simplices it passed through, whose boundary is that remainder.
      */
    def flow(cell: Array[Int]): (mutable.HashMap[VertexKey, C], mutable.HashMap[VertexKey, C]) =
      val chain = mutable.HashMap.empty[VertexKey, C]
      val lifted = mutable.HashMap(new VertexKey(cell) -> field.one)
      val queue = mutable.Queue.empty[VertexKey]
      // A point has no boundary (the reduced complex has no empty simplex), so it lifts to itself.
      if cell.length > 1 then
        for i <- cell.indices do
          val key = new VertexKey(facet(cell, i))
          addTo(chain, key, sign(i))
          queue += key
      while queue.nonEmpty do
        val a = queue.dequeue()
        chain.get(a).foreach { coefficient =>
          val m = smallestInside(a.vertices)
          // Matched with the simplex above it, which has `m` as a vertex: eliminate `a` with that simplex's boundary.
          if m >= 0 && java.util.Arrays.binarySearch(a.vertices, m) < 0 then
            val above = UncrowdedLister.insert(a.vertices, m)
            if smallestInside(above) != m then
              geometry.markTie()
              throw new Velocech.DegenerateInput(
                "VelocechGeneral: a simplex and the one it is matched with have different balls (a tie); use " +
                  "Engine.Cohomology"
              )
            val position = java.util.Arrays.binarySearch(above, m)
            // `a` has the coefficient `sign(position)` in the boundary of `above`.
            val factor = if position % 2 == 0 then coefficient else field.negate(coefficient)
            addTo(lifted, new VertexKey(above), field.negate(factor))
            for i <- above.indices do
              val face = new VertexKey(facet(above, i))
              addTo(chain, face, field.negate(field.times(factor, sign(i))))
              if i != position then queue += face
        }
      (chain, lifted)
