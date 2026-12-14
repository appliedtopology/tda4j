package org.appliedtopology.tda4j

import scala.collection.mutable
import scala.language.experimental.modularity

/** Persistent homology of the Cech filtration of a Euclidean point cloud in degrees 0, 1 and 2, by reducing only the
  * columns that can matter (Bjerkevik, Giunti, Schenfisch and Scolamiero, "Velocech: Fast computation of Cech
  * persistent homology in high dimension", arXiv:2612.07128).
  *
  * A simplex is ''crowded'' when another point of the cloud lies in the minimum enclosing ball of its vertices. The
  * crowded edge `ab` and the triangle `abp` that has the same ball, for a point `p` inside it, enter together: they
  * form a pair of zero length, and the column of `abp` is known without reducing it. So the only edges that start a bar
  * are the ''uncrowded'' ones (no point in the closed ball on the edge as diameter: the Gabriel edges, a small subset
  * of all pairs for data of low intrinsic dimension), and only the triangles that are not obtuse, whose ball is their
  * circumscribed ball, can end one. The engine
  *
  *   - pairs degree 0 by a minimum spanning tree (Prim, `O(n^2)`);
  *   - reduces the boundary columns of the triangles that matter, found by walking the points around each edge in order
  *     of their distance and stopping when the edge's class is already dead, and
  *   - in degree 2 does the same one dimension up, as cohomology: the births are the uncrowded acute triangles that end
  *     no class of degree 1, and a crowded triangle is paired with the tetrahedron of its own ball; the columns are
  *     read lazily from the neighbour lists, and
  *   - never builds the complex: its memory is a few `n x n / 2` tables (and an `n x n` table of distances in degree
  *     2).
  *
  * Over any coefficient field (`C is Field`: `Z/p`, the rationals, doubles); the pairs are the same for every field,
  * the columns are not. The bars are those of the Cech filtration (radius, as `Cech`), without zero-length bars.
  *
  * '''General position.''' The pairing argument assumes that no point lies on the boundary of the minimum enclosing
  * ball of a simplex it is not a vertex of and that no two simplices that could meet have the same radius. The run
  * notices ties and near-ties (relative `1e-12`) as it meets them; if it meets one it starts again on the points moved
  * by a random relative `1e-9` (then `1e-8`, `1e-7`), and the bars it reports are those of the original points: each
  * bar's cells are found on the moved points and valued on the original ones. A degenerate cloud (a lattice, cocircular
  * points, duplicates) is therefore computed correctly up to bars shorter than about `1e-7` of the cloud's extent,
  * which may be missing or spurious; a cloud in general position is computed without any change. Degree 2 does not move
  * a cloud: one with ties ends in [[Velocech.DegenerateInput]].
  *
  * The representative of a bar of degree 1 is a cycle, from the reduced column of its death triangle plus the path in
  * the minimum spanning tree that closes it; of degree 2, the reduced boundary of its death tetrahedron. It is a
  * boundary exactly from the bar's death on. The cocycle of a bar is the cohomology engine's, cell for cell.
  */
object Velocech:

  /** The largest number of points: the tables hold one entry per pair of points, and a pair is numbered in an `Int`. */
  val MaxPoints: Int = 32767

  /** Whether the engine can take this input: at least one and at most [[MaxPoints]] points. */
  def supports(points: Int): Boolean = points >= 1 && points <= MaxPoints

  /** The most points `Engine.Auto` hands to the engine: the tables take `7 n^2` bytes, 450 MB at this size, and the
    * Cech stream with a small `maxFiltrationValue` can be the smaller computation beyond it. A named `Engine.Velocech`
    * goes up to [[MaxPoints]].
    */
  val AutoMaxPoints: Int = 8000

  /** The most points `Engine.Auto` hands to the engine for degree 2: the search for the uncrowded triangles reads a
    * table of `8 n^2` bytes besides the pair tables.
    */
  val AutoMaxPointsDegree2: Int = 4000

  /** Whether `Engine.Auto` may choose the engine for degrees up to `maxDimension`: [[supports]] and at most
    * [[AutoMaxPoints]] points ([[AutoMaxPointsDegree2]] for degree 2).
    */
  def autoSupports(points: Int, maxDimension: Int = 1): Boolean =
    points <= (if maxDimension >= 2 then AutoMaxPointsDegree2 else AutoMaxPoints) && supports(points)

  /** One bar: `birth` and `death` (`PositiveInfinity` when essential) are radii of the original points; `birthCell` and
    * `deathCell` are the vertices of the cells that open and close it (a vertex or an edge, an edge or a triangle, a
    * triangle or a tetrahedron); `cycle` is the representative as terms (vertices of an edge or a vertex, and a
    * coefficient), computed when first asked; `cocycle` is a cocycle in the same form, available when the run was made
    * with `cocycles = true` (it throws otherwise).
    */
  final class Bar[C](
    val dim: Int,
    val birth: Double,
    val death: Double,
    val birthCell: Array[Int],
    val deathCell: Option[Array[Int]],
    val cycle: () => Array[(Array[Int], C)],
    val cocycle: () => Array[(Array[Int], C)]
  )

  /** Thrown by [[run]] when ties among distances or points on a common sphere survive moving the points a little (in
    * degree 2 or with cocycles: when there are any): `Engine.Cohomology` computes such a cloud, and `Engine.Auto` falls
    * back to it.
    */
  open class DegenerateInput(message: String) extends IllegalStateException(message)

  /** Thrown by [[run]] with `cocycles = true`, or in degree 2, when the reduction needs more memory than the engine
    * allows: a cloud with many crowded simplices (low intrinsic dimension) makes the columns long. `AlphaShapes`
    * computes such a cloud; cycles of degree 1 do not have this cost. `Engine.Auto` does not fall back on it, since the
    * cohomology engine needs more still.
    */
  open class TooExpensive(entries: Int, degree: Int = 1)
      extends IllegalStateException(
        if degree == 1 then
          s"Velocech: reducing the cocycles of this cloud needs a column of more than $entries entries (many crowded " +
            "edges, as in few dimensions); use complex = AlphaShapes, fewer points or representatives = Cycles"
        else
          s"Velocech: degree 2 of this cloud needs a column of more than $entries entries (many crowded triangles, as " +
            "for points near a surface in a few dimensions); use complex = AlphaShapes, fewer points or maxDimension = 1"
      )

  /** The bars of a run and the largest finite value they mention; `moved` tells that the cloud had to be moved. */
  final class Run[C](val bars: IndexedSeq[Bar[C]], val lastValue: Double, val moved: Boolean)

  /** The bars of degrees `0 .. maxDimension` (0, 1 or 2) of the Cech filtration of `points` over the field `C`, up to
    * radius `maxRadius`.
    */
  def run[C: Field](
    points: Array[Array[Double]],
    maxDimension: Int = 1,
    maxRadius: Option[Double] = None,
    cocycles: Boolean = false
  ): Run[C] =
    require(maxDimension >= 0 && maxDimension <= 2, s"Velocech: maxDimension must be 0, 1 or 2, got $maxDimension")
    require(supports(points.length), s"Velocech: needs between 1 and $MaxPoints points, got ${points.length}")
    val maxDiameter = maxRadius.fold(Double.PositiveInfinity)(2 * _)
    val extent =
      if points.isEmpty || points.head.isEmpty then 1.0
      else
        val spans = points.head.indices.map(k => points.map(_(k)).max - points.map(_(k)).min)
        if spans.max > 0 then spans.max else 1.0
    def attempt(relative: Double, seed: Long): Option[Run[C]] =
      val used =
        if relative == 0 then points
        else
          val rng = new scala.util.Random(seed)
          points.map(_.map(c => c + relative * extent * (2 * rng.nextDouble() - 1)))
      val solver = new Solver[C](used, points, maxDiameter, maxDimension, relative != 0, cocycles)
      try
        val done = solver.solve()
        if cocycles then solver.computeCocycles(done.bars)
        Some(done)
      catch
        case _: Solver.Degenerate => None
    // A move leaves a near-tie within `Tol` of an edge or a ball with a small chance, and a lattice has thousands of
    // them to avoid, so the sizes come round again with other draws.
    val perturbations = Seq(0.0, 1e-9, 1e-8, 1e-7, 1e-9, 1e-8, 1e-7)
    // The cocycles are those of the cells in the order of the original points, which a moved run does not give. Degree 2
    // is not tried on a moved cloud either: near-cocircular and nearly flat quadruples (a lattice) have tetrahedra whose
    // value is its faces' up to rounding, and a moved run then pairs wrongly (spurious essential bars on a grid).
    val attempts = if cocycles || maxDimension >= 2 then perturbations.take(1) else perturbations
    attempts.iterator.zipWithIndex
      .map((relative, i) => attempt(relative, 20261213L + i))
      .collectFirst { case Some(done) => done }
      .getOrElse(
        throw new Velocech.DegenerateInput(
          if cocycles then
            "Velocech: cocycles need points without ties among distances or points on a sphere; use Engine.Cohomology"
          else if maxDimension >= 2 then
            "Velocech: degree 2 needs points without ties among distances, points on a sphere or on a circle through " +
              "four of them (a lattice has all three); use Engine.Cohomology, or maxDimension = 1"
          else "Velocech: the points stayed degenerate when moved by a relative 1e-9 to 1e-7; use Engine.Cohomology"
        )
      )

  /** A map from non-negative `Long` keys to references: open addressing, the table of `LongIntMap` with boxed values (a
    * coefficient of the field `C` is a reference). `-1` marks an empty slot.
    */
  private final class LongRefMap:
    private var keys = Array.fill(16)(-1L)
    private var values = new Array[AnyRef](16)
    private var count = 0

    private def slot(key: Long, ks: Array[Long]): Int =
      val mask = ks.length - 1
      val h = (key * 0x9e3779b97f4a7c15L) ^ (key >>> 29)
      var s = (h ^ (h >>> 32)).toInt & mask
      while ks(s) != -1L && ks(s) != key do s = (s + 1) & mask
      s

    def update(key: Long, value: AnyRef): Unit =
      if 4L * (count + 1) > 3L * keys.length then grow()
      val s = slot(key, keys)
      if keys(s) == -1L then count += 1
      keys(s) = key
      values(s) = value

    /** The value at `key`, or null when there is none. */
    def getOrNull(key: Long): AnyRef =
      val s = slot(key, keys)
      if keys(s) == key then values(s) else null

    def apply(key: Long): AnyRef =
      val s = slot(key, keys)
      if keys(s) != key then throw new NoSuchElementException(s"key not found: $key")
      values(s)

    private def grow(): Unit =
      val (oldKeys, oldValues) = (keys, values)
      keys = Array.fill(oldKeys.length * 2)(-1L)
      values = new Array[AnyRef](oldKeys.length * 2)
      var i = 0
      while i < oldKeys.length do
        if oldKeys(i) != -1L then
          val s = slot(oldKeys(i), keys)
          keys(s) = oldKeys(i)
          values(s) = oldValues(i)
        i += 1

  private object Solver:
    /** A tie or near-tie was met: the general-position argument does not apply to this run. */
    final class Degenerate extends RuntimeException with scala.util.control.NoStackTrace

  /** One run on the points `x` (the cloud as the decisions see it), valued on `original`. */
  private final class Solver[C](
    x: Array[Array[Double]],
    original: Array[Array[Double]],
    maxDiameter: Double,
    maxDimension: Int,
    moved: Boolean,
    keepCocycles: Boolean = false,
    trackChains: Boolean = false
  )(using F: C is Field):
    private val n = x.length
    private val dimension = if n == 0 then 0 else x.head.length
    private val Tol = 1e-12
    private val maxDiameter2 = maxDiameter * maxDiameter

    // ----------------------------------------------------------------------------------------------------------
    // Arithmetic in the field. A coefficient is stored boxed in an `Array[AnyRef]` (the field is a type parameter) and
    // cast back where it is used.
    // ----------------------------------------------------------------------------------------------------------
    private def addm(a: C, b: C): C = F.plus(a, b)
    private def mulm(a: C, b: C): C = F.times(a, b)
    private def negm(a: C): C = F.negate(a)
    private def inv(a: C): C = F.invert(a)
    private def isZ(a: C): Boolean = F.isEqual(a, F.zero)

    // ----------------------------------------------------------------------------------------------------------
    // Squared distances, one per pair, numbered by the pair (a < b) as b (b - 1) / 2 + a.
    // ----------------------------------------------------------------------------------------------------------
    private def tri(b: Int): Int = b * (b - 1) / 2
    private def id(a: Int, b: Int): Int = if a < b then tri(b) + a else tri(a) + b
    private def edgeB(e: Int): Int =
      var b = ((1.0 + math.sqrt(1.0 + 8.0 * e)) / 2).toInt
      while tri(b) > e do b -= 1
      while tri(b + 1) <= e do b += 1
      b

    private val pairs = n * (n - 1) / 2
    private val d2 = new Array[Double](pairs)
    private val coordinates = new Array[Double](n * dimension)
    locally {
      var i = 0
      while i < n do
        System.arraycopy(x(i), 0, coordinates, i * dimension, dimension)
        i += 1
      var b = 1
      while b < n do
        var a = 0
        val ob = b * dimension
        val base = tri(b)
        while a < b do
          val oa = a * dimension
          var s = 0.0
          var k = 0
          while k < dimension do
            val t = coordinates(oa + k) - coordinates(ob + k)
            s += t * t
            k += 1
          d2(base + a) = s
          a += 1
        b += 1
    }

    private var tied = false
    private def checkTies(): Unit = if tied then throw new Solver.Degenerate

    // The value of a cell on the original points: squared distance, and the grade of a triangle.
    private def originalD2(a: Int, b: Int): Double =
      if !moved then d2(id(a, b))
      else
        var s = 0.0
        var k = 0
        while k < dimension do
          val t = original(a)(k) - original(b)(k)
          s += t * t
          k += 1
        s

    /** The diameter of the smallest ball around three points given by their squared pairwise distances. */
    private def triangleDiameter(sab: Double, sac: Double, sbc: Double): Double =
      var big = sab
      var rest = sac + sbc
      if sac > big then
        big = sac; rest = sab + sbc
      if sbc > big then
        big = sbc; rest = sab + sac
      if big >= rest then math.sqrt(big)
      else
        val (la, lb, lc) = (math.sqrt(sab), math.sqrt(sac), math.sqrt(sbc))
        val longest = math.max(la, math.max(lb, lc))
        val shortest = math.min(la, math.min(lb, lc))
        val middle = la + lb + lc - longest - shortest
        val k = (longest + (middle + shortest)) * (shortest - (longest - middle)) * (shortest + (longest - middle)) *
          (longest + (middle - shortest))
        2 * la * lb * lc / math.sqrt(k)

    // ----------------------------------------------------------------------------------------------------------
    // The minimum spanning tree: Prim from vertex 0, so `parent` and `primOrder` also solve the tree equations.
    // ----------------------------------------------------------------------------------------------------------
    private val MstEdge: Short = -3
    private val Unknown: Short = -2
    private val Uncrowded: Short = -1
    private val witness = new Array[Short](pairs)
    java.util.Arrays.fill(witness, Unknown)
    private val parent = new Array[Int](n)
    private val primOrder = new Array[Int](n)

    private def prim(): Unit =
      val key = new Array[Double](n)
      val best = new Array[Int](n)
      val inTree = new Array[Boolean](n)
      parent(0) = -1
      primOrder(0) = 0
      inTree(0) = true
      var w = 1
      while w < n do
        key(w) = d2(id(0, w))
        best(w) = 0
        w += 1
      var step = 1
      while step < n do
        var v = -1
        w = 1
        while w < n do
          if !inTree(w) then
            if v < 0 || key(w) < key(v) then v = w
            else if key(w) == key(v) then tied = true
          w += 1
        inTree(v) = true
        parent(v) = best(v)
        primOrder(step) = v
        witness(id(v, best(v))) = MstEdge
        w = 1
        while w < n do
          if !inTree(w) then
            val dw = d2(id(v, w))
            if dw < key(w) then
              key(w) = dw
              best(w) = v
            else if dw == key(w) then tied = true
          w += 1
        step += 1

    // ----------------------------------------------------------------------------------------------------------
    // Neighbour lists, sorted by squared distance, built when a vertex first needs one.
    // ----------------------------------------------------------------------------------------------------------
    private val lists = new Array[Array[Int]](n)
    private def listOf(a: Int): Array[Int] =
      if lists(a) == null then
        val keys = new Array[Double](n - 1)
        val vals = new Array[Int](n - 1)
        var i = 0
        var q = 0
        while q < n do
          if q != a then
            keys(i) = d2(id(a, q))
            vals(i) = q
            i += 1
          q += 1
        sortPairs(keys, vals, n - 1)
        lists(a) = vals
      lists(a)

    /** Sorts `vals` by (`keys`, `vals`) ascending, `keys` along. */
    private def sortPairs(keys: Array[Double], vals: Array[Int], len: Int): Unit =
      var srcK = keys
      var srcV = vals
      var dstK = new Array[Double](len)
      var dstV = new Array[Int](len)
      var width = 1
      while width < len do
        var lo = 0
        while lo < len do
          val mid = math.min(lo + width, len)
          val hi = math.min(lo + 2 * width, len)
          var i = lo
          var j = mid
          var o = lo
          while i < mid && j < hi do
            if srcK(j) < srcK(i) || (srcK(j) == srcK(i) && srcV(j) < srcV(i)) then
              dstK(o) = srcK(j); dstV(o) = srcV(j); j += 1
            else
              dstK(o) = srcK(i); dstV(o) = srcV(i); i += 1
            o += 1
          while i < mid do
            dstK(o) = srcK(i); dstV(o) = srcV(i); i += 1; o += 1
          while j < hi do
            dstK(o) = srcK(j); dstV(o) = srcV(j); j += 1; o += 1
          lo += 2 * width
        val tk = srcK; srcK = dstK; dstK = tk
        val tv = srcV; srcV = dstV; dstV = tv
        width *= 2
      if srcK ne keys then
        System.arraycopy(srcK, 0, keys, 0, len)
        System.arraycopy(srcV, 0, vals, 0, len)

    // ----------------------------------------------------------------------------------------------------------
    // Crowded edges. An edge is crowded when a point is strictly inside the ball on it as diameter; the first such
    // point found (nearest first) is its witness `w`, and the triangle `abw` has the edge's own ball.
    // ----------------------------------------------------------------------------------------------------------
    private def witnessOf(e: Int): Int =
      val known = witness(e)
      if known != Unknown then known else computeWitness(e)

    /** A point strictly inside the ball on the edge is listed before `b` in the list of `a` and before `a` in the list
      * of `b`: the two lists are read side by side until one of them reaches its edge's other end, so the work is twice
      * the shorter of the two prefixes and no position has to be looked up.
      */
    private def computeWitness(e: Int): Int =
      val b = edgeB(e)
      val a = e - tri(b)
      val dab = d2(e)
      val (la, lb) = (listOf(a), listOf(b))
      var found = -1
      var i = 0
      var reached = false
      while found < 0 && !reached do
        val qa = la(i)
        val qb = lb(i)
        if qa == b || qb == a then reached = true
        else
          var s = d2(id(a, qa)) + d2(id(b, qa))
          if s < dab * (1 - Tol) then found = qa
          else
            if s <= dab * (1 + Tol) then tied = true
            if qb != qa then
              s = d2(id(a, qb)) + d2(id(b, qb))
              if s < dab * (1 - Tol) then found = qb
              else if s <= dab * (1 + Tol) then tied = true
          i += 1
      witness(e) = found.toShort
      found

    // ----------------------------------------------------------------------------------------------------------
    // Columns. A column is a chain of edges in decreasing order (pivot first), with the grade (diameter of the ball)
    // and the number of the triangle it is the boundary of, modulo the columns it was reduced by.
    // ----------------------------------------------------------------------------------------------------------
    private final class Col(val ids: Array[Int], val cs: Array[AnyRef], val grade: Double, val idx: Long):
      val pivotInverse: C = inv(cs(0).asInstanceOf[C])

      /** The chain of triangles whose boundary this column is, tree edges aside (only when `trackChains`). */
      var chain: Array[(Long, C)] = null

    /** With `trackChains`: the chain of triangles whose boundary the column being reduced has become, which is where
      * the representative of an essential class of degree 2 comes from.
      */
    private val chainWork = mutable.HashMap.empty[Long, C]
    private var chainOn = false

    private def chainAdd(t: Long, c: C): Unit =
      val sum = addm(chainWork.getOrElse(t, F.zero), c)
      if isZ(sum) then chainWork.remove(t) else chainWork(t) = sum

    private val store = mutable.HashMap.empty[Int, Col]

    /** An upper bound, rounded up to a `Float`, on `deadGrade` of each edge, kept for the edges the run has been
      * through (infinity for the others). The true value never grows as columns are stored, so a bound taken earlier
      * stays an upper bound; a crowded edge whose two shorter edges are bounded by its own grade needs no search.
      */
    private val bound = new Array[Float](pairs)
    java.util.Arrays.fill(bound, Float.PositiveInfinity)

    private def roundUp(x: Double): Float =
      val f = x.toFloat
      if f.toDouble >= x then f else math.nextUp(f)

    private def boundOf(e: Int): Double = if witness(e) == MstEdge then 0.0 else bound(e).toDouble

    private def triangleIndex(a: Int, b: Int, c: Int): Long =
      // The three sorted without a tuple: this is called once per entry of a cocycle reduction.
      val x = math.min(a, math.min(b, c))
      val z = math.max(a, math.max(b, c))
      val y = a + b + c - x - z
      (x.toLong * n + y) * n + z

    /** The triangles met so far, by number: open addressing on non-negative longs, which a boxed set would not stay
      * small enough for.
      */
    private final class LongSet:
      private var table = new Array[Long](1024)
      private var count = 0
      java.util.Arrays.fill(table, -1L)

      private def slot(key: Long, size: Int): Int =
        var h = key * -7046029254386353131L
        h ^= h >>> 32
        (h.toInt) & (size - 1)

      /** Adds `key`; whether it was not there. */
      def add(key: Long): Boolean =
        if 2 * (count + 1) > table.length then grow()
        var i = slot(key, table.length)
        while table(i) != -1L && table(i) != key do i = (i + 1) & (table.length - 1)
        if table(i) == -1L then
          table(i) = key
          count += 1
          true
        else false

      private def grow(): Unit =
        val old = table
        table = new Array[Long](old.length * 2)
        java.util.Arrays.fill(table, -1L)
        var k = 0
        while k < old.length do
          if old(k) != -1L then
            var i = slot(old(k), table.length)
            while table(i) != -1L do i = (i + 1) & (table.length - 1)
            table(i) = old(k)
          k += 1

    /** The heap of a working column: the entries by edge, the later edge (longer, then larger number) first. */
    private final class Heap:
      var ids = new Array[Int](64)
      var cs = new Array[AnyRef](64)
      var size = 0
      var topId = 0
      var topC: C = null.asInstanceOf[C]

      def clear(): Unit = size = 0

      private def later(e1: Int, e2: Int): Boolean =
        val (v1, v2) = (d2(e1), d2(e2))
        if v1 != v2 then v1 > v2
        else
          if e1 != e2 then tied = true
          e1 > e2

      def push(e: Int, c: C): Unit =
        if size == ids.length then
          ids = java.util.Arrays.copyOf(ids, 2 * size)
          cs = java.util.Arrays.copyOf(cs, 2 * size)
        var i = size
        size += 1
        while i > 0 && later(e, ids((i - 1) >> 1)) do
          val up = (i - 1) >> 1
          ids(i) = ids(up)
          cs(i) = cs(up)
          i = up
        ids(i) = e
        cs(i) = c.asInstanceOf[AnyRef]

      private def removeTop(): Unit =
        size -= 1
        if size > 0 then
          val e = ids(size)
          val c = cs(size)
          var i = 0
          var done = false
          while !done do
            var child = 2 * i + 1
            if child >= size then done = true
            else
              if child + 1 < size && later(ids(child + 1), ids(child)) then child += 1
              if later(ids(child), e) then
                ids(i) = ids(child)
                cs(i) = cs(child)
                i = child
              else done = true
          ids(i) = e
          cs(i) = c

      /** Takes the latest edge with its summed coefficient into `topId`, `topC`; false when nothing but zeros is left.
        */
      def pop(): Boolean =
        while size > 0 do
          val e = ids(0)
          var c: C = cs(0).asInstanceOf[C]
          removeTop()
          while size > 0 && ids(0) == e do
            c = addm(c, cs(0).asInstanceOf[C])
            removeTop()
          if !isZ(c) then
            topId = e
            topC = c
            return true
        false

    private val work = new Heap
    private val outIds = new mutable.ArrayBuilder.ofInt
    private val outCs = new mutable.ArrayBuilder.ofRef[AnyRef]

    /** Pushes the boundary of the triangle `x < y < z`: `yz - xz + xy`. */
    private def pushBoundary(x: Int, y: Int, z: Int, factor: C): Unit =
      work.push(id(y, z), factor)
      work.push(id(x, z), negm(factor))
      work.push(id(x, y), factor)

    /** Adds `-c` times the boundary of `abw` over its coefficient at `e` (an edge of it), leaving `e` out. */
    private def eliminateCrowded(e: Int, a: Int, b: Int, w: Int, c: C): Unit =
      val (x, y, z) = sorted(a, b, w)
      val own = if e == id(y, z) then F.one else if e == id(x, z) then F.negate(F.one) else F.one
      // ∂(xyz) = yz - xz + xy; e's coefficient is `own`, which is its own inverse.
      val factor = mulm(c, own)
      if chainOn then chainAdd(triangleIndex(x, y, z), negm(factor))
      if e != id(y, z) then work.push(id(y, z), negm(factor))
      if e != id(x, z) then work.push(id(x, z), factor)
      if e != id(x, y) then work.push(id(x, y), negm(factor))

    private def sorted(a: Int, b: Int, c: Int): (Int, Int, Int) =
      if a < b then if b < c then (a, b, c) else if a < c then (a, c, b) else (c, a, b)
      else if a < c then (b, a, c)
      else if b < c then (b, c, a)
      else (c, b, a)

    private def eliminateStored(sc: Col, c: C): Unit =
      val factor = mulm(c, sc.pivotInverse)
      if chainOn then for (t, vc) <- sc.chain do chainAdd(t, negm(mulm(factor, vc)))
      var i = 1
      while i < sc.ids.length do
        work.push(sc.ids(i), negm(mulm(factor, sc.cs(i).asInstanceOf[C])))
        i += 1

    // Equal grades are a tie. In the first attempt a tie may be a real one (a lattice), which the general-position
    // argument does not cover, so it is reported and the cloud is moved. After moving, two triangles on one longest
    // edge that is nearly their hypotenuse can still have the same rounded grade (`max(circumdiameter, nextUp(edge))`
    // above): that is the rounding, the true values differ, the order by number is a valid order for the filtration and
    // the bars are valued from the original points, so it is no longer a reason to give up (checked against the cohomology
    // engine on thousands of lattice subsets, which the stricter rule refused in 4% of the cases).
    private def tie(): Unit = if !moved then tied = true

    /** Whether the column of the crowded edge `e` (its triangle `abw`) comes before a column of (`grade`, `idx`). */
    private def crowdedPrecedes(e: Int, a: Int, b: Int, w: Int, grade: Double, idx: Long): Boolean =
      val g = math.sqrt(d2(e))
      if g < grade then true
      else if g > grade then false
      else
        tie()
        val k = triangleIndex(a, b, w)
        k == idx || colexBefore(k, idx)

    private def storedPrecedes(sc: Col, grade: Double, idx: Long): Boolean =
      if sc.grade < grade then true
      else if sc.grade > grade then false
      else if sc.idx == idx then true
      else
        tie()
        colexBefore(sc.idx, idx)

    /** Reduces the column in `work` against the stored columns that come before (`grade`, `idx`), every entry (so the
      * result has no entry that a stored column could remove). Null when it reduces to zero; otherwise the reduced
      * column, whose pivot has no stored column before it.
      */
    private def reduceWork(grade: Double, idx: Long): Col =
      outIds.clear()
      outCs.clear()
      var kept = 0
      chainOn = trackChains
      while work.pop() do
        val e = work.topId
        val c = work.topC
        val w = witnessOf(e)
        if w == MstEdge then () // the unit column of a tree edge: the entry goes
        else if w >= 0 then
          val b = edgeB(e)
          val a = e - tri(b)
          if crowdedPrecedes(e, a, b, w, grade, idx) then eliminateCrowded(e, a, b, w, c)
          else
            outIds += e; outCs += c.asInstanceOf[AnyRef]; kept += 1
        else
          val sc = store.getOrElse(e, null)
          if sc != null && storedPrecedes(sc, grade, idx) then eliminateStored(sc, c)
          else
            outIds += e; outCs += c.asInstanceOf[AnyRef]; kept += 1
      chainOn = false
      if kept == 0 then null
      else
        val column = new Col(outIds.result(), outCs.result(), grade, idx)
        if trackChains then column.chain = chainWork.toArray
        column

    private def reduceEntries(old: Col): Col =
      val (ids, cs, grade, idx) = (old.ids, old.cs, old.grade, old.idx)
      if trackChains then
        chainWork.clear()
        for (t, c) <- old.chain do chainWork(t) = c
      work.clear()
      var i = 0
      while i < ids.length do
        work.push(ids(i), cs(i).asInstanceOf[C])
        i += 1
      reduceWork(grade, idx)

    /** The largest grade among the columns it takes to reduce the edge `e` to zero (0 if only tree edges), or infinity
      * when it does not reduce to zero: the edge's class is dead from this grade on.
      */
    private def deadGrade(e: Int): Double =
      work.clear()
      work.push(e, F.one)
      var largest = 0.0
      while work.pop() do
        val f = work.topId
        val c = work.topC
        val w = witnessOf(f)
        if w == MstEdge then ()
        else if w >= 0 then
          val b = edgeB(f)
          val a = f - tri(b)
          largest = math.max(largest, math.sqrt(d2(f)))
          eliminateCrowded(f, a, b, w, c)
        else
          val sc = store.getOrElse(f, null)
          if sc == null then
            work.clear()
            return Double.PositiveInfinity
          largest = math.max(largest, sc.grade)
          eliminateStored(sc, c)
      largest

    /** How many of the points nearest to a vertex of a triangle are tried for lying inside its ball. */
    private val Probe = 6

    /** Whether one of the `Probe` points nearest to the vertex `x` of the acute triangle `x y z` lies strictly inside
      * its circumscribed ball. Such a triangle is the facet of a tetrahedron of its own value and no other facet of
      * that one is as late, so the two are an apparent pair: the triangle's column reduces to zero, ends no class and
      * need not be reduced. Not finding a point proves nothing, and a triangle that is crowded after all is only a
      * column of work. (A distance from a point `q` to the circumcentre is
      * `sum u_i |q v_i|^2 - sum u_i u_j |v_i v_j|^2` for the barycentric coordinates `u` of the circumcentre, so no
      * coordinates are read.)
      */
    private def crowdedTriangle(x: Int, y: Int, z: Int, sxy: Double, sxz: Double, syz: Double): Boolean =
      val area16 = 2 * (sxy * sxz + sxz * syz + syz * sxy) - sxy * sxy - sxz * sxz - syz * syz
      val lx = syz * (sxz + sxy - syz)
      val ly = sxz * (sxy + syz - sxz)
      val lz = sxy * (syz + sxz - sxy)
      val sum = lx + ly + lz
      val (ux, uy, uz) = (lx / sum, ly / sum, lz / sum)
      val limit = syz * sxz * sxy / area16 * (1 - Tol)
      val constant = ux * uy * sxy + ux * uz * sxz + uy * uz * syz
      val list = listOf(x)
      var found = false
      var i = 0
      val upto = math.min(Probe, list.length)
      while !found && i < upto do
        val q = list(i)
        if q != y && q != z && ux * d2(id(q, x)) + uy * d2(id(q, y)) + uz * d2(id(q, z)) - constant < limit then
          found = true
        i += 1
      found

    // ----------------------------------------------------------------------------------------------------------
    // Degree 2. The acute triangles with no point inside their circumscribed ball.
    // ----------------------------------------------------------------------------------------------------------

    /** The acute triangles of value at most the threshold whose circumscribed ball has no point strictly inside, by
      * number, in the order of their smallest vertex. A point inside the ball is within the ball's diameter of each
      * vertex, so the sorted list of the smallest vertex is read up to that distance and the scan stops at the first
      * point inside. The vertices share the work (`Parallel.tasks`); the answer does not depend on how.
      */
    private def uncrowdedTriangles(): Array[Long] =
      val dense = new Array[Array[Double]](n)
      Parallel.tasks(n) { i =>
        val row = new Array[Double](n)
        var j = 0
        while j < n do
          if j != i then row(j) = d2(id(i, j))
          j += 1
        dense(i) = row
      }
      Parallel.tasks(n)(a => listOf(a))
      val found = new Array[Array[Long]](n)
      Parallel.tasks(n)(a => found(a) = uncrowdedTrianglesFrom(a, dense))
      val out = new Array[Long](found.map(_.length).sum)
      var at = 0
      var a = 0
      while a < n do
        System.arraycopy(found(a), 0, out, at, found(a).length)
        at += found(a).length
        a += 1
      out

    private def uncrowdedTrianglesFrom(a: Int, dense: Array[Array[Double]]): Array[Long] =
      var found = new Array[Long](16)
      var count = 0
      val rowA = dense(a)
      val list = lists(a)
      var b = a + 1
      while b < n do
        val sab = rowA(b)
        if sab <= maxDiameter2 then
          val rowB = dense(b)
          var c = b + 1
          while c < n do
            val sac = rowA(c)
            val sbc = rowB(c)
            if sab + sac > sbc && sab + sbc > sac && sac + sbc > sab then
              val sum = 2 * (sab * sac + sac * sbc + sbc * sab) - sab * sab - sac * sac - sbc * sbc
              val radius2 = sab * sac * sbc / sum
              if 4 * radius2 <= maxDiameter2 then
                val lx = sbc * (sac + sab - sbc)
                val ly = sac * (sab + sbc - sac)
                val lz = sab * (sbc + sac - sab)
                val scale = 1 / sum
                val (ux, uy, uz) = (lx * scale, ly * scale, lz * scale)
                val constant = ux * uy * sab + ux * uz * sac + uy * uz * sbc
                val inside = radius2 * (1 - Tol)
                val edge = radius2 * (1 + Tol)
                val reach = 4 * radius2 * (1 + Tol)
                val rowC = dense(c)
                var crowded = false
                var k = 0
                while !crowded && k < list.length do
                  val q = list(k)
                  if rowA(q) > reach then k = list.length
                  else
                    if q != b && q != c then
                      val dist = ux * rowA(q) + uy * rowB(q) + uz * rowC(q) - constant
                      if dist < inside then crowded = true
                      else if dist <= edge then tied = true
                    k += 1
                if !crowded then
                  if count == found.length then found = java.util.Arrays.copyOf(found, 2 * count)
                  found(count) = triangleIndex(a, b, c)
                  count += 1
            c += 1
        b += 1
      java.util.Arrays.copyOf(found, count)

    /** `deadGrade(e)`, and the bound it gives for the edges that are to come. */
    private def searchedGrade(e: Int): Double =
      val g = deadGrade(e)
      bound(e) = if g == Double.PositiveInfinity then Float.PositiveInfinity else roundUp(g)
      g

    /** `deadGrade(e)` of an edge of grade `grade`, or `grade` itself when the bounds show that nothing but `e` takes
      * part: a crowded edge reduces to the two other edges of its triangle, which are shorter.
      */
    private def untilOf(e: Int, grade: Double): Double =
      val w = witnessOf(e)
      if w >= 0 then
        val b = edgeB(e)
        val a = e - tri(b)
        if boundOf(id(a, w)) <= grade && boundOf(id(b, w)) <= grade then
          bound(e) = roundUp(grade)
          grade
        else searchedGrade(e)
      else searchedGrade(e)

    /** Reduces the boundary of the (not obtuse) triangle `x < y < z` and stores what is new; whether it stored. */
    private def processTriangle(x: Int, y: Int, z: Int, grade: Double): Boolean =
      work.clear()
      pushBoundary(x, y, z, F.one)
      if trackChains then
        chainWork.clear()
        chainWork(triangleIndex(x, y, z)) = F.one
      var column = reduceWork(grade, triangleIndex(x, y, z))
      var changed = false
      while column != null do
        val pivot = column.ids(0)
        val old = store.getOrElse(pivot, null)
        if witnessOf(pivot) != Uncrowded then
          // Only a tie or a point on a boundary can put a crowded or tree edge at the pivot.
          checkTies()
          throw new IllegalStateException(s"Velocech: a pivot that is a tree or a crowded edge ($pivot)")
        store(pivot) = column
        changed = true
        column = if old == null then null else reduceEntries(old)
      changed

    // ----------------------------------------------------------------------------------------------------------
    // The run.
    // ----------------------------------------------------------------------------------------------------------
    private def edgeVertices(e: Int): Array[Int] =
      val b = edgeB(e)
      Array(e - tri(b), b)

    private def triangleVertices(idx: Long): Array[Int] =
      Array((idx / n / n).toInt, ((idx / n) % n).toInt, (idx % n).toInt)

    private def originalRadius(vertices: Array[Int]): Double =
      vertices.length match
        case 1 => 0.0
        case 2 => math.sqrt(originalD2(vertices(0), vertices(1))) / 2
        case 3 =>
          triangleDiameter(
            originalD2(vertices(0), vertices(1)),
            originalD2(vertices(0), vertices(2)),
            originalD2(vertices(1), vertices(2))
          ) / 2
        case _ =>
          val Array(a, b, c, d) = vertices.sorted
          tetraGrade(
            originalD2(a, b),
            originalD2(a, c),
            originalD2(a, d),
            originalD2(b, c),
            originalD2(b, d),
            originalD2(c, d)
          ) / 2

    def solve(): Run[C] =
      val bars = mutable.ArrayBuffer.empty[Bar[C]]
      var last = 0.0
      if n >= 2 then prim()
      checkTies()
      // Degree 0: Kruskal along the tree, the younger component (larger oldest vertex) dies.
      val treeEdges = (1 until n).map(k => id(primOrder(k), parent(primOrder(k)))).filter(e => d2(e) <= maxDiameter2)
      val ordered = treeEdges.sortBy(e => (d2(e), e))
      val root = Array.tabulate(n)(identity)
      val oldest = Array.tabulate(n)(identity)
      def find(v: Int): Int =
        var r = v
        while root(r) != r do r = root(r)
        var u = v
        while root(u) != r do
          val next = root(u)
          root(u) = r
          u = next
        r
      val treeEdgesOrdered = ordered.toArray
      for (e, j) <- ordered.zipWithIndex do
        val vs = edgeVertices(e)
        val (ra, rb) = (find(vs(0)), find(vs(1)))
        val (dying, survivor) = if oldest(ra) > oldest(rb) then (ra, rb) else (rb, ra)
        val (young, old) = (oldest(dying), oldest(survivor))
        val death = originalRadius(vs)
        last = math.max(last, death)
        // Two equal points are one class from the start: no bar.
        if death > 0.0 then
          val position = j
          bars += Bar(
            0,
            0.0,
            death,
            Array(young),
            Some(vs),
            () => Array((Array(young), F.one), (Array(old), F.negate(F.one))),
            () => indicator(replayComponents(treeEdgesOrdered, position), young)
          )
        root(dying) = survivor
      for v <- 0 until n if find(v) == v do
        val member = v
        bars += Bar(
          0,
          0.0,
          Double.PositiveInfinity,
          Array(oldest(v)),
          None,
          () => Array((Array(oldest(v)), F.one)),
          () => indicator(replayComponents(treeEdgesOrdered, treeEdgesOrdered.length), member)
        )
      if maxDimension >= 1 && n >= 3 then bars ++= degreeOne()
      if maxDimension >= 2 && n >= 4 then bars ++= degreeTwo(bars.filter(_.dim == 1).toSeq)
      for b <- bars if b.death.isFinite do last = math.max(last, b.death)
      Run[C](bars.toIndexedSeq, last, moved)

    private def degreeOne(): Seq[Bar[C]] =
      // Every edge that is not in the tree, shortest first.
      val total = pairs
      var count = 0
      var e = 0
      while e < total do
        if witness(e) != MstEdge && d2(e) <= maxDiameter2 then count += 1
        e += 1
      val keys = new Array[Double](count)
      val vals = new Array[Int](count)
      var i = 0
      e = 0
      while e < total do
        if witness(e) != MstEdge && d2(e) <= maxDiameter2 then
          keys(i) = d2(e)
          vals(i) = e
          i += 1
        e += 1
      sortPairs(keys, vals, count)
      val seen = new LongSet
      var k = 0
      while k < count do
        val rho = vals(k)
        val gradeRho = math.sqrt(d2(rho))
        var until = untilOf(rho, gradeRho)
        checkTies()
        if until > gradeRho then
          val b = edgeB(rho)
          val a = rho - tri(b)
          val neighbours = listOf(a)
          var j = 0
          while j < neighbours.length do
            val c = neighbours(j)
            val distance = math.sqrt(d2(id(a, c)))
            if distance >= until || distance > maxDiameter then j = neighbours.length
            else
              if c != b then
                val x = math.min(a, math.min(b, c))
                val z = math.max(a, math.max(b, c))
                val y = a + b + c - x - z
                val sxy = d2(id(x, y))
                val sxz = d2(id(x, z))
                val syz = d2(id(y, z))
                var big = sxy
                var rest = sxz + syz
                if sxz > big then
                  big = sxz; rest = sxy + syz
                if syz > big then
                  big = syz; rest = sxy + sxz
                if math.abs(big - rest) <= Tol * big then tied = true
                if big < rest then
                  // An acute triangle's ball is strictly larger than the ball on its longest edge, but a near-right
                  // triangle's circumdiameter can round down to that edge's own value: its faces come first.
                  val edge = math.sqrt(big)
                  val diameter = triangleDiameter(sxy, sxz, syz)
                  val grade = if diameter > edge then diameter else math.nextUp(edge)
                  if grade < until && grade <= maxDiameter then
                    if !crowdedTriangle(x, y, z, sxy, sxz, syz) && seen.add(triangleIndex(x, y, z)) then
                      if processTriangle(x, y, z, grade) then until = searchedGrade(rho)
              checkTies()
              j += 1
        k += 1
      // A bar for every stored column; an uncrowded edge without one is essential (a threshold cut its death off).
      val bars = mutable.ArrayBuffer.empty[Bar[C]]
      for (pivot, column) <- store do
        val birthCell = edgeVertices(pivot)
        val deathCell = triangleVertices(column.idx)
        val (birth, death) = (originalRadius(birthCell), originalRadius(deathCell))
        if death > birth then
          bars += Bar(1, birth, death, birthCell, Some(deathCell), () => cycleOf(column), () => cocycleFor(birthCell))
      i = 0
      while i < count do
        val rho = vals(i)
        if witnessOf(rho) == Uncrowded && !store.contains(rho) then
          val cell = edgeVertices(rho)
          val single = new Col(Array(rho), Array[AnyRef](F.one.asInstanceOf[AnyRef]), math.sqrt(d2(rho)), -1L)
          bars += Bar(
            1,
            originalRadius(cell),
            Double.PositiveInfinity,
            cell,
            None,
            () => cycleOf(single),
            () => cocycleFor(cell)
          )
        i += 1
      bars.toSeq

    /** The cycle of a reduced column: its edges, and the tree edges that make its boundary zero. */
    private def cycleOf(column: Col): Array[(Array[Int], C)] =
      val zero = F.zero.asInstanceOf[AnyRef]
      val balance = new Array[AnyRef](n)
      java.util.Arrays.fill(balance, zero)
      var i = 0
      while i < column.ids.length do
        val b = edgeB(column.ids(i))
        val a = column.ids(i) - tri(b)
        val c = column.cs(i).asInstanceOf[C]
        balance(b) = addm(balance(b).asInstanceOf[C], c).asInstanceOf[AnyRef]
        balance(a) = addm(balance(a).asInstanceOf[C], negm(c)).asInstanceOf[AnyRef]
        i += 1
      // What each vertex still needs from the tree: minus its balance. Only the vertices a column touches have one.
      val need = balance.map(v => negm(v.asInstanceOf[C]).asInstanceOf[AnyRef])
      val terms = mutable.ArrayBuffer.empty[(Array[Int], C)]
      i = 0
      while i < column.ids.length do
        terms += ((edgeVertices(column.ids(i)), column.cs(i).asInstanceOf[C]))
        i += 1
      var k = n - 1
      while k >= 1 do
        val v = primOrder(k)
        val u = parent(v)
        val nv = need(v).asInstanceOf[C]
        if d2(id(v, u)) <= maxDiameter2 && !isZ(nv) then
          val t = if v > u then nv else negm(nv)
          // the edge (min, max) with coefficient t puts +t on its larger end and -t on its smaller one
          need(u) = (if v > u then addm(need(u).asInstanceOf[C], t) else addm(need(u).asInstanceOf[C], negm(t)))
            .asInstanceOf[AnyRef]
          terms += ((if v > u then Array(u, v) else Array(v, u), t))
        k -= 1
      terms.toArray

    // ----------------------------------------------------------------------------------------------------------
    // Cocycles. Degree 0: the indicator of the component that dies. Degree 1: the coboundary of each birth edge,
    // reduced against the younger births, youngest first (what `Involution.cocycles` does), on the cells in the
    // order (value, then the smaller colexicographic number is older). A crowded edge `ab` is an apparent pair with the
    // oldest triangle `abw` of its own value, so its reduced column is its coboundary, which is all a reduction
    // needs of it: the uncrowded non-tree edges are the births, tree edges have zero columns.
    // ----------------------------------------------------------------------------------------------------------
    private var cocycleTable: Map[Int, Array[(Array[Int], C)]] = null

    /** The cocycle of the degree-1 bar born at the edge with these vertices. */
    private def cocycleFor(birthCell: Array[Int]): Array[(Array[Int], C)] =
      if birthCell.length == 3 then
        if cocycleTable2 == null then throw new IllegalStateException("Velocech: this run was made without cocycles")
        cocycleTable2(triangleIndex(birthCell(0), birthCell(1), birthCell(2)))
      else
        if cocycleTable == null then throw new IllegalStateException("Velocech: this run was made without cocycles")
        cocycleTable(id(birthCell(0), birthCell(1)))

    /** The components of the forest after the first `k` of the tree edges `edges`, by a root for every vertex. */
    private def replayComponents(edges: Array[Int], k: Int): Array[Int] =
      val root = Array.tabulate(n)(identity)
      def find(v: Int): Int =
        var r = v
        while root(r) != r do r = root(r)
        var u = v
        while root(u) != r do
          val next = root(u)
          root(u) = r
          u = next
        r
      var j = 0
      while j < k do
        val vs = edgeVertices(edges(j))
        root(find(vs(0))) = find(vs(1))
        j += 1
      Array.tabulate(n)(find)

    /** The vertices with the root of `member`, as the terms of the indicator cochain. */
    private def indicator(roots: Array[Int], member: Int): Array[(Array[Int], C)] =
      (0 until n).filter(v => roots(v) == roots(member)).map(v => (Array(v), F.one)).toArray

    /** The value (a diameter) of the triangle with these squared sides: the ball on the longest edge for a right or
      * obtuse one, the circumscribed ball for an acute one, which is never below the number after its longest edge.
      */
    private def triangleGrade(sxy: Double, sxz: Double, syz: Double): Double =
      var big = sxy
      var rest = sxz + syz
      if sxz > big then
        big = sxz; rest = sxy + syz
      if syz > big then
        big = syz; rest = sxy + sxz
      val edge = math.sqrt(big)
      if big >= rest then edge
      else
        val diameter = triangleDiameter(sxy, sxz, syz)
        if diameter > edge then diameter else math.nextUp(edge)

    private def gradeOf(a: Int, b: Int, c: Int): Double =
      val x = math.min(a, math.min(b, c))
      val z = math.max(a, math.max(b, c))
      val y = a + b + c - x - z
      triangleGrade(originalD2(x, y), originalD2(x, z), originalD2(y, z))

    /** Whether the triangle with key `k1` comes before the one with `k2` among triangles of one value: the smaller
      * colexicographic number (the largest vertex first) is older, as in the Cech stream. Equal values arise for the
      * triangles on one crowded edge, and by rounding in a moved run; one order serves the reductions of degrees 1 and 2.
      */
    private def colexBefore(k1: Long, k2: Long): Boolean =
      val (z1, z2) = ((k1 % n).toInt, (k2 % n).toInt)
      if z1 != z2 then z1 < z2
      else
        val (y1, y2) = (((k1 / n) % n).toInt, ((k2 / n) % n).toInt)
        if y1 != y2 then y1 < y2 else k1 < k2

    /** Whether the triangle with key `k1` and value `v1` is older than the one with `k2` and `v2`. */
    private def olderTriangle(v1: Double, k1: Long, v2: Double, k2: Long): Boolean =
      if v1 != v2 then v1 < v2 else colexBefore(k1, k2)

    /** The value of a triangle that left the heap with a zero coefficient (it may enter again). */
    private val Gone: AnyRef = new Object

    /** A working column of the reduction: the triangles with their coefficients, the oldest first. */
    private final class Work:
      // `Gone` marks a triangle that left the heap with a zero coefficient.
      private val coefficient = new LongRefMap
      private var keys = new Array[Long](256)
      private var values = new Array[Double](256)
      private var size = 0

      private def swap(i: Int, j: Int): Unit =
        val (k, v) = (keys(i), values(i))
        keys(i) = keys(j); values(i) = values(j)
        keys(j) = k; values(j) = v
      private def before(i: Int, j: Int): Boolean = olderTriangle(values(i), keys(i), values(j), keys(j))

      private def push(key: Long, value: Double): Unit =
        if size >= MaxWorkEntries then throw new Velocech.TooExpensive(MaxWorkEntries)
        if size == keys.length then
          keys = java.util.Arrays.copyOf(keys, 2 * size)
          values = java.util.Arrays.copyOf(values, 2 * size)
        keys(size) = key
        values(size) = value
        var i = size
        size += 1
        while i > 0 && before(i, (i - 1) / 2) do
          swap(i, (i - 1) / 2)
          i = (i - 1) / 2

      private def pop(): Unit =
        size -= 1
        keys(0) = keys(size)
        values(0) = values(size)
        var i = 0
        var done = false
        while !done do
          val (l, r) = (2 * i + 1, 2 * i + 2)
          var m = i
          if l < size && before(l, m) then m = l
          if r < size && before(r, m) then m = r
          if m == i then done = true
          else
            swap(i, m)
            i = m

      def add(key: Long, value: Double, c: C): Unit =
        if !isZ(c) then
          val old = coefficient.getOrNull(key)
          if old == null || (old eq Gone) then
            coefficient(key) = c.asInstanceOf[AnyRef]
            push(key, value)
          else coefficient(key) = addm(old.asInstanceOf[C], c).asInstanceOf[AnyRef]

      /** The oldest triangle with a coefficient that is not zero, or -1. */
      def leading(): Long =
        while size > 0 && isZ(coefficient(keys(0)).asInstanceOf[C]) do
          coefficient(keys(0)) = Gone
          pop()
        if size == 0 then -1L else keys(0)

      def leadingValue: Double = values(0)
      def coefficientOf(key: Long): C = coefficient(key).asInstanceOf[C]

      /** The coefficient of the triangle `pivot`, which is in the column. */
      def pivotCoefficient(pivot: Long): C = coefficient(pivot).asInstanceOf[C]

    /** A reduced coboundary column of a birth, which is the coboundary of its generator: the edges and coefficients of
      * the cochain that reduced to it, so the column itself is not kept (it is as long as the number of points).
      */
    private final class CoColumn(val pivotCoefficient: C, val generator: Array[(Int, C)])

    /** `scale` times the coboundary of the edge `a < b`, into `work`: the triangles that exist at the threshold. */
    private def addCoboundary(work: Work, a: Int, b: Int, scale: C): Unit =
      var c = 0
      while c < n do
        if c != a && c != b then
          val grade = gradeOf(a, b, c)
          if grade <= maxDiameter then
            // The edge is the last, middle or first pair of the triangle: +, -, +.
            val sign = if c > b then 1 else if c > a then -1 else 1
            work.add(triangleIndex(a, b, c), grade, if sign > 0 then scale else negm(scale))
        c += 1

    private val oldestOfEdge = mutable.HashMap.empty[Int, Long]

    /** The oldest triangle on the edge `u < v` whose value is the edge's own (its third point is in the ball on the
      * edge or on its boundary), or -1.
      */
    private def oldestOnEdge(u: Int, v: Int): Long =
      if oldestOfEdge.size > MaxRememberedEdges then oldestOfEdge.clear()
      oldestOfEdge.getOrElseUpdate(
        id(u, v), {
          val suv = originalD2(u, v)
          val value = math.sqrt(suv)
          var best = -1L
          var c = 0
          while c < n do
            if c != u && c != v && originalD2(u, c) + originalD2(v, c) <= suv then
              val key = triangleIndex(u, v, c)
              if best < 0 || olderTriangle(value, key, value, best) then best = key
            c += 1
          best
        }
      )

    /** The crowded edge of which the triangle with key `t` is the first coface of its own value, or -1. */
    private def partnerEdge(t: Long): Int =
      val vs = triangleVertices(t)
      val (x, y, z) = (vs(0), vs(1), vs(2))
      val (sxy, sxz, syz) = (originalD2(x, y), originalD2(x, z), originalD2(y, z))
      var big = sxy
      var rest = sxz + syz
      var (u, v) = (x, y)
      if sxz > big then
        big = sxz; rest = sxy + syz; u = x; v = z
      if syz > big then
        big = syz; rest = sxy + sxz; u = y; v = z
      // An acute triangle has a ball of its own, so no edge of the same value.
      if big < rest then -1
      else if oldestOnEdge(u, v) == t then id(u, v)
      else -1

    private val MaxWorkEntries = 8000000

    /** The most entries the cursors of one degree-2 column may stand for (`n` a cursor, 6 bytes each). */
    private val MaxColumnEntries = 32000000
    private val MaxRememberedEdges = 2000000

    /** The cocycles of the degree-1 bars `bars`, checked against their deaths: a run on points in general position. */
    def computeCocycles(bars: IndexedSeq[Bar[C]]): Unit =
      require(!moved, "Velocech: cocycles are computed on the original points")
      val births = bars.filter(_.dim == 1)
      val order = births.sortWith { (b1, b2) =>
        val (e1, e2) = (id(b1.birthCell(0), b1.birthCell(1)), id(b2.birthCell(0), b2.birthCell(1)))
        val (s1, s2) = (d2(e1), d2(e2))
        if s1 != s2 then s1 > s2 else e1 < e2
      }
      val basis = mutable.HashMap.empty[Long, CoColumn]
      val table = mutable.HashMap.empty[Int, Array[(Array[Int], C)]]
      for bar <- order do
        val sigma = id(bar.birthCell(0), bar.birthCell(1))
        val (a, b) = (bar.birthCell(0), bar.birthCell(1))
        val work = new Work
        val generator = mutable.HashMap[Int, C](sigma -> F.one)
        addCoboundary(work, a, b, F.one)
        var pivot = -1L
        var done = false
        var previous = -1L
        while !done do
          val t = work.leading()
          // Eliminating the leading triangle removes it, so it cannot lead twice in a row: when it does, the field's
          // arithmetic did not cancel (an inexact field) or a coefficient is wrong, and looping would not end.
          if t >= 0 && t == previous then
            throw new IllegalStateException(
              "Velocech: a cocycle column did not reduce; the coefficient field may not be exact enough"
            )
          previous = t
          if t < 0 then done = true
          else
            val partner = partnerEdge(t)
            if partner >= 0 then
              // The crowded edge's reduced column is its coboundary, whose coefficient at `t` is the edge's sign there.
              val (pa, pb) = (edgeVertices(partner)(0), edgeVertices(partner)(1))
              val tv = triangleVertices(t)
              val sign = if pa == tv(1) then 1 else if pa == tv(0) && pb == tv(2) then -1 else 1
              val factor = if sign > 0 then negm(work.coefficientOf(t)) else work.coefficientOf(t)
              addCoboundary(work, pa, pb, factor)
              generator(partner) = addm(generator.getOrElse(partner, F.zero), factor)
            else
              val column = basis.getOrElse(t, null)
              if column == null then
                pivot = t
                done = true
              else
                val factor = negm(mulm(work.coefficientOf(t), inv(column.pivotCoefficient)))
                for (g, gc) <- column.generator do
                  val ends = edgeVertices(g)
                  addCoboundary(work, ends(0), ends(1), mulm(factor, gc))
                  generator(g) = addm(generator.getOrElse(g, F.zero), mulm(factor, gc))
        val genEdges = generator.filter((_, c) => !isZ(c)).toArray
        if pivot >= 0 then
          val value = work.leadingValue
          // The pairing must be the one the bar reports: the death value (the radius of the triangle's ball).
          if !(bar.death.isFinite && math.abs(value / 2 - bar.death) <= 1e-9 * (1 + bar.death)) then
            throw new Solver.Degenerate
          basis(pivot) = new CoColumn(work.pivotCoefficient(pivot), genEdges)
        else if bar.death.isFinite then throw new Solver.Degenerate
        table(sigma) = genEdges.map((e, c) => (edgeVertices(e), c)).sortBy(term => (term._1(0), term._1(1)))
      cocycleTable = table.toMap

    // ----------------------------------------------------------------------------------------------------------
    // Degree 2: the cohomology of Ripser, with the crowded triangles as its apparent pairs.
    //
    // A triangle with a point `M` inside its ball (or an obtuse one, whose ball is its longest edge's, with a third
    // vertex or another point inside it) is paired with the tetrahedron `t + M` of its own value, `M` the point with the
    // smallest number: that is the apparent pair of the order "value, then the smaller colexicographic number is
    // older" (the stream's `colexOrdering`; two clouds in R^3 in `VelocechSpec` pin the direction). So the only triangles whose coboundary has to be reduced are the acute
    // ones with an empty circumscribed ball (`uncrowdedTriangles`) that no degree-1 bar dies at (a triangle that kills
    // a class cannot start one), youngest first; a crowded triangle's column is its own coboundary and is added when its
    // tetrahedron leads a column.
    // ----------------------------------------------------------------------------------------------------------
    private var cocycleTable2: Map[Long, Array[(Array[Int], C)]] = null

    /** The tetrahedron `a < b < c < d` as a number: the largest vertex is the last digit. */
    private def tetraIndex(p: Int, q: Int, r: Int, s: Int): Long =
      var a = p
      var b = q
      var c = r
      var d = s
      if a > b then
        val t = a; a = b; b = t
      if c > d then
        val t = c; c = d; d = t
      if a > c then
        val t = a; a = c; c = t
      if b > d then
        val t = b; b = d; d = t
      if b > c then
        val t = b; b = c; c = t
      ((a.toLong * n + b) * n + c) * n + d

    private def tetraVertices(k: Long): Array[Int] =
      val d = (k % n).toInt
      val r1 = k / n
      val c = (r1 % n).toInt
      val r2 = r1 / n
      Array((r2 / n).toInt, (r2 % n).toInt, c, d)

    /** Whether the tetrahedron with key `k1` and value `v1` is older than the one with `k2` and `v2`. */
    private def olderTetra(v1: Double, k1: Long, v2: Double, k2: Long): Boolean =
      if v1 != v2 then v1 < v2
      else
        var x = k1
        var y = k2
        var i = 0
        var result = false
        var decided = false
        while !decided && i < 4 do
          val (u, w) = ((x % n).toInt, (y % n).toInt)
          if u != w then
            result = u < w
            decided = true
          x /= n
          y /= n
          i += 1
        result

    /** The coordinates of the circumcentre of the tetrahedron `a < b < c < d` relative to `a`, as the weights `x1, x2,
      * x3` of `b - a, c - a, d - a` (in `centre`), and the squared circumradius: the Gram system of the three edges.
      */
    private def circumcentre(
      sab: Double,
      sac: Double,
      sad: Double,
      sbc: Double,
      sbd: Double,
      scd: Double,
      centre: Array[Double]
    ): Double =
      val g12 = (sab + sac - sbc) / 2
      val g13 = (sab + sad - sbd) / 2
      val g23 = (sac + sad - scd) / 2
      val c11 = sac * sad - g23 * g23
      val c12 = g13 * g23 - g12 * sad
      val c13 = g12 * g23 - g13 * sac
      val c22 = sab * sad - g13 * g13
      val c23 = g12 * g13 - sab * g23
      val c33 = sab * sac - g12 * g12
      val det = sab * c11 + g12 * c12 + g13 * c13
      val (r1, r2, r3) = (sab / 2, sac / 2, sad / 2)
      val x1 = (c11 * r1 + c12 * r2 + c13 * r3) / det
      val x2 = (c12 * r1 + c22 * r2 + c23 * r3) / det
      val x3 = (c13 * r1 + c23 * r2 + c33 * r3) / det
      centre(0) = x1
      centre(1) = x2
      centre(2) = x3
      x1 * r1 + x2 * r2 + x3 * r3

    private val scratchCentre = new Array[Double](3)

    /** The value (a diameter) of the tetrahedron `a < b < c < d` with these squared sides: the circumscribed ball when
      * its centre is inside the tetrahedron, else the largest of its four triangles (the ball of the one that has the
      * rest inside), computed as the triangles' own values so an equal ball gives an equal number.
      */
    private def tetraGrade(sab: Double, sac: Double, sad: Double, sbc: Double, sbd: Double, scd: Double): Double =
      val r2 = circumcentre(sab, sac, sad, sbc, sbd, scd, scratchCentre)
      val (x1, x2, x3) = (scratchCentre(0), scratchCentre(1), scratchCentre(2))
      val xa = 1 - x1 - x2 - x3
      val low = math.min(math.min(x1, x2), math.min(x3, xa))
      // A centre well inside has the circumscribed ball as value; near a face (or outside) the faces decide.
      if low > 1e-9 then 2 * math.sqrt(r2)
      else
        if math.abs(low) <= Tol then tied = true
        val faces = math.max(
          math.max(triangleGrade(sab, sac, sbc), triangleGrade(sab, sad, sbd)),
          math.max(triangleGrade(sac, sad, scd), triangleGrade(sbc, sbd, scd))
        )
        if low > 0 then
          val circum = 2 * math.sqrt(r2)
          if circum > faces then circum else math.nextUp(faces)
        else faces

    private def tetraGradeOf(a: Int, b: Int, c: Int, d: Int): Double =
      tetraGrade(d2(id(a, b)), d2(id(a, c)), d2(id(a, d)), d2(id(b, c)), d2(id(b, d)), d2(id(c, d)))

    /** The value of the triangle `x < y < z` on the points the decisions are made on. */
    private def triangleGradeOf(x: Int, y: Int, z: Int): Double =
      triangleGrade(d2(id(x, y)), d2(id(x, z)), d2(id(y, z)))

    /** The key of the triangle `q` leaves when its point `M` (the smallest number among the points in its ball) is
      * removed, when `M` is one of its vertices: then the pair (that triangle, `q`) is an apparent pair of its own
      * value, and the triangle's reduced column is its coboundary. -1 when the tetrahedron has a ball of its own (its
      * centre is inside it) or `M` is not one of its vertices.
      */
    private def upperPartner(a: Int, b: Int, c: Int, d: Int): Long =
      val (sab, sac, sad) = (d2(id(a, b)), d2(id(a, c)), d2(id(a, d)))
      val (sbc, sbd, scd) = (d2(id(b, c)), d2(id(b, d)), d2(id(c, d)))
      circumcentre(sab, sac, sad, sbc, sbd, scd, partnerCentre)
      val (x1, x2, x3) = (partnerCentre(0), partnerCentre(1), partnerCentre(2))
      if x1 > 0 && x2 > 0 && x3 > 0 && 1 - x1 - x2 - x3 > 0 then -1L
      else
        // The ball of the tetrahedron is the ball of its largest triangle (of either of the two that share an edge, when
        // the ball is that of an edge).
        val (g1, g2, g3, g4) = (
          triangleGrade(sab, sac, sbc),
          triangleGrade(sab, sad, sbd),
          triangleGrade(sac, sad, scd),
          triangleGrade(sbc, sbd, scd)
        )
        var (p, q, r) = (a, b, c)
        var (spq, spr, sqr) = (sab, sac, sbc)
        if g1 >= g2 && g1 >= g3 && g1 >= g4 then ()
        else if g2 >= g3 && g2 >= g4 then
          r = d; spr = sad; sqr = sbd
        else if g3 >= g4 then
          q = c; r = d; spq = sac; spr = sad; sqr = scd
        else
          p = b; q = c; r = d; spq = sbc; spr = sbd; sqr = scd
        val smallest = smallestInside(p, q, r, spq, spr, sqr, a, b, c, d)
        if smallest == a || smallest == b || smallest == c || smallest == d then
          val rest4 = Array(a, b, c, d).filter(_ != smallest)
          triangleIndex(rest4(0), rest4(1), rest4(2))
        else -1L

    /** The smallest number among the points inside the minimum enclosing ball of the triangle `p < q < r` (with these
      * squared sides), not counting the vertices of the ball's support: the point `M` that a crowded simplex of that
      * ball is paired by; `Int.MaxValue` when there is none. `a, b, c, d` are the vertices of the simplex asking
      * (points that are not among them and near the boundary of the ball make a tie).
      */
    private def smallestInside(
      p: Int,
      q: Int,
      r: Int,
      spq: Double,
      spr: Double,
      sqr: Double,
      a: Int,
      b: Int,
      c: Int,
      d: Int
    ): Int =
      var big = spq
      var rest = spr + sqr
      var (u, v) = (p, q)
      if spr > big then
        big = spr; rest = spq + sqr; u = p; v = r
      if sqr > big then
        big = sqr; rest = spq + spr; u = q; v = r
      // The weights of the centre on the vertices of the ball's support, and its squared radius.
      var (s0, s1, s2) = (u, v, -1)
      var (w0, w1, w2) = (0.5, 0.5, 0.0)
      var radius2 = big / 4
      var constant = 0.25 * big
      if big < rest then
        val lx = sqr * (spr + spq - sqr)
        val ly = spr * (spq + sqr - spr)
        val lz = spq * (sqr + spr - spq)
        val sum = lx + ly + lz
        s0 = p; s1 = q; s2 = r
        w0 = lx / sum; w1 = ly / sum; w2 = lz / sum
        radius2 = spq * spr * sqr / sum
        constant = w0 * w1 * spq + w0 * w2 * spr + w1 * w2 * sqr
      val inside = radius2 * (1 + Tol)
      val limit = 4 * radius2 * (1 + Tol)
      val list = listOf(s0)
      var smallest = Int.MaxValue
      var k = 0
      while k < list.length do
        val z = list(k)
        if d2(id(s0, z)) > limit then k = list.length
        else
          if z != s1 && z != s2 then
            var dist = w0 * d2(id(z, s0)) + w1 * d2(id(z, s1)) - constant
            if s2 >= 0 then dist += w2 * d2(id(z, s2))
            if dist <= inside then
              if z != a && z != b && z != c && z != d && dist >= radius2 * (1 - Tol) then tied = true
              if z < smallest then smallest = z
          k += 1
      smallest

    private val partnerCentre = new Array[Double](3)

    /** The position of the point `d` among the sorted vertices `a < b < c` of a triangle, which is the position of the
      * new point among the four of the tetrahedron: the face opposite it has the sign `(-1)^p` in the boundary.
      */
    private def positionOf(a: Int, b: Int, c: Int, d: Int): Int =
      if d > c then 3 else if d > b then 2 else if d > a then 1 else 0

    private def tetraGradeOn(a: Int, b: Int, c: Int, d: Int, p: Int): Double = p match
      case 3 => tetraGradeOf(a, b, c, d)
      case 2 => tetraGradeOf(a, b, d, c)
      case 1 => tetraGradeOf(a, d, b, c)
      case _ => tetraGradeOf(d, a, b, c)

    /** The coboundary of the triangle `a < b < c`, scaled, read in order of value: the points `d` in a heap by a lower
      * bound on the value of the tetrahedron (the largest of its distances and the triangle's own value), and the few
      * evaluated ones aside. A column that is reduced only until its first term is not cancelled evaluates a few
      * tetrahedra and never builds the rest.
      */
    private final class Cursor(val a: Int, val b: Int, val c: Int, val scale: C):
      // A bound rounded down to a `Float` and a point in a `Short` (at most 32,767 points): 6 bytes an entry.
      private val lb = new Array[Float](n)
      private val pt = new Array[Short](n)
      private var size = 0
      private var readyKey = new Array[Long](8)
      private var readyValue = new Array[Double](8)
      private var readyPoint = new Array[Int](8)
      private var ready = 0
      private var best = -1
      // The head: the oldest tetrahedron not yet taken.
      var headKey = -1L
      var headValue = 0.0
      private var headSign = 1

      locally {
        val base = triangleGradeOf(a, b, c)
        var d = 0
        while d < n do
          if d != a && d != b && d != c then
            val widest = math.max(d2(id(a, d)), math.max(d2(id(b, d)), d2(id(c, d))))
            val bound = math.max(base, math.sqrt(widest)) * (1 - 1e-12)
            if bound <= maxDiameter then
              val rounded = bound.toFloat
              lb(size) = if rounded.toDouble > bound then math.nextDown(rounded) else rounded
              pt(size) = d.toShort
              size += 1
          d += 1
        var i = size / 2 - 1
        while i >= 0 do
          siftDown(i)
          i -= 1
        settle()
      }

      def hasHead: Boolean = headKey >= 0
      def headCoefficient: C = if headSign > 0 then scale else negm(scale)

      private def siftDown(start: Int): Unit =
        var i = start
        var done = false
        while !done do
          val (l, r) = (2 * i + 1, 2 * i + 2)
          var m = i
          if l < size && lb(l) < lb(m) then m = l
          if r < size && lb(r) < lb(m) then m = r
          if m == i then done = true
          else
            val (t, q) = (lb(i), pt(i))
            lb(i) = lb(m); pt(i) = pt(m)
            lb(m) = t; pt(m) = q
            i = m

      private def popCandidate(): Int =
        val d = pt(0).toInt
        size -= 1
        lb(0) = lb(size)
        pt(0) = pt(size)
        siftDown(0)
        d

      private def selectBest(): Unit =
        best = -1
        var i = 0
        while i < ready do
          if best < 0 || olderTetra(readyValue(i), readyKey(i), readyValue(best), readyKey(best)) then best = i
          i += 1

      /** Evaluates the candidates whose bound does not exceed the best value in hand, and sets the head. */
      private def settle(): Unit =
        selectBest()
        while size > 0 && (best < 0 || lb(0) <= readyValue(best)) do
          val d = popCandidate()
          val value = tetraGradeOn(a, b, c, d, positionOf(a, b, c, d))
          if value <= maxDiameter then
            if ready == readyKey.length then
              readyKey = java.util.Arrays.copyOf(readyKey, 2 * ready)
              readyValue = java.util.Arrays.copyOf(readyValue, 2 * ready)
              readyPoint = java.util.Arrays.copyOf(readyPoint, 2 * ready)
            readyKey(ready) = tetraIndex(a, b, c, d)
            readyValue(ready) = value
            readyPoint(ready) = d
            ready += 1
            selectBest()
        if best < 0 then headKey = -1L
        else
          headKey = readyKey(best)
          headValue = readyValue(best)
          headSign = if (positionOf(a, b, c, readyPoint(best)) & 1) == 0 then 1 else -1

      /** Takes the head away and finds the next. */
      def advance(): Unit =
        if best >= 0 then
          ready -= 1
          readyKey(best) = readyKey(ready)
          readyValue(best) = readyValue(ready)
          readyPoint(best) = readyPoint(ready)
        settle()

    /** A sum of coboundaries, read in order: a heap of the cursors by their heads. */
    private final class Column:
      private var heap = new Array[Cursor](16)
      private var size = 0
      private var entries = 0L
      private val gathered = mutable.ArrayBuffer.empty[Cursor]
      var leadValue = 0.0
      var leadCoefficient: C = F.zero

      private def before(x: Cursor, y: Cursor): Boolean = olderTetra(x.headValue, x.headKey, y.headValue, y.headKey)

      private def push(cursor: Cursor): Unit =
        if size == heap.length then heap = java.util.Arrays.copyOf(heap, 2 * size)
        heap(size) = cursor
        var i = size
        size += 1
        while i > 0 && before(heap(i), heap((i - 1) / 2)) do
          val up = (i - 1) / 2
          val t = heap(i); heap(i) = heap(up); heap(up) = t
          i = up

      private def pop(): Cursor =
        val top = heap(0)
        size -= 1
        heap(0) = heap(size)
        heap(size) = null
        var i = 0
        var done = false
        while !done do
          val (l, r) = (2 * i + 1, 2 * i + 2)
          var m = i
          if l < size && before(heap(l), heap(m)) then m = l
          if r < size && before(heap(r), heap(m)) then m = r
          if m == i then done = true
          else
            val t = heap(i); heap(i) = heap(m); heap(m) = t
            i = m
        top

      /** Adds `scale` times the coboundary of the triangle `a < b < c`. */
      def add(a: Int, b: Int, c: Int, scale: C): Unit =
        entries += n
        if entries > MaxColumnEntries then throw new Velocech.TooExpensive(MaxColumnEntries, 2)
        val cursor = new Cursor(a, b, c, scale)
        if cursor.hasHead then push(cursor)

      /** The oldest tetrahedron with a coefficient that is not zero (its number), or -1. */
      def leading(): Long =
        var result = -1L
        var done = false
        while !done do
          if size == 0 then done = true
          else
            val key = heap(0).headKey
            gathered.clear()
            var sum = F.zero
            while size > 0 && heap(0).headKey == key do
              val cursor = pop()
              gathered += cursor
              sum = addm(sum, cursor.headCoefficient)
            if isZ(sum) then
              gathered.foreach { cursor =>
                cursor.advance()
                if cursor.hasHead then push(cursor)
              }
            else
              leadValue = gathered(0).headValue
              leadCoefficient = sum
              gathered.foreach(push)
              result = key
              done = true
        result

    private final class CoColumn2(val pivotCoefficient: C, val generator: Array[(Long, C)])

    /** The bars of degree 2. */
    private def degreeTwo(lower: Seq[Bar[C]]): Seq[Bar[C]] =
      // A triangle that kills a class of degree 1 starts none of degree 2.
      val cleared = mutable.HashSet.empty[Long]
      for bar <- lower do bar.deathCell.foreach(t => cleared += triangleIndex(t(0), t(1), t(2)))
      val candidates = uncrowdedTriangles().filterNot(cleared.contains)
      checkTies()
      val values = candidates.map { k =>
        val v = triangleVertices(k)
        triangleGradeOf(v(0), v(1), v(2))
      }
      // Youngest first: the order the other way round from "older".
      val order = candidates.indices
        .sortWith((i, j) => olderTriangle(values(j), candidates(j), values(i), candidates(i)))
      val basis = mutable.HashMap.empty[Long, CoColumn2]
      val table = mutable.HashMap.empty[Long, Array[(Array[Int], C)]]
      val bars = mutable.ArrayBuffer.empty[Bar[C]]
      for i <- order do
        val sigma = candidates(i)
        val sv = triangleVertices(sigma)
        val generator = mutable.HashMap[Long, C](sigma -> F.one)
        val column = new Column
        column.add(sv(0), sv(1), sv(2), F.one)
        var pivot = -1L
        var done = false
        var previous = -1L
        var pivotCoefficient = F.one
        while !done do
          val q = column.leading()
          // Eliminating the leading tetrahedron removes it, so it cannot lead twice in a row: when it does, the field's
          // arithmetic did not cancel (an inexact field) or a coefficient is wrong, and looping would not end.
          if q >= 0 && q == previous then
            throw new IllegalStateException(
              "Velocech: a cocycle column did not reduce; the coefficient field may not be exact enough"
            )
          previous = q
          if q < 0 then done = true
          else
            val qv = tetraVertices(q)
            val partner = upperPartner(qv(0), qv(1), qv(2), qv(3))
            if partner >= 0 then
              val pv = triangleVertices(partner)
              // The position of the removed point among the four gives the sign of the triangle's coboundary at `q`.
              val removed = qv.find(v => v != pv(0) && v != pv(1) && v != pv(2)).get
              val position = qv.indexOf(removed)
              val coefficient = column.leadCoefficient
              val factor = if position % 2 == 0 then negm(coefficient) else coefficient
              column.add(pv(0), pv(1), pv(2), factor)
              generator(partner) = addm(generator.getOrElse(partner, F.zero), factor)
            else
              val stored = basis.getOrElse(q, null)
              if stored == null then
                pivot = q
                pivotCoefficient = column.leadCoefficient
                done = true
              else
                val factor = negm(mulm(column.leadCoefficient, inv(stored.pivotCoefficient)))
                for (g, gc) <- stored.generator do
                  val gv = triangleVertices(g)
                  column.add(gv(0), gv(1), gv(2), mulm(factor, gc))
                  generator(g) = addm(generator.getOrElse(g, F.zero), mulm(factor, gc))
        val gen = generator.filter((_, c) => !isZ(c)).toArray
        val birthValue = originalRadius(sv)
        if pivot >= 0 then
          basis(pivot) = new CoColumn2(pivotCoefficient, gen)
          val qv = tetraVertices(pivot)
          val death = originalRadius(qv)
          deaths2 += ((sigma, pivot))
          if death > birthValue then
            bars += Bar(2, birthValue, death, sv, Some(qv), () => cycleFor2(sigma), () => cocycleFor(sv))
        else
          essentials2 += sigma
          bars += Bar(
            2,
            birthValue,
            Double.PositiveInfinity,
            sv,
            None,
            () => essentialCycleFor2(sigma),
            () => cocycleFor(sv)
          )
        if keepCocycles then
          table(sigma) = gen
            .map((g, c) => (triangleVertices(g), c))
            .sortBy(term => (term._1(0), term._1(1), term._1(2)))
      checkTies()
      if keepCocycles then cocycleTable2 = table.toMap
      bars.toSeq

    // ----------------------------------------------------------------------------------------------------------
    // Cycles of degree 2. The reduced boundary of a bar's death tetrahedron, with the tetrahedra of the finite bars
    // reduced in order of value (Involution's way: only the columns of deaths matter) and a crowded triangle, which is
    // the youngest face of the tetrahedron it is paired with, reduced by that tetrahedron's boundary.
    // ----------------------------------------------------------------------------------------------------------
    private val deaths2 = mutable.ArrayBuffer.empty[(Long, Long)]

    private val essentials2 = mutable.ArrayBuffer.empty[Long]
    private var essentialTable2: Map[Long, Array[(Array[Int], C)]] = null

    /** The cycle of an essential class (a threshold cut its death off): the triangle it is born at, less the chain
      * whose boundary the degree-1 reduction turns its boundary into. That reduction is run again, keeping those
      * chains.
      */
    private def essentialCycleFor2(birth: Long): Array[(Array[Int], C)] = synchronized {
      if essentialTable2 == null then
        val tracker = new Solver[C](x, original, maxDiameter, 1, moved, false, true)
        essentialTable2 = tracker.essentialCycles(essentials2.toSeq)
      essentialTable2(birth)
    }

    /** The cycles `beta - T` of the essential classes born at the triangles `births` (keys). */
    private def essentialCycles(births: Seq[Long]): Map[Long, Array[(Array[Int], C)]] =
      degreeOne()
      births.map { beta =>
        val v = triangleVertices(beta)
        work.clear()
        pushBoundary(v(0), v(1), v(2), F.one)
        chainWork.clear()
        chainWork(beta) = F.one
        if reduceWork(triangleGradeOf(v(0), v(1), v(2)), beta) != null then
          checkTies()
          throw new IllegalStateException(
            "Velocech: the boundary of a triangle that ends no class does not reduce to zero"
          )
        checkTies()
        beta -> chainWork.toArray
          .map((t, c) => (triangleVertices(t), c))
          .sortBy(term => (term._1(0), term._1(1), term._1(2)))
      }.toMap
    private var cyclesTable2: Map[Long, Array[(Array[Int], C)]] = null

    /** The tetrahedron that the crowded triangle `x < y < z` is the youngest face of and is paired with: -1 when no
      * point is inside its ball, -2 when the smallest such point is one of its vertices (then it is the partner of an
      * edge and never a pivot).
      */
    private def lowerPartner(x: Int, y: Int, z: Int): Long =
      val m = smallestInside(x, y, z, d2(id(x, y)), d2(id(x, z)), d2(id(y, z)), x, y, z, -1)
      if m == Int.MaxValue then -1L else if m == x || m == y || m == z then -2L else tetraIndex(x, y, z, m)

    /** Whether the triangle `f1` with value `v1` is younger than `f2` with `v2`: the larger value, then the larger
      * colexicographic number (the smaller is older, as for tetrahedra).
      */
    private def youngerTriangle(v1: Double, f1: Long, v2: Double, f2: Long): Boolean =
      if v1 != v2 then v1 > v2 else colexBefore(f2, f1)

    private def facesOf(q: Long): Array[(Long, Int)] =
      val v = tetraVertices(q)
      Array.tabulate(4) { i =>
        val rest = v.indices.filter(_ != i).map(v)
        (triangleIndex(rest(0), rest(1), rest(2)), if i % 2 == 0 then 1 else -1)
      }

    private def cycleFor2(birth: Long): Array[(Array[Int], C)] = synchronized {
      if cyclesTable2 == null then computeCycles2()
      cyclesTable2.getOrElse(birth, throw new IllegalStateException("Velocech: no cycle for this bar"))
    }

    private def computeCycles2(): Unit =
      val values = deaths2.map { (_, q) =>
        val v = tetraVertices(q)
        tetraGradeOf(v(0), v(1), v(2), v(3))
      }
      val order = deaths2.indices.sortWith((i, j) => olderTetra(values(i), deaths2(i)._2, values(j), deaths2(j)._2))
      val basis = mutable.HashMap.empty[Long, (C, Array[(Long, C)])]
      val table = mutable.HashMap.empty[Long, Array[(Array[Int], C)]]
      for i <- order do
        val (birth, death) = deaths2(i)
        val column = mutable.HashMap.empty[Long, C]
        val value = mutable.HashMap.empty[Long, Double]
        def add(f: Long, c: C): Unit =
          if !isZ(c) then
            val sum = addm(column.getOrElse(f, F.zero), c)
            if isZ(sum) then column.remove(f) else column(f) = sum
            if !value.contains(f) then
              val fv = triangleVertices(f)
              value(f) = triangleGradeOf(fv(0), fv(1), fv(2))
        for (f, sign) <- facesOf(death) do add(f, if sign > 0 then F.one else negm(F.one))
        var pivot = -1L
        var done = false
        var steps = 0L
        while !done do
          if column.isEmpty then done = true
          else
            var f = -1L
            for k <- column.keysIterator do if f < 0 || youngerTriangle(value(k), k, value(f), f) then f = k
            val c = column(f)
            val stored = basis.getOrElse(f, null)
            if stored != null then
              val factor = negm(mulm(c, inv(stored._1)))
              for (g, gc) <- stored._2 do add(g, mulm(factor, gc))
            else
              val fv = triangleVertices(f)
              val partner = lowerPartner(fv(0), fv(1), fv(2))
              if partner >= 0 then
                val faces = facesOf(partner)
                val own = faces.find(_._1 == f).get._2
                val factor = if own > 0 then negm(c) else c
                for (g, sign) <- faces do add(g, if sign > 0 then factor else negm(factor))
              else
                pivot = f
                done = true
            steps += 1
            if steps > 50000000L then throw new Velocech.TooExpensive(MaxWorkEntries, 2)
        if pivot != birth then
          throw new IllegalStateException(
            s"Velocech: the reduced boundary of a tetrahedron has pivot $pivot, not the bar's birth $birth"
          )
        checkTies()
        val terms = column.toArray
        basis(birth) = (column(birth), terms)
        table(birth) =
          terms.map((f, c) => (triangleVertices(f), c)).sortBy(term => (term._1(0), term._1(1), term._1(2)))
      cyclesTable2 = table.toMap
