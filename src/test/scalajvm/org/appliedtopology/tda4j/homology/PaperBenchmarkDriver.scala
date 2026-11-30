package org.appliedtopology.tda4j

import java.io.{BufferedInputStream, DataInputStream, FileInputStream, PrintWriter}
import java.lang.management.{ManagementFactory, MemoryType}
import java.nio.{ByteBuffer, ByteOrder}
import scala.jdk.CollectionConverters.ListHasAsScala

/** TDA4j's side of the cross-platform benchmark (`bench/`, `.claude/PLAN-paper.md` §3). One computation per JVM: read
  * the input once, run `warmup` untimed and `trials` timed computations through the public `Persistence` verb (or a
  * named engine), print one JSON line with the timings, and write the last barcode as `dim<TAB>birth<TAB>death`.
  *
  * {{{
  * java -cp $CP org.appliedtopology.tda4j.PaperBenchmarkDriver task=vr input=sphere.txt format=points dim=2 \
  *   [threshold=1.8] [p=2] [engine=auto|ripser|cohomology|chunks|naive|fastcubical|fastalpha|fastalpha-top|blocks|parallel] \
  *   [reps=cycles|cocycles|none] [backend=default|bowyer-watson|helix|dqp] [warmup=2] [trials=5] [out=bars.tsv]
  *   [read=true] [hold=seconds] [digest=true] [count=true] [work=true] [threads=N] [facade=true] \
  *   [ties=<edge order>] [order=<block order>]
  * }}}
  *
  *   - `task=vr`: points (`format=points`, one point per line) or a full distance matrix (`format=distance`).
  *   - `task=cubical`: a `.npy` array of float64 in C order (any dimension), sublevel filtration, T-construction (the
  *     array holds the values of the top cells). `construction=V` reads the array as the values of the VERTICES, a cell
  *     born at the largest value of its vertices (the lower star filtration; GUDHI's `vertices=`, CubicalRipser's and
  *     FlashCubical's input): the library has no such input, so the run builds the (2 n - 1)-per-axis T image that
  *     gives every cell that value (`refineVertexValues`, inside the timed region), which has the same persistent
  *     homology and 2^d times the top cells.
  *   - `task=alpha`: points; filtration values are circumradii. `backend=default` (Bowyer-Watson up to 4 dimensions,
  *     Helix above, DQP when `threshold` is small enough), `bowyer-watson`, `helix` or `dqp`. `threshold` is the
  *     largest radius: bars alive at it are essential, and DQP builds only what lies within it; without one every
  *     backend stops at the enclosing radius, as the default row does. `engine=fastalpha` runs on the backend's
  *     triangulation up to degree `dim` and takes no threshold; `engine=fastalpha-top` gives only the top degree d - 1
  *     (one union-find pass, `dim` ignored).
  *   - `task=cech`: points; filtration values are radii (the same barcode as alpha in general position).
  *   - `task=vr engine=parallel [threads=N]`: the block-parallel experiment `ParallelPackedCohomology` (implicit
  *     coboundaries) instead of `Persistence`, bars only (no representatives), on `threads` threads (default: every
  *     processor). Without a threshold it stops at the enclosing radius, as `Persistence` does; the edge table and the
  *     complex are built inside the timed region. `engine=parallel wide=true` uses two-word keys even where one Long
  *     would do (what they cost). The distances are tabulated before the timed region as one row of doubles per point
  *     (8 n^2 bytes, so `--jvm-heap` must hold 29 GB at the limit of 60,000 points). `ties=` and `order=` choose the
  *     order of equal-length edges (`EdgeTies`: `lexicographic`, the default, `reverse-lexicographic`,
  *     `colexicographic`, `reverse-colexicographic`, `shuffled`) and which of two simplices of one block is older
  *     (`BlockOrder`: `larger-index-first`, the default, `smaller-index-first`); `engine=parallelverb` takes both too.
  *     `forest=false` and `streams=false` switch off the column search by the maximal-facet forest (`ForestColumns`)
  *     and the lazy cofacet streams (`CofacetStream`), for an A/B against the engine as it was (the bars are
  *     identical).
  *   - `task=vr engine=parallelverb [threads=N]`: the same engine through `Persistence` (`Engine.ParallelRipser`,
  *     cocycles or cycles as `reps` says), on `threads` threads, else on `Parallel.threads` (`sequential=true`: one);
  *     the pool is made inside the timed region.
  *   - `task=vr work=true [ties=..] [order=..] [threads=N] [forest=true]`: the work of the block-parallel engine,
  *     counted: one reduction (`threads` defaults to 1, because the number of column additions can depend on how the
  *     units split), not timed, and one JSON line with, for each degree from 1, the columns, the pivots the degree
  *     below cleared, the apparent pairs, the columns left to reduce and the column additions, and the bars by degree
  *     (`bench/count_work.py`). The engine is the one `Engine.ParallelRipser` runs, on the same ranks and keys. Every
  *     simplex is a column unless `forest=true`, which counts the leaves of the maximal-facet forest as the engine
  *     finds them (`ForestColumns`; the apparent columns are never visited, so `apparent` is 0).
  *   - `task=vr engine=ripser reps=none`: the default one-thread engine (`PackedRipserCohomologyEngine`, what
  *     `Engine.Auto` picks on one thread) without representatives: the pairing alone, with no reduction log kept and no
  *     cocycle expanded (`pairedCohomology(cocycles = false)`), through the same metric space the verb builds, so its
  *     time set beside `engine=auto reps=cocycles` is what the representatives cost, and beside `engine=parallel` the
  *     cost of the block order (that one tabulates its distances before the timed region; this one reads them from the
  *     points as the verb does). No other engine takes `reps=none` on this task.
  *   - `task=vr collapse=true`: Vietoris-Rips after `EdgeCollapse.collapse` (the collapse is inside the timed region);
  *     the cross-tool twin of GUDHI's edge collapse.
  *   - `task=sparse eps=0.3`: Sheehy's sparse Rips (`SparseRips`, Cavanna-Jahanseir-Sheehy); points or a distance
  *     matrix as for `vr`. A barcode that approximates the exact Rips one, not equal to it.
  *   - `task=dtm k=10 [q=2] [dtmp=1]`: the DTM-weighted Rips complex (`DtmRips.fromNeighbours`, `k` self-inclusive).
  *   - `task=witness [landmarks=file | L=50] [wvariant=lazy|general] [nu=2]`: the witness complex of the points on
  *     landmarks given as a file of point indices, one per line (the same for every tool), or chosen by maxmin.
  *   - `task=dowker [dual=true]`: a relation matrix (one row per vertex, one column per witness) in `input`, as `vr`'s
  *     `format=distance` file; `dual=true` builds the complex on the other side.
  *   - `task=helix-validity d=5 n=40 [shape=interior|surface] [draws=1000] [seed0=0]`: no input file. For each of
  *     `draws` random clouds of the unit cube (the generator of `bench/sweep_alpha.py`, but Java's `SplittableRandom`,
  *     so the clouds are not the sweep's) build `HelixDelaunay` as `Persistence` does and count the clouds whose
  *     triangulation fails the checks the fast alpha engine relies on (a facet with other than one or two top cofaces,
  *     an interior void, `looksValid`), those for which `requireValidTriangulation = true` throws, and those where the
  *     walk fell back to its slow candidate search; one JSON line (`bench/sweep_alpha.py --validity`).
  *   - `facade=true` (tasks `vr`, `cubical`, `alpha`, `cech`; the engines and backends that
  *     `bench/workers/tda4j_js_worker.mjs` takes): the call the Scala.js worker makes, through
  *     `matlab.TDA4j.computeFromPoints` / `computeFromDistanceMatrix` / `computeFromCubicalImage` with the option
  *     strings the npm API hands it (`facadeOptions`), not through `Persistence`. Every bar of positive length is read
  *     out of the result (`toArrayUnfiltered`), and `read=true` reads every representative as the worker does
  *     (`cycleVertices` and `cycleCoefficients`, the two calls of `representative(i)`; the line's `coefficients_read`
  *     counts the second). The JSON line has `"facade":true`; `bench/bench.py`'s `tda4j-facade*` rows put it beside the
  *     `tda4j-js*` rows and the verb's.
  *   - `count=true` (tasks `vr`, `alpha`, `cech`, `sparse`, `dtm`, `witness`, `dowker`): build the complex the task
  *     would reduce, count its cells by dimension (up to `dim + 1`, all a barcode up to degree `dim` needs) and print
  *     one JSON line with `cells`; no engine runs (`bench/count_cells.py`).
  *
  * Times cover the whole `Persistence(...)` call: building the complex, the reduction and the representatives.
  * `read=true` (every task that goes through `Persistence`, and the facade) also reads every representative's terms
  * inside the timed region, as a caller that uses them all would (the JSON line reports how many as `terms_read`: a run
  * that built no representative says 0), `hold=N` keeps the last diagram reachable for N seconds after the trials (for
  * a heap histogram), and `digest=true` adds a SHA-256 of the last diagram's bars with their representatives (to
  * compare two builds term for term).
  */
object PaperBenchmarkDriver:
  given Epsilon = Epsilon(1e-5)

  /** The most points `engine=parallel` takes: it tabulates all n^2 distances (28.8 GB at the limit, rows of 60,000). */
  val MaxExperimentPoints: Int = 60000

  def main(args: Array[String]): Unit =
    // `sequential=true` runs every parallel step of the library on the main thread (the single-threaded reference).
    if args.contains("sequential=true") then Parallel.sequentially(run(args)) else run(args)

  private def run(args: Array[String]): Unit =
    val opts: Map[String, String] = args.map { a =>
      val i = a.indexOf('=')
      require(i > 0, s"arguments are key=value, got '$a'")
      a.take(i) -> a.drop(i + 1)
    }.toMap
    val task = opts("task")
    if task == "helix-validity" then
      helixValidity(opts)
      return
    val input = opts("input")
    val dim = opts("dim").toInt
    val p = opts.getOrElse("p", "17").toInt
    val threshold: Option[Double] = opts.get("threshold").map(_.toDouble)
    val engineName = opts.getOrElse("engine", "auto").toLowerCase
    val repsName = opts.getOrElse("reps", "cycles").toLowerCase
    val reps = repsName match
      case "cycles" | "none" => Representatives.Cycles
      case "cocycles"        => Representatives.Cocycles
      case other             => throw IllegalArgumentException(s"reps=$other (cycles|cocycles|none)")
    // reps=none is a bars-only run, which only these two engines of the vr task have: any other would silently run the verb
    // with cycles and be read as a bars-only time.
    require(
      !(task == "vr" && repsName == "none") || Set("parallel", "ripser").contains(engineName) ||
        opts.get("facade").contains("true"),
      s"reps=none on task=vr is for engine=ripser or engine=parallel, not engine=$engineName"
    )
    val warmup = opts.getOrElse("warmup", "2").toInt
    val trials = opts.getOrElse("trials", "5").toInt
    val readReps = opts.get("read").contains("true")
    // hold=N (cubical): keep the last diagram reachable for N seconds after the trials, for a heap histogram.
    val holdSeconds = opts.getOrElse("hold", "0").toInt
    // digest=true (cubical): a SHA-256 over the last diagram's bars in list order, each with its representative's keys
    // and coefficients, to compare two builds on one input term for term.
    val wantDigest = opts.get("digest").contains("true")
    val facade = opts.get("facade").contains("true")
    var digest = ""
    if opts.get("count").contains("true") then
      countCells(task, opts, dim, threshold)
      return
    if opts.get("work").contains("true") then
      countWork(task, opts, dim, threshold, p)
      return
    // The order of equal-length edges and the direction inside a block (`engine=parallel`, `engine=parallelverb`).
    val edgeTies: Option[ParallelPackedCohomology.EdgeTies] =
      opts.get("ties").map(ParallelPackedCohomology.EdgeTies.parse)
    val blockOrder: Option[ParallelPackedCohomology.BlockOrder] =
      opts.get("order").map(ParallelPackedCohomology.BlockOrder.parse)
    var termsRead = 0L
    var coefficientsRead = 0L // facade runs only: the terms read through `cycleCoefficients`
    var held: AnyRef = null

    // read=true: every representative's terms once, inside the timed region, as a caller that uses them all would. The
    // engines build the representatives before `Persistence` returns (the block-parallel engine too, unless
    // `computeAllRepresentatives = false`), so this costs the walk over the terms; what it adds is the proof, in
    // `terms_read`, that the time includes them, whichever way an engine builds them.
    def readBack[CellT](diagram: PersistenceDiagram[CellT]): List[(Int, Double, Double)] =
      if readReps then termsRead = diagram.bars.iterator.map(_.representative.terms.size.toLong).sum
      diagram.triples

    def engine: Persistence.Engine = engineName match
      case "auto"         => Persistence.Engine.Auto
      case "ripser"       => Persistence.Engine.Ripser
      case "cohomology"   => Persistence.Engine.Cohomology
      case "chunks"       => Persistence.Engine.Chunks
      case "naive"        => Persistence.Engine.Naive
      case "fastcubical"  => Persistence.Engine.FastCubical
      case "parallelverb" => Persistence.Engine.ParallelRipser
      case other          => throw IllegalArgumentException(s"engine=$other not valid for task=$task")

    val threads = opts.get("threads").fold(Runtime.getRuntime.availableProcessors)(_.toInt)

    val loadStart = System.nanoTime()
    val compute: () => List[(Int, Double, Double)] = task match
      case _ if facade =>
        val facadeOpts =
          facadeOptions(task, dim, p, opts.get("threshold"), engineName, repsName, opts.getOrElse("backend", "default"))
        // What the worker does with a result: every bar of positive length, then (read=true) every representative.
        def bars(result: matlab.PersistenceResult): List[(Int, Double, Double)] =
          val all = result.toArrayUnfiltered()
          if readReps then
            // `representative(i)` of the JavaScript API calls both getters, each of which runs the provider once: read
            // both, and count the coefficients too, so the run shows that the second call was made.
            termsRead = all.indices.iterator.map(i => result.cycleVertices(i).length.toLong).sum
            coefficientsRead = all.indices.iterator.map(i => result.cycleCoefficients(i).length.toLong).sum
          all.iterator.map(row => (row(0).toInt, row(1), row(2))).toList
        task match
          case "vr" =>
            val matrix = readMatrix(input)
            opts.getOrElse("format", "points") match
              case "points"   => () => bars(matlab.TDA4j.computeFromPoints(matrix, facadeOpts))
              case "distance" => () => bars(matlab.TDA4j.computeFromDistanceMatrix(matrix, facadeOpts))
              case other      => throw IllegalArgumentException(s"format=$other (points|distance)")
          case "cubical" =>
            require(
              opts.getOrElse("construction", "T") == "T",
              "facade=true reads the array as the values of the top cells (construction=T), as the JavaScript API does"
            )
            val (values, shape) = readNpy(input)
            () => bars(matlab.TDA4j.computeFromCubicalImage(shape.toArray, values, facadeOpts))
          case _ =>
            val pts = readMatrix(input)
            () => bars(matlab.TDA4j.computeFromPoints(pts, facadeOpts))
      case "vr" if engineName == "parallel" =>
        val ms = metricSpaceOf(opts)
        val n = ms.size
        require(
          n <= MaxExperimentPoints,
          s"engine=parallel keeps an n x n table of distances (${n.toLong * n * 8 >> 30} GiB for $n points; the " +
            s"heap must hold it): at most $MaxExperimentPoints points"
        )
        // One row per point: a flat array of n * n doubles stops at Int.MaxValue entries, 46,340 points.
        val table = Array.tabulate(n)(i => Array.tabulate(n)(j => ms.distance(i, j)))
        val distance: (Int, Int) => Double = (i, j) => table(i)(j)
        val t = threshold.getOrElse(ms.minimumEnclosingRadius)
        () =>
          val space =
            ParallelPackedCohomology.Space(
              n,
              distance,
              t,
              dim,
              p,
              forceWide = opts.get("wide").contains("true"),
              edgeTies = edgeTies.getOrElse(ParallelPackedCohomology.EdgeTies.Lexicographic),
              blockOrder = blockOrder.getOrElse(ParallelPackedCohomology.BlockOrder.LargerIndexFirst),
              // `forest=false` lists every simplex of a degree and `streams=false` keeps working columns in heaps of
              // entries: the engine as it was before the maximal-facet forest and the cofacet streams (A/B).
              forestColumns = opts.get("forest").forall(_ == "true"),
              streams = opts.get("streams").forall(_ == "true")
            )
          Parallel
            .withThreads(threads)(ParallelPackedCohomology.persistence(space, threads, 8, cocycles = false))
            .bars
            .toList
      case "vr" if engineName == "ripser" && repsName == "none" =>
        // The default engine's bars alone: `pairedCohomology(cocycles = false)` keeps no reduction log and expands no
        // cocycle (what the cycles' pairing pass already does), and the bars are not decoded to simplices. The metric
        // space is the one the verb builds, and the engine finds the enclosing radius itself, as it does for the verb.
        val ms = metricSpaceOf(opts)
        val ff = FiniteField(p)
        import ff.given
        () =>
          PackedRipserCohomologyEngine[ff.Fp](ms, dim, maxFiltrationValue = threshold)
            .pairedCohomology(cocycles = false, zeroLengthCocycles = false)
            .map(_._1)
            .filterNot(_.isZeroLength)
            .map(_.toTriple)
      case "vr" if opts.get("collapse").contains("true") =>
        val ms = metricSpaceOf(opts)
        () =>
          readBack(
            Persistence(
              EdgeCollapse.collapse(ms, threshold),
              maxDimension = dim,
              maxFiltrationValue = threshold,
              characteristic = p,
              engine = engine,
              representatives = reps,
              edgeTies = edgeTies,
              blockOrder = blockOrder
            )
          )
      case "vr" =>
        opts.getOrElse("format", "points") match
          case "points" =>
            val pts = readMatrix(input)
            () =>
              readBack(
                Persistence(
                  pts,
                  maxDimension = dim,
                  maxFiltrationValue = threshold,
                  characteristic = p,
                  engine = engine,
                  representatives = reps,
                  edgeTies = edgeTies,
                  blockOrder = blockOrder
                )
              )
          case "distance" =>
            val ms: FiniteMetricSpace[Int] = ExplicitMetricSpace(readMatrix(input).map(_.toSeq).toSeq)
            () =>
              readBack(
                Persistence(
                  ms,
                  maxDimension = dim,
                  maxFiltrationValue = threshold,
                  characteristic = p,
                  engine = engine,
                  representatives = reps,
                  edgeTies = edgeTies,
                  blockOrder = blockOrder
                )
              )
          case other => throw IllegalArgumentException(s"format=$other (points|distance)")
      case "cubical" =>
        val (values, shape) = readNpy(input)
        val vertexValues = opts.getOrElse("construction", "T") match
          case "T"   => false
          case "V"   => true
          case other => throw IllegalArgumentException(s"construction=$other (T|V)")
        val image = Image(scala.collection.immutable.ArraySeq.unsafeWrapArray(values), shape)
        if repsName == "none" then
          // fastcubical only: the same bars without the top degree's representatives, to measure what they cost.
          require(engineName == "fastcubical", "reps=none is only for engine=fastcubical")
          require(!vertexValues, "reps=none reads the array as it is (construction=T)")
          val grid = CubicalImage.fromFlatArray(shape, scala.collection.immutable.ArraySeq.unsafeWrapArray(values))
          val ff = FiniteField(p)
          import ff.given
          () =>
            FastCubicalHomologyEngine[ff.Fp]()
              .barsWithoutTopRepresentatives(grid)
              .filter(_.dim <= dim)
              .map(_.toTriple)
        else
          () =>
            val input =
              if !vertexValues then image
              else
                val (refined, refinedShape) = refineVertexValues(values, shape)
                Image(scala.collection.immutable.ArraySeq.unsafeWrapArray(refined), refinedShape)
            val diagram =
              Persistence(input, maxDimension = dim, characteristic = p, engine = engine, representatives = reps)
            // read=true: every representative's terms once, inside the timed region, as a caller reading them all.
            if readReps then termsRead = diagram.bars.iterator.map(_.representative.terms.size.toLong).sum
            if holdSeconds > 0 then held = diagram
            if wantDigest then
              val md = java.security.MessageDigest.getInstance("SHA-256")
              def put(text: String): Unit = md.update(text.getBytes("UTF-8"))
              diagram.bars.foreach { bar =>
                put(s"${bar.dim}|${bar.lower}|${bar.upper}|")
                (bar.representative: AnyRef) match
                  case packed: PackedChain[?, ?] =>
                    put(java.util.Arrays.toString(packed.keys))
                    put(packed.coefficients.mkString(","))
                  case other => put(bar.representative.terms.toString)
                put("\n")
              }
              digest = md.digest().map(byte => f"$byte%02x").mkString
            diagram.triples
      case "alpha" =>
        val pts = readMatrix(input)
        val backend = AlphaBackend.parse(opts.getOrElse("backend", "default"))
        if engineName == "fastalpha" || engineName == "fastalpha-top" then
          require(threshold.isEmpty, s"engine=$engineName takes no threshold: it needs the whole triangulation")
          () => fastAlpha(pts, backend, dim, p, topOnly = engineName == "fastalpha-top")
        else if backend != AlphaBackend.Default then
          // The radius reaches the backend: DQP only builds the simplices within it, the triangulations are filtered.
          // Without a threshold it is the enclosing radius, as for the default row.
          () =>
            readBack(
              Persistence(
                Truncated(
                  AlphaShapes.upToEnclosingRadius(pts, backend, maxRadius = threshold, maxDimension = dim),
                  dim
                ),
                characteristic = p,
                engine = engine,
                representatives = reps
              )
            )
        else
          () =>
            readBack(
              Persistence(
                pts,
                maxDimension = dim,
                maxFiltrationValue = threshold,
                complex = AlphaShapes,
                characteristic = p,
                engine = engine,
                representatives = reps
              )
            )
      case "cech" =>
        // Same barcode as alpha for points in general position (persistent nerve lemma): an independent oracle.
        val pts = readMatrix(input)
        () =>
          readBack(
            Persistence(
              pts,
              maxDimension = dim,
              maxFiltrationValue = threshold,
              complex = Cech,
              characteristic = p,
              engine = engine,
              representatives = reps
            )
          )
      case "sparse" | "dtm" | "witness" | "dowker" =>
        () =>
          readBack(
            Persistence(
              streamFor(task, opts, dim, threshold),
              characteristic = p,
              engine = engine,
              representatives = reps
            )
          )
      case other => throw IllegalArgumentException(s"task=$other (vr|cubical|alpha|cech|sparse|dtm|witness|dowker)")
    val loadSeconds = (System.nanoTime() - loadStart) / 1e9
    // `engine=parallelverb threads=N` runs the verb on N threads (a pool made for the call); without `threads` the
    // verb takes `Parallel.threads`, and `sequential=true` makes that one.
    val timed: () => List[(Int, Double, Double)] =
      if engineName == "parallelverb" && opts.contains("threads") then () => Parallel.withThreads(threads)(compute())
      else compute

    // The last run's bars are let go before the next run starts: a measured peak is one computation's, not two.
    var bars: List[(Int, Double, Double)] = Nil
    (1 to warmup).foreach { _ =>
      bars = Nil
      bars = timed()
    }
    // The peak use of each heap pool over the timed runs: the RSS of a JVM follows its collector's policy (a parallel
    // collector with a large heap shows its total allocation), the pools' peaks follow the computation.
    val heapPools = ManagementFactory.getMemoryPoolMXBeans.asScala.filter(_.getType == MemoryType.HEAP).toList
    heapPools.foreach(_.resetPeakUsage())
    val times = (1 to trials).map { _ =>
      bars = Nil
      val t0 = System.nanoTime()
      bars = timed()
      (System.nanoTime() - t0) / 1e9
    }
    opts.get("out").foreach { path =>
      val w = new PrintWriter(path)
      bars.foreach((d, b, e) => w.println(s"$d\t${fmt(b)}\t${fmt(e)}"))
      w.close()
    }
    val counts = bars.groupMapReduce(_._1)(_ => 1)(_ + _).toSeq.sorted
    val rt = Runtime.getRuntime
    // Pools peak at different moments, so the sum bounds the heap in use at once from above; the old generation
    // ("Old Gen", "Tenured Gen") is the closest to the live set of what the computation keeps.
    val heapPeakMb = heapPools.map(_.getPeakUsage.getUsed).sum / 1048576
    val oldPools = heapPools.filter(pool => pool.getName.contains("Old") || pool.getName.contains("Tenured"))
    val oldPeakMb = oldPools.map(_.getPeakUsage.getUsed).sum / 1048576
    println(
      "{" +
        s""""tool":"tda4j","task":"$task","engine":"$engineName","p":$p,"warmup":$warmup,""" +
        (if facade then """"facade":true,""" else "") +
        s""""load_s":$loadSeconds,"times_s":[${times.mkString(",")}],""" +
        s""""bars":{${counts.map((d, c) => s""""$d":$c""").mkString(",")}},""" +
        s""""heap_used_mb":${(rt.totalMemory - rt.freeMemory) / 1048576},""" +
        s""""heap_peak_mb":$heapPeakMb,"old_peak_mb":$oldPeakMb,""" +
        s""""terms_read":$termsRead,""" +
        (if facade then s""""coefficients_read":$coefficientsRead,""" else "") +
        (if wantDigest then s""""digest":"$digest",""" else "") +
        s""""java":"${System.getProperty("java.version")}"""" +
        "}"
    )
    if holdSeconds > 0 then
      System.out.flush()
      Thread.sleep(holdSeconds * 1000L)
      println(s"""{"held":${held != null}}""")

  private def fmt(x: Double): String = if x.isPosInfinity then "inf" else x.toString

  /** The facade's option strings for a run of `bench/workers/tda4j_js_worker.mjs`: the worker's options object, key for
    * key, as the npm API's `optionArray` flattens it (`maxDimension`, `prime`, `minPersistence = 0` first, then the
    * engine unless it is `auto`, `representativeType` for cocycles, `maxFiltrationValue` when there is a `threshold`,
    * and for `alpha` and `cech` the `complex`, with `alphaBackend` unless it is the default). The worker's engine names
    * are the facade's, except `fastcubical` and `fastalpha`, which it spells `fast-cubical` and `fast-alpha`. A
    * combination the JavaScript API does not offer is an `IllegalArgumentException` here too: `reps=none`, an engine
    * the worker has no name for (`parallel`, `parallelverb`, `blocks`, `fastalpha-top`), a task other than
    * `vr | cubical | alpha | cech`, `fastalpha` on DQP or with a threshold.
    */
  def facadeOptions(
    task: String,
    dim: Int,
    p: Int,
    threshold: Option[String],
    engineName: String,
    repsName: String,
    backend: String
  ): Array[String] =
    val engines = Map(
      "ripser" -> "ripser",
      "cohomology" -> "cohomology",
      "chunks" -> "chunks",
      "naive" -> "naive",
      "fastcubical" -> "fast-cubical",
      "fastalpha" -> "fast-alpha"
    )
    require(
      engineName == "auto" || engines.contains(engineName),
      s"engine=$engineName is not one the JavaScript API takes (auto|${engines.keys.toList.sorted.mkString("|")})"
    )
    require(
      repsName == "cycles" || repsName == "cocycles",
      s"reps=$repsName (cycles|cocycles): the facade has no reps=none"
    )
    require(
      Set("vr", "cubical", "alpha", "cech")(task),
      s"task=$task: facade=true covers vr, cubical, alpha and cech, the tasks of the JavaScript worker"
    )
    if engineName == "fastalpha" then
      require(backend != "dqp", "engine=fastalpha needs a triangulation, not DQP")
      require(threshold.isEmpty, "engine=fastalpha takes no threshold")
    val extra = List(
      Option.when(engineName != "auto")(List("engine", engines(engineName))),
      Option.when(repsName == "cocycles")(List("representativeType", "cocycles")),
      threshold.map(t => List("maxFiltrationValue", t)),
      Option.when(task == "alpha" || task == "cech")(List("complex", task)),
      Option.when(task == "alpha" && backend != "default")(List("alphaBackend", backend))
    ).flatten.flatten
    (List("maxDimension", dim.toString, "prime", p.toString, "minPersistence", "0") ++ extra).toArray

  /** The failure rate of `HelixDelaunay` over `draws` random clouds: see `task=helix-validity` above. */
  private def helixValidity(opts: Map[String, String]): Unit =
    val d = opts("d").toInt
    val n = opts("n").toInt
    val shape = opts.getOrElse("shape", "interior")
    require(shape == "interior" || shape == "surface", s"shape=$shape (interior|surface)")
    val draws = opts.getOrElse("draws", "1000").toInt
    val seed0 = opts.getOrElse("seed0", "0").toLong
    var invalid, repairThrew, fallbacks = 0
    val start = System.nanoTime()
    for k <- 0 until draws do
      val rng = java.util.SplittableRandom(seed0 + k)
      val pts = Array.fill(n, d)(rng.nextDouble())
      if shape == "surface" then
        for row <- pts do
          val facet = rng.nextInt(2 * d)
          row(facet / 2) = (facet % 2).toDouble
      val helix = HelixDelaunay(pts, seed = seed0 + k)
      val tops = helix.validated
      val bad = HelixDelaunay.badFacetsOf(tops).nonEmpty ||
        HelixDelaunay.interiorVoidVertices(tops, helix.ambientDimension).exists(_.nonEmpty) ||
        !HelixDelaunay.looksValid(tops, helix.points)
      if bad then invalid += 1
      if helix.sphereScanFallbacks > 0 then fallbacks += 1
      try HelixDelaunay(pts, seed = seed0 + k, requireValidTriangulation = true)
      catch case _: RuntimeException => repairThrew += 1
    println(
      s"""{"tool":"tda4j","task":"helix-validity","shape":"$shape","d":$d,"n":$n,"draws":$draws,"invalid":$invalid,""" +
        s""""repair_threw":$repairThrew,"fallback_draws":$fallbacks,"seconds":${(System.nanoTime() - start) / 1e9}}"""
    )

  /** The cells of the complex a task reduces, by dimension: the stream is built as `Persistence` builds it and only
    * iterated, never reduced, so the count is the size of the problem and not of what an engine touches.
    */
  private def countCells(task: String, opts: Map[String, String], dim: Int, threshold: Option[Double]): Unit =
    val start = System.nanoTime()
    val input = opts("input")
    val stream: LevelwiseSimplexStream[Int, Double] = task match
      case "vr" =>
        opts.getOrElse("format", "points") match
          case "points"   => VietorisRips.fromPoints(readMatrix(input), dim, threshold)
          case "distance" =>
            VietorisRips(ExplicitMetricSpace(readMatrix(input).map(_.toSeq).toSeq), dim, threshold)
          case other => throw IllegalArgumentException(s"format=$other (points|distance)")
      case "alpha" =>
        val backend = AlphaBackend.parse(opts.getOrElse("backend", "default"))
        Truncated(AlphaShapes(readMatrix(input), backend, maxRadius = threshold, maxDimension = dim), dim)
      case "cech"                                  => Cech.fromPoints(readMatrix(input), dim, threshold)
      case "sparse" | "dtm" | "witness" | "dowker" => streamFor(task, opts, dim, threshold)
      case other                                   =>
        throw IllegalArgumentException(
          s"count=true is for the tasks vr, alpha, cech, sparse, dtm, witness and dowker, not $other"
        )
    val counts = scala.collection.mutable.TreeMap.empty[Int, Long]
    stream.iterator.foreach(cell => counts.update(cell.dim, counts.getOrElse(cell.dim, 0L) + 1L))
    val cells = counts.map((d, c) => s""""$d":$c""").mkString(",")
    println(
      s"""{"tool":"tda4j","task":"$task","count":true,"cells":{$cells},"seconds":${(System
          .nanoTime() - start) / 1e9},""" +
        s""""java":"${System.getProperty("java.version")}"}"""
    )

  /** The work the block-parallel engine does on a Vietoris-Rips input, counted (`work=true`; `bench/count_work.py`):
    * one reduction on `threads` threads (default 1: the number of column additions can depend on how the units split),
    * the bars read out only to count them. One JSON line with, for each degree from 1 (as ripser.cpp's `COUNT_WORK`
    * prints them): `simplices` (the columns of the degree), `cleared` (pivots of the degree below, which are not
    * columns), `apparent` (columns with an apparent cofacet, handled without reducing), `reduced` (the rest, which go
    * through the reduction) and `additions` (column additions of the reduction, all three phases), and the
    * positive-length bars by degree. The engine, ranks and keys are those of `Engine.ParallelRipser`; no timing is
    * taken.
    */
  private def countWork(task: String, opts: Map[String, String], dim: Int, threshold: Option[Double], p: Int): Unit =
    require(task == "vr", s"work=true is for task=vr, not $task")
    val ms = metricSpaceOf(opts)
    val n = ms.size
    require(
      n <= MaxExperimentPoints,
      s"work=true tabulates the n x n distances: at most $MaxExperimentPoints points, not $n"
    )
    val table = Array.tabulate(n)(i => Array.tabulate(n)(j => ms.distance(i, j)))
    val ties = opts
      .get("ties")
      .fold(ParallelPackedCohomology.EdgeTies.Lexicographic)(
        ParallelPackedCohomology.EdgeTies.parse
      )
    val order = opts
      .get("order")
      .fold(ParallelPackedCohomology.BlockOrder.LargerIndexFirst)(
        ParallelPackedCohomology.BlockOrder.parse
      )
    val threads = opts.get("threads").fold(1)(_.toInt)
    val start = System.nanoTime()
    val space = ParallelPackedCohomology.Space(
      n,
      (i, j) => table(i)(j),
      threshold.getOrElse(ms.minimumEnclosingRadius),
      dim,
      p,
      edgeTies = ties,
      blockOrder = order,
      // The columns of a degree are all its simplices, as ripser.cpp's `COUNT_WORK` counts them; `forest=true` counts the
      // forest's leaves instead (`ForestColumns`: the simplices with a child are never visited, so `apparent` is 0).
      forestColumns = opts.get("forest").contains("true")
    )
    val result = Parallel.withThreads(threads)(
      ParallelPackedCohomology.persistence(space, threads, if threads == 1 then 1 else 8, cocycles = true)
    )
    val degrees = result.degrees.filter(_.degree >= 1).map { d =>
      val s = d.stats
      val skipped = s.cleared + s.apparent
      val additions = s.adds1 + s.adds2a + s.adds2b
      s""""${d.degree}":{"simplices":${s.columns},"cleared":${s.cleared},"apparent":${s.apparent},""" +
        s""""reduced":${s.columns - skipped},"additions":$additions}"""
    }
    val bars = result.bars
      .filter((_, birth, death) => death > birth)
      .groupBy(_._1)
      .toList
      .sortBy(_._1)
      .map((degree, found) => s""""$degree":${found.size}""")
    println(
      s"""{"tool":"tda4j","task":"vr","work":true,"edge_ties":"${ties.name}","block_order":"${order.name}",""" +
        s""""threads":$threads,"p":$p,"threshold":${threshold.getOrElse(ms.minimumEnclosingRadius)},""" +
        s""""degrees":{${degrees.mkString(",")}},"bars":{${bars.mkString(",")}},""" +
        s""""seconds":${(System.nanoTime() - start) / 1e9}}"""
    )

  /** The metric space of a `format=points` (default) or `format=distance` input. */
  private def metricSpaceOf(opts: Map[String, String]): FiniteMetricSpace[Int] =
    opts.getOrElse("format", "points") match
      case "points"   => EuclideanMetricSpace(readMatrix(opts("input")))
      case "distance" => ExplicitMetricSpace(readMatrix(opts("input")).map(_.toSeq).toSeq)
      case other      => throw IllegalArgumentException(s"format=$other (points|distance)")

  /** The complex a rarer task builds, as a fresh stream (the caller times it together with the reduction). */
  private def streamFor(
    task: String,
    opts: Map[String, String],
    dim: Int,
    threshold: Option[Double]
  ): LevelwiseSimplexStream[Int, Double] = task match
    case "sparse" => SparseRips(metricSpaceOf(opts), opts("eps").toDouble, dim, maxFiltrationValue = threshold)
    case "dtm"    =>
      DtmRips.fromNeighbours(
        metricSpaceOf(opts),
        opts("k").toInt,
        dim,
        q = opts.getOrElse("q", "2").toDouble,
        p = opts.getOrElse("dtmp", "1").toDouble,
        maxFiltrationValue = threshold
      )
    case "witness" =>
      val ms = metricSpaceOf(opts)
      val landmarks: IndexedSeq[Int] = opts.get("landmarks") match
        case Some(path) =>
          val src = scala.io.Source.fromFile(path)
          try src.getLines().map(_.trim).filter(_.nonEmpty).map(_.toInt).toIndexedSeq
          finally src.close()
        case None => LandmarkSelector.maxmin(ms, opts("L").toInt).landmarks
      val variant = opts.getOrElse("wvariant", "lazy") match
        case "lazy"    => Witness.Variant.Lazy
        case "general" => Witness.Variant.General
        case other     => throw IllegalArgumentException(s"wvariant=$other (lazy|general)")
      Witness(ms, landmarks, dim, variant, opts.getOrElse("nu", "2").toInt, threshold)
    case "dowker" =>
      Dowker(
        readMatrix(opts("input")),
        dim,
        threshold.getOrElse(Double.PositiveInfinity),
        dual = opts.get("dual").contains("true")
      )
    case other => throw IllegalArgumentException(s"no stream for task=$other")

  private def fastAlpha(
    pts: Array[Array[Double]],
    backend: AlphaBackend,
    dim: Int,
    p: Int,
    topOnly: Boolean
  ): List[(Int, Double, Double)] =
    val ff = FiniteField(p)
    import ff.given
    val delaunay = AlphaShapes(pts, backend) match
      case d: DelaunayAlphaShapes => d
      case _                      => throw IllegalArgumentException("engine=fastalpha needs a triangulation, not DQP")
    val engine = FastAlphaHomologyEngine[ff.Fp]()
    val bars =
      if topOnly then engine.persistentHomologyTopDegree(delaunay)
      else engine.persistentHomology(delaunay, maxDimension = dim)
    bars.map(_.toTriple)

  /** Whitespace- or comma-separated numbers, one row per line; blank lines and `#` comments skipped. */
  def readMatrix(path: String): Array[Array[Double]] =
    val src = scala.io.Source.fromFile(path)
    try
      src
        .getLines()
        .map(_.trim)
        .filter(l => l.nonEmpty && !l.startsWith("#"))
        .map(_.split("[,\\s]+").filter(_.nonEmpty).map(_.toDouble))
        .toArray
    finally src.close()

  /** The T-construction image with the persistent homology of an array of VERTEX values (`construction=V`): the shape
    * `n_k` per axis becomes `2 n_k - 1`, and the cell at an index with an odd entry on some axes lies between two
    * vertices on each of them, so it gets the largest value of its vertices (the lower star filtration). The largest
    * value over a product of vertex sets is the largest over the axes one after the other: one pass per axis, an even
    * index keeps the vertex and an odd one takes the larger of its two neighbours.
    */
  def refineVertexValues(values: Array[Double], shape: IndexedSeq[Int]): (Array[Double], IndexedSeq[Int]) =
    var current = values
    var currentShape = shape
    for axis <- shape.indices do
      val n = currentShape(axis)
      val outer = currentShape.take(axis).product
      val inner = currentShape.drop(axis + 1).product
      val m = 2 * n - 1
      val refined = new Array[Double](outer * m * inner)
      var o = 0
      while o < outer do
        var i = 0
        while i < m do
          val from = (o * n + i / 2) * inner
          val to = (o * m + i) * inner
          var k = 0
          while k < inner do
            refined(to + k) =
              if i % 2 == 0 then current(from + k) else math.max(current(from + k), current(from + inner + k))
            k += 1
          i += 1
        o += 1
      current = refined
      currentShape = currentShape.updated(axis, m)
    (current, currentShape)

  /** A version 1-3 `.npy` file holding little-endian float64 in C order. */
  def readNpy(path: String): (Array[Double], IndexedSeq[Int]) =
    val in = new DataInputStream(new BufferedInputStream(new FileInputStream(path)))
    try
      val magic = new Array[Byte](6)
      in.readFully(magic)
      require(magic(0) == 0x93.toByte && new String(magic, 1, 5, "ASCII") == "NUMPY", s"$path is not a .npy file")
      val major = in.readUnsignedByte()
      in.readUnsignedByte()
      val headerLength =
        if major == 1 then Integer.reverseBytes(in.readShort() << 16) & 0xffff
        else Integer.reverseBytes(in.readInt())
      val headerBytes = new Array[Byte](headerLength)
      in.readFully(headerBytes)
      val header = new String(headerBytes, "latin1")
      require(header.contains("'<f8'"), s"$path: expected little-endian float64 ('<f8'), header $header")
      require(header.contains("'fortran_order': False"), s"$path: expected C order, header $header")
      val shape = "'shape':\\s*\\(([^)]*)\\)".r
        .findFirstMatchIn(header)
        .map(_.group(1).split(",").map(_.trim).filter(_.nonEmpty).map(_.toInt).toIndexedSeq)
        .getOrElse(throw IllegalArgumentException(s"$path: no shape in header $header"))
      val n = shape.product
      val bytes = new Array[Byte](n * 8)
      in.readFully(bytes)
      val values = new Array[Double](n)
      ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer().get(values)
      (values, shape)
    finally in.close()
