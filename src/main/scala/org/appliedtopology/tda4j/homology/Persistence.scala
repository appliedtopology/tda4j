package org.appliedtopology.tda4j

/** A grayscale image (or voxel grid) for `Persistence(Image(...))`: `values` in row-major order, `shape` its size per
  * axis. Sublevel filtration by default (dark regions first); `sublevel = false` for superlevel. A pixel of value
  * `Double.NaN` is masked (missing data): it is not in the complex, in either direction (NaN has no sign). Infinite
  * values are ordinary values: `Double.PositiveInfinity` enters after every finite value of a sublevel image and before
  * them in a superlevel one, `Double.NegativeInfinity` the reverse. `nanMask = false` turns masks off, for data where a
  * NaN can only be a bug: a NaN pixel is then an error, naming the pixel.
  */
final case class Image(
  values: IndexedSeq[Double],
  shape: IndexedSeq[Int],
  sublevel: Boolean = true,
  nanMask: Boolean = true
):
  require(
    values.length == shape.product,
    s"Image: ${values.length} values for shape $shape (${shape.product} expected)"
  )

  /** The same image filtered from the bright end (superlevel sets). Filtration values are then negated intensities. */
  def superlevel: Image = copy(sublevel = false)

object Image:
  /** A 2-D image from its rows. */
  def apply(rows: Array[Array[Double]]): Image =
    Image(rows.flatten.toIndexedSeq, IndexedSeq(rows.length, if rows.isEmpty then 0 else rows.head.length))

/** Which representative `Persistence` gives each bar: a '''cycle''' (a chain without boundary, born at the bar's start
  * and a boundary at its end; for a loop, a path of edges around it) or a '''cocycle''' (a cochain whose coboundary is
  * zero; for a loop, a set of edges cutting across it, what circular coordinates are built from).
  */
enum Representatives:
  case Cycles, Cocycles

/** Persistent homology in one call: `Persistence(points)` takes points, a metric space, an [[Image]] or any stream and
  * returns a [[PersistenceDiagram]]. The options are described at [[Persistence.apply]], the algorithms at
  * [[Persistence.Engine]].
  */
object Persistence:
  /** Which algorithm computes the diagram. All give the same bars; they differ in cost and in the representatives.
    *
    *   - `Auto` (default): `Ripser` for the Vietoris-Rips complex of points or a metric space (`ParallelRipser` instead
    *     when there is more than one thread and it applies), `FastCubical` for an image (or cubical grid) of dimension
    *     2 and up when cycles are asked for, `Velocech` for the Čech complex of points when `maxDimension` is at most 2
    *     (the default) and it applies (below; up to 8,000 points, or 4,000 in degree 2, and it hands a degenerate cloud
    *     over to `Cohomology`), `Cohomology` for everything else.
    *   - `Ripser`: Bauer's Ripser, for the Vietoris-Rips complex of points or a metric space only; the fastest there.
    *     Cycles or cocycles.
    *   - `Cohomology`: persistent cohomology of any complex. Cycles or cocycles.
    *   - `FastCubical`: union-find on an image and its dual grid, for images of dimension 2 and up. Cycles only.
    *   - `Chunks`: homology by clearing and compression, with union-find in degrees 0 and 1. Cycles or cocycles. Slow
    *     in degree 2 and up on Vietoris-Rips and Čech complexes, which have many cells of the top dimension.
    *   - `Naive`: the reference algorithm, one cell at a time. Cycles or cocycles.
    *   - `Velocech`: the Čech filtration of a point cloud in degrees 0 to 2 without building the complex
    *     ([[Velocech]]); `complex = Cech`, `maxDimension` at most 2 (the default), any coefficient field, bars of
    *     positive length. Cycles of its own, or the cocycles of `Cohomology` for points without ties. Orders of
    *     magnitude faster than `Cohomology` on a Čech complex, which enumerates every triangle.
    *   - `VelocechGeneral`: the Čech filtration of a point cloud in any degree, from the uncrowded simplices alone
    *     ([[VelocechGeneral]]); `complex = Cech`, any coefficient field, bars of positive length, cycles only, clouds
    *     without ties (it names what it refuses). It finds those simplices with `UncrowdedLister.CoreBall()`;
    *     `Persistence.velocechGeneral` takes any other lister ([[UncrowdedLister]]). Beyond degree 2 this is the only
    *     engine that avoids building the Čech complex; in degrees 0 to 2 `Velocech` is faster, and `Auto` never chooses
    *     this one.
    *   - `ParallelRipser`: Ripser's reduction cut into blocks that run on every processor, for the Vietoris-Rips
    *     complex of points or a metric space with `Z/p` coefficients (p a prime up to 1,000,000), and bars of positive
    *     length only. `Auto` chooses it instead of `Ripser` when there is more than one thread and it applies. Cocycles
    *     are native; cycles cost one more (sequential) reduction. Its representatives are computed when first read
    *     unless `computeAllRepresentatives` is true (the default). On JavaScript it runs on its one thread. It ranks
    *     the edges within the threshold, so its memory grows with their number (and its construction with the square of
    *     the number of points). Ties between simplices of equal diameter are broken differently from `Ripser`'s, so the
    *     bars are the same and the representatives need not be; `edgeTies` chooses the order of equal edges it breaks
    *     them by.
    *
    * Each engine computes one kind natively and derives the other from its pairing ([[Involution]]), which costs one
    * more reduction: cocycles are native to `Ripser` and `Cohomology`, cycles to the others.
    */
  enum Engine:
    case Auto, Chunks, Naive, Cohomology, Ripser, FastCubical, ParallelRipser, Velocech, VelocechGeneral

  /** How `Engine.ParallelRipser` and (when given) `Engine.Ripser` rank edges of one length: each simplex is filed under
    * the last, in this order, of its longest edges. `Lexicographic` (default), `ReverseLexicographic`,
    * `Colexicographic` (increasing combinatorial index, the order of Bauer's hybrid), `ReverseColexicographic`
    * (decreasing index, Ripser's own order of equal edges) and `Shuffled` (a hash, as a control). Every order gives the
    * same bars; they differ in how many pairs are apparent, so in the work on inputs with many equal distances. Detail:
    * [[ParallelPackedCohomology.EdgeTies]].
    */
  type EdgeTies = ParallelPackedCohomology.EdgeTies
  val EdgeTies: ParallelPackedCohomology.EdgeTies.type = ParallelPackedCohomology.EdgeTies

  /** How `Engine.ParallelRipser` orders two simplices of one dimension filed under the same edge: `LargerIndexFirst`
    * (default; the larger combinatorial index is older, as in Ripser) or `SmallerIndexFirst` (the order of Bauer's
    * hybrid, together with `EdgeTies.Colexicographic`). Every order gives the same bars; they differ in which pairs are
    * apparent. Detail: [[ParallelPackedCohomology.BlockOrder]].
    */
  type BlockOrder = ParallelPackedCohomology.BlockOrder
  val BlockOrder: ParallelPackedCohomology.BlockOrder.type = ParallelPackedCohomology.BlockOrder

  /** What `Persistence` can take. Points, metric spaces, images and streams convert to one where it's expected; to
    * teach `Persistence` a new kind of input, give a `Conversion[YourInput, Persistence.Input[CellT]]` that implements
    * `stream`, `scale` and `cells` (the rest are shortcuts to faster engines, off by default).
    */
  into trait Input[CellT]:
    /** The filtered complex to compute on, cut off at homological degree `maxDimension`. `complex` is the caller's
      * choice of construction, meaningful for point clouds.
      */
    def stream(
      maxDimension: Int,
      maxFiltrationValue: Option[Double],
      complex: PointCloudComplex
    ): StratifiedCellStream[CellT, Double]

    /** The scale `longerThanFraction()` measures persistence against (a point cloud's minimum enclosing radius), if
      * any.
      */
    def scale: Option[Double]

    /** The cell type's boundary and order. */
    def cells: CellT is OrderedCell

    /** Whether `ripser` computes the same diagram as the generic engines would on `stream` for this `complex`. */
    def ripserApplies(complex: PointCloudComplex): Boolean = false

    /** The grid, when the input is one: `Engine.FastCubical` and the packed cubical engine run on it directly. */
    def cubicalGrid: Option[CubicalGridStream] = None

    /** The diagram by the packed Ripser engine; only called when `ripserApplies(complex)`. */
    def ripser(
      maxDimension: Int,
      maxFiltrationValue: Option[Double],
      complex: PointCloudComplex,
      coefficients: Coefficients,
      includeZeroLength: Boolean,
      cycles: Boolean,
      edgeTies: Option[EdgeTies]
    ): PersistenceDiagram[CellT] =
      throw new IllegalArgumentException(
        "Persistence: engine = Ripser computes the Vietoris-Rips complex of points or a metric space; " +
          "for this input use Engine.Chunks, Engine.Naive or Engine.Cohomology"
      )

    /** Whether the block-parallel Ripser engine computes the same bars as `ripser` for this `complex`, with the
      * representatives asked for (`Engine.Auto` chooses it over `ripser` when it does and there are several threads).
      */
    def parallelRipserApplies(
      complex: PointCloudComplex,
      maxDimension: Int,
      characteristic: Int,
      includeZeroLength: Boolean,
      cycles: Boolean
    ): Boolean = false

    /** The diagram by the block-parallel Ripser engine; only called for `Engine.ParallelRipser`. */
    def parallelRipser(
      maxDimension: Int,
      maxFiltrationValue: Option[Double],
      complex: PointCloudComplex,
      characteristic: Int,
      includeZeroLength: Boolean,
      cycles: Boolean,
      computeAllRepresentatives: Boolean,
      edgeTies: EdgeTies,
      blockOrder: BlockOrder
    ): PersistenceDiagram[CellT] =
      throw new IllegalArgumentException(
        "Persistence: engine = ParallelRipser computes the Vietoris-Rips complex of points or a metric space; " +
          "for this input use Engine.Chunks, Engine.Naive or Engine.Cohomology"
      )

    /** Whether the Velocech engine computes the bars of this request (`Engine.Auto` chooses it over the generic engines
      * when it does): the Cech complex of points up to degree 2, which is also the default degree.
      */
    def velocechApplies(
      complex: PointCloudComplex,
      maxDimension: Option[Int],
      includeZeroLength: Boolean
    ): Boolean = false

    /** The diagram by the Velocech engine, which reads points; only called for `Engine.Velocech`. */
    def velocech(
      maxDimension: Int,
      maxFiltrationValue: Option[Double],
      complex: PointCloudComplex,
      coefficients: Coefficients,
      includeZeroLength: Boolean,
      cycles: Boolean
    ): PersistenceDiagram[CellT] =
      throw new IllegalArgumentException(
        "Persistence: engine = Velocech computes the Cech complex of a point cloud; " +
          "for this input use Engine.Chunks, Engine.Naive or Engine.Cohomology"
      )

    /** The diagram by the general-degree Velocech engine, which reads points; only called for `Engine.VelocechGeneral`.
      */
    def velocechGeneral(
      maxDimension: Int,
      maxFiltrationValue: Option[Double],
      complex: PointCloudComplex,
      coefficients: Coefficients,
      includeZeroLength: Boolean,
      cycles: Boolean,
      lister: UncrowdedLister
    ): PersistenceDiagram[CellT] =
      throw new IllegalArgumentException(
        "Persistence: engine = VelocechGeneral computes the Cech complex of a point cloud; " +
          "for this input use Engine.Chunks, Engine.Naive or Engine.Cohomology"
      )

  object Input:
    private def ofMetricSpace(ms: FiniteMetricSpace[Int], points: Option[PointCloud]): Input[Simplex[Int]] =
      new Input[Simplex[Int]]:
        require(ms.size > 0, "Persistence: the input has no points")
        def stream(
          maxDimension: Int,
          maxFiltrationValue: Option[Double],
          complex: PointCloudComplex
        ): StratifiedCellStream[Simplex[Int], Double] =
          points match
            case Some(pc) => complex.fromPoints(pc, maxDimension, maxFiltrationValue)
            case None     =>
              require(complex eq VietorisRips, "Persistence: a metric space only supports complex = VietorisRips")
              ms match
                // The flag complex of the listed edges, grown from the neighbour lists: no n x n matrix.
                case graph: WeightedGraph => FlagComplex(graph, maxDimension, maxFiltrationValue)
                case _                    => VietorisRips(ms, maxDimension, maxFiltrationValue)
        lazy val scale = Some(ms.minimumEnclosingRadius)
        def cells = summon[Simplex[Int] is OrderedCell]
        // The Ripser engines index a dense matrix; a graph goes to the cohomology engine on its flag complex.
        override def ripserApplies(complex: PointCloudComplex) =
          (complex eq VietorisRips) && !ms.isInstanceOf[WeightedGraph]
        override def ripser(
          maxDimension: Int,
          maxFiltrationValue: Option[Double],
          complex: PointCloudComplex,
          coefficients: Coefficients,
          includeZeroLength: Boolean,
          cycles: Boolean,
          edgeTies: Option[EdgeTies]
        ) =
          require(complex eq VietorisRips, "Persistence: engine = Ripser needs complex = VietorisRips")
          import coefficients.given
          val threshold = maxFiltrationValue.getOrElse(ms.minimumEnclosingRadius)
          // With `edgeTies` the engine reads the rank of each edge in place of its length, so a simplex is ordered by
          // its last edge (the order ripser.cpp's `EDGE_LEXICOGRAPHIC` computes in), and its bars come back in lengths.
          val ranked = edgeTies.map(ParallelPackedCohomology.EdgeRankedMetricSpace(ms, threshold, _))
          val engine = PackedRipserCohomologyEngine[coefficients.C](
            ranked.getOrElse(ms),
            maxDimension,
            maxFiltrationValue = ranked.map(_.limit).orElse(maxFiltrationValue)
          )
          def inLengths(endpoint: BarcodeEndpoint[Double]): BarcodeEndpoint[Double] = (ranked, endpoint) match
            case (Some(r), ClosedEndpoint(v)) => ClosedEndpoint(r.lengthOf(v))
            case (Some(r), OpenEndpoint(v))   => OpenEndpoint(r.lengthOf(v))
            case _                            => endpoint
          // Cells come back packed (diameter, combinatorial index): decode them to simplices.
          def decode(bar: PersistenceBar[Double, Chain[engine.DiameterIndex, coefficients.C]]) =
            val chain = Chain.from(bar.representative.terms.map { (cell, c) =>
              (Simplex(engine.vertices(cell, bar.dim + 1)*), c)
            })
            val pair = bar.cells.map { cells =>
              val packed = cells.asInstanceOf[Involution.Pair[engine.DiameterIndex]]
              Involution.Pair(
                packed.dim,
                Simplex(engine.vertices(packed.birth, packed.dim + 1)*),
                packed.death.map(death => Simplex(engine.vertices(death, packed.dim + 2)*))
              )
            }
            new PersistenceBar(bar.dim, inLengths(bar.lower), inLengths(bar.upper), Some(chain), pair)
          // Off the engine's neighbour lists when it has them (no second search); with ranks the lists hold ranks.
          val longestEdge =
            (if ranked.isEmpty then engine.longestListedEdge else None).getOrElse(ms.longestDistanceWithin(threshold))
          // Two ranks can be one length: such a pair is zero-length now.
          def keep(bar: PersistenceBar[Double, ?]) = includeZeroLength || ranked.isEmpty || !bar.isZeroLength
          PersistenceDiagram[Simplex[Int], coefficients.C](
            (if cycles then engine.persistentHomology(includeZeroLength)
             else engine.persistentCohomology(includeZeroLength)).map(decode).filter(keep),
            maxDimension,
            longestEdge,
            scale,
            Some(kindOf(cycles)),
            cycles
          )
        override def parallelRipserApplies(
          complex: PointCloudComplex,
          maxDimension: Int,
          characteristic: Int,
          includeZeroLength: Boolean,
          cycles: Boolean
        ) =
          (complex eq VietorisRips) && !ms.isInstanceOf[WeightedGraph] && !includeZeroLength &&
            ParallelRipser.supports(ms.size, maxDimension, characteristic, cycles)
        override def parallelRipser(
          maxDimension: Int,
          maxFiltrationValue: Option[Double],
          complex: PointCloudComplex,
          characteristic: Int,
          includeZeroLength: Boolean,
          cycles: Boolean,
          computeAllRepresentatives: Boolean,
          edgeTies: EdgeTies,
          blockOrder: BlockOrder
        ) =
          require(complex eq VietorisRips, "Persistence: engine = ParallelRipser needs complex = VietorisRips")
          require(
            !includeZeroLength,
            "Persistence: engine = ParallelRipser cannot report zero-length bars; use Engine.Ripser with " +
              "includeZeroLength = true"
          )
          require(
            characteristic != 0,
            "Persistence: engine = ParallelRipser works over Z/p for a prime p, not the reals; use Engine.Ripser"
          )
          val coefficients = Coefficients(characteristic) // checks that the characteristic is a prime
          require(
            ParallelRipser.supports(ms.size, maxDimension, characteristic, cycles),
            s"Persistence: engine = ParallelRipser cannot take ${ms.size} points to degree $maxDimension over " +
              s"Z/$characteristic${if cycles then " with cycles" else ""} (a prime up to 1,000,000 and simplex " +
              "indices that fit 63 bits); use Engine.Ripser"
          )
          import coefficients.given
          val threshold = maxFiltrationValue.getOrElse(ms.minimumEnclosingRadius)
          val run =
            ParallelRipser.run(
              ms,
              maxDimension,
              threshold,
              characteristic,
              withPairs = cycles,
              edgeTies = edgeTies,
              blockOrder = blockOrder
            )
          // The cycles of every bar come out of one pass over the pairing (Involution); the cocycles one by one.
          val threads = Parallel.limit // the representatives built later keep the caller's `threads`
          lazy val allCycles = Parallel.limited(threads)(
            ParallelRipserCycles.cycles[coefficients.C](
              run,
              coefficients.fromInt(1),
              coefficients.fromInt(characteristic - 1)
            )
          )
          def simplexChain(terms: Seq[(Array[Int], coefficients.C)]) =
            Chain.from(terms.map((vertices, c) => (Simplex(vertices*), c)))
          val made = run.bars.indices.map { i =>
            val (dim, birth, death) = run.bars(i)
            val representative = new LazyChain[Simplex[Int], coefficients.C](
              if cycles then () => simplexChain(allCycles(i).map((key, c) => (run.vertices(key, dim), c)))
              else () => simplexChain(run.cocycle(i).map((vertices, c) => (vertices, coefficients.fromInt(c))))
            )(summon[Ordering[Simplex[Int]]], summon[coefficients.C is Field])
            val (birthVertices, deathVertices) = run.cellsOfBar(i)
            val pair = Involution.Pair(dim, Simplex(birthVertices*), deathVertices.map(vs => Simplex(vs*)))
            val bar = PersistenceBar[Double, Chain[Simplex[Int], coefficients.C]](
              dim,
              ClosedEndpoint(birth),
              if death.isPosInfinity then PositiveInfinity() else OpenEndpoint(death),
              Some(representative),
              Some(pair)
            )
            (bar, representative)
          }
          // Cocycles are independent of each other, so they are built on all threads; the cycles come from one pass.
          if computeAllRepresentatives then
            if cycles then made.headOption.foreach(_._2.force())
            Parallel.foreach(made)(_._2.force())
          PersistenceDiagram[Simplex[Int], coefficients.C](
            made.map(_._1).toList,
            maxDimension,
            run.longestEdge,
            scale,
            Some(kindOf(cycles)),
            cycles
          )

        override def velocechApplies(
          complex: PointCloudComplex,
          maxDimension: Option[Int],
          includeZeroLength: Boolean
        ): Boolean =
          (complex eq Cech) && maxDimension.forall(_ <= 2) && !includeZeroLength &&
            points.exists(cloud => Velocech.autoSupports(cloud.size, maxDimension.getOrElse(DefaultMaxDimension)))

        override def velocech(
          maxDimension: Int,
          maxFiltrationValue: Option[Double],
          complex: PointCloudComplex,
          coefficients: Coefficients,
          includeZeroLength: Boolean,
          cycles: Boolean
        ) =
          val cloud = points.getOrElse(
            throw new IllegalArgumentException(
              "Persistence: engine = Velocech reads points; for a metric space use Engine.Ripser or Engine.Cohomology"
            )
          )
          require(complex eq Cech, "Persistence: engine = Velocech computes the Cech complex; use complex = Cech")
          require(
            maxDimension <= 2,
            s"Persistence: engine = Velocech computes degrees 0, 1 and 2, so maxDimension must be at most 2, got " +
              s"$maxDimension; use Engine.Cohomology for higher degrees"
          )
          require(
            !includeZeroLength,
            "Persistence: engine = Velocech cannot report zero-length bars (it never builds them); use " +
              "Engine.Cohomology with includeZeroLength = true"
          )
          require(
            Velocech.supports(cloud.size),
            s"Persistence: engine = Velocech works with at most ${Velocech.MaxPoints} points, got ${cloud.size}; use " +
              "Engine.Cohomology"
          )
          import coefficients.given
          val run = Velocech.run[coefficients.C](cloud.points, maxDimension, maxFiltrationValue, cocycles = !cycles)
          velocechDiagram(coefficients)(run, maxDimension, scale, cycles)

        override def velocechGeneral(
          maxDimension: Int,
          maxFiltrationValue: Option[Double],
          complex: PointCloudComplex,
          coefficients: Coefficients,
          includeZeroLength: Boolean,
          cycles: Boolean,
          lister: UncrowdedLister
        ) =
          val cloud = points.getOrElse(
            throw new IllegalArgumentException(
              "Persistence: engine = VelocechGeneral reads points; for a metric space use Engine.Ripser or " +
                "Engine.Cohomology"
            )
          )
          require(
            complex eq Cech,
            "Persistence: engine = VelocechGeneral computes the Cech complex; use complex = Cech"
          )
          require(
            !includeZeroLength,
            "Persistence: engine = VelocechGeneral cannot report zero-length bars (it never builds them); use " +
              "Engine.Cohomology with includeZeroLength = true"
          )
          require(
            cycles,
            "Persistence: engine = VelocechGeneral gives cycles only; for cocycles use Engine.Velocech (degrees 0 " +
              "to 2) or Engine.Cohomology"
          )
          import coefficients.given
          val run = VelocechGeneral.run[coefficients.C](cloud.points, maxDimension, maxFiltrationValue, lister)
          velocechDiagram(coefficients)(run, maxDimension, scale, cycles)

    /** A diagram from the bars of a Velocech engine: representatives are read when first asked for. */
    private def velocechDiagram(coefficients: Coefficients)(
      run: Velocech.Run[coefficients.C],
      maxDimension: Int,
      scale: Option[Double],
      cycles: Boolean
    ): PersistenceDiagram[Simplex[Int]] =
      import coefficients.given
      def chain(terms: Array[(Array[Int], coefficients.C)]) =
        Chain.from(terms.toSeq.map((vertices, c) => (Simplex(vertices*), c)))
      val made = run.bars.map { raw =>
        val representative =
          new LazyChain[Simplex[Int], coefficients.C](() => chain(if cycles then raw.cycle() else raw.cocycle()))(
            summon[Ordering[Simplex[Int]]],
            summon[coefficients.C is Field]
          )
        val pair = Involution.Pair(raw.dim, Simplex(raw.birthCell*), raw.deathCell.map(vs => Simplex(vs*)))
        PersistenceBar[Double, Chain[Simplex[Int], coefficients.C]](
          raw.dim,
          ClosedEndpoint(raw.birth),
          if raw.death.isPosInfinity then PositiveInfinity() else OpenEndpoint(raw.death),
          Some(representative),
          Some(pair)
        )
      }.toList
      PersistenceDiagram[Simplex[Int], coefficients.C](
        made.filter(_.dim <= maxDimension),
        maxDimension,
        run.lastValue,
        scale,
        Some(kindOf(cycles)),
        true
      )

    given fromPointCloud: Conversion[PointCloud, Input[Simplex[Int]]] = pc => ofMetricSpace(pc.metricSpace, Some(pc))
    given fromArrays: Conversion[Array[Array[Double]], Input[Simplex[Int]]] = a => fromPointCloud(PointCloud(a))
    given fromSeqs: Conversion[Seq[Seq[Double]], Input[Simplex[Int]]] = s => fromPointCloud(PointCloud.fromSeqs(s))
    given fromSeqOfArrays: Conversion[Seq[Array[Double]], Input[Simplex[Int]]] = s =>
      fromPointCloud(PointCloud.fromSeqOfArrays(s))
    given fromMetricSpace: Conversion[FiniteMetricSpace[Int], Input[Simplex[Int]]] = ms => ofMetricSpace(ms, None)

    given fromImage: Conversion[Image, Input[Cube]] = img =>
      new Input[Cube]:
        private lazy val grid =
          CubicalImage.fromFlatArray(img.shape, img.values, img.sublevel, nanMask = img.nanMask)
        def stream(maxDimension: Int, maxFiltrationValue: Option[Double], complex: PointCloudComplex) = grid
        override def cubicalGrid = Some(grid)
        def scale = None
        def cells = summon[Cube is OrderedCell]

    given fromStream: [CellT: OrderedCell as oc] => Conversion[StratifiedCellStream[CellT, Double], Input[CellT]] =
      s =>
        new Input[CellT]:
          def stream(maxDimension: Int, maxFiltrationValue: Option[Double], complex: PointCloudComplex) = s
          override def cubicalGrid = s match
            case g: CubicalGridStream => Some(g)
            case _                    => None
          def scale = None
          def cells = oc

  /** The top homological degree computed when `maxDimension` is not given (and the input does not fix it). */
  val DefaultMaxDimension: Int = 2

  private def kindOf(cycles: Boolean): Representatives =
    if cycles then Representatives.Cycles else Representatives.Cocycles

  /** Persistent homology in one call: `Persistence(points)`.
    *
    * {{{
    * Persistence(points)                                   // Vietoris-Rips, degrees 0..2, coefficients F_17, cycles
    * Persistence(points, representatives = Representatives.Cocycles)   // the same bars, with cocycles
    * Persistence(points, complex = Cech, maxDimension = 1)
    * Persistence(points, maxFiltrationValue = 0.5)
    * Persistence(Image(pixels))                            // cubical, sublevel
    * Persistence(stream)                                   // any complex you built yourself (witness, Dowker, ...)
    * }}}
    *
    * Returns a [[PersistenceDiagram]]: the bars of degree `0 .. maxDimension`, each with its representative, as an
    * immutable value. Representatives are '''cycles''' by default (a loop's cycle runs around it, showing where it is);
    * `representatives = Representatives.Cocycles` gives '''cocycles''' instead (a loop's cocycle cuts across it;
    * circular coordinates are built from cocycles). The pairing is computed by cohomology either way, which is fast in
    * degree 2; cycles then cost one more reduction, of the boundaries of the cells that end bars. Zero-length bars are
    * left out; short ones are one call away (`diagram.longerThan(0.05)`, `diagram.longerThanFraction()`). This runs the
    * computation to the end; for a long run you want to inspect while it goes (or keep if it dies), build an engine and
    * use its cursor (`advanceFor`, `diagramAt`) instead.
    *
    * @param input
    *   points (`Array[Array[Double]]`, `Seq[Seq[Double]]`, `Seq[Array[Double]]`), a `FiniteMetricSpace[Int]`, an
    *   [[Image]], or any `StratifiedCellStream` -- converted to [[Persistence.Input]] at the call site.
    * @param maxDimension
    *   the top homological degree to compute (default [[Persistence.DefaultMaxDimension]]). For a stream built for
    *   degrees `0..k` (such as `VietorisRips(points, maxDimension = k)`), the default is `k` and a larger value is an
    *   error.
    * @param maxFiltrationValue
    *   for point clouds and metric spaces: where to stop the filtration (a number; default: the minimum enclosing
    *   radius, past which nothing new happens). Ignored for images and streams.
    * @param complex
    *   for point clouds: `VietorisRips` (default), `Cech` or `AlphaShapes`.
    * @param characteristic
    *   the coefficient field: a prime `p` for `Z/p` (default `FiniteField.DefaultPrime`, 17), or `0` for real
    *   coefficients.
    * @param coefficients
    *   the coefficient field as an object, for the one `characteristic` cannot name: `Coefficients.Rationals` for exact
    *   rational numbers. When given it replaces `characteristic`, which must then be left alone or agree with it
    *   (`Coefficients.Rationals` has characteristic 0).
    * @param engine
    *   `Persistence.Engine.Auto` (default) picks one for the input and `representatives`; see [[Persistence.Engine]].
    *   Most users never set it.
    * @param includeZeroLength
    *   also report zero-length bars `[v, v)` (cells paired with cells entering at the same value). Default `false`.
    * @param representatives
    *   `Representatives.Cycles` (default) or `Representatives.Cocycles`.
    * @param computeAllRepresentatives
    *   read only by `Engine.ParallelRipser`: `true` (default) builds every bar's representative before returning, as
    *   the other engines do; `false` builds each cocycle when it is first read (`bar.representative.terms`), which
    *   costs nothing for the bars you never look at. Cycles are assembled together on the first cycle read.
    * @param edgeTies
    *   read only by `Engine.Ripser` and `Engine.ParallelRipser`: how edges of one length are ranked, which decides how
    *   many columns have to be reduced on inputs with many equal distances (lattices, integer-valued data); see
    *   [[Persistence.EdgeTies]]. The bars do not depend on it. Unset (default), `ParallelRipser` ranks them
    *   `Lexicographic` and `Ripser` orders simplices as Ripser does, by diameter and then index (no edge order); set,
    *   both order a simplex by its last edge in the order chosen.
    * @param blockOrder
    *   read only by `Engine.ParallelRipser`: which of two simplices filed under the same edge (same dimension, same
    *   last longest edge) is older, the one with the larger combinatorial index (`LargerIndexFirst`, default, Ripser's
    *   order) or the smaller (`SmallerIndexFirst`, the order of Bauer's hybrid); see [[Persistence.BlockOrder]]. The
    *   bars do not depend on it. Setting `SmallerIndexFirst` makes `Engine.Auto` choose `ParallelRipser`, on one thread
    *   if need be; `Engine.Ripser` refuses it.
    * @param threads
    *   how many threads the computation may use, the representatives built later included (default: all the
    *   processors). `1` is the sequential computation, and makes `Engine.Auto` choose `Engine.Ripser`. The bars do not
    *   depend on it.
    */
  def apply[CellT](
    input: Input[CellT],
    maxDimension: Optional[Int] = Optional.empty,
    maxFiltrationValue: Optional[Double] = Optional.empty,
    complex: PointCloudComplex = VietorisRips,
    characteristic: Int = FiniteField.DefaultPrime,
    engine: Engine = Engine.Auto,
    includeZeroLength: Boolean = false,
    representatives: Representatives = Representatives.Cycles,
    computeAllRepresentatives: Boolean = true,
    threads: Optional[Int] = Optional.empty,
    coefficients: Optional[Coefficients] = Optional.empty,
    edgeTies: Optional[EdgeTies] = Optional.empty,
    blockOrder: Optional[BlockOrder] = Optional.empty
  ): PersistenceDiagram[CellT] =
    val field = coefficients.toOption match
      case Some(chosen) =>
        require(
          characteristic == FiniteField.DefaultPrime || characteristic == chosen.characteristic,
          s"Persistence: characteristic = $characteristic and coefficients = $chosen disagree; give one of them"
        )
        chosen
      case None => Coefficients(characteristic)
    threads.toOption match
      case Some(n) =>
        require(n >= 1, s"Persistence: threads must be at least 1, got $n")
        Parallel.withThreads(n)(
          solve(
            input,
            maxDimension,
            maxFiltrationValue,
            complex,
            field,
            engine,
            includeZeroLength,
            representatives,
            computeAllRepresentatives,
            edgeTies.toOption,
            blockOrder.toOption
          )
        )
      case None =>
        solve(
          input,
          maxDimension,
          maxFiltrationValue,
          complex,
          field,
          engine,
          includeZeroLength,
          representatives,
          computeAllRepresentatives,
          edgeTies.toOption,
          blockOrder.toOption
        )

  /** The diagram of `Engine.VelocechGeneral` with the lister of uncrowded simplices of your choosing:
    * `Persistence(points, complex = Cech, engine = Engine.VelocechGeneral)` is this with `UncrowdedLister.CoreBall()`.
    * The Cech filtration of the points in degrees 0 to `maxDimension`, cycles, bars of positive length; see
    * [[VelocechGeneral]] for what it refuses.
    */
  def velocechGeneral(
    points: PointCloud,
    maxDimension: Int = DefaultMaxDimension,
    maxFiltrationValue: Optional[Double] = Optional.empty,
    characteristic: Int = FiniteField.DefaultPrime,
    coefficients: Optional[Coefficients] = Optional.empty,
    lister: UncrowdedLister = UncrowdedLister.CoreBall()
  ): PersistenceDiagram[Simplex[Int]] =
    require(maxDimension >= 0, s"Persistence: maxDimension must be >= 0, got $maxDimension")
    val field = coefficients.toOption.getOrElse(Coefficients(characteristic))
    Input
      .fromPointCloud(points)
      .velocechGeneral(maxDimension, maxFiltrationValue.toOption, Cech, field, false, true, lister)

  private def solve[CellT](
    input: Input[CellT],
    maxDimension: Optional[Int],
    maxFiltrationValue: Optional[Double],
    complex: PointCloudComplex,
    coefficients: Coefficients,
    engine: Engine,
    includeZeroLength: Boolean,
    representatives: Representatives,
    computeAllRepresentatives: Boolean,
    edgeTies: Option[EdgeTies],
    blockOrder: Option[BlockOrder]
  ): PersistenceDiagram[CellT] =
    val cycles = representatives == Representatives.Cycles
    val requested = maxDimension.toOption
    requested.foreach(k => require(k >= 0, s"Persistence: maxDimension must be >= 0, got $k"))
    val chosen = engine match
      case Engine.Auto =>
        if input.ripserApplies(complex) then
          // The sequential engine has Ripser's order inside a block only: another asks for the block-parallel one.
          if (Parallel.threads > 1 || blockOrder.contains(BlockOrder.SmallerIndexFirst)) && input.parallelRipserApplies(
              complex,
              requested.getOrElse(DefaultMaxDimension),
              coefficients.characteristic,
              includeZeroLength,
              cycles
            )
          then Engine.ParallelRipser
          else Engine.Ripser
        else if cycles && input.cubicalGrid.exists(_.ambientDim >= 2) then Engine.FastCubical
        else if input.velocechApplies(complex, requested, includeZeroLength) then Engine.Velocech
        else Engine.Cohomology
      case other => other
    if !cycles && chosen == Engine.FastCubical then
      throw new IllegalArgumentException(
        "Persistence: engine = FastCubical gives cycles only; for cocycles use Engine.Auto or Engine.Cohomology"
      )
    maxFiltrationValue.toOption.foreach(v => require(!v.isNaN, "Persistence: maxFiltrationValue is NaN"))
    given (CellT is OrderedCell) = input.cells
    // The engines that build the stream: the chosen one, or `Cohomology` after `Auto`'s Velocech met a degenerate cloud.
    def generic(streamEngine: Engine): PersistenceDiagram[CellT] =
      val stream = input.stream(requested.getOrElse(DefaultMaxDimension), maxFiltrationValue.toOption, complex)
      val degree = (requested, stream.homologyDegreeLimit) match
        case (Some(k), Some(limit)) if k > limit =>
          throw new IllegalArgumentException(
            s"Persistence: this complex was built for degrees 0..$limit, so degree $k would be wrong; " +
              s"build it with maxDimension = $k"
          )
        case (Some(k), _)        => k
        case (None, Some(limit)) => limit
        case (None, None)        => DefaultMaxDimension
      compute(
        stream,
        degree,
        coefficients,
        streamEngine,
        input.scale,
        includeZeroLength,
        cycles
      )
    if chosen == Engine.ParallelRipser then
      input.parallelRipser(
        requested.getOrElse(DefaultMaxDimension),
        maxFiltrationValue.toOption,
        complex,
        coefficients.characteristic,
        includeZeroLength,
        cycles,
        computeAllRepresentatives,
        edgeTies.getOrElse(EdgeTies.Lexicographic),
        blockOrder.getOrElse(BlockOrder.LargerIndexFirst)
      )
    else if chosen == Engine.Velocech then
      def velocech() = input.velocech(
        requested.getOrElse(DefaultMaxDimension),
        maxFiltrationValue.toOption,
        complex,
        coefficients,
        includeZeroLength,
        cycles
      )
      // Only `Auto` falls back: it promised the answer, where a named engine reports what it cannot do.
      if engine == Engine.Auto then
        try velocech()
        catch case _: Velocech.DegenerateInput => generic(Engine.Cohomology)
      else velocech()
    else if chosen == Engine.VelocechGeneral then
      input.velocechGeneral(
        requested.getOrElse(DefaultMaxDimension),
        maxFiltrationValue.toOption,
        complex,
        coefficients,
        includeZeroLength,
        cycles,
        UncrowdedLister.CoreBall()
      )
    else if chosen == Engine.Ripser then
      require(
        !blockOrder.contains(BlockOrder.SmallerIndexFirst),
        "Persistence: blockOrder = SmallerIndexFirst is read by Engine.ParallelRipser only (Engine.Ripser orders " +
          "simplices of one diameter as Ripser does); use Engine.ParallelRipser"
      )
      input.ripser(
        requested.getOrElse(DefaultMaxDimension),
        maxFiltrationValue.toOption,
        complex,
        coefficients,
        includeZeroLength,
        cycles,
        edgeTies
      )
    else if chosen == Engine.FastCubical then
      val grid = input.cubicalGrid.getOrElse(
        throw new IllegalArgumentException(
          "Persistence: engine = FastCubical computes the cubical complex of an image; for this input use " +
            "Engine.Chunks, Engine.Naive or Engine.Cohomology"
        )
      )
      require(grid.ambientDim >= 2, "Persistence: engine = FastCubical needs an image of dimension 2 or more")
      fastCubical(grid, requested.getOrElse(DefaultMaxDimension), coefficients, includeZeroLength)
        .asInstanceOf[PersistenceDiagram[CellT]]
    else generic(chosen)

  private def fastCubical(
    grid: CubicalGridStream,
    maxDimension: Int,
    coefficients: Coefficients,
    includeZeroLength: Boolean
  ): PersistenceDiagram[Cube] =
    import coefficients.given
    val bars = FastCubicalHomologyEngine[coefficients.C]().persistentHomology(grid, includeZeroLength, maxDimension)
    PersistenceDiagram[Cube, coefficients.C](
      bars,
      maxDimension,
      largestPixel(grid),
      None,
      Some(Representatives.Cycles)
    )

  // Every cell takes the smallest value of the top cells containing it, so the largest value is a top cell's.
  private def largestPixel(grid: CubicalGridStream): Double =
    val pixels = grid.topCellValues
    var last = pixels(0)
    for v <- pixels do if java.lang.Double.compare(v, last) > 0 then last = v
    last

  private def compute[CellT: OrderedCell](
    stream: StratifiedCellStream[CellT, Double],
    maxDimension: Int,
    coefficients: Coefficients,
    engine: Engine,
    scale: Option[Double],
    includeZeroLength: Boolean,
    cycles: Boolean
  ): PersistenceDiagram[CellT] =
    import coefficients.given
    val (bars, last) = engine match
      case Engine.Chunks =>
        val state = CellularPersistenceInChunksEngine[CellT, coefficients.C](maxDimension).persistentHomology(stream)
        val bars =
          if cycles then state.barcodeAt(Double.PositiveInfinity, includeZeroLength)
          else Involution.cocycleBars(stream, state.pairing, stream.filtrationOrdering.reverse, includeZeroLength)
        (bars, state.lastFiltrationValue)
      case Engine.Naive =>
        val state = CellularHomologyEngine[CellT, coefficients.C, Double]().persistentHomology(stream, maxDimension)
        state.advanceAll()
        val bars =
          if cycles then state.barcodeAt(Double.PositiveInfinity, includeZeroLength)
          else Involution.cocycleBars(stream, state.pairing, stream.filtrationOrdering.reverse, includeZeroLength)
        (bars, state.lastFiltrationValue.getOrElse(Double.NegativeInfinity))
      case Engine.Cohomology =>
        stream match
          case grid: CubicalGridStream =>
            // The same bars and representatives as the generic engine on the grid, on primitive arrays.
            val engine = PackedCubicalCohomologyEngine[coefficients.C](grid, grid.ambientDim)
            val bars =
              if cycles then engine.persistentHomology(includeZeroLength)
              else engine.persistentCohomology(includeZeroLength)
            (bars.asInstanceOf[List[PersistenceBar[Double, Chain[CellT, coefficients.C]]]], largestPixel(grid))
          case _ =>
            val engine = CellularCohomologyEngine[CellT, coefficients.C, Double]()
            val bars =
              if cycles then engine.persistentHomology(stream, includeZeroLength)
              else engine.persistentCohomology(stream, includeZeroLength)
            // The engine read every cell once; iterating the stream again would build the complex a second time.
            (bars, engine.largestFiltrationValue.getOrElse(0.0))
      case Engine.Ripser | Engine.Auto | Engine.FastCubical | Engine.ParallelRipser | Engine.Velocech |
          Engine.VelocechGeneral =>
        throw new IllegalStateException("unreachable: resolved before compute")
    PersistenceDiagram[CellT, coefficients.C](
      bars.filter(_.dim <= maxDimension),
      maxDimension,
      last,
      scale,
      Some(kindOf(cycles)),
      // The cycles of the cohomology engine are derived by involution, one boundary for each finite bar; those of the
      // naive and chunked engines are the generators of their reductions.
      cycles && engine == Engine.Cohomology
    )
