# Changelog

What changed in each release of `tda4j`, newest first. A pull request that changes what a user sees or calls adds a
file to [`changelog.d/`](changelog.d/README.md), not a line here; the release folds the files into a section named for
the version (`RELEASE.md`). Each section opens with the changes that break existing code. Before 1.0, a minor version may break the API, and every break inside a series
is named here and in a commented `mimaBinaryIssueFilters` entry in `build.sbt`.

## Unreleased

Entries since the last release that are not listed below are the files of [`changelog.d/`](changelog.d/), one per pull request; the release folds them in here.


## 0.7.0 (2026-11-28)

### Breaking

- `InorderCofaceSimplexStream` is removed. It listed ties out of the stream's order and, on tied distances, some simplices
  twice (#182). `VietorisRips(..., implementation = Inorder)` builds `LayeredInorderSimplexStream` now and
  needs no change; replace a direct use with `LayeredInorderSimplexStream(metricSpace)`.
- `PackedRipserCohomologyEngine#DiameterIndex` is a plain class, not a case class (no `copy`, no pattern
  `DiameterIndex(d, i)`; `DiameterIndex(d, i)` still makes one). It has a method `high`, 0 for every cell whose index fits
  in a `Long`; a cell past that is a `WideDiameterIndex`, which holds the second word. A one-word run stores no second
  word and its cells are the size they were. Decode a cell with `engine.vertices(cell, size)`;
  `engine.si.decodeToArray(cell.index, size)` is right only while `engine.usesWideIndices` is false.
- The tolerance of the triangulations is relative: `HelixDelaunay`, `BowyerWatsonDelaunay` and `AlphaShapes(...)` take a
  `using EpsilonFactor` (default `EpsilonFactor(1e-5)`, a fraction of the points' largest coordinate range) in place of
  `using Epsilon`; a `given Epsilon` in your code is no longer read there. `Epsilon` stays the absolute tolerance of the
  lower-level geometry (`Hyperplane`, `Hypersphere`). At an extent of 1 nothing changes.

- `Plot.save` (and `PersistenceResult.save`, and so the MATLAB `save`) return the absolute path as a `String`, not a
  `java.nio.file.Path`: the Scala.js build has no `java.nio.file`. Call `Paths.get(result)` where you need a `Path`.
- `CubicalImage.fromBufferedImage` and `CubicalImage.fromFile` are members of the JVM build only (they are still there, on
  the JVM); on Scala.js `fromFile` throws and `fromImageData` takes their place.
- The library no longer depends on Apache Commons Math, Apache Commons Numbers, jvptree or Miniball: none has a Scala.js
  build. `DenseVector`, `DenseMatrix`, `ConjugateGradient`, `Erf`, `VantagePointTree` and `MinimumEnclosingBall` replace
  them (see Added); the next three entries list the signatures that changed.
- `RingModule.scale` is `scalarMultiply`, and so is the infix extension (`r.scalarMultiply(x)`, was `r.scale(x)`). The
  operators `⊠`, `|*|`, `<*` and `mul` are as they were. A `RingModule` instance of your own implements
  `scalarMultiply(x, y)`; the labs (`TDAlab`, `CubicalLab`) lose `scale` and gain `scalarMultiply`.
- The plot model follows the grammar of graphics (see Added). `plot.Axis` has `min` and `max` instead of `range`, a
  `Ticks` choice instead of a list of ticks (`extra` ticks for the `∞` mark), a `Transform` and a number `format`;
  `Figure.colorbar` and the `Colorbar` class are `Figure.colorScale` and `ColorScale`; `Figure` and `Scene` take a
  `style` and per-degree `degrees` (a `Figure` also a `legendTitle`). The functions of `Plot`, which `matlab` and `cli`
  call, keep their signatures.
- `Barcode.isMap`, `image`, `imageMatrix`, `kernel`, `cokernel`, `cokernelMatrix`, `reduceMatrix` and `pivotsOf` take and
  return a `DenseMatrix` (was commons-math3's `RealMatrix`), and `Barcode.reduceMatrix` no longer changes the matrix it
  is given. `AlphaShapes.Point`, and so the `normal` of a `Hyperplane` and the `center` of a `Hypersphere`, is a
  `DenseVector` (was a `RealVector`); `Hyperplane.from` returns the normal with a fixed sign. The library no longer
  uses commons-math3 in code that builds for Scala.js.
- `JVPTree` is `VantagePointQuery`, and the vantage-point tree behind it is our own `VantagePointTree` instead of the
  Java library jvptree (the Scala.js build cannot use Java libraries). `nearestNeighbors` breaks ties by the order of
  `metricSpace.elements` and always returns `k` points; `EuclideanMetricSpace.vpdf` is a Scala function, `vpt` a
  `VantagePointTree`, and `neighbors(point, eps)` returns every index within `eps`, repeated points included.
- `insertionDiameter` is package-private and no longer part of the public wildcard-import surface; use the public
  `VietorisRips` and `Persistence` entry points instead (#279).
- The `EuclideanMetricSpace` constructor parameter is now named `coordinates`; positional construction is unchanged
  (#276).
- `EuclideanMetricSpace.pts` returns a copy of all the points on every call, and constructing a space rejects ragged
  rows and NaN or infinite coordinates, as `PointCloud` always has (#275, #276). Read one point with `point(index)`.
- `significant()` is renamed `longerThanFraction()` on `PersistenceDiagram` and on lists of bars, and
  `PersistenceFilter.significant` is `PersistenceFilter.longerThanFraction`. The old name suggested a statistical test;
  the method keeps the bars longer than a fraction (default 1%) of the data's scale, nothing more. Rename the call. The
  facades' `minPersistence` option is unchanged.
- `AlphaComplexDQPBuilder.buildCandidates`, `solveAtVertex` and `clampMonotone` work on int-array rows
  (`AlphaComplexDQPBuilder.CandidateRows`) instead of `Simplex` sets, `Found` carries the vertex array and its witness, and
  `allFacetsPresent` is gone. Callers of these builder internals pass the face tables of
  `DelaunayAlphaShapes.FaceTable`; `AlphaComplexDQP.euclidean` and `AlphaShapes` are unchanged (#135).
- The constructor of `AlphaComplexDQP` takes the builder's face tables and value arrays instead of the two
  `Simplex`-keyed hash maps, and `AlphaShapeDQP` takes the `AlphaDQPSettings` as a second parameter (default
  unchanged). `AlphaComplexDQP.euclidean` and `AlphaShapes` are unchanged (#135).
- `Barcode.imageMatrix` and `Barcode.cokernelMatrix` are gone: the reduced matrices were an implementation detail of an
  algorithm that was wrong (see Fixed). Call `Barcode.image`, `kernel` and `cokernel`, or `MapAlgebra` for another
  field.
- `Barcode.isMap` is strict where the target dies as the source is born: a source bar `[b, d)` goes only to target bars
  `[b', d')` with `b' <= b < d' <= d`. `image`, `kernel` and `cokernel` now throw `IllegalArgumentException` on a matrix
  `isMap` rejects, or of the wrong shape (a row for each target bar, a column for each source bar).
- `PersistenceDiagram.apply` takes one more parameter, `representativesDieWithTheirBars`, last and defaulted.
- A saved plot has no background. `Plot.save("d.svg")`, `svgFile`, the MATLAB `save`, the CLI's `--output d.svg` and the
  JavaScript `svg()` write a figure that takes the color of the page, slide or paper it goes onto; it had the palette's
  cream (or the dark theme's blue-black) behind it. The viewer, `figure.svg()`, `fragment` and `html` still draw it. For the
  old file, `figure.withOpaqueBackground()` (or `Style(transparent = false)`); for a paper's white, `Palette.print +
  Style.print`, which keeps its white background in a file. `Style.transparent` is an `Optional[Boolean]`, unset by default,
  where it was a `Boolean`: read it with `style.hasBackground(saved)` (#253).

### Added

- `CircularCoordinates(diagram, input, bar, r, complex)` and `CircularCoordinates.toroidal(diagram, input, bars, ...)`
  give circular and toroidal coordinates from any `PersistenceDiagram[Simplex[Int]]`, not only from the Vietoris-Rips
  complex of a metric space: a Cech or alpha diagram (say `complex = Cech`), a diagram of a stream or metric space, any
  engine, over any odd prime. `h1Bars(diagram)` lists its loops. A diagram of cocycles
  (`representatives = Representatives.Cocycles`) supplies each bar's cocycle, restricted to the complex at `r` and checked
  exactly over the integers; a diagram of cycles has the class recovered by the cohomology of that complex. The scale
  defaults to the middle of the bar. `PersistenceDiagram.representatives` says which kind of representative a diagram
  carries. `compute`, `computeToroidal` and `h1Bars(metricSpace)` are as they were (#236).
- `FastAlphaHomologyEngine.persistentHomology` takes `maxDimension`: the simplices above `maxDimension + 1` are no
  longer built and the dual graph is walked only for the top degree, so `engine=fast-alpha` with the default
  `maxDimension = 2` stops doing the work for degrees nobody asked for in 4 or more dimensions (MATLAB, CLI and JS too).
  `persistentHomologyTopDegree` gives the top degree `d - 1` alone, by the dual union-find.
- The alpha sweep (`bench/run.sh sweep-alpha`) has `--path top|four|plane`, the whole barcode in R^d, degrees up to 4 in
  R^d, and the plane with the point count raised until each tool gives up; `--dim` takes `top`; the tool
  `tda4j-fastalpha-top` times the top degree alone.
- `Field.hash(x)`: a hash of a field element that agrees with `isEqual`, which `Chain.hashCode` uses. The default, `0`
  for every element, is right for any field; override it for an exact field of your own to hash its coefficients too
  (`Fp` hashes its residue in `0 until p`).
- `Persistence.Engine.ParallelRipser` computes the Vietoris-Rips persistence of points or a metric space with the
  block-parallel Ripser reduction on every processor (`ParallelPackedCohomology`, so far reachable only from the benchmark
  driver), over `Z/p` for a prime `p` up to 46,000, and `Engine.Auto` chooses it instead of `Ripser` when there is more than
  one thread and it applies (otherwise `Ripser`, as before). Cocycles are 4-5x faster than `Ripser`'s on 4 cores, cycles
  about 3x (the cycle pass shares its work between the threads too). Its bars are `Ripser`'s; the representatives need not be, since ties between simplices of equal diameter
  are broken differently, so a diagram's representatives can depend on the number of threads. Zero-length bars and real
  coefficients are refused (`Auto` falls back to `Ripser` for them). On Scala.js the engine by name runs on its one thread, with the same bars.
  Edge ranks are a dense table up to 4,096 points and sorted neighbour lists above, so memory follows the edges within the
  threshold and the old 46,340-point limit is gone (about a quarter slower on small dense clouds is the price of the lists, which are not used there).
  `Persistence(..., computeAllRepresentatives = false)` builds each bar's representative when it is first read (#220).
- `Persistence(..., threads = n)` limits one call to `n` threads (`1` is the sequential computation, and makes `Auto` pick
  `Ripser`), the representatives built later included. The MATLAB and Java option `threads` and the CLI flag `--threads`
  do the same for every computation. In MATLAB, Java and the CLI an unset `engine` for `vr` over `Z/p` without
  `includeZeroLength` or `edgeCollapse` is the parallel engine when there is more than one thread, and `engine=ripser`
  stays `Ripser`; `engine=parallel-ripser` asks for it by name and refuses what it cannot do (#220).
- `--plot barcode,diagram` draws a comma list of 2-D plots on one board, in a row or on `--layout RxC` (row by row; `--width`
  and `--height` size the drawing); `--tagged` letters the panels and `--title` titles the board, the other look flags apply
  to every panel (#105). A 3-D plot stays on its own.
- `FlatLayerStream`: a stream that hands over its dimensions as vertex and value arrays (`FlatLayerStream.Layer`);
  `CellularCohomologyEngine` reduces one without making a `Simplex` per cell. The coface streams behind `Cech`,
  `Witness`, `Dowker`, `DtmRips`, `SparseRips` and `VietorisRips(implementation = RipserCoface)` are one, and `Truncated`
  passes it on. To build a new filtered complex that way, give `RipserCofaceSimplexStream` a
  `RipserCofaceSimplexStream.FlatFiltration` (the value of a simplex from its vertices in an array) by overriding
  `flatFiltration`; a `Simplex` function does too, through `FlatFiltration.ofSimplices`.

- Every file format has an in-memory form: `parse...(text)` / `format...(data)` for the text formats and
  `parse...(bytes)` / `format...(data)` for the binary ones (`CSV`, `Ripser`, `Gudhi`, `Dipha`, `Perseus`), so a browser
  page that holds a file's contents can use them; the path methods are these on a file's contents.
- Ripser's `sparse` format (`Ripser.readSparseDistanceMatrix`, `--input-format ripser-sparse`): a pair not listed has no
  edge. A metric space with infinite distances now has the largest finite distance as its `minimumEnclosingRadius`.
- PHAT boundary matrices (`Phat`, ASCII and binary, `Phat.fromStream`) and Perseus's simplicial toplex formats
  (`Perseus.readUniformToplex`, `readNonUniformToplex`, `toplexStream`).
- Two JVM-only experiments that reduce Vietoris-Rips cohomology with each degree split into units of whole edge blocks
  on a thread pool: `BlockParallelReduction` (explicit coboundaries) and `ParallelPackedCohomology` (implicit
  coboundaries). `BlockParallelReduction` gives bars only and `Persistence` does not use it; `ParallelPackedCohomology` (now
  `Persistence.Engine.ParallelRipser`) keeps reduction logs for representatives. It packs
  a simplex into one `Long` key where that fits and keeps the edge block beside the index where it does not (o3_4096
  to degree 3 on 4 threads in 31 s, ripser.cpp 36 s).
- `WideSimplexIndexing`: the combinatorial number system with two-word indices of up to 126 bits (`SimplexIndexing`
  stops at 63), with the same cursors. `SimplexIndexing.fitsLong(vertexCount, size)` says when one `Long` is enough.
  `PackedRipserCohomologyEngine` takes `wideIndices` to force either width and reports `usesWideIndices`.
- `LayeredInorderSimplexStream`: the Vietoris-Rips complex, each dimension generated from the one below already in
  filtration order (arXiv:2411.05495), with no sort above the edges. `VietorisRips(..., implementation = Inorder)` builds
  it.
- **tda4j runs in JavaScript.** The library is built for the JVM and for Scala.js from the same sources (sbt 2 project
  matrix: `tda4j` and `tda4jJS`). Scala.js programs depend on the same coordinates (`"org.appliedtopology" %% "tda4j"`
  picks `tda4j_sjs1_3` in a Scala.js project); JavaScript and TypeScript programs install the npm package `@appliedtopology/tda4j`:
  `npm install @appliedtopology/tda4j`, `import { persistence } from "@appliedtopology/tda4j"`, with `persistence`, `persistenceFromDistances`, `persistenceFromImage`
  and `persistenceFromGrid` returning a `Result` (bars, representatives, distances, landscapes, plots) and typings. `npx
  tda4j` is the command line on Node.js. Browsers and Node.js 20.16 or newer; one thread; no file access in a browser. See
  *Using it from JavaScript* in the user guide.
- The npm package exports landmark selection (`selectLandmarks`, `persistenceFromLandmarks`, `coveringRadius`), `h1Bars`,
  `circularCoordinates` and `toroidalCoordinates`, parsers for the text of point clouds, OFF files and distance matrices
  (`parsePointCloud`, `parseOff`, `parseDistanceMatrix`), and `Result.persistenceImage`, `numCells`, `boundary()` and the
  `column...` accessors, all with typings.
- `CubicalImage.fromImageData` (Scala.js) builds a cubical complex from the pixels of a canvas.
- The benchmark harness (`bench/`) times the Scala.js build, installed as the npm package and run on Node.js, beside the
  JVM build and the other tools on the same machine and inputs: `bench/run.sh setup tda4j-js`, then the `tda4j-js*` tools
  of `run` and the `js-*` engines of `sweep-cubical`; `summary.md` has a section comparing each with its JVM twin. `--node-heap`
  and `--node-opts` set Node's heap and flags. `run.sh setup` can install one tool (`setup tda4j-js`), and takes the JVM
  classpath from the `tda4j` project (the root only aggregates).
- `Parallel`, `FileAccess` and `CubicalImagePlatform` exist once per platform; on Scala.js `parallelFiltrationValue` and the
  DQP alpha complex's `parallel` give the same answer on one thread.
- `DenseVector` and `DenseMatrix`, small immutable `Double` vectors and matrices with value equality, `matrix.svd` (the
  compact singular value decomposition by Jacobi rotations, with `rank` and the pseudo-inverse `solve`), `matrix.lu()`
  (partial pivoting, `isNonSingular`, `solve`); `ConjugateGradient.solve(operator, b)` for a symmetric positive definite
  operator given as a function; `Erf.erf` and `Erf.erfc`. Pure Scala, so they also build for Scala.js.

- Customizing a plot, by chaining: `Plot.diagram(d).withLabels(title = ..., x = ..., y = ...).withXYScale(Transform.Log10)
  .withSize(960, 540)`, with `withXScale`/`withYScale` (scale, `min`, `max`, `breaks`, `format = "%.1f"`, gridlines),
  `withColorScale(min, max, stops, transform)` for a heatmap's or a cocycle's colors, `withDegree(1, color = ..., label =
  ..., shape = ...)`, `withPalette(Palette.reference)` and `withStyle(Style(font, textScale, markScale, grid, legend,
  transparent))`; the preset `Style.slides`. Each is also a value, a `Tweak` (`Labels`, `Size`, `Scale.x`, `Scale.color`,
  `Scale.degree`, `Palette`, `Style`), added with `+`: tweaks of different parts add in any order, `a + b` of tweaks is a
  tweak (a look kept in a `val`), `Tweak(f)` makes one from a function. Boards (`Plot.side`) and 3-D scenes take them too, where they
  apply. `Transform.Log10`, `Sqrt` and `SymLog(c)` place every value: what is at 0 on a log axis (an `H0` bar's birth)
  sits on a `-∞` line, as an essential bar ends at `∞`; a log axis with a negative value is a symmetric log and says so under
  the plot; the square root keeps the sign. Only a value that is not a number is left out, and counted. `Palette.withSeries` and `withSurface` make a palette of your own; `ColorScale.viridis` and `greys` are ramps.
- Two looks for publication, each a palette and a style. For a paper, `Palette.print` and `Style.print`: black on a
  background of exactly white (not the default's cream, which prints as a grey patch), degree colors that stay apart for
  every color vision and read on white, a heatmap ramp that keeps its order in grayscale, and named fonts instead of
  `system-ui`. For a figure with no background that goes onto a page of either color, `Palette.clear` and
  `Style.clear`: black elements in the light theme, white ones in the dark theme, each with colors checked on its own
  page color. By name in MATLAB (`withPalette('print')`, `withStyle('clear')`) and on the command line (`--palette
  print --style print`, `--palette clear --style clear --theme dark`); `Style.named` and `withStyle(name)` take
  `default`, `slides`, `print` or `clear`.
- Finer control of a plot's look, by element: `Text(role, size, weight, italic, align, angle, font, color)` for each of the
  eight pieces of text (`Title`, `Subtitle`, `AxisLabel`, `TickLabel`, `Legend`, `LegendTitle`, `ColorTitle`, `Note`),
  with the margins following the text; `Lines.grid`, `minorGrid`, `axis`, `ticks`, `minorTicks` and `frame` (width, color,
  dash, opacity, tick-mark length and direction); `Guide.panel` (the plot area's fill) and `Guide.diagonal` (the shaded
  half plane of a diagram); `Scale.x(position = Side.Top)` and `Scale.y(position = Side.Right)`. Chained as `withText`,
  `withGridLines`, `withTickMarks`, `withFrame`, `withPanel`, `withDiagonal`, ...; written as text for MATLAB and Java
  (`withSetting("title.size=18")`) and the command line (`--set title.size=18`, repeated). They sit beside the style, so a
  `Style` added later does not undo them. Default output is unchanged.
- Markers: `Geom.points` (`withPoints`) sets the shape, size, opacity, open or filled, and the **edge** of every point's
  marker, which can be removed (`edgeWidth = 0`); `Scale.degree(k, marker = MarkerStyle(...))` does it for one degree.
  Eleven more shapes (`TriangleDown`, `TriangleLeft`, `TriangleRight`, `Pentagon`, `Hexagon`, `Star`, `Dot`, strokes `Plus`,
  `Cross`, `VLine`, `HLine`) and `Shape.Glyph("★")`, text as a marker. A shape is also a string for MATLAB, Java and the
  command line: a name, a matplotlib code (`o s ^ v D + x *`), an R or ggplot `pch` number (`pch:1` is an open circle) or
  `glyph:text` (`withSetting("marker.shape=pch:1")`, `--set degree-1.size=6`). `Geom.segments`, `polygons`, `discs` and
  `lines` change a barcode's bars, a complex's triangles and balls. A 3-D scene's points take a size, an opacity and an edge.
- The legend can go to the left, the top, or a corner inside the plot area (`LegendPosition.Left`, `Top`, `UpperLeft`,
  `UpperRight`, `LowerLeft`, `LowerRight`); `Style.legend` is optional, so that a style that names no place leaves a plot its
  own. `Plot.barcode(d, order = BarOrder.Persistence)` sorts the bars longest first (or by `Death`).
- Axes and numbers: `Scale.x/y(reverse = true)` runs an axis backwards (a diagram's shaded half plane and a heatmap's boxes
  follow), `padding` sets the room around the data, `Scale.aspect(ratio)` / `withAspect` the length of a y unit over an x unit
  (`free = true` for none), `Transform.Custom(name, forward, backward)` is a scale of your own. `Numbers(decimal, grouping,
  minus)` and `Numbers.locale("de")` (`withNumbers`, `withLocale`) write the numbers of the tick labels and the color bar
  the way a locale or a journal does; `Text(role, limit = px)` cuts a text that is too long with an ellipsis, the whole text
  its tooltip.
- `Labels(caption, tag, description)` (`withCaption`, `withTag`, `withDescription`): a line under the plot, a panel letter in
  the corner, and an SVG `<desc>` for a screen reader (a barcode and a diagram describe themselves); `Board.tagged()`
  letters a board's panels `(a)`, `(b)`, ...; `Size.inches/cm/mm/pt` give a size in the units of a journal template.
  Settings: `x-axis.reverse`, `x-axis.padding`, `aspect`, `numbers.locale/decimal/grouping/minus`, `size.width=3.4in`,
  `caption.size`, `tag.weight`, `legend.limit`, ... (MATLAB `withSetting`, CLI `--set`).
- Defaults for every plot: `given Look` (`Look.print`, `Look.clear`, `Look.none`, `Look.settings(...)`): every plot
  constructor starts from the `given Look` in scope, then comes what the call names (a `palette`) and what you chain on, so a
  house style is said once. The `palette` parameters of the seven constructors that have one are `Optional[Palette]` now, so that naming one
  beats the look. MATLAB and Java have `TDA4j.setPlotDefaults(settings)` and `clearPlotDefaults()`; the settings `palette=`
  and `style=` take a palette or style by name.
- Panels on a grid: `Plot.layout(rows, cols, width, height, gap, widths, heights)` is an empty `Board` on a grid of cells,
  and `place(figure, row, col, rowSpan, colSpan)` puts a panel in it, spanning cells, so that one plot can run across a
  whole row or column. `Board.sharedColumns()` and `sharedRows()` put the panels over the same columns, or rows, on one
  scale. A board is saved as an SVG with each panel at the size of its cells, and on a page as a CSS grid.
  `place(..., fill = true)` lets a persistence diagram, which keeps equal units, fill a wide cell (#110).
- `Labels(title = ...)` on a board draws the title above the panels (`Board.heading`); it was only the page's title. The
  color bar of a transformed scale (`Scale.color(transform = Transform.Sqrt)`) labels round numbers between its ends,
  each where the transform puts it (#97).
- A legend can have a box and columns: `Guide.legend(box = true, background = ..., opacity = ..., frame = ..., padding = ...,
  columns = 2)` (`withLegendBox(...)`, the settings `legend-box.background/opacity/frame/frame-width/padding/columns`,
  MATLAB `withLegendBox('white')` and `withLegendColumns(2)`). Without it a legend is drawn as before. The room inside
  a box grows with the legend's text, and columns that would run a legend off the figure or over the plot are given up
  (#103).
- An axis can cross the other at a value: `Scale.x(crossesAt = 0)` draws the x axis through `y = 0`, `Scale.y(crossesAt =
  0)` the y axis through `x = 0` (`Axis.crossesAt`, `withXScale(crossesAt = ...)`, the settings `x-axis.crosses-at` and
  `y-axis.crosses-at`, MATLAB `withXCrossesAt(0)`). The numbers stay beside the line, the label at the edge, and the
  margin the numbers needed goes to the plot. A value the other axis does not show leaves the axis at the edge, with a
  note under the plot (#104).
- `Palette.grayscale` (`withPalette("grayscale")`, `--palette grayscale`): `Palette.print` with no color, for a
  black-and-white print. Degrees differ by lightness and, as always, by marker shape; a heatmap uses ColorBrewer's Greys; a
  diverging scale (a cocycle's values) has a darker negative end than positive one (#97).
- `Palette.okabeIto` (`withPalette("okabe-ito")`, `--palette okabe-ito`): the eight colors of Okabe and Ito on `print`'s white
  surface, blue, vermillion and bluish green first (they stay apart side by side for every common color vision), with
  `print`'s heatmap ramp and blue-against-vermillion diverging scale; one look for both themes (#97).
- `Camera(azimuth, elevation, zoom)` (`Scene.withCamera`, settings `camera.azimuth/elevation/zoom`) sets the view of a 3-D
  scene: the saved `.svg` is that view, a page's canvas starts from it; a 2-D plot refuses it, and the CLI says so before
  computing.
- `Board.shared()` puts the panels on one scale; `Mark.Rule` (a line across the plot at one value) and
  `Mark.Diagonal(offset)` (the line `y = x + offset`, drawn in the plot's own scales).
- MATLAB: the figures returned by the `plot...` methods have the common tweaks as methods that take strings and numbers
  (`withTitle`, `withSize`, `withXScale('log')`, `withPalette`, `withDegreeColor`, `withTextScale`, `withLegend`, ...,
  and `save(path, 'dark')`); command line: `--title`, `--x-label`, `--y-label`, `--width`, `--height`, `--palette`,
  `--theme`, `--text-scale`, `--x-scale` and `--y-scale` for a `--plot`; also `--caption`, `--tag`, `--description` and
  `--look` (`default`, `print` or `clear`, the palette and style together) (#106). Boards from MATLAB and Java:
  `TDA4j.side(a, b)`, `TDA4j.layout(rows, cols, ...)`, and plain-argument `place`, `tagged`, `shared`, `withTitle`,
  `withPalette`, `withStyle`, `withTextScale` and `withSetting` on a `Board` (#105).
- `VantagePointTree(elements, distance)`: a vantage-point tree over any metric, with `withinDistance(query, radius)` (the
  boundary included) and `nearest(query, k)` (the first `k` of the stable sort by distance); and
  `MinimumEnclosingBall(points)`, the smallest ball around points in any dimension, with `center`, `squaredRadius` and
  `radius`. `SimplexIndexing.binomialInt` is `binomial` as an `Int`, for enumerating indices.
- `bar.birthCell` and `bar.deathCell` on the bars of a diagram: the simplex whose entry creates the class and the one
  that kills it (none for an essential class), as in GUDHI's `persistence_pairs`. Recorded by every engine that computes
  on simplices (`Cohomology`, `Ripser`, `ParallelRipser`, `Chunks`, `Naive`) and by the cubical cohomology engine, for
  cycles and for cocycles; `None` for the fast cubical and fast alpha engines. Cells are not part of a bar's equality.
- The same cells in the facades: `PersistenceResult.birthCell(i)` and `deathCell(i)` (MATLAB, Java), `Result.barCells(i)`
  (JavaScript), `--bar-cells` (command line), and `birthCells`/`deathCells` in the saved result file (a new optional pair
  of keys, so the format version stays 1).
- The algebra of barcodes grows products, Hom and duals: `Barcode.tensor` (the pointwise tensor product), `convolve`
  (the tensor product over the filtration parameter), `tor`, `kunneth` (the barcode of the homology of a product of two
  filtered complexes from the barcodes of the factors, for a cell entering at the larger or at the sum of its factors'
  values), `hom` (the internal Hom, right adjoint of `convolve`), `homDimension` and `dual`.
- `ProductComplex(x, y, combine)`: the product of two filtered complexes as a stream of `ProductCell`s, for any engine; it
  is what the Künneth formulas are tested against.
- `productBars`, `homBars`, `homDimension` and `dualBars` in the MATLAB/Java, JavaScript and Python interfaces, and
  `--barcode-op` with `--barcode-with` on the command line.
- `blockOrder` chooses which of two simplices filed under the same edge is older, the other half of the order `edgeTies`
  sets: `Persistence(points, engine = Persistence.Engine.ParallelRipser, edgeTies = Persistence.EdgeTies.Colexicographic,
  blockOrder = Persistence.BlockOrder.SmallerIndexFirst)` (`larger-index-first`, the default and Ripser's own convention,
  or `smaller-index-first`; MATLAB and Java `blockOrder`, the command line `--block-order`, JavaScript `blockOrder`). The
  bars are the same; the apparent pairs, and so the columns left to reduce, are not. Together with `edgeTies` it reaches
  the orders of ripser.cpp's `EDGE_LEXICOGRAPHIC` build and of Ulrich Bauer's `ripser-forest` and hybrid code (the table
  in the developer's guide says which pair is which). `Auto` takes the block-parallel engine for `smaller-index-first`;
  `Engine.Ripser` and `engine=ripser` refuse it.
- `EuclideanMetricSpace.point(index)` reads one point's coordinates, copied (#276).
- `complex` for circular and toroidal coordinates from MATLAB, Python and JavaScript: `h1Bars(points, numLandmarks,
  complex)`, `circularCoordinates(points, r, cocycleIndex, prime, numLandmarks, complex)` and
  `toroidalCoordinates(points, r, cocycleIndices, prime, reduce, numLandmarks, complex)` take `'cech'` or `'alpha'`
  (default `'vr'`, the route the shorter forms take) and work on the loops of the diagram of that complex over the field
  with `prime` elements, as `CircularCoordinates(diagram, ...)` does in Scala; Python and JavaScript take `complex="cech"`
  and `complex: 'cech'`, and `h1Bars` a `prime`. A Cech or alpha loop has radii for its bar, where the Vietoris-Rips
  loop has diameters; neither has a landmark form, so `numLandmarks` must be 0 with them. The TypeScript declarations of the npm package list these options, `numLandmarks` of the three
  functions included, and export `CoordinatesComplex` (#237).
- `Vectorization.bettiCurve`, `Vectorization.silhouette` (Chazal et al. 2014) and `Vectorization.persistenceEntropy`
  (Rucco et al. 2016), and the matching methods on the MATLAB and JavaScript results.
- `BarcodeDistance.slicedWassersteinDistance` (Carrière, Cuturi and Oudot 2017), and `BarcodeDistance.wassersteinMatching`
  and `bottleneckMatching`, which return the matching (pairs of bars and the bars sent to the diagonal), not only the
  distance.
- `BootstrapBand`: a resampling confidence band for the bars of one degree (Fasy et al. 2014);
  `diagram.longerThan(band.threshold)` keeps the bars beyond it.
- `ToMATo`: persistence-based clustering (Chazal, Guibas, Oudot and Skraba 2013) on any graph with a density, or on a
  point cloud through its nearest-neighbour graph, with the valley depths as a diagram to choose the merging depth from.
- MATLAB and JavaScript: `bootstrapBand`, `tomatoClusters`, `tomatoDiagram`, and `wassersteinMatching` and
  `bottleneckMatching` on a result.
- The user guide page "Telling features from noise, and clustering".
- `DiscreteMorse(stream, strategy)`: a filtration-respecting acyclic matching of a filtered complex (pairs of a cell and a
  facet that enter together, found by reductions or by coreductions), as a `MorseComplex` with its critical cells, the
  Morse boundary between them, `lift` of a cycle back to the original complex, and `stream`, the Morse complex as a stream
  of `MorseCell`s for `Persistence`, which computes the barcode of the original complex on fewer cells.
- `morseReductionFromPoints` and `morseReductionFromDistanceMatrix` in the MATLAB/Java interface, `morseReduction` in
  JavaScript, `tda4j.morse_reduction` in Python and `--morse-reduction` on the command line: the numbers of cells and of
  critical cells in each dimension, and the bars computed on the critical cells.
- `CechFiltration.Values`: the Cech value as a function of `Simplex` values and of the vertices in an array, on one
  cache. `RipserCofaceSimplexStream.FlatFiltration.perRun`: a filtration valuing the candidates of a run, one parent
  after another, can keep what it computed for the parent (#206).
- `Dowker.lift(diagram, relation)` moves every representative of a Dowker diagram to the other side of the relation,
  keeping the bars, by the chain map behind Dowker duality (`DowkerGeometry.lift` for one chain). With distances from
  landmarks to all the points (`WitnessGeometry.D`) it turns a loop through landmarks into a loop through the data
  points, at the bar's birth. A diagram of cocycles lifts too (`DowkerGeometry.liftCocycle` for one cocycle), and
  `CircularCoordinates` reads the lifted diagram with the complex on the points, so every point gets a circle coordinate
  from a computation on the landmarks. MATLAB and Python take the option `representativesOn` (`rows` or `columns`) in
  `computeFromRelation`, the command line `--representatives-on`, for cycles and cocycles.
- `AlphaDQPSettings.rescueRankTolerance` (default `1e-11`; 0 turns the second attempt off) (#135).
- `AlphaDQPSettings.keepWitnesses` (default `true`): whether `AlphaComplexDQP` keeps, for each simplex, the point of its
  restricted Voronoi cell the value comes from (`AlphaComplexDQP.witness`). `AlphaShapes` turns it off for the streams
  it builds, which never read the witnesses; set it to `false` too when only the filtration is wanted (#135).
- `edgeTies` chooses how edges of equal length are ordered in the two Ripser engines, and with it which of a simplex's
  longest edges it is filed under: `Persistence(points, engine = Persistence.Engine.Ripser, edgeTies =
  Persistence.EdgeTies.ReverseColexicographic)` (`lexicographic`, `reverse-lexicographic`, `colexicographic`,
  `reverse-colexicographic` or `shuffled`; MATLAB and Java `edgeTies`, the command line `--edge-ties`, JavaScript
  `edgeTies`). The bars are the same in every order. On inputs with many equal distances (lattices, integer metrics) the
  reverse orders leave fewer columns to reduce, and `ripser.cpp`'s `EDGE_LEXICOGRAPHIC` is `reverse-colexicographic`.
  Unset, `ParallelRipser` orders them lexicographically as before and `Ripser` has no edge order.
- `LayeredInorderSimplexStream.FlagGenerator.ofEdges(n, a, b, weight, threshold, deadline)`: the layers of the flag
  complex of any weighted graph in filtration order, with an optional per-vertex deadline after which a vertex joins no
  simplex (Sheehy's sparse Rips complex). `Generator` is the case of the complete graph on a metric.
- `useUnionFind` (default `true`) on `PackedRipserCohomologyEngine`, `CellularCohomologyEngine` and
  `PackedCubicalCohomologyEngine`: `false` reduces the vertices' coboundaries, with the same output (#194).
- `HarmonicChainBarcode(stream, maxDimension)`: the harmonic chain barcode of a filtered complex (Hou, Parsa and Wang),
  each bar a cycle orthogonal to every boundary that stays so for the whole bar, over the real numbers or the exact
  rationals (`Coefficients.Rationals`). `HarmonicChainBarcode.harmonicChains(stream, dimension, value, coefficients)` is
  a basis of the harmonic chains at one value.
- `HarmonicRepresentatives(stream, maxDimension)`: the ordinary barcode with the Basu-Cox harmonic cycle of each bar's
  birth as its representative, independent of how cells of equal value are ordered.
- The same through `harmonicChainBarcodeFromPoints` and `harmonicRepresentativesFromPoints` in the MATLAB/Java interface
  (with `...FromDistanceMatrix` twins), `harmonicChainBarcode` and `harmonicRepresentatives` in JavaScript,
  `tda4j.harmonic_chain_barcode` and `tda4j.harmonic_representatives` in Python, and `--harmonic chains` and
  `--harmonic representatives` on the command line.
- `HarmonicRepresentatives(..., representatives = Representatives.Cocycles)` gives each bar of the ordinary barcode its
  harmonic cocycle, born at the last value of the bar, instead of its harmonic cycle. The MATLAB facade, the CLI
  (`--harmonic representatives --representative-type cocycles`), JavaScript and Python take `representativeType`
  (`cycles` or `cocycles`) for the representatives; the harmonic chain barcode stays cycles only (#307).
- `HarmonicChainBarcode` and `HarmonicRepresentatives` take `orthogonalization`: `GramSchmidt` (the default) or
  `LaplacianSolve`, which keeps only the boundaries of a degree and solves for the chain a positive cell creates
  instead of keeping an orthogonal basis of all the cycles. Over the rationals the two give the same chains; the
  solve uses a fraction of the memory on a larger complex. Over the reals the two can pair a few bars differently
  when many values nearly tie. The MATLAB facade, the CLI (`--orthogonalization gram-schmidt|laplacian-solve`),
  JavaScript and Python take the option (#305).
- Interactive pages in 3-D and for large complexes (#331). `Plot.filtration3D` draws translucent balls around the points
  that grow with the slider (`Behavior.radius` now works on a layer of balls). With `link = true` its canvas is linked like
  the flat page: pointing at an item of the canvas chooses it, the chosen items get a halo, and a class chosen in the diagram
  draws its cycle in the canvas. `Plot.filtration` draws a complex of more than 20,000 cells on a canvas seen from above (a
  drag pans, the wheel zooms about the pointer) instead of an SVG, a seventh of the bytes and a hundredth of the elements;
  the new `canvas = true | false` chooses either way, and `maxCells` defaults to 200,000 (it was 20,000).
- Zoom reaches every flat axis a page can draw (#333). `Panel.zoomable` and `Interactive.zoomable()` handle logarithmic,
  square-root, symmetric-log and reversed axes, number formats (`%f` and `%e`, with the flags `-`, `+`, `0` and `,`, a width
  and a precision), number styles, slanted labels and minor ticks, and the axes follow with the numbers the plot writes for
  the range shown. Only a transform of your own, a logarithmic axis with a `-∞` line and another number format are refused,
  with the reason.
- Touch and keyboard for the interactive pages (#333). On a touch screen two fingers pinch and drag a flat picture, and pinch
  a 3-D canvas; one finger scrolls the page and a tap chooses. From the keyboard a picture takes focus: `+`, `-`, `0` and
  the arrows zoom and pan, and where a drag chooses, the arrows move a cross, `Enter` sets the corners of a rectangle and
  chooses, `Escape` lets go.
- The rest of the interactive pages (#342). `Behavior.followsZ` and the other `Follows` rules now work on a 3-D layer: a plane
  rises with a slider while the picture stays still. `Panel.Spatial.brushable` gives a 3-D canvas a `box` button that makes a
  drag draw a rectangle in the plane of the view; `PageState.brush` and `Interactive.touched` give its still and the keys it
  touches. A brushable flat picture has a `touch` button that lets one finger draw the rectangle. `Scene.withAxes` gives a flat
  scene (seen from above) an x axis and a y axis that follow the pan and the zoom, and `Plot.filtration`'s canvas of a large
  complex has them. In a picture where a drag chooses, `]` and `[` (or `Page Down` and `Page Up`) put the keyboard's cross on
  the next and the previous item and `Home` and `End` on the first and the last, so two `Enter`s around two items take the
  rectangle between them; a brushable 3-D canvas takes the same keys.
- The axes of a flat scene take what a figure's take (#344, #345). `Scene.withXLabel`/`withYLabel` (and `Labels(x, y)`) name them,
  and `withXScale`/`withYScale`/`withXYScale` (and `Scale.x/y/xy`) set a `transform` (log, square-root or symmetric log), the
  range the picture opens on (`min`, `max`, `padding`), the `breaks` and the printf `format` of the numbers, `visible`,
  `reverse` and the `grid`lines (`Lines.grid` styles them), in the still and on the canvas alike; the canvas's numbers,
  gridlines and labels follow the pan and the zoom. A control that moves an item (`Behavior.Follows`) works on transformed and
  reversed axes: the value goes through the axis. `Scene.withXRange`/`withYRange` are the plain-argument forms for MATLAB.
  A value with no place on its scale (zero on a log axis) is refused with the way out, and so are `position`, `crossesAt` and
  `minusInfinity` (a canvas's axes stay at the foot and the left edge of the plot area) and a transform of your own.
- `PageState.brush(panel, window)` and `Mark.Region`: the still of a rectangle a viewer has dragged out (a dashed box in the
  plot's units, with `select` for what it touches). On the page, `tda4j.brush(panel, [x0, x1, y0, y1])` draws or clears the
  rectangle and `tda4j.pointAt(panel, clientX, clientY)` gives the data under a point.
- Frames from every facade (#331): `tda4j --plot filtration --at 1.0 --frames 60 --output frames points.csv`;
  `chart.frames(count)` (the SVG texts, also in a browser) and `chart.saveFrames(directory, count)` (Node.js) in
  JavaScript. A Python plot with a slider or linked views shows as the live page in a notebook.
- Interactive plots (#102, #332). `Plot.filtration(points)` is a self-contained HTML page with a slider for the scale: the
  complex at that scale (balls, edges and triangles) beside the persistence diagram, where each class is a vertical
  segment from the diagonal up to the line that follows the slider, and a point once the line passes its death.
  `Plot.filtration3D` has the complex in 3-D, `barcode = true` swaps the diagram for the barcode, `stops = true` makes
  the slider step through the values at which the complex changes, and `Plot.filtrationOf` takes a complex and a diagram
  of your own. `PersistenceResult.plotFiltration(max)` / `plotFiltration3D(max)` (MATLAB, Java), `--plot filtration` /
  `filtration-3d` with `--at` (CLI), `plotFiltration(max)` (JavaScript) and `plot_filtration(max)` /
  `plot_filtration_3d(max)` (Python) draw a result's own complex.
- `Interactive`, the value behind those pages and the way to make your own: `Control` sliders, `Behavior`s that say what a
  control does to an item of a mark (`shownFrom`, `shownBetween`, `followsY`, `radius`, `custom`), `Panel`s of a figure or
  a scene with behaviors on its marks, chained as `Interactive().withSlider(...).withPanel(...)`, with
  `withScript(javascript)` and `tda4j.reactor` for behaviors of your own. The same behaviors give still pictures:
  `page.at(0.6)`, `frames(n)` and `saveFrames(directory, n)` (also `save_frames` in Python and `saveFrames` in
  MATLAB), the frames of a video or the slides of a talk. The user guide's plotting page has the recipe for an MP4 or a GIF
  with `ffmpeg`, and for PowerPoint.
- Every plot tweak (`+ tweak`, `withPalette`, `withStyle`, a `given Look`) reaches every panel of an `Interactive`.
- The pages of an `Interactive` can share a document with pages written by other runs (a reveal.js deck, a blog post): the
  element ids of a page carry a token drawn per run, so a second page's slider no longer drives the first's picture. The
  panels of a page shrink to a narrower slide or iframe, and stack when it is narrower still. The user guide has a
  reveal.js note.

- Linked views, brushing and zoom (the rest of #102). `Plot.exploreOn(points, bars)` is a page of the point cloud, the
  persistence diagram and the barcode that know about each other: pointing at a class in one lights it up in the others and
  draws its representative cycle on the points, a click keeps it chosen (shift-click adds, a click on the background lets go),
  and dragging a rectangle over the diagram or the barcode chooses every class it touches; the page lists what is chosen.
  `Plot.explore(bars)` is the diagram and the barcode alone, and `Plot.filtration(points, link = true)` links the views of the
  slider page, so a class chosen in the diagram draws its cycle on the complex at the slider's scale. Every picture zooms
  (buttons, or Ctrl and the wheel) and pans, and the axes follow with the numbers the plot would write for that range;
  `Panel.zoomable()` and `Interactive.zoomable()` do it for pages of your own, `Panel.selecting`, `brushable`, `Selection` and
  `Behavior.selected` make selections of your own. The stills follow: `page.at(PageState().select("class", 3).zoom(1,
  Window(...)))`. `plotExplore()` and `plotLinkedFiltration(max)` (MATLAB, Java, JavaScript), `plot_explore()` and
  `plot_linked_filtration(max)` (Python) and `--plot explore` / `linked-filtration` (CLI) draw a result's own bars and cycles.
  The user guide's plotting page has a section on it.
- `EulerCharacteristicCurve(points)`: the Euler characteristic of the Vietoris-Rips complex as a step function of the
  scale, up to simplices of dimension `maxSimplexDimension` (default 2). It counts the cliques of each edge's lens graph
  and builds no simplices; `curve(t)` and `curve.sample(tMin, tMax, resolution)` read it, and
  `EulerCharacteristicCurve.ofStream(stream)` counts the cells of any other stream (#191).
- The Euler characteristic curve from MATLAB, JavaScript and the command line (#248): `TDA4j.eulerCurveFromPoints` and
  `eulerCurveFromDistanceMatrix` (an `EulerCurveResult` with `scales()`, `values()`, `at(t)` and
  `sample(tMin, tMax, resolution)`), `eulerCurve` and `eulerCurveFromDistances` in the npm package, and `tda4j
  --euler-curve` with `--max-simplex-dimension`, which writes `scale,value` lines. The user guide's Euler curve section
  has a MATLAB tab.
- `FiniteMetricSpace.longestDistanceWithin` (override it where a space finds the longest short distance faster than by
  all pairs), `EuclideanMetricSpace.longestDistanceByQueries` and `longestDistanceByRows`, and
  `VantagePointTree.largestDistanceWithin(query, radius, maxMeasurements)` (#312).
- `MapAlgebra`: image, kernel and cokernel of a map of barcodes over any `Field`, so that a map which is an isomorphism
  over `Z/3` and zero over `Z/2` comes out right.
- `PersistenceMap`: the map on persistent homology induced by a map of complexes, from the two diagrams and the map of
  cells (`PersistenceMap.inclusion`, `PersistenceMap.simplicial` with the sign of the vertex permutation, or any map
  `cell => Seq[(cell, Int)]`), with `image`, `kernel`, `cokernel` and the matrix `entries` per degree. The diagrams need
  cycles that die with their bars (the default engine, `Cohomology`, `Ripser`; `Naive` and `Chunks` are refused), the
  same `characteristic` and `maxFiltrationValue`, and zero-length bars in the target.
- `PersistenceDiagram.representativesDieWithTheirBars`: whether a diagram's finite cycles are boundaries from their
  bar's death on.
- The map of a subsample's Vietoris-Rips complex into the sample's from every interface: `TDA4j.computeInclusionFromPoints`,
  `computeInclusionFromDistanceMatrix`, `computeMapFromPoints` and `computeMapFromDistanceMatrices` returning a
  `PersistenceMapResult` (MATLAB, Java); `inclusionMap`, `simplicialMap` and their `...FromDistances` (JavaScript);
  `--inclusion-of` (command line).
- `TakensEmbedding`: sliding-window embedding of a time series (or of a vector series) into a point cloud, with
  `delayByAutocorrelation` for a first guess of the delay.
- `GraphMetric.geodesic` and `GraphMetric.nearestNeighbours`: the shortest-path distances of a weighted graph, and of
  the nearest-neighbour graph of a point cloud (Isomap's), as a metric space.
- `WeightedGraph` and `FlagComplex`: the flag complex of a sparse weighted graph, grown from neighbour lists without
  an `n x n` matrix. `Persistence(graph)` computes it; `Ripser.readSparseGraph` reads a `sparse` file into one.
- `LowerStar`: the sublevel (and superlevel) filtration of a function on the vertices of a complex or a graph.
- `DirectedFlagStream` and `DirectedSimplex`: the directed flag complex of a weighted directed graph, whose simplices
  are ordered cliques.
- The user guide page "Time series, graphs and functions".
- `TDA4j.takensEmbedding`, `takensEmbeddingOfVectors` and `delayByAutocorrelation` in the MATLAB/Java facade, and the
  same three in JavaScript.
- The command line has `--bootstrap-band` (with `--band-dimension`, `--band-rounds`, `--band-alpha`, `--band-seed`,
  `--band-subsample-size`), `--tomato` (with `--tomato-k`, `--tomato-tau`) and `--takens-dimension` (with
  `--takens-delay` or `--takens-max-lag`), as the facade has them.
- `FiniteMetricSpace.neighbourListsWithin(threshold, maxEntries)`, a hook that returns a space's neighbour lists when it
  finds them faster than the pass over all pairs (`None` by default), and `VantagePointTree.indicesAndDistancesWithin`,
  the range query that gives each distance beside its index (#313).
- `PersistentLaplacian.Result.kernel`: an orthonormal basis of the kernel as chains on the cells at `from`, the persistent
  harmonic chains, one for each persistent Betti number. The facade result has `kernel()`, JavaScript `kernel`, Python
  `kernel` (an array of shape `(betti_number, len(cells))`), and the CLI writes `kernel-0`, `kernel-1`, ... lines (#307).
- `PersistentLaplacian.ofMap(source, target, dimension)(vertexMap)` is the persistent Laplacian of a simplicial map
  (Gülen, Mémoli, Wan and Wang): a matrix on the simplices of the target that the map hits, whose kernel has the
  dimension of the rank of `H_k(source) -> H_k(target)`. A second form takes two streams and a filtration value for each.
  Where the map sends several simplices onto one, the simplex of the target gets their number as its `weights` entry; for
  an inclusion it is the persistent Laplacian of the stream, entry for entry. `PersistentLaplacian.Spectrum` is the
  class `Result` and the new `MapResult` share (#307).
- The same from the other interfaces: MATLAB/Java `persistentLaplacianOfMapFromPoints` and `...FromDistanceMatrices`,
  JavaScript `persistentLaplacianOfMap` and `...FromDistances`, Python `persistent_laplacian_of_map` and
  `..._from_distances`, and the CLI flags `--laplacian-target` and `--laplacian-vertex-map`. Their results have
  `weights`, which is 1 for every cell of the ordinary persistent Laplacian (#307).
- `PersistentLaplacian(stream, dimension, from, to)`: the persistent Laplacian of a filtered complex, with its matrix,
  eigenvalues, persistent Betti number (the dimension of its kernel) and spectral gap, and the same through
  `persistentLaplacianFromPoints` in the MATLAB/Java interface, `persistentLaplacian` in JavaScript,
  `tda4j.persistent_laplacian` in Python and `--persistent-laplacian` on the command line.
- A Python package, `tda4j` (a wheel attached to each release; Python 3.10 or newer and Java 21 or newer): the MATLAB and Java interface
  with NumPy in and out, so `tda4j.persistence(points, max_dimension=1)` gives the bars, a representative and the
  creating and destroying cell of each, distances and vectorizations, plots, relative persistence, maps between barcodes,
  landmarks, Takens embeddings, ToMATo and circular coordinates. The wheel carries the fat jar; options are keyword
  arguments in snake_case, and Java exceptions are Python ones. It lives in `python/`; CI installs the wheel on Python 3.10
  and 3.13 and tests it, and the release attaches the wheel and publishes it to PyPI once the project is set up there
  (`RELEASE.md`).
- `Coefficients.Rationals` and `Coefficients.Rational`: exact rational coefficients (`BigInt` numerator and denominator,
  in lowest terms, a `Field`). `Persistence(..., coefficients = Coefficients.Rationals)` takes them in place of
  `characteristic`, for every engine and both kinds of representative; the facades take `field = Q` (`--field Q`).
  `PersistenceMap` refuses a map between a diagram over the rationals and one over the reals.
- `Relative(stream, inSubcomplex)` and `Relative.ofVertices(stream, vertices)`: the pair `(X, A)` as a stream, so that
  `Persistence` and every engine compute relative persistent homology `H(X_t, A_t)`. Its cells are `RelativeCell`s, the
  cells of `X` outside `A` with a boundary that drops the faces in `A`. `A` must be closed under faces (not checked).
- Relative persistence of the Vietoris-Rips complex from every interface: `TDA4j.computeRelativeFromPoints` and
  `computeRelativeFromDistanceMatrix` (MATLAB, Java), `relativePersistence` and `relativePersistenceFromDistances`
  (JavaScript), `--relative-to` (command line). A saved result records the points it was relative to (`relativeTo`).
- Perea's sparse circular coordinates: the loop is found on the nerve of the balls around a few landmarks, and every
  point gets an angle by a partition of unity over those balls, so circular and toroidal coordinates scale to many
  points (20,000 points from 50 landmarks in a few seconds). `numLandmarks` on `CircularCoordinates.h1Bars`, `compute`
  and `computeToroidal` chooses maxmin landmarks; `CircularCoordinates.sparse(diagram, relation)` and `sparseToroidal`
  take the Dowker diagram of your own landmarks or cover. MATLAB `h1Bars`, `circularCoordinates` and
  `toroidalCoordinates` take `numLandmarks` as one more argument, Python `num_landmarks`, JavaScript the option
  `numLandmarks`.
- `Figure.withOpaqueBackground()` and `Scene.withOpaqueBackground()` (MATLAB: `fig.withOpaqueBackground()`) draw the
  background in a saved `.svg` too (#253).
- `Relative.ofBoundary(grid)`: an image or volume modulo its boundary, so that a curve from edge to edge is a cycle of the
  pair, and `CubicalGridStream.onBoundary(cube)`, the set of cubes it divides out.
- The demo REPL runs in a browser tab: a page that needs nothing installed, with the same imports and session as
  `tda4j-demo-<version>.jar` and each plot under the line that drew it. It is published on the docs site under
  `/playground/`; `sbt webSite` in `demo/` builds it for another host. It starts in 20 to 30 seconds and computes
  roughly ten times slower than a Java runtime (`demo/README.md`, "In a web page").
- The demo REPL as a container image, `ghcr.io/appliedtopology/tda4j-demo`, for a machine with Docker and no Java:
  `docker run --rm -p 127.0.0.1:7681:7681 -p 127.0.0.1:8337:8337 ghcr.io/appliedtopology/tda4j-demo` serves the REPL as
  a terminal in a web page on port 7681 and the plots on port 8337 (`demo/README.md`, "In a container").
- `Plot.viewWith(target) { ... }` hands every plot that the block `view()`s to `target` instead of the live viewer,
  for a program that hosts a session and has its own place for plots.
- The live viewer listens on another address than `127.0.0.1` when the system property `tda4j.plot.host` or the
  environment variable `TDA4J_PLOT_HOST` names one (`0.0.0.0` for every address), which a container that publishes the
  viewer's port needs. The default is unchanged: only the machine itself can reach the page.
- `ZigzagPersistence`: the persistent homology of a sequence of complexes in which each is included in the next or the
  next in it, as intervals over the positions of the sequence, with a representative cycle at each bar's birth. The input
  is a list of `ZigzagStep`s (`Add`, `Remove`) from a starting complex, or a list of complexes (`ofComplexes`, with
  `Link.Union` or `Link.Intersection` between complexes that are not nested, for a changing point cloud).
- `zigzagFromSteps` and `zigzagFromComplexes` in the MATLAB/Java interface and in JavaScript, `tda4j.zigzag_from_steps` and
  `tda4j.zigzag_from_complexes` in Python.

### Changed

- `engine=fast-cubical` on Scala.js is 8 times faster on a 2048² noisy image (129 s to 15 s, 1.8 times the JVM): the sort of
  each region's boundary no longer allocates an array as long as the whole scratch array on every call, and its keys are
  `Int`.
- `Persistence` with `Engine.Ripser` (and the MATLAB and CLI `engine=ripser`) is about 15-20 % faster on large Vietoris-Rips
  computations: a simplex is decoded from its index with a narrowed search and no sort (#220).
- The JVM build shares more of its work between threads, with the same answers: the Helix triangulation (the walk evaluates
  the next queued facets together), the face tables, alpha values and sort of `HelixDelaunay` and `BowyerWatsonDelaunay`, the
  sort of each dimension and the coboundary blocks of the cohomology engine, and the cycle representatives of each death
  dimension. `AlphaDQPSettings.parallel` and `parallelFiltrationValue` (Cech, DTM-Rips, sparse Rips, witness) are on by
  default. On 4 cores: Helix in R^5 and R^6 about 2x, DQP without a radius 3x, Cech 2x, sparse Rips 1.7x, the verb on 30,000
  points in R^3 1.5x. `-Djava.util.concurrent.ForkJoinPool.common.parallelism=0` runs everything on one thread; Scala.js
  always does.
- The alpha complexes of `HelixDelaunay` and `BowyerWatsonDelaunay` are `FlatLayerStream`s: the verb reduces them from
  arrays, without a `Simplex` per cell.
- `PackedRipserCohomologyEngine` pairs a column with its oldest cofacet of the same diameter without reducing it when no
  earlier column has that cofacet as its pivot (Bauer's emergent pairs, #57). The bars, pairs and representatives are
  those of the run without it (`useEmergentPairs = false`, a new last constructor parameter). On the Ripser paper's
  data sets it saves up to 4 % of the time and, where many columns are stored (`o3_4096`), 22 % of the live heap.
- Persistence of images (`Persistence(Image(...))`, `FastCubicalHomologyEngine`, `PackedCubicalCohomologyEngine`)
  allocates a third to a half as much and runs 7 to 18 % faster, with the same bars and representatives term for term (#56).
  With a heap that follows the live data, random noise of 96 x 96 x 96 now needs 0.54 GB of RSS (was 0.94; CubicalRipser
  0.43, GUDHI 0.51) and runs in a 300 MB heap, and of 2048 x 2048 1.25 GB (was 1.36; CubicalRipser 1.0, GUDHI 1.4).
- `Persistence(points, complex = AlphaShapes)` builds the alpha complex only up to the points' minimum enclosing radius
  when no `maxFiltrationValue` is given, as the Vietoris-Rips and Čech complexes already did. The diagram is the same
  (past that radius the union of balls is contractible); the long thin simplices along the hull of the triangulation
  are not built.
  `AlphaShapes.upToEnclosingRadius(points)` is that stream; `AlphaShapes(points)` is still the whole complex. The
  MATLAB and CLI `complex=alpha` do the same (`engine=fast-alpha` still takes the whole triangulation): the bars are
  unchanged, `numCells` is smaller (313 instead of 325 on the tutorial's noisy circle). Pass `maxFiltrationValue =
  Double.PositiveInfinity` (MATLAB and CLI: `Infinity`) for the whole complex (#215).
- `FiniteMetricSpace.minimumEnclosingRadius` (the default radius of every point-cloud computation, and the scale of
  `significant()`) is found without allocating, giving up on a point as soon as it cannot beat the best so far: 2.8 s
  to 2 ms for 10,000 points in 3-space (#209). A `EuclideanMetricSpace` works on squared distances and no longer fills
  its distance cache for it. A space with a faster way overrides the protected `scanEnclosingRadius`. The value is the
  same; the empty space raises `UnsupportedOperationException` with a message.
- `VietorisRips(...)` builds `Implementation.RipserCoface` by default (was `Enumerating`, which tests every vertex set of
  a dimension and is now the slowest choice). The complex is the same, cell for cell and in order; it is built as
  arrays, which the cohomology engine reduces without a `Simplex` per cell. `keepCriterion` and `filtrationValueOverride`
  work on it as before (they are parameters of the stream classes); `Implementation.Enumerating` is still there.
- A text cut at a `limit`, and the width a legend makes room for, follow the advance widths of the letters
  (`TextWidth.of(text, size, family, bold)`: Helvetica, Times, their bold faces, or a fixed width by the font list)
  instead of 0.6 em for every character, so a row of `W`s is cut sooner than a row of `i`s; a legend of two-letter
  entries is 0.3 pixel wider than before (#108).
- A result's `plotRepresentative(i)` draws a cocycle restricted to the complex at its bar's birth, the few edges that
  close the loop, instead of the whole cocycle across the data (#75). `plotRepresentative(i, Double.PositiveInfinity)`
  (CLI `--at Infinity`) draws it whole; `Plot.cocycle` itself is as it was.
- A result's `plotComplex(at)`, `plotComplex3D(at)` and `plotRepresentative(i, at)` draw the complex the computation
  built, for every point-cloud complex: witness (on its landmarks), `dtm-rips`, `dtm-alpha` and `sparse-rips` as well as
  `vr`, `cech` and `alpha`, with the alpha backend and parameters the result used. Past the result's
  `maxFiltrationValue` the plot stops there and says so (#76).
- The brand is Teal & Gold (was Slate & Gold): the teal is `#1a729b` (`#81bde0` in dark mode). The default plot palette
  (`Palette.brand`) and the live viewer follow: degree 0 is `#1a729b` and degree 1 (gold) is `#b58605` in light mode, and the secondary ink is
  teal; the other slots are as they were.
- `BarcodeDistance.bottleneckDistance` no longer builds the all-pairs cost matrix: near pairs are found in a window of
  the other diagram sorted by birth, and feasibility is two matchings (one covering the bars too far from the diagonal on
  each side). The values are the same; two random diagrams of 1,500 bars took 22 s and take 0.2 s.
- The cohomology engine (`Persistence.Engine.Cohomology`, the default for alpha, Čech, witness, Dowker, DTM, sparse Rips
  and explicit complexes, also in MATLAB and the CLI) reduces simplices with `Int` vertices on flat arrays instead of
  `Simplex` objects. The bars and representatives are the same term for term. The alpha complex of 10,000 points in R³
  takes about a sixth of the time, that of 40 points in R¹⁰ to degree 9 about a tenth.
  `CellularCohomologyEngine(packSimplices = false)` keeps the old reduction.
- The Helix alpha backend (what `AlphaShapes` uses above 4-D) builds the faces of its triangulation in time linear in
  their number and makes the `Simplex` objects of a dimension only when it is read. 40 points in R^8 take 7 s (was
  105 s), in R^10 about a minute (the dimension sweep timed out after an hour); the simplices, values and order of the
  stream, and the barcodes, are the same bit for bit.
- A persistence diagram's legend is at its lower right, inside the shaded half plane, and the plot takes the room the legend
  column had. (`withLegend("right")` puts it back.)
- A barcode and a diagram carry a `<desc>` (their counts by degree) in the SVG.
- A board of panels with no background (`Style.clear`) saved as an `.svg` has no background rectangle of its own either.
- A plot's colors for data follow its palette: a persistence image, an image, a cocycle and circular coordinates hold
  their values (`Paint.Value`) and a `ColorScale` colors them when drawn.
- The `∞` line of a persistence diagram and its diagonal run across the whole plot.

- Čech, DTM-Rips, sparse Rips and Dowker are several times faster, with the same cells and barcodes (the witness
  complexes share the loop and were not timed). The reduction was under a tenth of the time. The rest was the coface
  loop that generates the cells: its candidate list (every smaller vertex for every simplex; now the vertices adjacent
  to the whole simplex), lookups keyed by `Simplex` in the filtration caches and the ordering, a second pass
  `Persistence` made over the complex to find its largest value (`CellularCohomologyEngine.largestFiltrationValue` gives
  it now), and a `Simplex` for every candidate. The streams now build each dimension as vertex and value arrays
  (`FlatLayerStream`), with an array-level value function per complex, and the cohomology engine reduces those arrays
  without making a `Simplex` for any cell it does not return a representative of. One cold JVM each, 4 cores: Čech of 80
  points in R³ to degree 2 101 s to 14 s, Dowker 300 x 100 to degree 1 24 s to 1.6 s, DTM-Rips of 600 points to degree
  1 32 s to 1.0 s, sparse Rips of 96 points to degree 2 38 s to 1.1 s. A `keepCriterion` must keep the edges of every
  simplex it keeps, and the default one (`CofaceSimplexStream.keepAll`) is what lets a stream skip building a `Simplex`
  to ask it.
- `Persistence(points, complex = AlphaShapes)` and the MATLAB, CLI, Python and JavaScript `complex=alpha` build the alpha
  complex with the DQP backend, instead of a Delaunay triangulation, when the points have at least 8 coordinates and
  `maxDimension` is at most 2 below that (`AlphaShapes.prefersDQPAtEnclosingRadius`, `AlphaShapes.dqpMinAmbientDimension`).
  DQP builds only the simplices up to dimension `maxDimension + 1`, a triangulation every dimension. For 40 uniform points
  and `maxDimension = 4` it is 3 times faster in 8 dimensions, 8 times in 10 and 28 times in 12 (with a fifth of the
  memory), and in 15 dimensions the only backend that finishes (66 s; the triangulations were stopped after an hour).
  The top degree `d - 1` stays on the triangulation, where DQP needs up to 2.5 times the memory. The barcode is
  the same in general position; `AlphaBackend` given explicitly, and the whole complex, are unchanged.
- `EuclideanMetricSpace` takes a snapshot of its coordinates on construction, so changing the arrays passed in, or any
  array it hands out, no longer changes its distances, its minimum enclosing radius or the filtrations built on it
  (#276).
- `BootstrapBand` builds and keeps no representatives, only the bar endpoints it compares (#281).
- `Engine.Cohomology` on simplices with `Int` vertices (the Vietoris-Rips stream, alpha, Cech) finds a face by one `Long`
  key where the vertices fit in it (one memory read per lookup instead of two), lays out each coboundary block on all
  threads, and no longer reduces the degrees above the stream's `homologyDegreeLimit` only to discard their bars. The
  bars and representatives are unchanged (`PackedSimplexCohomologySpec` compares them with the unpacked reduction term for
  term, on one thread and on several). On the Vietoris-Rips stream of 250 uniform points in R^3 the call takes 7.8 to 9.1
  s instead of 11.8 to 13.0 s, on 150 points on S^2 4.8 to 5.3 s instead of 6.5 to 7.2 s (4 cores, median of 5 trials, two
  JVMs in each of two series). Peak memory is unchanged (#251).
- The cohomology engine accepts a cell set with no cell in a dimension when the cells above that dimension have no
  boundary, as a Morse complex can; a missing dimension under cells that do have a boundary is still refused.
- The Dowker and Cech complexes build their layers faster, with the same cells, values and order. A Dowker candidate is
  valued from the largest entry of each witness over its parent's rows, computed once per parent; building the layers of
  a 300 by 100 relation (4.5M triangles) takes 3.4 s instead of 8.1 s, a 200 by 400 relation 2.2 s instead of 8.6 s, a
  60 by 200 relation to dimension 3 0.5 s instead of 2.1 s. The Cech value of a simplex is computed from the vertices in
  an array and the values of its facets are kept in a table keyed by vertex arrays instead of a `Simplex`-keyed map;
  building the layers of 80 points in R^3 to dimension 3 takes 3.8 s instead of 15.2 s (median of three trials, one JVM
  each, a 4-core sandbox; the reduction is not included) (#206).
- The DQP alpha backend (`AlphaShapes` with `AlphaBackend.DQP`, and `Auto` when a radius is given) is several times faster
  in high ambient dimension with a high degree cap: 60 uniform points in R^7 up to degree 6 take 5.5 s instead of 32.9 s,
  in R^8 up to degree 7 23.5 s instead of 105 s, and the peak heap in R^8 halves. The complex, its order and its barcodes
  are unchanged (#135).
- The DQP alpha backend keeps its simplices and values in the same flat face tables as the triangulation backends
  instead of two `Simplex`-keyed hash maps, and the alpha streams no longer keep a witness point per simplex. On 40
  uniform points in R^9 up to degree 8, with 4 cores, the build takes 7.4 s instead of 11.1 s and the live data after it
  is 390 MB instead of 540 MB. The complex, its order and its values are unchanged, to the last bit (#135).
- `EdgeCollapse.collapse` is about ten times faster on dense graphs, with the same graph: up to 4,096 points it keeps
  the graph as a matrix and bit sets and tests the dominators of an edge incrementally. Collapsing 1,200 uniform points
  in R^3 at their enclosing radius takes 10 s instead of 98 s, 800 points 2.8 s instead of 29 s (median of trials, one
  JVM each, a 4-core sandbox) (#256).
- `FastCubicalHomologyEngine` (and so `Persistence` on an image) is much faster at writing representatives for an image
  with many equal maxima, such as a tiling or a distance image of a pattern: of two components born at the same value
  the smaller dies, so the regions it walks to write cycles stay small. The bars are the same; a bar whose two
  components were born at the same value may now have the other component's boundary as its cycle (still a valid cycle,
  born and dying with the bar). A Truchet pattern of 1024 x 1024 pixels in a frame took 87 s and takes 4 s (#290).
- DTM-Rips, sparse Rips and the edge-collapsed Vietoris-Rips complex build their layers from a weighted edge list with
  the layered in-order generator (`LayeredInorderSimplexStream.FlagGenerator`), so the cells above the edges are
  produced in filtration order and are never sorted. Same cells, values and order as before (`FlatLayersSpec` compares
  each with the complex built from cells); building the layers, median of three trials, one JVM each, takes 2.2 to 2.5
  times less for DTM-Rips (100 to 160 points) and sparse Rips (300 to 600 points), and an edge-collapsed complex of 2,500
  to 4,000 points takes 5 to 7 times less because the pairs the collapse removed are no longer scanned (#190).
- Degree 0 is paired by union-find over the edges in `PackedRipserCohomologyEngine`, `CellularCohomologyEngine`,
  `PackedCubicalCohomologyEngine` and the parallel Ripser engine (`Engine.ParallelRipser`), not by reducing the vertices'
  coboundaries as columns. The bars and representatives are the same, term for term. H0 of 4,000 random points in the
  unit cube takes 2.7 s instead of 12.3 s and runs in a 400 MB heap, where 800 MB was not enough. `CellularCohomologyEngine`
  does it when every edge is `c·(v - u)` between two cells of the stream or has no boundary, and reduces degree 0 by
  columns on any other complex (#194).
- `PackedRipserCohomologyEngine.apparentPairCount` and `emergentPairCount` count the simplices of degrees 1 and up: a
  vertex is no longer paired as an apparent or an emergent pair (#194).
- `HarmonicRepresentatives.ofDiagram` refuses a diagram with a bar of length zero with a message that says why: such a
  bar is not a class of the persistence module and has no harmonic representative (#307).
- `Plot.filtration`'s `maxCells` default is 200,000, with the canvas above 20,000 cells (#331).
- A scene with `withAxes`, and the canvas of a large `Plot.filtration`, draws gridlines at the numbers, as a figure does
  (#344). `Scale.x(grid = false)`, `Scale.y(grid = false)` or `Style(grid = false)` takes them away.
- On a brushable canvas a key that moves the cross, steps to an item or lets go redraws the picture once, not twice (#344).
- `Persistence` with the default `Representatives.Cycles` on a Vietoris-Rips complex of points (`Engine.Ripser`) takes
  1.4 to 1.9 times less: the pass that derives the cycles no longer reduces the boundary of an apparent pair that is not
  reported, which is most of the pairs. The bars and cycles are unchanged, term for term. (Torus of 1,000 points in R^3,
  degrees 0..2: 1.8 s to 1.0 s on one thread.) The cocycles run is untouched (#223, #194).
- `Persistence(points, ...)` on a large point cloud finds the longest edge for the diagram's `lastFiltrationValue` much
  faster. The serial pass over all pairs became `FiniteMetricSpace.longestDistanceWithin(threshold)`;
  `EuclideanMetricSpace` answers it by one neighbour query per point on all threads above 8,192 points, and falls back to
  the pass over all pairs on all threads where the threshold keeps so many pairs that the queries would not pay. The value
  is the same. On 100,000 uniform points in the unit cube with a threshold keeping about ten neighbours per point the
  pass takes 0.37 s instead of 15.7 s; on 50,000 points of a torus, 0.45 s instead of 6.1 s; where almost every pair is an
  edge, 3.0 s instead of 15.5 s (median of three trials, one JVM each, a 4-core sandbox) (#312).
- A Euclidean point cloud above the distance cache (8,192 points) gets its neighbour lists, and the longest edge the
  verb reports, from one vantage-point-tree query per point on all threads, instead of a serial pass over all pairs, in
  `Engine.Ripser` and `Engine.ParallelRipser`. The lists are the same to the last bit; where a query would measure more
  than a quarter of the points, the pass runs as before (#313).
- `Engine.ParallelRipser` (what `Auto` picks with several threads or `blockOrder = SmallerIndexFirst`) is much faster and
  needs much less memory when it asks for cocycles or bars. It finds the columns of the coboundary matrices from the
  maximal-facet forest of the edge order instead of listing every simplex, and keeps a working column as lazily generated
  cofacet streams instead of a heap of every entry of every added coboundary.
  The bars, the cocycles and the reduction are the same: on one thread a 32 x 32 lattice to degree 3 takes 0.06 s instead
  of 6 s, 192 points on a sphere to degree 2 0.1 s instead of 0.7 s, and a torus of 1,000 points to degree 2 2 s in 315 MB
  where the heap ran out of 3 GB. A run that asks for cycles keeps its pairing and lists the simplices as before. The edge
  ranking sorts the lengths with a primitive merge sort (the order of equal lengths is unchanged).
- The rank of the persistent Laplacian's factor is cut at a singular value of at least `1e-9`, as well as relative to the
  largest one: a Laplacian that is zero up to rounding no longer counts its noise as rank (#307).
- `PackedRipserCohomologyEngine` (the engine behind `Persistence` for Vietoris-Rips on points) decodes each simplex once
  when it tests for an apparent or emergent pair, and finds the youngest facet of a cofacet that has its diameter from the
  cofacet's longest edges instead of recomputing every facet's diameter. The bars and cocycles are unchanged (same digests
  over F_2 and F_17). Runs take 1.2 times less on 1,000 points in R^3 (degrees 0..2, threshold 0.4), 1.3 to 1.5 times less on
  1,000 points on S^2, 1.5 to 1.7 times less on 40 to 60 points in 10 and 16 dimensions (4 cores, median of 5 to 7
  trials, two JVMs per variant) (#194).
- `SimplexIndexing.cofacetCursor`/`facetCursor` (and the two-word `WideSimplexIndexing` ones) accept the already decoded
  vertices of the simplex, and `FacetCursor.position` says where in the simplex the removed vertex was.
- The Vietoris-Rips stream (`VietorisRips(...)`, the default construction) builds its dimensions with the layered in-order
  generator instead of the coface loop and a sort of each dimension, for up to 2^15 points. Same cells, values and order
  (`FlatLayersSpec` compares the layers bit for bit); building the layers takes 2.3 to 4 times less on uniform clouds (100
  to 250 points, median of 9 trials), and `Engine.Cohomology` on such a stream takes 1.5 to 2 times less end to end (150
  points on S^2: 9.8 s to 6.4 s; 250 points in R^3: 23 s to 12 s). On a lattice whose distances take a handful of values
  the layers take about as long as before. The stream keeps 4 bytes more per simplex of its top dimension (#251).
- `LayeredInorderSimplexStream.sortIndices` merges only the overlap of neighbouring blocks, so a nearly sorted sequence is
  sorted faster; it is an `inline` method now (same signature, same stable result).
- The MATLAB, CLI and JavaScript `engine=cohomology` and `engine=naive` on a Vietoris-Rips complex build the complex
  the way `Persistence` does, instead of by the older per-simplex enumeration: the same bars and representatives,
  about 50 times sooner (100 uniform points in R^3, degrees 0..2: 22 s to 0.4 s on the JVM; 60 s to 1.0 s in
  JavaScript, which runs this about 2.5 to 3 times slower than the JVM).
- The layered in-order generator, `ParallelRipser` and the Euler characteristic curve read the edges of a Euclidean or
  explicit metric space without boxing and along a row of the distance cache: the edge pass of a Vietoris-Rips
  stream takes 2 to 7 times less (3,000 points in R^3: 125 ms to 31 ms; 8,000 points: 900 ms to 130 ms; an explicit
  matrix of 3,000 points: 145 ms to 76 ms). Bars, cells and their order are unchanged (#268).
- A `keepCriterion` of a Vietoris-Rips, DTM-Rips or sparse Rips coface stream is now forwarded to the layered in-order
  generator (it was only honoured by the coface loop): the stream's layers are built in filtration order whatever the
  criterion, so experiments that restrict the complex keep the fast path. The criterion must be closed under faces
  (every face of a simplex it keeps is kept, vertices and edges included), which was only said of edges before; it is
  not checked, and a criterion that breaks it has no defined answer. Listing a stream's vertices or edges with
  `iterateDimension` now applies the criterion to them too, as the engines' array layers already did (#268).

### Fixed

- `Chain.hashCode` agrees with `Chain.equals` (#58). Chains were equal as formal sums but hashed by identity, so a
  `Set` of chains held two equal ones and a `Map` keyed by chains missed a present key. Equal chains now hash alike
  whatever their storage, order, deferred entries or spelling of an `Fp` coefficient; over the reals, which compare within
  a tolerance, the hash covers the cells only.
- `Numbers.locale("ar")`, `"fa"` and the other locales that write their own digits (Burmese, Bengali, Nepali,
  Marathi, ...) take their separators for the digits 0 to 9 the plot writes; `ar` gave the Arabic decimal separator `٫`
  between Latin digits. On Scala.js the invisible direction mark that `Intl.NumberFormat` puts before a minus sign is
  left out (#107).
- The packed Ripser engine, which `Persistence` uses for point clouds and metric spaces (also in MATLAB and the CLI), no
  longer fails with `binomial(n, k) overflows Long` once C(n + d + 2, d + 2) passes 2^63 for `maxDimension = d`
  (about 16,000 points to degree 3, 122,000 to degree 2). It numbers the simplices with two words from there on, and
  chooses before the run: a run whose indices fit in one `Long` is the engine as it was. Past 126 bits (hundreds of
  millions of points) the constructor says to lower `maxDimension`.
- `VietorisRips(..., implementation = Inorder)` listed tied simplices out of the stream's order, and on tied distances
  (points on a grid) some simplices twice; it now builds `LayeredInorderSimplexStream`.
- The alpha complex on the BowyerWatson, Helix and Default backends gave a different filtration, and extra H1 bars, for
  points spanning less than about 0.1: the `1e-5` tolerance was absolute. It is now a fraction of the extent
  (`EpsilonFactor`), so the barcode of `c * points` is `c` times that of `points`.
- `Cech`, `Witness`, `Dowker`, `DtmRips` and `SparseRips` built dimension `d + 1` by enumerating and testing every
  `(d + 1)`-subset of the points instead of extending the simplices kept in dimension `d`, so a sparse complex cost as
  much as a dense one; they extend the kept simplices, and give the same complex cell for cell.
- A file in the wrong format was read as a different space instead of refused: `CSV.readLowerTriangularDistanceMatrix`
  accepted a full matrix (as a point set one larger) and ragged rows, `CSV.readPointCloud` and `readFullDistanceMatrix`
  accepted rows of different lengths, `Ripser.readDistanceMatrix` failed on a trailing blank line, and
  `Perseus.readCubicalImageData` ignored values beyond its grid. Each now says which row or line is wrong; a token that is
  not a number is named with its line.
- `PointCloud` accepted points with different numbers of coordinates (distances used the shorter prefix) and NaN or
  infinite coordinates; `Persistence` of an empty cloud failed with `empty.min`, and with `maxFiltrationValue = NaN` it
  returned the barcode of nothing. Each is refused with a message that names the problem.
- `PersistenceDiagram.bettiNumbers` of `d.at(f)` was all zeros (the classes alive at `f` are closed bars `[birth, f]`,
  not essential ones); it counts the classes alive at the end of the diagram, so `d.at(f).bettiNumbers` is the Betti
  numbers at `f`.
- A `characteristic` above 10^6 (`FiniteField.MaxPrime`) is refused with a message; a prime of 10^9 used to run out of
  memory building its inverse table.
- `FiniteField(p)` with a `p` that is not a prime failed on first use with "/ by zero"; it says that `p` must be prime.
- `fig.copy(palette = ...)` left heatmaps, cocycles' values and the color bar in the palette the plot was built with.
- `DistanceToMeasure` through the vantage-point search returned fewer than `k` neighbours for some `k` that is a sizeable
  fraction of the number of points (a defect of the Java library it used); it returns `k`.
- `CofacetIterator` reported vertices that are close to only some of the simplex's vertices as cofacets, and some cofacets
  twice; it gives each cofacet of the sparse complex once, in order of its diameter.
- `complex=alpha` and `complex=dtm-alpha` through MATLAB, the CLI and the JavaScript API honor `maxDimension` (default 2)
  like every other complex: the complex is built to one dimension above it and no bar of a higher degree is reported.
  They built and reduced the whole complex, so points in d dimensions gave bars up to degree d - 1 and the dual-QP backend
  took hundreds of times longer on Scala.js than on the JVM (#228); pass `maxDimension` = d - 1 for the old output.
- Through MATLAB, the CLI and the JavaScript API the engines no longer build representatives for zero-length bars that
  `includeZeroLength = false` drops afterwards (about 6 times the bars of a noisy image, 3 GB against 730 MB of heap for a
  2048² image on the JVM).
- `EuclideanMetricSpace` rejects ragged coordinate arrays, naming the point and the dimension, instead of silently
  dropping coordinates from the distance (#275).
- `ParallelPackedCohomology` expands cocycle logs iteratively, avoiding stack overflow on deep substitution chains, and
  reports a cyclic log as an error (#277).
- `PersistenceMap` converts integer coefficients in logarithmic time, and `Int.MinValue` no longer becomes zero (#280).
- `Persistence` with `Engine.Cohomology` (what `Auto` picks off Vietoris-Rips complexes and grids) and
  `representatives = Representatives.Cocycles` no longer builds a bar and a cocycle for every cell of the stream's top
  degree only to drop them: 150 points on a sphere, degrees 0 to 2, took 45 s and over 8 GB of heap and now take 9 s in a
  1 GB heap, with the same 190 bars. `CellularCohomologyEngine.persistentCohomology` and
  `PackedCubicalCohomologyEngine.persistentCohomology` leave out the bars above a truncated stream's
  `homologyDegreeLimit`, as `persistentHomology` and `Involution.cocycleBars` do (#199).

- Every engine that reads a stream now stops at the stream's `homologyDegreeLimit`, whatever degree it was asked for.
  `CellularPersistenceInChunksEngine` (default `maxDim = 5`, `PersistenceEngine.chunks(5)`) and the one-argument naive
  cursor `CellularHomologyEngine.persistentHomology(stream)` used to report the unpaired cells of a truncated stream's top
  dimension as essential classes of a degree the stream was not built for; the explicit-degree naive cursor now takes the
  smaller of its argument and the limit. A hand-built complex that really wants its top degree must not be a
  `Truncated`/`LimitedCofaceSimplexStream` (use `ExplicitStreamBuilder`).
- `FastCubicalHomologyEngine.persistentHomology` takes a `maxDimension` like `FastAlphaHomologyEngine`: below the top
  degree of an image it no longer walks the dual graph or builds the top degree's representatives only to drop them;
  `Persistence(image, maxDimension = k, engine = FastCubical)` and the MATLAB facade pass it.
- `Engine.Chunks`, `Engine.Naive` and the other users of a Vietoris-Rips stream's `filtrationOrdering` no longer throw
  `binomial(...) overflows Long` on a complex whose vertex sets are indexed past 2^63 (1,000 points with a cell of 8
  vertices is enough): ties are broken by `SimplexIndexing.colexOrdering`, the order of the combinatorial index without
  its width limit (#198).
- The DQP alpha backend no longer drops valid simplices of large circumradius. In high ambient dimension (7 and up) it ruled
  out simplices whose active-set pivot was small, and every coface with them: 40 points in R^9 up to radius 20 lost up to
  106 cells, and the barcode of the whole complex in R^10 had spurious classes that never die (15 in degree 9 where the
  true barcode has none). Such a candidate is now solved again with a smaller tolerance and kept only if its multipliers
  satisfy the optimality conditions against the data. Every bar born within 3.5 times the enclosing radius now equals
  GUDHI's, in every degree, for 40 points in R^10. Simplices of circumradius above about a hundred times the point spacing
  still have approximate values; give `maxRadius` rather than building the whole complex with DQP (#135).
- `PersistenceResult.cycleVertices(i)` and `cycleCoefficients(i)` read a bar's chain in two separate steps and could
  pair a coefficient with another cell's vertices when the chain's storage reordered between the two reads. They read the
  chain in cell order now. (Seen with the harmonic chains; the chains of the other engines were not seen to be affected.)
- `Engine.ParallelRipser` with two-word simplex indices on Scala.js sorted the keys of each block with
  `java.util.Arrays.sort(a, from, to)`, which allocates a scratch array as long as the whole key array on every call (a
  spec shows it on Scala.js), so the sort took time quadratic in the number of blocks. It now sorts each range in place
  (`Parallel.sortLongs(keys, from, to)`, #229).
- `Barcode.image`, `kernel` and `cokernel` were wrong for many maps of barcodes. On 150 random legal maps the image was
  wrong 28 times, the kernel 10 and the cokernel 3, and the kernel and cokernel crashed on 61 each. They are rebuilt on
  `MapAlgebra`, checked against the ranks of the structure maps of the modules.
- On a machine with one processor the library counted two threads, so `Persistence` chose its parallel engine and
  shared every step with a second thread that had no processor of its own. It counts one thread there now, and
  `Engine.Auto` chooses `Ripser`, as it does with `threads = 1`. The bars are the same; a representative may differ
  where tied simplices give a choice (#339).
- `-Djava.util.concurrent.ForkJoinPool.common.parallelism=0` gives the one-thread computation the documentation
  promises. It used to choose the parallel engine and run it on the calling thread (#339).
- A one-thread computation (`threads = 1`, `--threads 1`) stays on its thread. Inside it the alpha complexes and the
  cohomology engine still handed their larger tables to as many as four threads of the common pool, so a time measured
  with `threads = 1` could be shorter than one thread's (#339).
- Python: a relative path means the directory Python is in. After `os.chdir` (a notebook does it) `result.save("r.json")` and
  `plot.save("p.svg")` wrote into the directory the JVM had started in, and `tda4j.load_result("r.json")` then did not find the
  file. The package now makes the path absolute before it reaches Java.

### Build, CI and Documentation

- A SNAPSHOT of the `scala` branch (`tda4j_3` and `tda4j_sjs1_3`) is published to Maven Central's snapshot repository on
  every day on which a commit has landed; the installation page has the resolver line (`snapshot.yml`, `RELEASE.md`).
- The benchmark harness's JVMs run the serial collector with a heap that follows the live data (up to `--jvm-heap`)
  instead of a pinned heap with the parallel collector, so peak RSS says what a computation needs and compares with the
  native tools (with a pinned heap a JVM's RSS is what it allocated until its first collection). `--jvm-fixed-heap`
  restores the pinned heap; `sweep-threads` keeps it for its multithreaded tools. `PaperBenchmarkDriver` takes
  `digest=true` for a term-for-term comparison of two builds on an image, and no longer keeps the previous run's results
  alive during the next (#56).
- The plotting guide has a section on PNG and PDF: the commands for `cairosvg`, Chromium, Inkscape (text as outlines) and
  `rsvg-convert` that turn a saved `.svg` into either, with the resolution and the font caveats (#101).
- The logo, favicons, header icons and docs theme colors are teal and gold. The docs site has a dark-mode favicon
  (`favicon-dark-N.png`, which the dark `prefers-color-scheme` links in the page head use in place of the light ones) and a
  dark-mode front-page logo; the dark icon PNGs and the dark web manifest sit on the dark surface instead of white.
  `brand/build-assets.cjs` regenerates the files in `_assets/images/` from the masters in `brand/`.
- The user guide's plotting page has a "Customizing a plot" section; the CLI and MATLAB pages point to it.
- CI starts every sbt command with `--server`. The sbt server that the thin client left running intermittently failed a
  job (most visibly `mima` and `test-js`) in setup-sbt's post-job cache step, after every step of the job had passed.
- The Scala.js test run is shorter: `APISpec` (a scratchpad for call syntax, its checks covered by other specs) is gone,
  and the alpha complex properties that search for rare inputs run all their cases on the JVM and a tenth on Scala.js.
- `PaperBenchmarkDriver` takes `facade=true`: the call the Scala.js worker makes, through `matlab.TDA4j` with the same
  option strings, so the benchmark can set a JavaScript row against the JVM doing the same work and not only against the
  `Persistence` verb. `bench/bench.py` has a `tda4j-facade*` row for each `tda4j-js*` row (run when `--tools` names them),
  the summary compares the bar counts of the JS, the facade and the verb rows, and the alpha and cubical sweeps take the
  facade rows too (#232).
- `bench/run.sh count-work` (`bench/count_work.py`) counts the work of the Vietoris-Rips reductions: the columns each tool
  reduces and skips, and its column additions, per degree, for the forks of ripser.cpp and RedZeD that `run.sh setup`
  builds with counters (`<variable>_COUNT_BIN`), for ripser-forest and the hybrid's own counters, and for TDA4j's
  block-parallel engine under every `edgeTies` and `blockOrder` (`PaperBenchmarkDriver work=true`). A benchmark run never
  counts. Two tie-heavy `experiment` cases, `lattice32` and `equilateral60`, are the default inputs (left out of a run
  unless `--cases` names them), and three `experiment` rows time the engine under other orders
  (`tda4j-parallelverb-1t-ripser-edge`, `-hybrid`, `-lex-smaller`; `PaperBenchmarkDriver ties=.. order=..`) (#349).
- The logo, icons and badges use a brighter gold, `#d6a20a` (was `#a67f07`, which printed khaki-brown on the first
  stickers). The gold sticker is a bright gold field (`#f2b705`) with teal and white. Stickers, badges and the logo are on
  white, not the docs site's cream. `brand/DECISIONS.md` has the colors of each use, charts included.
- A pull request adds its changelog entry as a file in `changelog.d/` instead of a line in `CHANGELOG.md`, so two pull
  requests no longer conflict on the changelog and drop out of the merge queue. The release folds the files into the
  version's section (`python3 changelog.d/assemble.py release X.Y.Z`, `RELEASE.md`), and CI's new `changelog` job checks
  the files and fails a pull request that adds an entry to `CHANGELOG.md` itself.
- `Persistence.computeAllRepresentatives` documents that cycle representatives are assembled together on first read
  (#278).
- The developer's guide has six new pages: extending the facades (MATLAB, command line, JavaScript, Python), contracts,
  adding an engine or a complex, JVM and Scala.js, testing conventions, and the pull request workflow. The performance
  page gains an A/B recipe, steady-state profiling and the live-data rule for memory.
- The Dowker pages no longer say that the Dowker complex of landmark-to-witness distances is the witness complex with
  `nu = 0`. It is the Čech complex of the landmarks with the balls' common point required to be a data point: inside
  every witness complex at every scale, but none of them (the lazy `Witness(nu = 0)` is its flag complex, with the same
  edges). Build it with `Dowker(WitnessGeometry(metricSpace, landmarks).D)`.
- `bench/final_run.sh` runs the paper's final benchmark in stages on one frozen commit (smoke test, anchor rows, TDA4j's
  rows, a Scala.js subset, merge with the earlier run's rows for the other tools, the sweeps), and `bench/bench.py` gains
  `merge`, `anchors`, `check` and `constraints` commands, `--resume`, and `--tools` patterns. Every TDA4j row of the
  benchmark now runs on one thread, as ripser.cpp and GUDHI do, with `tda4j-parallelverb-1t` and `-mt` as the rows for the
  shipped parallel engine; alpha cases without a radius give every tool the enclosing radius; `setup tda4j-js` records the
  commit its npm package was built from (#202).
- The bars-only parallel experiment of `PaperBenchmarkDriver` takes up to 60,000 points instead of 46,340, so it runs on
  `clifford50000` (its table of distances is 8 n² bytes of heap).
- The benchmark compares with FlashCubical (`flashcubical`, installed by `bench/run.sh setup flashcubical`). It reads the
  array as vertex values (the V-construction), so every cubical case has a `_v` twin on the same array; GUDHI
  (`vertices=`) and CubicalRipser read it that way too, and TDA4j, which has no vertex-valued input (#245), runs on the
  refined image of the same persistent homology (`PaperBenchmarkDriver construction=V`). `bench.py run --cases` takes
  patterns like `--tools`, and `bench/final_run.sh` gains a `cubicalv` stage and a V-construction smoke test.
- The interactive pages are checked in Chromium, Firefox and WebKit on every pull request: the new `interactive-pages` job
  writes the plot gallery and compares each page's state with the still the library draws for it, including the touch
  gestures (Chromium only), the keyboard and the canvas (#330, #333).
- The demo's web page is published as two jars, the library and the demo's classes (6 MB, new with every publish) and the
  rest (66 MB, the same bytes on every build until a dependency changes), so that `gh-pages` stores the big half once
  (#335).
- The "Coming from JavaPlex, Ripser or GUDHI" page is checked against JavaPlex 4's source, `ripser.cpp` and GUDHI 3.13: JavaPlex has no alpha complex and no integer coefficients, zero-length bars and the default threshold are stated for JavaPlex and GUDHI, `--modulus` needs Ripser's `USE_COEFFICIENTS` build, and the Ripser `dipha` format is listed. The Euler curve section says when a persistence diagram gives the curve: a complete one does (the alternating count of the bars alive at each scale), one cut at a degree does not (#159, #248).
- The tutorials show their code in a Python tab beside the Scala and MATLAB ones (finding a loop, choosing a complex, noise and
  outliers, scaling up, networks and relations, comparing barcodes, images, circular and toroidal coordinates), and so do the
  vectorization and plotting pages. "All the ways to call TDA4j" has a Python section. The installation, Python and
  troubleshooting pages say how to install the wheel while the package is not on PyPI, and what the usual start-up errors mean.
  `python/tests/test_docs.py` runs every Python example in the docs and checks the numbers around it.
- `sbt test`, `sbt "clean ; test"` and `sbt release` at the root work again. The root project had compiled the library's
  sources a third time, without the libraries and compiler flags of the two platform builds, and failed with "Not found:
  cats" and "Illegal context bound" before it reached a spec; it now has no sources of its own, and `RELEASE.md`'s
  pre-flight and `release.sbt`'s test step run as written.
- Use the large-ring horizontal tda4j wordmark in the documentation header, with matching light and dark variants.
- `bench/run.sh sweep-alpha` gives every tool that takes a radius the same one, the draw's enclosing radius, as the main
  run does (GUDHI had none, TDA4j stopped there by default), and none to the tools that take none; the enclosing radius is
  found without a matrix of distances, so the plane sweep's draws of up to 3,000,000 points still run (#242).
- `bench/run.sh sweep-merge` builds one sweep directory from several (`sweep-threads`, `sweep-cubical`, `sweep-alpha`): a
  rerun of some tools replaces their series in an earlier sweep, and `bench/final_run.sh` with `SWEEPS_BASE` reruns only
  TDA4j's rows of each sweep. The sweeps take `--tools` (`--engines`) patterns like `bench.py`, and the alpha and cubical
  sweeps write an `env.json`; a rerun that replays an earlier sweep's arguments keeps only the TDA4j names of its `--tools`
  and drops its `--baselines` and `--out`, and `sweep-merge` reads an alpha `sweep.csv` from before the `radius` column (#243).
- A tutorial, "Curves in a Truchet pattern": a random tiling of arcs, whose curves, closed or running off the edge, are
  the long bars of its homology relative to the boundary, checked against a trace of the tiles, and how to get those bars
  from the fast cubical engine for a large image.
- A workflow, `demo.yml`, builds the demo's web page and container image, uses both in a headless browser, publishes
  them, and uses the page once more where it is published; a release runs it, and it can be run by hand for a branch.

## 0.6.2 (2026-10-15)

Accidentally released 0.6.1 before everything was properly merged.

### Breaking

### Added

### Changed

- `Engine.Chunks` at `maxDimension = 1` reduces a triangle only while a class of degree 1 is open (the others cannot
  close one), and compares cells by rank as the naive engine does: 70 points in the plane, the reduction about 1.2 s to
  0.27 s. From `maxDimension = 2` it still reduces every top cell (#51).
- `view()` serves its page with Undertow, through cask, instead of the JDK's built-in HTTP server, which crashed. The
  main artifact now depends on cask (and through it on Undertow and XNIO).
- A `Figure`, `Scene` or `Board` prints as one line (`Figure("Barcode", 50 marks)`), so a REPL that echoes the value of
  `fig.view()` no longer prints every coordinate of every mark.
- `Engine.Naive` is about ten times faster in the reduction on Vietoris-Rips input (70 points at `maxDimension = 1`: about
  5 s to about 0.4 s). The engine can be capped at a degree, `persistentHomology(stream, maxDimension)`: cells above
  dimension `maxDimension + 1` are neither sorted nor reduced, and a cell of that dimension is reduced only while a class of
  degree `maxDimension` is open and keeps no V-column (#51); cells are compared by rank, as in chunks. `Persistence`,
  MATLAB (`engine = 'naive'`) and the command line (`--engine naive`) use it, so `PersistenceEngine.naive` and
  `naiveCocycles` give no bars above a stream's `homologyDegreeLimit`, as the cohomology engine already did. The uncapped
  cursor is unchanged.

### Fixed

- `Engine.Chunks` on a stream in which some cell has no filtration value ordered cells by a rank table that left
  that cell out of the weak order; such a stream now keeps its own ordering (#88).

### Build, CI and Documentation

- `demo/`: a separate sbt build for a self-contained REPL jar (`java -jar tda4j-demo-<version>.jar`: Scala 3 and TDA4j
  in one file, imports already run), for talks and teaching. Not part of the library or its CI.
- `BarcodeRegressionSpec` runs again, on 25 - 30 points in 2 - 6 dimensions: the constructions cannot enumerate the
  original 25 - 150 points in 2 - 10 dimensions, whatever the engine (#51).
- `release.yml` builds the demo REPL jar (`demo/`) against the tag's own sources, runs it on a small example and attaches
  `tda4j-demo-<version>.jar` to the GitHub release.

## 0.6.1 (2026-10-15)

### Breaking

### Added

* Slides for a tutorial seminar on 2026-10-16.
* An extra-fat demo jar that launches its own REPL, allowing demos with only a modern JRE as installation requirements.

### Changed

* Replaced HTTP server for the plot viewer.

### Fixed

* #60 (Playground link versioning)
* #79 (Bug in `FiniteFieldSpec`, comparing unwrapped integers instead of finite field elements)
* #80 (Bug in `Plot.number` dispatching)

### Build, CI and Documentation


## 0.6.0 (2026-10-14)

### Breaking

- `sset.ClassifyingSpace.persistentGroupHomology` returns a `PersistenceDiagram` (bars with representatives) instead of
  a list of `(degree, birth, death)`; `diagram.triples` is the old list.
- `Chain` is an abstract class open to new storages: a storage implements `entryIterator` and inherits every other
  member (the library's are `HeapChain` and `PackedChain`). Its 0.5.0 constructor was `private[tda4j]`, so no
  user code built a `Chain` directly. Binary break only.
- `nanMask: Boolean = true` is a new last parameter of `CubicalGridStream`, `Image`, `CubicalImage.fromFlatArray`,
  `fromGrayscale2D`, `fromVoxelGrid3D`, `Perseus.readCubicalToplex` and `Dipha.readCubicalGridStream` (see Added).
  Defaulted, so callers need no change. Binary break only.
- `Chain.chainShow` needs only `Show` of the cells, not `OrderedCell`. A given found by implicit search, so
  callers need no change. Binary break only.
- `Chain` equality is equality of formal sums: the same cells, coefficients equal by the field's `isEqual`, in any
  order. Before, one sum over `F_p` could compare unequal to itself.
- A `NaN` pixel is the mask of a cubical image (missing data): it is not in the complex, in a sublevel and a
  superlevel image alike, under every engine (the verb, `CubicalImage`, `CubicalGridStream`, MATLAB, the CLI); before,
  it was refused. `±Infinity` are ordinary values, entering last or first. Perseus's `-1` (a missing cube) now reads as
  `NaN` (it was `+Infinity`, so a superlevel reading filled the hole first), and `Perseus.writeCubicalToplex` refuses
  infinite values instead of writing them as `-1`.
- `Chain.reduceBy` throws when its pivot moves back or stays put for 64 steps, instead of looping forever.

### Added

- `nanMask = false` turns cubical masks off: a `NaN` pixel is then an error naming the pixel, for data where a `NaN`
  can only be a bug. On `Image`, `CubicalGridStream`, the `CubicalImage` array constructors, the Perseus and DIPHA
  grid readers, MATLAB option `nanMask` and CLI `--nan-mask`.
- `plot`: barcodes, persistence diagrams, images, landscapes, point clouds, complexes, cycles and cocycles, circular
  coordinates and 3-D scenes as SVG, and `view()`, a live browser viewer. In the main artifact, with no dependencies
  of its own.
- Plots from MATLAB, Java and the command line (#63): `PersistenceResult.plotBarcode`, `plotDiagram`,
  `plotRepresentative` (over the points or image, optionally at a scale), `plotInput`, `plotComplex`, `plotLandscape`,
  `plotPersistenceImage`, the 3-D `plotInput3D`/`plotComplex3D`/`plotRepresentative3D`, and `mostPersistentBar`;
  `CircularCoordinatesResult.plot()`, `ToroidalCoordinatesResult.plot()`. Each returns a figure to `view()` or
  `save(path)` (`Plot.save(path)` is the overload Java and MATLAB call). CLI: `--plot KIND` with `--bar`,
  `--dimension`, `--at`, into `--output` or a page opened in the browser.
- Saved results: `PersistenceResult.save(path)`, `TDA4j.loadResult(path)` and CLI `--save-result FILE` write and read a
  whole result (every bar, the reported bars' representatives, the points or image, how it was computed) as JSON; a
  saved file is a CLI input (`--input-format result`, chosen by itself for such a file), to print, convert or plot
  without computing again.
- `Plot.cycle`, `cocycle`, `cubicalChain` and `cycle3D` also take a representative as plain `(cell, coefficient)`
  terms (`Plot.Terms`), so any real cochain can be drawn; `Viewer.browse` opens a page under the viewer's browser
  rules.
- `Field.toDouble(x)`: an element as a real number (the balanced integer for `Z/p`, the value for the reals), with a
  default for any field, so a field of your own plots with no change. `Plot.number` uses it (#80).
- `PackedCubicalCohomologyEngine`: Ripser's reduction on cubical grids. `Engine.Cohomology` on an image uses it.
- `PackedChain`: compact representatives for the grid engines; a `Cube` is built only when read.
- `Show` instances for diagrams, bars, endpoints, cubes, pairs and simplicial-set generators.
- `Persistence.Input` takes new kinds of input through a `Conversion`.
- `CubicalGridStream.topValues` and `EdgeCollapsedMetricSpace.edges`, read-only views of formerly private state.
- `sset`:
  - `FiniteCategory`, with `fromMonoid`, `fromPoset`, `freeOnAcyclicQuiver`, `actionGroupoid` and `homotopyOrbits`,
    and `CategoryNerve` with `filtrationBy`;
  - `FiniteMonoid.rectangularBand` and `reesMatrix`; `FiniteGroup.pSubgroups`, `alternating` and `generalLinear`;
  - `SimplicialSet.persistentHomology(filtration, maxDegree, prime)` for any simplicial set, with representatives;
  - `CollapsedNerve` (Brown's collapsing scheme) and `RewritingSystem.refining`.

### Changed

- Group homology (`persistentGroupHomology`, `bettiNumbers`) uses Brown's collapse whenever the subgroup chain refines
  to a polycyclic presentation, and the bar complex otherwise. H_*(S_4) through degree 6 is now in reach.
- The fast cubical engine and `Engine.Cohomology` on images are much faster.
- The construction streams behind `VietorisRips`, `Cech`, `Witness`, `Dowker`, `DtmRips` and `SparseRips`, the
  pairings, the involution, the signed union-finds, the Delaunay triangulation and its predicates, the matching
  algorithms and the io helpers are public. Every concrete public class is `open`.
- The chunks engine builds degree-1 representatives when they are first read.
- `Engine.Chunks` is about six times faster on Vietoris-Rips input (70 points at `maxDimension = 1`: about 12 s to about
  2 s): `diagramAt`, `barcodeAt` and `pairing` no longer repeat the reduction, and cells are compared by rank. Every top
  cell is still reduced (#51).

### Fixed

- `Plot.number` no longer decides by the element's runtime class: on Scala.js every `Fp` would have plotted as its raw
  `Int` form instead of the balanced representative (#80).
- The chunks engine's dimension-0/1 union-find handles every edge a chain complex can contain. Six inputs used to throw
  or return a wrong barcode, among them `a + b + c` over `F_3`.

### Build, CI and documentation

- CI builds the fat jar and runs the command line on a sample.
- Test and build tooling: specs2 5.9.1 (its typed `===` exposed `FiniteFieldSpec`'s two always-true properties, #79),
  sbt-scalafmt 2.6.2, sbt-assembly 2.5.0.
- The docs site's Playground link and snippet configuration load the last release, read from the git tags (#60).
- Contributor guides: `CONTRIBUTING.md` rewritten (setup, commands, issues and labels, review principles), issue and
  pull request templates, and this changelog.
- A coverage report, run by hand or weekly (`coverage.yml`) and sent to Codecov, where it is informational only.
- Dependabot opens weekly update pull requests for the GitHub Actions and the sbt dependencies.
- A format check before every commit, for anyone who opts in (`CONTRIBUTING.md`).
- The developer's guide covers the public API and its principles, nerves and group homology, plotting and measuring
  performance; the class diagrams render on the docs site.
- The release workflow runs only for `v*` tags and attaches the release to the tag it was started for.

## 0.5.0 (2026-10-09)

The first release of the 0.5 series, with the `Persistence` verb, `PersistenceDiagram`, the labs and the MATLAB and
command-line facades. It does not keep binary compatibility with 0.4.x.
