package org.appliedtopology.tda4j

import scala.collection.mutable

/** Persistent homology of the Cech filtration of a Euclidean point cloud in degrees 0 and 1, by reducing only the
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
  *   - never builds the complex: its memory is two `n x n / 2` tables.
  *
  * Over `Z/p` (a prime) only; the pairs are the same for every field, the columns are not. The bars are those of the
  * Cech filtration (radius, as `Cech`), without zero-length bars.
  *
  * '''General position.''' The pairing argument assumes that no point lies on the boundary of the minimum enclosing
  * ball of a simplex it is not a vertex of and that no two simplices that could meet have the same radius. The run
  * notices ties and near-ties (relative `1e-12`) as it meets them; if it meets one it starts again on the points moved
  * by a random relative `1e-9` (then `1e-8`, `1e-7`), and the bars it reports are those of the original points: each
  * bar's cells are found on the moved points and valued on the original ones. A degenerate cloud (a lattice, cocircular
  * points, duplicates) is therefore computed correctly up to bars shorter than about `1e-7` of the cloud's extent,
  * which may be missing or spurious; a cloud in general position is computed without any change.
  *
  * The representative of a bar is a cycle (`Z/p`), from the reduced column of its death triangle plus the path in the
  * minimum spanning tree that closes it; it is a boundary exactly from the bar's death on.
  */
object Velocech:

  /** The largest number of points: the tables hold one entry per pair of points, and a pair is numbered in an `Int`. */
  val MaxPoints: Int = 32767

  /** Whether the engine can take this input: at least one and at most [[MaxPoints]] points, `Z/p` for a prime `p`. */
  def supports(points: Int, prime: Int): Boolean =
    points >= 1 && points <= MaxPoints && prime >= 2 && prime < (1 << 30) && isPrime(prime)

  /** The most points `Engine.Auto` hands to the engine: the tables take `7 n^2` bytes, 450 MB at this size, and the
    * Cech stream with a small `maxFiltrationValue` can be the smaller computation beyond it. A named `Engine.Velocech`
    * goes up to [[MaxPoints]].
    */
  val AutoMaxPoints: Int = 8000

  /** Whether `Engine.Auto` may choose the engine: [[supports]] and at most [[AutoMaxPoints]] points. */
  def autoSupports(points: Int, prime: Int): Boolean = points <= AutoMaxPoints && supports(points, prime)

  private def isPrime(p: Int): Boolean =
    p >= 2 && (2 to math.sqrt(p.toDouble).toInt).forall(p % _ != 0)

  /** One bar: `birth` and `death` (`PositiveInfinity` when essential) are radii of the original points; `birthCell` and
    * `deathCell` are the vertices of the cells that open and close it (a vertex or an edge, an edge or a triangle);
    * `cycle` is the representative as terms (vertices of an edge or a vertex, a coefficient in `0 until p`), computed
    * when first asked.
    */
  final class Bar(
    val dim: Int,
    val birth: Double,
    val death: Double,
    val birthCell: Array[Int],
    val deathCell: Option[Array[Int]],
    val cycle: () => Array[(Array[Int], Int)]
  )

  /** Thrown by [[run]] when ties among distances or points on a common sphere survive moving the points a little:
    * `Engine.Cohomology` computes such a cloud, and `Engine.Auto` falls back to it.
    */
  open class DegenerateInput(message: String) extends IllegalStateException(message)

  /** The bars of a run and the largest finite value they mention; `moved` tells that the cloud had to be moved. */
  final class Run(val bars: IndexedSeq[Bar], val lastValue: Double, val moved: Boolean)

  /** The bars of degrees `0 .. maxDimension` (0 or 1) of the Cech filtration of `points` over `Z/prime`, up to radius
    * `maxRadius`.
    */
  def run(points: Array[Array[Double]], prime: Int, maxDimension: Int = 1, maxRadius: Option[Double] = None): Run =
    require(maxDimension == 0 || maxDimension == 1, s"Velocech: maxDimension must be 0 or 1, got $maxDimension")
    require(
      supports(points.length, prime),
      s"Velocech: needs between 1 and $MaxPoints points and Z/p for a prime p below 2^30, got ${points.length} " +
        s"points and p = $prime"
    )
    val maxDiameter = maxRadius.fold(Double.PositiveInfinity)(2 * _)
    val extent =
      if points.isEmpty || points.head.isEmpty then 1.0
      else
        val spans = points.head.indices.map(k => points.map(_(k)).max - points.map(_(k)).min)
        if spans.max > 0 then spans.max else 1.0
    def attempt(relative: Double, seed: Long): Option[Run] =
      val used =
        if relative == 0 then points
        else
          val rng = new scala.util.Random(seed)
          points.map(_.map(c => c + relative * extent * (2 * rng.nextDouble() - 1)))
      val solver = new Solver(used, points, prime, maxDiameter, maxDimension, relative != 0)
      try Some(solver.solve())
      catch
        case _: Solver.Degenerate => None
    // A move leaves a near-tie within `Tol` of an edge or a ball with a small chance, and a lattice has thousands of
    // them to avoid, so the sizes come round again with other draws.
    val perturbations = Seq(0.0, 1e-9, 1e-8, 1e-7, 1e-9, 1e-8, 1e-7)
    perturbations.iterator.zipWithIndex
      .map((relative, i) => attempt(relative, 20261213L + i))
      .collectFirst { case Some(done) => done }
      .getOrElse(
        throw new Velocech.DegenerateInput(
          "Velocech: the points stayed degenerate when moved by a relative 1e-9 to 1e-7; use Engine.Cohomology"
        )
      )

  private object Solver:
    /** A tie or near-tie was met: the general-position argument does not apply to this run. */
    final class Degenerate extends RuntimeException with scala.util.control.NoStackTrace

  /** One run on the points `x` (the cloud as the decisions see it), valued on `original`. */
  private final class Solver(
    x: Array[Array[Double]],
    original: Array[Array[Double]],
    p: Int,
    maxDiameter: Double,
    maxDimension: Int,
    moved: Boolean
  ):
    private val n = x.length
    private val dimension = if n == 0 then 0 else x.head.length
    private val Tol = 1e-12
    private val maxDiameter2 = maxDiameter * maxDiameter

    // ----------------------------------------------------------------------------------------------------------
    // Arithmetic in Z/p.
    // ----------------------------------------------------------------------------------------------------------
    private def addm(a: Int, b: Int): Int =
      val s = a + b; if s >= p || s < 0 then s - p else s
    private def mulm(a: Int, b: Int): Int = ((a.toLong * b) % p).toInt
    private def negm(a: Int): Int = if a == 0 then 0 else p - a
    private def inv(a: Int): Int =
      var result = 1L
      var base = a.toLong % p
      var e = p - 2
      while e > 0 do
        if (e & 1) == 1 then result = result * base % p
        base = base * base % p
        e >>= 1
      result.toInt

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
    private final class Col(val ids: Array[Int], val cs: Array[Int], val grade: Double, val idx: Long):
      val pivotInverse: Int = inv(cs(0))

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
      val (x, y, z) =
        if a < b then if b < c then (a, b, c) else if a < c then (a, c, b) else (c, a, b)
        else if a < c then (b, a, c)
        else if b < c then (b, c, a)
        else (c, b, a)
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
      var cs = new Array[Int](64)
      var size = 0
      var topId = 0
      var topC = 0

      def clear(): Unit = size = 0

      private def later(e1: Int, e2: Int): Boolean =
        val (v1, v2) = (d2(e1), d2(e2))
        if v1 != v2 then v1 > v2
        else
          if e1 != e2 then tied = true
          e1 > e2

      def push(e: Int, c: Int): Unit =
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
        cs(i) = c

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
          var c = cs(0)
          removeTop()
          while size > 0 && ids(0) == e do
            c = addm(c, cs(0))
            removeTop()
          if c != 0 then
            topId = e
            topC = c
            return true
        false

    private val work = new Heap
    private val outIds = new mutable.ArrayBuilder.ofInt
    private val outCs = new mutable.ArrayBuilder.ofInt

    /** Pushes the boundary of the triangle `x < y < z`: `yz - xz + xy`. */
    private def pushBoundary(x: Int, y: Int, z: Int, factor: Int): Unit =
      work.push(id(y, z), factor)
      work.push(id(x, z), negm(factor))
      work.push(id(x, y), factor)

    /** Adds `-c` times the boundary of `abw` over its coefficient at `e` (an edge of it), leaving `e` out. */
    private def eliminateCrowded(e: Int, a: Int, b: Int, w: Int, c: Int): Unit =
      val (x, y, z) = sorted(a, b, w)
      val own = if e == id(y, z) then 1 else if e == id(x, z) then p - 1 else 1
      // ∂(xyz) = yz - xz + xy; e's coefficient is `own`, which is its own inverse.
      val factor = mulm(c, own)
      if e != id(y, z) then work.push(id(y, z), negm(factor))
      if e != id(x, z) then work.push(id(x, z), factor)
      if e != id(x, y) then work.push(id(x, y), negm(factor))

    private def sorted(a: Int, b: Int, c: Int): (Int, Int, Int) =
      if a < b then if b < c then (a, b, c) else if a < c then (a, c, b) else (c, a, b)
      else if a < c then (b, a, c)
      else if b < c then (b, c, a)
      else (c, b, a)

    private def eliminateStored(sc: Col, c: Int): Unit =
      val factor = mulm(c, sc.pivotInverse)
      var i = 1
      while i < sc.ids.length do
        work.push(sc.ids(i), negm(mulm(factor, sc.cs(i))))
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
        triangleIndex(a, b, w) <= idx

    private def storedPrecedes(sc: Col, grade: Double, idx: Long): Boolean =
      if sc.grade < grade then true
      else if sc.grade > grade then false
      else if sc.idx == idx then true
      else
        tie()
        sc.idx < idx

    /** Reduces the column in `work` against the stored columns that come before (`grade`, `idx`), every entry (so the
      * result has no entry that a stored column could remove). Null when it reduces to zero; otherwise the reduced
      * column, whose pivot has no stored column before it.
      */
    private def reduceWork(grade: Double, idx: Long): Col =
      outIds.clear()
      outCs.clear()
      var kept = 0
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
            outIds += e; outCs += c; kept += 1
        else
          val sc = store.getOrElse(e, null)
          if sc != null && storedPrecedes(sc, grade, idx) then eliminateStored(sc, c)
          else
            outIds += e; outCs += c; kept += 1
      if kept == 0 then null else new Col(outIds.result(), outCs.result(), grade, idx)

    private def reduceEntries(ids: Array[Int], cs: Array[Int], grade: Double, idx: Long): Col =
      work.clear()
      var i = 0
      while i < ids.length do
        work.push(ids(i), cs(i))
        i += 1
      reduceWork(grade, idx)

    /** The largest grade among the columns it takes to reduce the edge `e` to zero (0 if only tree edges), or infinity
      * when it does not reduce to zero: the edge's class is dead from this grade on.
      */
    private def deadGrade(e: Int): Double =
      work.clear()
      work.push(e, 1)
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
      pushBoundary(x, y, z, 1)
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
        column = if old == null then null else reduceEntries(old.ids, old.cs, old.grade, old.idx)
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
        case _ =>
          triangleDiameter(
            originalD2(vertices(0), vertices(1)),
            originalD2(vertices(0), vertices(2)),
            originalD2(vertices(1), vertices(2))
          ) / 2

    def solve(): Run =
      val bars = mutable.ArrayBuffer.empty[Bar]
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
      for e <- ordered do
        val vs = edgeVertices(e)
        val (ra, rb) = (find(vs(0)), find(vs(1)))
        val (dying, survivor) = if oldest(ra) > oldest(rb) then (ra, rb) else (rb, ra)
        val (young, old) = (oldest(dying), oldest(survivor))
        val death = originalRadius(vs)
        last = math.max(last, death)
        // Two equal points are one class from the start: no bar.
        if death > 0.0 then
          bars += Bar(
            0,
            0.0,
            death,
            Array(young),
            Some(vs),
            () => Array((Array(young), 1), (Array(old), p - 1))
          )
        root(dying) = survivor
      for v <- 0 until n if find(v) == v do
        bars += Bar(0, 0.0, Double.PositiveInfinity, Array(oldest(v)), None, () => Array((Array(oldest(v)), 1)))
      if maxDimension >= 1 && n >= 3 then bars ++= degreeOne()
      for b <- bars if b.death.isFinite do last = math.max(last, b.death)
      Run(bars.toIndexedSeq, last, moved)

    private def degreeOne(): Seq[Bar] =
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
      val bars = mutable.ArrayBuffer.empty[Bar]
      for (pivot, column) <- store do
        val birthCell = edgeVertices(pivot)
        val deathCell = triangleVertices(column.idx)
        val (birth, death) = (originalRadius(birthCell), originalRadius(deathCell))
        if death > birth then bars += Bar(1, birth, death, birthCell, Some(deathCell), () => cycleOf(column))
      i = 0
      while i < count do
        val rho = vals(i)
        if witnessOf(rho) == Uncrowded && !store.contains(rho) then
          val cell = edgeVertices(rho)
          val single = new Col(Array(rho), Array(1), math.sqrt(d2(rho)), -1L)
          bars += Bar(1, originalRadius(cell), Double.PositiveInfinity, cell, None, () => cycleOf(single))
        i += 1
      bars.toSeq

    /** The cycle of a reduced column: its edges, and the tree edges that make its boundary zero. */
    private def cycleOf(column: Col): Array[(Array[Int], Int)] =
      val balance = new Array[Int](n)
      var i = 0
      while i < column.ids.length do
        val b = edgeB(column.ids(i))
        val a = column.ids(i) - tri(b)
        balance(b) = addm(balance(b), column.cs(i))
        balance(a) = addm(balance(a), negm(column.cs(i)))
        i += 1
      // The tree edge from each vertex to its parent, leaves first: it carries what the vertex still needs.
      val need = balance.map(negm)
      val terms = mutable.ArrayBuffer.empty[(Array[Int], Int)]
      i = 0
      while i < column.ids.length do
        terms += ((edgeVertices(column.ids(i)), column.cs(i)))
        i += 1
      var k = n - 1
      while k >= 1 do
        val v = primOrder(k)
        val u = parent(v)
        if d2(id(v, u)) <= maxDiameter2 && need(v) != 0 then
          val t = if v > u then need(v) else negm(need(v))
          // the edge (min, max) with coefficient t puts +t on its larger end and -t on its smaller one
          need(u) = if v > u then addm(need(u), t) else addm(need(u), negm(t))
          terms += ((if v > u then Array(u, v) else Array(v, u), t))
        k -= 1
      terms.toArray
