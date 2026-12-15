package org.appliedtopology.tda4j.matlab

import org.appliedtopology.tda4j.*

import scala.collection.mutable

// The "complex"/"engine"/"field" options, parsed once into enums before anything runs. The CLI passes its flags through
// as strings and relies on this same parsing. Private: the facade's contract is its string options and Java arrays (a
// leaf nothing builds on); every computation it dispatches to is public in the core.
private enum ComplexKind:
  case VR, Alpha, Cech, Witness, DtmRips, DtmAlpha, SparseRips

private object ComplexKind:
  def parse(raw: String): ComplexKind = raw.toLowerCase match
    case "vr"          => VR
    case "alpha"       => Alpha
    case "cech"        => Cech
    case "witness"     => Witness
    case "dtm-rips"    => DtmRips
    case "dtm-alpha"   => DtmAlpha
    case "sparse-rips" => SparseRips
    case "sheehy-rips" =>
      throw new IllegalArgumentException(
        "complex 'sheehy-rips' was renamed 'sparse-rips' (and 'sheehyEpsilon' 'sparseEpsilon') in 0.5.0"
      )
    case other =>
      throw new IllegalArgumentException(
        s"unrecognized complex '$other'; expected 'vr', 'alpha', 'cech', 'witness', 'dtm-rips', 'dtm-alpha', or " +
          "'sparse-rips'"
      )

/** `complex=witness` only: `"lazy"` (JavaPlex's `LazyWitnessStream` -- a flag complex, so `engine=ripser` is valid; see
  * `LazyWitnessSimplexStream`) or `"general"` (JavaPlex's plain `WitnessStream` -- NOT a flag complex, so
  * `engine=ripser`/`"chunks"` are refused, exactly like `complex=cech`'s own `engine=ripser` refusal; see
  * `WitnessCofaceSimplexStream`).
  */
private enum WitnessVariantKind:
  case Lazy, General

private object WitnessVariantKind:
  def parse(raw: String): WitnessVariantKind = raw.toLowerCase match
    case "lazy"    => WitnessVariantKind.Lazy
    case "general" => WitnessVariantKind.General
    case other     =>
      throw new IllegalArgumentException(s"unrecognized witnessVariant '$other'; expected 'lazy' or 'general'")

private enum EngineKind:
  case Ripser, Naive, Chunks, Cohomology, FastCubical, FastAlpha

private object EngineKind:
  def parse(raw: String): EngineKind = raw.toLowerCase match
    case "ripser"          => Ripser
    case "naive"           => Naive
    case "chunks"          => Chunks
    case "cohomology"      => Cohomology
    case "fast-cubical"    => FastCubical
    case "fast-alpha"      => FastAlpha
    case "parallel-ripser" =>
      throw new IllegalArgumentException(
        "engine=parallel-ripser is only offered for complex=vr, from points or a distance matrix; use " +
          "engine=ripser, or leave engine unset, here"
      )
    case other =>
      throw new IllegalArgumentException(
        s"unrecognized engine '$other'; expected 'ripser', 'parallel-ripser', 'velocech', 'velocech-general', 'naive', 'chunks', 'cohomology', " +
          "'fast-cubical', or 'fast-alpha'"
      )

private enum CoefficientKind:
  case Z, R, Q

private object CoefficientKind:
  def parse(raw: String): CoefficientKind = raw.toLowerCase match
    case "z"   => Z
    case "r"   => R
    case "q"   => Q
    case other => throw new IllegalArgumentException(s"unrecognized field '$other'; expected 'Z', 'R' or 'Q'")

/** TDA4j for MATLAB (through its built-in Java support) and plain Java: every method takes and returns only `int`,
  * `double`, `String`, arrays of those, and result objects ([[PersistenceResult]], [[LandmarkSelectionResult]],
  * [[CircularCoordinatesResult]], [[ToroidalCoordinatesResult]]).
  *
  * Options are a flat, alternating name/value `String[]` (`{"engine", "ripser", "maxDimension", "3"}`), so a new option
  * never changes a signature; every `compute...` method also has an overload without options. The options and their
  * defaults are listed in the user guide's "Calling from MATLAB or Java" page: `complex`, `engine`, `maxDimension`,
  * `maxFiltrationValue`, `field`, `prime`, `epsilon`, `minPersistence`, `minPersistenceFraction`, `includeZeroLength`,
  * `alphaBackend`, `requireValidTriangulation`, `dtmK`, `dtmQ`, `dtmP`, `sparseEpsilon`, `numLandmarks`,
  * `witnessVariant`, `landmarkSelector`, `landmarkSeed`, `nu`, `edgeCollapse`, `edgeTies`, `blockOrder`, `sublevel`,
  * `nanMask`, `dual`, `representativesOn`. An unknown option, an unknown value, or a combination that does not apply
  * (an engine for a complex it cannot read) throws `IllegalArgumentException` naming it, before anything is computed.
  *
  * By default a result reports the essential bars and the bars longer than 1% of the input's scale (its minimum
  * enclosing radius, or the value range of an image or relation); zero-length bars are left out unless
  * `includeZeroLength` is `true`. See [[PersistenceResult]].
  */
object TDA4j:
  // The look every plot of a result starts from: MATLAB and Java have no `given`s, so this is the session's one. It is
  // the calling thread's (MATLAB calls from one thread), so a script's defaults never reach another thread's plots.
  private val plotLook: ThreadLocal[plot.Look] = new ThreadLocal[plot.Look]:
    override def initialValue(): plot.Look = plot.Look.none

  /** The plots a result draws from now on start from these changes, written as `element.property=value`
    * (`"palette=print"`, `"style=print"`, `"title.size=18"`, ...; see the plotting page of the user guide), until
    * [[clearPlotDefaults]]. Whatever you chain onto a figure afterwards wins. A setting that is not one is an error
    * that says what to write. They are the defaults of the calling thread, which for MATLAB is the whole session.
    */
  def setPlotDefaults(settings: Array[String]): Unit = plotLook.set(plot.Look.settings(settings.toSeq*))

  /** The plots a result draws are as their constructors make them again. */
  def clearPlotDefaults(): Unit = plotLook.remove()

  // The plots of a result find this where the Scala API finds a `given Look`. A given that takes a context parameter
  // is a method, so the session's look is read when a plot is made, not once when a result is created.
  private[matlab] given sessionLook: DummyImplicit => plot.Look = plotLook.get

  // Boards. A figure a result returns (`result.plotBarcode()`) can be put beside others in a board, which has the same
  // `save(path)` and the plain-argument methods `place`, `tagged`, `shared`, `sharedColumns`, `sharedRows`, `withTitle`,
  // `withPalette`, `withStyle`, `withTextScale` and `withSetting`. MATLAB cannot build a Scala `Seq`, so a board is
  // made here.

  /** The figures in one row, as one plot: `board = TDA4j.side(result.plotBarcode(), result.plotDiagram())`. */
  def side(first: plot.Figure, second: plot.Figure): plot.Board = plot.Plot.side(first, second)

  /** Three figures in one row. */
  def side(first: plot.Figure, second: plot.Figure, third: plot.Figure): plot.Board =
    plot.Plot.side(first, second, third)

  /** The figures of a Java array in one row. */
  def side(figures: Array[plot.Figure]): plot.Board = plot.Plot.side(figures.toSeq*)

  /** An empty board of `rows` by `cols` cells, 960 by 600 pixels, to fill with `place(figure, row, col)`. */
  def layout(rows: Int, cols: Int): plot.Board = plot.Plot.layout(rows, cols)

  /** An empty board of `rows` by `cols` cells in a drawing `width` by `height` pixels. */
  def layout(rows: Int, cols: Int, width: Int, height: Int): plot.Board = plot.Plot.layout(rows, cols, width, height)

  /** An empty board with `gap` pixels between cells; the columns share the width in proportion to `widths`, the rows
    * the height in proportion to `heights` (an empty array for equal ones).
    */
  def layout(
    rows: Int,
    cols: Int,
    width: Int,
    height: Int,
    gap: Int,
    widths: Array[Double],
    heights: Array[Double]
  ): plot.Board = plot.Plot.layout(rows, cols, width, height, gap, widths.toSeq, heights.toSeq)

  /** The complex a result was computed from, up to dimension 2 at the scale `scale`, as a plot draws it: its cells'
    * vertices number the input's points. `stoppedAt` is the `maxFiltrationValue` that cut the computation short of the
    * scale asked.
    */
  private[matlab] final class DrawnComplex(
    val stream: CellStream[Simplex[Int], Double],
    val ball: Option[Double],
    val name: String,
    val scale: Double,
    val stoppedAt: Option[Double]
  )

  /** The complex of a result with these `options` and `complex` over `ps` at `at` (but no later than the result's own
    * `maxFiltrationValue`), from the options that built it: its alpha backend, its landmarks, its DTM and sparse
    * parameters.
    */
  private[matlab] def drawnComplex(
    options: Array[String],
    complex: String,
    ps: Array[Array[Double]],
    landmarks: Array[Int],
    at: Double
  ): DrawnComplex =
    val opts = parseOptions(options)
    val stop = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    val r = stop.fold(at)(math.min(at, _))
    val stoppedAt = stop.filter(_ < at)
    val space = EuclideanMetricSpace(ps)
    def upToTriangles(stream: CofaceSimplexStream[Int, Double]): CellStream[Simplex[Int], Double] =
      LimitedCofaceSimplexStream(stream, 2)
    def result(stream: CellStream[Simplex[Int], Double], ball: Option[Double], name: String) =
      DrawnComplex(stream, ball, name, r, stoppedAt)
    ComplexKind.parse(complex) match
      case ComplexKind.VR =>
        result(VietorisRips.fromPoints(ps, 1, Some(r)), Some(r / 2), "Vietoris-Rips")
      case ComplexKind.Cech =>
        result(Cech.fromPoints(ps, 1, Some(r)), Some(r), "Cech")
      case ComplexKind.Alpha =>
        val requireValid =
          opts.get("requirevalidtriangulation").exists(parseBooleanOption("requireValidTriangulation", _))
        val backend = AlphaBackend.parse(opts.getOrElse("alphabackend", "default"))
        result(AlphaShapes(ps.toIndexedSeq, backend, requireValid, Some(r)), Some(r), "Alpha")
      case ComplexKind.Witness =>
        val chosen =
          if landmarks.nonEmpty then landmarks.toIndexedSeq else resolveLandmarkSelection(opts, space).landmarks
        val stream = resolveWitnessVariant(opts) match
          case WitnessVariantKind.Lazy =>
            upToTriangles(LazyWitnessSimplexStream(space, chosen, resolveWitnessNu(opts), maxFiltrationValue = Some(r)))
          case WitnessVariantKind.General =>
            upToTriangles(WitnessCofaceSimplexStream(WitnessGeometry(space, chosen), r))
        // the stream's vertices are landmark numbers: name them by the points they are, as the representatives do
        val builder = ExplicitStreamBuilder[Int, Double]()
        stream.iterator.foreach(c => builder += (stream.filtrationValue(c) -> Simplex.from(c.toIndexedSeq.map(chosen))))
        result(builder.result(), None, s"Witness (${chosen.size} landmarks)")
      case ComplexKind.DtmRips =>
        val k = parseIntOption("dtmK", opts.getOrElse("dtmk", "1"))
        val q = opts.get("dtmq").map(parseDoubleOption("dtmQ", _)).getOrElse(2.0)
        val p = opts.get("dtmp").map(parseDoubleOption("dtmP", _)).getOrElse(1.0)
        val weight = DistanceToMeasure(space, k, q)
        result(upToTriangles(DtmRipsSimplexStream(space, weight, p, maxFiltrationValue = Some(r))), None, "DTM-Rips")
      case ComplexKind.DtmAlpha =>
        val k = parseIntOption("dtmK", opts.getOrElse("dtmk", "1"))
        val q = opts.get("dtmq").map(parseDoubleOption("dtmQ", _)).getOrElse(2.0)
        val ac = AlphaComplexDQP.dtm(ps, k, Double.PositiveInfinity, ps.headOption.map(_.length).getOrElse(0), q)
        result(AlphaComplexDQPStream(ps, ac), None, "DTM-alpha")
      case ComplexKind.SparseRips =>
        val epsilon = parseDoubleOption("sparseEpsilon", opts.getOrElse("sparseepsilon", "0.5"))
        result(
          upToTriangles(SheehyRipsSimplexStream(space, epsilon, maxFiltrationValue = Some(r))),
          None,
          "Sparse Rips"
        )

  def computeFromPoints(points: Array[Array[Double]]): PersistenceResult =
    computeFromPoints(points, Array.empty[String])

  /** Persistence of a point cloud, one row per point, with Euclidean distances: any `complex`. */
  def computeFromPoints(points: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validatePoints(points)
    val opts = parseOptions(options)
    val metricSpace = EuclideanMetricSpace(points)
    dispatch(opts, metricSpace, Some(points)).withSource(
      ResultSource("computeFromPoints", options, opts, complexName(opts), ResultInput.Points(points.map(_.clone())))
    )

  def computeFromDistanceMatrix(distances: Array[Array[Double]]): PersistenceResult =
    computeFromDistanceMatrix(distances, Array.empty[String])

  /** Persistence from a square, symmetric distance matrix (zero diagonal): every `complex` that needs only distances
    * (`vr`, `witness`, `dtm-rips`, `sparse-rips`), not `alpha`, `cech` or `dtm-alpha`.
    */
  def computeFromDistanceMatrix(distances: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validateSquare(distances)
    val opts = parseOptions(options)
    dispatch(opts, explicitMetricSpace(distances), None).withSource(
      ResultSource(
        "computeFromDistanceMatrix",
        options,
        opts,
        complexName(opts),
        ResultInput.Abstract("distance-matrix")
      )
    )

  def computeFromRelation(relation: Array[Array[Double]]): PersistenceResult =
    computeFromRelation(relation, Array.empty[String])

  /** Persistence of the Dowker complex of a relation: `relation(x)(w)` is the strength of the tie between row `x` and
    * column `w` (smaller is stronger, `Infinity` for never; non-negative). The matrix need not be square or symmetric.
    * Options: `engine` (`naive`, the default, or `cohomology`: the complex is not a flag complex), `maxDimension`
    * (default 2), `maxFiltrationValue` (default `Infinity`), `dual` (`true` for the complex on the columns, which has
    * the same diagram), `representativesOn` (`rows` or `columns`: the side the representatives are on, by default the
    * side the complex is built on; the other side's are Dowker's image of them, cycles or cocycles), `field`, `prime`,
    * `epsilon`, and the bar options. The bars' birth and death cells and the boundary matrix are always those of the
    * side the complex is built on.
    */
  def computeFromRelation(relation: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validateRelation(relation)
    val opts = parseOptionsWithKeys(options, dowkerKeys)
    dispatchDowker(opts, relation).withSource(
      ResultSource("computeFromRelation", options, opts, "dowker", ResultInput.Abstract("relation"))
    )

  private val relativeKeys = Set(
    "engine",
    "representativetype",
    "maxdimension",
    "maxfiltrationvalue",
    "field",
    "prime",
    "epsilon",
    "minpersistence",
    "minpersistencefraction",
    "includezerolength",
    "threads"
  )

  /** Relative persistent homology of the Vietoris-Rips complex of a point cloud modulo the subcomplex on some of its
    * points: the bars of `H(X_t, A_t)`, where `X` is the complex and `A` the simplices all of whose vertices are among
    * `subcomplex` (0-based row numbers). Two cases to know: modulo the whole cloud there is nothing, and modulo one
    * point of a connected cloud, whose points all enter together, the result is the reduced homology (the one bar of
    * the whole complex in degree 0 is gone). Options: `engine` (`cohomology`, the default, `naive` or `chunks`),
    * `maxDimension` (default 2), `maxFiltrationValue`, `field`, `prime`, `epsilon`, `representativeType`, the bar
    * options and `threads`, and no others. The representatives and the cells of the bars are cells of `X` outside `A`.
    */
  def computeRelativeFromPoints(
    points: Array[Array[Double]],
    subcomplex: Array[Int],
    options: Array[String]
  ): PersistenceResult =
    validatePoints(points)
    val metricSpace = EuclideanMetricSpace(points)
    validateSubcomplex(subcomplex, metricSpace.size)
    val opts = parseOptionsWithKeys(options, relativeKeys)
    dispatchRelative(opts, metricSpace, subcomplex).withSource(
      ResultSource(
        "computeRelativeFromPoints",
        options,
        opts,
        "vr",
        ResultInput.Points(points.map(_.clone())),
        relativeTo = subcomplex
      )
    )

  def computeRelativeFromPoints(points: Array[Array[Double]], subcomplex: Array[Int]): PersistenceResult =
    computeRelativeFromPoints(points, subcomplex, Array.empty[String])

  /** [[computeRelativeFromPoints]] for a square, symmetric distance matrix. */
  def computeRelativeFromDistanceMatrix(
    distances: Array[Array[Double]],
    subcomplex: Array[Int],
    options: Array[String]
  ): PersistenceResult =
    validateSquare(distances)
    validateSubcomplex(subcomplex, distances.length)
    val opts = parseOptionsWithKeys(options, relativeKeys)
    dispatchRelative(opts, explicitMetricSpace(distances), subcomplex).withSource(
      ResultSource(
        "computeRelativeFromDistanceMatrix",
        options,
        opts,
        "vr",
        ResultInput.Abstract("distance-matrix"),
        relativeTo = subcomplex
      )
    )

  def computeRelativeFromDistanceMatrix(distances: Array[Array[Double]], subcomplex: Array[Int]): PersistenceResult =
    computeRelativeFromDistanceMatrix(distances, subcomplex, Array.empty[String])

  private val mapKeys = Set("engine", "maxdimension", "maxfiltrationvalue", "prime", "threads")

  /** The map on persistent homology induced by the simplicial map of Vietoris-Rips complexes that sends point `i` of
    * `sourcePoints` to point `vertexMap(i)` of `targetPoints`, with its image, kernel and cokernel as barcodes: see
    * [[PersistenceMapResult]]. The map has to preserve the filtration -- never increase a distance, as an inclusion of
    * a subsample does not -- or the computation says so. Options: `engine` (`ripser`, the default, or `cohomology`),
    * `maxDimension` (default 2), `maxFiltrationValue` (shared by both complexes; by default the target's minimum
    * enclosing radius), `prime` (default 17) and `threads`.
    */
  def computeMapFromPoints(
    sourcePoints: Array[Array[Double]],
    targetPoints: Array[Array[Double]],
    vertexMap: Array[Int],
    options: Array[String]
  ): PersistenceMapResult =
    validatePoints(sourcePoints)
    validatePoints(targetPoints)
    mapBetween(
      EuclideanMetricSpace(sourcePoints),
      EuclideanMetricSpace(targetPoints),
      vertexMap,
      parseOptionsWithKeys(options, mapKeys)
    )

  def computeMapFromPoints(
    sourcePoints: Array[Array[Double]],
    targetPoints: Array[Array[Double]],
    vertexMap: Array[Int]
  ): PersistenceMapResult = computeMapFromPoints(sourcePoints, targetPoints, vertexMap, Array.empty[String])

  /** [[computeMapFromPoints]] for two finite metric spaces given as full matrices of distances. */
  def computeMapFromDistanceMatrices(
    sourceDistances: Array[Array[Double]],
    targetDistances: Array[Array[Double]],
    vertexMap: Array[Int],
    options: Array[String]
  ): PersistenceMapResult =
    validateSquare(sourceDistances)
    validateSquare(targetDistances)
    mapBetween(
      explicitMetricSpace(sourceDistances),
      explicitMetricSpace(targetDistances),
      vertexMap,
      parseOptionsWithKeys(options, mapKeys)
    )

  /** The map induced by the inclusion of the Vietoris-Rips complex of a subsample, the points of `points` numbered by
    * `subsample` (0-based), into that of all of them: what survives from the subsample in the whole sample, and what
    * only the whole sample sees. Options as in [[computeMapFromPoints]].
    */
  def computeInclusionFromPoints(
    points: Array[Array[Double]],
    subsample: Array[Int],
    options: Array[String]
  ): PersistenceMapResult =
    validatePoints(points)
    validateSubsample(subsample, points.length)
    computeMapFromPoints(subsample.map(points), points, subsample, options)

  def computeInclusionFromPoints(points: Array[Array[Double]], subsample: Array[Int]): PersistenceMapResult =
    computeInclusionFromPoints(points, subsample, Array.empty[String])

  /** [[computeInclusionFromPoints]] for a full matrix of distances. */
  def computeInclusionFromDistanceMatrix(
    distances: Array[Array[Double]],
    subsample: Array[Int],
    options: Array[String]
  ): PersistenceMapResult =
    validateSquare(distances)
    validateSubsample(subsample, distances.length)
    computeMapFromDistanceMatrices(
      subsample.map(i => subsample.map(j => distances(i)(j))),
      distances,
      subsample,
      options
    )

  private def mapBetween(
    source: FiniteMetricSpace[Int],
    target: FiniteMetricSpace[Int],
    vertexMap: Array[Int],
    opts: Map[String, String]
  ): PersistenceMapResult =
    if vertexMap.length != source.size then
      throw new IllegalArgumentException(
        s"vertexMap has ${vertexMap.length} entries, and the source has ${source.size} points: one for each"
      )
    vertexMap.foreach { v =>
      if v < 0 || v >= target.size then
        throw new IllegalArgumentException(
          s"vertexMap sends a point to $v, outside the target's 0 to ${target.size - 1}"
        )
    }
    val engine = opts.getOrElse("engine", "ripser").toLowerCase match
      case "ripser"     => Persistence.Engine.Ripser
      case "cohomology" => Persistence.Engine.Cohomology
      case other        =>
        throw new IllegalArgumentException(
          s"engine=$other is not offered for a map: it reads the cycles that die with their bars, which ripser " +
            "(the default) and cohomology give"
        )
    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(2)
    val prime = opts.get("prime").map(parseIntOption("prime", _)).getOrElse(FiniteField.DefaultPrime)
    val limit = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    withThreads(opts) {
      // One value for both: the bars are cut off at the same scale, and the target keeps the bars that never exist,
      // whose representatives the map is read from.
      def diagram(space: FiniteMetricSpace[Int]) =
        Persistence(
          space,
          maxDimension = maxDimension,
          maxFiltrationValue = limit.getOrElse(target.minimumEnclosingRadius),
          characteristic = prime,
          engine = engine,
          includeZeroLength = true
        )
      val from = diagram(source)
      val to = diagram(target)
      val map = PersistenceMap.simplicial(from, to)(i => vertexMap(i))
      import from.given
      val field = summon[from.Coefficient is Field]
      def rows[A](bars: List[PersistenceBar[Double, A]]): Array[Array[Double]] =
        bars.map(b => Array(b.birth, b.death)).toArray
      new PersistenceMapResult(
        prime,
        (0 to map.maxDimension).map { k =>
          PersistenceMapResult.Degree(
            rows(map.sourceBars(k)),
            rows(map.targetBars(k)),
            map.entries(k).map((i, j, c) => Array(i.toDouble, j.toDouble, field.toDouble(c))).toArray,
            rows(map.image(k)),
            rows(map.kernel(k)),
            rows(map.cokernel(k))
          )
        }
      )
    }

  /** A result saved by `PersistenceResult.save` (or `tda4j --save-result`), with its bars, threshold, reported
    * representatives and input, so it plots like the result it was. Its boundary matrix is not saved.
    */
  def loadResult(path: String): PersistenceResult = ResultFile.read(path)

  // The witness complex in two steps: select landmarks (and read the covering radius R), then compute, e.g. with
  // maxFiltrationValue 2R as in the JavaPlex tutorials. The one-shot complex=witness path never reports R.

  def selectLandmarksFromPoints(points: Array[Array[Double]], options: Array[String]): LandmarkSelectionResult =
    validatePoints(points)
    val opts = parseOptionsWithKeys(options, landmarkSelectionKeys)
    val selection = resolveLandmarkSelection(opts, EuclideanMetricSpace(points))
    new LandmarkSelectionResult(selection.landmarks.toArray, selection.coveringRadius)

  /** Step 1 of the two-step witness complex: select landmarks (options `numLandmarks`, required, `landmarkSelector`,
    * `landmarkSeed`, and no others) and report them, 0-based, with their covering radius.
    */
  def selectLandmarksFromPoints(points: Array[Array[Double]]): LandmarkSelectionResult =
    selectLandmarksFromPoints(points, Array.empty[String])

  def selectLandmarksFromDistanceMatrix(
    distances: Array[Array[Double]],
    options: Array[String]
  ): LandmarkSelectionResult =
    validateSquare(distances)
    val opts = parseOptionsWithKeys(options, landmarkSelectionKeys)
    val selection = resolveLandmarkSelection(opts, explicitMetricSpace(distances))
    new LandmarkSelectionResult(selection.landmarks.toArray, selection.coveringRadius)

  /** As [[selectLandmarksFromPoints]], from a distance matrix. */
  def selectLandmarksFromDistanceMatrix(distances: Array[Array[Double]]): LandmarkSelectionResult =
    selectLandmarksFromDistanceMatrix(distances, Array.empty[String])

  def computeFromPointsAndLandmarks(
    points: Array[Array[Double]],
    landmarks: Array[Int],
    options: Array[String]
  ): PersistenceResult =
    validatePoints(points)
    val metricSpace = EuclideanMetricSpace(points)
    validateLandmarks(landmarks, metricSpace.size)
    val opts = parseOptionsWithKeys(options, witnessFromLandmarksKeys)
    dispatchWitnessFromLandmarks(opts, metricSpace, landmarks.toIndexedSeq).withSource(
      ResultSource(
        "computeFromPointsAndLandmarks",
        options,
        opts,
        "witness",
        ResultInput.Points(points.map(_.clone())),
        landmarks
      )
    )

  /** Step 2 of the two-step witness complex: its persistence for the given landmarks (0-based row numbers of `points`,
    * non-empty, distinct; a number equal to `points.length` is reported as a likely 1-based index). Options:
    * `witnessVariant`, `nu`, `engine`, `maxDimension`, `maxFiltrationValue`, `field`, `prime`, `epsilon`, the bar
    * options, and `complex` only as `"witness"`.
    */
  def computeFromPointsAndLandmarks(points: Array[Array[Double]], landmarks: Array[Int]): PersistenceResult =
    computeFromPointsAndLandmarks(points, landmarks, Array.empty[String])

  def computeFromDistanceMatrixAndLandmarks(
    distances: Array[Array[Double]],
    landmarks: Array[Int],
    options: Array[String]
  ): PersistenceResult =
    validateSquare(distances)
    val metricSpace = explicitMetricSpace(distances)
    validateLandmarks(landmarks, metricSpace.size)
    val opts = parseOptionsWithKeys(options, witnessFromLandmarksKeys)
    dispatchWitnessFromLandmarks(opts, metricSpace, landmarks.toIndexedSeq).withSource(
      ResultSource(
        "computeFromDistanceMatrixAndLandmarks",
        options,
        opts,
        "witness",
        ResultInput.Abstract("distance-matrix"),
        landmarks
      )
    )

  /** As [[computeFromPointsAndLandmarks]], from a distance matrix. */
  def computeFromDistanceMatrixAndLandmarks(distances: Array[Array[Double]], landmarks: Array[Int]): PersistenceResult =
    computeFromDistanceMatrixAndLandmarks(distances, landmarks, Array.empty[String])

  /** The covering radius `R = max over x of min over landmarks l of d(x, l)` of any landmark set. */
  def coveringRadiusFromPoints(points: Array[Array[Double]], landmarks: Array[Int]): Double =
    validatePoints(points)
    val metricSpace = EuclideanMetricSpace(points)
    validateLandmarks(landmarks, metricSpace.size)
    LandmarkSelector.coveringRadius(metricSpace, landmarks.toIndexedSeq)

  /** As [[coveringRadiusFromPoints]], from a distance matrix. */
  def coveringRadiusFromDistanceMatrix(distances: Array[Array[Double]], landmarks: Array[Int]): Double =
    validateSquare(distances)
    val metricSpace = explicitMetricSpace(distances)
    validateLandmarks(landmarks, metricSpace.size)
    LandmarkSelector.coveringRadius(metricSpace, landmarks.toIndexedSeq)

  /** The Euler characteristic curve of the Vietoris-Rips complex of a point cloud, one row per point, with Euclidean
    * distances: see [[EulerCurveResult]]. Options `maxSimplexDimension` (the largest simplices counted, default `2`),
    * `maxFiltrationValue` (the largest scale, default the minimum enclosing radius) and `threads`, and no others.
    */
  def eulerCurveFromPoints(points: Array[Array[Double]], options: Array[String]): EulerCurveResult =
    validatePoints(points)
    eulerCurve(EuclideanMetricSpace(points), options)

  def eulerCurveFromPoints(points: Array[Array[Double]]): EulerCurveResult =
    eulerCurveFromPoints(points, Array.empty[String])

  /** As [[eulerCurveFromPoints]], from a distance matrix. */
  def eulerCurveFromDistanceMatrix(distances: Array[Array[Double]], options: Array[String]): EulerCurveResult =
    validateSquare(distances)
    eulerCurve(explicitMetricSpace(distances), options)

  def eulerCurveFromDistanceMatrix(distances: Array[Array[Double]]): EulerCurveResult =
    eulerCurveFromDistanceMatrix(distances, Array.empty[String])

  private val eulerCurveKeys = Set("maxsimplexdimension", "maxfiltrationvalue", "threads")

  private def eulerCurve(metricSpace: FiniteMetricSpace[Int], options: Array[String]): EulerCurveResult =
    val opts = parseOptionsWithKeys(options, eulerCurveKeys)
    val maxSimplexDimension = opts.get("maxsimplexdimension").fold(2)(parseIntOption("maxSimplexDimension", _))
    val maxFiltrationValue = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    withThreads(opts) {
      new EulerCurveResult(EulerCharacteristicCurve.vietorisRips(metricSpace, maxSimplexDimension, maxFiltrationValue))
    }

  /** The persistent Laplacian of the Vietoris-Rips complex of a point cloud, on the simplices of dimension `dimension`
    * that have entered by `from`, for the complex at `to` (`from <= to`; the filtration value is the scale, the larger
    * of the distances in a simplex): see [[PersistentLaplacianResult]] and `PersistentLaplacian`.
    */
  def persistentLaplacianFromPoints(
    points: Array[Array[Double]],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    validatePoints(points)
    persistentLaplacian(EuclideanMetricSpace(points), dimension, from, to)

  /** [[persistentLaplacianFromPoints]] for a finite metric space given as its full matrix of distances. */
  def persistentLaplacianFromDistanceMatrix(
    distances: Array[Array[Double]],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    validateSquare(distances)
    persistentLaplacian(explicitMetricSpace(distances), dimension, from, to)

  private def persistentLaplacian(
    metricSpace: FiniteMetricSpace[Int],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    require(dimension >= 0, s"persistentLaplacian: dimension must be 0 or more, got $dimension")
    // The complex needs no simplex that enters after `to`.
    val complex = VietorisRips(metricSpace, maxDimension = dimension, maxFiltrationValue = to)
    new PersistentLaplacianResult(PersistentLaplacian(complex, dimension, from, to), from, to)

  /** The persistent Laplacian of a simplicial map between two Vietoris-Rips complexes: `vertexMap(i)` is the point of
    * `targetPoints` that the point `i` of `sourcePoints` goes to. The simplices are those of dimension `dimension` of
    * the target at `to` that the map hits, from the source at `from`; the kernel has the dimension of the rank of the
    * map on homology. The map has to be simplicial (it sends every simplex of the source at `from` to a simplex of the
    * target at `to`: for the identity on a point cloud, `from <= to`), else this says which simplex has no image. See
    * `PersistentLaplacian.ofMap`.
    */
  def persistentLaplacianOfMapFromPoints(
    sourcePoints: Array[Array[Double]],
    targetPoints: Array[Array[Double]],
    vertexMap: Array[Int],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    validatePoints(sourcePoints)
    validatePoints(targetPoints)
    persistentLaplacianOfMap(
      EuclideanMetricSpace(sourcePoints),
      EuclideanMetricSpace(targetPoints),
      vertexMap,
      dimension,
      from,
      to
    )

  /** [[persistentLaplacianOfMapFromPoints]] for two finite metric spaces given as their full matrices of distances. */
  def persistentLaplacianOfMapFromDistanceMatrices(
    sourceDistances: Array[Array[Double]],
    targetDistances: Array[Array[Double]],
    vertexMap: Array[Int],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    validateSquare(sourceDistances)
    validateSquare(targetDistances)
    persistentLaplacianOfMap(
      explicitMetricSpace(sourceDistances),
      explicitMetricSpace(targetDistances),
      vertexMap,
      dimension,
      from,
      to
    )

  private def persistentLaplacianOfMap(
    source: FiniteMetricSpace[Int],
    target: FiniteMetricSpace[Int],
    vertexMap: Array[Int],
    dimension: Int,
    from: Double,
    to: Double
  ): PersistentLaplacianResult =
    require(dimension >= 0, s"persistentLaplacianOfMap: dimension must be 0 or more, got $dimension")
    require(
      vertexMap.length == source.size,
      s"persistentLaplacianOfMap: vertexMap has ${vertexMap.length} entries but the source has ${source.size} points; " +
        "give the index of the target point that each source point goes to"
    )
    vertexMap.zipWithIndex.foreach((image, vertex) =>
      require(
        image >= 0 && image < target.size,
        s"persistentLaplacianOfMap: vertexMap sends point $vertex to $image, but the target has the points 0 to ${target.size - 1}"
      )
    )
    val sourceComplex = VietorisRips(source, maxDimension = dimension, maxFiltrationValue = from)
    val targetComplex = VietorisRips(target, maxDimension = dimension, maxFiltrationValue = to)
    new PersistentLaplacianResult(
      PersistentLaplacian.ofMap(sourceComplex, from, targetComplex, to, dimension)(vertexMap(_)),
      from,
      to
    )

  private val zigzagStepKeys = Set("maxdimension", "prime")
  private val zigzagComplexKeys = Set("maxdimension", "prime", "link")

  /** The zigzag persistent homology of a sequence of complexes given by steps from the complex `initial` (simplices as
    * arrays of vertex numbers): step `k` adds the simplex `simplices(k)` if `additions(k)` is true and removes it
    * otherwise. A simplex is added after its facets and removed before the simplices it is a facet of. Options
    * `maxDimension` (the top degree of the bars, default `2`) and `prime` (default 17), and no others. See
    * [[ZigzagResult]] and `ZigzagPersistence`.
    */
  def zigzagFromSteps(
    initial: Array[Array[Int]],
    simplices: Array[Array[Int]],
    additions: Array[Boolean],
    options: Array[String]
  ): ZigzagResult =
    require(
      simplices.length == additions.length,
      s"zigzagFromSteps: ${simplices.length} simplices but ${additions.length} additions"
    )
    val opts = parseOptionsWithKeys(options, zigzagStepKeys)
    val steps = simplices.zip(additions).toSeq.map { (vertices, add) =>
      if add then ZigzagStep.Add(simplexOf(vertices)) else ZigzagStep.Remove(simplexOf(vertices))
    }
    zigzagResult(
      ZigzagPersistence(
        steps,
        initial = initial.toSeq.map(simplexOf),
        maxDimension = opts.get("maxdimension").fold(2)(parseIntOption("maxDimension", _)),
        characteristic = opts.get("prime").fold(FiniteField.DefaultPrime)(parseIntOption("prime", _))
      )
    )

  def zigzagFromSteps(
    initial: Array[Array[Int]],
    simplices: Array[Array[Int]],
    additions: Array[Boolean]
  ): ZigzagResult = zigzagFromSteps(initial, simplices, additions, Array.empty[String])

  /** The zigzag persistent homology of a list of complexes (each an array of simplices, as arrays of vertex numbers),
    * each included in the next or the next in it, or joined through the union (option `link` `union`) or the
    * intersection (`intersection`) of two consecutive complexes, which then takes a position of its own. Options
    * `maxDimension`, `prime` and `link` (`none`, the default, `union` or `intersection`), and no others.
    */
  def zigzagFromComplexes(complexes: Array[Array[Array[Int]]], options: Array[String]): ZigzagResult =
    val opts = parseOptionsWithKeys(options, zigzagComplexKeys)
    val link = opts.get("link").map(_.toLowerCase) match
      case None | Some("none")  => ZigzagPersistence.Link.None
      case Some("union")        => ZigzagPersistence.Link.Union
      case Some("intersection") => ZigzagPersistence.Link.Intersection
      case Some(other)          =>
        throw new IllegalArgumentException(
          s"option 'link' must be 'none', 'union' or 'intersection', got '$other'"
        )
    zigzagResult(
      ZigzagPersistence.ofComplexes(
        complexes.toSeq.map(_.toSeq.map(simplexOf)),
        link = link,
        maxDimension = opts.get("maxdimension").fold(2)(parseIntOption("maxDimension", _)),
        characteristic = opts.get("prime").fold(FiniteField.DefaultPrime)(parseIntOption("prime", _))
      )
    )

  def zigzagFromComplexes(complexes: Array[Array[Array[Int]]]): ZigzagResult =
    zigzagFromComplexes(complexes, Array.empty[String])

  private def simplexOf(vertices: Array[Int]): Simplex[Int] =
    require(vertices.nonEmpty, "a simplex needs at least one vertex")
    Simplex.from(vertices.toList)

  private def zigzagResult(diagram: PersistenceDiagram[Simplex[Int]]): ZigzagResult =
    import diagram.given
    val field = summon[diagram.Coefficient is Field]
    val bars = diagram.bars
    new ZigzagResult(
      bars.map(b => Array(b.dim.toDouble, b.birth, b.death)).toArray,
      bars.map { bar =>
        val terms = bar.representative.terms
        (terms.map((cell, _) => cell.toList.toArray).toArray, terms.map((_, k) => field.toDouble(k)).toArray)
      }.toArray,
      diagram.lastFiltrationValue.toInt
    )

  private val morseKeys = Set("maxdimension", "maxfiltrationvalue", "strategy", "prime", "threads")

  /** The discrete Morse reduction of the Vietoris-Rips complex of a point cloud: see [[MorseReductionResult]] and
    * `DiscreteMorse`. Options `maxDimension` (the top degree of the bars, default `2`), `maxFiltrationValue`,
    * `strategy` (`reduction`, the default, or `coreduction`), `prime` (the default is 17) and `threads`, and no others.
    */
  def morseReductionFromPoints(points: Array[Array[Double]], options: Array[String]): MorseReductionResult =
    validatePoints(points)
    morseReduction(EuclideanMetricSpace(points), options)

  def morseReductionFromPoints(points: Array[Array[Double]]): MorseReductionResult =
    morseReductionFromPoints(points, Array.empty[String])

  /** [[morseReductionFromPoints]] for a finite metric space given as its full matrix of distances. */
  def morseReductionFromDistanceMatrix(distances: Array[Array[Double]], options: Array[String]): MorseReductionResult =
    validateSquare(distances)
    morseReduction(explicitMetricSpace(distances), options)

  def morseReductionFromDistanceMatrix(distances: Array[Array[Double]]): MorseReductionResult =
    morseReductionFromDistanceMatrix(distances, Array.empty[String])

  private def morseReduction(metricSpace: FiniteMetricSpace[Int], options: Array[String]): MorseReductionResult =
    val opts = parseOptionsWithKeys(options, morseKeys)
    val maxDimension = opts.get("maxdimension").fold(2)(parseIntOption("maxDimension", _))
    require(maxDimension >= 0, s"option 'maxDimension' must be 0 or more, got '$maxDimension'")
    val strategy = opts.get("strategy").map(_.toLowerCase) match
      case None | Some("reduction") => DiscreteMorse.Strategy.Reduction
      case Some("coreduction")      => DiscreteMorse.Strategy.Coreduction
      case Some(other)              =>
        throw new IllegalArgumentException(s"option 'strategy' must be 'reduction' or 'coreduction', got '$other'")
    val prime = opts.get("prime").fold(FiniteField.DefaultPrime)(parseIntOption("prime", _))
    withThreads(opts) {
      val complex = VietorisRips(
        metricSpace,
        maxDimension = maxDimension,
        maxFiltrationValue = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
      )
      val morse = DiscreteMorse(complex, strategy)
      val cells = complex.iterator.toVector
      val top = cells.map(_.dim).max
      val bars = Persistence(morse.stream, maxDimension = maxDimension, characteristic = prime).bars
      new MorseReductionResult(
        Array.tabulate(top + 1)(k => cells.count(_.dim == k)),
        Array.tabulate(top + 1)(morse.criticalCount),
        morse.pairs.size,
        morse.critical.map(_.toList.toArray).toArray,
        bars.map(b => Array(b.dim.toDouble, b.birth, b.death)).toArray
      )
    }

  private val bootstrapBandKeys =
    Set("dimension", "rounds", "alpha", "seed", "subsamplesize", "prime", "maxfiltrationvalue", "threads")

  /** The resampling confidence band of the degree-`dimension` bars of a point cloud: see [[BootstrapBandResult]] and
    * `BootstrapBand`. Options `dimension` (default `1`), `rounds` (default `100`), `alpha` (default `0.05`), `seed`
    * (default `0`), `subsampleSize` (resample that many points without replacement; by default the points are drawn
    * with replacement), `prime`, `maxFiltrationValue` and `threads`, and no others.
    */
  def bootstrapBand(points: Array[Array[Double]], options: Array[String]): BootstrapBandResult =
    validatePoints(points)
    val opts = parseOptionsWithKeys(options, bootstrapBandKeys)
    val resampling = opts.get("subsamplesize") match
      case Some(raw) => BootstrapBand.Resampling.Subsample(parseIntOption("subsampleSize", raw))
      case None      => BootstrapBand.Resampling.Bootstrap
    withThreads(opts) {
      new BootstrapBandResult(
        BootstrapBand(
          PointCloud(points),
          dimension = opts.get("dimension").fold(1)(parseIntOption("dimension", _)),
          rounds = opts.get("rounds").fold(100)(parseIntOption("rounds", _)),
          alpha = opts.get("alpha").fold(0.05)(parseDoubleOption("alpha", _)),
          resampling = resampling,
          seed = opts.get("seed").fold(0L)(raw => parseIntOption("seed", raw).toLong),
          maxFiltrationValue = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _)),
          characteristic = opts.get("prime").fold(FiniteField.DefaultPrime)(parseIntOption("prime", _))
        )
      )
    }

  def bootstrapBand(points: Array[Array[Double]]): BootstrapBandResult =
    bootstrapBand(points, Array.empty[String])

  /** The ToMATo cluster (`0` for the cluster of the highest peak, numbered by decreasing peak height) of every point:
    * see `ToMATo.cluster`. `k` nearest neighbours define the graph and the density, `tau` is the depth below which two
    * peaks merge.
    */
  def tomatoClusters(points: Array[Array[Double]], k: Int, tau: Double): Array[Int] =
    validatePoints(points)
    ToMATo.cluster(PointCloud(points), k, tau).labels.toArray

  /** The valleys between the peaks of the ToMATo density of a point cloud: one row `(birth, death)` per bar, `death`
    * `Inf` for the highest peak of each component. Its persistence is the depth of the valley: pick `tau` in a gap.
    */
  def tomatoDiagram(points: Array[Array[Double]], k: Int): Array[Array[Double]] =
    validatePoints(points)
    val cloud = PointCloud(points)
    ToMATo
      .diagram(ToMATo.density(cloud, k), ToMATo.neighbourGraph(cloud, k))
      .map(b => Array(b.birth, b.death))
      .toArray

  /** The sliding-window (Takens) embedding of a time series: one point for every `stride`-th start `t`, the window
    * `(x_t, x_{t+delay}, ..., x_{t+(dimension-1) delay})`. See `TakensEmbedding`.
    */
  def takensEmbedding(series: Array[Double], dimension: Int, delay: Int, stride: Int): Array[Array[Double]] =
    TakensEmbedding(series.toSeq, dimension, delay, stride).points

  def takensEmbedding(series: Array[Double], dimension: Int, delay: Int): Array[Array[Double]] =
    takensEmbedding(series, dimension, delay, 1)

  /** The same for a series of vectors, one row per time step: a point is the `dimension` rows of a window, one after
    * the other.
    */
  def takensEmbeddingOfVectors(
    series: Array[Array[Double]],
    dimension: Int,
    delay: Int,
    stride: Int
  ): Array[Array[Double]] =
    TakensEmbedding.multivariate(series.map(_.toSeq).toSeq, dimension, delay, stride).points

  def takensEmbeddingOfVectors(series: Array[Array[Double]], dimension: Int, delay: Int): Array[Array[Double]] =
    takensEmbeddingOfVectors(series, dimension, delay, 1)

  /** The first lag in `1 to maxLag` at which the autocorrelation of the series is zero or negative: a first guess for
    * the `delay` of [[takensEmbedding]] (a quarter of the period for a sinusoid).
    */
  def delayByAutocorrelation(series: Array[Double], maxLag: Int): Int =
    TakensEmbedding.delayByAutocorrelation(series.toSeq, maxLag)

  // Bars as rows (dimension, birth, death), `Inf` for a bar that never dies: what `PersistenceResult.bars` returns.
  private def barsOf(name: String, rows: Array[Array[Double]]): List[PersistenceBar[Double, Nothing]] =
    rows.toList.zipWithIndex.map { (row, i) =>
      require(
        row.length == 3 && row(0) == math.rint(row(0)) && row(0) >= 0 && !row(1).isNaN && !row(2).isNaN,
        s"$name: row $i must be (dimension, birth, death) with a whole dimension from 0, got ${row.mkString("(", ", ", ")")}"
      )
      if row(2).isPosInfinity then PersistenceBar[Double](row(0).toInt, row(1))
      else PersistenceBar[Double](row(0).toInt, row(1), row(2))
    }

  private def rowsOf(bars: Seq[PersistenceBar[Double, ?]]): Array[Array[Double]] =
    bars.map(b => Array(b.dim.toDouble, b.birth, b.death)).toArray

  /** The barcode of the homology of the product of two filtered complexes from the barcodes of the two factors (rows
    * `(dimension, birth, death)`, as `PersistenceResult.bars` returns them, every dimension of each): a cell of the
    * product enters at the larger (`filtration` = `max`, the default) or the sum (`sum`) of the values of its two
    * factors. Right in the dimensions below the highest dimension both barcodes were computed to. See
    * `Barcode.kunneth`.
    */
  def productBars(first: Array[Array[Double]], second: Array[Array[Double]], filtration: String): Array[Array[Double]] =
    val combine = filtration.toLowerCase match
      case "max" => ProductComplex.Combine.Max
      case "sum" => ProductComplex.Combine.Sum
      case other => throw new IllegalArgumentException(s"filtration must be max or sum, got '$other'")
    rowsOf(Barcode.kunneth(barsOf("productBars", first), barsOf("productBars", second), combine))

  def productBars(first: Array[Array[Double]], second: Array[Array[Double]]): Array[Array[Double]] =
    productBars(first, second, "max")

  /** The internal Hom of two barcodes (rows `(dimension, birth, death)`): the module of maps from the first to the
    * second shifted by `t`, its bars in dimension `q - p` for a bar of dimension `p` and one of dimension `q`. See
    * `Barcode.hom`.
    */
  def homBars(first: Array[Array[Double]], second: Array[Array[Double]]): Array[Array[Double]] =
    rowsOf(Barcode.hom(barsOf("homBars", first), barsOf("homBars", second)))

  /** The dimension of the space of maps of persistence modules, degree by degree, between two barcodes. */
  def homDimension(first: Array[Array[Double]], second: Array[Array[Double]]): Int =
    Barcode.homDimension(barsOf("homDimension", first), barsOf("homDimension", second))

  /** The dual of a barcode: the row `(dimension, birth, death)` of `[b, d)` is `(dimension, -d, -b)`, the interval
    * `(-d, -b]` of the persistence module `t -> (M_{-t})*`. `-Inf` as the first end for a bar that never dies. See
    * `Barcode.dual`.
    */
  def dualBars(bars: Array[Array[Double]]): Array[Array[Double]] =
    rowsOf(Barcode.dual(barsOf("dualBars", bars)))

  /** The loops of the point cloud's Vietoris-Rips complex: one row `(birth, death)` per persistent H¹ class, most
    * persistent first. Row `i` is `cocycleIndex = i` of [[circularCoordinates]]; pick `r` between its birth and death.
    */
  def h1Bars(points: Array[Array[Double]]): Array[Array[Double]] = h1Bars(points, 0)

  /** [[h1Bars]] for Perea's sparse coordinates over `numLandmarks` maxmin landmarks (`0`: every point): the loops of
    * the nerve of the balls around the landmarks, numbered as [[circularCoordinates]] and [[toroidalCoordinates]] with
    * the same `numLandmarks` take them; a scale is then a ball's radius.
    */
  def h1Bars(points: Array[Array[Double]], numLandmarks: Int): Array[Array[Double]] =
    validatePoints(points)
    require(numLandmarks >= 0, s"numLandmarks must be 0 (every point) or positive, got $numLandmarks")
    CircularCoordinates
      .h1Bars(EuclideanMetricSpace(points), numLandmarks = numLandmarks)
      .map((b, d) => Array(b, d))
      .toArray

  /** [[h1Bars]] for the loops of another complex: `complex` is `"vr"` (the default of the shorter forms), `"cech"` or
    * `"alpha"`, as `persistence` takes it. The loops of `"cech"` and `"alpha"` are those of the diagram of that complex
    * over the field with 47 elements, at a ball's radius, numbered as [[circularCoordinates]] and
    * [[toroidalCoordinates]] with the same `complex` take them; they have no sparse form, so `numLandmarks` must be
    * `0`.
    */
  def h1Bars(points: Array[Array[Double]], numLandmarks: Int, complex: String): Array[Array[Double]] =
    h1Bars(points, numLandmarks, complex, 47)

  /** [[h1Bars]] of `complex` over the field with `prime` elements (an odd prime): the one [[circularCoordinates]] and
    * [[toroidalCoordinates]] are given for the same loops. Vietoris-Rips loops do not depend on it.
    */
  def h1Bars(points: Array[Array[Double]], numLandmarks: Int, complex: String, prime: Int): Array[Array[Double]] =
    coordinatesComplex(complex, numLandmarks, "h1Bars") match
      case None         => h1Bars(points, numLandmarks)
      case Some(chosen) =>
        validatePoints(points)
        CircularCoordinates
          .h1Bars(coordinatesDiagram(points, chosen, prime))
          .map((b, d) => Array(b, d))
          .toArray

  def circularCoordinates(points: Array[Array[Double]], r: Double): CircularCoordinatesResult =
    circularCoordinates(points, r, 0, 47)

  /** Circular coordinates for loop `cocycleIndex` of [[h1Bars]] at scale `r`, over the field with `prime` elements (an
    * odd prime; default 47): see `CircularCoordinates.compute`. Throws `NoIntegerCocycleException` if the class has no
    * integer lift at `prime` (retry with a larger prime), `IllegalArgumentException` for an invalid argument.
    */
  def circularCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndex: Int,
    prime: Int
  ): CircularCoordinatesResult = circularCoordinates(points, r, cocycleIndex, prime, 0)

  /** [[circularCoordinates]] with `numLandmarks` (`0`: every point, the default): Perea's sparse coordinates over that
    * many maxmin landmarks, for many points. Loops and scales are those of `h1Bars(points, numLandmarks)`; a point no
    * landmark ball of the loop holds at `r` gets `NaN`.
    */
  def circularCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndex: Int,
    prime: Int,
    numLandmarks: Int
  ): CircularCoordinatesResult =
    validatePoints(points)
    require(numLandmarks >= 0, s"numLandmarks must be 0 (every point) or positive, got $numLandmarks")
    circularResult(
      points,
      CircularCoordinates.compute(EuclideanMetricSpace(points), r, cocycleIndex, prime, numLandmarks = numLandmarks)
    )

  /** [[circularCoordinates]] of the loop `cocycleIndex` of [[h1Bars]] of `complex` (`"vr"`, `"cech"` or `"alpha"`, with
    * the same `prime`): the coordinates of the complex that the loop lives in, `CircularCoordinates(diagram, ...)`.
    * `numLandmarks` must be `0` for `"cech"` and `"alpha"`.
    */
  def circularCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndex: Int,
    prime: Int,
    numLandmarks: Int,
    complex: String
  ): CircularCoordinatesResult =
    coordinatesComplex(complex, numLandmarks, "circularCoordinates") match
      case None         => circularCoordinates(points, r, cocycleIndex, prime, numLandmarks)
      case Some(chosen) =>
        validatePoints(points)
        val diagram = coordinatesDiagram(points, chosen, prime)
        circularResult(points, CircularCoordinates(diagram, points, bar = cocycleIndex, r = r, complex = chosen))

  private def circularResult(points: Array[Array[Double]], result: CircularCoordinates.Result) =
    val thetaArray = Array.fill(points.length)(Double.NaN)
    result.theta.foreach((i, t) => thetaArray(i) = t)
    new CircularCoordinatesResult(points.map(_.clone()), thetaArray, result.birth, result.death, result.r, result.prime)

  // The complex a coordinates call works in, `None` for the Vietoris-Rips route over a metric space (every point, or
  // landmarks); a diagram of the chosen complex is what the other two read.
  private def coordinatesComplex(raw: String, numLandmarks: Int, method: String): Option[PointCloudComplex] =
    require(numLandmarks >= 0, s"numLandmarks must be 0 (every point) or positive, got $numLandmarks")
    ComplexKind.parse(raw) match
      case ComplexKind.VR                                => None
      case kind @ (ComplexKind.Cech | ComplexKind.Alpha) =>
        require(
          numLandmarks == 0,
          s"$method: complex='$raw' has no sparse form over landmarks; use numLandmarks=0 or complex='vr'"
        )
        Some(if kind == ComplexKind.Cech then Cech else AlphaShapes)
      case _ =>
        throw new IllegalArgumentException(
          s"$method: circular coordinates take complex='vr', 'cech' or 'alpha', got '$raw'"
        )

  // Degrees 0 and 1 with cocycles over `prime`: what `CircularCoordinates(diagram, ...)` reads its classes from.
  private def coordinatesDiagram(points: Array[Array[Double]], complex: PointCloudComplex, prime: Int) =
    Persistence(
      points,
      maxDimension = 1,
      complex = complex,
      characteristic = prime,
      representatives = Representatives.Cocycles
    )

  def toroidalCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndices: Array[Int]
  ): ToroidalCoordinatesResult =
    toroidalCoordinates(points, r, cocycleIndices, 47, true)

  /** Toroidal coordinates for several loops of [[h1Bars]] alive together at `r`: see
    * `CircularCoordinates.computeToroidal`. `reduce` (default `true`) applies the lattice reduction.
    */
  def toroidalCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndices: Array[Int],
    prime: Int,
    reduce: Boolean
  ): ToroidalCoordinatesResult = toroidalCoordinates(points, r, cocycleIndices, prime, reduce, 0)

  /** [[toroidalCoordinates]] with `numLandmarks` (`0`: every point): Perea's sparse coordinates over that many maxmin
    * landmarks, as in [[circularCoordinates]].
    */
  def toroidalCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndices: Array[Int],
    prime: Int,
    reduce: Boolean,
    numLandmarks: Int
  ): ToroidalCoordinatesResult =
    validatePoints(points)
    require(numLandmarks >= 0, s"numLandmarks must be 0 (every point) or positive, got $numLandmarks")
    toroidalResult(
      points,
      CircularCoordinates.computeToroidal(
        EuclideanMetricSpace(points),
        r,
        cocycleIndices.toIndexedSeq,
        prime,
        reduce,
        numLandmarks = numLandmarks
      )
    )

  /** [[toroidalCoordinates]] of the loops `cocycleIndices` of [[h1Bars]] of `complex` (`"vr"`, `"cech"` or `"alpha"`),
    * as [[circularCoordinates]] takes it: `CircularCoordinates.toroidal(diagram, ...)` for the other two complexes.
    */
  def toroidalCoordinates(
    points: Array[Array[Double]],
    r: Double,
    cocycleIndices: Array[Int],
    prime: Int,
    reduce: Boolean,
    numLandmarks: Int,
    complex: String
  ): ToroidalCoordinatesResult =
    coordinatesComplex(complex, numLandmarks, "toroidalCoordinates") match
      case None         => toroidalCoordinates(points, r, cocycleIndices, prime, reduce, numLandmarks)
      case Some(chosen) =>
        validatePoints(points)
        val diagram = coordinatesDiagram(points, chosen, prime)
        toroidalResult(
          points,
          CircularCoordinates.toroidal(
            diagram,
            points,
            bars = cocycleIndices.toIndexedSeq,
            r = r,
            complex = chosen,
            reduce = reduce
          )
        )

  private def toroidalResult(points: Array[Array[Double]], result: CircularCoordinates.ToroidalResult) =
    val thetaArrays = result.theta.map { thetaMap =>
      val arr = Array.fill(points.length)(Double.NaN)
      thetaMap.foreach((i, t) => arr(i) = t)
      arr
    }.toArray
    new ToroidalCoordinatesResult(
      thetaArrays,
      result.cocycleIndices.toArray,
      result.basisChange,
      result.originalGram,
      result.reducedGram,
      result.r,
      result.prime
    )

  def computeFromCubicalImage(shape: Array[Int], flatValues: Array[Double]): PersistenceResult =
    computeFromCubicalImage(shape, flatValues, Array.empty[String])

  /** Persistence of an image or voxel grid of any dimension: the values in row-major order (last axis fastest) and the
    * size along each axis. Options: `engine` (`fast-cubical`, the default for two dimensions and up; `cohomology`, the
    * default for one dimension and for `representativeType` `cocycles`; `naive`, `chunks`), `maxDimension` (default:
    * the grid's dimension), `sublevel` (`false` for superlevel sets, whose filtration values are negated intensities),
    * `representativeType`, `field`, `prime`, `epsilon`, and the bar options. A pixel of value `NaN` is masked (missing
    * data): it is not in the complex, whatever `sublevel` is. `Inf` and `-Inf` are ordinary values: with `sublevel`
    * `true`, `Inf` enters after every finite value and `-Inf` before them; with `sublevel` `false`, the reverse. Option
    * `nanMask` `false` turns masks off: a NaN pixel is then an error, naming the pixel.
    */
  def computeFromCubicalImage(
    shape: Array[Int],
    flatValues: Array[Double],
    options: Array[String]
  ): PersistenceResult =
    validateShape(shape, flatValues)
    val opts = parseOptions(options)
    val sublevel = opts.get("sublevel").forall(v => parseBooleanOption("sublevel", v))
    val nanMask = opts.get("nanmask").forall(v => parseBooleanOption("nanMask", v))
    val stream = CubicalImage.fromFlatArray(shape.toIndexedSeq, flatValues.toIndexedSeq, sublevel, nanMask = nanMask)
    // The range is the same under sublevel=false (values are negated, not rescaled).
    dispatchCubical(opts, stream, valueRange(flatValues.iterator)).withSource(
      ResultSource(
        "computeFromCubicalImage",
        options,
        opts,
        "cubical",
        ResultInput.Image(shape.clone(), flatValues.clone())
      )
    )

  def computeFromImage(pixels: Array[Array[Double]]): PersistenceResult =
    computeFromImage(pixels, Array.empty[String])

  /** [[computeFromCubicalImage]] for a 2-D image given as a matrix, `pixels(row)(column)`. */
  def computeFromImage(pixels: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validatePoints(pixels) // reuses the existing "non-empty, rectangular" check -- the same shape requirement
    val cols = pixels(0).length
    computeFromCubicalImage(Array(pixels.length, cols), pixels.flatten, options)

  // ---------------------------------------------------------------------------------------------------------------
  // option parsing
  // ---------------------------------------------------------------------------------------------------------------

  private val harmonicBarcodeKeys = Set(
    "maxdimension",
    "maxfiltrationvalue",
    "field",
    "epsilon",
    "includezerolength",
    "minpersistence",
    "minpersistencefraction",
    "threads",
    "orthogonalization"
  )
  // A bar of zero length has no Basu-Cox chain: the chain belongs to a class of the persistence module, which a bar that
  // begins and ends at one value is not.
  // The Basu-Cox representatives also come as cocycles; the harmonic chain barcode is a barcode of cycles only.
  private val harmonicRepresentativeKeys = harmonicBarcodeKeys - "includezerolength" + "representativetype"

  /** The harmonic chain barcode (Hou, Parsa and Wang) of the Vietoris-Rips complex of a point cloud: each bar is a
    * harmonic cycle, orthogonal to all boundaries, that stays harmonic for the bar's whole life, and `cycleVertices`
    * and `cycleCoefficients` of the bar are that chain. Harmonic means an inner product, so the field is the real
    * numbers (`field` `R`, the default, with the tolerance `epsilon`) or the exact rationals (`Q`); `Z` is an error.
    * Options `maxDimension` (the top degree of the bars, default `2`), `maxFiltrationValue`, `field`, `epsilon`,
    * `includeZeroLength`, `minPersistence`, `minPersistenceFraction` and `threads`, and no others. See
    * `HarmonicChainBarcode`.
    */
  def harmonicChainBarcodeFromPoints(points: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validatePoints(points)
    harmonic(EuclideanMetricSpace(points), options, representatives = false)

  def harmonicChainBarcodeFromPoints(points: Array[Array[Double]]): PersistenceResult =
    harmonicChainBarcodeFromPoints(points, Array.empty[String])

  /** [[harmonicChainBarcodeFromPoints]] for a finite metric space given as its full matrix of distances. */
  def harmonicChainBarcodeFromDistanceMatrix(
    distances: Array[Array[Double]],
    options: Array[String]
  ): PersistenceResult =
    validateSquare(distances)
    harmonic(explicitMetricSpace(distances), options, representatives = false)

  def harmonicChainBarcodeFromDistanceMatrix(distances: Array[Array[Double]]): PersistenceResult =
    harmonicChainBarcodeFromDistanceMatrix(distances, Array.empty[String])

  /** The ordinary barcode of the Vietoris-Rips complex of a point cloud with the Basu-Cox harmonic representatives: the
    * chain of a bar is the harmonic cycle at its birth value, picked out by the persistence module alone (so it does
    * not depend on how cells of equal value are ordered). The same options as [[harmonicChainBarcodeFromPoints]] except
    * `includeZeroLength`, which a Basu-Cox chain does not exist for, and with `representativeType` (`cycles`, the
    * default, or `cocycles`: the harmonic cocycle of the bar, at the last value of its life). See
    * `HarmonicRepresentatives`.
    */
  def harmonicRepresentativesFromPoints(points: Array[Array[Double]], options: Array[String]): PersistenceResult =
    validatePoints(points)
    harmonic(EuclideanMetricSpace(points), options, representatives = true)

  def harmonicRepresentativesFromPoints(points: Array[Array[Double]]): PersistenceResult =
    harmonicRepresentativesFromPoints(points, Array.empty[String])

  /** [[harmonicRepresentativesFromPoints]] for a finite metric space given as its full matrix of distances. */
  def harmonicRepresentativesFromDistanceMatrix(
    distances: Array[Array[Double]],
    options: Array[String]
  ): PersistenceResult =
    validateSquare(distances)
    harmonic(explicitMetricSpace(distances), options, representatives = true)

  def harmonicRepresentativesFromDistanceMatrix(distances: Array[Array[Double]]): PersistenceResult =
    harmonicRepresentativesFromDistanceMatrix(distances, Array.empty[String])

  private def harmonic(
    metricSpace: FiniteMetricSpace[Int],
    options: Array[String],
    representatives: Boolean
  ): PersistenceResult =
    val opts =
      parseOptionsWithKeys(options, if representatives then harmonicRepresentativeKeys else harmonicBarcodeKeys)
    val maxDimension = opts.get("maxdimension").fold(2)(parseIntOption("maxDimension", _))
    require(maxDimension >= 0, s"option 'maxDimension' must be 0 or more, got '$maxDimension'")
    val maxFiltrationValue = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    val coefficients = CoefficientKind.parse(opts.getOrElse("field", "r")) match
      case CoefficientKind.R => Coefficients(0, opts.get("epsilon").fold(1e-9)(parseDoubleOption("epsilon", _)))
      case CoefficientKind.Q =>
        if opts.contains("epsilon") then
          throw new IllegalArgumentException("option 'epsilon' is the tolerance of field=R: field=Q is exact")
        Coefficients.Rationals
      case CoefficientKind.Z =>
        throw new IllegalArgumentException(
          "harmonic chains need an inner product on the chains, so option 'field' must be 'R' (the default) or 'Q', " +
            "not 'Z'"
        )
    val kind = opts.get("representativetype").map(_.toLowerCase) match
      case None | Some("cycles") => Representatives.Cycles
      case Some("cocycles")      => Representatives.Cocycles
      case Some(other)           =>
        throw new IllegalArgumentException(s"option 'representativeType' must be cycles or cocycles, got '$other'")
    val orthogonalization = opts.get("orthogonalization").map(_.toLowerCase) match
      case None | Some("gram-schmidt") | Some("gramschmidt") => HarmonicChainBarcode.Orthogonalization.GramSchmidt
      case Some("laplacian-solve") | Some("laplaciansolve")  => HarmonicChainBarcode.Orthogonalization.LaplacianSolve
      case Some(other)                                       =>
        throw new IllegalArgumentException(
          s"option 'orthogonalization' must be gram-schmidt or laplacian-solve, got '$other'"
        )
    val threshold = parseThresholdSpec(opts)
    withThreads(opts) {
      val complex = VietorisRips(metricSpace, maxDimension = maxDimension, maxFiltrationValue = maxFiltrationValue)
      val diagram =
        if representatives then HarmonicRepresentatives(complex, maxDimension, coefficients, kind, orthogonalization)
        else HarmonicChainBarcode(complex, maxDimension, coefficients, wantsZeroLength(opts), orthogonalization)
      import diagram.given
      val toDouble: diagram.Coefficient => Double = summon[diagram.Coefficient is Field].toDouble(_)
      val cellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
      threshold(
        fromBars[Simplex[Int], diagram.Coefficient](
          diagram.bars,
          cellVertices,
          toDouble,
          maxDimension,
          () =>
            buildBoundaryMatrix[Simplex[Int], diagram.Coefficient](
              complex.iterator.toIndexedSeq,
              cellVertices,
              toDouble,
              complex.filtrationValue
            )
        ),
        metricSpace.minimumEnclosingRadius
      )
    }

  private val recognizedKeys = Set(
    "complex",
    "engine",
    "representativetype",
    "alphabackend",
    "maxdimension",
    "maxfiltrationvalue",
    "field",
    "prime",
    "epsilon",
    "sublevel",
    "nanmask",
    "numlandmarks",
    "witnessvariant",
    "landmarkselector",
    "landmarkseed",
    "nu",
    "dtmk",
    "dtmq",
    "dtmp",
    "sparseepsilon",
    "edgecollapse",
    "edgeties",
    "blockorder",
    "requirevalidtriangulation",
    "minpersistence",
    "minpersistencefraction",
    "includezerolength",
    "threads"
  )

  /** Option `edgeTies` (the order of equal-length edges, `Persistence`'s parameter of that name), parsed: its error
    * names the accepted values.
    */
  private def parseEdgeTies(opts: Map[String, String]): Option[ParallelPackedCohomology.EdgeTies] =
    opts.get("edgeties").map { raw =>
      try ParallelPackedCohomology.EdgeTies.parse(raw.toLowerCase)
      catch
        case e: IllegalArgumentException =>
          throw new IllegalArgumentException(s"option 'edgeTies': ${e.getMessage}")
    }

  /** Option `blockOrder` (which of two simplices filed under one edge is older, `Persistence`'s parameter of that
    * name), parsed: its error names the accepted values.
    */
  private def parseBlockOrder(opts: Map[String, String]): Option[ParallelPackedCohomology.BlockOrder] =
    opts.get("blockorder").map { raw =>
      try ParallelPackedCohomology.BlockOrder.parse(raw.toLowerCase)
      catch
        case e: IllegalArgumentException =>
          throw new IllegalArgumentException(s"option 'blockOrder': ${e.getMessage}")
    }

  /** The edges of `metricSpace` within the threshold the Ripser engine would use, ranked in the `ties` order: the
    * engine run on this reads edge ranks in place of lengths, and its bars come back in lengths through [[inLengths]].
    */
  private def edgeRanked(
    metricSpace: FiniteMetricSpace[Int],
    maxFiltrationValue: Option[Double],
    ties: ParallelPackedCohomology.EdgeTies
  ): ParallelPackedCohomology.EdgeRankedMetricSpace =
    ParallelPackedCohomology.EdgeRankedMetricSpace(
      metricSpace,
      maxFiltrationValue.getOrElse(metricSpace.minimumEnclosingRadius),
      ties
    )

  /** `bars` of an engine run on `ranked` (edge ranks), in the lengths of those edges. Two ranks can be one length: a
    * bar that is then zero-length is left out unless `includeZeroLength`.
    */
  private def inLengths[CellT, C](
    ranked: ParallelPackedCohomology.EdgeRankedMetricSpace,
    bars: List[PersistenceBar[Double, Chain[CellT, C]]],
    includeZeroLength: Boolean
  ): List[PersistenceBar[Double, Chain[CellT, C]]] =
    def length(endpoint: BarcodeEndpoint[Double]): BarcodeEndpoint[Double] = endpoint match
      case ClosedEndpoint(v) => ClosedEndpoint(ranked.lengthOf(v))
      case OpenEndpoint(v)   => OpenEndpoint(ranked.lengthOf(v))
      case other             => other
    bars.map(b => b.copy(lower = length(b.lower), upper = length(b.upper))).filter(includeZeroLength || !_.isZeroLength)

  /** The options of landmark selection (step 1 of the two-step witness complex), and no others: a landmark option
    * passed in step 2 (whose landmarks are given) is an error rather than silently ignored.
    */
  private val landmarkSelectionKeys = Set("numlandmarks", "landmarkselector", "landmarkseed")

  /** The options of step 2 of the two-step witness complex: no landmark-selection options (the landmarks are given),
    * and `complex` accepted only as `"witness"`.
    */
  private val witnessFromLandmarksKeys =
    Set(
      "complex",
      "witnessvariant",
      "nu",
      "engine",
      "representativetype",
      "maxdimension",
      "maxfiltrationvalue",
      "field",
      "prime",
      "epsilon",
      "minpersistence",
      "minpersistencefraction",
      "includezerolength",
      "threads"
    )

  /** The options of `computeFromRelation`: a relation has no `complex`, landmarks or alpha backend. */
  private val dowkerKeys = Set(
    "engine",
    "representativetype",
    "maxdimension",
    "maxfiltrationvalue",
    "dual",
    "representativeson",
    "field",
    "prime",
    "epsilon",
    "minpersistence",
    "minpersistencefraction",
    "includezerolength",
    "threads"
  )

  private def parseOptionsWithKeys(options: Array[String], allowedKeys: Set[String]): Map[String, String] =
    if options.length % 2 != 0 then
      throw new IllegalArgumentException(
        s"options must be a flat key,value,key,value,... array (even length), got ${options.length} entries"
      )
    val m = mutable.Map.empty[String, String]
    var i = 0
    while i < options.length do
      val rawKey = options(i)
      val key = rawKey.toLowerCase
      if !allowedKeys.contains(key) then
        throw new IllegalArgumentException(
          s"unrecognized option '$rawKey'; recognized options are: ${allowedKeys.toSeq.sorted.mkString(", ")}"
        )
      m(key) = options(i + 1)
      i += 2
    m.toMap

  private def parseOptions(options: Array[String]): Map[String, String] =
    parseOptionsWithKeys(options, recognizedKeys)

  /** Option `complex` as the facade spells it (validated by the computation before this is read). */
  private def complexName(opts: Map[String, String]): String = opts.getOrElse("complex", "vr").toLowerCase

  private def parseWitnessComplexOption(opts: Map[String, String]): Unit =
    opts.get("complex").foreach { raw =>
      if ComplexKind.parse(raw) != ComplexKind.Witness then
        throw new IllegalArgumentException(
          s"complex='$raw' is meaningless here: this entry point always computes a witness complex -- omit " +
            "'complex', or pass 'witness'"
        )
    }

  private def validateLandmarks(landmarks: Array[Int], n: Int): Unit =
    if landmarks.isEmpty then throw new IllegalArgumentException("landmarks must have at least one entry")
    landmarks.foreach { l =>
      if l == n then
        throw new IllegalArgumentException(
          s"landmark index $l is out of range [0, $n) -- indices are 0-based; did you pass a 1-based index?"
        )
      if l < 0 || l >= n then throw new IllegalArgumentException(s"landmark index $l is out of range [0, $n)")
    }
    if landmarks.distinct.length != landmarks.length then
      throw new IllegalArgumentException(
        "landmarks must not contain duplicate indices (WitnessGeometry would silently treat a repeated index " +
          "as two distinct landmarks at distance zero from each other)"
      )

  private def validateSubsample(subsample: Array[Int], n: Int): Unit =
    if subsample.isEmpty then throw new IllegalArgumentException("the subsample must have at least one point")
    subsample.foreach { v =>
      if v == n then
        throw new IllegalArgumentException(
          s"subsample point $v is out of range [0, $n) -- indices are 0-based; did you pass a 1-based index?"
        )
      if v < 0 || v >= n then throw new IllegalArgumentException(s"subsample point $v is out of range [0, $n)")
    }

  private def validateSubcomplex(vertices: Array[Int], n: Int): Unit =
    vertices.foreach { v =>
      if v == n then
        throw new IllegalArgumentException(
          s"subcomplex vertex $v is out of range [0, $n) -- indices are 0-based; did you pass a 1-based index?"
        )
      if v < 0 || v >= n then throw new IllegalArgumentException(s"subcomplex vertex $v is out of range [0, $n)")
    }

  private def validatePoints(points: Array[Array[Double]]): Unit =
    if points.isEmpty then throw new IllegalArgumentException("points must have at least one row")
    val d = points(0).length
    if points.exists(_.length != d) then
      throw new IllegalArgumentException("every row of points must have the same number of columns")

  private def validateSquare(distances: Array[Array[Double]]): Unit =
    if distances.isEmpty then throw new IllegalArgumentException("distances must have at least one row")
    val n = distances.length
    if distances.exists(_.length != n) then
      throw new IllegalArgumentException(s"distances must be square ($n x $n), got a ragged/non-square array")

  private def explicitMetricSpace(distances: Array[Array[Double]]): FiniteMetricSpace[Int] =
    ExplicitMetricSpace(distances.toIndexedSeq.map(_.toIndexedSeq))

  /** Same shape check as `validatePoints` (non-empty, every row the same length), worded for a relation matrix rather
    * than a point cloud -- `DowkerGeometry`'s own constructor separately rejects a negative entry (which needs no
    * MATLAB-specific rewording, it already names the right thing).
    */
  private def validateRelation(relation: Array[Array[Double]]): Unit =
    if relation.isEmpty then throw new IllegalArgumentException("relation must have at least one row")
    val w = relation(0).length
    if relation.exists(_.length != w) then
      throw new IllegalArgumentException("every row of relation must have the same number of columns")

  private def validateShape(shape: Array[Int], flatValues: Array[Double]): Unit =
    if shape.isEmpty then throw new IllegalArgumentException("shape must have at least one axis")
    if shape.exists(_ <= 0) then throw new IllegalArgumentException("shape must be strictly positive along every axis")
    val expected = shape.map(_.toLong).product
    if flatValues.length.toLong != expected then
      throw new IllegalArgumentException(
        s"flatValues has ${flatValues.length} entries, expected $expected for shape ${shape.mkString("[", ",", "]")}"
      )

  private def parseBooleanOption(name: String, raw: String): Boolean =
    raw.toLowerCase match
      case "true"  => true
      case "false" => false
      case other   => throw new IllegalArgumentException(s"option '$name' must be 'true' or 'false', got '$other'")

  // ---------------------------------------------------------------------------------------------------------------
  // dispatch: string options -> concrete engine/field choice
  // ---------------------------------------------------------------------------------------------------------------

  /** `"witnessVariant"` alone, defaulting to `"lazy"` -- shared by the one-shot `dispatch` (only when
    * `complex=witness`) and step 2's `dispatchWitnessFromLandmarks` (always, since those entry points are inherently
    * witness-only).
    */
  private def resolveWitnessVariant(opts: Map[String, String]): WitnessVariantKind =
    WitnessVariantKind.parse(opts.getOrElse("witnessvariant", "lazy"))

  /** The witness complex's engine: `general` (not a flag complex) defaults to `cohomology` and refuses `ripser` and
    * `chunks`; `lazy` (a flag complex) defaults to `ripser` and allows all four. Shared by the one-shot and two-step
    * paths.
    */
  private def resolveWitnessEngine(opts: Map[String, String], witnessVariant: WitnessVariantKind): EngineKind =
    val engine = EngineKind.parse(
      opts.getOrElse("engine", if witnessVariant == WitnessVariantKind.General then "cohomology" else "ripser")
    )
    if engine == EngineKind.FastCubical then
      throw new IllegalArgumentException(
        "engine=fast-cubical is not offered for complex=witness (either variant): FastCubicalHomologyEngine is " +
          "specialized to CubicalGridStream and has no notion of a witness complex at all."
      )
    if engine == EngineKind.FastAlpha then
      throw new IllegalArgumentException(
        "engine=fast-alpha is not offered for complex=witness (either variant): FastAlphaHomologyEngine is " +
          "specialized to a Delaunay triangulation and has no notion of a witness complex at all. Use complex=alpha for " +
          "engine=fast-alpha."
      )
    if witnessVariant == WitnessVariantKind.General then
      engine match
        case EngineKind.Ripser =>
          throw new IllegalArgumentException(
            "engine=ripser cannot be used with complex=witness/witnessVariant=general: the general witness " +
              "complex is not a flag complex, so the Ripser engine does not apply. Use " +
              "witnessVariant=lazy instead, or engine=naive/cohomology."
          )
        case EngineKind.Chunks =>
          throw new IllegalArgumentException(
            "engine=chunks is not offered for complex=witness/witnessVariant=general: use witnessVariant=lazy " +
              "instead, or engine=naive/cohomology."
          )
        case _ => ()
    engine

  private def resolveWitnessNu(opts: Map[String, String]): Int =
    opts.get("nu").map(parseIntOption("nu", _)).getOrElse(2)

  /** `"numLandmarks"` (required) + `"landmarkSelector"`/`"landmarkSeed"` -- landmark SELECTION, shared by the one-shot
    * `dispatch` (only when `complex=witness`) and step 1 (`selectLandmarksFromPoints`/
    * `selectLandmarksFromDistanceMatrix`, always). Step 2 never calls this: its landmarks are supplied directly, not
    * selected.
    */
  private def resolveLandmarkSelection(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int]
  ): LandmarkSelection =
    val numLandmarks = opts
      .get("numlandmarks")
      .map(parseIntOption("numLandmarks", _))
      .getOrElse(throw new IllegalArgumentException("option 'numLandmarks' is required"))
    opts.getOrElse("landmarkselector", "maxmin").toLowerCase match
      case "maxmin" => LandmarkSelector.maxmin(metricSpace, numLandmarks)
      case "random" =>
        val seed = opts.get("landmarkseed").map(parseIntOption("landmarkSeed", _)).getOrElse(0)
        LandmarkSelector.random(metricSpace, numLandmarks, seed.toLong)
      case other =>
        throw new IllegalArgumentException(s"unrecognized landmarkSelector '$other'; expected 'maxmin' or 'random'")

  /** `"field"`/`"prime"`/`"epsilon"` -> a resolved coefficient type `C`, shared by `dispatch` (the one-shot path) and
    * step 2's `dispatchWitnessFromLandmarks`, so the `Z`/`R` branching -- and the `given C is Field` each branch brings
    * into scope -- exists in exactly one place for both. (`dispatchCubical` has its own, still-separate copy of the
    * identical `Z`/`R` match -- not routed through this helper in this pass, since the cubical path isn't part of what
    * this arc touches or tests; a future session could fold it in too.) `compute` is a polymorphic function value so
    * `C` (and the `given` it needs) stay resolved together, at the call site, rather than threading a `C` type
    * parameter and a separate `toDouble: C => Double` through every caller by hand.
    */
  /** The coefficient field the `field`, `prime` and `epsilon` options name: `Z/prime` (17 unless set), the doubles
    * within `epsilon`, or the exact rationals.
    */
  private def coefficientsOf(opts: Map[String, String]): Coefficients =
    CoefficientKind.parse(opts.getOrElse("field", "z")) match
      case CoefficientKind.Z =>
        Coefficients(opts.get("prime").map(parseIntOption("prime", _)).getOrElse(FiniteField.DefaultPrime))
      case CoefficientKind.R => Coefficients(0, opts.get("epsilon").fold(1e-9)(parseDoubleOption("epsilon", _)))
      case CoefficientKind.Q => Coefficients.Rationals

  private def dispatchByField[T](opts: Map[String, String])(compute: [C] => (C => Double) => (C is Field) ?=> T): T =
    CoefficientKind.parse(opts.getOrElse("field", "z")) match
      case CoefficientKind.Z =>
        val prime = opts.get("prime").map(parseIntOption("prime", _)).getOrElse(FiniteField.DefaultPrime)
        val ff = new FiniteField(prime)
        import ff.given
        compute[ff.Fp](_.toInt.toDouble)
      case CoefficientKind.R =>
        val epsilon = opts.get("epsilon").map(parseDoubleOption("epsilon", _)).getOrElse(1e-9)
        given Double is Field = Field.DoubleApproximated(epsilon)
        compute[Double](identity)
      case CoefficientKind.Q =>
        import Coefficients.Rationals.given
        compute[Coefficients.Rational](_.toDouble)

  /** The persistence threshold, resolved from `minPersistence`/`minPersistenceFraction` -- validated BEFORE any
    * computation starts (a typo should not cost a long Vietoris-Rips run), applied to the finished result by the thin
    * `dispatch*` wrappers below. Default: [[PersistenceFilter.DefaultFraction]] of the input's scale (its minimum
    * enclosing radius, or a cubical image's / Dowker relation's value range -- passed by-name, so it is only computed
    * when a fraction of it is needed); `0` for either option means "report every bar".
    */
  private final case class ThresholdSpec(minPersistence: Option[Double], fraction: Double, includeZeroLength: Boolean):
    def apply(result: PersistenceResult, scale: => Double): PersistenceResult =
      (if includeZeroLength then result else result.withoutZeroLength).withPersistenceThreshold(
        minPersistence,
        fraction,
        scale
      )

  /** max - min of the finite values -- the "scale" of an input with no metric (a cubical image's pixels, a Dowker
    * relation's entries); `0` if there are none.
    */
  private def valueRange(values: Iterator[Double]): Double =
    val finite = values.filter(v => !v.isInfinite && !v.isNaN).toArray
    if finite.isEmpty then 0.0 else finite.max - finite.min

  /** Whether the zero-length bars are asked for. Off by default, and then the engines never build them (a noisy image
    * has several times more of them than bars it reports, each with a representative); `ThresholdSpec` leaves them out
    * of the result as well.
    */
  private def wantsZeroLength(opts: Map[String, String]): Boolean =
    opts.get("includezerolength").exists(v => parseBooleanOption("includeZeroLength", v))

  private def parseThresholdSpec(opts: Map[String, String]): ThresholdSpec =
    val absolute = opts.get("minpersistence").map(parseDoubleOption("minPersistence", _))
    val fraction = opts.get("minpersistencefraction").map(parseDoubleOption("minPersistenceFraction", _))
    if absolute.isDefined && fraction.isDefined then
      throw new IllegalArgumentException(
        "minPersistence (an absolute threshold) and minPersistenceFraction (a fraction of the input's scale) " +
          "are alternatives: pass at most one of them"
      )
    absolute.foreach(a =>
      if !(a >= 0.0) || a.isInfinite then
        throw new IllegalArgumentException(s"option 'minPersistence' must be a finite number >= 0, got '$a'")
    )
    fraction.foreach(f =>
      if !(f >= 0.0) || f.isInfinite then
        throw new IllegalArgumentException(s"option 'minPersistenceFraction' must be a finite number >= 0, got '$f'")
    )
    ThresholdSpec(absolute, fraction.getOrElse(PersistenceFilter.DefaultFraction), wantsZeroLength(opts))

  private def dispatch(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    points: Option[Array[Array[Double]]]
  ): PersistenceResult =
    val threshold = parseThresholdSpec(opts)
    withThreads(opts)(threshold(dispatchFull(opts, metricSpace, points), metricSpace.minimumEnclosingRadius))

  private def dispatchFull(
    userOpts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    points: Option[Array[Array[Double]]]
  ): PersistenceResult =
    // `engine=parallel-ripser` is `ripser` with the block-parallel engine; the rest of this method knows `ripser`.
    val parallelRequested = userOpts.get("engine").exists(_.equalsIgnoreCase("parallel-ripser"))
    // `engine=velocech` is `cohomology` as far as the rest of this method is concerned; it has its own branch below.
    val velocechRequested = userOpts.get("engine").exists(_.equalsIgnoreCase("velocech"))
    // `engine=velocech-general` likewise: the same branch, with the engine that takes any degree.
    val velocechGeneralRequested = userOpts.get("engine").exists(_.equalsIgnoreCase("velocech-general"))
    val opts =
      if parallelRequested then userOpts.updated("engine", "ripser")
      else if velocechRequested || velocechGeneralRequested then userOpts.updated("engine", "cohomology")
      else userOpts
    val complex = ComplexKind.parse(opts.getOrElse("complex", "vr"))
    if parallelRequested && complex != ComplexKind.VR then
      throw new IllegalArgumentException(
        s"engine=parallel-ripser is only offered for complex=vr -- got complex=${opts.getOrElse("complex", "vr")}"
      )
    if velocechRequested && complex != ComplexKind.Cech then
      throw new IllegalArgumentException(
        s"engine=velocech is only offered for complex=cech -- got complex=${opts.getOrElse("complex", "vr")}"
      )
    if velocechGeneralRequested && complex != ComplexKind.Cech then
      throw new IllegalArgumentException(
        s"engine=velocech-general is only offered for complex=cech -- got complex=${opts.getOrElse("complex", "vr")}"
      )

    // Parsed BEFORE the engine default below, since complex=witness's own default depends on it (lazy behaves
    // like complex=vr -- a flag complex, defaults to ripser; general behaves like complex=alpha/cech -- not a
    // flag complex, defaults to cohomology).
    val witnessVariant =
      if complex == ComplexKind.Witness then resolveWitnessVariant(opts)
      else WitnessVariantKind.Lazy // unused for any other complex; a harmless placeholder, never consulted below

    val isDtm = complex == ComplexKind.DtmRips || complex == ComplexKind.DtmAlpha
    val engine =
      if complex == ComplexKind.Witness then resolveWitnessEngine(opts, witnessVariant)
      else
        EngineKind.parse(
          opts.getOrElse(
            "engine",
            if complex == ComplexKind.Alpha || complex == ComplexKind.Cech || isDtm ||
              complex == ComplexKind.SparseRips
            then "cohomology"
            else "ripser"
          )
        )
    val cycles = wantsCycles(opts, engine)
    if engine == EngineKind.FastCubical then
      throw new IllegalArgumentException(
        "engine=fast-cubical is only valid for computeFromCubicalImage/computeFromImage: " +
          "FastCubicalHomologyEngine is specialized to CubicalGridStream and has no notion of a point cloud or " +
          "distance matrix at all (unlike ripser/naive/chunks/cohomology, which every complex here can offer some " +
          "subset of)."
      )
    if engine == EngineKind.FastAlpha && complex != ComplexKind.Alpha then
      throw new IllegalArgumentException(
        s"engine=fast-alpha is only valid for complex=alpha: FastAlphaHomologyEngine is specialized to " +
          s"a Delaunay triangulation and has no notion of complex=${opts.getOrElse("complex", "vr")} at all."
      )
    (complex, engine) match
      case (ComplexKind.Alpha, EngineKind.Ripser) =>
        throw new IllegalArgumentException(
          "engine=ripser cannot be used with complex=alpha: PackedRipserCohomologyEngine computes persistent " +
            "cohomology directly from a metric space's Vietoris-Rips complex and has no notion of an alpha complex at all."
        )
      case (ComplexKind.Alpha, EngineKind.Chunks) =>
        throw new IllegalArgumentException(
          "engine=chunks is not offered for complex=alpha: it can stall or run out of memory on alpha complexes. " +
            "Use engine=naive, engine=cohomology or (with the bowyer-watson or helix backend) engine=fast-alpha."
        )
      case (ComplexKind.Cech, EngineKind.Ripser) =>
        throw new IllegalArgumentException(
          "engine=ripser cannot be used with complex=cech: the Ripser engine relies on simplices being filtered " +
            "by diameter, and a Cech filtration is by radius. Use engine=chunks, engine=naive or engine=cohomology."
        )
      case (ComplexKind.DtmRips, EngineKind.Ripser) =>
        throw new IllegalArgumentException(
          "engine=ripser cannot be used with complex=dtm-rips: PackedRipserCohomologyEngine assumes vertices are " +
            "born at filtration 0 and uses insertionDiameter, an incremental formula proven only for the plain " +
            "max-pairwise-distance functional -- neither holds for the DTM-weighted filtration. Use engine=naive, " +
            "engine=chunks, or engine=cohomology for complex=dtm-rips."
        )
      case (ComplexKind.SparseRips, EngineKind.Ripser) =>
        throw new IllegalArgumentException(
          "engine=ripser cannot be used with complex=sparse-rips: a simplex's filtration value here is not the " +
            "maximum ambient pairwise distance among its vertices (some pairs are excluded outright, others take a " +
            "sparsified value), so the Ripser engine does not apply. Use engine=naive, engine=chunks, or " +
            "engine=cohomology for complex=sparse-rips."
        )
      case (ComplexKind.DtmAlpha, EngineKind.Ripser) =>
        throw new IllegalArgumentException(
          "engine=ripser cannot be used with complex=dtm-alpha: PackedRipserCohomologyEngine has no notion of an " +
            "alpha complex at all -- same reason as complex=alpha."
        )
      case (ComplexKind.DtmAlpha, EngineKind.Chunks) =>
        throw new IllegalArgumentException(
          "engine=chunks is not offered for complex=dtm-alpha: same known stall/out-of-memory risk as " +
            "complex=alpha (they share the same underlying AlphaComplexDQP machinery). Use engine=naive."
        )
      case _ => () // Witness's own refusals already enforced inside resolveWitnessEngine above.

    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(2)
    // With no engine named, a Cech complex of points whose degrees are at most 2 goes to `velocech`, as
    // `Persistence`'s `Engine.Auto` does (the other conditions are checked where the engine is chosen below).
    val velocechAuto =
      !velocechRequested && !userOpts.contains("engine") && complex == ComplexKind.Cech && maxDimension <= 2
    val maxFiltrationValue: Option[Double] =
      opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    val alphaBackend = opts.getOrElse("alphabackend", "default")

    // No separate alphaBackend="dqp" check here -- AlphaShapes.apply's own `require` already rejects that
    // combination with an actionable message, the single place this is checked (mirroring how the fast-alpha
    // dispatch below pattern-matches the CONSTRUCTED type rather than re-comparing the raw alphaBackend string,
    // since alphaBackend="default" is also a valid spelling that resolves to a Delaunay triangulation).
    val requireValidTriangulation =
      opts.get("requirevalidtriangulation").exists(v => parseBooleanOption("requireValidTriangulation", v))
    if requireValidTriangulation && complex != ComplexKind.Alpha then
      throw new IllegalArgumentException(
        s"option 'requireValidTriangulation' is only valid for complex=alpha -- got " +
          s"complex=${opts.getOrElse("complex", "vr")}"
      )

    val edgeCollapse = opts.get("edgecollapse").exists(v => parseBooleanOption("edgeCollapse", v))
    if edgeCollapse && complex != ComplexKind.VR then
      throw new IllegalArgumentException(
        s"option 'edgeCollapse' is only valid for complex=vr (EdgeCollapse operates on a flag complex's " +
          s"own 1-skeleton) -- got complex=${opts.getOrElse("complex", "vr")}"
      )

    // Which of equal-length edges is the later one: read by the two Ripser engines only, and only on a Vietoris-Rips
    // complex, so a request for it anywhere else is refused rather than ignored.
    val edgeTies = parseEdgeTies(opts)
    if edgeTies.nonEmpty && (complex != ComplexKind.VR || engine != EngineKind.Ripser) then
      throw new IllegalArgumentException(
        "option 'edgeTies' orders equal-length edges for the Ripser engines: it needs complex=vr and engine=ripser " +
          s"(or parallel-ripser) -- got complex=${opts.getOrElse("complex", "vr")}, " +
          s"engine=${userOpts.getOrElse("engine", "(default)")}"
      )

    // Which of two simplices under one edge is older: read by the block-parallel engine only, which is therefore the
    // engine of a request for the smaller index first (`engine` unset takes it on any number of threads).
    val blockOrder = parseBlockOrder(opts)
    if blockOrder.nonEmpty && (complex != ComplexKind.VR || engine != EngineKind.Ripser) then
      throw new IllegalArgumentException(
        "option 'blockOrder' orders simplices of one block for the block-parallel Ripser engine: it needs complex=vr " +
          s"and engine=parallel-ripser -- got complex=${opts.getOrElse("complex", "vr")}, " +
          s"engine=${userOpts.getOrElse("engine", "(default)")}"
      )
    val smallerFirst = blockOrder.contains(ParallelPackedCohomology.BlockOrder.SmallerIndexFirst)
    if smallerFirst && userOpts.get("engine").exists(_.equalsIgnoreCase("ripser")) then
      throw new IllegalArgumentException(
        "option 'blockOrder' = smaller-index-first needs the block-parallel engine: engine=ripser orders simplices of " +
          "one block as Ripser does; use engine=parallel-ripser (or leave engine unset)"
      )

    val witnessLandmarks: IndexedSeq[Int] =
      if complex == ComplexKind.Witness then resolveLandmarkSelection(opts, metricSpace).landmarks
      else IndexedSeq.empty // unused for any other complex
    val witnessNu = if complex == ComplexKind.Witness then resolveWitnessNu(opts) else 2

    val dtmK: Int =
      if isDtm then
        parseIntOption(
          "dtmK",
          opts.getOrElse(
            "dtmk",
            throw new IllegalArgumentException("option 'dtmK' is required for complex=dtm-rips/complex=dtm-alpha")
          )
        )
      else 0 // unused for any other complex
    val dtmQ = opts.get("dtmq").map(parseDoubleOption("dtmQ", _)).getOrElse(2.0)
    val dtmP = opts.get("dtmp").map(parseDoubleOption("dtmP", _)).getOrElse(1.0)

    val sparseEpsilon: Double =
      if complex == ComplexKind.SparseRips then
        parseDoubleOption(
          "sparseEpsilon",
          opts.getOrElse(
            "sparseepsilon",
            throw new IllegalArgumentException("option 'sparseEpsilon' is required for complex=sparse-rips")
          )
        )
      else 0.0 // unused for any other complex

    val includeZeroLength = wantsZeroLength(opts)
    val overZ = CoefficientKind.parse(opts.getOrElse("field", "z")) == CoefficientKind.Z
    val prime = opts.get("prime").map(parseIntOption("prime", _)).getOrElse(FiniteField.DefaultPrime)
    // The block-parallel Ripser engine computes the same bars as `ripser` where it applies; `engine` unset takes it
    // when there are several threads, `engine=ripser` never does (as `Persistence`'s `Engine.Auto` and `Ripser`).
    val parallelFits = complex == ComplexKind.VR && engine == EngineKind.Ripser && overZ && !includeZeroLength &&
      !edgeCollapse && ParallelRipser.supports(metricSpace.size, maxDimension, prime, cycles)
    if smallerFirst && !parallelFits then
      throw new IllegalArgumentException(
        "option 'blockOrder' = smaller-index-first runs on the block-parallel engine, which needs complex=vr, field=Z, " +
          "includeZeroLength=false, edgeCollapse=false, a prime up to 46000 and fewer than 46341 points whose simplex " +
          s"indices fit 63 bits (got ${metricSpace.size} points, maxDimension $maxDimension, prime $prime)"
      )
    if parallelRequested && !parallelFits then
      throw new IllegalArgumentException(
        "engine=parallel-ripser needs complex=vr, field=Z, includeZeroLength=false, edgeCollapse=false, a prime up " +
          s"to 46000 and fewer than 46341 points whose simplex indices fit 63 bits (got ${metricSpace.size} points, " +
          s"maxDimension $maxDimension, prime $prime); use engine=ripser"
      )
    if velocechRequested || velocechGeneralRequested then
      val name = if velocechGeneralRequested then "velocech-general" else "velocech"
      velocechCech(
        points.getOrElse(
          throw new IllegalArgumentException(
            s"engine=$name requires point coordinates -- use computeFromPoints, not computeFromDistanceMatrix"
          )
        ),
        maxDimension,
        maxFiltrationValue,
        coefficientsOf(opts),
        cycles,
        includeZeroLength,
        if velocechGeneralRequested then Persistence.Engine.VelocechGeneral else Persistence.Engine.Velocech
      )
    else if parallelFits && (parallelRequested || (!userOpts.contains(
        "engine"
      ) && (Parallel.threads > 1 || smallerFirst)))
    then parallelVR(metricSpace, maxDimension, maxFiltrationValue, prime, cycles, edgeTies, blockOrder)
    else
      def generic() = dispatchByField(opts) { [C] => (toDouble: C => Double) =>
        computeGeneric[C](
          metricSpace,
          points,
          complex,
          engine,
          cycles,
          alphaBackend,
          requireValidTriangulation,
          maxDimension,
          maxFiltrationValue,
          witnessVariant,
          witnessLandmarks,
          witnessNu,
          dtmK,
          dtmQ,
          dtmP,
          sparseEpsilon,
          edgeCollapse,
          includeZeroLength,
          toDouble,
          edgeTies
        )
      }
      val cloud =
        points.filter(c => velocechAuto && !includeZeroLength && Velocech.autoSupports(c.length, maxDimension))
      cloud match
        case Some(c) =>
          try velocechCech(c, maxDimension, maxFiltrationValue, coefficientsOf(opts), cycles, includeZeroLength)
          catch case _: Velocech.DegenerateInput => generic()
        case None => generic()

  private def dispatchRelative(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    subcomplex: Array[Int]
  ): PersistenceResult =
    val threshold = parseThresholdSpec(opts)
    withThreads(opts)(threshold(computeRelative(opts, metricSpace, subcomplex), metricSpace.minimumEnclosingRadius))

  private def computeRelative(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    subcomplex: Array[Int]
  ): PersistenceResult =
    val engine = EngineKind.parse(opts.getOrElse("engine", "cohomology"))
    if engine != EngineKind.Naive && engine != EngineKind.Chunks && engine != EngineKind.Cohomology then
      throw new IllegalArgumentException(
        s"engine=${opts("engine")} is not offered for a relative computation, which reads the pair as a stream of " +
          "cells: use engine=cohomology (the default), engine=naive or engine=chunks"
      )
    val cycles = wantsCycles(opts, engine)
    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(2)
    val maxFiltrationValue = opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    val includeZeroLength = wantsZeroLength(opts)
    dispatchByField(opts) { [C] => (toDouble: C => Double) =>
      computeRelativeGeneric[C](
        metricSpace,
        subcomplex.toSet,
        engine,
        cycles,
        maxDimension,
        maxFiltrationValue,
        includeZeroLength,
        toDouble
      )
    }

  private def computeRelativeGeneric[C](
    metricSpace: FiniteMetricSpace[Int],
    subcomplex: Set[Int],
    engine: EngineKind,
    cycles: Boolean,
    maxDimension: Int,
    maxFiltrationValue: Option[Double],
    includeZeroLength: Boolean,
    toDouble: C => Double
  )(using C is Field): PersistenceResult =
    // The cells one dimension above the top degree reported are the scaffolding that tells a cycle from a boundary, as
    // for the Vietoris-Rips complex itself.
    val stream =
      Relative.ofVertices(vrStream(metricSpace, maxFiltrationValue, maxDimension + 1), subcomplex)
    // A cell of the pair is a cell of the complex outside the subcomplex: its vertices are the simplex's.
    val cellVertices: (Int, RelativeCell[Simplex[Int]]) => Array[Int] = (_, relative) =>
      relative.cell.underlying.toArray
    val boundaryMatrixOf =
      () =>
        buildBoundaryMatrix[RelativeCell[Simplex[Int]], C](
          stream.iterator.toIndexedSeq,
          cellVertices,
          toDouble,
          stream.filtrationValue
        )
    val bars = engine match
      case EngineKind.Naive =>
        naiveFor[RelativeCell[Simplex[Int]], C](cycles).barcode(stream, includeZeroLength = includeZeroLength)
      case EngineKind.Chunks =>
        chunksFor[RelativeCell[Simplex[Int]], C](maxDimension, cycles)
          .barcode(stream, includeZeroLength = includeZeroLength)
      case _ =>
        cohomologyFor[RelativeCell[Simplex[Int]], C](cycles).barcode(stream, includeZeroLength = includeZeroLength)
    fromBars[RelativeCell[Simplex[Int]], C](bars, cellVertices, toDouble, maxDimension, boundaryMatrixOf)

  /** The Vietoris-Rips complex of `space` as the engines other than Ripser read it: cells to dimension
    * `maxDimension + 1`, the scaffolding the boundary matrix and the dimension-capped engines need. Built as
    * `Persistence` builds it (`VietorisRips`' default implementation), so `engine=cohomology` here runs on the stream
    * the verb's does.
    */
  private def vrStream(
    space: FiniteMetricSpace[Int],
    maxFiltrationValue: Option[Double],
    maxDimension: Int
  ): LevelwiseSimplexStream[Int, Double] =
    Truncated.ofCofaces(RipserCofaceSimplexStream(space, maxFiltrationValue = maxFiltrationValue), maxDimension)

  /** `engine=ripser` for the Vietoris-Rips complex over `Z/prime` by the block-parallel engine: the same bars, with
    * representatives built when a bar's cycle is first read.
    */
  private def parallelVR(
    metricSpace: FiniteMetricSpace[Int],
    maxDimension: Int,
    maxFiltrationValue: Option[Double],
    prime: Int,
    cycles: Boolean,
    edgeTies: Option[ParallelPackedCohomology.EdgeTies],
    blockOrder: Option[ParallelPackedCohomology.BlockOrder]
  ): PersistenceResult =
    val diagram = Persistence(
      metricSpace,
      maxDimension = maxDimension,
      maxFiltrationValue = maxFiltrationValue,
      characteristic = prime,
      engine = Persistence.Engine.ParallelRipser,
      representatives = if cycles then Representatives.Cycles else Representatives.Cocycles,
      computeAllRepresentatives = false,
      edgeTies = edgeTies,
      blockOrder = blockOrder
    )
    import diagram.given
    val toDouble: diagram.Coefficient => Double = summon[diagram.Coefficient is Field].toDouble(_)
    val stream = vrStream(metricSpace, maxFiltrationValue, maxDimension)
    fromBars[Simplex[Int], diagram.Coefficient](
      diagram.bars,
      (_, cell) => cell.underlying.toArray,
      toDouble,
      maxDimension,
      () =>
        buildBoundaryMatrix[Simplex[Int], diagram.Coefficient](
          stream.iterator.toIndexedSeq,
          (_, cell) => cell.underlying.toArray,
          toDouble,
          stream.filtrationValue
        )
    )

  /** The bars of the Cech filtration by [[Velocech]] (degrees 0 to 2) or [[VelocechGeneral]] (any degree); the boundary
    * matrix is built from the Cech stream when it is asked for. The verb refuses what the engine cannot do (zero-length
    * bars, degrees above 2 for `Velocech`, cocycles for `VelocechGeneral`).
    */
  private def velocechCech(
    points: Array[Array[Double]],
    maxDimension: Int,
    maxFiltrationValue: Option[Double],
    coefficients: Coefficients,
    cycles: Boolean,
    includeZeroLength: Boolean,
    engine: Persistence.Engine = Persistence.Engine.Velocech
  ): PersistenceResult =
    val diagram = Persistence(
      points,
      maxDimension = maxDimension,
      maxFiltrationValue = maxFiltrationValue,
      complex = Cech,
      coefficients = coefficients,
      engine = engine,
      representatives = if cycles then Representatives.Cycles else Representatives.Cocycles,
      includeZeroLength = includeZeroLength
    )
    import diagram.given
    val toDouble: diagram.Coefficient => Double = summon[diagram.Coefficient is Field].toDouble(_)
    val stream = LimitedCofaceSimplexStream(
      CechCofaceSimplexStream(EuclideanMetricSpace(points), maxFiltrationValue = maxFiltrationValue),
      maxDimension + 1
    )
    fromBars[Simplex[Int], diagram.Coefficient](
      diagram.bars,
      (_, cell) => cell.underlying.toArray,
      toDouble,
      maxDimension,
      () =>
        buildBoundaryMatrix[Simplex[Int], diagram.Coefficient](
          stream.iterator.toIndexedSeq,
          (_, cell) => cell.underlying.toArray,
          toDouble,
          stream.filtrationValue
        )
    )

  /** `body` on the number of threads the `threads` option names (checked before anything runs), else on all of them.
    */
  private def withThreads[T](opts: Map[String, String])(body: => T): T =
    opts.get("threads").map(parseIntOption("threads", _)) match
      case Some(n) if n < 1 => throw new IllegalArgumentException(s"option 'threads' must be at least 1, got '$n'")
      case Some(n)          => Parallel.withThreads(n)(body)
      case None             => body

  private def parseIntOption(name: String, raw: String): Int =
    raw.toIntOption.getOrElse(throw new IllegalArgumentException(s"option '$name' must be an integer, got '$raw'"))

  private def parseDoubleOption(name: String, raw: String): Double =
    raw.toDoubleOption.getOrElse(throw new IllegalArgumentException(s"option '$name' must be a number, got '$raw'"))

  // ---------------------------------------------------------------------------------------------------------------
  // per-field computation, shared across both coefficient-field choices
  // ---------------------------------------------------------------------------------------------------------------

  /** Whether to report cycles: the `representativeType` option, `cycles` (the default) or `cocycles`. Every engine but
    * `fast-cubical` and `fast-alpha` gives both, the other kind from its pairing ([[Involution]]).
    */
  private def wantsCycles(opts: Map[String, String], engine: EngineKind): Boolean =
    val cyclesOnly = engine == EngineKind.FastCubical || engine == EngineKind.FastAlpha
    opts.get("representativetype").map(_.toLowerCase) match
      case None             => true
      case Some("cycles")   => true
      case Some("cocycles") =>
        if !cyclesOnly then false
        else
          throw new IllegalArgumentException(
            s"engine=${if engine == EngineKind.FastCubical then "fast-cubical" else "fast-alpha"} gives cycles " +
              "only; for cocycles use engine=cohomology, or leave engine unset"
          )
      case Some(other) =>
        throw new IllegalArgumentException(s"option 'representativeType' must be cycles or cocycles, got '$other'")

  private def naiveFor[CellT: OrderedCell, C: Field](cycles: Boolean): PersistenceEngine[CellT, C] =
    if cycles then PersistenceEngine.naive[CellT, C] else PersistenceEngine.naiveCocycles[CellT, C]

  private def chunksFor[CellT: OrderedCell, C: Field](maxDim: Int, cycles: Boolean): PersistenceEngine[CellT, C] =
    if cycles then PersistenceEngine.chunks[CellT, C](maxDim) else PersistenceEngine.chunksCocycles[CellT, C](maxDim)

  private def cohomologyFor[CellT: OrderedCell, C: Field](cycles: Boolean): PersistenceEngine[CellT, C] =
    if cycles then PersistenceEngine.cohomologyCycles[CellT, C] else PersistenceEngine.cohomology[CellT, C]

  private def computeGeneric[C](
    metricSpace: FiniteMetricSpace[Int],
    points: Option[Array[Array[Double]]],
    complex: ComplexKind,
    engine: EngineKind,
    cycles: Boolean,
    alphaBackend: String,
    requireValidTriangulation: Boolean,
    requestedMaxDimension: Int,
    maxFiltrationValue: Option[Double],
    witnessVariant: WitnessVariantKind,
    witnessLandmarks: IndexedSeq[Int],
    witnessNu: Int,
    dtmK: Int,
    dtmQ: Double,
    dtmP: Double,
    sparseEpsilon: Double,
    edgeCollapse: Boolean,
    includeZeroLength: Boolean,
    toDouble: C => Double,
    edgeTies: Option[ParallelPackedCohomology.EdgeTies]
  )(using C is Field): PersistenceResult =
    complex match
      case ComplexKind.VR =>
        // Computing H_k needs (k+1)-dimensional chains -- H_k = ker(d_k)/im(d_{k+1}), so with no (k+1)-chains at
        // all there is no way to tell a genuine k-cycle from one that a not-yet-built (k+1)-simplex would have
        // killed. Both `PackedRipserCohomologyEngine` and `PersistenceInChunksEngine` now handle this internally
        // (their own `maxDimension`/`maxDim` constructor parameters mean "top homological degree reported,"
        // fixed at the source -- see .claude/WORKLOG-maxdim-semantics-fix.md), so `engine=Ripser`/`Chunks`
        // both pass `requestedMaxDimension` straight through with no adjustment; `fromBars`'s
        // filter below is a defensive no-op for them now, not load-bearing. `engine=Naive`/`Cohomology` still need
        // the manual `buildDimension = requestedMaxDimension + 1` dance via `PersistenceEngine`'s own adapters
        // below: neither `SimplicialHomologyEngine` nor `CellularCohomologyEngine` has a `maxDimension` of its
        // own at all -- the cap lives entirely in the stream each is handed.
        // `edgeCollapse` replaces the metric space every engine branch below consumes (including `engine=ripser`'s
        // own direct `PackedRipserCohomologyEngine(collapsedMetricSpace, ...)` call, which takes a metric space,
        // not a stream) -- one swap here benefits every engine uniformly, the same "wire once" shape the boundary
        // matrix below already uses for a different property of the complex. `maxFiltrationValue` is passed
        // straight through to `EdgeCollapse.collapse` too: a truncated collapse (only edges within that bound
        // ever considered) composes correctly with the SAME bound applied again below when building the actual
        // stream -- see `EdgeCollapse`'s own doc for why restricting twice to the same bound is safe.
        val collapsedMetricSpace: FiniteMetricSpace[Int] =
          if edgeCollapse then EdgeCollapse.collapse(metricSpace, maxFiltrationValue) else metricSpace
        // Shared by every engine branch below: the boundary matrix is a property of the complex, not of which
        // reduction algorithm ran over it, so it's built ONCE here (the same construction engine=Naive/Cohomology
        // already need below) and reused -- see `buildBoundaryMatrix`'s own doc.
        val vrCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val vrStreamForBoundary = vrStream(collapsedMetricSpace, maxFiltrationValue, requestedMaxDimension)
        val vrBoundaryMatrixOf =
          () =>
            buildBoundaryMatrix[Simplex[Int], C](
              vrStreamForBoundary.iterator.toIndexedSeq,
              vrCellVertices,
              toDouble,
              vrStreamForBoundary.filtrationValue
            )

        engine match
          case EngineKind.Ripser =>
            // Backed by PackedRipserCohomologyEngine, not RipserCohomologyEngine -- see CLAUDE.md and that
            // class's own doc: same algorithm, measured faster and far leaner on memory. RipserCohomologyEngine
            // stays in the codebase only as PackedRipserCohomologyEngine's cross-validation test oracle, not as
            // a second production option. Doesn't go through `PersistenceEngine`: it consumes a metric space
            // directly, not a stream -- see that trait's own doc for why this is an honest asymmetry.
            // `edgeTies`: the engine reads each edge's rank in that order in place of its length (so a simplex is
            // ordered by its last edge), and its bars are read back in lengths.
            val ranked = edgeTies.map(edgeRanked(collapsedMetricSpace, maxFiltrationValue, _))
            val ctx = PackedRipserCohomologyEngine[C](
              ranked.getOrElse(collapsedMetricSpace),
              requestedMaxDimension,
              maxFiltrationValue = ranked.map(_.limit).orElse(maxFiltrationValue)
            )
            // A packed bar's annotation is keyed by DiameterIndex, which carries a combinatorial index but not its
            // own vertex count -- unlike Simplex[Int]'s `.underlying`, decoding needs `size` from outside. Every
            // cell in one bar's cocycle is a simplex of the SAME dimension as the bar itself (`bar.dim`), so
            // `dim + 1` (vertex count) is exactly the `size` `vertices` needs -- known from the bar, not
            // guessed.
            val packedBars =
              if cycles then ctx.persistentHomology(includeZeroLength = includeZeroLength)
              else ctx.persistentCohomology(includeZeroLength = includeZeroLength)
            fromBars[ctx.DiameterIndex, C](
              ranked.fold(packedBars)(inLengths(_, packedBars, includeZeroLength)),
              (dim, cell) => ctx.vertices(cell, dim + 1),
              toDouble,
              requestedMaxDimension,
              vrBoundaryMatrixOf
            )
          case EngineKind.Naive =>
            // EnumeratingCofaceSimplexStream has no dimension cap of its own (only a filtration-value one) --
            // LimitedCofaceSimplexStream is what actually enforces a dimension cap, the same wrapping
            // RipserCohomologySpec's own naiveBars helper uses. Reuses vrStreamForBoundary directly -- an
            // identical construction to what this branch built for itself before the boundary matrix existed.
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(vrStreamForBoundary, includeZeroLength = includeZeroLength),
              vrCellVertices,
              toDouble,
              requestedMaxDimension,
              vrBoundaryMatrixOf
            )
          case EngineKind.Chunks =>
            // barcodeAt, not diagramAt: CellularPersistenceInChunksEngine now records a REAL representative for
            // every bar (any dimension <= requestedMaxDimension), via the SAME fromBars/Option[Chain] path
            // Ripser/Naive already use above -- see PersistenceEngine's own doc for how (it reuses this class's
            // OWN already-computed reduction state -- boundaries/cleared/paired/killer -- incrementally, via
            // vcolOf, rather than delegating to a second independent engine) and .claude/CLAUDE.md's
            // coefficients-and-representatives principle.
            val stream = EnumeratingCofaceSimplexStream(collapsedMetricSpace, maxFiltrationValue = maxFiltrationValue)
            fromBars[Simplex[Int], C](
              chunksFor[Simplex[Int], C](requestedMaxDimension, cycles)
                .barcode(stream, includeZeroLength = includeZeroLength),
              vrCellVertices,
              toDouble,
              requestedMaxDimension,
              vrBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            // CellularCohomologyEngine, generic over CellT: OrderedCell -- see
            // .claude/DESIGN-generic-cohomology.md. Same "build one dimension higher, drop it via fromBars"
            // dance as engine=Naive above, for the identical reason (H_k needs (k+1)-dimensional chains); this
            // engine has no maxDim/maxDimension parameter of its own at all (deliberately -- see that class's
            // own doc), so the cap lives entirely in the stream, exactly like engine=Naive. Reuses
            // vrStreamForBoundary directly, same as engine=Naive above.
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(vrStreamForBoundary, includeZeroLength = includeZeroLength),
              vrCellVertices,
              toDouble,
              requestedMaxDimension,
              vrBoundaryMatrixOf
            )
          case EngineKind.FastCubical | EngineKind.FastAlpha =>
            // dispatch() already rejects both of these for complex=vr before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=vr")
      case ComplexKind.Alpha =>
        // `requestedMaxDimension` is the top homological degree here too, as in the Persistence verb: the stream holds
        // simplices up to one dimension above it (the scaffolding H_k needs), which `fromBars` drops, and DQP builds
        // nothing higher. A complex of ambient dimension 10 has simplices to dimension 10, which nobody asking for
        // degrees up to 2 should pay for. `engine=fast-alpha` takes the whole triangulation and keeps the degrees up
        // to `requestedMaxDimension`.
        val pts = points.getOrElse(
          throw new IllegalArgumentException(
            "complex=alpha requires point coordinates -- use computeFromPoints, not computeFromDistanceMatrix"
          )
        )
        if engine == EngineKind.FastAlpha && maxFiltrationValue.isDefined then
          throw new IllegalArgumentException(
            "engine=fast-alpha computes the whole alpha complex, so it does not take maxFiltrationValue: leave " +
              "maxFiltrationValue out, or use engine=cohomology or engine=naive for the complex up to that radius."
          )
        // With maxFiltrationValue, alphaBackend=default builds the complex up to that radius with whichever of a
        // triangulation and DQP is expected to be faster (AlphaShapes.prefersDQP); the same complex in general position.
        // Without one: up to the minimum enclosing radius, past which nothing is born, as the Persistence verb does
        // (Infinity gives the whole complex), with DQP instead when the degree cap is low in high dimension
        // (AlphaShapes.prefersDQPAtEnclosingRadius). engine=fast-alpha takes the whole triangulation.
        val alphaPoints = pts.toIndexedSeq
        val alphaStream =
          if engine == EngineKind.FastAlpha then
            AlphaShapes(alphaPoints, AlphaBackend.parse(alphaBackend), requireValidTriangulation, maxFiltrationValue)
          else
            AlphaShapes.upToEnclosingRadius(
              alphaPoints,
              AlphaBackend.parse(alphaBackend),
              requireValidTriangulation,
              maxFiltrationValue,
              requestedMaxDimension
            )
        val alphaTruncated = Truncated(alphaStream, requestedMaxDimension)
        val alphaCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val alphaBoundaryMatrixOf =
          () =>
            buildBoundaryMatrix[Simplex[Int], C](
              alphaTruncated.iterator.toIndexedSeq,
              alphaCellVertices,
              toDouble,
              alphaTruncated.filtrationValue
            )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(alphaTruncated, includeZeroLength = includeZeroLength),
              alphaCellVertices,
              toDouble,
              requestedMaxDimension,
              alphaBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles).barcode(alphaTruncated, includeZeroLength = includeZeroLength),
              alphaCellVertices,
              toDouble,
              requestedMaxDimension,
              alphaBoundaryMatrixOf
            )
          case EngineKind.FastAlpha =>
            // Pattern-matched, not a string check on alphaBackend directly: alphaBackend="default" ALSO
            // resolves to a Delaunay triangulation without a radius (see AlphaShapes.apply's own dispatch), so
            // checking the actual constructed type is what correctly accepts that case too.
            alphaStream match
              case helix: DelaunayAlphaShapes =>
                if helix.ambientDimension < 2 then
                  throw new IllegalArgumentException(
                    s"engine=fast-alpha requires ambient dimension >= 2, got a " +
                      s"${helix.ambientDimension}-dimensional point cloud. Use engine=naive, engine=chunks, or " +
                      s"engine=cohomology instead."
                  )
                // FastAlphaHomologyEngine's own FastAlphaTriangulationException (a rare, real HelixDelaunay
                // triangulation limitation; never raised on BowyerWatsonDelaunay -- see that class's own doc) is deliberately NOT caught and
                // rewrapped here: its own message is already written for an unsuspecting MATLAB/CLI caller,
                // not just a Scala developer, the same way NoIntegerCocycleException's own message already is
                // for circularCoordinates -- catching and re-throwing a DIFFERENT exception here would only
                // lose the original's own stack trace for no benefit.
                fromBars[Simplex[Int], C](
                  FastAlphaHomologyEngine[C]().persistentHomology(
                    helix,
                    includeZeroLength = includeZeroLength,
                    maxDimension = requestedMaxDimension
                  ),
                  alphaCellVertices,
                  toDouble,
                  requestedMaxDimension,
                  alphaBoundaryMatrixOf
                )
              case _ =>
                throw new IllegalArgumentException(
                  s"engine=fast-alpha requires a Delaunay triangulation (alphaBackend=default, bowyer-watson " +
                    "or helix): FastAlphaHomologyEngine cannot consume DQP's output -- got " +
                    s"alphaBackend=$alphaBackend."
                )
          case EngineKind.Ripser | EngineKind.Chunks | EngineKind.FastCubical =>
            // dispatch() already rejects all of these for complex=alpha before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=alpha")
      case ComplexKind.Cech =>
        // Cech grows unboundedly in dimension just like VR -- unlike alpha/cubical, its own top dimension is NOT
        // naturally bounded (a Cech complex over n points can, in principle, reach an (n-1)-simplex) -- so it needs
        // the SAME "build one dimension higher than requested, then drop it" dance the VR case above uses, for the
        // identical reason: H_k needs (k+1)-dimensional chains to tell a genuine k-cycle from one a not-yet-built
        // (k+1)-simplex would have killed. `maxFiltrationValue` here is in CECH RADIUS units (see class doc above),
        // not a VR diameter -- `CechCofaceSimplexStream` consumes it directly, no doubling.
        val pts = points.getOrElse(
          throw new IllegalArgumentException(
            "complex=cech requires point coordinates -- use computeFromPoints, not computeFromDistanceMatrix"
          )
        )
        val euclideanMetricSpace = EuclideanMetricSpace(pts)
        val cechCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val cechStreamForBoundary = LimitedCofaceSimplexStream(
          CechCofaceSimplexStream(euclideanMetricSpace, maxFiltrationValue = maxFiltrationValue),
          requestedMaxDimension + 1
        )
        val cechBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            cechStreamForBoundary.iterator.toIndexedSeq,
            cechCellVertices,
            toDouble,
            cechStreamForBoundary.filtrationValue
          )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(cechStreamForBoundary, includeZeroLength = includeZeroLength),
              cechCellVertices,
              toDouble,
              requestedMaxDimension,
              cechBoundaryMatrixOf
            )
          case EngineKind.Chunks =>
            // CellularPersistenceInChunksEngine handles the "+1" dance internally (its own maxDim constructor
            // parameter means "top reported degree," fixed at the source -- see .claude/WORKLOG-maxdim-semantics-
            // fix.md), and CechCofaceSimplexStream's own iterateDimension is already naturally bounded (inherited
            // from RipserCofaceSimplexStream's `d < metricSpace.size` guard), so no LimitedCofaceSimplexStream
            // wrapping is needed here -- mirroring engine=Chunks's own complex=vr case above exactly. Cross-
            // validated against the naive engine directly on Cech streams in CechStreamSpec (not assumed to carry
            // over from VR/cubical/simplicial-set validation, since this combination had never been exercised
            // before).
            val stream = CechCofaceSimplexStream(euclideanMetricSpace, maxFiltrationValue = maxFiltrationValue)
            fromBars[Simplex[Int], C](
              chunksFor[Simplex[Int], C](requestedMaxDimension, cycles)
                .barcode(stream, includeZeroLength = includeZeroLength),
              cechCellVertices,
              toDouble,
              requestedMaxDimension,
              cechBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            // Same shape as engine=Naive above for complex=cech -- Cech's top dimension is not naturally
            // bounded, so the same "build one dimension higher via LimitedCofaceSimplexStream, drop it via
            // fromBars" dance applies, for the identical reason as complex=vr's own engine=Cohomology branch.
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(cechStreamForBoundary, includeZeroLength = includeZeroLength),
              cechCellVertices,
              toDouble,
              requestedMaxDimension,
              cechBoundaryMatrixOf
            )
          case EngineKind.Ripser | EngineKind.FastCubical | EngineKind.FastAlpha =>
            // dispatch() already rejects all of these for complex=cech before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=cech")
      case ComplexKind.DtmRips =>
        // Just as unboundedly deep as complex=vr/complex=cech -- the same "build one dimension higher, drop it"
        // dance for engine=Naive/Cohomology, for the identical reason (H_k needs (k+1)-dimensional chains).
        // Unlike complex=alpha/complex=cech, needs no real coordinates -- DistanceToMeasure only needs a
        // FiniteMetricSpace, so this works from computeFromDistanceMatrix too (BruteForce k-NN, not VantagePointQuery:
        // metricSpace here may not obey the triangle inequality -- see DistanceToMeasure's own doc).
        val f = DistanceToMeasure(metricSpace, dtmK, dtmQ)
        val dtmStream = DtmRipsSimplexStream(metricSpace, f, dtmP, maxFiltrationValue = maxFiltrationValue)
        val dtmCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val dtmStreamForBoundary = LimitedCofaceSimplexStream(dtmStream, requestedMaxDimension + 1)
        val dtmBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            dtmStreamForBoundary.iterator.toIndexedSeq,
            dtmCellVertices,
            toDouble,
            dtmStreamForBoundary.filtrationValue
          )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(dtmStreamForBoundary, includeZeroLength = includeZeroLength),
              dtmCellVertices,
              toDouble,
              requestedMaxDimension,
              dtmBoundaryMatrixOf
            )
          case EngineKind.Chunks =>
            fromBars[Simplex[Int], C](
              chunksFor[Simplex[Int], C](requestedMaxDimension, cycles)
                .barcode(dtmStream, includeZeroLength = includeZeroLength),
              dtmCellVertices,
              toDouble,
              requestedMaxDimension,
              dtmBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(dtmStreamForBoundary, includeZeroLength = includeZeroLength),
              dtmCellVertices,
              toDouble,
              requestedMaxDimension,
              dtmBoundaryMatrixOf
            )
          case EngineKind.Ripser | EngineKind.FastCubical | EngineKind.FastAlpha =>
            // dispatch() already rejects all of these for complex=dtm-rips before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=dtm-rips")
      case ComplexKind.SparseRips =>
        // Just as unboundedly deep as complex=vr/complex=cech/complex=dtm-rips -- the same "build one dimension
        // higher, drop it" dance for engine=Naive/Cohomology, for the identical reason (H_k needs (k+1)-dimensional
        // chains). Needs no real coordinates -- SheehyRipsSimplexStream only needs a FiniteMetricSpace (the
        // greedy permutation it builds on is purely metric), so this works from computeFromDistanceMatrix too.
        // maxFiltrationValue is passed straight through: SheehyRipsSimplexStream's own constructor always clamps
        // it to maxFiniteFiltrationValue regardless (see that class's own doc), so there is no separate "resolve
        // the omitted-key default here" step the way complex=vr/complex=cech need.
        val sparseStream = SheehyRipsSimplexStream(metricSpace, sparseEpsilon, maxFiltrationValue = maxFiltrationValue)
        val sparseCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val sparseStreamForBoundary = LimitedCofaceSimplexStream(sparseStream, requestedMaxDimension + 1)
        val sparseBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            sparseStreamForBoundary.iterator.toIndexedSeq,
            sparseCellVertices,
            toDouble,
            sparseStreamForBoundary.filtrationValue
          )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(sparseStreamForBoundary, includeZeroLength = includeZeroLength),
              sparseCellVertices,
              toDouble,
              requestedMaxDimension,
              sparseBoundaryMatrixOf
            )
          case EngineKind.Chunks =>
            fromBars[Simplex[Int], C](
              chunksFor[Simplex[Int], C](requestedMaxDimension, cycles)
                .barcode(sparseStream, includeZeroLength = includeZeroLength),
              sparseCellVertices,
              toDouble,
              requestedMaxDimension,
              sparseBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(sparseStreamForBoundary, includeZeroLength = includeZeroLength),
              sparseCellVertices,
              toDouble,
              requestedMaxDimension,
              sparseBoundaryMatrixOf
            )
          case EngineKind.Ripser | EngineKind.FastCubical | EngineKind.FastAlpha =>
            // dispatch() already rejects all of these for complex=sparse-rips before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=sparse-rips")
      case ComplexKind.DtmAlpha =>
        // Built to one dimension above `requestedMaxDimension`, like complex=alpha -- see that case's own comment.
        val pts = points.getOrElse(
          throw new IllegalArgumentException(
            "complex=dtm-alpha requires point coordinates -- use computeFromPoints, not computeFromDistanceMatrix"
          )
        )
        val ac =
          AlphaComplexDQP.dtm(
            pts,
            dtmK,
            Double.PositiveInfinity,
            math.min(pts.headOption.map(_.length).getOrElse(0), requestedMaxDimension + 1),
            dtmQ
          )
        val dtmAlphaStream = AlphaComplexDQPStream(pts, ac)
        val dtmAlphaCellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
        val dtmAlphaBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            dtmAlphaStream.iterator.toIndexedSeq,
            dtmAlphaCellVertices,
            toDouble,
            dtmAlphaStream.filtrationValue
          )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(dtmAlphaStream, includeZeroLength = includeZeroLength),
              dtmAlphaCellVertices,
              toDouble,
              requestedMaxDimension,
              dtmAlphaBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles).barcode(dtmAlphaStream, includeZeroLength = includeZeroLength),
              dtmAlphaCellVertices,
              toDouble,
              requestedMaxDimension,
              dtmAlphaBoundaryMatrixOf
            )
          case EngineKind.Ripser | EngineKind.Chunks | EngineKind.FastCubical | EngineKind.FastAlpha =>
            // dispatch() already rejects all of these for complex=dtm-alpha before computeGeneric is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for complex=dtm-alpha")
      case ComplexKind.Witness =>
        computeWitnessFromLandmarks[C](
          metricSpace,
          witnessLandmarks,
          witnessVariant,
          engine,
          cycles,
          witnessNu,
          requestedMaxDimension,
          maxFiltrationValue,
          includeZeroLength,
          toDouble
        )

  /** The witness complex's persistence for a resolved landmark set, shared by the one-shot and two-step paths. Its
    * cells are over landmark numbers `0 until landmarks.size`; `cellVertices` maps them back to point numbers. Both
    * variants are built one dimension above `requestedMaxDimension` for the naive and cohomology engines, which
    * `fromBars` drops.
    */
  private def computeWitnessFromLandmarks[C](
    metricSpace: FiniteMetricSpace[Int],
    landmarks: IndexedSeq[Int],
    witnessVariant: WitnessVariantKind,
    engine: EngineKind,
    cycles: Boolean,
    nu: Int,
    requestedMaxDimension: Int,
    maxFiltrationValue: Option[Double],
    includeZeroLength: Boolean,
    toDouble: C => Double
  )(using C is Field): PersistenceResult =
    val cellVertices: (Int, Simplex[Int]) => Array[Int] =
      (_, cell) => cell.underlying.toArray.map(landmarks)
    witnessVariant match
      case WitnessVariantKind.Lazy =>
        // Shared across all four engine branches below, same reasoning as complex=vr's own vrBoundaryMatrixOf.
        val lazyStreamForBoundary = LimitedCofaceSimplexStream(
          LazyWitnessSimplexStream(metricSpace, landmarks, nu, maxFiltrationValue = maxFiltrationValue),
          requestedMaxDimension + 1
        )
        val lazyBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            lazyStreamForBoundary.iterator.toIndexedSeq,
            cellVertices,
            toDouble,
            lazyStreamForBoundary.filtrationValue
          )
        engine match
          case EngineKind.Ripser =>
            // The lazy witness complex IS a flag complex under WitnessMetricSpace's own "distance" -- exactly
            // the case PackedRipserCohomologyEngine is proven for (any FiniteMetricSpace[Int] diameter), not
            // VR-specific at all despite the class's own name -- see WitnessMetricSpace's own doc and
            // WitnessStreamSpec's direct cross-check against the naive engine.
            val geometry = WitnessGeometry(metricSpace, landmarks)
            val wms = WitnessMetricSpace(geometry, nu)
            val ctx =
              PackedRipserCohomologyEngine[C](wms, requestedMaxDimension, maxFiltrationValue = maxFiltrationValue)
            fromBars[ctx.DiameterIndex, C](
              if cycles then ctx.persistentHomology(includeZeroLength = includeZeroLength)
              else ctx.persistentCohomology(includeZeroLength = includeZeroLength),
              (dim, cell) => ctx.vertices(cell, dim + 1).map(landmarks),
              toDouble,
              requestedMaxDimension,
              lazyBoundaryMatrixOf
            )
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles).barcode(lazyStreamForBoundary, includeZeroLength = includeZeroLength),
              cellVertices,
              toDouble,
              requestedMaxDimension,
              lazyBoundaryMatrixOf
            )
          case EngineKind.Chunks =>
            // No LimitedCofaceSimplexStream wrapping needed -- PersistenceInChunksEngine handles the "+1"
            // dance internally, and LazyWitnessSimplexStream's own iterateDimension is already naturally
            // bounded (inherited from RipserCofaceSimplexStream), mirroring complex=cech's own chunks case.
            val stream = LazyWitnessSimplexStream(metricSpace, landmarks, nu, maxFiltrationValue = maxFiltrationValue)
            fromBars[Simplex[Int], C](
              chunksFor[Simplex[Int], C](requestedMaxDimension, cycles)
                .barcode(stream, includeZeroLength = includeZeroLength),
              cellVertices,
              toDouble,
              requestedMaxDimension,
              lazyBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(lazyStreamForBoundary, includeZeroLength = includeZeroLength),
              cellVertices,
              toDouble,
              requestedMaxDimension,
              lazyBoundaryMatrixOf
            )
          case EngineKind.FastCubical | EngineKind.FastAlpha =>
            // Both dispatch() (one-shot) and dispatchWitnessFromLandmarks (step 2) already reject both of these
            // via resolveWitnessEngine before this method is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for witnessVariant=lazy")
      case WitnessVariantKind.General =>
        // Not a flag complex -- minimumEnclosingRadius is not a valid truncation here (see
        // WitnessCofaceSimplexStream's own doc), so an unset maxFiltrationValue means +Infinity,
        // NOT "fall back to the metric space's own enclosing radius" the way every other complex above does.
        val geometry = WitnessGeometry(metricSpace, landmarks)
        val resolvedMaxFiltrationValue = maxFiltrationValue.getOrElse(Double.PositiveInfinity)
        val generalStreamForBoundary = LimitedCofaceSimplexStream(
          WitnessCofaceSimplexStream(geometry, resolvedMaxFiltrationValue),
          requestedMaxDimension + 1
        )
        val generalBoundaryMatrixOf = () =>
          buildBoundaryMatrix[Simplex[Int], C](
            generalStreamForBoundary.iterator.toIndexedSeq,
            cellVertices,
            toDouble,
            generalStreamForBoundary.filtrationValue
          )
        engine match
          case EngineKind.Naive =>
            fromBars[Simplex[Int], C](
              naiveFor[Simplex[Int], C](cycles)
                .barcode(generalStreamForBoundary, includeZeroLength = includeZeroLength),
              cellVertices,
              toDouble,
              requestedMaxDimension,
              generalBoundaryMatrixOf
            )
          case EngineKind.Cohomology =>
            fromBars[Simplex[Int], C](
              cohomologyFor[Simplex[Int], C](cycles)
                .barcode(generalStreamForBoundary, includeZeroLength = includeZeroLength),
              cellVertices,
              toDouble,
              requestedMaxDimension,
              generalBoundaryMatrixOf
            )
          case EngineKind.Ripser | EngineKind.Chunks | EngineKind.FastCubical | EngineKind.FastAlpha =>
            // Both dispatch() (one-shot) and dispatchWitnessFromLandmarks (step 2) already reject these via
            // resolveWitnessEngine before this method is ever reached.
            throw new IllegalArgumentException(s"engine=$engine is not offered for witnessVariant=general")

  /** Step 2 of the two-step witness recipe: `computeFromPointsAndLandmarks`/`computeFromDistanceMatrixAndLandmarks`
    * both parse their own (strict-allowlist) options here, then delegate to `computeWitnessFromLandmarks` -- the same
    * core the one-shot `dispatch`/`computeGeneric` path uses, just with `landmarks` supplied directly instead of
    * resolved from `numLandmarks`/`landmarkSelector`.
    */
  private def dispatchWitnessFromLandmarks(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    landmarks: IndexedSeq[Int]
  ): PersistenceResult =
    val threshold = parseThresholdSpec(opts)
    withThreads(opts)(
      threshold(dispatchWitnessFromLandmarksFull(opts, metricSpace, landmarks), metricSpace.minimumEnclosingRadius)
    )

  private def dispatchWitnessFromLandmarksFull(
    opts: Map[String, String],
    metricSpace: FiniteMetricSpace[Int],
    landmarks: IndexedSeq[Int]
  ): PersistenceResult =
    parseWitnessComplexOption(opts)
    val witnessVariant = resolveWitnessVariant(opts)
    val engine = resolveWitnessEngine(opts, witnessVariant)
    val cycles = wantsCycles(opts, engine)
    val nu = resolveWitnessNu(opts)
    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(2)
    val maxFiltrationValue: Option[Double] =
      opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    dispatchByField(opts) { [C] => (toDouble: C => Double) =>
      computeWitnessFromLandmarks[C](
        metricSpace,
        landmarks,
        witnessVariant,
        engine,
        cycles,
        nu,
        maxDimension,
        maxFiltrationValue,
        wantsZeroLength(opts),
        toDouble
      )
    }

  // ---------------------------------------------------------------------------------------------------------------
  // dispatch for computeFromRelation -- a separate function from dispatch/computeGeneric above (not a new
  // "complex" branch inside them) because a Dowker relation carries no FiniteMetricSpace[Int]/point cloud at all,
  // the type dispatch()/computeGeneric are built around (same reason dispatchCubical below is separate).
  // ---------------------------------------------------------------------------------------------------------------

  private def dispatchDowker(opts: Map[String, String], relation: Array[Array[Double]]): PersistenceResult =
    val threshold = parseThresholdSpec(opts)
    withThreads(opts)(threshold(dispatchDowkerFull(opts, relation), valueRange(relation.iterator.flatten)))

  private def dispatchDowkerFull(opts: Map[String, String], relation: Array[Array[Double]]): PersistenceResult =
    val engine = EngineKind.parse(opts.getOrElse("engine", "cohomology"))
    val cycles = wantsCycles(opts, engine)
    if engine == EngineKind.FastCubical then
      throw new IllegalArgumentException(
        "engine=fast-cubical is not offered for computeFromRelation: FastCubicalHomologyEngine is specialized " +
          "to CubicalGridStream and has no notion of a Dowker complex at all."
      )
    if engine == EngineKind.FastAlpha then
      throw new IllegalArgumentException(
        "engine=fast-alpha is not offered for computeFromRelation: FastAlphaHomologyEngine is specialized to " +
          "a Delaunay triangulation and has no notion of a Dowker complex at all."
      )
    if engine == EngineKind.Ripser then
      throw new IllegalArgumentException(
        "engine=ripser cannot be used with computeFromRelation: the Dowker complex is not a flag complex in " +
          "general, so the Ripser engine does not apply. Use engine=naive or engine=cohomology."
      )
    if engine == EngineKind.Chunks then
      throw new IllegalArgumentException(
        "engine=chunks is not offered for computeFromRelation -- use engine=naive or engine=cohomology " +
          "(same status complex=witness/witnessVariant=general has)."
      )
    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(2)
    val maxFiltrationValue: Option[Double] =
      opts.get("maxfiltrationvalue").map(parseDoubleOption("maxFiltrationValue", _))
    val dual = opts.get("dual").exists(v => parseBooleanOption("dual", v))
    val onColumns = opts.get("representativeson").map(_.toLowerCase) match
      case None            => dual
      case Some("rows")    => false
      case Some("columns") => true
      case Some(other)     =>
        throw new IllegalArgumentException(s"representativesOn must be 'rows' or 'columns', got '$other'")
    val liftRepresentatives = onColumns != dual
    dispatchByField(opts) { [C] => (toDouble: C => Double) =>
      computeDowker[C](
        relation,
        engine,
        cycles,
        maxDimension,
        maxFiltrationValue,
        dual,
        liftRepresentatives,
        wantsZeroLength(opts),
        toDouble
      )
    }

  /** The Dowker complex is not a flag complex, so the enclosing radius is no cutoff: an unset `maxFiltrationValue` is
    * `Infinity`. Built one dimension above `requestedMaxDimension`, which `fromBars` drops.
    */
  private def computeDowker[C](
    relation: Array[Array[Double]],
    engine: EngineKind,
    cycles: Boolean,
    requestedMaxDimension: Int,
    maxFiltrationValue: Option[Double],
    dual: Boolean,
    liftRepresentatives: Boolean,
    includeZeroLength: Boolean,
    toDouble: C => Double
  )(using C is Field): PersistenceResult =
    val geometry =
      val base = DowkerGeometry(relation)
      if dual then base.dual else base
    val resolvedMaxFiltrationValue = maxFiltrationValue.getOrElse(Double.PositiveInfinity)
    // representativesOn the other side: each cycle carried there by Dowker's chain map, each cocycle by its transpose
    // (on the other side's cells below the bar's death, or below the threshold for a bar that does not die); the bar's
    // cells stay those of the complex built, like the boundary matrix.
    def onTheSideAsked(bars: List[PersistenceBar[Double, Chain[Simplex[Int], C]]]) =
      if !liftRepresentatives then bars
      else if cycles then bars.map(bar => bar.copy(annotation = bar.annotation.map(geometry.lift(_))))
      else
        bars.map { bar =>
          val before = if bar.death.isPosInfinity then Math.nextUp(resolvedMaxFiltrationValue) else bar.death
          bar.copy(annotation = bar.annotation.map(geometry.liftCocycle(_, before)))
        }
    val cellVertices: (Int, Simplex[Int]) => Array[Int] = (_, cell) => cell.underlying.toArray
    val streamForBoundary = LimitedCofaceSimplexStream(
      DowkerCofaceSimplexStream(geometry, resolvedMaxFiltrationValue),
      requestedMaxDimension + 1
    )
    val boundaryMatrixOf = () =>
      buildBoundaryMatrix[Simplex[Int], C](
        streamForBoundary.iterator.toIndexedSeq,
        cellVertices,
        toDouble,
        streamForBoundary.filtrationValue
      )
    engine match
      case EngineKind.Naive =>
        fromBars[Simplex[Int], C](
          onTheSideAsked(
            naiveFor[Simplex[Int], C](cycles).barcode(streamForBoundary, includeZeroLength = includeZeroLength)
          ),
          cellVertices,
          toDouble,
          requestedMaxDimension,
          boundaryMatrixOf
        )
      case EngineKind.Cohomology =>
        fromBars[Simplex[Int], C](
          onTheSideAsked(
            cohomologyFor[Simplex[Int], C](cycles).barcode(streamForBoundary, includeZeroLength = includeZeroLength)
          ),
          cellVertices,
          toDouble,
          requestedMaxDimension,
          boundaryMatrixOf
        )
      case EngineKind.Ripser | EngineKind.Chunks | EngineKind.FastCubical | EngineKind.FastAlpha =>
        // dispatchDowker already rejects every one of these before this method is ever reached.
        throw new IllegalArgumentException(s"engine=$engine is not offered for computeFromRelation")

  // ---------------------------------------------------------------------------------------------------------------
  // dispatch for computeFromCubicalImage/computeFromImage -- a separate function from dispatch/computeGeneric
  // above (not a new "complex" branch inside them) because a cubical grid carries no FiniteMetricSpace[Int] at
  // all, the type dispatch()/computeGeneric are built around.
  // ---------------------------------------------------------------------------------------------------------------

  private def dispatchCubical(
    opts: Map[String, String],
    stream: CubicalGridStream,
    valueRangeOfImage: => Double
  ): PersistenceResult =
    val threshold = parseThresholdSpec(opts)
    withThreads(opts)(threshold(dispatchCubicalFull(opts, stream), valueRangeOfImage))

  private def dispatchCubicalFull(opts: Map[String, String], stream: CubicalGridStream): PersistenceResult =
    val engine =
      EngineKind.parse(
        opts.getOrElse(
          "engine",
          if stream.ambientDim >= 2 && !opts.get("representativetype").exists(_.equalsIgnoreCase("cocycles"))
          then "fast-cubical"
          else "cohomology"
        )
      )
    val cycles = wantsCycles(opts, engine)
    if engine == EngineKind.Ripser then
      throw new IllegalArgumentException(
        "engine=ripser cannot be used for a cubical complex: PackedRipserCohomologyEngine is specialized to " +
          "Simplex[Int] Vietoris-Rips complexes and has no notion of a cubical complex at all. Use engine=naive, " +
          "engine=chunks, engine=cohomology, or (ambient dimension 2 only) engine=fast-cubical."
      )
    if engine == EngineKind.FastAlpha then
      throw new IllegalArgumentException(
        "engine=fast-alpha cannot be used for a cubical complex: FastAlphaHomologyEngine is specialized to " +
          "a Delaunay triangulation and has no notion of a cubical complex at all. Use engine=fast-cubical for a cubical " +
          "grid's own fast engine, or engine=naive/chunks/cohomology otherwise."
      )
    // FastCubicalHomologyEngine's own `require` throws IllegalArgumentException too, but with a message written
    // for a library caller who already has a `CubicalGridStream` in hand, not a MATLAB/CLI caller who only
    // supplied a `shape`/`flatValues` array -- catching it here first gives an error that names the actual
    // option/argument to change. ambientDim < 2 is the only remaining rejection (a degenerate 1-axis "image"):
    // ambientDim >= 3 is the hybrid path (.claude/DESIGN-fast-engines-hybrid-middle-dimensions.md), no longer
    // rejected here at all -- see that note for why there's no principled place to draw a NEW hardcoded ceiling
    // (chunks, which the hybrid path hands the residual middle dimensions to, is already fully general over d).
    if engine == EngineKind.FastCubical && stream.ambientDim < 2 then
      throw new IllegalArgumentException(
        s"engine=fast-cubical requires ambient dimension >= 2, got a ${stream.ambientDim}-dimensional shape. " +
          s"Use engine=naive, engine=chunks, or engine=cohomology instead."
      )
    // Default: the grid's own ambient dimension, i.e. "give me everything" -- correctly parallel to complex=alpha
    // above (a cubical grid's own top dimension is already naturally bounded, never artificially truncated the
    // way VR/Cech are), NOT to complex=vr's default of 2.
    val maxDimension = opts.get("maxdimension").map(parseIntOption("maxDimension", _)).getOrElse(stream.ambientDim)

    CoefficientKind.parse(opts.getOrElse("field", "z")) match
      case CoefficientKind.Z =>
        val prime = opts.get("prime").map(parseIntOption("prime", _)).getOrElse(FiniteField.DefaultPrime)
        val ff = new FiniteField(prime)
        import ff.given
        computeCubicalGeneric[ff.Fp](stream, engine, cycles, maxDimension, wantsZeroLength(opts), _.toInt.toDouble)
      case CoefficientKind.R =>
        val epsilon = opts.get("epsilon").map(parseDoubleOption("epsilon", _)).getOrElse(1e-9)
        given Double is Field = Field.DoubleApproximated(epsilon)
        computeCubicalGeneric[Double](stream, engine, cycles, maxDimension, wantsZeroLength(opts), identity)
      case CoefficientKind.Q =>
        import Coefficients.Rationals.given
        computeCubicalGeneric[Coefficients.Rational](
          stream,
          engine,
          cycles,
          maxDimension,
          wantsZeroLength(opts),
          _.toDouble
        )

  private def computeCubicalGeneric[C](
    stream: CubicalGridStream,
    engine: EngineKind,
    cycles: Boolean,
    maxDimension: Int,
    includeZeroLength: Boolean,
    toDouble: C => Double
  )(using C is Field): PersistenceResult =
    // cellVertices reports a Cube's own doubled-coordinate encoding, not vertex indices -- see
    // PersistenceResult.cycleVertices's own doc for the decode rule and why this differs from the
    // Simplex[Int]-based complexes above.
    val cellVertices: (Int, Cube) => Array[Int] = (_, cell) => cell.encoded.toArray
    val boundaryMatrixOf =
      () => buildBoundaryMatrix[Cube, C](stream.iterator.toIndexedSeq, cellVertices, toDouble, stream.filtrationValue)
    engine match
      case EngineKind.Naive =>
        // No dimension cap is applied to the stream itself, on purpose, mirroring complex=alpha above: a cubical
        // grid's own chain complex terminates on its own (bounded by its ambient dimension), so it is never
        // artificially cut short the way a VR/Cech complex is -- nothing to build one dimension higher for.
        // CellularHomologyEngine[Cube, ...] has no maxDim of its own at all, same as Simplex[Int].
        fromBars[Cube, C](
          naiveFor[Cube, C](cycles).barcode(stream, includeZeroLength = includeZeroLength),
          cellVertices,
          toDouble,
          maxDimension,
          boundaryMatrixOf
        )
      case EngineKind.Chunks =>
        // Unlike the naive path above, maxDimension IS passed through here as a genuine, correct truncation --
        // CellularPersistenceInChunksEngine handles the "+1" dance internally (see .claude/WORKLOG-maxdim-
        // semantics-fix.md), so this can skip real work for a caller who only wants low-dimensional homology, not
        // just filter what's reported after the fact.
        fromBars[Cube, C](
          chunksFor[Cube, C](maxDimension, cycles).barcode(stream, includeZeroLength = includeZeroLength),
          cellVertices,
          toDouble,
          maxDimension,
          boundaryMatrixOf
        )
      case EngineKind.Cohomology =>
        // Same shape as engine=Naive above: no stream-level dimension cap (a cubical grid's own top dimension
        // is already naturally bounded), CellularCohomologyEngine computes to that natural top dimension, and
        // maxDimension is applied purely as a post-hoc filter via fromBars.
        fromBars[Cube, C](
          cohomologyFor[Cube, C](cycles).barcode(stream, includeZeroLength = includeZeroLength),
          cellVertices,
          toDouble,
          maxDimension,
          boundaryMatrixOf
        )
      case EngineKind.FastCubical =>
        // Called directly, like engine=Ripser below, not through PersistenceEngine[CellT,C]: FastCubicalHomologyEngine
        // is specialized to the concrete CubicalGridStream (its dual-graph construction reads `.shape`/`.ambientDim`/
        // `.topCellValue` directly), not generic over `CellT: OrderedCell` the way naive/chunks/cohomology are -- the
        // same "honest asymmetry" PersistenceEngine's own doc comment already states for Ripser. dispatchCubical
        // already rejected ambientDim < 2 before this is ever reached; maxDimension is passed through to fromBars
        // for real filtering now that ambientDim >= 3 is possible here too (unlike the old ambientDim=2-only
        // engine, where the grid's own natural top dimension was always <= 1 and nothing was ever filtered).
        fromBars[Cube, C](
          FastCubicalHomologyEngine[C]().persistentHomology(stream, includeZeroLength, maxDimension),
          cellVertices,
          toDouble,
          maxDimension,
          boundaryMatrixOf
        )
      case EngineKind.Ripser =>
        // dispatchCubical already rejects this before computeCubicalGeneric is ever reached.
        throw new IllegalArgumentException("engine=ripser is not offered for a cubical complex")
      case EngineKind.FastAlpha =>
        // dispatchCubical already rejects this before computeCubicalGeneric is ever reached.
        throw new IllegalArgumentException("engine=fast-alpha is not offered for a cubical complex")

  // ---------------------------------------------------------------------------------------------------------------
  // barcode/chain -> PersistenceResult conversion
  // ---------------------------------------------------------------------------------------------------------------

  private def endpointToDouble(e: BarcodeEndpoint[Double]): Double = e match
    case PositiveInfinity() => Double.PositiveInfinity
    case NegativeInfinity() => Double.NegativeInfinity
    case OpenEndpoint(v)    => v
    case ClosedEndpoint(v)  => v

  /** `cellVertices(dim, cell)` gives a chain cell's vertex array; it takes the bar's degree `dim` because the Ripser
    * engine's packed cells do not carry their size.
    */
  /** The boundary matrix of `cells` (in filtration order), one column per cell. Built from the same stream the naive
    * engine reads for that complex, whichever engine computed the bars, so it is the same for every `engine`.
    */
  private def buildBoundaryMatrix[CellT: OrderedCell, C: Field](
    cells: Iterable[CellT],
    cellVertices: (Int, CellT) => Array[Int],
    toDouble: C => Double,
    filtrationValue: CellT => Double
  ): BoundaryMatrixData =
    val ordered = cells.toIndexedSeq
    val index: Map[CellT, Int] = ordered.zipWithIndex.toMap
    val columnDims = ordered.map(_.dim).toArray
    val columnVertices = Array.tabulate(ordered.length)(j => cellVertices(columnDims(j), ordered(j)))
    val columnFiltrationValues = ordered.map(filtrationValue).toArray
    val rows = mutable.ArrayBuffer.empty[Int]
    val cols = mutable.ArrayBuffer.empty[Int]
    val values = mutable.ArrayBuffer.empty[Double]
    for (cell, j) <- ordered.zipWithIndex do
      for (faceCell, coefficient) <- cell.boundary[C] do
        rows += index(faceCell)
        cols += j
        values += toDouble(coefficient)
    BoundaryMatrixData(rows.toArray, cols.toArray, values.toArray, columnDims, columnVertices, columnFiltrationValues)

  private def fromBars[CellT, C](
    bars: List[PersistenceBar[Double, Chain[CellT, C]]],
    cellVertices: (Int, CellT) => Array[Int],
    toDouble: C => Double,
    keepDimensionsUpTo: Int,
    boundaryMatrixOf: () => BoundaryMatrixData
  )(using C is Field): PersistenceResult =
    // Drop the top-of-the-built-complex dimension: it was only ever built as scaffolding for the requested
    // dimension below it, and (for the VR engines, which built one dimension higher than requested precisely for
    // this reason -- see computeGeneric) is itself now subject to the exact same truncation artifact, one level
    // up. Reporting it would misrepresent a construction boundary as a genuine (co)homology fact.
    val indexed = bars.filter(_.dim <= keepDimensionsUpTo).toIndexedSeq
    val dims = indexed.map(_.dim).toArray
    val births = indexed.map(b => endpointToDouble(b.lower)).toArray
    val deaths = indexed.map(b => endpointToDouble(b.upper)).toArray
    val cycleProvider: Int => (Array[Array[Int]], Array[Double]) = i =>
      val dim = indexed(i).dim
      indexed(i).annotation match
        case Some(chain) =>
          // `terms` is one entry per cell, in cell order: the vertices and the coefficients are two reads of this
          // provider (`cycleVertices(i)`, `cycleCoefficients(i)`), and a heap's own order after `collapseAll` is not
          // the same from one call to the next, which paired a coefficient with another cell's vertices.
          val items = chain.terms
          (items.map(t => cellVertices(dim, t._1)).toArray, items.map(t => toDouble(t._2)).toArray)
        case None =>
          throw new UnsupportedOperationException(
            s"no representative chain was recorded for bar $i; every engine records one for every bar, so this " +
              "indicates a bug in the engine that produced this result, not an expected gap"
          )
    // The bar's cells: of its dimension (the Ripser engine's packed cells need it to be decoded), and one up.
    val cellProvider: Int => (Array[Int], Array[Int]) = i =>
      indexed(i).cells match
        case Some(Involution.Pair(dim, born, died)) =>
          (
            cellVertices(dim, born.asInstanceOf[CellT]),
            died.fold(Array.emptyIntArray)(cell => cellVertices(dim + 1, cell.asInstanceOf[CellT]))
          )
        case None => PersistenceResult.noCells(i)
    new PersistenceResult(
      dims,
      births,
      deaths,
      cycleProvider,
      boundaryMatrixOf,
      Array.range(0, dims.length),
      0.0,
      None,
      cellProvider
    )
