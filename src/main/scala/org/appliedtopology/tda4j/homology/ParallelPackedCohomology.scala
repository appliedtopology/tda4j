package org.appliedtopology.tda4j

import scala.collection.mutable

/** The engine behind `Persistence.Engine.ParallelRipser` (#192, #194, #220): Vietoris-Rips persistent cohomology over
  * F_p on implicit coboundaries, as the packed Ripser engine computes it (clearing, apparent pairs, a heap working
  * column, cofacets enumerated on the fly), with each degree's columns cut into units of whole edge blocks and the
  * units reduced in parallel. A column whose pivot leaves its unit is deferred: the deferred columns go on in parallel
  * while their pivots are owned by the units' pairs (phase 2a), then one by one in the sequential order (phase 2b). The
  * pairs, and the reduction log of every column, are those of one sequential reduction in the same order.
  *
  * A simplex is one `Long` key: its block (1 + the rank of its last longest edge, edges ranked by length and then by an
  * [[EdgeTies]] order, the lexicographic one unless asked otherwise; 0 for a vertex) above its combinatorial index
  * `index`, or `mask - index` when a larger index is older (the default, as in the packed engine; [[BlockOrder]]
  * chooses). Within one dimension, ascending keys are the filtration order, oldest first. When the block and the index
  * do not fit in one `Long` together (`Space.wide`), a key is the index part alone, which still names the simplex
  * within its dimension, and the block beside it in every array, heap and column that orders keys; the order is then by
  * block, then key. Coefficients are `Int`s mod `p`.
  *
  * `persistence(space, threads, unitsPerThread, ...)` cuts each degree into `threads * unitsPerThread` units; they run
  * on the threads `Parallel` has where the call is (`Parallel.withThreads(n)`, else the common pool), one after the
  * other when `threads` is 1 and on JavaScript. `threads` 1 with 1 unit per thread is the sequential reduction. The
  * command-line driver is `ParallelPackedCohomologyDriver` (JVM, in the test tree).
  */
object ParallelPackedCohomology:

  /** The largest prime a run can use: coefficients are `Int`s in `[0, p)`, so `p` is any prime below 2^31 (the Mersenne
    * prime 2^31 - 1 is the largest). Products and sums of two residues are formed in `Long`.
    */
  val MaxPrime: Int = Int.MaxValue

  /** Up to this prime the inverses are a table; above it they are computed by the extended Euclidean algorithm. */
  val InverseTableLimit: Int = 1 << 20

  /** The inverse of `a` in `1 until p` mod the prime `p`, by the extended Euclidean algorithm in `Long`. */
  private[tda4j] def euclidInverse(a: Int, p: Int): Int =
    var (r0, r1) = (p.toLong, a.toLong)
    var (t0, t1) = (0L, 1L)
    while r1 != 0 do
      val q = r0 / r1
      val r2 = r0 - q * r1
      r0 = r1
      r1 = r2
      val t2 = t0 - q * t1
      t0 = t1
      t1 = t2
    (((t0 % p) + p) % p).toInt

  /** Up to this many points the rank of an edge is looked up in a dense `n x n` table (at most 64 MB); above it, in the
    * sorted neighbour list of one end (memory proportional to the edges, and no `n x n` array). The table is about a
    * quarter faster where nearly every pair is an edge; the lists need a fifth of the memory on sparse graphs.
    */
  val DenseRankLimit: Int = 4096

  /** The most edges a `Space` takes: they are indexed by `Int` ranks in arrays. */
  val MaxEdges: Int = Int.MaxValue - 16

  /** How edges of one length are ranked, which decides the edge a simplex is filed under: its block is that of the
    * last, in this order, of its longest edges. Every order gives the same barcode; they differ in which zero-length
    * pairs form and so in how many columns need reducing. An edge is `{a, b}` with `a < b`; its combinatorial index is
    * `C(b, 2) + a`.
    *
    *   - `Lexicographic` (default): by `a`, then by `b`, ascending. The simplex's block is the lexicographically
    *     largest of its longest edges. This is Bauer's `--ties lexicographic` (`ripser-dev`, `hybrid/pruned.cpp`).
    *   - `ReverseLexicographic`: by `a`, then by `b`, descending.
    *   - `Colexicographic`: by `b`, then by `a`, ascending: increasing combinatorial index. The block is that of the
    *     largest-index longest edge: the order of Bauer's hybrid and `ripser-forest` (`--ties increasing`, their
    *     default).
    *   - `ReverseColexicographic`: decreasing combinatorial index. The block is that of the smallest-index longest
    *     edge: Ripser's own order of equal edges, as in `ripser.cpp` built with `EDGE_LEXICOGRAPHIC` (`--ties
    *     decreasing`).
    *   - `Shuffled`: by a fixed hash of the combinatorial index (Bauer's `--ties random`): a control that has no
    *     structure to exploit.
    */
  enum EdgeTies:
    case Lexicographic, ReverseLexicographic, Colexicographic, ReverseColexicographic, Shuffled

  object EdgeTies:
    /** The option's name as the facades spell it: `lexicographic`, `reverse-lexicographic`, `colexicographic`,
      * `reverse-colexicographic`, `shuffled`.
      */
    def parse(name: String): EdgeTies =
      values
        .find(_.name == name)
        .getOrElse(
          throw new IllegalArgumentException(
            s"unknown edge tie order '$name': ${values.map(_.name).mkString(", ")}"
          )
        )

    extension (ties: EdgeTies)
      def name: String = ties match
        case Lexicographic          => "lexicographic"
        case ReverseLexicographic   => "reverse-lexicographic"
        case Colexicographic        => "colexicographic"
        case ReverseColexicographic => "reverse-colexicographic"
        case Shuffled               => "shuffled"

    // splitmix64's finalizer on the combinatorial index of the edge {a < b}, compared as a signed Long.
    private def shuffle(a: Int, b: Int): Long =
      var z = (b.toLong * (b - 1) / 2 + a) + 0x9e3779b97f4a7c15L
      z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
      z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
      z ^ (z >>> 31)

    /** The edges `{as(x), bs(x)}` of lengths `ls(x)`, as the indices `x` in the order of an [[EdgeRanking]]: by length,
      * then by `ties`. Edges listed as the pass over all pairs lists them (`bs` ascending, then `as`) are put in the
      * order of `ties` first, by reversing or by one counting sort, and then sorted by length alone with a stable sort
      * on primitive arrays; any other listing, and `Shuffled`, go through the comparison `before`.
      */
    private[tda4j] def sortByLength(ties: EdgeTies, as: Array[Int], bs: Array[Int], ls: Array[Double]): Array[Int] =
      val m = as.length
      def colexicographic: Boolean =
        var x = 1
        var ok = true
        while ok && x < m do
          ok = bs(x - 1) < bs(x) || bs(x - 1) == bs(x) && as(x - 1) < as(x)
          x += 1
        ok
      def reversed(order: Array[Int]): Array[Int] =
        var lo = 0
        var hi = order.length - 1
        while lo < hi do
          val t = order(lo)
          order(lo) = order(hi)
          order(hi) = t
          lo += 1
          hi -= 1
        order
      // By `as` and then `bs`: a stable counting sort by `as` of the listing, which is by `bs`.
      def lexicographic: Array[Int] =
        val start = new Array[Int](math.max(as.maxOption.getOrElse(0), 0) + 2)
        var x = 0
        while x < m do
          start(as(x) + 1) += 1
          x += 1
        x = 0
        while x < start.length - 1 do
          start(x + 1) += start(x)
          x += 1
        val order = new Array[Int](m)
        x = 0
        while x < m do
          order(start(as(x))) = x
          start(as(x)) += 1
          x += 1
        order
      if ties == Shuffled || !colexicographic then
        val tieBefore = before(ties, as, bs)
        SortIndices.sort(
          m,
          (x, y) =>
            val c = java.lang.Double.compare(ls(x), ls(y))
            c < 0 || c == 0 && tieBefore(x, y)
        )
      else
        val arrangement = ties match
          case Colexicographic        => Array.range(0, m)
          case ReverseColexicographic => reversed(Array.range(0, m))
          case Lexicographic          => lexicographic
          case ReverseLexicographic   => reversed(lexicographic)
          case Shuffled               => throw IllegalStateException("handled above")
        SortIndices.stableByKey(ls, arrangement)

    /** Whether the edge `{as(x), bs(x)}` comes before `{as(y), bs(y)}` among edges of one length. */
    private[tda4j] def before(ties: EdgeTies, as: Array[Int], bs: Array[Int]): (Int, Int) => Boolean = ties match
      case Lexicographic          => (x, y) => as(x) < as(y) || as(x) == as(y) && bs(x) < bs(y)
      case ReverseLexicographic   => (x, y) => as(y) < as(x) || as(x) == as(y) && bs(y) < bs(x)
      case Colexicographic        => (x, y) => bs(x) < bs(y) || bs(x) == bs(y) && as(x) < as(y)
      case ReverseColexicographic => (x, y) => bs(y) < bs(x) || bs(x) == bs(y) && as(y) < as(x)
      case Shuffled               =>
        (x, y) =>
          val (hx, hy) = (shuffle(as(x), bs(x)), shuffle(as(y), bs(y)))
          hx < hy

  /** Which of two simplices of one dimension filed under the same block (the same last longest edge) enters the
    * filtration first, by combinatorial index: the index of `{v_0 < ... < v_k}` is `C(v_k, k + 1) + ... + C(v_0, 1)`,
    * the order of the combinatorial number system. Every direction gives the same barcode; they differ in which pairs
    * are apparent, since the oldest cofacet of a column and the youngest facet of a cofacet are the ones that add and
    * drop the largest vertex outside the block's edge in one direction, and the smallest in the other.
    *
    *   - `LargerIndexFirst` (default): the larger index is older: Ripser's own order within a diameter. The oldest
    *     cofacet of a column adds the largest qualifying vertex.
    *   - `SmallerIndexFirst`: the smaller index is older: the order of Bauer's hybrid and `ripser-forest`
    *     (`ORDER_CONVENTIONS.md` of `ripser-dev`). The oldest cofacet adds the smallest qualifying vertex.
    *
    * Vertices (which share block 0) and the simplices of dimension 1 (one to a block) follow it too, which changes
    * which vertex of a merging pair is the older and so only the pairing of degree 0, never its bars.
    */
  enum BlockOrder:
    case LargerIndexFirst, SmallerIndexFirst

  object BlockOrder:
    /** The option's name as the facades spell it: `larger-index-first`, `smaller-index-first`. */
    def parse(name: String): BlockOrder =
      values
        .find(_.name == name)
        .getOrElse(
          throw new IllegalArgumentException(
            s"unknown block order '$name': ${values.map(_.name).mkString(", ")}"
          )
        )

    extension (order: BlockOrder)
      def name: String = order match
        case LargerIndexFirst  => "larger-index-first"
        case SmallerIndexFirst => "smaller-index-first"

  // The edges `{a, b}` with `a < b` of neighbour lists, in the order the pass over all pairs collects them (`b` ascending,
  // then `a` ascending): a list is ascending, so the entries below `b` open the list of `b`.
  private def lowerEdges(lists: NeighbourLists, n: Int): (Array[Int], Array[Int], Array[Double]) =
    val count = lists.entryCount / 2
    val as = new Array[Int](count)
    val bs = new Array[Int](count)
    val ls = new Array[Double](count)
    var k = 0
    var b = 0
    while b < n do
      var e = lists.offsets(b)
      val end = lists.offsets(b + 1)
      while e < end && lists.targets(e) < b do
        as(k) = lists.targets(e)
        bs(k) = b
        ls(k) = lists.distances(e)
        k += 1
        e += 1
      b += 1
    require(
      k == count,
      s"ParallelPackedCohomology: neighbour lists that are not symmetric ($k edges below, $count pairs)"
    )
    (as, bs, ls)

  /** The edges of a metric within a threshold, ranked by length and then by an [[EdgeTies]] order, with each edge's
    * rank looked up in a dense `n x n` table (up to [[DenseRankLimit]] points) or in sorted neighbour lists. A rank is
    * a position in the filtration order of the edges: it is what `Space` files a simplex under, and what
    * [[EdgeRankedMetricSpace]] hands an engine in place of the length.
    */
  open class EdgeRanking(
    val n: Int,
    distance: (Int, Int) => Double,
    val threshold: Double,
    // How edges of one length are ranked.
    val edgeTies: EdgeTies = EdgeTies.Lexicographic,
    // Neighbour lists even where the dense table would do: for tests of the large-n layout.
    forceSparseRanks: Boolean = false,
    // The neighbours of every point within the threshold, when the metric finds them faster than the pass over all pairs
    // (`FiniteMetricSpace.neighbourListsWithin`): the edges are read off them, in the order the pass collects them. By
    // name, so a caller does not hold the lists while the engine runs.
    edgeLists: => Option[NeighbourLists] = None
  ):
    val sparseRanks: Boolean = forceSparseRanks || n > DenseRankLimit
    val rank: Array[Int] = if sparseRanks then new Array[Int](0) else Array.fill(n * n)(-1)
    private val (ea, eb, el) =
      val (a0, b0, l0) = edgeLists match
        case Some(lists) => lowerEdges(lists, n)
        case None        =>
          val as = mutable.ArrayBuilder.ofInt()
          val bs = mutable.ArrayBuilder.ofInt()
          val ls = mutable.ArrayBuilder.ofDouble()
          for b <- 0 until n; a <- 0 until b do
            // the larger first, as ripser.cpp and `ExplicitMetricSpace` read it; a row of a cached matrix
            val l = distance(b, a)
            if l <= threshold then
              require(
                as.length < MaxEdges,
                s"ParallelPackedCohomology: more than $MaxEdges edges within the threshold; lower the filtration value"
              )
              as += a; bs += b; ls += l
          (as.result(), bs.result(), ls.result())
      val order = EdgeTies.sortByLength(edgeTies, a0, b0, l0)
      val m = order.length
      val (as, bs, ls) = (new Array[Int](m), new Array[Int](m), new Array[Double](m))
      var r = 0
      while r < m do
        as(r) = a0(order(r))
        bs(r) = b0(order(r))
        ls(r) = l0(order(r))
        r += 1
      (as, bs, ls)
    val edgeA: Array[Int] = ea
    val edgeB: Array[Int] = eb
    val edgeLength: Array[Double] = el
    // neighbours(a): the vertices joined to `a` by an edge within the threshold, ascending; neighbourRank(a)(i): that edge's rank.
    private val lists: (Array[Array[Int]], Array[Array[Int]]) =
      if !sparseRanks then
        for r <- edgeA.indices do
          rank(edgeA(r) * n + edgeB(r)) = r
          rank(edgeB(r) * n + edgeA(r)) = r
        (null, null)
      else
        val degree = new Array[Int](n)
        for r <- edgeA.indices do
          degree(edgeA(r)) += 1
          degree(edgeB(r)) += 1
        val nb = Array.tabulate(n)(a => new Array[Int](degree(a)))
        val nr = Array.tabulate(n)(a => new Array[Int](degree(a)))
        // Fill by increasing neighbour: visit the edges ordered by (smaller end, larger end).
        val at = new Array[Int](n)
        val byEnds = SortIndices.sort(
          edgeA.length,
          (x, y) => edgeA(x) < edgeA(y) || edgeA(x) == edgeA(y) && edgeB(x) < edgeB(y)
        )
        // Lower neighbours of b are the a < b of the edges (a, b), in ascending a; upper neighbours of a come after.
        // Two passes keep every list ascending: first (a < b) as b's lower neighbours, then as a's upper neighbours.
        for r <- byEnds do
          val (a, b) = (edgeA(r), edgeB(r))
          nb(b)(at(b)) = a; nr(b)(at(b)) = r; at(b) += 1
        for r <- byEnds do
          val (a, b) = (edgeA(r), edgeB(r))
          nb(a)(at(a)) = b; nr(a)(at(a)) = r; at(a) += 1
        (nb, nr)

    val neighbours: Array[Array[Int]] = lists._1
    val neighbourRank: Array[Array[Int]] = lists._2

    /** Points the cursors `cur(0 until k)` at the end of the neighbour lists of `vs(0 until k)`, before a scan down. */
    def startDown(cur: Array[Int], vs: Array[Int], k: Int): Unit =
      if sparseRanks then
        var i = 0
        while i < k do
          cur(i) = neighbours(vs(i)).length - 1
          i += 1

    /** The rank of `{a, v}` for the `u`-th vertex `a` of a column, in a scan where `v` only decreases (after
      * `startDown`).
      */
    def rankDown(cur: Array[Int], u: Int, a: Int, v: Int): Int =
      if !sparseRanks then rank(a * n + v)
      else
        val list = neighbours(a)
        var c = cur(u)
        while c >= 0 && list(c) > v do c -= 1
        cur(u) = c
        if c >= 0 && list(c) == v then neighbourRank(a)(c) else -1

    /** Points the cursors `cur(0 until k)` at the start of the neighbour lists of `vs(0 until k)`, before a scan up. */
    def startUp(cur: Array[Int], vs: Array[Int], k: Int): Unit =
      if sparseRanks then
        var i = 0
        while i < k do
          cur(i) = 0
          i += 1

    /** The rank of `{a, v}` for the `u`-th vertex `a` of a column, in a scan where `v` only increases (after
      * `startUp`).
      */
    def rankUp(cur: Array[Int], u: Int, a: Int, v: Int): Int =
      if !sparseRanks then rank(a * n + v)
      else
        val list = neighbours(a)
        var c = cur(u)
        while c < list.length && list(c) < v do c += 1
        cur(u) = c
        if c < list.length && list(c) == v then neighbourRank(a)(c) else -1

    /** The rank of the edge `{a, b}`, or -1 when it is longer than the threshold. */
    def rankOf(a: Int, b: Int): Int =
      if !sparseRanks then rank(a * n + b)
      else
        val list = neighbours(a)
        var lo = 0
        var hi = list.length - 1
        var result = -1
        while lo <= hi do
          val mid = (lo + hi) >>> 1
          val x = list(mid)
          if x < b then lo = mid + 1
          else if x > b then hi = mid - 1
          else
            result = neighbourRank(a)(mid); lo = hi + 1
        result

  /** `base` with the length of every edge within `threshold` replaced by its rank, 1, 2, ... in the order of an
    * [[EdgeRanking]] (0 on the diagonal, infinity past the threshold). An engine that orders simplices by diameter and
    * then by index, run on this, orders them by their last edge in that ranking: ripser.cpp's edge-lexicographic order
    * for `EdgeTies.ReverseColexicographic` (`EDGE_LEXICOGRAPHIC`), and the order of the other `EdgeTies` as they are
    * named. Give the engine `limit` as its `maxFiltrationValue`, and read what comes back in lengths with `lengthOf`.
    * Memory: the ranking, a dense table of `n^2` `Int`s up to [[DenseRankLimit]] points, sorted neighbour lists above.
    */
  open class EdgeRankedMetricSpace(base: FiniteMetricSpace[Int], threshold: Double, ties: EdgeTies)
      extends FiniteMetricSpace[Int]:
    val ranking: EdgeRanking =
      EdgeRanking(
        base.size,
        base.distance(_, _),
        threshold,
        ties,
        edgeLists = base.neighbourListsWithin(threshold, Long.MaxValue)
      )

    /** The largest rank: every edge within the threshold is at most this. */
    def limit: Double = ranking.edgeA.length.toDouble

    /** The length of the edge whose rank `value` is (0 and infinity stay as they are). */
    def lengthOf(value: Double): Double =
      if value <= 0.0 || value.isInfinite then value else ranking.edgeLength(value.toInt - 1)

    def distance(x: Int, y: Int): Double =
      if x == y then 0.0
      else
        val r = ranking.rankOf(x min y, x max y)
        if r < 0 then Double.PositiveInfinity else r + 1.0
    def size: Int = base.size
    def elements: Iterable[Int] = Range(0, size)
    def contains(x: Int): Boolean = 0 <= x && x < size

  /** The edges within the threshold ranked, and the key encoding. */
  open class Space(
    nPoints: Int,
    distance: (Int, Int) => Double,
    threshold0: Double,
    val maxDim: Int,
    val p: Int,
    // Find apparent pairs Ripser's way (every facet's block from its pairs) instead of from the block's edge.
    val ripserApparent: Boolean = false,
    // Two-word keys even where one Long would do: for tests of the wide layout.
    forceWide: Boolean = false,
    // Neighbour lists even where the dense table would do: for tests of the large-n layout.
    forceSparseRanks: Boolean = false,
    // How edges of one length are ranked.
    edgeTies: EdgeTies = EdgeTies.Lexicographic,
    // Which of two simplices of one block is older.
    val blockOrder: BlockOrder = BlockOrder.LargerIndexFirst,
    // Find the columns of each degree by the maximal-facet forest (`ForestColumns`) instead of listing every simplex of the
    // degree and testing it, where that applies; `false` is the listing, the oracle of the specs.
    val forestColumns: Boolean = true,
    // Keep a working column as lazily generated cofacet streams (`CofacetStream`) instead of every entry of every added
    // coboundary, where that applies; `false` is the eager heap, the oracle of the specs.
    val streams: Boolean = true,
    // The neighbours within the threshold when the metric finds them faster than the pass over all pairs: see `EdgeRanking`.
    edgeLists: => Option[NeighbourLists] = None
  ) extends EdgeRanking(nPoints, distance, threshold0, edgeTies, forceSparseRanks, edgeLists):
    /** `binom(q)(v)` = C(v, q), for simplices of up to `maxDim + 2` vertices. */
    val binom: Array[Array[Long]] = Array.tabulate(maxDim + 3, n + 1)((q, v) => SimplexIndexing.binomial(v, q))
    // C(n, q) is not monotone in q: the largest index over every size used.
    val bits: Int = 64 - java.lang.Long.numberOfLeadingZeros((1 to math.min(maxDim + 2, n)).map(q => binom(q)(n)).max)
    require(bits <= 63, s"combinatorial indices do not fit in a Long: C($n, q) needs $bits bits for q <= ${maxDim + 2}")

    /** Whether keys are two words: the block and the index need more than 63 bits together. */
    val wide: Boolean = forceWide || bits + (32 - Integer.numberOfLeadingZeros(edgeA.length + 1)) > 63
    val mask: Long = if bits == 63 then Long.MaxValue else (1L << bits) - 1

    /** Whether the smaller combinatorial index is the older one (`BlockOrder.SmallerIndexFirst`). */
    val smallerFirst: Boolean = blockOrder == BlockOrder.SmallerIndexFirst

    /** Whether a working column is a set of cofacet streams: apparent pairs from the block's edge (one-word or two-word
      * keys alike).
      */
    val byStreams: Boolean = streams && !ripserApparent

    /** The neighbours of every vertex by the rank of their edges, which the streams walk (made when first needed). */
    lazy val rankedNeighbours: RankedNeighbours = RankedNeighbours.of(this)
    // The index part of a key is `index ^ flip`: `mask - index` (the larger index sorts first) or `index`.
    private val flip: Long = if smallerFirst then 0L else mask
    // Inverses: a table up to `InverseTableLimit` (one lookup in the inner loop), the extended Euclidean algorithm in
    // Long above it (a table of p entries would not fit for p near 2^31; the inverse is needed once per column added).
    require(p <= MaxPrime, s"ParallelPackedCohomology: coefficients are Ints, so p <= $MaxPrime, got $p")

    /** The inverse of each residue, as a table; empty above `InverseTableLimit` (use `inverseOf`). */
    val inverse: Array[Int] =
      if p > InverseTableLimit then Array.emptyIntArray
      else Array.tabulate(p)(a => if a == 0 then 0 else euclidInverse(a, p))

    /** The inverse of `a` mod `p` (`a` in `1 until p`); 0 for 0. */
    def inverseOf(a: Int): Int = if p > InverseTableLimit then euclidInverse(a, p) else inverse(a)

    /** A one-word key's block; a two-word key carries its block beside it. */
    def block(key: Long): Int =
      if wide then throw IllegalStateException("a two-word key carries its block beside it")
      (key >>> bits).toInt
    def index(key: Long): Long = (key & mask) ^ flip
    def key(block: Int, index: Long): Long = if wide then index ^ flip else (block.toLong << bits) | (index ^ flip)
    def value(block: Int): Double = if block == 0 then 0.0 else edgeLength(block - 1)

    /** The `size` vertices of the simplex at `index`, ascending, into `out`. */
    def decode(index: Long, size: Int, out: Array[Int]): Unit =
      var idx = index
      var q = size
      var hi = n - 1
      while q >= 1 do
        // the largest v with C(v, q) <= idx
        var lo = q - 1
        var h = hi
        while lo < h do
          val mid = (lo + h + 1) >>> 1
          if binom(q)(mid) <= idx then lo = mid else h = mid - 1
        out(q - 1) = lo
        idx -= binom(q)(lo)
        hi = lo - 1
        q -= 1

    def indexOf(vs: Array[Int], size: Int): Long =
      var idx = 0L
      var i = 0
      while i < size do
        idx += binom(i + 1)(vs(i))
        i += 1
      idx

  /** A working column: a binary min-heap of (key, coefficient), equal keys combined when they reach the top. With
    * two-word keys (`wide`) each entry also holds its block, and entries are ordered by block, then key.
    */
  open class Heap(wide: Boolean, bits: Int):
    private var keys = new Array[Long](256)
    private var coefs = new Array[Int](256)
    private var blocks: Array[Int] = if wide then new Array[Int](256) else null
    var size = 0
    def clear(): Unit = size = 0
    private inline def less(k1: Long, b1: Int, k2: Long, b2: Int): Boolean =
      if wide then b1 < b2 || b1 == b2 && k1 < k2 else k1 < k2
    private inline def blockAt(i: Int): Int = if wide then blocks(i) else 0
    private inline def set(i: Int, k: Long, b: Int, c: Int): Unit =
      keys(i) = k
      coefs(i) = c
      if wide then blocks(i) = b

    /** Adds `c` times the key `k`, whose block is `b` (read only for two-word keys). */
    def push(k: Long, b: Int, c: Int): Unit =
      if size == keys.length then
        keys = java.util.Arrays.copyOf(keys, 2 * size)
        coefs = java.util.Arrays.copyOf(coefs, 2 * size)
        if wide then blocks = java.util.Arrays.copyOf(blocks, 2 * size)
      var i = size
      size += 1
      while i > 0 && less(k, b, keys((i - 1) / 2), blockAt((i - 1) / 2)) do
        set(i, keys((i - 1) / 2), blockAt((i - 1) / 2), coefs((i - 1) / 2))
        i = (i - 1) / 2
      set(i, k, b, c)
    private def pop(): Unit =
      size -= 1
      if size > 0 then
        val k = keys(size)
        val b = blockAt(size)
        val c = coefs(size)
        var i = 0
        var go = true
        while go do
          val l = 2 * i + 1
          if l >= size then go = false
          else
            val m = if l + 1 < size && less(keys(l + 1), blockAt(l + 1), keys(l), blockAt(l)) then l + 1 else l
            if less(keys(m), blockAt(m), k, b) then
              set(i, keys(m), blockAt(m), coefs(m))
              i = m
            else go = false
        set(i, k, b, c)

    /** The smallest key with a non-zero combined coefficient, left alone on top; -1 if the column is zero. */
    def pivot(p: Int): Long =
      var result = -1L
      while result < 0 && size > 0 do
        val k = keys(0)
        val b = blockAt(0)
        var c = 0
        while size > 0 && keys(0) == k do
          c = ((c.toLong + coefs(0)) % p).toInt
          pop()
        if c != 0 then
          push(k, b, c)
          result = k
      result
    def topCoefficient: Int = coefs(0)

    /** The top key's block. */
    def topBlock: Int = if wide then blocks(0) else (keys(0) >>> bits).toInt

    /** Every entry, combined and ascending, as keys, coefficients and (two-word keys only, else `null`) blocks; empties
      * the heap.
      */
    def drain(p: Int): (Array[Long], Array[Int], Array[Int]) =
      val ks = mutable.ArrayBuilder.ofLong()
      val cs = mutable.ArrayBuilder.ofInt()
      val bs = if wide then mutable.ArrayBuilder.ofInt() else null
      while pivot(p) >= 0 do
        ks += keys(0)
        cs += coefs(0)
        if wide then bs += blocks(0)
        pop()
      (ks.result(), cs.result(), if wide then bs.result() else null)

  /** The column that owns a pivot, with its block: its reduced coboundary, or `null` arrays when that is its own
    * coboundary (`blocks`: the reduced column's blocks, for two-word keys only); `pivotBlock` the pivot's block, or -1
    * for an owner that is only looked up.
    */
  open class Owner(
    val column: Long,
    val columnBlock: Int,
    val keys: Array[Long],
    val coefs: Array[Int],
    val blocks: Array[Int] = null,
    val pivotBlock: Int = -1,
    // With cofacet streams, the reduced column is not stored: it is the coboundary of the column `V` of what was added
    // to it (`vKeys`, `vCoefs`; `null` when nothing was, then V is the column alone), and `lead` is its coefficient at
    // the pivot. `vBlocks` holds the blocks of `vKeys`, for two-word keys only.
    val vKeys: Array[Long] = null,
    val vCoefs: Array[Int] = null,
    val lead: Int = 0,
    val vBlocks: Array[Int] = null
  )

  /** A column whose pivot left its unit: its working column (`blocks` as in `Owner`) and its reduction log so far. */
  open class Deferred(
    val column: Long,
    val columnBlock: Int,
    var keys: Array[Long],
    var coefs: Array[Int],
    var blocks: Array[Int],
    val log: Log
  ):
    var additions = 0
    // With cofacet streams: the streams of the working column, and the columns added so far with their factors.
    private[tda4j] var streamsOf: Array[CofacetStream] = null
    private[tda4j] var addedOwners: Array[Owner] = null
    private[tda4j] var addedFactors: Array[Int] = null

  /** The columns added to one column, with their factors: V = column + sum of factor * V(added). */
  open class Log:
    val added = mutable.ArrayBuilder.ofLong()
    val factors = mutable.ArrayBuilder.ofInt()
    var length = 0
    def add(column: Long, factor: Int): Unit =
      added += column
      factors += factor
      length += 1

    // An ArrayBuilder's `result()` hands its array over and empties the builder when the array is exactly full, so a
    // second call throws: the entries are read once here, after the reduction has finished.
    private var addedColumns: Array[Long] | Null = null
    private var addedFactors: Array[Int] | Null = null
    def columns: Array[Long] =
      if addedColumns == null then addedColumns = added.result()
      addedColumns.nn
    def multipliers: Array[Int] =
      if addedFactors == null then addedFactors = factors.result()
      addedFactors.nn

  private class Scratch(space: Space):
    val vs = new Array[Int](space.maxDim + 3)
    // Cursors into the sparse rank lists of the vertices in vs, for a scan over v downwards (Space.rankDown).
    val cur = new Array[Int](space.maxDim + 3)
    val ws = new Array[Int](space.maxDim + 3)
    val cofKey = new Array[Long](space.n)
    val cofBlock = new Array[Int](space.n)
    val cofCoef = new Array[Int](space.n)
    val heap = Heap(space.wide, space.bits)
    val col = StreamColumn(space.p, space.wide)
    var added = 0
    var rowBlock = -1 // the block of the pivot `run` returned last
    // The coefficient of a row in the coboundary of its apparent facet, as `apparentFacet` last found it.
    var leadCoef = 0
    // The columns added to the working column of the streams, with their factors.
    var addedOwners = new Array[Owner](16)
    var addedFactors = new Array[Int](16)
    var nAdded = 0
    def noteAdded(owner: Owner, factor: Int): Unit =
      if nAdded == addedOwners.length then
        addedOwners = java.util.Arrays.copyOf(addedOwners, 2 * nAdded)
        addedFactors = java.util.Arrays.copyOf(addedFactors, 2 * nAdded)
      addedOwners(nAdded) = owner
      addedFactors(nAdded) = factor
      nAdded += 1

  private val DEFER = Long.MinValue

  /** Per-degree counts and times. */
  open class Stats(val degree: Int, val columns: Int, val cleared: Int):
    var units = 0
    var apparent = 0
    var claimed1 = 0
    var deferred = 0
    var finished2a = 0
    var adds1 = 0L
    var adds2a = 0L
    var adds2b = 0L
    var nanosAssemble = 0L
    var nanos1 = 0L
    var nanos2a = 0L
    var nanos2b = 0L
    override def toString: String =
      f"degree $degree: $columns%,d columns ($cleared%,d cleared), $units units; assemble+sort ${nanosAssemble / 1e6}%.1f ms, " +
        f"phase 1 ${nanos1 / 1e6}%.1f, 2a ${nanos2a / 1e6}%.1f, 2b ${nanos2b / 1e6}%.1f ms; apparent $apparent%,d, " +
        f"claimed in phase 1 $claimed1%,d, deferred $deferred%,d ($finished2a%,d finished in 2a); " +
        f"additions $adds1%,d + $adds2a%,d + $adds2b%,d"

  /** One degree's pairs (birth key, death key or -1), its owners with reduced columns, its logs. */
  open class Degree(val degree: Int, val stats: Stats):
    val pairs = mutable.ArrayBuffer.empty[(Long, Long)]
    val bars = mutable.ArrayBuffer.empty[(Int, Double, Double)]
    // The column (birth key) of each bar of `bars`, for `cocycle` and for finding its pair.
    val barColumns = mutable.ArrayBuffer.empty[Long]
    // The row (death key) of each bar of `bars`, -1 for an essential one.
    val barRows = mutable.ArrayBuffer.empty[Long]
    val reduced = mutable.LongMap.empty[Owner] // by column, for the columns with additions
    val logs = mutable.LongMap.empty[Log]
    val essential = mutable.ArrayBuffer.empty[Long]
    val essentialBlocks = mutable.ArrayBuffer.empty[Int]
    // Degree 0 only: the cocycle of the bar a vertex's column opens, the vertices of its component when it dies.
    var components: Long => Map[Long, Int] = null

  open class Result(val space: Space, val degrees: Vector[Degree]):
    def bars: Vector[(Int, Double, Double)] = degrees.flatMap(_.bars).sorted

  private class WorkUnit(val start: Int, val end: Int, val lowBlock: Int, val highBlock: Int):
    val owners = mutable.LongMap.empty[Owner]
    val pivots = mutable.ArrayBuilder.ofLong()
    val deferred = mutable.ArrayBuffer.empty[Deferred]
    val pairs = mutable.ArrayBuffer.empty[(Long, Long)]
    val logs = mutable.LongMap.empty[Log]
    val reduced = mutable.LongMap.empty[Owner]
    val essential = mutable.ArrayBuffer.empty[Long]
    val essentialBlocks = mutable.ArrayBuffer.empty[Int]
    var apparent = 0
    var claimed = 0
    var additions = 0L

  // Every cofacet of the column in s.vs (size k) within the threshold, into s.cofKey / s.cofCoef; the count.
  private def cofacets(space: Space, s: Scratch, k: Int, sigmaIndex: Long, sigmaBlock: Int): Int =
    import space.*
    var iB = sigmaIndex
    var iA = 0L
    var pp = k
    var count = 0
    startDown(s.cur, s.vs, k)
    var v = n - 1
    while v >= 0 do
      if pp > 0 && s.vs(pp - 1) == v then
        iB -= binom(pp)(v)
        iA += binom(pp + 1)(v)
        pp -= 1
      else
        var ok = true
        var blk = sigmaBlock
        var u = 0
        while ok && u < k do
          val q = rankDown(s.cur, u, s.vs(u), v)
          if q < 0 then ok = false else if q + 1 > blk then blk = q + 1
          u += 1
        if ok then
          s.cofKey(count) = key(blk, iB + binom(pp + 1)(v) + iA)
          s.cofBlock(count) = blk
          s.cofCoef(count) = if (pp & 1) == 0 then 1 else p - 1
          count += 1
      v -= 1
    count

  // The column's apparent cofacet (the oldest cofacet, in the column's block, whose youngest facet is the column), or -1.
  // With the larger index older, the oldest same-block cofacet adds the largest qualifying vertex and the youngest
  // same-block facet of a simplex drops its largest vertex outside the block's edge; with the smaller index older, the
  // smallest in both. (For v < v', sigma + v has the smaller index; dropping the smaller vertex leaves the larger index.)
  private def apparentCofacet(space: Space, s: Scratch, k: Int, sigmaIndex: Long, sigmaBlock: Int): Long =
    if space.smallerFirst then apparentCofacetSmaller(space, s, k, sigmaBlock)
    else apparentCofacetLarger(space, s, k, sigmaIndex, sigmaBlock)

  private def apparentCofacetLarger(space: Space, s: Scratch, k: Int, sigmaIndex: Long, sigmaBlock: Int): Long =
    import space.*
    if sigmaBlock == 0 then -1L
    else
      val r = sigmaBlock - 1
      val (a, b) = (edgeA(r), edgeB(r))
      var c = -1
      var i = k - 1
      while i >= 0 && c < 0 do
        if s.vs(i) != a && s.vs(i) != b then c = s.vs(i)
        i -= 1
      var iB = sigmaIndex
      var iA = 0L
      var pp = k
      startDown(s.cur, s.vs, k)
      var v = n - 1
      var found = -1L
      while found < 0 && v > c do
        if pp > 0 && s.vs(pp - 1) == v then
          iB -= binom(pp)(v)
          iA += binom(pp + 1)(v)
          pp -= 1
        else
          var ok = true
          var u = 0
          while ok && u < k do
            val q = rankDown(s.cur, u, s.vs(u), v)
            if q < 0 || q > r then ok = false
            u += 1
          if ok then found = key(sigmaBlock, iB + binom(pp + 1)(v) + iA)
        v -= 1
      found

  // `apparentCofacet` for the smaller index older: the smallest vertex that gives a same-block cofacet, if it is below
  // the column's smallest vertex outside the block's edge (else that vertex is the cofacet's youngest facet's, not ours).
  private def apparentCofacetSmaller(space: Space, s: Scratch, k: Int, sigmaBlock: Int): Long =
    import space.*
    if sigmaBlock == 0 then -1L
    else
      val r = sigmaBlock - 1
      val (a, b) = (edgeA(r), edgeB(r))
      var c = n
      var i = 0
      while i < k && c == n do
        if s.vs(i) != a && s.vs(i) != b then c = s.vs(i)
        i += 1
      // The index of sigma + v for v above the pp smallest vertices of sigma: those keep their places (iB), the others
      // move up one (iA).
      var iB = 0L
      var iA = 0L
      i = 0
      while i < k do
        iA += binom(i + 2)(s.vs(i))
        i += 1
      var pp = 0
      startUp(s.cur, s.vs, k)
      var v = 0
      var found = -1L
      while found < 0 && v < c do
        if pp < k && s.vs(pp) == v then
          iB += binom(pp + 1)(v)
          iA -= binom(pp + 2)(v)
          pp += 1
        else
          var ok = true
          var u = 0
          while ok && u < k do
            val q = rankUp(s.cur, u, s.vs(u), v)
            if q < 0 || q > r then ok = false
            u += 1
          if ok then found = key(sigmaBlock, iB + binom(pp + 1)(v) + iA)
        v += 1
      found

  // The apparent facet of the row `row` (size k + 1, block rowBlock): its youngest same-block facet, if `row` is that
  // facet's oldest same-block cofacet; -1 otherwise. Leaves the facet's vertices in s.vs.
  private def apparentFacet(space: Space, s: Scratch, k: Int, row: Long, rowBlock: Int): Long =
    if space.smallerFirst then apparentFacetSmaller(space, s, k, row, rowBlock)
    else apparentFacetLarger(space, s, k, row, rowBlock)

  private def apparentFacetLarger(space: Space, s: Scratch, k: Int, row: Long, rowBlock: Int): Long =
    import space.*
    if rowBlock == 0 then -1L
    else
      decode(index(row), k + 1, s.ws)
      val r = rowBlock - 1
      val (a, b) = (edgeA(r), edgeB(r))
      var j = k
      while j >= 0 && (s.ws(j) == a || s.ws(j) == b) do j -= 1
      if j < 0 then -1L
      else
        s.leadCoef = if (j & 1) == 0 then 1 else p - 1
        val w = s.ws(j)
        var t = 0
        var i = 0
        while i <= k do
          if i != j then
            s.vs(t) = s.ws(i)
            t += 1
          i += 1
        var older = false
        startDown(s.cur, s.vs, k)
        var v = n - 1
        while !older && v > w do
          if v != a && v != b then
            var ok = true
            var u = 0
            while ok && u < k do
              val q = rankDown(s.cur, u, s.vs(u), v)
              if q < 0 || q > r then ok = false
              u += 1
            older = ok
          v -= 1
        if older then -1L else key(rowBlock, indexOf(s.vs, k))

  // `apparentFacet` for the smaller index older: the facet drops the smallest vertex outside the block's edge, and the
  // row is its oldest same-block cofacet unless a smaller vertex gives one too.
  private def apparentFacetSmaller(space: Space, s: Scratch, k: Int, row: Long, rowBlock: Int): Long =
    import space.*
    if rowBlock == 0 then -1L
    else
      decode(index(row), k + 1, s.ws)
      val r = rowBlock - 1
      val (a, b) = (edgeA(r), edgeB(r))
      var j = 0
      while j <= k && (s.ws(j) == a || s.ws(j) == b) do j += 1
      if j > k then -1L
      else
        s.leadCoef = if (j & 1) == 0 then 1 else p - 1
        val w = s.ws(j)
        var t = 0
        var i = 0
        while i <= k do
          if i != j then
            s.vs(t) = s.ws(i)
            t += 1
          i += 1
        var older = false
        startUp(s.cur, s.vs, k)
        var v = 0
        while !older && v < w do
          if v != a && v != b then
            var ok = true
            var u = 0
            while ok && u < k do
              val q = rankUp(s.cur, u, s.vs(u), v)
              if q < 0 || q > r then ok = false
              u += 1
            older = ok
          v += 1
        if older then -1L else key(rowBlock, indexOf(s.vs, k))

  // The block of the simplex in `vs` (size k): 1 + the largest rank of its edges, as Ripser computes a diameter.
  def blockOf(space: Space, vs: Array[Int], k: Int): Int =
    var top = -1
    var i = 0
    while i < k do
      var j = i + 1
      while j < k do
        val q = space.rankOf(vs(i), vs(j))
        if q > top then top = q
        j += 1
      i += 1
    top + 1

  // The youngest facet of the simplex in s.ws (size k + 1) with block `block`, Ripser's way: facets in the order of the
  // block order (increasing index, dropping the largest vertex first, for the larger index older; the smallest first
  // for the smaller index older), each block recomputed from its pairs; its vertices left in s.vs. The dropped vertex,
  // or -1.
  private def youngestFacetByPairs(space: Space, s: Scratch, k: Int, block: Int): Int =
    var dropped = -1
    var step = 0
    while dropped < 0 && step <= k do
      val j = if space.smallerFirst then step else k - step
      var t = 0
      var i = 0
      while i <= k do
        if i != j then
          s.vs(t) = s.ws(i)
          t += 1
        i += 1
      if blockOf(space, s.vs, k) == block then dropped = s.ws(j)
      step += 1
    dropped

  // The vertex of the oldest cofacet of the simplex in s.vs (size k) with block `block`, Ripser's way: every cofacet
  // from the largest added vertex down (the smallest up, for the smaller index older) until one has that block. -1 if
  // none.
  private def oldestCofacetVertexByScan(space: Space, s: Scratch, k: Int, target: Int): Int =
    import space.*
    var found = -1
    val up = smallerFirst
    if up then startUp(s.cur, s.vs, k) else startDown(s.cur, s.vs, k)
    var v = if up then 0 else n - 1
    while found < 0 && v >= 0 && v < n do
      var member = false
      var blk = target
      var ok = true
      var u = 0
      while ok && u < k do
        if s.vs(u) == v then member = true
        else
          val q = if up then rankUp(s.cur, u, s.vs(u), v) else rankDown(s.cur, u, s.vs(u), v)
          if q < 0 then ok = false else if q + 1 > blk then blk = q + 1
        u += 1
      if !member && ok && blk == target then found = v
      v = if up then v + 1 else v - 1
    found

  private def apparentCofacetByScan(space: Space, s: Scratch, k: Int, sigmaIndex: Long, sigmaBlock: Int): Long =
    if sigmaBlock == 0 then -1L
    else
      val v = oldestCofacetVertexByScan(space, s, k, sigmaBlock)
      if v < 0 then -1L
      else
        // tau = sigma + v, ascending, into s.ws; sigma's vertices stay in s.vs until the facet search overwrites them.
        var t = 0
        var i = 0
        while i < k && s.vs(i) < v do
          s.ws(t) = s.vs(i)
          t += 1
          i += 1
        s.ws(t) = v
        t += 1
        while i < k do
          s.ws(t) = s.vs(i)
          t += 1
          i += 1
        val tauIndex = space.indexOf(s.ws, k + 1)
        val apparent = youngestFacetByPairs(space, s, k, sigmaBlock) == v
        // The facet search used s.vs: put sigma back, which the caller enumerates next.
        t = 0
        i = 0
        while i <= k do
          if s.ws(i) != v then
            s.vs(t) = s.ws(i)
            t += 1
          i += 1
        if apparent then space.key(sigmaBlock, tauIndex) else -1L

  private def apparentFacetByScan(space: Space, s: Scratch, k: Int, row: Long, rowBlock: Int): Long =
    if rowBlock == 0 then -1L
    else
      space.decode(space.index(row), k + 1, s.ws)
      val w = youngestFacetByPairs(space, s, k, rowBlock)
      if w < 0 || oldestCofacetVertexByScan(space, s, k, rowBlock) != w then -1L
      else space.key(rowBlock, space.indexOf(s.vs, k))

  // Adds factor * (owner's reduced column) to the heap, the factor cancelling the heap's pivot `row`; the factor.
  private def addOwner(space: Space, s: Scratch, k: Int, owner: Owner, row: Long): Int =
    val p = space.p
    val a = s.heap.topCoefficient
    if owner.keys != null then
      val f = ((p - a).toLong * space.inverseOf(owner.coefs(0)) % p).toInt
      var i = 0
      val blocks = owner.blocks
      while i < owner.keys.length do
        s.heap.push(owner.keys(i), if blocks != null then blocks(i) else 0, (owner.coefs(i).toLong * f % p).toInt)
        i += 1
      f
    else
      space.decode(space.index(owner.column), k, s.vs)
      val count = cofacets(space, s, k, space.index(owner.column), owner.columnBlock)
      var lead = 0
      var i = 0
      while i < count do
        if s.cofKey(i) == row then lead = s.cofCoef(i)
        i += 1
      val f = ((p - a).toLong * space.inverseOf(lead) % p).toInt
      i = 0
      while i < count do
        s.heap.push(s.cofKey(i), s.cofBlock(i), (s.cofCoef(i).toLong * f % p).toInt)
        i += 1
      f

  // Reduces the heap: while the pivot is owned (by `lookup`, given the pivot and its block, or as an apparent pair),
  // add the owner. Returns the unowned pivot (its block in s.rowBlock), -1 when the column is zero, DEFER when the
  // pivot's block is above `highBlock`.
  private def run(
    space: Space,
    s: Scratch,
    k: Int,
    lookup: (Long, Int) => Owner | Null,
    highBlock: Int,
    log: Log | Null
  ): Long =
    var result = Long.MaxValue
    var steps = 0
    while result == Long.MaxValue do
      steps += 1
      // A wrong owner (a wrong key, a wrong apparent pair) makes the pivot cycle instead of moving on.
      if steps > 10_000_000 then throw IllegalStateException("the reduction of a column does not terminate")
      val row = s.heap.pivot(space.p)
      val rowBlock = if row < 0 then -1 else s.heap.topBlock
      if row < 0 then result = -1L
      else if rowBlock > highBlock then result = DEFER
      else
        val known = lookup(row, rowBlock)
        val owner =
          if known != null then known
          else
            val facet =
              if space.ripserApparent then apparentFacetByScan(space, s, k, row, rowBlock)
              else apparentFacet(space, s, k, row, rowBlock)
            if facet >= 0 then Owner(facet, rowBlock, null, null) else null
        if owner == null then
          result = row
          s.rowBlock = rowBlock
        else
          val f = addOwner(space, s, k, owner, row)
          s.added += 1
          if log != null then log.add(owner.column, f)
    result

  // A stream of the cofacets of `column` (size k), times `factor`, from the key `start`, of block `startBlock`, on
  // (exclusive).
  private def streamOf(
    space: Space,
    column: Long,
    columnBlock: Int,
    k: Int,
    factor: Int,
    start: Long,
    startBlock: Int
  ): CofacetStream =
    val vs = new Array[Int](k)
    space.decode(space.index(column), k, vs)
    CofacetStream(space, vs, columnBlock, factor, start, startBlock)

  // `run` on cofacet streams: the working column is the sum of the streams, the pivot its smallest non-cancelling key.
  // To cancel an owned pivot, the owner's reduced column, the coboundary of its V column, is added as one stream for
  // each column of V, each starting after the pivot: the entries up to it cancel in the sum. The result is as for `run`;
  // the columns added, with their factors, are kept in `s` for the V column of this one.
  private def runStreams(
    space: Space,
    s: Scratch,
    k: Int,
    lookup: (Long, Int) => Owner | Null,
    highBlock: Int,
    log: Log | Null
  ): Long =
    val p = space.p
    var result = Long.MaxValue
    var steps = 0
    while result == Long.MaxValue do
      steps += 1
      if steps > 10_000_000 then throw IllegalStateException("the reduction of a column does not terminate")
      val row = s.col.pivot()
      if row < 0 then result = -1L
      else
        val rowBlock = if space.wide then s.col.pivotBlock else space.block(row)
        if rowBlock > highBlock then result = DEFER
        else
          val known = lookup(row, rowBlock)
          val owner =
            if known != null then known
            else
              val facet = apparentFacet(space, s, k, row, rowBlock)
              if facet >= 0 then Owner(facet, rowBlock, null, null, lead = s.leadCoef) else null
          if owner == null then
            result = row
            s.rowBlock = rowBlock
          else
            val f = ((p - s.col.pivotCoefficient).toLong * space.inverseOf(owner.lead) % p).toInt
            s.col.cancel(row)
            if owner.vKeys == null then s.col.add(streamOf(space, owner.column, owner.columnBlock, k, f, row, rowBlock))
            else
              var i = 0
              while i < owner.vKeys.length do
                val factor = (f.toLong * owner.vCoefs(i) % p).toInt
                if factor != 0 then
                  val vBlock = if space.wide then owner.vBlocks(i) else space.block(owner.vKeys(i))
                  s.col.add(streamOf(space, owner.vKeys(i), vBlock, k, factor, row, rowBlock))
                i += 1
            s.noteAdded(owner, f)
            s.added += 1
            if log != null then log.add(owner.column, f)
    result

  // The owner of a column that ended in a pivot, in a run on streams: V = column + sum of factor * V(added).
  private def ownerOf(space: Space, s: Scratch, column: Long, columnBlock: Int, rowBlock: Int): Owner =
    val lead = s.col.pivotCoefficient
    if s.nAdded == 0 then Owner(column, columnBlock, null, null, null, rowBlock, null, null, lead)
    else
      val v = ModMap(space.p, space.wide)
      v.add(column, columnBlock, 1)
      var i = 0
      while i < s.nAdded do
        val (o, f) = (s.addedOwners(i), s.addedFactors(i))
        if o.vKeys == null then v.add(o.column, o.columnBlock, f)
        else
          var j = 0
          while j < o.vKeys.length do
            v.add(o.vKeys(j), if space.wide then o.vBlocks(j) else 0, (f.toLong * o.vCoefs(j) % space.p).toInt)
            j += 1
        i += 1
      val (ks, cs, bs) = v.nonZero()
      Owner(column, columnBlock, null, null, null, rowBlock, ks, cs, lead, bs)

  // The tasks run one after the other when `threads` is 1, else on the threads `Parallel` has here.
  private def parallel(threads: Int, tasks: Int)(body: Int => Unit): Unit =
    if threads == 1 then (0 until tasks).foreach(body) else Parallel.tasks(tasks)(body)

  private def sort(keys: Array[Long], threads: Int): Unit =
    if threads > 1 then Parallel.sortLongs(keys) else java.util.Arrays.sort(keys)

  // Two-word keys into order: by block (a counting sort, blocks being 0 .. blockCount - 1), then by key within each
  // block. `blocks` ends up sorted with `keys`.
  private def sortWide(keys: Array[Long], blocks: Array[Int], blockCount: Int, threads: Int): Unit =
    val start = new Array[Int](blockCount + 1)
    var i = 0
    while i < blocks.length do
      start(blocks(i) + 1) += 1
      i += 1
    var b = 0
    while b < blockCount do
      start(b + 1) += start(b)
      b += 1
    val next = start.clone()
    val sorted = new Array[Long](keys.length)
    i = 0
    while i < keys.length do
      sorted(next(blocks(i))) = keys(i)
      next(blocks(i)) += 1
      i += 1
    System.arraycopy(sorted, 0, keys, 0, keys.length)
    b = 0
    while b < blockCount do
      java.util.Arrays.fill(blocks, start(b), start(b + 1), b)
      b += 1
    def within(from: Int, until: Int): Unit =
      var b = from
      while b < until do
        Parallel.sortLongs(keys, start(b), start(b + 1))
        b += 1
    if threads > 1 then Parallel.ranges(blockCount, 16)(within) else within(0, blockCount)

  private def partitionLevel(
    space: Space,
    level: Array[Long],
    levelBlocks: Array[Int],
    threads: Int,
    unitsPerThread: Int
  ): Array[WorkUnit] =
    import space.*
    def blockAt(pos: Int): Int = if wide then levelBlocks(pos) else block(level(pos))
    val target = math.max(1, level.length / math.max(1, threads * unitsPerThread))
    val units = mutable.ArrayBuffer.empty[WorkUnit]
    var start = 0
    while start < level.length do
      var end = math.min(level.length, start + target)
      if threads * unitsPerThread == 1 then end = level.length
      while end < level.length && blockAt(end) == blockAt(end - 1) do end += 1
      units += WorkUnit(start, end, blockAt(start), blockAt(end - 1))
      start = end
    units.toArray

  private def workUnitOf(units: Array[WorkUnit], unitLowBlocks: Array[Int], block: Int): WorkUnit | Null =
    var i = java.util.Arrays.binarySearch(unitLowBlocks, block)
    if i < 0 then i = -i - 2
    if i >= 0 && units(i).highBlock >= block then units(i) else null

  private def assembleNextLevel(
    space: Space,
    current: Array[Long],
    currentBlocks: Array[Int],
    k: Int,
    threads: Int,
    scratch: ThreadLocal[Scratch]
  ): (Array[Long], Array[Int], Long) =
    import space.*
    val started = System.nanoTime()
    val chunks = math.max(1, threads * 8)
    val parts = new Array[Array[Long]](chunks)
    val blockParts = new Array[Array[Int]](chunks)
    def currentBlock(pos: Int): Int = if wide then currentBlocks(pos) else block(current(pos))
    parallel(threads, chunks) { c =>
      val s = scratch.get()
      val out = mutable.ArrayBuilder.ofLong()
      val outBlocks = if wide then mutable.ArrayBuilder.ofInt() else null
      for pos <- (c * current.length.toLong / chunks).toInt until ((c + 1) * current.length.toLong / chunks).toInt
      do
        val column = current(pos)
        val columnBlock = currentBlock(pos)
        val idx = index(column)
        decode(idx, k, s.vs)
        val top = s.vs(k - 1)
        startDown(s.cur, s.vs, k)
        var v = n - 1
        while v > top do
          var ok = true
          var blk = columnBlock
          var u = 0
          while ok && u < k do
            val q = rankDown(s.cur, u, s.vs(u), v)
            if q < 0 then ok = false else if q + 1 > blk then blk = q + 1
            u += 1
          if ok then
            out += key(blk, idx + binom(k + 1)(v))
            if wide then outBlocks += blk
          v -= 1
      parts(c) = out.result()
      if wide then blockParts(c) = outBlocks.result()
    }
    val next = new Array[Long](parts.map(_.length).sum)
    val nextBlocks = if wide then new Array[Int](next.length) else null
    var offset = 0
    for c <- parts.indices do
      System.arraycopy(parts(c), 0, next, offset, parts(c).length)
      if wide then System.arraycopy(blockParts(c), 0, nextBlocks, offset, parts(c).length)
      offset += parts(c).length
    if wide then sortWide(next, nextBlocks, edgeA.length + 1, threads) else sort(next, threads)
    (next, nextBlocks, System.nanoTime() - started)

  /** Every bar of degrees `0 .. maxDim`; `unitsPerThread` 1 with `threads` 1 is the sequential reduction. */
  def persistence(
    space: Space,
    threads: Int,
    unitsPerThread: Int,
    cocycles: Boolean,
    keepPairs: Boolean = false
  ): Result =
    import space.*
    // `initialValue`, not `ThreadLocal.withInitial`: the latter is not in Scala.js's java.lang.
    val scratch = new ThreadLocal[Scratch]:
      override def initialValue(): Scratch = Scratch(space)
    var level: Array[Long] = Array.tabulate(n)(v => key(0, v.toLong))
    // The blocks of `level`, for two-word keys only.
    var levelBlocks: Array[Int] = if wide then new Array[Int](n) else null
    if wide then sortWide(level, levelBlocks, edgeA.length + 1, 1) else sort(level, 1)
    var cleared: Array[Long] = Array.empty
    val degrees = Vector.newBuilder[Degree]
    var assembleNanos = 0L
    // The columns of every degree at once, when the forest finds them: then no level lists every simplex of a degree, and
    // the columns are neither apparent nor the minimal child of an apparent pair. The pairs of the apparent simplices are
    // not found, so a run that keeps its pairs lists the simplices.
    val byForest = forestColumns && !keepPairs && ForestColumns.applies(space)
    val forestOf: ForestColumns.Found =
      if byForest then
        val started = System.nanoTime()
        val found = ForestColumns.columns(space, threads)
        assembleNanos = System.nanoTime() - started
        found
      else null
    val byStreams = space.byStreams
    for d <- 0 to maxDim do
      val k = d + 1
      if byForest && d > 0 then
        level = forestOf.keys(d)
        if wide then levelBlocks = forestOf.blocks(d)
      val isCleared = (c: Long) => java.util.Arrays.binarySearch(cleared, c) >= 0
      val stats = Stats(d, level.length, cleared.length)
      stats.nanosAssemble = assembleNanos
      if byForest then assembleNanos = 0L // the forest's time is shown once, with degree 1
      val degree = Degree(d, stats)
      val (keysOfLevel, blocksOfLevel) = (level, levelBlocks)
      def levelBlock(pos: Int): Int = if wide then blocksOfLevel(pos) else block(keysOfLevel(pos))

      // Each unit is a contiguous run of whole blocks, sized to balance the work across threads. Degree 0 is not
      // reduced: its pairs are the elder rule's, by union-find over the edges (below).
      val units =
        if d > 0 then partitionLevel(space, keysOfLevel, blocksOfLevel, threads, unitsPerThread)
        else Array.empty[WorkUnit]
      stats.units = units.length
      val unitLow = units.map(_.lowBlock)
      def unitOf(b: Int): WorkUnit | Null = workUnitOf(units, unitLow, b)

      // Phase 1: each unit youngest first, against its own owners.
      val t1 = System.nanoTime()
      parallel(threads, units.length) { u =>
        val unit = units(u)
        val s = scratch.get()
        val lookup: (Long, Int) => Owner | Null = (row, _) => unit.owners.getOrNull(row)
        var pos = unit.end - 1
        while pos >= unit.start do
          val column = level(pos)
          if !isCleared(column) then
            val idx = index(column)
            val blk = levelBlock(pos)
            decode(idx, k, s.vs)
            val tau =
              if byForest then -1L
              else if ripserApparent then apparentCofacetByScan(space, s, k, idx, blk)
              else apparentCofacet(space, s, k, idx, blk)
            if tau >= 0 then
              unit.apparent += 1
              unit.pivots += tau
              if keepPairs then unit.pairs += ((column, tau))
            else if byStreams then
              s.col.clear()
              s.nAdded = 0
              s.col.add(streamOf(space, column, blk, k, 1, Long.MinValue, -1))
              s.added = 0
              val log = if cocycles then Log() else null
              val row = runStreams(space, s, k, lookup, unit.highBlock, log)
              unit.additions += s.added
              if row == DEFER then
                val df = Deferred(column, blk, null, null, null, log)
                df.streamsOf = s.col.streams
                df.addedOwners = java.util.Arrays.copyOf(s.addedOwners, s.nAdded)
                df.addedFactors = java.util.Arrays.copyOf(s.addedFactors, s.nAdded)
                unit.deferred += df
              else
                if log != null && log.length > 0 then unit.logs(column) = log
                if row < 0 then
                  unit.essential += column
                  unit.essentialBlocks += blk
                  if keepPairs then unit.pairs += ((column, -1L))
                else
                  val owner = ownerOf(space, s, column, blk, s.rowBlock)
                  if s.added > 0 then unit.reduced(column) = owner
                  unit.owners(row) = owner
                  unit.pivots += row
                  unit.claimed += 1
                  if keepPairs then unit.pairs += ((column, row))
            else
              s.heap.clear()
              val count = cofacets(space, s, k, idx, blk)
              var i = 0
              while i < count do
                s.heap.push(s.cofKey(i), s.cofBlock(i), s.cofCoef(i))
                i += 1
              s.added = 0
              val log = if cocycles then Log() else null
              val row = run(space, s, k, lookup, unit.highBlock, log)
              unit.additions += s.added
              if row == DEFER then
                val (ks, cs, bs) = s.heap.drain(p)
                unit.deferred += Deferred(column, blk, ks, cs, bs, log)
              else
                if log != null && log.length > 0 then unit.logs(column) = log
                if row < 0 then
                  unit.essential += column
                  unit.essentialBlocks += blk
                  if keepPairs then unit.pairs += ((column, -1L))
                else
                  val rowBlock = s.rowBlock
                  val owner =
                    if s.added > 0 then
                      val (ks, cs, bs) = s.heap.drain(p)
                      Owner(column, blk, ks, cs, bs, rowBlock)
                    else Owner(column, blk, null, null, null, rowBlock)
                  if s.added > 0 then unit.reduced(column) = owner
                  unit.owners(row) = owner
                  unit.pivots += row
                  unit.claimed += 1
                  if keepPairs then unit.pairs += ((column, row))
          pos -= 1
      }
      stats.nanos1 = System.nanoTime() - t1
      stats.apparent = units.map(_.apparent).sum
      stats.claimed1 = units.map(_.claimed).sum
      stats.adds1 = units.map(_.additions).sum

      // Owners claimed after phase 1 (deferred columns, or degree 0's pairs), for a pivot whose block is in no unit.
      val late = mutable.LongMap.empty[Owner]
      val latePivots = mutable.ArrayBuilder.ofLong()
      if d == 0 then
        // The elder rule over the edges in filtration order: the older root (the larger vertex, the smaller for
        // `SmallerIndexFirst`) lives, the younger dies paired with the edge that joins them. These are the pairs of the reduction of degree 0, in the same order of
        // edges; the bar's cocycle is the indicator of the dying component.
        val t0 = System.nanoTime()
        val forest = MergeForest(n)
        val pair = new Array[Int](2)
        var r = 0
        while r < edgeA.length do
          val ra = forest.find(edgeA(r))
          val rb = forest.find(edgeB(r))
          if ra != rb then
            val (dead, alive) = if (ra < rb) != smallerFirst then (ra, rb) else (rb, ra)
            forest.kill(dead, alive, r)
            pair(0) = edgeA(r)
            pair(1) = edgeB(r)
            val row = key(r + 1, indexOf(pair, 2))
            val column = key(0, dead.toLong)
            late(row) = Owner(column, 0, null, null, null, r + 1)
            latePivots += row
            if keepPairs then degree.pairs += ((column, row))
          r += 1
        forest.seal()
        var v = 0
        while v < n do
          if forest.diedAt(v) == Int.MaxValue then
            degree.essential += key(0, v.toLong)
            degree.essentialBlocks += 0
            if keepPairs then degree.pairs += ((key(0, v.toLong), -1L))
          v += 1
        if cocycles then
          // `column` is a vertex's key; the death of the bar it opens is the merge that killed it.
          degree.components = column =>
            val v = index(column).toInt
            forest.members(v, forest.diedAt(v)).map(w => key(0, w.toLong) -> 1).toMap
        stats.units = 1
        stats.nanos1 = System.nanoTime() - t0

      // Phase 2a: the deferred columns, in parallel, while their pivots belong to the units' pairs.
      // Youngest first: by block, then key, descending.
      val deferred = units
        .flatMap(_.deferred)
        .sortWith((a, b) => a.columnBlock > b.columnBlock || a.columnBlock == b.columnBlock && a.column > b.column)
      stats.deferred = deferred.length
      val t2 = System.nanoTime()
      val lookupUnits: (Long, Int) => Owner | Null = (row, rowBlock) =>
        val u = unitOf(rowBlock)
        if u == null then null else u.owners.getOrNull(row)
      val emptied = new Array[Boolean](deferred.length)
      val adds2a = new Array[Long](deferred.length)
      val slice = math.max(1, math.min(32, deferred.length / math.max(1, threads * 8)))
      parallel(threads, (deferred.length + slice - 1) / slice) { c =>
        val s = scratch.get()
        for i <- c * slice until math.min(deferred.length, (c + 1) * slice) do
          val df = deferred(i)
          if byStreams then
            s.col.load(df.streamsOf)
            s.nAdded = 0
            for j <- df.addedOwners.indices do s.noteAdded(df.addedOwners(j), df.addedFactors(j))
            s.added = 0
            val row = runStreams(space, s, k, lookupUnits, Int.MaxValue, df.log)
            adds2a(i) = s.added
            df.additions = s.added
            if row == -1L then emptied(i) = true
            df.streamsOf = s.col.streams
            df.addedOwners = java.util.Arrays.copyOf(s.addedOwners, s.nAdded)
            df.addedFactors = java.util.Arrays.copyOf(s.addedFactors, s.nAdded)
          else
            s.heap.clear()
            for j <- df.keys.indices do
              s.heap.push(df.keys(j), if df.blocks != null then df.blocks(j) else 0, df.coefs(j))
            s.added = 0
            // An unowned pivot here may still be owned by a deferred column: stop and leave it to phase 2b.
            val row = run(space, s, k, lookupUnits, Int.MaxValue, df.log)
            adds2a(i) = s.added
            df.additions = s.added
            if row == -1L then emptied(i) = true
            val (ks, cs, bs) = s.heap.drain(p)
            df.keys = ks
            df.coefs = cs
            df.blocks = bs
      }
      stats.nanos2a = System.nanoTime() - t2
      stats.adds2a = adds2a.sum
      stats.finished2a = emptied.count(identity)

      // Phase 2b: one by one, youngest first, against every owner so far.
      val t3 = System.nanoTime()
      val lookupAll: (Long, Int) => Owner | Null = (row, rowBlock) =>
        val o = lookupUnits(row, rowBlock)
        if o != null then o else late.getOrNull(row)
      val s = scratch.get()
      var adds2b = 0L
      for i <- deferred.indices do
        val df = deferred(i)
        val log = df.log
        val row =
          if emptied(i) then -1L
          else if byStreams then
            s.col.load(df.streamsOf)
            s.nAdded = 0
            for j <- df.addedOwners.indices do s.noteAdded(df.addedOwners(j), df.addedFactors(j))
            s.added = 0
            val r = runStreams(space, s, k, lookupAll, Int.MaxValue, log)
            adds2b += s.added
            r
          else
            s.heap.clear()
            for j <- df.keys.indices do
              s.heap.push(df.keys(j), if df.blocks != null then df.blocks(j) else 0, df.coefs(j))
            s.added = 0
            val r = run(space, s, k, lookupAll, Int.MaxValue, log)
            adds2b += s.added
            r
        if log != null && log.length > 0 then degree.logs(df.column) = log
        if row < 0 then
          degree.essential += df.column
          degree.essentialBlocks += df.columnBlock
          if keepPairs then degree.pairs += ((df.column, -1L))
        else
          val rowBlock = s.rowBlock
          val owner =
            if byStreams then ownerOf(space, s, df.column, df.columnBlock, rowBlock)
            else
              val (ks, cs, bs) = s.heap.drain(p)
              Owner(df.column, df.columnBlock, ks, cs, bs, rowBlock)
          degree.reduced(df.column) = owner
          late(row) = owner
          latePivots += row
          if keepPairs then degree.pairs += ((df.column, row))
      stats.nanos2b = System.nanoTime() - t3
      stats.adds2b = adds2b

      for unit <- units do
        degree.pairs ++= unit.pairs
        degree.logs ++= unit.logs
        degree.reduced ++= unit.reduced
        degree.essential ++= unit.essential
        degree.essentialBlocks ++= unit.essentialBlocks
      // Bars of positive length: the owners' pairs, and the essential columns (death block -1).
      def bar(column: Long, columnBlock: Int, row: Long, rowBlock: Int): Unit =
        val birth = value(columnBlock)
        val death = if rowBlock < 0 then Double.PositiveInfinity else value(rowBlock)
        if death > birth then
          degree.bars += ((d, birth, death))
          degree.barColumns += column
          degree.barRows += row
      for unit <- units do unit.owners.foreach((row, o) => bar(o.column, o.columnBlock, row, o.pivotBlock))
      late.foreach((row, o) => bar(o.column, o.columnBlock, row, o.pivotBlock))
      degree.essential.indices.foreach(i => bar(degree.essential(i), degree.essentialBlocks(i), -1L, -1))

      // Clearing for the next degree, and its simplices: every canonical cofacet within the threshold.
      val pivotChunks = units.map(_.pivots.result()) :+ latePivots.result()
      cleared = new Array[Long](pivotChunks.map(_.length).sum)
      var at = 0
      for chunk <- pivotChunks do
        System.arraycopy(chunk, 0, cleared, at, chunk.length)
        at += chunk.length
      sort(cleared, threads)
      if d < maxDim && !byForest then
        val (next, nextBlocks, elapsed) = assembleNextLevel(space, level, levelBlocks, k, threads, scratch)
        level = next
        levelBlocks = nextBlocks
        assembleNanos = elapsed
      degrees += degree
    val result = degrees.result()
    // Read each log's entries once, here on one thread, so that cocycles can be built from several threads.
    for degree <- result; log <- degree.logs.values do
      log.columns
      log.multipliers
    Result(space, result)

  /** The coboundary of a cochain of keys of size `k`, as a map key -> coefficient (zeros dropped). */
  def coboundaryOf(space: Space, k: Int, cochain: collection.Map[Long, Int]): Map[Long, Int] =
    val s = Scratch(space)
    val sum = mutable.LongMap.empty[Int]
    for (c, f) <- cochain do
      space.decode(space.index(c), k, s.vs)
      val count = cofacets(space, s, k, space.index(c), blockOf(space, s.vs, k))
      for i <- 0 until count do
        sum(s.cofKey(i)) = ((sum.getOrElse(s.cofKey(i), 0) + f.toLong * s.cofCoef(i)) % space.p).toInt
    sum.filter(_._2 != 0).toMap

  /** V for a column: the column plus factor * V(added) over its log, expanded depth-first without recursion. */
  def cocycle(degree: Degree, p: Int, column: Long): Map[Long, Int] =
    if degree.components != null then degree.components(column)
    else
      val memo = mutable.LongMap.empty[Map[Long, Int]]
      val visiting = mutable.LongMap.empty[Unit]
      val pending = mutable.Stack((column, false))
      while pending.nonEmpty do
        val (c, expanded) = pending.pop()
        if !memo.contains(c) then
          degree.logs.get(c) match
            case None                   => memo(c) = Map(c -> 1)
            case Some(log) if !expanded =>
              if visiting.contains(c) then
                throw IllegalStateException(s"ParallelPackedCohomology: cyclic cocycle log at column $c")
              visiting(c) = ()
              pending.push((c, true))
              val added = log.columns
              var i = added.length - 1
              while i >= 0 do
                if !memo.contains(added(i)) then
                  if visiting.contains(added(i)) then
                    throw IllegalStateException(s"ParallelPackedCohomology: cyclic cocycle log at column ${added(i)}")
                  pending.push((added(i), false))
                i -= 1
            case Some(log) =>
              val acc = mutable.LongMap(c -> 1)
              val (added, factors) = (log.columns, log.multipliers)
              var i = 0
              while i < added.length do
                for (e, x) <- memo(added(i)) do acc(e) = ((acc.getOrElse(e, 0) + factors(i).toLong * x) % p).toInt
                i += 1
              memo(c) = acc.filter(_._2 != 0).toMap
              visiting.remove(c)
      memo(column)
