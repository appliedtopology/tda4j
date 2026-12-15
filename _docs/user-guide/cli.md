---
layout: main
title: "Command-line tool: `tda4j`"
---

The assembly jar from the [installation page](installation.md) runs as a command-line tool. It reads a point cloud,
distance matrix, image or relation, computes persistence with the same code as the [MATLAB and Java interface](matlab.md),
and writes the diagram or draws it.

```
java -jar tda4j-VERSION-assembly.jar [options] <input-file>
```

Every flag has the same name and meaning as the MATLAB option in kebab-case (`--max-dimension` is `maxDimension`, and
`max_dimension=1` in [Python](python.md)), and
`--help` lists them all. A flag you leave out keeps the library default, which is the default in the tables below.
Flags that take `true` or `false` take it as a value: `--edge-collapse true`.

```
java -jar tda4j-VERSION-assembly.jar --max-dimension 1 points.csv
java -jar tda4j-VERSION-assembly.jar --representatives --max-dimension 1 points.csv
java -jar tda4j-VERSION-assembly.jar --complex alpha --output-format csv --output diagram.csv points.csv
java -jar tda4j-VERSION-assembly.jar --input-format csv-relation --dual true relation.csv
java -jar tda4j-VERSION-assembly.jar --max-dimension 1 --save-result circle.json points.csv
java -jar tda4j-VERSION-assembly.jar --plot representative --output loop.svg circle.json
java -jar tda4j-VERSION-assembly.jar --output-format gudhi --output circle.pers circle.json
```

## Input

`<input-file>` is required. `--input-format` says how to read it:

| `--input-format` | the file holds |
|---|---|
| `csv-points` (default) | a point cloud, one point per row |
| `csv-distances` | a full distance matrix in CSV |
| `csv-lower` | the lower triangle of a distance matrix in CSV |
| `ripser-points`, `ripser-lower`, `ripser-upper`, `ripser-distance`, `ripser-sparse`, `ripser-binary` | Ripser's point-cloud and distance-matrix formats; `ripser-sparse` is `i j d` triples, a pair not listed has no edge |
| `dipha-distance` | DIPHA's distance matrix |
| `off` | a GUDHI OFF point cloud |
| `perseus-cubical` | a Perseus cubical toplex (an image or voxel grid) |
| `dipha-image` | a DIPHA image |
| `image` | an image file (JVM only) |
| `csv-relation` | a relation: one row per point, one column per witness, for the Dowker complex |
| `result` | a result saved with `--save-result`; chosen by itself for such a file |

The [file formats page](input-output.md) describes the formats.

## Computation

| flag | values | default |
|---|---|---|
| `--complex` | `vr`, `alpha`, `cech`, `witness`, `dtm-rips`, `dtm-alpha`, `sparse-rips` | `vr` (a cubical complex for an image, the Dowker complex for a relation) |
| `--engine` | `ripser`, `parallel-ripser`, `velocech`, `velocech-general`, `chunks`, `naive`, `cohomology`, `fast-cubical`, `fast-alpha` | `ripser` for `vr` and the lazy witness complex (`parallel-ripser` instead for `vr` when there are several threads and it applies), `fast-cubical` for images of dimension 2 and up, `velocech` for `cech` of points with `--max-dimension` up to 2 (the default), `cohomology` otherwise; see [which engine](homology-computation/choosing-engine.md) |
| `--threads` | integer, at least 1 | all the processors; `1` is the sequential computation. The bars do not depend on it; where tied simplices give a choice, the representatives can |
| `--max-dimension` | integer | `2`; for an image, its dimension |
| `--max-filtration-value` | number | the minimum enclosing radius; in the units of the complex (a diameter for `vr`, a radius for `cech` and `alpha`) |
| `--field` | `Z` (a prime field), `R` (floating point), `Q` (exact rational numbers) | `Z` |
| `--prime` | prime | `17`, for `--field Z` |
| `--epsilon` | number | `1e-9`, the tolerance of `--field R` |
| `--representative-type` | `cycles`, `cocycles` | `cycles`; every engine gives both except `fast-cubical` and `fast-alpha` (cycles only) |
| `--include-zero-length` | `true`, `false` | `false` |

Options for one complex:

| flag | applies to | values | default |
|---|---|---|---|
| `--edge-collapse` | `vr` | `true`, `false` | `false`; the same diagram from a smaller complex |
| `--edge-ties` | `vr` with `ripser` or `parallel-ripser` | `lexicographic`, `reverse-lexicographic`, `colexicographic`, `reverse-colexicographic`, `shuffled` | unset; how edges of one length are ordered, the same bars and a different number of apparent pairs |
| `--block-order` | `vr` with `parallel-ripser` | `larger-index-first`, `smaller-index-first` | unset, which is `larger-index-first`; which of two simplices under one edge is older, the same bars and possibly other apparent pairs |
| `--alpha-backend` | `alpha` | `default`, `bowyer-watson`, `helix`, `DQP` | `default`: `bowyer-watson` up to 4 dimensions, `helix` above; `DQP` when it is expected to be faster: with `--max-filtration-value` judged by the radius, without one for points with at least 8 coordinates and a `--max-dimension` at most two below that |
| `--require-valid-triangulation` | `alpha` with `helix` | `true`, `false` | `false`; `true` also checks for cavities and fails rather than return a triangulation that could not be repaired |
| `--dtm-k` | `dtm-rips`, `dtm-alpha` | integer | required: the number of nearest neighbours, the point itself included |
| `--dtm-q` | `dtm-rips`, `dtm-alpha` | number | `2.0`, the exponent of the distance to measure |
| `--dtm-p` | `dtm-rips` | `1.0`, `2.0` | `1.0` |
| `--sparse-epsilon` | `sparse-rips` | number in `(0, 1)` | required; the barcode is within a factor `1 + epsilon` of the Vietoris-Rips barcode |
| `--num-landmarks` | `witness` | integer | required |
| `--witness-variant` | `witness` | `lazy`, `general` | `lazy` |
| `--landmark-selector` | `witness` | `maxmin`, `random` | `maxmin` |
| `--landmark-seed` | `witness` | integer | `0`, for `random` |
| `--nu` | lazy `witness` | `0`, `1`, `2` | `2` |
| `--dual` | relations | `true`, `false` | `false`; the Dowker complex on the columns, with the same diagram |
| `--representatives-on` | relations | `rows`, `columns` | the side the complex is built on; the other side gives the same bars' cycles or cocycles carried there by Dowker duality (with landmark-to-point distances, on the points) |
| `--sublevel` | images | `true`, `false` | `true`; `false` is the superlevel filtration |
| `--nan-mask` | images | `true`, `false` | `true`: a `NaN` pixel is masked; `false`: it is an error |

A flag that does not apply to the chosen complex, an unknown value or an engine that cannot take the complex is an
error that names the flag.

### The witness complex in two steps

`--complex witness --num-landmarks N` selects landmarks and computes in one call, but does not report the covering
radius `R`. To use `2R` as the threshold, run two steps. `--select-landmarks --num-landmarks N` writes the landmarks,
one 0-based index per line and a `# coveringRadius=...` line, to `--output` or standard output, and prints `R` and the
exact `2R` to pass on. `--landmarks-file landmarks.txt --max-filtration-value <2R>` then computes with them (it implies
`--complex witness`). See [witness complexes](topological-spaces/witness-complexes.md).

## Output

The diagram goes to standard output or to `--output`.

| flag | meaning |
|---|---|
| `--output-format` | `text` (default), `csv`, `gudhi`, `dipha`, `perseus` |
| `--output` | the file to write. Required for every format but `text`. For `perseus` it is a filename prefix: one file per dimension |
| `--representatives` | with `text`, also print each bar's representative after `rep:`, as `coefficient*[vertices] + ...` |
| `--bar-cells` | with `text`, also print the cell that opens each bar and the cell that closes it after `cells:`, as `birth [vertices] death [vertices]` (`death none` for an essential bar, `(no cells recorded)` for an engine that records none) |

`perseus` stores integer filtration steps, so it refuses a diagram with non-integer birth or death values rather than
round them. Cells of an image are given by their coordinates in the doubled grid (see [MATLAB](matlab.md#representatives)).

### Which bars are reported

As in MATLAB, bars whose persistence is at most 1% of the input's scale are not printed; essential bars always are.
When bars were hidden, one line on standard error says how many:

```
tda4j: 3 bar(s) with persistence <= 0.0195 not reported (58 reported); pass --min-persistence 0 to report them
```

`--min-persistence-fraction` changes the 1%, `--min-persistence` sets an absolute threshold (give at most one; `0`
prints every bar). Zero-length bars are only computed with `--include-zero-length true`. The threshold flags are
rejected with `--select-landmarks` (no diagram) and `--distance-to` (distances always use every bar).

| flag | meaning |
|---|---|
| `--min-persistence` | report only bars longer than this; `0` reports every bar of positive length. Essential bars are always reported |
| `--min-persistence-fraction` | the same as a fraction of the input's scale (the minimum enclosing radius, or the range of values of an image or relation); default `0.01` |

## Relative persistence

`--relative-to 0,3,5` computes the [relative persistent homology](relative-persistence.md) of the Vietoris-Rips complex of
a point cloud or a distance matrix modulo the subcomplex on those points (0-based, comma-separated): the bars of
`H(X_t, A_t)`, written like any diagram. It takes the flags of the Vietoris-Rips computation (`--max-dimension`,
`--max-filtration-value`, `--field`, `--prime`, `--representative-type`, `--engine` as `cohomology`, `naive` or `chunks`,
the bar flags and `--threads`), and refuses `--complex`, the landmark flags, images, relations and saved results.

```
$ tda4j --relative-to 0,3,5 --max-dimension 1 points.csv
```

## Harmonic chains

`--harmonic chains` writes the [harmonic chain barcode](harmonic-chains.md) of the Vietoris-Rips complex of a point cloud
or a distance matrix, and `--harmonic representatives` the ordinary bars with the harmonic cycle at each birth as the
representative, both written like any diagram (add `--representatives` to see the chains). Harmonic needs an inner
product, so `--field` is `R` (the default here) or `Q`. They take `--max-dimension`, `--max-filtration-value`,
`--field`, `--epsilon`, `--min-persistence`, `--min-persistence-fraction`, `--threads`, `--orthogonalization`
(`gram-schmidt`, or `laplacian-solve` for a fraction of the memory on a large complex) and, for `chains`,
`--include-zero-length`, for `representatives`, `--representative-type` (`cycles` or `cocycles`: the harmonic cocycle
of each bar), and refuse the other flags of the diagram (`--complex`, `--engine`, `--prime`), `--relative-to`, the
landmark flags, images, relations and saved results.

```
$ tda4j --harmonic representatives --max-dimension 1 --representatives points.csv
```

## The map of a subsample

`--inclusion-of 0,6,12,18` writes the [map on persistent homology](barcode-algebra.md#maps-between-spaces) of the
inclusion of the Vietoris-Rips complex of those points (0-based, comma-separated) into that of the whole input, a point
cloud or a distance matrix: the bars of its image, kernel and cokernel, a line a bar, `image 1: [1.41,1.73)`. It takes
`--max-dimension`, `--max-filtration-value` (shared by both complexes; by default the input's enclosing radius),
`--prime`, `--engine` as `ripser` or `cohomology` and `--threads`, and refuses the flags of any other computation.

```
$ tda4j --inclusion-of 0,6,12,18 --max-filtration-value 2.5 --max-dimension 1 circle.csv
```

## Comparing diagrams

`--distance-to saved-diagram` prints the bottleneck and Wasserstein distances per dimension to a diagram saved earlier,
instead of writing a diagram, one line per dimension: `dim 1: bottleneck=0.04 wasserstein=0.04`. Distances use every
bar, whatever the threshold.

| flag | meaning |
|---|---|
| `--distance-to` | the saved diagram to compare with (text output only) |
| `--distance-format` | its format: `csv` (default), `gudhi`, `dipha` |
| `--distance-order` | the order of the Wasserstein distance; default `1.0` |
| `--distance-ground-norm` | the ground norm on the birth-death plane: a finite `p >= 1`; default `L∞` |

## The algebra of barcodes

`--barcode-op` writes a barcode computed from the diagram of this run (every bar, whatever the threshold), one
`dimension,birth,death` line per bar, instead of the diagram. The second barcode, for the operations that take two, is a csv
file as `--output-format=csv` writes it. See [products, Hom and duals](barcode-products.md).

| `--barcode-op` | writes |
|---|---|
| `product-max`, `product-sum` | the barcode of the product of the filtered complexes of the two diagrams, a cell entering at the larger or the sum of its factors' values |
| `hom` | the internal Hom from this diagram to the one in `--barcode-with` |
| `hom-dimension` | the dimension of the space of maps from this diagram to that one: a number |
| `dual` | the dual of this diagram: no second diagram |

`--barcode-with` is the second barcode.

## The persistent Laplacian

`--persistent-laplacian` writes the [persistent Laplacian](persistent-laplacian.md) of the Vietoris-Rips complex of a point
cloud or a distance matrix, instead of the diagram, as `key=value` lines: `betti-number`, `spectral-gap` (`none` if every
eigenvalue is zero), `eigenvalues`, smallest first, and `kernel-0`, `kernel-1`, ... one line for each persistent Betti
number: a basis chain of the kernel, an entry for each simplex of the matrix.

| flag | meaning |
|---|---|
| `--laplacian-dimension` | the dimension of the simplices the matrix is on (required) |
| `--laplacian-from` | the scale the simplices are taken at (required) |
| `--laplacian-to` | the scale of the complex the chains live in, at least `--laplacian-from` (required) |
| `--laplacian-target` | write the Laplacian of the [simplicial map](persistent-laplacian.md#of-a-simplicial-map) from the input's complex to the complex of the point cloud or distance matrix in this file (the input's format), at `--laplacian-to`; the output gains a `weights` line |
| `--laplacian-vertex-map` | with `--laplacian-target`: the target point (counted from 0) that each input point goes to, comma-separated |

## Discrete Morse reduction

`--morse-reduction` reduces the Vietoris-Rips complex of a point cloud or a distance matrix by [discrete Morse
theory](discrete-morse.md) and writes, instead of the diagram, `key=value` lines: `cells` and `critical-cells`, the number of
cells before and after in each dimension from 0, and `pairs`. It takes `--max-dimension`, `--max-filtration-value`,
`--prime` and `--threads` as the diagram does.

| flag | meaning |
|---|---|
| `--morse-strategy` | pair by reductions (`reduction`, the default) or by coreductions (`coreduction`) |

## The Euler characteristic curve

`--euler-curve` writes the [Euler characteristic curve](vectorization.md#the-euler-characteristic-curve) of the
Vietoris-Rips complex of a point cloud or a distance matrix instead of a diagram: a `scale,value` line for each scale
where the curve steps, after a header line.

```
$ tda4j --euler-curve circle.csv        # 30 points on a circle, as in the Scala example
scale,value
0.0,30
0.1928850396070111,29
0.20961433765776488,27
...
```

| flag | meaning |
|---|---|
| `--euler-curve` | write the curve instead of the diagram |
| `--max-simplex-dimension` | the largest simplex dimension counted; default `2` |
| `--max-filtration-value` | the largest scale; default the minimum enclosing radius |
| `--threads` | as for a diagram |
| `--output` | the file to write; default standard output |

A flag that would change a diagram (`--complex`, `--max-dimension`, `--engine`, `--field`, ...), `--plot`,
`--distance-to`, `--save-result` and the landmark flags are rejected with `--euler-curve`, as are images, relations and
saved results as input.

## The resampling band and ToMATo

`--bootstrap-band` writes the [resampling band](noise-and-clusters.md) of the bars of one degree of a point cloud in
place of a diagram, as `key=value` lines: the `width` (a quantile of the bottleneck distances from the resamples to the
original), and the `threshold`, twice that, above which a bar survives the resampling.

```
$ tda4j --bootstrap-band --band-rounds 200 --band-seed 1 circle.csv
dimension=1
rounds=200
alpha=0.05
width=0.08323
threshold=0.16646
```

| flag | meaning |
|---|---|
| `--bootstrap-band` | write the band instead of the diagram |
| `--band-dimension` | the degree of the bars; default `1` |
| `--band-rounds` | the number of resamples; default `100` |
| `--band-alpha` | the band covers `1 - alpha` of the resamples; default `0.05` |
| `--band-seed` | the seed of the resampling; default `0` |
| `--band-subsample-size` | draw this many points without replacement; default all the points, with replacement |
| `--prime`, `--max-filtration-value`, `--threads`, `--output` | as for a diagram |

`--tomato` clusters a point cloud by [ToMATo](noise-and-clusters.md) instead: `--tomato-k` nearest neighbours give the
graph and the density, and two density peaks merge when the valley between them is shallower than `--tomato-tau`. With
`--tomato-tau` it writes the cluster of each point, one number per line (0 for the highest peak); without it, the
valleys as `birth,death` lines, so that you can choose `--tomato-tau` in a gap.

```
$ tda4j --tomato --tomato-k 4 blobs.csv                         # the valleys: pick tau between the small ones and the deep one
$ tda4j --tomato --tomato-k 4 --tomato-tau 100 blobs.csv        # one cluster number per point
```

Both modes take point clouds only. A flag that would change a diagram, `--plot`, `--distance-to`, `--save-result`, the
landmark flags and the other modes are rejected with them.

## A time series as input

`--takens-dimension d` reads the input file as a time series, one sample per line (several columns: a series of
vectors), and computes on the points of its sliding-window (Takens) embedding: the windows of `d` samples, `--takens-delay`
samples apart (default `1`). For a series of one column, `--takens-max-lag n` chooses the delay instead, as the first lag up to
`n` at which the autocorrelation is zero or negative, and says which on standard error. It goes with any mode that takes a
point cloud: a diagram, `--euler-curve`, `--bootstrap-band`, `--tomato`.

```
$ tda4j --takens-dimension 2 --takens-max-lag 30 --max-dimension 1 signal.csv
tda4j: delay 10 chosen by autocorrelation (the first lag up to 30 where it is zero or negative)
...
```

## Saved results

`--save-result result.json` also saves the whole result: every bar, the reported bars' representatives, the input and how
it was computed. The file is an input of its own (`--input-format result`, chosen by itself): print, convert, compare or
plot it without computing again. Computation flags are refused for it.

## Plots

`--plot KIND` draws the result instead of writing it, into `--output` (`.svg` in plain light colors with no background, `.html` a
page that follows the reader's light or dark setting) or, without `--output`, a page opened in the browser.

| `--plot` | draws |
|---|---|
| `barcode`, `diagram` | the barcode, the persistence diagram |
| `landscape`, `persistence-image` | the vectorizations of `--dimension` |
| `representative` | a bar's cycle or cocycle over the points or image |
| `input`, `complex` | the points or image; the complex at `--at` |
| `input-3d`, `complex-3d`, `representative-3d` | the same in 3-D, as a page you can turn |
| `explore`, `linked-filtration` | pages whose pictures are linked: point at a class of the diagram or the barcode and its cycle appears on the points; the pictures zoom and pan, and a dragged rectangle chooses classes. `linked-filtration` is `filtration` with those links (it needs `--at`); give either alone, as `.html`; see [exploring a barcode](plotting.md#exploring-a-barcode) |
| `filtration`, `filtration-3d` | a page with a slider for the scale, from 0 to `--at`, beside the persistence diagram: the complex (the 3-D one to turn) and the classes as segments until the slider's line passes their death; give it alone, as `.html` (an `.svg` is the picture at the slider's start) |

A comma list of 2-D kinds draws them on one board, left to right: `--plot barcode,diagram`. `--layout RxC` puts them on a
grid instead, row by row (`--plot barcode,diagram,landscape --layout 2x2`), with `--width` and `--height` the size of the
whole drawing (default 960 by 600); `--tagged` letters the panels `(a)`, `(b)`, ...; `--title` is the title of the board,
and the other look flags apply to every panel. A 3-D plot is drawn on its own.

| flag | meaning |
|---|---|
| `--bar N` | for `representative`: the bar, by its 0-based line number in the text output; default the most persistent bar of `--dimension` |
| `--dimension D` | for `representative` (without `--bar`), `landscape` and `persistence-image`; default `1` |
| `--at X` | the scale: required for `complex`, and for `filtration` and `linked-filtration` the largest scale of its slider; for `representative`, a cycle is drawn over the complex at `X` and a cocycle restricted to it (a cocycle is restricted to its bar's birth unless you say; `--at Infinity` draws it whole) |
| `--frames N` | for `filtration`, `filtration-3d` and `linked-filtration`: writes `N` (2 or more) still pictures, one for each scale from 0 to `--at`, as `frame-0000.svg` and on, into the folder `--output` names (not a file); the frames of a video or the slides of a talk, see [frames](plotting.md#frames-a-video-and-a-slide) |
| `--layout RxC`, `--tagged` | for a list of kinds: the grid of the board, `2x2` or `1x3`, and lettered panels |
| `--title`, `--x-label`, `--y-label` | the words |
| `--caption`, `--tag`, `--description` | a line under the plot, a letter in its corner for one panel of a figure (`(a)`), and what a screen reader says of it; 2-D plots only |
| `--look` | a whole look at once: `default`, `print` (`--palette print --style print`) or `clear`; the flags below, after it, win |
| `--width`, `--height` | the size in pixels, 100 to 20000 |
| `--palette` | `brand` (default), `reference`, `print` (black on pure white, for a paper), `grayscale` (that in grays only, for a black-and-white print), `okabe-ito` (the eight colors of Okabe and Ito on white), `clear` (black for a light page, white for a dark one) |
| `--style` | `default`, `slides` (larger text and marks), `print` (portable fonts, a white background in an `.svg` too), `clear` (portable fonts, no background) |
| `--theme` | `light`, `dark`, `auto`; default `light` for `.svg`, `auto` for `.html` |
| `--text-scale F` | a factor on every text size (1.3 suits a slide) |
| `--x-scale`, `--y-scale` | `linear` (default), `log`, `sqrt`, `symlog`; 2-D plots only |
| `--set element.property=value` | one change of the look of an element; repeat the flag. `--set title.size=18`, `--set x-axis.reverse=true`, `--set size.width=3.4in` |

The settings `--set` takes are listed under [finer control](plotting.md#finer-control-text-lines-the-plot-area-the-sides-of-the-axes)
on the plotting page, with the other plot flags in [From MATLAB and the command line](plotting.md#from-matlab-and-the-command-line).
`--look print` (or `--palette print --style print`) makes a figure for a paper, white behind it in the `.svg`; `--look clear` one with no background on a page as well.
A flag a plot cannot use (an x scale for a 3-D scene) is an error, reported before anything is computed.

## Exit status

`0` on success. `1` when the command fails, with one line on standard error starting `tda4j:` that says what to change,
and when the arguments do not parse (`--help` shows the usage).
