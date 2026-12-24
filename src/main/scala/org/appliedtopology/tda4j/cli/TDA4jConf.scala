package org.appliedtopology.tda4j
package cli

import org.rogach.scallop.*

/** The flags of the `tda4j` executable. Each compute flag is an option of [[org.appliedtopology.tda4j.matlab.TDA4j]]
  * under its kebab-case name, with no default here: an unset flag is left out, so defaults and validation are the
  * facade's.
  */
class TDA4jConf(arguments: Seq[String]) extends ScallopConf(arguments):
  banner(
    """tda4j: persistent homology of a point cloud, distance matrix, image or relation.
      |
      |Reads the input (--input-format), builds a complex (--complex; a cubical complex for an image, the Dowker
      |complex for a relation), computes its persistence and writes the diagram (--output-format), or draws it
      |(--plot). --save-result keeps the whole result in a file, which is then an input itself: plot or print it
      |later without computing again.
      |
      |Usage: tda4j [options] <input-file>
      |""".stripMargin
  )

  val inputFormat: ScallopOption[String] = opt[String](
    name = "input-format",
    default = Some("csv-points"),
    descr = "input format. Point clouds and distance matrices: csv-points (default), csv-distances, " +
      "csv-lower, ripser-points, ripser-lower, ripser-upper, ripser-distance, ripser-sparse, ripser-binary, " +
      "dipha-distance, off. " +
      "Images: perseus-cubical, dipha-image, image. Relations: csv-relation (one row per point, one column per " +
      "witness), for the Dowker complex. A result saved with --save-result: result (chosen by itself when " +
      "--input-format is not given)"
  )

  val output: ScallopOption[String] = opt[String](
    name = "output",
    descr = "output file path (a filename PREFIX for --output-format=perseus, which writes one file per dimension). " +
      "Default: stdout, --output-format=text only."
  )
  val outputFormat: ScallopOption[String] = opt[String](
    name = "output-format",
    default = Some("text"),
    descr = "output format: text, csv, gudhi, dipha, or perseus (default: text)"
  )
  val representatives: ScallopOption[Boolean] = opt[Boolean](
    name = "representatives",
    default = Some(false),
    descr = "also print each bar's representative (--output-format=text only)"
  )
  val barCells: ScallopOption[Boolean] = opt[Boolean](
    name = "bar-cells",
    default = Some(false),
    descr = "also print the cell that opens each bar and the cell that closes it (--output-format=text only)"
  )

  val complex: ScallopOption[String] =
    opt[String](name = "complex", descr = "vr (default), alpha, cech, witness, dtm-rips, dtm-alpha, or sparse-rips")
  val engine: ScallopOption[String] =
    opt[String](
      name = "engine",
      descr = "ripser, parallel-ripser, velocech, velocech-general, chunks, naive, cohomology, fast-cubical or fast-alpha. Default: ripser for " +
        "vr (parallel-ripser instead when there are several threads and it applies) and ripser for the lazy " +
        "witness complex, fast-cubical for images of dimension 2 and up, velocech for cech of points, cohomology otherwise. ripser needs vr or " +
        "--witness-variant=lazy; parallel-ripser needs vr over --field=Z without --include-zero-length; " +
        "velocech is for --complex=cech in degrees up to 2 (no --include-zero-length), and what --complex=cech uses by default; " +
        "velocech-general is for --complex=cech in any degree (cycles only, no --include-zero-length, clouds without ties), never chosen by default; " +
        "fast-cubical is for images " +
        "of dimension 2 and up; fast-alpha for --complex=alpha with the bowyer-watson or helix backend"
    )
  val threads: ScallopOption[Int] = opt[Int](
    name = "threads",
    noshort = true,
    descr = "how many threads the computation may use (default: all the processors); 1 is the sequential " +
      "computation. The bars do not depend on it"
  )
  val alphaBackend: ScallopOption[String] =
    opt[String](
      name = "alpha-backend",
      descr = "default, bowyer-watson, helix or DQP, for --complex=alpha. bowyer-watson: points spanning at most 4 " +
        "dimensions, exact predicates, fastest there. default: bowyer-watson up to 4 dimensions and helix above, " +
        "or with --max-filtration-value DQP instead when it is expected to be faster for that radius (same result " +
        "in general position)"
    )
  val requireValidTriangulation: ScallopOption[String] = opt[String](
    name = "require-valid-triangulation",
    descr = "true or false (default), for --complex=alpha with the helix backend: also check the triangulation for " +
      "cavities, and fail rather than return one that could not be repaired (every triangulation is checked and " +
      "repaired by default)"
  )
  val maxDimension: ScallopOption[Int] =
    opt[Int](
      name = "max-dimension",
      descr = "the highest homological degree to compute (default: 2; for an image, its dimension)"
    )
  val maxFiltrationValue: ScallopOption[Double] = opt[Double](
    name = "max-filtration-value",
    descr = "stop the filtration at this value (default: the minimum enclosing radius); in the units of the " +
      "complex: a diameter for vr, a radius for cech"
  )
  val minPersistence: ScallopOption[Double] = opt[Double](
    name = "min-persistence",
    descr = "report only bars longer than this (essential bars are always reported); 0 reports every bar of positive " +
      "length. " +
      "Default: --min-persistence-fraction 0.01. Give at most one of the two"
  )
  val minPersistenceFraction: ScallopOption[Double] = opt[Double](
    name = "min-persistence-fraction",
    descr = "report only bars longer than this fraction of the input's scale: the minimum enclosing radius, " +
      "or the range of values of an image or relation (default: 0.01)"
  )
  val representativeType: ScallopOption[String] = opt[String](
    name = "representative-type",
    descr =
      "cycles (default) or cocycles: the kind of representative each bar gets. Every --engine gives both except " +
        "fast-cubical and fast-alpha (cycles only); ripser and cohomology compute cocycles natively, the others cycles"
  )
  val includeZeroLength: ScallopOption[String] = opt[String](
    name = "include-zero-length",
    descr = "true or false (default): also compute bars of length zero. They are reported with " +
      "--min-persistence 0"
  )
  val field: ScallopOption[String] =
    opt[String](
      name = "field",
      descr = "Z (default, a prime finite field), R (floating point) or Q (exact rational numbers)"
    )
  val prime: ScallopOption[Int] = opt[Int](name = "prime", descr = "prime for --field=Z (default: 17)")
  val epsilon: ScallopOption[Double] = opt[Double](name = "epsilon", descr = "tolerance for --field=R (default: 1e-9)")
  // Boolean-valued options are Strings: Scallop's opt[Boolean] is always supplied (false when absent), which would
  // pass an explicit value to the facade on every run instead of leaving its default in charge.
  val sublevel: ScallopOption[String] = opt[String](
    name = "sublevel",
    descr = "true (default) for the sublevel filtration of an image, false for the superlevel one"
  )
  // No short flag: Scallop gives a letter to the first option declared with it, so taking `-n` here would move it
  // from --num-landmarks (declared below), which had it first.
  val nanMask: ScallopOption[String] = opt[String](
    name = "nan-mask",
    noshort = true,
    descr = "true (default): a NaN pixel of an image is masked, left out of the complex (a Perseus -1 reads as NaN); " +
      "false: a NaN pixel is an error"
  )

  val numLandmarks: ScallopOption[Int] =
    opt[Int](name = "num-landmarks", descr = "the number of landmarks, required for --complex=witness")
  val witnessVariant: ScallopOption[String] =
    opt[String](
      name = "witness-variant",
      descr = "lazy (default) or general, for --complex=witness. The lazy complex is a flag complex and runs " +
        "with --engine=ripser; the general one needs naive or cohomology"
    )
  val landmarkSelector: ScallopOption[String] =
    opt[String](
      name = "landmark-selector",
      descr = "maxmin (default, farthest-point sampling) or random (seeded by --landmark-seed), for " +
        "--complex=witness"
    )
  val landmarkSeed: ScallopOption[Int] =
    opt[Int](name = "landmark-seed", descr = "the seed of --landmark-selector=random (default: 0)")
  val nu: ScallopOption[Int] =
    opt[Int](name = "nu", descr = "0, 1 or 2 (default: 2): the nu of the lazy witness complex")

  val dtmK: ScallopOption[Int] =
    opt[Int](
      name = "dtm-k",
      descr = "the number of nearest neighbours (the point itself included) of the distance to measure, " +
        "required for --complex=dtm-rips and dtm-alpha"
    )
  val dtmQ: ScallopOption[Double] =
    opt[Double](
      name = "dtm-q",
      descr = "the exponent of the distance to measure (default: 2.0), for dtm-rips and dtm-alpha"
    )
  val dtmP: ScallopOption[Double] =
    opt[Double](name = "dtm-p", descr = "1.0 (default) or 2.0: how vertex weights combine with distances, for dtm-rips")
  val sparseEpsilon: ScallopOption[Double] =
    opt[Double](
      name = "sparse-epsilon",
      descr = "the approximation parameter in (0, 1), required for --complex=sparse-rips: the barcode is " +
        "within a factor 1 + epsilon of the Vietoris-Rips barcode (Cavanna, Jahanseir, Sheehy 2015)"
    )
  val edgeCollapse: ScallopOption[String] = opt[String](
    name = "edge-collapse",
    descr = "true or false (default), for --complex=vr: collapse edges first (Boissonnat-Pritam, " +
      "Glisse-Pritam). Same diagram, often a much smaller complex"
  )
  val edgeTies: ScallopOption[String] = opt[String](
    name = "edge-ties",
    noshort = true,
    descr = "lexicographic, reverse-lexicographic, colexicographic, reverse-colexicographic or shuffled, for " +
      "--complex=vr with --engine=ripser or parallel-ripser: how edges of equal length are ordered, so which of " +
      "them a simplex's last edge is. The bars do not depend on it; how many pairs are apparent (cleared without " +
      "reduction) and so the running time can, on inputs with many equal distances. Default: parallel-ripser " +
      "lexicographic, ripser no edge order"
  )
  val blockOrder: ScallopOption[String] = opt[String](
    name = "block-order",
    noshort = true,
    descr = "larger-index-first (default, Ripser's order) or smaller-index-first (the order of Bauer's hybrid), " +
      "for --complex=vr with --engine=parallel-ripser: which of two simplices under the same last longest edge " +
      "is older, by combinatorial index. The bars do not depend on it; how many pairs are apparent can. " +
      "smaller-index-first without --engine runs parallel-ripser, on one thread if need be"
  )
  val dual: ScallopOption[String] = opt[String](
    name = "dual",
    descr = "true or false (default), for --input-format=csv-relation: the Dowker complex on the columns " +
      "instead of the rows. By Dowker duality both have the same diagram"
  )
  val representativesOn: ScallopOption[String] = opt[String](
    name = "representatives-on",
    descr = "rows or columns, for --input-format=csv-relation: the side of the relation the representatives are on " +
      "(default: the side the complex is built on, see --dual). The other side's are the same bars' cycles or " +
      "cocycles carried there by Dowker duality (with landmark-to-point distances: on the points)"
  )

  // These two choose which facade entry point runs; they are not facade options. --select-landmarks is a plain
  // toggle, read as `conf.selectLandmarks()`.
  val selectLandmarks: ScallopOption[Boolean] = opt[Boolean](
    name = "select-landmarks",
    default = Some(false),
    descr = "step 1 of the two-step witness complex: select --num-landmarks landmarks and write them, one " +
      "0-based index per line, with a '# coveringRadius=...' line, to --output or standard output. Then run " +
      "step 2 with --landmarks-file"
  )
  val landmarksFile: ScallopOption[String] = opt[String](
    name = "landmarks-file",
    descr = "step 2 of the two-step witness complex: read the landmarks from this file (as written by " +
      "--select-landmarks) instead of selecting them; implies --complex witness"
  )
  val relativeTo: ScallopOption[String] = opt[String](
    name = "relative-to",
    descr = "relative persistent homology of the Vietoris-Rips complex of a point cloud or a distance matrix modulo " +
      "the subcomplex on these points: comma-separated 0-based point numbers, e.g. 0,1,2 (--engine takes naive, " +
      "chunks or cohomology; --complex is not offered)"
  )
  val harmonic: ScallopOption[String] = opt[String](
    name = "harmonic",
    noshort = true,
    descr = "harmonic chains of the Vietoris-Rips complex of a point cloud or a distance matrix: 'chains' for the " +
      "harmonic chain barcode, whose bars carry a cycle that stays harmonic (orthogonal to all boundaries) for the " +
      "bar's whole life, or 'representatives' for the ordinary bars with the harmonic cycle of the bar's birth as " +
      "representative (--representative-type cocycles: the harmonic cocycle at the last value of the bar's life). " +
      "Harmonic needs an inner product, so --field is R (the default here) or Q; --max-dimension, " +
      "--max-filtration-value, --epsilon, --min-persistence, --min-persistence-fraction, --threads, " +
      "--orthogonalization and, for 'chains', --include-zero-length, for 'representatives', --representative-type " +
      "apply (--complex and --engine are not offered)"
  )
  val orthogonalization: ScallopOption[String] = opt[String](
    name = "orthogonalization",
    noshort = true,
    descr = "with --harmonic: gram-schmidt (default) keeps an orthogonal basis of all the cycles of a degree, " +
      "laplacian-solve keeps only the boundaries and solves for each new chain, which takes a fraction of the memory " +
      "on a large complex. Over R the two can pair a few bars differently when many values nearly tie (--field Q " +
      "settles it)"
  )
  val inclusionOf: ScallopOption[String] = opt[String](
    name = "inclusion-of",
    descr = "instead of the diagram, write the image, kernel and cokernel of the map on persistent homology induced " +
      "by the inclusion of the Vietoris-Rips complex of a subsample into that of the input: comma-separated 0-based " +
      "point numbers of the subsample, e.g. 0,5,9"
  )

  // Diagram distances, as in BarcodeDistance.
  val distanceTo: ScallopOption[String] = opt[String](
    name = "distance-to",
    descr = "instead of writing the diagram, print its bottleneck and Wasserstein distances in each " +
      "dimension to the diagram in this file (--output-format text only)"
  )
  val distanceFormat: ScallopOption[String] = opt[String](
    name = "distance-format",
    default = Some("csv"),
    descr = "the format of --distance-to: csv (default), gudhi or dipha"
  )
  val distanceOrder: ScallopOption[Double] =
    opt[Double](
      name = "distance-order",
      descr = "the order of the Wasserstein distance (default: 1.0), with --distance-to"
    )
  val distanceGroundNorm: ScallopOption[Double] = opt[Double](
    name = "distance-ground-norm",
    descr = "the ground norm on the birth-death plane: a finite p >= 1.0 (default: L-infinity), with " +
      "--distance-to"
  )

  // The algebra of barcodes, as in Barcode.
  val barcodeOp: ScallopOption[String] = opt[String](
    name = "barcode-op",
    descr = "instead of the diagram, write a barcode computed from it: product-max or product-sum (the barcode of the " +
      "product of two filtered complexes, from the diagram of each, with --barcode-with), hom (the internal Hom from " +
      "this diagram to that of --barcode-with), hom-dimension (the number of maps from this diagram to that one) or " +
      "dual. One 'dimension,birth,death' line per bar (--output-format text only)"
  )
  val barcodeWith: ScallopOption[String] = opt[String](
    name = "barcode-with",
    descr =
      "for --barcode-op: the second barcode, a csv file of 'dimension,birth,death' lines as --output-format=csv " +
        "writes them (the first barcode is the diagram this run computes, whole: --min-persistence does not apply)"
  )

  // Plots and saved results. Declared last and without short flags: Scallop gives a letter to the first option declared
  // with it, so an earlier declaration would take a short flag users already type.
  val plot: ScallopOption[String] = opt[String](
    name = "plot",
    noshort = true,
    descr = "instead of writing the diagram, draw: barcode, diagram, representative (a bar's cycle or cocycle over " +
      "the points or image), input, complex (at --at), landscape, persistence-image, filtration (a page with a " +
      "slider for the scale, from 0 to --at, over the complex and its diagram), explore (a page of linked " +
      "views: point at a class of the diagram or barcode and its cycle appears on the points; zoom, pan and drag " +
      "a rectangle to choose classes), linked-filtration (filtration with those links, at --at), or input-3d, " +
      "complex-3d, representative-3d, filtration-3d. Into --output (.svg in plain light colors, .html a page that follows the reader's light " +
      "or dark setting), or without --output into a page opened in the browser. A comma list of 2-D kinds " +
      "(barcode,diagram) draws them on one board, in a row or on --layout"
  )
  val layout: ScallopOption[String] = opt[String](
    name = "layout",
    noshort = true,
    descr = "for --plot with a list of kinds: the grid of the board as rows x columns (2x2), filled row by row; " +
      "--width and --height are the size of the whole drawing (default: one row)"
  )
  val tagged: ScallopOption[Boolean] = opt[Boolean](
    name = "tagged",
    noshort = true,
    default = Some(false),
    descr = "for --plot with a list of kinds: letter the panels (a), (b), ..., as a paper does"
  )
  val bar: ScallopOption[Int] = opt[Int](
    name = "bar",
    noshort = true,
    descr = "for --plot representative: the bar, by its 0-based line number in the text output (default: the most " +
      "persistent bar of --dimension)"
  )
  val dimension: ScallopOption[Int] = opt[Int](
    name = "dimension",
    noshort = true,
    descr = "for --plot representative (without --bar), landscape and persistence-image: the homological " +
      "dimension (default: 1, the loops)"
  )
  val at: ScallopOption[Double] = opt[Double](
    name = "at",
    noshort = true,
    descr = "the scale, in the units of the complex: required for --plot complex, and for --plot filtration or " +
      "linked-filtration the largest scale of its slider; for --plot representative, a " +
      "cycle is drawn over the complex at this scale and a cocycle restricted to it (default for a cocycle: its " +
      "bar's birth; Infinity draws it whole)"
  )
  val frames: ScallopOption[Int] = opt[Int](
    name = "frames",
    noshort = true,
    descr = "for --plot filtration, filtration-3d or linked-filtration: instead of the page, write this many still " +
      "pictures (2 or more), one for each scale of the slider from 0 to --at, as frame-0000.svg and on, into the " +
      "directory --output names (made if it is missing); --theme picks the colors (default: light)"
  )
  val saveResult: ScallopOption[String] = opt[String](
    name = "save-result",
    noshort = true,
    descr = "also save the whole result to this file (JSON): every bar, the reported bars' representatives, the " +
      "input, and how it was computed. Give the file as the input of a later run to print or plot it"
  )

  // How a --plot looks: each flag is one change of the plot (see the plot package's `Tweak`), refused without --plot.
  val title: ScallopOption[String] = opt[String](name = "title", noshort = true, descr = "for --plot: the plot's title")
  val xLabel: ScallopOption[String] =
    opt[String](name = "x-label", noshort = true, descr = "for --plot: the x axis label")
  val yLabel: ScallopOption[String] =
    opt[String](name = "y-label", noshort = true, descr = "for --plot: the y axis label")
  val caption: ScallopOption[String] = opt[String](
    name = "caption",
    noshort = true,
    descr = "for 2-D --plot kinds: a line of text under the plot (a figure number and what it shows)"
  )
  val tag: ScallopOption[String] = opt[String](
    name = "tag",
    noshort = true,
    descr =
      "for 2-D --plot kinds: a short label in the plot's corner, such as (a), when it will be one panel of a figure"
  )
  val description: ScallopOption[String] = opt[String](
    name = "description",
    noshort = true,
    descr = "for 2-D --plot kinds: what a screen reader says of the plot, the <desc> of the SVG"
  )
  val look: ScallopOption[String] = opt[String](
    name = "look",
    noshort = true,
    descr = "for --plot: a whole look at once, default, print (--palette print and --style print) or clear " +
      "(--palette clear and --style clear); --palette, --style and --set after it win"
  )
  val width: ScallopOption[Int] =
    opt[Int](name = "width", noshort = true, descr = "for --plot: the width in pixels (100 to 20000)")
  val height: ScallopOption[Int] =
    opt[Int](name = "height", noshort = true, descr = "for --plot: the height in pixels (100 to 20000)")
  val palette: ScallopOption[String] = opt[String](
    name = "palette",
    noshort = true,
    descr = "for --plot: the color palette, brand (default), reference, print (black on pure white, for a paper), " +
      "grayscale (print in grays only), okabe-ito (the eight colors of Okabe and Ito on white), or clear (black for a light page, white for a dark one, with --theme; for " +
      "--style clear)"
  )
  val style: ScallopOption[String] = opt[String](
    name = "style",
    noshort = true,
    descr = "for --plot: the look apart from colors, default, slides (larger text and marks), print (portable " +
      "fonts, for a paper) or clear (portable fonts and no background)"
  )
  val theme: ScallopOption[String] = opt[String](
    name = "theme",
    noshort = true,
    descr = "for --plot: light, dark, or auto (follow the reader's setting). Default: light for an .svg file, auto " +
      "for an .html page"
  )
  val set: ScallopOption[List[String]] = opt[List[String]](
    name = "set",
    noshort = true,
    descr = "for --plot: a change to the look of one element, as element.property=value (title.size=18, " +
      "tick-label.angle=45, grid.dash=dotted, ticks.length=4, frame.visible=true, panel.color=#f4f4f4, " +
      "diagonal.shade=none, x-axis=top); repeat the flag for several"
  )
  val textScale: ScallopOption[Double] =
    opt[Double](
      name = "text-scale",
      noshort = true,
      descr = "for --plot: a factor on every text size (1.3 suits a slide)"
    )
  val xScale: ScallopOption[String] = opt[String](
    name = "x-scale",
    noshort = true,
    descr = "for 2-D --plot kinds: the x axis scale, linear (default), log, sqrt or symlog. On a log axis what is at " +
      "0 sits on a -∞ line, and a negative value makes it a symmetric log, which the plot says"
  )
  val yScale: ScallopOption[String] =
    opt[String](name = "y-scale", noshort = true, descr = "for 2-D --plot kinds: the y axis scale, as --x-scale")

  // The Euler curve: a mode of its own, not a facade option. Declared last and without short flags, as above.
  val eulerCurve: ScallopOption[Boolean] = opt[Boolean](
    name = "euler-curve",
    noshort = true,
    default = Some(false),
    descr = "instead of the diagram, write the Euler characteristic curve of the Vietoris-Rips complex of a point " +
      "cloud or distance matrix: the vertices minus the edges plus the triangles, ... at each scale, one " +
      "'scale,value' line for every scale where it changes (counted without building the complex). Takes " +
      "--max-simplex-dimension, --max-filtration-value and --threads"
  )
  val maxSimplexDimension: ScallopOption[Int] = opt[Int](
    name = "max-simplex-dimension",
    noshort = true,
    descr = "for --euler-curve: the largest simplex dimension counted (default: 2)"
  )

  // The persistent Laplacian: a mode of its own. Declared last and without short flags, as above.
  val persistentLaplacian: ScallopOption[Boolean] = opt[Boolean](
    name = "persistent-laplacian",
    noshort = true,
    default = Some(false),
    descr = "instead of the diagram, write the persistent Laplacian of the Vietoris-Rips complex of a point cloud or " +
      "distance matrix, from --laplacian-from to --laplacian-to, in --laplacian-dimension: its persistent Betti " +
      "number, the smallest eigenvalue that is not zero and all the eigenvalues, as key=value lines"
  )
  val laplacianDimension: ScallopOption[Int] = opt[Int](
    name = "laplacian-dimension",
    noshort = true,
    descr = "for --persistent-laplacian: the dimension of the simplices the Laplacian is on (required)"
  )
  val laplacianFrom: ScallopOption[Double] = opt[Double](
    name = "laplacian-from",
    noshort = true,
    descr = "for --persistent-laplacian: the scale the simplices are taken at (required)"
  )
  val laplacianTo: ScallopOption[Double] = opt[Double](
    name = "laplacian-to",
    noshort = true,
    descr =
      "for --persistent-laplacian: the scale of the complex the chains live in, at least --laplacian-from (required)"
  )
  val laplacianTarget: ScallopOption[String] = opt[String](
    name = "laplacian-target",
    noshort = true,
    descr = "for --persistent-laplacian: write the Laplacian of the simplicial map from the input's complex, at " +
      "--laplacian-from, to the complex of the point cloud or distance matrix in this file (the same format as the " +
      "input), at --laplacian-to, as --laplacian-vertex-map sends the points; its persistent Betti number is the " +
      "rank of the map on homology"
  )
  val laplacianVertexMap: ScallopOption[String] = opt[String](
    name = "laplacian-vertex-map",
    noshort = true,
    descr = "for --laplacian-target: the number of the point of the target that each point of the input goes to, " +
      "as a comma-separated list with one entry for each point of the input, counted from 0"
  )

  // Discrete Morse reduction: a mode of its own. Declared last and without short flags, as above.
  val morseReduction: ScallopOption[Boolean] = opt[Boolean](
    name = "morse-reduction",
    noshort = true,
    default = Some(false),
    descr = "instead of the diagram, reduce the Vietoris-Rips complex of a point cloud or distance matrix by discrete " +
      "Morse theory and write the number of cells and of critical cells in each dimension and the number of pairs, as " +
      "key=value lines"
  )
  val morseStrategy: ScallopOption[String] = opt[String](
    name = "morse-strategy",
    noshort = true,
    descr = "for --morse-reduction: pair by reductions (reduction, the default) or by coreductions (coreduction)"
  )

  // The resampling band and ToMATo: modes of their own, like the Euler curve. Declared last and without short flags.
  val bootstrapBand: ScallopOption[Boolean] = opt[Boolean](
    name = "bootstrap-band",
    noshort = true,
    default = Some(false),
    descr = "instead of the diagram, write the resampling confidence band of the bars of one degree of a point " +
      "cloud: resample the points, compute each resample's diagram and take the quantile of the bottleneck " +
      "distances to the original. A bar longer than the threshold survives the resampling. Takes the --band-* " +
      "flags, --prime, --max-filtration-value and --threads"
  )
  val bandDimension: ScallopOption[Int] =
    opt[Int](
      name = "band-dimension",
      noshort = true,
      descr = "for --bootstrap-band: the degree of the bars (default: 1)"
    )
  val bandRounds: ScallopOption[Int] =
    opt[Int](
      name = "band-rounds",
      noshort = true,
      descr = "for --bootstrap-band: the number of resamples (default: 100)"
    )
  val bandAlpha: ScallopOption[Double] = opt[Double](
    name = "band-alpha",
    noshort = true,
    descr = "for --bootstrap-band: the band covers 1 - alpha of the resamples (default: 0.05)"
  )
  val bandSeed: ScallopOption[Int] =
    opt[Int](
      name = "band-seed",
      noshort = true,
      descr = "for --bootstrap-band: the seed of the resampling (default: 0)"
    )
  val bandSubsampleSize: ScallopOption[Int] = opt[Int](
    name = "band-subsample-size",
    noshort = true,
    descr =
      "for --bootstrap-band: draw this many points without replacement (default: all the points, with replacement)"
  )
  val tomato: ScallopOption[Boolean] = opt[Boolean](
    name = "tomato",
    noshort = true,
    default = Some(false),
    descr = "instead of the diagram, cluster a point cloud by ToMATo (Chazal et al.): the k nearest neighbours give " +
      "the graph and the density, and two density peaks merge when the valley between them is shallower than " +
      "--tomato-tau. With --tomato-tau, one cluster number per point (0 for the highest peak), one per line; " +
      "without it, the valleys as 'birth,death' lines, to choose --tomato-tau in a gap. Needs --tomato-k"
  )
  val tomatoK: ScallopOption[Int] =
    opt[Int](name = "tomato-k", noshort = true, descr = "for --tomato: the number of nearest neighbours")
  val tomatoTau: ScallopOption[Double] = opt[Double](
    name = "tomato-tau",
    noshort = true,
    descr = "for --tomato: the depth below which two peaks merge (the density is minus the mean neighbour distance)"
  )
  // A time series as input: the points are the windows of its samples.
  val takensDimension: ScallopOption[Int] = opt[Int](
    name = "takens-dimension",
    noshort = true,
    descr = "read the input as a time series, one sample per line (several columns: a vector series), and compute " +
      "on its sliding-window (Takens) embedding: windows of this many samples. With --takens-delay or " +
      "--takens-max-lag; for point-cloud input formats only"
  )
  val takensDelay: ScallopOption[Int] = opt[Int](
    name = "takens-delay",
    noshort = true,
    descr = "for --takens-dimension: the number of samples between the samples of a window (default: 1)"
  )
  val takensMaxLag: ScallopOption[Int] = opt[Int](
    name = "takens-max-lag",
    noshort = true,
    descr = "for --takens-dimension, instead of --takens-delay and for a one-column series: choose the delay as the " +
      "first lag up to this one at which the autocorrelation is zero or negative; the choice goes to stderr"
  )

  val input: ScallopOption[String] =
    trailArg[String](name = "input-file", descr = "input file", required = true)

  verify()
