#!/usr/bin/env python3
"""Cross-platform persistent-homology benchmark: TDA4j against the other libraries at the frontier.

    bench.py prepare  --data DATA                        download the benchmark data, generate the synthetic sets
    bench.py run      --data DATA --out RESULTS [...]    time every (case, tool, field), check the barcodes agree
    bench.py summarize RESULTS                           tables: per case, and TDA4j's slowdown
    bench.py merge    OUT DIR[:tool,...]...              one results directory from several (the last source wins)
    bench.py anchors  NEW OLD                            do the rows two runs share agree in time?
    bench.py constraints RESULTS                         a pip constraints file from the run's env.json

Normally driven by bench/run.sh, which builds the tools and sets the environment variables read here
(TDA4J_CP, TDA4J_JS, NODE, RIPSER_BIN, RIPSER_COEFF_BIN, RIPSER_PATCHED_BIN, RIPSER_PATCHED_COEFF_BIN, REDZED_BIN, REDZED_PATCHED_BIN, the named variants' RIPSER_PATCHED_<NAME>_BIN and so on, JULIA, RIPSERER_PROJECT, JAVAPLEX_JAR, JAVAPLEX_BUILD). A tool
whose variable is unset, or whose Python package is missing, is skipped and listed as `missing`.

The `tda4j-js*` tools are the Scala.js build, packaged as the npm package and run on Node.js
(workers/tda4j_js_worker.mjs): the same sources as `tda4j*`, so the pair of rows is the cost of the platform. The
JavaScript API is a thin layer over the MATLAB facade, which does a little more than the `Persistence` verb that the
`tda4j*` rows call (copies the input, reads every bar out): the `tda4j-facade*` rows make the JS worker's call on the
JVM (`PaperBenchmarkDriver facade=true`, the same option strings), and the summary sets JS, the facade and the verb side
by side with their bar counts compared. They are `experiment` rows: `--tools tda4j-js,tda4j,tda4j-facade`.

Method (see .claude/PLAN-paper.md, section 3.0):
  - Every run is its own process, killed at --timeout. Peak RSS is the kernel's VmHWM of that process, sampled from
    /proc while it runs (wait4's ru_maxrss would include the harness's own RSS: the kernel folds the parent's
    high-water mark into the child at exec). The JVM rows also report the peak use of the heap pools.
  - A run that does not finish is `timeout`, `limit` (the tool's own index range), `oom`, `unsupported` or
    `error(code)`, with the last line of its stderr as the reason; a timeout at one field is not rerun at the next.
  - "cold": one process doing one computation, timed from launch to exit (startup, JIT, reading input).
  - "warm": one process doing --warmup untimed and --trials timed computations; we report the median of
    the timed ones (for ripser.cpp, which has no in-process loop, the median of --trials cold runs).
  - Agreement: every barcode is compared, per degree, with the reference tool's (ripser.cpp for
    Vietoris-Rips, GUDHI for cubical and alpha): bottleneck distance on finite bars, and essential bars
    matched by birth. ripser.cpp computes in float32, so agreement is up to a tolerance, not exact.
  - Distance matrices are symmetrized (ripser.cpp's lower triangle wins) so every tool reads the same input.
  - When a case has no threshold, every tool gets the enclosing radius explicitly (ripser.cpp's default). An alpha
    case without one gives every tool that takes a radius the enclosing radius too (TDA4j stops there by default and
    GUDHI does not; the barcode is the same), and the tools that take none (`no_radius`: the whole triangulation) none.
  - Cubical cases come in two constructions. The T cases hold the values of the top cells (GUDHI `top_dimensional_cells`,
    CubicalRipser T, TDA4j); the `_v` twins read the same array as the values of the vertices, a cell born at the largest of
    its vertices (GUDHI `vertices=`, CubicalRipser V, FlashCubical, which has no other input). TDA4j has no vertex-valued
    input and runs a `_v` case on the refined image of the same persistent homology (`construction=V`, built in the timed run).
  - Every TDA4j row runs on one thread (`sequential=true`), as ripser.cpp and GUDHI do, except the `multithreaded` rows
    (`tda4j-parallelverb-mt`, `tda4j-parallel-mt`), which run on every processor. The block-parallel experiment's rows
    are `experiment` rows: left out of a run that does not name them in --tools.
"""
import argparse
import csv
import datetime
import fnmatch
import hashlib
import json
import math
import os
import platform
import re
import shutil
import signal
import statistics
import subprocess
import sys
import time
import urllib.request
from pathlib import Path
from typing import NamedTuple, Optional

import numpy as np

HERE = Path(__file__).resolve().parent
if str(HERE) not in sys.path:
    sys.path.insert(0, str(HERE))
import dipha_io  # noqa: E402
import phat_io  # noqa: E402
import redzed_io  # noqa: E402
RIPSER_BENCH = "https://raw.githubusercontent.com/Ripser/ripser-benchmark/master"
ROADMAP = "https://raw.githubusercontent.com/n-otter/PH-roadmap/master/data_sets"
# The cyclooctane conformations (6040 points in R^24; Martin, Thompson, Coutsias and Watson 2010), as JavaPlex's MATLAB
# tutorial ships them. Pinned to a commit and to the file's SHA-256: a changed file would change the benchmark.
JAVAPLEX_TUTORIAL = ("https://github.com/appliedtopology/javaplex/raw/05a288a4a99f27242d8f4b24e98d4cce749fb71a/"
                     "src/matlab/for_distribution/tutorial_examples")
CYCLOOCTANE_SHA256 = "6725fa217e770fe8a65c20d82c347cc5cfa17d557488b38a1b554d90566f79cc"

# ---------------------------------------------------------------------------------------------------------
# Cases. The Vietoris-Rips ones are the Ripser paper's benchmark (ripser-benchmark's Dockerfile, same flags
# minus --ratio, which only filters printed output), plus the sphere3 size ladder.
# ---------------------------------------------------------------------------------------------------------
class Case(NamedTuple):
    name: str
    task: str
    file: str
    format: str  # points | distance | npy
    dim: int  # the highest homological degree computed
    threshold: Optional[float] = None  # the largest filtration value; None: the enclosing radius (VR) or no limit
    radius_k: Optional[int] = None  # alpha: a radius at which a point has about this many neighbours within 2r
    degenerate: bool = False  # not in general position: the reference is not ground truth for the barcode
    params: tuple = ()  # (key, value) pairs every tool is given as key=value: eps, k, L, nu, ...
    experiment: bool = False  # run only when --cases names it (the paper's tables do not have it); count_work.py's default


CASES = [
    # name, task, file, format, dim, threshold
    ("sphere3_48", "vr", "sphere3_48.txt", "points", 2, None),
    ("sphere3_96", "vr", "sphere3_96.txt", "points", 2, None),
    ("sphere3_192", "vr", "sphere_3_192_points.dat", "points", 2, None),
    ("dragon2000", "vr", "dragon_2000.txt", "points", 1, None),
    ("random16", "vr", "random_point_cloud_50_16_.txt", "points", 7, None),
    ("fractal-r", "vr", "fractal-r.sym.txt", "distance", 2, None),
    ("o3_1024", "vr", "o3_1024.txt", "points", 3, 1.8),
    ("o3_4096", "vr", "o3_4096.txt", "points", 3, 1.4),
    ("clifford50000", "vr", "clifford_torus_50000.points.txt", "points", 2, 0.15),
    # Cyclooctane (R^24, 6040 conformations): Ripser to the cutoff 0.5, the same data and degrees as the alpha case below
    # at the radius 0.25 (two balls of radius r meet at distance 2r).
    ("cyclooctane", "vr", "cyclooctane.txt", "points", 2, 0.5),
    # cubical: sublevel filtration, T-construction (top cells carry the values)
    ("random2d_512", "cubical", "random2d_512.npy", "npy", 1, None),
    ("blob2d_512", "cubical", "blob2d_512.npy", "npy", 1, None),
    ("random2d_1024", "cubical", "random2d_1024.npy", "npy", 1, None),
    ("blob2d_1024", "cubical", "blob2d_1024.npy", "npy", 1, None),
    ("random2d_2048", "cubical", "random2d_2048.npy", "npy", 1, None),
    ("blob2d_2048", "cubical", "blob2d_2048.npy", "npy", 1, None),
    ("random3d_32", "cubical", "random3d_32.npy", "npy", 2, None),
    ("random3d_64", "cubical", "random3d_64.npy", "npy", 2, None),
    ("blob3d_64", "cubical", "blob3d_64.npy", "npy", 2, None),
    ("random3d_128", "cubical", "random3d_128.npy", "npy", 2, None),
    # alpha: filtration values are circumradii (GUDHI's squared radii are square-rooted)
    ("unif2d_1000", "alpha", "unif2d_1000.txt", "points", 1, None),
    ("unif2d_10000", "alpha", "unif2d_10000.txt", "points", 1, None),
    ("unif3d_1000", "alpha", "unif3d_1000.txt", "points", 2, None),
    ("unif3d_5000", "alpha", "unif3d_5000.txt", "points", 2, None),
    # The two point sets below are not in general position (the 192 points of sphere_3_192_points.dat lie on the unit sphere of
    # R^3, three coordinates each, and are cospherical; the dragon is a scan),
    # so each tool triangulates the degenerate cells its own way and GUDHI is no ground truth: kept, flagged, and
    # paired with a jittered copy (`_gp`, general position) that all tools read instead.
    Case("dragon2000_alpha", "alpha", "dragon_2000.txt", "points", 2, degenerate=True),
    Case("sphere3_192_alpha", "alpha", "sphere_3_192_points.dat", "points", 2, degenerate=True),
    Case("dragon2000_alpha_gp", "alpha", "dragon_2000.gp.txt", "points", 2),
    Case("sphere3_192_alpha_gp", "alpha", "sphere_3_192.gp.txt", "points", 2),
    # High ambient dimension, the regime the dual-QP and Helix backends are for (issues #131, #133). unif5d_500 is the
    # Helix crossover table's 5-D case (CGAL still finishes it). unif10d_1000 takes its parameters from the DQP paper's
    # random example (Carlsson and Carlsson, Sci. Rep. 14:19824, section 4.2): 1000 points uniform in [-1,1]^10, radius
    # 1.0, up to 3-simplices; a full Delaunay triangulation is out of reach there (GUDHI and Helix are expected to time
    # out, which is a result). o3_1024_alpha: the Ripser benchmark's 3x3 orthogonal matrices in R^9, with a radius at
    # which a point has about 25 neighbours within 2r.
    Case("unif5d_500", "alpha", "unif5d_500.txt", "points", 2),
    Case("unif10d_1000", "alpha", "unif10d_1000.txt", "points", 2, threshold=1.0),
    Case("o3_1024_alpha", "alpha", "o3_1024.txt", "points", 2, radius_k=25),
    # Cyclooctane as the DQP paper uses it: Alpha(S, 0.25) up to 3-simplices. A real data set of 24 coordinates, for which
    # a full Delaunay triangulation is out of reach. The bars alive at the radius are the Betti numbers there (the
    # summary's `betti` column, per field).
    Case("cyclooctane_alpha", "alpha", "cyclooctane.txt", "points", 2, threshold=0.25),

    # --- the rarer complexes -------------------------------------------------------------------------------------
    # cech: Cech radii. The reference is GUDHI's Delaunay-Cech complex (same persistent homology, other values per
    # simplex and another number of cells). A radius bounds the work: Cech without one is every subset of dim + 2 points.
    Case("cech_unif3d_80", "cech", "unif3d_80.txt", "points", 2),
    Case("cech_unif3d_1000", "cech", "unif3d_1000.txt", "points", 2, threshold=0.08),
    Case("cech_unif5d_500", "cech", "unif5d_500.txt", "points", 2, threshold=0.2),
    # dtm: the DTM-weighted Rips complex of Anai et al. (p = 1), k neighbours counting the point itself. The circle with
    # outliers is the reason the filtration exists: the outliers' bars should not be there.
    Case("dtm_circle_outliers", "dtm", "circle_outliers_600.txt", "points", 1, threshold=0.6, params=(("k", 10),)),
    Case("dtm_unif3d_1000", "dtm", "unif3d_1000.txt", "points", 2, threshold=0.15, params=(("k", 10),)),
    # witness: landmarks are chosen once by maxmin (bench.py) and given to every tool as point indices.
    Case("witness_unif3d_1000_L50", "witness", "unif3d_1000.txt", "points", 2, params=(("L", 50),)),
    Case("witness_unif3d_5000_L100", "witness", "unif3d_5000.txt", "points", 2, params=(("L", 100),)),
    # sparse: Sheehy's sparse Rips (TDA4j: Cavanna-Jahanseir-Sheehy) against exact Rips. The reference is ripser.cpp, so
    # the agreement column is the approximation error (bottleneck distance), not a check that two tools agree.
    Case("sparse_sphere3_96", "sparse", "sphere3_96.txt", "points", 2, params=(("eps", 0.3),)),
    Case("sparse_o3_1024", "sparse", "o3_1024.txt", "points", 2, threshold=1.8, params=(("eps", 0.3),)),
    Case("sparse_unif3d_1000", "sparse", "unif3d_1000.txt", "points", 2, threshold=0.25, params=(("eps", 0.3),)),
    # dowker: a relation matrix, rows are the vertices of the complex and columns the witnesses (made by `prepare`).
    Case("dowker_300x100", "dowker", "relation_300x100.txt", "distance", 1, threshold=0.35),
    Case("dowker_60x200", "dowker", "relation_60x200.txt", "distance", 2, threshold=0.5),

    # --- tie-heavy inputs for the order of equal-length edges (`experiment`) -----------------------------------------------
    # A 32 x 32 lattice has a handful of distances in thousands of copies (Bauer's `grid32 H3 t5.1`); 60 equidistant points
    # are all one length. On random points the order of equal edges changes nothing, so the paper's cases cannot show it;
    # `count_work.py` runs these by default, and `bench.py run --cases lattice32,equilateral60` times them.
    Case("lattice32", "vr", "lattice32.txt", "points", 3, threshold=5.1, experiment=True),
    Case("equilateral60", "vr", "equilateral60.txt", "distance", 3, experiment=True),
]
CASES = [c if isinstance(c, Case) else Case(*c) for c in CASES]
# The V-construction twin (`_v`) of every cubical case, right after the cubical cases: the same array read as the values of
# the VERTICES, a cell born at the largest value of its vertices (the lower star filtration), which is what FlashCubical,
# DIPHA and CubicalRipser's default take. The V complex of an n^d array has the persistent homology of the T complex of
# the (2n - 1)^d array that gives every cell its birth value, so a tool with no V input (TDA4j) runs on that array, built
# inside the timed run (PaperBenchmarkDriver construction=V).
_after_cubical = 1 + max(i for i, c in enumerate(CASES) if c.task == "cubical")
CASES[_after_cubical:_after_cubical] = [c._replace(name=c.name + "_v", params=(("construction", "V"),))
                                        for c in CASES if c.task == "cubical"]

# One reference count of the cells of each case's complex, made once by count_cells.py --reference and checked in: a
# benchmark run never counts. `summarize` joins it as the `cells` column (blank for a case without a count).
CELLS_REFERENCE = HERE / "cells-reference.csv"


def cells_reference():
    """{case: total cells} from CELLS_REFERENCE; empty when there is no such file."""
    try:
        with open(CELLS_REFERENCE) as f:
            return {r["case"]: r["total"] for r in csv.DictReader(f)}
    except OSError:
        return {}

# ---------------------------------------------------------------------------------------------------------
# Tools: (name, kind, task, options). `multithreaded` rows are reported but never count as the
# single-threaded baseline. Reference tool per task is used for agreement.
# ---------------------------------------------------------------------------------------------------------
TOOLS = [
    ("tda4j", "tda4j", "vr", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-cocycles", "tda4j", "vr", {"engine": "auto", "reps": "cocycles"}),
    # The engine `Engine.Auto` picks with several threads (`Engine.ParallelRipser`), with representatives (cocycles, built
    # from the reduction logs): on one thread, and on every CPU. bench/sweep_threads.py runs the `multithreaded` rows at
    # 1, 2, 4, ... threads.
    ("tda4j-parallelverb-1t", "tda4j", "vr", {"engine": "parallelverb", "reps": "cocycles"}),
    ("tda4j-parallelverb-mt", "tda4j", "vr",
     {"engine": "parallelverb", "reps": "cocycles", "threads": "ALL", "multithreaded": True}),
    # The same engine under the other orders of its blocks (`edgeTies`, `blockOrder`), one thread, the one-thread row's cocycles:
    # `experiment` rows, run only when --tools names them, to be set against `tda4j-parallelverb-1t` (edge order lexicographic,
    # the larger index older). `-ripser-edge` is ripser.cpp's EDGE_LEXICOGRAPHIC; `-hybrid` is Bauer's hybrid (ripser-dev's
    # `optimize/hybrid-cohomology`, `--ties increasing`: the same columns reduced as ripser-forest on the lattices checked).
    ("tda4j-parallelverb-1t-ripser-edge", "tda4j", "vr",
     {"engine": "parallelverb", "reps": "cocycles", "ties": "reverse-colexicographic", "order": "larger-index-first",
      "experiment": True}),
    ("tda4j-parallelverb-1t-hybrid", "tda4j", "vr",
     {"engine": "parallelverb", "reps": "cocycles", "ties": "colexicographic", "order": "smaller-index-first",
      "experiment": True}),
    ("tda4j-parallelverb-1t-lex-smaller", "tda4j", "vr",
     {"engine": "parallelverb", "reps": "cocycles", "ties": "lexicographic", "order": "smaller-index-first",
      "experiment": True}),
    # The block-parallel experiment (#194): bars only, no representatives, implicit coboundaries. An `experiment` row is
    # left out of `run` unless --tools names it; bench/sweep_threads.py runs its `multithreaded` row as the bars-only
    # reference for the tools that report bars only.
    ("tda4j-parallel-1t", "tda4j", "vr", {"engine": "parallel", "reps": "none", "threads": "1", "experiment": True}),
    ("tda4j-parallel-mt", "tda4j", "vr",
     {"engine": "parallel", "reps": "none", "threads": "ALL", "multithreaded": True, "experiment": True}),
    # The default one-thread engine without representatives: its pairing alone (`pairedCohomology(cocycles = false)`). Set
    # beside `tda4j-cocycles` it is what the representatives cost in one engine; beside `tda4j-parallel-1t` it is the cost of
    # the block order, the representatives being absent from both (`bench/final_run.sh ablation`).
    ("tda4j-ripser-bars", "tda4j", "vr", {"engine": "ripser", "reps": "none", "experiment": True}),
    ("ripser.cpp", "ripser", "vr", {}),
    # A fork or patched branch of ripser.cpp, built by `run.sh setup ripser` from RIPSER_PATCHED_REPO / RIPSER_PATCHED_REF
    # (README, "Forked builds"): a row of its own beside the stock one, left out ("missing") when the variable is unset. It
    # is never the reference, so its agreement column is its barcode against stock ripser.cpp's.
    ("ripser.cpp-patched", "ripser", "vr",
     {"binary": "RIPSER_PATCHED_BIN", "coeff_binary": "RIPSER_PATCHED_COEFF_BIN", "input_env": "RIPSER_PATCHED_INPUT"}),
    # RedZeD (Kapulkin and Kershaw, arXiv:2606.06310; C++17, one thread): Z/2 only, Vietoris-Rips only, homology; the output is
    # the bars, with no representatives. Its input is the binary lower triangle of the distance matrix, made before the run
    # and not timed (redzed_io.py), as DIPHA's is; it caps the threshold at the enclosing radius itself.
    ("redzed", "redzed", "vr", {"only_p": 2}),
    # A fork of RedZeD, from REDZED_PATCHED_REPO / REDZED_PATCHED_REF, as ripser.cpp-patched is for ripser.cpp.
    ("redzed-patched", "redzed", "vr", {"only_p": 2, "binary": "REDZED_PATCHED_BIN"}),
    # DIPHA (Bauer, Kerber and Reininghaus; MPI): Z/2 only, always the dualized algorithm (as in the Ripser paper's
    # Dockerfile). Its input is a sparse distance matrix with the threshold in it, made before the run and not timed
    # (dipha_io.py); `dipha-mt` is the same under mpiexec with a rank per core, and its memory is the sum over the ranks.
    ("dipha", "dipha", "vr", {"only_p": 2}),
    ("dipha-mt", "dipha", "vr", {"only_p": 2, "multithreaded": True, "ranks": "ALL"}),
    # PHAT (Bauer, Kerber, Reininghaus and Wagner) reduces a prebuilt filtered boundary matrix, over Z/2: it builds no complex.
    # The matrix is DIPHA's Vietoris-Rips complex written beforehand by make_phat (not timed), so a `kernel` row times the
    # reduction alone (reading the matrix, reducing it, writing the pairs) and is never the baseline another tool is measured
    # against. `phat` is its default (twist, bit-tree pivot columns); `phat-dual` is the same on the dual (cohomology).
    ("phat", "phat", "vr", {"only_p": 2, "kernel": True}),
    ("phat-dual", "phat", "vr", {"only_p": 2, "kernel": True, "dualize": True}),
    ("ripser.py", "py", "vr", {}),
    ("giotto-ph-1t", "py", "vr", {"pytool": "giotto-ph", "threads": "1"}),
    ("giotto-ph-mt", "py", "vr", {"pytool": "giotto-ph", "threads": "ALL", "multithreaded": True}),
    ("gudhi", "py", "vr", {}),
    ("gudhi-collapse", "py", "vr", {"pytool": "gudhi", "variant": "collapse"}),
    # Dionysus 2 (float32): its cohomology algorithm is the fast one and the default row; `-homology` is the clearing
    # reduction; `-cocycles` also reads a representative cocycle for every bar. A `slower_than` variant is not run on a
    # case where the named tool timed out or ran out of memory: that would only spend the timeout again.
    ("dionysus", "py", "vr", {"variant": "cohomology"}),
    ("dionysus-homology", "py", "vr", {"pytool": "dionysus", "variant": "homology", "slower_than": "dionysus"}),
    ("dionysus-cocycles", "py", "vr", {"pytool": "dionysus", "variant": "cocycles", "slower_than": "dionysus"}),
    # OAT (OpenAppliedTopology, Rust) computes over the rationals, whatever the field of the run: it takes no modulus.
    # `oat-cycles` also returns a cycle representative for every bar.
    ("oat", "py", "vr", {"char0": True}),
    ("oat-cycles", "py", "vr", {"pytool": "oat", "variant": "cycles", "char0": True, "slower_than": "oat"}),
    ("ripserer", "julia", "vr", {"variant": "cohomology"}),
    ("ripserer-involuted", "julia", "vr", {"variant": "involuted"}),
    # Eirene (Henselman-Petrusek; Julia): Z/2 only. `eirene` is `record="none"`, the barcode, as the Ripser paper's Dockerfile
    # runs it; `eirene-cycles` is `record="cyclerep"` and also reads a representative cycle for every bar.
    ("eirene", "julia", "vr", {"julia_tool": "eirene", "variant": "bars", "only_p": 2}),
    ("eirene-cycles", "julia", "vr",
     {"julia_tool": "eirene", "variant": "cycles", "only_p": 2, "slower_than": "eirene"}),
    ("javaplex", "javaplex", "vr", {}),
    ("tda4j", "tda4j", "cubical", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-cohomology", "tda4j", "cubical", {"engine": "cohomology", "reps": "cocycles"}),
    ("gudhi", "py", "cubical", {}),
    ("cripser", "py", "cubical", {}),
    # FlashCubical (T-prog123; pybind11, C++17; Z/2 only; 2-D and 3-D arrays; V-construction only, so it is skipped on the
    # T cases and the T-only rows are skipped on the V ones).
    ("flashcubical", "py", "cubical", {"only_p": 2, "v_only": True}),
    ("tda4j", "tda4j", "alpha", {"engine": "auto", "reps": "cycles"}),
    # fast-alpha runs on the whole triangulation, so it takes no radius; Bowyer-Watson refuses an affine span above
    # 4; DQP is only run with a radius (untruncated it is about 100 times slower than Helix in 2-D).
    ("tda4j-fastalpha", "tda4j", "alpha", {"engine": "fastalpha", "reps": "cycles", "no_radius": True}),
    # Only the top degree d - 1, by the dual union-find alone (no matrix is reduced): its barcode is compared in that
    # degree only.
    ("tda4j-fastalpha-top", "tda4j", "alpha",
     {"engine": "fastalpha-top", "reps": "cycles", "no_radius": True}),
    # The default above is Bowyer-Watson up to 4 dimensions, Helix above and DQP for a small radius; these name each.
    ("tda4j-bw", "tda4j", "alpha", {"engine": "auto", "reps": "cycles", "backend": "bowyer-watson", "max_ambient": 4}),
    ("tda4j-helix", "tda4j", "alpha", {"engine": "auto", "reps": "cycles", "backend": "helix"}),
    ("tda4j-dqp", "tda4j", "alpha", {"engine": "auto", "reps": "cycles", "backend": "dqp", "needs_radius": True}),
    ("gudhi", "py", "alpha", {}),
    # The Cech complex (minimum enclosing balls, no triangulation) has the barcode of the alpha complex in general
    # position (nerve lemma): a check of the alpha code by another algorithm. Its own task, so no case runs it by itself;
    # sweep_alpha.py does.
    ("tda4j-cech", "tda4j", "cech", {"engine": "auto", "reps": "cycles"}),
    ("gudhi", "py", "cech", {}),
    # The edge-collapsed Rips complex (Boissonnat-Pritam; GUDHI's `collapse_edges` is the other implementation, above).
    ("tda4j-collapse", "tda4j", "vr", {"engine": "auto", "reps": "cycles", "collapse": "true"}),
    # DTM-Rips; GUDHI's DTMRipsComplex (needs scipy).
    ("tda4j", "tda4j", "dtm", {"engine": "auto", "reps": "cycles"}),
    ("gudhi", "py", "dtm", {}),
    # Witness complexes: TDA4j's lazy (flag; nu = 2) and general variants; GUDHI's weak and strong witness complexes.
    # Whether either of GUDHI's is one of ours is unverified (issue #171), so the agreement column may be nonzero.
    ("tda4j", "tda4j", "witness", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-general", "tda4j", "witness", {"engine": "auto", "reps": "cycles", "wvariant": "general"}),
    ("gudhi", "py", "witness", {}),
    ("gudhi-strong", "py", "witness", {"pytool": "gudhi", "variant": "strong"}),
    # Sparse Rips: two different constructions with incomparable epsilons (TDA4j: Cavanna-Jahanseir-Sheehy 2015; GUDHI:
    # Buchet-Chazal-Oudot-Sheehy). ripser.cpp is the exact barcode both approximate.
    ("tda4j", "tda4j", "sparse", {"engine": "auto", "reps": "cycles"}),
    ("gudhi", "py", "sparse", {}),
    ("ripser.cpp", "ripser", "sparse", {}),
    # Dowker: TDA4j on the rows and on the columns (`.dual`, the same barcode without zero-length bars), and the
    # SimplexTree a user would fill by hand (a Python baseline, see py_worker.dowker_baseline).
    ("tda4j", "tda4j", "dowker", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-dual", "tda4j", "dowker", {"engine": "auto", "reps": "cycles", "dual": "true"}),
    ("gudhi", "py", "dowker", {}),
    ("gudhi-dual", "py", "dowker", {"pytool": "gudhi", "variant": "dual"}),
    # Blaser and Brun's `dowker_homology` (exact nerve; Python on GUDHI) and Yoon's Dowker persistence (Julia on a
    # modified Eirene; degrees 0 and 1 over Z/2 only). `run.sh setup dowker` clones both at pinned commits.
    ("dowker-nerves", "py", "dowker", {}),
    ("dowker-yoon", "julia", "dowker", {"julia_tool": "dowker_yoon", "variant": "bars", "only_p": 2, "max_dim": 1}),
]
# The same four rows with `read=true`: the driver also reads every representative's terms inside the timed region and
# reports how many (`terms_read` in runs.csv), so a row says that its time includes representatives that exist and were
# read, not only that the engine built them. `experiment` rows under their own names (`tda4j-read`, `tda4j-cocycles-read`,
# ...): the paper's rows keep their keys, and `final_run.sh reps` and `threads-cocycles` run these.
READ_TWINS = ("tda4j", "tda4j-cocycles", "tda4j-parallelverb-1t", "tda4j-parallelverb-mt")
TOOLS += [(name + "-read", kind, task, dict(opts, read="true", experiment=True))
          for name, kind, task, opts in TOOLS if name in READ_TWINS and task == "vr"]
# The Scala.js build of TDA4j (the npm package, on Node.js) beside each JVM variant above. A tool named `tda4j-js...`
# is the JavaScript twin of `tda4j...`: summarize pairs them.
TOOLS += [
    ("tda4j-js", "tda4j-js", "vr", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-js-cocycles", "tda4j-js", "vr", {"engine": "auto", "reps": "cocycles"}),
    ("tda4j-js", "tda4j-js", "cubical", {"engine": "auto", "reps": "cycles", "t_only": True}),
    ("tda4j-js-cohomology", "tda4j-js", "cubical", {"engine": "cohomology", "reps": "cocycles", "t_only": True}),
    ("tda4j-js", "tda4j-js", "alpha", {"engine": "auto", "reps": "cycles"}),
    ("tda4j-js-fastalpha", "tda4j-js", "alpha", {"engine": "fastalpha", "reps": "cycles", "no_radius": True}),
    ("tda4j-js-bw", "tda4j-js", "alpha",
     {"engine": "auto", "reps": "cycles", "backend": "bowyer-watson", "max_ambient": 4}),
    ("tda4j-js-helix", "tda4j-js", "alpha", {"engine": "auto", "reps": "cycles", "backend": "helix"}),
    ("tda4j-js-dqp", "tda4j-js", "alpha",
     {"engine": "auto", "reps": "cycles", "backend": "dqp", "needs_radius": True}),
]
# The JVM facade beside each Scala.js twin (#232): `tda4j-facade...` makes the call `tda4j-js...` makes, the same option
# strings through `matlab.TDA4j` (`PaperBenchmarkDriver facade=true`), so a JavaScript row can be set against the JVM
# doing the same work (the verb's row, `tda4j...`, does not: it builds nothing the facade builds on top). `experiment`
# rows: run only by their own names in --tools (`tda4j-js,tda4j,tda4j-facade`).
TOOLS += [(name.replace("tda4j-js", "tda4j-facade", 1), "tda4j", task, dict(opts, facade=True, experiment=True))
          for name, kind, task, opts in TOOLS if kind == "tda4j-js"]
def fork_rows(environ):
    """The rows of the named variants of a forked build (README, "Forked builds"): `ripser.cpp-patched-<name>` and
    `redzed-patched-<name>` for each name in RIPSER_PATCHED_VARIANTS / REDZED_PATCHED_VARIANTS, which run.sh sets from what
    `setup` built. Each reads its own variables, RIPSER_PATCHED_<NAME>_BIN and so on (NAME upper case, - as _). The unnamed
    variant's rows are in TOOLS."""
    rows = []
    for tool, kind, prefix in (("ripser.cpp", "ripser", "RIPSER_PATCHED"), ("redzed", "redzed", "REDZED_PATCHED")):
        for name in environ.get(f"{prefix}_VARIANTS", "").split():
            var = f"{prefix}_{name.upper().replace('-', '_')}"
            opts = {"binary": f"{var}_BIN"}
            if kind == "ripser":
                opts.update({"coeff_binary": f"{var}_COEFF_BIN", "input_env": f"{var}_INPUT"})
            else:
                opts["only_p"] = 2
            rows.append((f"{tool}-patched-{name}", kind, "vr", opts))
    return rows


TOOLS += fork_rows(os.environ)

REFERENCE = {"vr": "ripser.cpp", "cubical": "gudhi", "alpha": "gudhi", "cech": "gudhi", "dtm": "gudhi",
             "witness": "gudhi", "sparse": "ripser.cpp", "dowker": "gudhi"}
CHARACTERISTIC_ZERO = {name for name, _, _, opts in TOOLS if opts.get("char0")}
KERNEL_TOOLS = {name for name, _, _, opts in TOOLS if opts.get("kernel")}


def jvm_twin(name):
    """`tda4j-js-cocycles` -> `tda4j-cocycles`, `tda4j-js` -> `tda4j`; None for a tool that is not a JavaScript twin."""
    if name == "tda4j-js":
        return "tda4j"
    return "tda4j-" + name[len("tda4j-js-"):] if name.startswith("tda4j-js-") else None


def facade_twin(name):
    """`tda4j-js-cocycles` -> `tda4j-facade-cocycles`, `tda4j-js` -> `tda4j-facade`; None for a tool that is not a
    JavaScript twin."""
    if name == "tda4j-js":
        return "tda4j-facade"
    return "tda4j-facade-" + name[len("tda4j-js-"):] if name.startswith("tda4j-js-") else None


def verb_twin(name):
    """`tda4j-facade-cocycles` -> `tda4j-cocycles`, `tda4j-facade` -> `tda4j`; None for a tool that is not a facade row."""
    if name == "tda4j-facade":
        return "tda4j"
    return "tda4j-" + name[len("tda4j-facade-"):] if name.startswith("tda4j-facade-") else None


def node_heap_mb(spec):
    """`--max-old-space-size` in MB from a JVM-style heap size (`16g`, `512m`, `1024`)."""
    spec = str(spec).strip().lower()
    scale = {"k": 1 / 1024, "m": 1, "g": 1024, "t": 1024 * 1024}.get(spec[-1:], None)
    return int(float(spec[:-1] if scale else spec) * (scale or 1))


def jvm_flags(heap, extra="", fixed_heap=False):
    """The options of every JVM process of the benchmark, here and in sweep_cubical.py: one collector and one heap
    policy. A JVM's RSS follows the collector's policy, so the drivers must agree; they also report the heap pools' peak
    use.

    The default is the compact policy: the serial collector and a heap that follows the live data (grown and shrunk to
    leave 10-20% free) up to `heap`, so that RSS is close to what the computation needs. `fixed_heap` is the other one:
    `-Xmx` = `-Xms` with the parallel collector, where RSS is what the run allocated until the first collection (a
    16g heap never collects a 3 GB run); it is for multithreaded tools, whose garbage a serial collector would collect
    on one thread."""
    if fixed_heap:
        return [f"-Xmx{heap}", f"-Xms{heap}", "-XX:+UseParallelGC"] + extra.split()
    return [f"-Xmx{heap}", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=20"] + extra.split()


# ---------------------------------------------------------------------------------------------------------
# prepare
# ---------------------------------------------------------------------------------------------------------
def fetch(url, dest):
    if dest.exists() and dest.stat().st_size > 0:
        return
    print(f"  fetching {url}", flush=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    with urllib.request.urlopen(url, timeout=300) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f)
    tmp.rename(dest)


def blob(shape, rng):
    grids = np.meshgrid(*[np.arange(n) for n in shape], indexing="ij")
    r2 = sum(((g - (n - 1) / 2) / (n / 4)) ** 2 for g, n in zip(grids, shape))
    return np.exp(-r2 / 2) + 0.05 * rng.random(shape)


def jitter(points, rng, relative=1e-3):
    """Gaussian noise of `relative` times the bounding-box diagonal: far above the 1e-10 radius at which Helix calls
    points cospherical and far below the sampling distance, so cospherical and coplanar clusters are broken."""
    scale = relative * float(np.linalg.norm(points.max(axis=0) - points.min(axis=0)))
    return points + scale * rng.normal(size=points.shape)


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cyclooctane_points(data: Path):
    """data/cyclooctane.txt (6040 rows of 24 numbers) from JavaPlex's `pointsCycloOctane.mat`, checked against its SHA-256."""
    mat = data / "pointsCycloOctane.mat"
    fetch(f"{JAVAPLEX_TUTORIAL}/pointsCycloOctane.mat", mat)
    found = sha256_of(mat)
    if found != CYCLOOCTANE_SHA256:
        raise SystemExit(f"{mat}: SHA-256 {found}, expected {CYCLOOCTANE_SHA256}; delete it and look at what changed")
    try:
        import scipy.io
    except ImportError:
        raise SystemExit("reading the .mat file needs scipy: `bench/run.sh setup python` installs it")
    x = np.asarray(scipy.io.loadmat(str(mat))["pointsCycloOctane"], dtype=float)
    assert x.shape == (6040, 24), f"{mat}: expected 6040 points in R^24, got {x.shape}"
    np.savetxt(data / "cyclooctane.txt", x, fmt="%.17g")


def prepare_rare(data: Path):
    """The inputs of the rarer complexes, from their own seeded generator (every earlier file stays byte-identical)."""
    rng = np.random.default_rng(20261021)
    np.savetxt(data / "unif3d_80.txt", rng.random((80, 3)), fmt="%.17g")
    angle = rng.uniform(0, 2 * np.pi, 500)
    circle = np.c_[np.cos(angle), np.sin(angle)] + rng.normal(0, 0.05, (500, 2))
    np.savetxt(data / "circle_outliers_600.txt", np.r_[circle, rng.uniform(-2, 2, (100, 2))], fmt="%.17g")
    for rows, cols in [(300, 100), (60, 200)]:
        a, b = rng.random((rows, 3)), rng.random((cols, 3))
        np.savetxt(data / f"relation_{rows}x{cols}.txt", np.linalg.norm(a[:, None] - b[None], axis=2), fmt="%.17g")


def prepare(data: Path):
    data.mkdir(parents=True, exist_ok=True)
    for f in ["sphere_3_192_points.dat", "o3_1024.txt", "o3_4096.txt", "clifford_torus_50000.points.txt"]:
        fetch(f"{RIPSER_BENCH}/{f}", data / f)
    fetch(f"{ROADMAP}/roadmap_datasets_point_cloud/random_point_cloud_50_16_.txt", data / "random_point_cloud_50_16_.txt")
    fetch(f"{ROADMAP}/roadmap_datasets_point_cloud/dragon_vrip.ply.txt_2000_.txt", data / "dragon_2000.txt")
    fetch(f"{ROADMAP}/roadmap_datasets_distmat/fractal_9_5_2_random_edge_list.txt_0.19795_distmat.txt",
          data / "fractal-r.txt")

    cyclooctane_points(data)

    sphere = np.loadtxt(data / "sphere_3_192_points.dat")
    np.savetxt(data / "sphere3_48.txt", sphere[:48], fmt="%.17g")
    np.savetxt(data / "sphere3_96.txt", sphere[:96], fmt="%.17g")

    # The fractal-r matrix is not symmetric (2,135 of 130,816 pairs differ by up to 1e-5). ripser.cpp reads its
    # lower triangle; give every tool that same symmetric matrix.
    d = np.loadtxt(data / "fractal-r.txt")
    low = np.tril(d, -1)
    np.savetxt(data / "fractal-r.sym.txt", low + low.T, fmt="%.17g")

    rng = np.random.default_rng(20261004)
    for n in [512, 1024, 2048]:
        np.save(data / f"random2d_{n}.npy", rng.random((n, n)))
        np.save(data / f"blob2d_{n}.npy", blob((n, n), rng))
    for n in [32, 64, 128]:
        np.save(data / f"random3d_{n}.npy", rng.random((n, n, n)))
    np.save(data / "blob3d_64.npy", blob((64, 64, 64), rng))
    for n in [1000, 10000]:
        np.savetxt(data / f"unif2d_{n}.txt", rng.random((n, 2)), fmt="%.17g")
    for n in [1000, 5000]:
        np.savetxt(data / f"unif3d_{n}.txt", rng.random((n, 3)), fmt="%.17g")

    # Added after the sets above, from their own generator, so the earlier files stay byte-identical.
    rng = np.random.default_rng(20261018)
    np.savetxt(data / "unif5d_500.txt", rng.random((500, 5)), fmt="%.17g")
    np.savetxt(data / "unif10d_1000.txt", rng.uniform(-1, 1, (1000, 10)), fmt="%.17g")  # the DQP paper's example
    # The two degenerate alpha inputs, moved into general position: the same file for every tool.
    np.savetxt(data / "sphere_3_192.gp.txt", jitter(np.loadtxt(data / "sphere_3_192_points.dat"), rng), fmt="%.17g")
    np.savetxt(data / "dragon_2000.gp.txt", jitter(np.loadtxt(data / "dragon_2000.txt"), rng), fmt="%.17g")
    prepare_rare(data)
    # The tie-heavy `experiment` cases: integer coordinates and unit distances, no random numbers.
    np.savetxt(data / "lattice32.txt", [(i, j) for i in range(32) for j in range(32)], fmt="%d")
    np.savetxt(data / "equilateral60.txt", 1 - np.eye(60), fmt="%d")
    with open(data / "MANIFEST.json", "w") as f:
        json.dump({p.name: p.stat().st_size for p in sorted(data.iterdir()) if p.is_file()}, f, indent=1)
    print(f"data ready in {data}")


# ---------------------------------------------------------------------------------------------------------
# running one process
# ---------------------------------------------------------------------------------------------------------
class Proc(NamedTuple):
    """One process: `status` is ok | timeout | unsupported | limit | oom | error(code); `reason` the stderr line that
    explains a status other than ok; `rss_src` is `proc` (VmHWM sampled while it ran) or `rusage` (ru_maxrss, which
    includes the harness's own RSS at spawn time: an upper bound, for a process too short to be sampled)."""
    status: str
    wall: float
    rss_mb: float
    text: str
    reason: str = ""
    rss_src: str = "proc"


# What a tool prints when it hits a limit of its own. Ripser packs the coefficient into the same 64-bit field as the
# simplex index (num_coefficient_bits = 8 in every USE_COEFFICIENTS build, whatever the prime), which leaves a simplex
# index of at most 2^55 - 1; a larger one is a std::overflow_error that nothing catches (SIGABRT, exit -6).
FAILURES = [
    ("limit", re.compile(r"larger than maximum index")),
    ("oom", re.compile(r"bad_alloc|MemoryError|OutOfMemoryError|heap out of memory|Cannot allocate memory")),
]


def classify(code, err_text):
    """(status, reason) of a process that exited with `code` after printing `err_text` to stderr."""
    lines = [l.strip() for l in err_text.splitlines() if l.strip()]
    if code == 0:
        return "ok", ""
    for status, pattern in FAILURES:
        hit = next((l for l in lines if pattern.search(l)), None)
        if hit:
            return status, hit[:300]
    reason = lines[-1][:300] if lines else ""
    if code == 3:
        return "unsupported", reason
    if code == -9 and not reason:
        reason = "killed by SIGKILL, not by the harness: probably the kernel's out-of-memory killer"
    return f"error({code})", reason


def vm_hwm_mb(pid):
    """The kernel's peak-RSS high-water mark of process `pid` (VmHWM), or None where /proc has none: elsewhere than
    Linux, or a zombie."""
    try:
        with open(f"/proc/{pid}/status") as f:
            for line in f:
                if line.startswith("VmHWM:"):
                    return int(line.split()[1]) / 1024
    except (OSError, ValueError):
        pass
    return None


def tree_hwm_mb(pid):
    """VmHWM summed over the process and all its descendants: the memory of a job of several processes (MPI ranks).
    The ranks' peaks need not coincide, so this bounds the total from above."""
    total, todo = 0.0, [pid]
    while todo:
        current = todo.pop()
        total += vm_hwm_mb(current) or 0.0
        try:
            for task in os.listdir(f"/proc/{current}/task"):
                with open(f"/proc/{current}/task/{task}/children") as f:
                    todo += [int(c) for c in f.read().split()]
        except OSError:
            pass
    return total or None


def run_proc(cmd, timeout, log_prefix, address_space_mb=None, tree=False):
    """Runs cmd in its own session (killed as a group at `timeout`); returns a `Proc`. `address_space_mb` caps the
    process's virtual memory (RLIMIT_AS), so a runaway C++ allocation ends in `std::bad_alloc` (status `oom`) and not in
    the kernel's out-of-memory killer; not for a JVM or Node, which reserve far more address space than they use."""
    out_path, err_path = Path(str(log_prefix) + ".out"), Path(str(log_prefix) + ".err")
    limit = None
    if address_space_mb:
        import resource
        cap = int(address_space_mb) * 1024 * 1024
        limit = lambda: resource.setrlimit(resource.RLIMIT_AS, (cap, cap))
    with open(out_path, "w") as out, open(err_path, "w") as err:
        start = time.perf_counter()
        # Popen returns once the child has exec'd, so /proc/<pid>/status describes the new program, not the harness.
        proc = subprocess.Popen(cmd, stdout=out, stderr=err, start_new_session=True, preexec_fn=limit)
        peak = 0.0
        status, rusage, timed_out = None, None, False
        while True:
            hwm = tree_hwm_mb(proc.pid) if tree else vm_hwm_mb(proc.pid)
            if hwm:
                peak = max(peak, hwm)
            pid, st, ru = os.wait4(proc.pid, os.WNOHANG)
            if pid != 0:
                status, rusage = st, ru
                break
            if time.perf_counter() - start > timeout:
                os.killpg(proc.pid, signal.SIGKILL)
                _, status, rusage = os.wait4(proc.pid, 0)
                timed_out = True
                break
            time.sleep(0.01)
        wall = time.perf_counter() - start
    proc.returncode = os.waitstatus_to_exitcode(status)  # reaped by wait4: Popen must not warn about a running child
    rss, src = (peak, "proc") if peak > 0 else (rusage.ru_maxrss / 1024, "rusage")
    if timed_out:
        return Proc("timeout", wall, rss, "", f"killed after {timeout:g} s", src)
    code = os.waitstatus_to_exitcode(status)
    err_text = err_path.read_text(errors="replace")[-65536:]
    kind, reason = classify(code, err_text)
    return Proc(kind, wall, rss, out_path.read_text(), reason, src)


def last_json(text):
    for line in reversed(text.splitlines()):
        line = line.strip()
        if line.startswith("{"):
            try:
                return json.loads(line)
            except json.JSONDecodeError:
                pass
    return None


# Tools that are run as a binary, once per trial, and print or write their result for the harness to read.
BINARY_KINDS = ("ripser", "redzed", "dipha", "phat")


def parse_binary_output(kind, proc, bars_path, case, matrix=None):
    """Writes the bars of a finished binary tool to `bars_path` (`dim<TAB>birth<TAB>death`); returns the count per degree.
    `matrix` is the boundary matrix PHAT reduced."""
    if kind == "ripser":
        return parse_ripser_output(proc.text, bars_path)
    if kind == "redzed":
        return parse_redzed_output(proc.text, bars_path)
    if kind == "dipha":
        return dipha_io.diagram_to_bars(Path(bars_path).with_suffix(".diagram"), bars_path, case.dim)
    if kind == "phat":
        return phat_io.pairs_to_bars(Path(bars_path).with_suffix(".pairs"), matrix, bars_path, case.dim)
    raise ValueError(kind)


def parse_ripser_output(text, out_path):
    """ripser.cpp prints `persistence intervals in dim k:` then ` [b,d)` / ` [b, )` lines."""
    dim, rows = None, []
    for line in text.splitlines():
        if line.startswith("persistence intervals in dim"):
            dim = int(line.split()[-1].rstrip(":"))
        elif line.strip().startswith("[") and dim is not None:
            b, d = line.strip()[1:-1].split(",")
            rows.append((dim, float(b), math.inf if d.strip() == "" else float(d)))
    return write_bar_rows(rows, out_path)


def parse_redzed_output(text, out_path):
    """RedZeD prints one `H<k> <count> <essential> <checksum>` line per degree, then with `--barcode` a `BAR <k> <birth>
    <death>` line per bar (`inf` for an essential class). The H lines are not read."""
    rows = []
    for line in text.splitlines():
        if line.startswith("BAR "):
            _, k, b, d = line.split()
            rows.append((int(k), float(b), float(d)))
    return write_bar_rows(rows, out_path)


def write_bar_rows(rows, out_path):
    """Writes (degree, birth, death) rows as `dim<TAB>birth<TAB>death` lines; returns the number of bars per degree."""
    with open(out_path, "w") as f:
        for k, b, d in rows:
            f.write(f"{k}\t{b!r}\t{'inf' if math.isinf(d) else repr(d)}\n")
    counts = {}
    for k, _, _ in rows:
        counts[str(k)] = counts.get(str(k), 0) + 1
    return counts


# ---------------------------------------------------------------------------------------------------------
# commands per tool kind
# ---------------------------------------------------------------------------------------------------------
def available(kind, opts, python):
    env = os.environ
    if kind == "tda4j":
        return bool(env.get("TDA4J_CP")) and Path(env["TDA4J_CP"]).exists()
    if kind == "tda4j-js":
        return bool(env.get("TDA4J_JS")) and Path(env["TDA4J_JS"]).exists() and shutil.which(env.get("NODE", "node")) is not None
    if kind == "ripser":
        return bool(env.get(opts.get("binary", "RIPSER_BIN")))
    if kind == "redzed":
        return bool(env.get(opts.get("binary", "REDZED_BIN")))
    if kind == "julia":
        return bool(env.get("JULIA")) and bool(env.get(JULIA_TOOLS[opts.get("julia_tool", "ripserer")][0]))
    if kind == "phat":
        return bool(env.get("PHAT_BIN")) and bool(env.get("MAKE_PHAT_BIN"))
    if kind == "dipha":
        return bool(env.get("DIPHA_BIN")) and (not opts.get("ranks") or shutil.which(env.get("MPIEXEC", "mpiexec")) is not None)
    if kind == "javaplex":
        return bool(env.get("JAVAPLEX_JAR")) and bool(env.get("JAVAPLEX_BUILD"))
    if kind == "py":
        mod = {"ripser.py": "ripser", "giotto-ph": "gph", "gudhi": "gudhi", "cripser": "cripser",
               "dionysus": "dionysus", "oat": "oat_python", "flashcubical": "flash_cubical"}.get(opts["pytool"])
        if mod is None:  # dowker-nerves: a clone, not an installed package
            return bool(env.get("DOWKER_HOMOLOGY_PATH")) and Path(env["DOWKER_HOMOLOGY_PATH"]).exists()
        r = subprocess.run([python, "-c", f"import {mod}"], capture_output=True)
        return r.returncode == 0
    return False


def command(kind, name, opts, case, data, p, threshold, warmup, trials, out, args):
    task, fname, fmt, dim = case.task, case.file, case.format, case.dim
    common = [f"task={task}", f"input={data / fname}", f"dim={dim}", f"p={p}", f"warmup={warmup}",
              f"trials={trials}", f"out={out}"]
    if fmt in ("points", "distance"):
        common.append(f"format={fmt}")
    if threshold is not None:
        common.append(f"threshold={threshold!r}")
    common += case_extra_args(case, data)
    if kind == "tda4j":
        cp = Path(os.environ["TDA4J_CP"]).read_text().strip()
        threads = [] if "threads" not in opts else [os.cpu_count() if opts["threads"] == "ALL" else int(opts["threads"])]
        # The parallel experiment's sorts run on the common fork-join pool: give it the same number of threads.
        pool = [f"-Djava.util.concurrent.ForkJoinPool.common.parallelism={t}" for t in threads]
        # The library uses every processor by default (Engine.Auto, the Cech/DTM/alpha builders). The primary tables are
        # single-threaded, as ripser.cpp and GUDHI are, so a row runs on the main thread unless it is a multithreaded one.
        sequential = [] if opts.get("multithreaded") else ["sequential=true"]
        return (["java"] + jvm_flags(args.jvm_heap, args.jvm_opts, getattr(args, "jvm_fixed_heap", False)) + pool +
                ["-cp", cp, "org.appliedtopology.tda4j.PaperBenchmarkDriver",
                 f"engine={opts['engine']}", f"reps={opts['reps']}"] +
                ([f"backend={opts['backend']}"] if "backend" in opts else []) +
                [f"threads={t}" for t in threads] + sequential +
                [f"{k}={opts[k]}" for k in ("collapse", "wvariant", "dual", "nu", "ties", "order", "read") if k in opts] +
                (["facade=true"] if opts.get("facade") else []) + common)
    if kind == "tda4j-js":
        heap = args.node_heap or args.jvm_heap
        return ([os.environ.get("NODE", "node"), f"--max-old-space-size={node_heap_mb(heap)}"] + args.node_opts.split() +
                [str(HERE / "workers" / "tda4j_js_worker.mjs"), f"engine={opts['engine']}", f"reps={opts['reps']}"] +
                ([f"backend={opts['backend']}"] if "backend" in opts else []) + common)
    if kind == "py":
        extra = [f"tool={opts['pytool']}"]
        if "variant" in opts:
            extra.append(f"variant={opts['variant']}")
            if opts["variant"] == "dual":
                extra.append("dual=true")
        if "threads" in opts:
            extra.append(f"threads={os.cpu_count() if opts['threads'] == 'ALL' else opts['threads']}")
        return [args.python, str(HERE / "workers" / "py_worker.py")] + extra + common
    if kind == "julia":
        project_variable, worker = JULIA_TOOLS[opts.get("julia_tool", "ripserer")]
        return ([os.environ["JULIA"], f"--project={os.environ[project_variable]}",
                 str(HERE / "workers" / worker), f"variant={opts['variant']}"] + common)
    if kind == "javaplex":
        cp = os.environ["JAVAPLEX_JAR"] + os.pathsep + os.environ["JAVAPLEX_BUILD"]
        return (["java"] + jvm_flags(args.jvm_heap, args.jvm_opts, getattr(args, "jvm_fixed_heap", False)) +
                ["-cp", cp, "JavaPlexWorker",
                f"divisions={args.javaplex_divisions}"] + common)
    if kind == "dipha":
        if threshold is None:
            raise ValueError("dipha needs a threshold: its input is the sparse distance matrix under it")
        source = data / "dipha" / f"{case.name}.t{threshold!r}.dipha"
        dipha_io.prepare_input(lambda: np.loadtxt(data / fname, ndmin=2), fmt, threshold, source)
        cmd = [os.environ["DIPHA_BIN"], "--dual", "--upper_dim", str(dim + 1), str(source), str(Path(out).with_suffix(".diagram"))]
        if opts.get("ranks"):
            ranks = os.cpu_count() if opts["ranks"] == "ALL" else int(opts["ranks"])
            cmd = [os.environ.get("MPIEXEC", "mpiexec"), "-n", str(ranks)] + mpiexec_flags() + cmd
        return cmd
    if kind == "phat":
        matrix = phat_matrix(case, data, threshold, fmt, fname, dim)
        cmd = [os.environ["PHAT_BIN"], "--binary"] + (["--dualize"] if opts.get("dualize") else [])
        return cmd + [str(matrix), str(Path(out).with_suffix(".pairs"))]
    if kind == "redzed":
        source = redzed_io.prepare_input(lambda: np.loadtxt(data / fname, ndmin=2), fmt, data / "redzed" / f"{case.name}.lower")
        cmd = [os.environ[opts.get("binary", "REDZED_BIN")], str(source), str(dim), "--lower", "--barcode"]
        if threshold is not None:
            cmd += ["--threshold", repr(threshold)]
        return cmd
    if kind == "ripser":
        binary = (os.environ[opts.get("binary", "RIPSER_BIN")] if p == 2
                  else os.environ.get(opts.get("coeff_binary", "RIPSER_COEFF_BIN"), ""))
        if not binary:
            return None
        if os.environ.get(opts.get("input_env", "")) == "binary":
            # a code that reads only the binary lower triangle (ripser-forest): the file RedZeD gets, made once and not timed
            source = redzed_io.prepare_input(lambda: np.loadtxt(data / fname, ndmin=2), fmt, data / "redzed" / f"{case.name}.lower")
            cmd = [binary, str(source), "--dim", str(dim), "--format", "binary"]
        else:
            cmd = [binary, str(data / fname), "--dim", str(dim),
                   "--format", "point-cloud" if fmt == "points" else "distance"]
        if threshold is not None:
            cmd += ["--threshold", repr(threshold)]
        if p != 2:
            cmd += ["--modulus", str(p)]
        return cmd
    raise ValueError(kind)


def maxmin_landmarks(points, count):
    """Indices of `count` landmarks by maxmin (farthest-point) selection starting at point 0: the same list for every tool."""
    x = np.asarray(points, dtype=float)
    chosen = [0]
    nearest = np.linalg.norm(x - x[0], axis=1)
    while len(chosen) < min(count, len(x)):
        nxt = int(np.argmax(nearest))
        chosen.append(nxt)
        nearest = np.minimum(nearest, np.linalg.norm(x - x[nxt], axis=1))
    return chosen


def case_extra_args(case, data):
    """The key=value arguments a case adds for every tool: its `params`, and for a witness case the landmark file (made
    on first use, beside the data, so that all tools read the same landmarks)."""
    args = [f"{k}={v}" for k, v in case.params]
    if case.task == "witness":
        count = int(dict(case.params)["L"])
        path = data / "landmarks" / f"{case.name}.txt"
        if not path.exists():
            path.parent.mkdir(parents=True, exist_ok=True)
            idx = maxmin_landmarks(np.loadtxt(data / case.file, ndmin=2), count)
            path.write_text("".join(f"{i}\n" for i in idx))
        args.append(f"landmarks={path}")
    return args


def phat_matrix(case, data, threshold, fmt, fname, dim):
    """The filtered boundary matrix of a case for PHAT, made by make_phat from DIPHA's input unless it is there already
    (untimed: the complex is built beforehand). Its path."""
    if threshold is None:
        raise ValueError("phat needs a threshold: its input is the complex under it")
    source = data / "dipha" / f"{case.name}.t{threshold!r}.dipha"
    dipha_io.prepare_input(lambda: np.loadtxt(data / fname, ndmin=2), fmt, threshold, source)
    matrix = data / "phat" / f"{case.name}.t{threshold!r}.phat"
    if not (matrix.exists() and Path(f"{matrix}.dims").exists()):
        matrix.parent.mkdir(parents=True, exist_ok=True)
        for stale in (matrix, Path(f"{matrix}.values"), Path(f"{matrix}.dims")):
            stale.unlink(missing_ok=True)
        subprocess.run([os.environ["MAKE_PHAT_BIN"], str(dim + 1), str(source), str(matrix)], check=True)
    return matrix


# The Julia tools: the environment variable holding the project each needs, and the worker script.
JULIA_TOOLS = {"ripserer": ("RIPSERER_PROJECT", "ripserer_worker.jl"), "eirene": ("EIRENE_PROJECT", "eirene_worker.jl"),
               "dowker_yoon": ("DOWKER_YOON_PROJECT", "dowker_yoon_worker.jl")}


def mpiexec_flags():
    """Options for mpiexec: MPIEXEC_FLAGS when set, else for Open MPI the two a benchmark needs (a rank per hardware
    thread is more ranks than slots, and a container runs as root); other MPIs get none."""
    if "MPIEXEC_FLAGS" in os.environ:
        return os.environ["MPIEXEC_FLAGS"].split()
    try:
        version = subprocess.run([os.environ.get("MPIEXEC", "mpiexec"), "--version"], capture_output=True, text=True).stdout
    except OSError:
        return []
    if "Open MPI" not in version and "OpenRTE" not in version:  # `mpiexec --version` says OpenRTE for Open MPI 4
        return []
    return ["--oversubscribe"] + (["--allow-run-as-root"] if os.geteuid() == 0 else [])


def pairwise_distances(x, rows=None):
    """Euclidean distances from the points `rows` (default: all) to all points of `x`."""
    g = x @ x.T if rows is None else x[rows] @ x.T
    sq = np.einsum("ij,ij->i", x, x)
    sq_rows = sq if rows is None else sq[rows]
    return np.sqrt(np.maximum(sq_rows[:, None] + sq[None, :] - 2 * g, 0))


def alpha_radius(points, k, sample=200, seed=0):
    """A radius at which a point has about k neighbours within 2r (the statistic that decides between the dual-QP and a
    triangulation, `AlphaShapes.prefersDQP`): half the median distance from a sample of points to their k-th nearest
    neighbour. The scale of the data is not known when a case is written; its density is what the cost depends on."""
    x = np.asarray(points, dtype=float)
    rng = np.random.default_rng(seed)
    rows = rng.choice(len(x), size=min(sample, len(x)), replace=False)
    d = np.partition(pairwise_distances(x, rows), k, axis=1)[:, k]  # column 0 of the sorted row is the point itself
    return float(f"{np.median(d) / 2:.6g}")


def case_threshold(case, data):
    """The largest filtration value every tool gets: the case's own, a radius from its neighbour count, or for
    Vietoris-Rips without one the enclosing radius (ripser.cpp's default); None for no limit."""
    if case.threshold is not None:
        return case.threshold
    if case.radius_k:
        return alpha_radius(np.loadtxt(data / case.file, ndmin=2), case.radius_k)
    if case.task not in ("vr", "sparse"):
        return None
    if case.format == "distance":
        d = np.loadtxt(data / case.file)
    else:
        d = pairwise_distances(np.loadtxt(data / case.file))
    return float(np.min(np.max(d, axis=1)))


def tool_selected(name, spec):
    """Whether a tool name is in `spec`, comma-separated names or `fnmatch` patterns (`tda4j*`); `!pattern` leaves
    tools out. An empty `spec`, or one of exclusions only, selects every tool the exclusions do not name."""
    items = [t.strip() for t in str(spec or "").split(",") if t.strip()]
    include = [t for t in items if not t.startswith("!")]
    if any(fnmatch.fnmatchcase(name, t[1:]) for t in items if t.startswith("!")):
        return False
    return not include or any(fnmatch.fnmatchcase(name, t) for t in include)


def experiment_wanted(name, spec):
    """Whether `spec` (`--tools`'s notation) names the tool `name` itself: an `experiment` row is run only then, never
    by a pattern."""
    return name in {t.strip() for t in str(spec or "").split(",") if t.strip() and not t.startswith("!")}


def cases_wanted(spec):
    """The cases `--cases` selects (names and patterns, as for tools); an `experiment` case only by its own name."""
    return [c for c in CASES if tool_selected(c.name, spec) and (not c.experiment or experiment_wanted(c.name, spec))]


def default_alpha_radius(case, data):
    """The radius an alpha case without its own gets for every tool that takes one: the enclosing radius, as for
    Vietoris-Rips. TDA4j's alpha complex stops there by default and GUDHI's does not, and the barcode no longer changes
    after it, so without this the two would not do the same work. None for a case with its own radius, for another
    task, and for a tool that takes no radius (`no_radius`, which the caller handles)."""
    if case.task != "alpha" or case.threshold is not None or case.radius_k:
        return None
    return float(np.min(np.max(pairwise_distances(np.loadtxt(data / case.file, ndmin=2)), axis=1)))


def ambient_dimension(case, data):
    """The number of coordinates of a point file's first row; 0 for any other input."""
    if case.format != "points":
        return 0
    with open(data / case.file) as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#"):
                return len([x for x in re.split(r"[,\s]+", line) if x])
    return 0


def explicit_too_large(kind, opts, cells, cap):
    """Why a tool that writes out the whole boundary or coboundary matrix (the phat rows, `explicit` rows) is not run on
    a complex of `cells` cells (bench/cells-reference.csv; None or "" when the case has no count), or None."""
    if (kind == "phat" or opts.get("explicit")) and cells and int(cells) > cap:
        return f"the explicit boundary matrix would have {int(cells):,} cells (above --explicit-max-cells {cap:,.0f})"
    return None


def pinned(cmd, args):
    """`cmd` confined by taskset to the logical CPUs 0 .. n - 1 when `args.pin_cpus` is n (the thread sweep), else as is."""
    n = getattr(args, "pin_cpus", 0)
    return ["taskset", "-c", f"0-{n - 1}"] + cmd if n and cmd else cmd


def skip_reason(opts, case, ambient, threshold, p=None):
    """Why a tool is not run on a case at all (recorded as `unsupported`), or None."""
    if opts.get("only_p") and p is not None and p != opts["only_p"]:
        return f"Z/{opts['only_p']} coefficients only"
    if opts.get("max_dim") is not None and case.dim > opts["max_dim"]:
        return f"degrees up to {opts['max_dim']} only"
    if opts.get("max_ambient") and ambient > opts["max_ambient"]:
        return f"ambient dimension {ambient} is above the backend's limit of {opts['max_ambient']}"
    if opts.get("needs_radius") and threshold is None:
        return "run with a radius only: untruncated it builds every pair of points (about 100 times slower than Helix)"
    if opts.get("no_radius") and case.task == "alpha" and threshold is not None:
        return "takes no radius: it needs the whole triangulation"
    v_case = dict(case.params).get("construction") == "V"
    if opts.get("v_only") and not v_case:
        return "takes the V-construction only (vertex values), and this case is a T-construction (top cells carry the values)"
    if opts.get("t_only") and v_case:
        return "takes the T-construction only (top cells carry the values), and this case is a V-construction"
    return None


# ---------------------------------------------------------------------------------------------------------
# agreement
# ---------------------------------------------------------------------------------------------------------
def read_bars(path):
    bars = {}
    if not Path(path).exists():
        return None
    with open(path) as f:
        for line in f:
            k, b, d = line.split("\t")
            bars.setdefault(int(k), []).append((float(b), math.inf if d.strip() == "inf" else float(d)))
    return bars


def agreement(a, b, max_dim, bottleneck=None, degrees=None):
    """(distance, note): the largest discrepancy over degrees 0..max_dim (or over `degrees`, for a tool that reports
    only some), as the bottleneck distance on finite bars
    and essential births matched in sorted order. A different number of essential bars in some degree is distance inf,
    and the note says which degree and how many. Distances below 1e-12 are 0 (the bottleneck routine returns
    denormals for equal diagrams). `bottleneck` defaults to GUDHI's."""
    if bottleneck is None:
        import gudhi
        bottleneck = gudhi.bottleneck_distance
    worst = 0.0
    for k in (range(max_dim + 1) if degrees is None else degrees):
        fa = [(x, y) for x, y in a.get(k, []) if math.isfinite(y) and y > x]
        fb = [(x, y) for x, y in b.get(k, []) if math.isfinite(y) and y > x]
        worst = max(worst, bottleneck(np.array(fa).reshape(-1, 2), np.array(fb).reshape(-1, 2)))
        ea = sorted(x for x, y in a.get(k, []) if math.isinf(y))
        eb = sorted(x for x, y in b.get(k, []) if math.isinf(y))
        if len(ea) != len(eb):
            return math.inf, f"H{k} has {len(ea)} essential bars against the reference's {len(eb)}"
        if ea:
            worst = max(worst, max(abs(x - y) for x, y in zip(ea, eb)))
    return (0.0 if worst < 1e-12 else worst), ""


def tolerance(threshold, tool, divisions):
    """The distance below which two barcodes agree. ripser.cpp computes in float32; JavaPlex snaps filtration values
    to a grid of threshold / divisions."""
    scale = float(threshold) if threshold not in ("", "None", None) else 1.0
    tol = 1e-5 * max(1.0, scale)
    if tool == "javaplex" and threshold not in ("", "None", None):
        tol = max(tol, float(threshold) / float(divisions))
    return tol


def essential_counts(bars, max_dim):
    """Essential bars per degree 0..max_dim: the Betti numbers, in that field, of a complex cut at its threshold."""
    return tuple(sum(1 for b, d in bars.get(k, []) if math.isinf(d)) for k in range(max_dim + 1))


def significant_counts(bars, tol):
    """Bars per degree that are essential or longer than `tol`: what two tools can be compared on. A tool that keeps
    the near-zero bars (length below the agreement tolerance) would otherwise look as if it disagreed."""
    counts = {}
    for k, ivs in bars.items():
        n = sum(1 for b, d in ivs if math.isinf(d) or d - b > tol)
        if n:
            counts[str(k)] = n
    return counts


# ---------------------------------------------------------------------------------------------------------
# run
# ---------------------------------------------------------------------------------------------------------
RUNS_COLUMNS = ["case", "task", "p", "tool", "mode", "status", "wall_s", "times_s", "median_s", "maxrss_mb", "bars",
                "threshold", "multithreaded", "info", "reason", "rss_src", "heap_peak_mb", "old_peak_mb", "terms_read"]


def resume_state(runs_csv):
    """What a resumed run keeps of an interrupted one's runs.csv: the (case, p, tool) groups that finished, which it
    skips, and the timeouts and out-of-memory runs among them, which still stop the later fields and the slower
    variants. A group is finished once it has a warm row or a cold row that did not end ok (a failure, a timeout or
    `unsupported` has no warm row); one that stopped after its cold row is dropped from the file and rerun, and so is a
    `missing` one (a tool that was not installed, or whose classpath did not exist, when the earlier run began). Returns
    (done, timed_out, gave_up), the last two as `run` keeps them."""
    with open(runs_csv, newline="") as f:
        rows = list(csv.DictReader(f))
    groups = {}
    for r in rows:
        groups.setdefault((r["case"], r["p"], r["tool"]), []).append(r)
    done, timed_out, gave_up = set(), {}, {}
    for key, rs in groups.items():
        modes = {r["mode"]: r for r in rs}
        cold = modes.get("cold") or modes.get("-")
        if cold is not None and cold["status"] == "missing" and "warm" not in modes:
            continue  # a fact about the machine at that time, not a result: the tool may be installed now, so it runs again
        if "warm" in modes or (cold is not None and cold["status"] != "ok"):
            done.add(key)
            if cold is not None and cold["status"] in ("timeout", "oom") and not cold["reason"].startswith("not run"):
                case, p, tool = key
                gave_up.setdefault((case, tool), cold["status"])
                if cold["status"] == "timeout":
                    timed_out.setdefault((case, tool), int(p))
    if len(done) < len(groups):
        with open(runs_csv, "w", newline="") as f:
            w = csv.DictWriter(f, fieldnames=RUNS_COLUMNS, extrasaction="ignore", restval="")
            w.writeheader()
            w.writerows(r for key, rs in groups.items() if key in done for r in rs)
    return done, timed_out, gave_up


def run(args):
    data = Path(args.data)
    out = Path(args.out)
    (out / "bars").mkdir(parents=True, exist_ok=True)
    (out / "logs").mkdir(parents=True, exist_ok=True)
    write_env(out, args)
    cases = cases_wanted(args.cases)
    tasks = set(args.tasks.split(",")) if args.tasks else None
    fields = [int(p) for p in args.fields.split(",")]
    runs_csv = out / "runs.csv"
    new = not runs_csv.exists()
    done, timed_out, gave_up = set(), {}, {}  # done: (case, p, tool) groups a resumed run keeps
    if getattr(args, "resume", False) and not new:
        done, timed_out, gave_up = resume_state(runs_csv)
    cells = cells_reference()
    # timed_out: (case, tool) -> the first field at which it timed out; gave_up: (case, tool) -> "timeout" or "oom"
    with open(runs_csv, "a", newline="") as f:
        w = csv.DictWriter(f, fieldnames=RUNS_COLUMNS)
        if new:
            w.writeheader()
        for case in cases:
            if tasks and case.task not in tasks:
                continue
            threshold = case_threshold(case, data)
            shared_radius = default_alpha_radius(case, data)
            ambient = ambient_dimension(case, data)
            for p in fields:
                for name, kind, ttask, opts in TOOLS:
                    if ttask != case.task or not tool_selected(name, args.tools):
                        continue
                    if opts.get("experiment") and not experiment_wanted(name, args.tools):
                        continue  # an experiment row is run only by its own name in --tools, never by a pattern
                    if (case.name, str(p), name) in done:
                        continue
                    opts = dict(opts)
                    opts.setdefault("pytool", name)

                    def not_run(status, reason, mode="cold"):
                        w.writerow({"case": case.name, "task": case.task, "p": p, "tool": name, "mode": mode,
                                    "status": status, "threshold": threshold, "reason": reason})
                        f.flush()
                        print(f"[{datetime.datetime.now():%H:%M:%S}] {case.name}__p{p}__{name}: {status} ({reason})",
                              flush=True)

                    if not available(kind, opts, args.python):
                        w.writerow({"case": case.name, "task": case.task, "p": p, "tool": name, "mode": "-",
                                    "status": "missing", "threshold": threshold})
                        f.flush()
                        continue
                    why = skip_reason(opts, case, ambient, threshold, p)
                    if why:
                        not_run("unsupported", why)
                        continue
                    too_large = explicit_too_large(kind, opts, cells.get(case.name),
                                                   getattr(args, "explicit_max_cells", 1e8))
                    if too_large:
                        not_run("unsupported", too_large)
                        continue
                    earlier = timed_out.get((case.name, name))
                    if earlier is not None and not args.rerun_timeouts:
                        # The time of a computation does not depend on the field (p = 17 over p = 2 was 0.9 to 1.2 for
                        # every tool of the first run), and a timeout costs --timeout seconds.
                        not_run("timeout", f"not run: the same computation timed out at p={earlier}")
                        continue
                    faster = opts.get("slower_than")
                    if faster and (case.name, faster) in gave_up and not args.rerun_timeouts:
                        outcome = gave_up[(case.name, faster)]
                        not_run(outcome, f"not run: {faster}, the faster variant, "
                                         f"{'timed out' if outcome == 'timeout' else 'ran out of memory'} on this case")
                        continue
                    # A tool that takes no radius (the whole triangulation) is given none; the others the case's own
                    # radius, or the enclosing radius of an alpha case that has none.
                    given = threshold if threshold is not None else (None if opts.get("no_radius") else shared_radius)
                    status = run_one(w, f, data, out, case, p, given, name, kind, opts, args)
                    if status == "timeout":
                        timed_out.setdefault((case.name, name), p)
                    if status in ("timeout", "oom"):
                        gave_up.setdefault((case.name, name), status)


def run_one(w, f, data, out, case, p, threshold, name, kind, opts, args):
    """Runs one (case, field, tool): cold, then warm. Returns "timeout" if a run timed out, else the last status."""
    cname, task = case.name, case.task
    tag = f"{cname}__p{p}__{name}"
    bars_path = out / "bars" / f"{tag}.tsv"
    mt = bool(opts.get("multithreaded"))
    print(f"[{datetime.datetime.now():%H:%M:%S}] {tag}", flush=True)

    def record(mode, proc, info="", times=None, bars=None, wall=None, rss=None, j=None):
        med = statistics.median(times) if times else ""
        wall = proc.wall if wall is None else wall
        rss = proc.rss_mb if rss is None else rss
        j = j or {}
        w.writerow({"case": cname, "task": task, "p": p, "tool": name, "mode": mode, "status": proc.status,
                    "wall_s": f"{wall:.4f}", "times_s": json.dumps(times) if times else "",
                    "median_s": med if med == "" else f"{med:.6f}", "maxrss_mb": f"{rss:.1f}",
                    "bars": json.dumps(bars) if bars else "", "threshold": threshold, "multithreaded": mt,
                    "info": info, "reason": proc.reason, "rss_src": proc.rss_src,
                    "heap_peak_mb": j.get("heap_peak_mb", ""), "old_peak_mb": j.get("old_peak_mb", ""),
                    "terms_read": j.get("terms_read", "") if opts.get("read") else ""})
        f.flush()
        print(f"    {mode:4s} {proc.status:10s} wall={wall:.2f}s median={med if med == '' else f'{med:.3f}s'} "
              f"rss={rss:.0f}MB {info} {proc.reason}".rstrip(), flush=True)

    if kind in BINARY_KINDS:
        cmd = pinned(command(kind, name, opts, case, data, p, threshold, 0, 1, bars_path, args), args)
        if cmd is None:
            record("cold", Proc("missing", 0, 0, "", "no coefficient build for p != 2"))
            return "missing"
        walls, rss_max, counts, last = [], 0.0, None, None
        for t in range(max(1, args.trials)):
            if walls and walls[0] > args.warm_cap:
                break  # one long run is enough; see --warm-cap
            for result in (".diagram", ".pairs"):
                Path(bars_path).with_suffix(result).unlink(missing_ok=True)  # DIPHA does not overwrite cleanly
            last = run_proc(cmd, args.timeout, out / "logs" / f"{tag}__{t}", tree=bool(opts.get("ranks")))
            rss_max = max(rss_max, last.rss_mb)
            if last.status != "ok":
                record("cold", last)
                return last.status
            if t == 0:
                try:
                    counts = parse_binary_output(kind, last, bars_path, case, cmd[-2] if kind == "phat" else None)
                except (OSError, ValueError) as e:
                    record("cold", Proc("error(output)", last.wall, last.rss_mb, "", f"cannot read the result: {e}"))
                    return "error(output)"
                record("cold", last, times=[last.wall], bars=counts)
            walls.append(last.wall)
        record("warm", last, "median of cold runs", walls, counts, wall=sum(walls), rss=rss_max)
        return "ok"

    cmd = pinned(command(kind, name, opts, case, data, p, threshold, 0, 1, bars_path, args), args)
    cold = run_proc(cmd, args.timeout, out / "logs" / f"{tag}__cold")
    j = last_json(cold.text) if cold.status == "ok" else None
    record("cold", cold, times=j["times_s"] if j else None, bars=j["bars"] if j else None, j=j)
    if cold.status != "ok" or args.trials <= 0:
        return cold.status
    if j and j["times_s"] and j["times_s"][0] > args.warm_cap:
        # Warm-up is irrelevant at this scale, and warmup+trials repetitions could cost hours: reuse the cold run.
        record("warm", cold, f"cold computation > {args.warm_cap:g}s: warm = cold", j["times_s"], j["bars"], j=j)
        return "ok"
    cmd = pinned(command(kind, name, opts, case, data, p, threshold, args.warmup, args.trials, bars_path, args), args)
    warm = run_proc(cmd, args.timeout * (args.warmup + args.trials), out / "logs" / f"{tag}__warm")
    j = last_json(warm.text) if warm.status == "ok" else None
    record("warm", warm, times=j["times_s"] if j else None, bars=j["bars"] if j else None, j=j)
    return warm.status


def js_package_version():
    """The version in the npm package's package.json (the package TDA4J_JS points into), or ''."""
    main = os.environ.get("TDA4J_JS")
    manifest = Path(main).parent / "package.json" if main else None
    return json.load(open(manifest)).get("version", "") if manifest and manifest.exists() else ""


def classes_directory():
    """TDA4j's compiled classes: the first entry of the classpath file TDA4J_CP names, or None."""
    cp = os.environ.get("TDA4J_CP")
    try:
        first = Path(cp).read_text().strip().split(os.pathsep)[0] if cp else ""
    except OSError:
        return None
    return Path(first) if first else None


def git_output(repo, *args):
    """`git -C repo args` as stripped text, or None where git fails."""
    try:
        r = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True, timeout=60)
    except Exception:
        return None
    return r.stdout.strip() if r.returncode == 0 else None


def checkout_of(classes, default_repo=HERE.parent):
    """The checkout TDA4j's classes were built in (the directory above their `target`), else `default_repo`."""
    return next((p.parent for p in (classes.resolve() if classes else Path()).parents if p.name == "target"),
                default_repo)


def js_revision(note, repo):
    """Which TDA4j the npm package behind the `tda4j-js*` rows was built from. `note` is the file `run.sh setup
    tda4j-js` leaves next to `tda4j-js.path`: the HEAD it built from on the first line, then the tracked files that
    differed from it. `tda4j_js_stale` says whether a file of `src/main` differs now (working tree included) from that
    HEAD, so the package is older than the sources; None where git cannot say. {} where there is no note."""
    try:
        lines = Path(note).read_text().split("\n") if note else []
    except OSError:
        return {}
    lines = [l.strip() for l in lines if l.strip()]
    if not lines:
        return {}
    changed = git_output(repo, "diff", "--name-only", lines[0], "--", "src/main")
    return {"tda4j_js_git": lines[0], "tda4j_js_dirty": lines[1:],
            "tda4j_js_stale": None if changed is None else bool(changed)}


def revision(classes, default_repo=HERE.parent):
    """Which TDA4j a run measured. The checkout is the one the classes were built in (the directory above their
    `target`), else `default_repo`, the harness's own. `tda4j_git` is its HEAD; `tda4j_dirty` the tracked files that
    differ from it (untracked ones are not named); `tda4j_classes_stale` whether a JVM source is newer than the newest
    class, which a checkout made after `setup` leaves true (None when there are no classes to compare)."""
    git = git_output
    repo = checkout_of(classes, default_repo)
    stale = None
    if classes is not None and classes.is_dir():
        built = max((Path(d, f).stat().st_mtime for d, _, fs in os.walk(classes) for f in fs), default=None)
        sources = (git(repo, "ls-files", "--", "src/main/scala", "src/main/scalajvm") or "").splitlines()
        edited = max((Path(repo, s).stat().st_mtime for s in sources if Path(repo, s).exists()), default=None)
        stale = None if built is None or edited is None else edited > built
    return {"tda4j_git": git(repo, "rev-parse", "HEAD") or "unavailable",
            "tda4j_dirty": (git(repo, "diff", "--name-only", "HEAD") or "").splitlines(),
            "tda4j_classes_stale": stale}


def revision_text(env):
    """The line the summaries carry: the commit, and what keeps it from being the whole story. Empty where the run
    recorded no commit."""
    head = env.get("tda4j_git") or ""
    if not re.fullmatch(r"[0-9a-f]{7,40}", head):
        return ""
    text = f"TDA4j `{head[:12]}`"
    dirty = env.get("tda4j_dirty") or []
    if dirty:
        named = ", ".join(dirty[:5]) + (", ..." if len(dirty) > 5 else "")
        text += f" with {len(dirty)} changed file{'' if len(dirty) == 1 else 's'} ({named})"
    if env.get("tda4j_classes_stale"):
        text += "; the classes the JVM rows ran are older than the sources"
    text += "."
    js = env.get("tda4j_js_git") or ""
    if re.fullmatch(r"[0-9a-f]{7,40}", js):
        dirty = env.get("tda4j_js_dirty") or []
        if js != head or dirty or env.get("tda4j_js_stale"):
            text += f" The tda4j-js rows ran the npm package built from `{js[:12]}`"
            if dirty:
                text += f" with {len(dirty)} changed file{'' if len(dirty) == 1 else 's'} ({', '.join(dirty[:5])}" + (
                    ", ...)" if len(dirty) > 5 else ")")
            if env.get("tda4j_js_stale"):
                text += "; src/main has changed since"
            text += "."
    return text


def read_env(out):
    """The run's env.json, or {} where it is missing or unreadable."""
    try:
        with open(Path(out) / "env.json") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def write_env(out, args):
    def cmd_out(cmd):
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=60)
            return (r.stdout + r.stderr).strip()
        except Exception as e:
            return f"unavailable: {e}"
    cpu = ""
    if Path("/proc/cpuinfo").exists():
        cpu = next((l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")), "")
    env = {
        "date": datetime.datetime.now().isoformat(),
        "host": platform.node(), "platform": platform.platform(), "cpu": cpu, "cores": os.cpu_count(),
        "mem_total": next((l.split(":")[1].strip() for l in open("/proc/meminfo")), "") if Path("/proc/meminfo").exists() else "",
        "java": cmd_out(["java", "-version"]),
        "node": cmd_out([os.environ.get("NODE", "node"), "--version"]),
        "tda4j_js_package": js_package_version(),
        "python_packages": cmd_out([args.python, "-m", "pip", "freeze"]),
        "julia": cmd_out([os.environ["JULIA"], "--version"]) if os.environ.get("JULIA") else "",
        "ripser_git": cmd_out(["git", "-C", str(Path(os.environ.get("RIPSER_BIN", ".")).parent), "rev-parse", "HEAD"]),
        "redzed_git": cmd_out(["git", "-C", str(Path(os.environ.get("REDZED_BIN", ".")).parent), "rev-parse", "HEAD"]),
        # the forked builds (README, "Forked builds"): the commit each was built from, "" where there is none
        "ripser_patched_git": cmd_out(["git", "-C", os.environ["RIPSER_PATCHED_DIR"], "rev-parse", "HEAD"])
        if os.environ.get("RIPSER_PATCHED_DIR") else "",
        "redzed_patched_git": cmd_out(["git", "-C", os.environ["REDZED_PATCHED_DIR"], "rev-parse", "HEAD"])
        if os.environ.get("REDZED_PATCHED_DIR") else "",
        **revision(classes_directory()),
        **js_revision(os.environ.get("TDA4J_JS_GIT"), checkout_of(classes_directory())),
        "jvm_flags": jvm_flags(args.jvm_heap, args.jvm_opts, getattr(args, "jvm_fixed_heap", False)),
        "args": vars(args),
    }
    with open(out / "env.json", "w") as f:
        json.dump(env, f, indent=1, default=str)


# ---------------------------------------------------------------------------------------------------------
# summarize
# ---------------------------------------------------------------------------------------------------------
def geomean(values):
    return math.exp(sum(math.log(v) for v in values) / len(values))


def fmt_distance(dist):
    return "" if dist is None else ("0" if dist == 0 else f"{dist:.3g}")


def summarize(out: Path, bottleneck=None):
    with open(out / "runs.csv") as f:
        rows = list(csv.DictReader(f))
    cases = {c.name: c for c in CASES}
    try:
        with open(out / "env.json") as f:
            divisions = json.load(f)["args"]["javaplex_divisions"]
    except Exception:
        divisions = 1000
    by = {}
    for r in rows:
        by.setdefault((r["case"], r["p"], r["tool"]), {})[r["mode"]] = r
    summary = []
    cells = cells_reference()
    for (cname, p, tool), modes in sorted(by.items()):
        cold, warm = modes.get("cold", {}), modes.get("warm", {})
        first = cold or warm or next(iter(modes.values()))
        task = first["task"]
        ref = REFERENCE[task]
        mine = read_bars(out / "bars" / f"{cname}__p{p}__{tool}.tsv") if cold.get("status") == "ok" else None
        theirs = read_bars(out / "bars" / f"{cname}__p{p}__{ref}.tsv")
        dist, note = None, ""
        if mine is not None and theirs is not None:
            max_dim = cases[cname].dim if cname in cases else max(list(mine) + list(theirs) + [0])
            dist, note = agreement(mine, theirs, max_dim, bottleneck)
        thr = cold.get("threshold") or ""
        tol = tolerance(thr, tool, divisions)
        if tool in CHARACTERISTIC_ZERO and dist is not None and dist > tol:
            # Its barcode is over the rationals, the reference's over F_p: the two differ where there is p-torsion.
            note = f"{note + '; ' if note else ''}computed over the rationals, the reference over F_{p}"
        measured = [m for m in modes.values() if m.get("maxrss_mb")]
        heaps = [float(m["heap_peak_mb"]) for m in modes.values() if m.get("heap_peak_mb")]
        olds = [float(m["old_peak_mb"]) for m in modes.values() if m.get("old_peak_mb")]
        summary.append({
            "case": cname, "task": task, "p": p, "tool": tool, "cells": cells.get(cname, ""),
            "status": warm.get("status") or cold.get("status") or first["status"],
            "cold_s": cold.get("wall_s", ""), "warm_median_s": warm.get("median_s", ""),
            "maxrss_mb": max([float(m["maxrss_mb"]) for m in measured] or [0]),
            "bars": cold.get("bars", ""), "multithreaded": cold.get("multithreaded", ""),
            "vs_reference": fmt_distance(dist),
            "agrees": "" if dist is None else str(dist <= tol),
            "bars_sig": json.dumps(significant_counts(mine, tol)) if mine is not None else "",
            "reason": warm.get("reason") or cold.get("reason") or "",
            "note": note,
            "rss_src": "rusage" if any(m.get("rss_src") == "rusage" for m in measured) else ("proc" if measured else ""),
            "heap_peak_mb": f"{max(heaps):.0f}" if heaps else "",
            "old_peak_mb": f"{max(olds):.0f}" if olds else "",
            "degenerate": str(cname in cases and cases[cname].degenerate),
            "betti": ",".join(map(str, essential_counts(mine, cases[cname].dim))) if (mine is not None and cname in cases) else "",
        })
    if not summary:
        print(f"no runs in {out / 'runs.csv'}")
        return
    with open(out / "summary.csv", "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(summary[0].keys()))
        w.writeheader()
        w.writerows(summary)

    rev = revision_text(read_env(out))
    merged = merged_text(read_env(out))
    lines = ["# TDA4j cross-platform benchmark", "", f"Results: `{out}`. Environment: `env.json`." + (f" {rev}" if rev else ""), "",
             *merged,
             "Status: `ok`; `timeout`; `limit` (the tool's own index range); `oom`; `unsupported`; `error(code)`; "
             "`missing` (not installed). Peak MB is the kernel's peak RSS of the process (`≤` where it could only be "
             "read from `ru_maxrss`, an upper bound); heap MB is the JVM's peak use of its heap pools. "
             "† the point set is degenerate (not in general position), so the reference is not ground truth.", ""]
    kernels = sorted({s["tool"] for s in summary if s["tool"] in KERNEL_TOOLS and s["status"] != "missing"})
    if kernels:
        lines[-1:] = ["", f"{', '.join(kernels)} time the reduction of a boundary matrix built beforehand: the complex is not "
                      "timed, so these rows are never the baseline the other tools are measured against.", ""]
    zero = sorted({s["tool"] for s in summary if s["tool"] in CHARACTERISTIC_ZERO and s["status"] != "missing"})
    if zero:
        lines[-1:] = ["", f"{', '.join(zero)} compute over the rationals whatever the p of the row: a difference from the "
                      "reference (over F_p) can be p-torsion, and is noted under \"Agreement notes\".", ""]
    lines += ["| case | p | tool | status | cold s | warm s | peak MB | heap MB | bars (> tol) | Δ vs reference | agrees | cells |",
              "|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for s in summary:
        rss = f"{'≤' if s['rss_src'] == 'rusage' else ''}{s['maxrss_mb']:.0f}" if s["rss_src"] else ""
        agrees = s["agrees"] + ("†" if s["degenerate"] == "True" and s["agrees"] == "False" else "")
        size = f"{int(s['cells']):,}" if s["cells"] else ""
        lines.append(f"| {s['case']} | {s['p']} | {s['tool']} | {s['status']} | {s['cold_s']} | {s['warm_median_s']} | "
                     f"{rss} | {s['heap_peak_mb']} | {s['bars_sig'] or s['bars']} | {s['vs_reference']} | {agrees} | {size} |")

    failed = [s for s in summary if s["status"] not in ("ok", "missing")]
    if failed:
        lines += ["", "## Failures and limits", "", "| case | p | tool | status | reason |", "|---|---|---|---|---|"]
        lines += [f"| {s['case']} | {s['p']} | {s['tool']} | {s['status']} | {s['reason'].replace('|', '/')} |"
                  for s in failed]
    missing = sorted({s["tool"] for s in summary if s["status"] == "missing"})
    if missing:
        lines += ["", f"Not installed: {', '.join(missing)}."]
    noted = [s for s in summary if s["note"]]
    if noted:
        lines += ["", "## Agreement notes", ""]
        lines += [f"- {s['case']}, p={s['p']}, {s['tool']}: {s['note']}" for s in noted]

    # TDA4j's slowdown: its warm median against the reference (the fixed baseline) and against the fastest other
    # single-threaded tool (which changes from row to row). A row whose reference did not finish is marked † and
    # leaves both means: its "best other" is a different tool, and the row is not comparable with the others.
    lines += ["", "## TDA4j slowdown (warm median ÷ other tool's warm median; cold in parentheses)", "",
              "† the reference did not finish: the best other tool is a different, slower one, and the row is not "
              "counted in the means.", "",
              "| case | p | TDA4j variant | best other single-threaded | × best | × reference |", "|---|---|---|---|---|---|"]
    groups = {}
    for s in summary:
        groups.setdefault((s["case"], s["p"]), []).append(s)
    ratios_best, ratios_ref = {}, {}
    attempted, finished = {}, {}
    for (cname, p), ss in sorted(groups.items()):
        task = ss[0]["task"]
        for t in ss:
            if t["tool"].startswith("tda4j") and t["status"] != "missing":
                attempted.setdefault((task, t["tool"], p), set()).add(cname)
                if t["status"] == "ok":
                    finished.setdefault((task, t["tool"], p), set()).add(cname)
        ok = [s for s in ss if s["status"] == "ok" and s["warm_median_s"] not in ("", None)]
        others = [s for s in ok if not s["tool"].startswith("tda4j") and s["multithreaded"] != "True"
                  and s["tool"] not in KERNEL_TOOLS]
        if not others:
            continue
        best = min(others, key=lambda s: float(s["warm_median_s"]))
        ref = next((s for s in ok if s["tool"] == REFERENCE[task]), None)
        for t in [s for s in ok if s["tool"].startswith("tda4j")]:
            rb = float(t["warm_median_s"]) / float(best["warm_median_s"])
            rr = float(t["warm_median_s"]) / float(ref["warm_median_s"]) if ref else None
            cb = float(t["cold_s"]) / float(best["cold_s"]) if t["cold_s"] and best["cold_s"] else None
            if ref:
                ratios_best.setdefault((task, t["tool"], p), []).append(rb)
                ratios_ref.setdefault((task, t["tool"], p), []).append(rr)
            cold = f" ({cb:.2f})" if cb else ""
            lines.append(f"| {cname} | {p} | {t['tool']} | {best['tool']}{'' if ref else ' †'} | {rb:.2f}{cold} | "
                         f"{'' if rr is None else f'{rr:.2f}'} |")
    lines += ["", "Means per task, over the cases where the variant and the reference both finished "
              "(finished = the variant's own successes among the cases it ran):", ""]
    for key in sorted(ratios_ref):
        task, tool, p = key
        vals, best_vals = ratios_ref[key], ratios_best[key]
        ordered = sorted(vals)
        lines.append(f"- {task}, {tool}, p={p}: {geomean(vals):.2f}x the reference (median {statistics.median(ordered):.2f}, "
                     f"range {ordered[0]:.2f} to {ordered[-1]:.2f}) and {geomean(best_vals):.2f}x the best other tool, "
                     f"over {len(vals)} cases; finished {len(finished.get(key, ()))} of {len(attempted.get(key, ()))}")
    lines += js_against_jvm(summary)
    lines += facade_against_verb(summary)
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


def bar_counts(row):
    """The bars per degree a row reported (the `bars` column's JSON), or None for a tool that does not report them."""
    try:
        counts = json.loads(row.get("bars") or "")
    except ValueError:
        return None
    return counts if isinstance(counts, dict) else None


def counts_verdict(**rows):
    """`same` if every row given (label=summary row) that reported bars per degree reported the same, `differ: ...`
    naming each if not, empty if fewer than two did."""
    counts = {label: bar_counts(row) for label, row in rows.items() if row is not None}
    counts = {label: c for label, c in counts.items() if c is not None}
    if len(counts) < 2:
        return ""
    if len({json.dumps(c, sort_keys=True) for c in counts.values()}) == 1:
        return "same"
    return "differ: " + "; ".join(f"{label} {json.dumps(c, sort_keys=True)}" for label, c in counts.items())


def js_against_jvm(summary):
    """The Scala.js build beside the JVM build of the same variant: warm and cold time ratios (JS ÷ JVM) and memory,
    per case and as geometric means per task. Memory is compared two ways: RSS to RSS, and the JS RSS to the JVM's
    peak heap use (a JVM's RSS follows its collector). Where the JVM facade twin (`tda4j-facade...`, the same call the
    JS worker makes) also ran, its time ratios are there and the bar counts of the three are compared. Empty when no
    `tda4j-js*` tool ran against a twin."""
    index = {(s["case"], s["p"], s["tool"]): s for s in summary if s["status"] == "ok"}
    rows, warm_ratios, cold_ratios, facade_ratios = [], {}, {}, {}
    for (cname, p, tool), js in sorted(index.items()):
        jvm_name, facade_name = jvm_twin(tool), facade_twin(tool)
        jvm = index.get((cname, p, jvm_name)) if jvm_name else None
        facade = index.get((cname, p, facade_name)) if facade_name else None
        if jvm is None and facade is None:
            continue
        task = js["task"]

        def ratio(key, other):
            if other is None:
                return None
            a, b = js.get(key, ""), other.get(key, "")
            return float(a) / float(b) if a not in ("", None) and b not in ("", None) and float(b) > 0 else None

        warm, cold = ratio("warm_median_s", jvm), ratio("cold_s", jvm)
        facade_warm, facade_cold = ratio("warm_median_s", facade), ratio("cold_s", facade)
        mem = float(js["maxrss_mb"]) / float(jvm["maxrss_mb"]) if jvm and float(jvm["maxrss_mb"]) > 0 else None
        heap = float(js["maxrss_mb"]) / float(jvm["heap_peak_mb"]) if jvm and jvm.get("heap_peak_mb") else None
        if warm:
            warm_ratios.setdefault((task, tool, p), []).append(warm)
        if cold:
            cold_ratios.setdefault((task, tool, p), []).append(cold)
        if facade_warm:
            facade_ratios.setdefault((task, tool, p), []).append(facade_warm)
        fmt = lambda v: "" if v is None else f"{v:.2f}"
        verdict = counts_verdict(JS=js, verb=jvm, facade=facade)
        rows.append(f"| {cname} | {p} | {tool} | {jvm_name if jvm else ''} | {fmt(warm)} | {fmt(cold)} | {fmt(mem)} | "
                    f"{fmt(heap)} | {js['agrees']} | {facade_name if facade else ''} | {fmt(facade_warm)} | "
                    f"{fmt(facade_cold)} | {verdict} |")
    if not rows:
        return []
    lines = ["", "## Scala.js against the JVM (JS ÷ JVM; above 1, the JVM is faster)", "",
             "| case | p | JS tool | JVM twin | warm × | cold × | peak RSS × | RSS ÷ JVM heap peak | JS agrees with reference "
             "| JVM facade twin | warm × (facade) | cold × (facade) | bar counts |",
             "|---|---|---|---|---|---|---|---|---|---|---|---|---|"] + rows
    lines += ["", "Geometric means of the warm ratio (cold in parentheses):", ""]
    for key, vals in sorted(warm_ratios.items()):
        cold = cold_ratios.get(key, [])
        gc = f" ({geomean(cold):.2f})" if cold else ""
        lines.append(f"- {key[0]}, {key[1]}, p={key[2]}: {geomean(vals):.2f}x{gc} over {len(vals)} cases")
    if facade_ratios:
        lines += ["", "Against the JVM facade (the same call as the JS worker's, no verb), geometric means of the warm ratio:", ""]
        for key, vals in sorted(facade_ratios.items()):
            lines.append(f"- {key[0]}, {key[1]}, p={key[2]}: {geomean(vals):.2f}x over {len(vals)} cases")
    return lines


def facade_against_verb(summary):
    """The JVM facade run (`tda4j-facade...`) beside the verb run of the same variant (`tda4j...`): what the facade
    adds to the work (copying the input, reading every bar out, the options parsed), warm and cold, with the bar counts
    compared. Empty when no facade row ran against a verb row."""
    index = {(s["case"], s["p"], s["tool"]): s for s in summary if s["status"] == "ok"}
    rows, warm_ratios = [], {}
    for (cname, p, tool), facade in sorted(index.items()):
        verb_name = verb_twin(tool)
        verb = index.get((cname, p, verb_name)) if verb_name else None
        if verb is None:
            continue

        def ratio(key):
            a, b = facade.get(key, ""), verb.get(key, "")
            return float(a) / float(b) if a not in ("", None) and b not in ("", None) and float(b) > 0 else None

        warm, cold = ratio("warm_median_s"), ratio("cold_s")
        if warm:
            warm_ratios.setdefault((facade["task"], tool, p), []).append(warm)
        fmt = lambda v: "" if v is None else f"{v:.2f}"
        rows.append(f"| {cname} | {p} | {tool} | {verb_name} | {fmt(warm)} | {fmt(cold)} | "
                    f"{counts_verdict(facade=facade, verb=verb)} |")
    if not rows:
        return []
    lines = ["", "## The JVM facade against the verb (facade ÷ verb; above 1, the verb is faster)", "",
             "| case | p | facade tool | verb tool | warm × | cold × | bar counts |", "|---|---|---|---|---|---|---|"] + rows
    lines += ["", "Geometric means of the warm ratio:", ""]
    for key, vals in sorted(warm_ratios.items()):
        lines.append(f"- {key[0]}, {key[1]}, p={key[2]}: {geomean(vals):.2f}x over {len(vals)} cases")
    return lines


# ---------------------------------------------------------------------------------------------------------
# merge, anchors
# ---------------------------------------------------------------------------------------------------------
def parse_source(spec):
    """`DIR` or `DIR:tools` -> (Path, the tools part or ""). The tools part is `--tools`'s notation: names or
    patterns, `!pattern` to leave tools out."""
    head, sep, tail = str(spec).rpartition(":")
    if sep and head and "/" not in tail:
        return Path(head), tail
    return Path(spec), ""


def read_runs(directory):
    with open(Path(directory) / "runs.csv", newline="") as f:
        return list(csv.DictReader(f))


def merge(out, sources, drop=""):
    """Combines results directories into one that `summarize` reads. `sources` is a list of `DIR` or `DIR:tool,tool`
    (only those tools of it, in `--tools`'s notation: `DIR:!tda4j*` is every tool but TDA4j's); for every
    (case, p, tool) the rows come from the LAST source that has it, with its bars and logs, so a rerun of some tools
    replaces their rows in an earlier run and leaves the rest. A source that only says a tool is `missing` there does
    not replace rows another run measured. `drop` is a `--tools` pattern of tools to leave out of the result. The
    merged `env.json` is that of the last source that ran a `tda4j` tool (its commit is the one the summary names), plus
    `merged_from`: each source's directory, date, host, TDA4j commit and the tools it supplied. Returns that list."""
    out = Path(out)
    if (out / "runs.csv").exists():
        raise SystemExit(f"{out} already holds a run: merge writes a new directory")
    chosen = {}  # (case, p, tool) -> (index of the source, its rows)
    parsed = [parse_source(spec) for spec in sources]
    for i, (src, tools) in enumerate(parsed):
        by = {}
        for r in read_runs(src):
            if tool_selected(r["tool"], tools) and not (drop and tool_selected(r["tool"], drop)):
                by.setdefault((r["case"], r["p"], r["tool"]), []).append(r)
        for key, rows in by.items():
            if key in chosen and all(r["status"] == "missing" for r in rows):
                continue
            chosen[key] = (i, rows)
    (out / "bars").mkdir(parents=True, exist_ok=True)
    (out / "logs").mkdir(parents=True, exist_ok=True)
    with open(out / "runs.csv", "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=RUNS_COLUMNS, extrasaction="ignore", restval="")
        w.writeheader()
        for i in range(len(parsed)):
            for key, (j, rows) in chosen.items():
                if j == i:
                    w.writerows(rows)
    origin = []
    for i, (src, _) in enumerate(parsed):
        env = read_env(src)
        tools = sorted({key[2] for key, (j, _) in chosen.items() if j == i})
        origin.append({"dir": str(src), "date": env.get("date", ""), "host": env.get("host", ""),
                       "tda4j_git": env.get("tda4j_git", ""), "tda4j_js_git": env.get("tda4j_js_git", ""),
                       "tools": tools, "keys": sum(1 for j, _ in chosen.values() if j == i)})
        wanted = {f"{c}__p{p}__{t}" for (c, p, t), (j, _) in chosen.items() if j == i}
        for sub in ("bars", "logs"):
            if not (Path(src) / sub).is_dir():
                continue
            for entry in os.scandir(Path(src) / sub):
                # bars/<tag>.tsv (or .diagram, .pairs), logs/<tag>__<cold|warm|n>.out (or .err)
                stem = entry.name.rsplit(".", 1)[0]
                stem = stem if sub == "bars" else stem.rsplit("__", 1)[0]
                if stem in wanted:
                    shutil.copy2(entry.path, out / sub / entry.name)
    last = max((i for i, o in enumerate(origin) if any(t.startswith("tda4j") for t in o["tools"])),
               default=len(parsed) - 1)
    env = {**read_env(parsed[last][0]), "merged_from": origin}
    with open(out / "env.json", "w") as f:
        json.dump(env, f, indent=1, default=str)
    return origin


def merged_text(env):
    """The lines a merged run's summary adds: where each part came from, and a warning where the hosts differ."""
    origin = [o for o in env.get("merged_from") or [] if o.get("keys")]
    if not origin:
        return []
    lines = ["Merged from:", ""]
    for o in origin:
        commit = f", TDA4j `{o['tda4j_git'][:12]}`" if re.fullmatch(r"[0-9a-f]{7,40}", o.get("tda4j_git") or "") else ""
        lines.append(f"- `{o['dir']}` ({o.get('date', '')[:10]}, {o.get('host', '')}{commit}): "
                     f"{', '.join(o['tools'])}")
    hosts = {o.get("host") for o in origin if o.get("host")}
    if len(hosts) > 1:
        lines += ["", f"The parts ran on different machines ({', '.join(sorted(hosts))}): times of one part are "
                      "not comparable with another's unless the anchor rows agree."]
    return lines + [""]


def anchors(new, old, tools=None, tolerance=0.2):
    """The rows two runs have in common (status ok in both), with the time of each: the warm median, else the cold
    wall time. A tool of the `old` run that was rerun in `new` (the anchors, `final_run.sh`) tells whether the two ran
    at the same speed: the old run's other rows can then stand beside the new run's. Returns (rows, verdict): rows
    are (case, p, tool, old s, new s, new ÷ old, within tolerance); the verdict is "ok" (all within `tolerance`,
    a fraction), "drift" (one is not) or "none" (no common row)."""
    def times(directory):
        by = {}
        for r in read_runs(directory):
            if r["status"] == "ok" and r["mode"] in ("cold", "warm"):
                value = r["median_s"] if r["mode"] == "warm" and r["median_s"] else r["wall_s"]
                by.setdefault((r["case"], r["p"], r["tool"]), {})[r["mode"]] = float(value) if value else None
        return {k: v.get("warm") or v.get("cold") for k, v in by.items()}

    a, b = times(old), times(new)
    rows = []
    for key in sorted(set(a) & set(b)):
        if (tools and key[2] not in tools) or not a[key] or not b[key]:
            continue
        ratio = b[key] / a[key]
        rows.append((*key, a[key], b[key], ratio, 1 / (1 + tolerance) <= ratio <= 1 + tolerance))
    verdict = "none" if not rows else ("ok" if all(r[-1] for r in rows) else "drift")
    return rows, verdict


def check(out, tools="", allow=("unsupported", "missing"), agreement_tasks=("vr", "cubical", "alpha")):
    """The rows of a summarized run that should not be there: a selected tool (`--tools` notation) whose status is
    neither `ok` nor in `allow`, and, for the tasks whose reference is ground truth (`agreement_tasks`: the sparse,
    witness, DTM and Cech tasks compare with a different complex), one that disagrees with the reference outside a
    degenerate case. Returns [(case, p, tool, what)]; empty when the run is as it should be."""
    with open(Path(out) / "summary.csv", newline="") as f:
        rows = list(csv.DictReader(f))
    problems = []
    for r in rows:
        if not tool_selected(r["tool"], tools):
            continue
        if r["status"] not in ("ok", *allow):
            problems.append((r["case"], r["p"], r["tool"], f"{r['status']} {r['reason']}".strip()))
        elif r["status"] == "ok" and r["task"] in agreement_tasks and r["agrees"] == "False" \
                and r["degenerate"] != "True":
            problems.append((r["case"], r["p"], r["tool"], f"barcode differs from the reference ({r['vs_reference']}) "
                                                          f"{r['note']}".strip()))
    return problems


def pip_constraints(env):
    """The `name==version` lines of the run's `pip freeze` (env.json's `python_packages`): a constraints file that
    installs the versions that run measured. Editable and URL installs, which a constraints file cannot name, are left
    out."""
    return [l.strip() for l in (env.get("python_packages") or "").splitlines()
            if re.fullmatch(r"[A-Za-z0-9._-]+==[A-Za-z0-9._+!-]+", l.strip())]


def anchors_text(rows, verdict, tolerance):
    lines = ["| case | p | tool | old s | new s | new ÷ old | within |", "|---|---|---|---|---|---|---|"]
    lines += [f"| {c} | {p} | {t} | {o:.3f} | {n:.3f} | {r:.2f} | {'yes' if ok else 'NO'} |"
              for c, p, t, o, n, r, ok in rows]
    verdict_text = {"ok": f"All {len(rows)} anchor rows are within {tolerance:.0%} of the earlier run: its rows "
                          "for the other tools stand beside the new run's.",
                    "drift": f"At least one anchor row differs by more than {tolerance:.0%} from the earlier run: "
                             "the machine is not the one that measured it (or is busy); do not merge the two without "
                             "saying so.",
                    "none": "No row is common to both runs: nothing anchors the two."}[verdict]
    return lines + ["", verdict_text]


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p1 = sub.add_parser("prepare")
    p1.add_argument("--data", required=True)
    p2 = sub.add_parser("run")
    p2.add_argument("--data", required=True)
    p2.add_argument("--out", required=True)
    p2.add_argument("--cases", default="",
                    help="comma-separated case names or patterns (`*_v`; `!*_v` leaves cases out) (default: all)")
    p2.add_argument("--tasks", default="", help="comma-separated: vr,cubical,alpha (default: all)")
    p2.add_argument("--tools", default="",
                    help="comma-separated tool names or patterns (`tda4j*`; `!tda4j-js*` leaves tools out); default: "
                         "all available. An `experiment` row is run only when its own name is here")
    p2.add_argument("--resume", action="store_true",
                    help="continue an interrupted run in --out: groups already finished there are skipped (a group "
                         "that stopped after its cold row is run again)")
    p2.add_argument("--fields", default="2", help="comma-separated primes, e.g. 2,17")
    p2.add_argument("--warmup", type=int, default=2)
    p2.add_argument("--trials", type=int, default=5)
    p2.add_argument("--timeout", type=float, default=1800, help="seconds per computation")
    p2.add_argument("--warm-cap", type=float, default=60,
                    help="if one cold computation takes longer (s), skip the warm repetitions and reuse it")
    p2.add_argument("--jvm-heap", default="16g")
    p2.add_argument("--jvm-opts", default="", help="more JVM options, after the heap and collector options")
    p2.add_argument("--jvm-fixed-heap", action="store_true",
                    help="-Xmx = -Xms with the parallel collector instead of the default serial collector with a heap "
                         "that follows the live data (RSS then shows what a run allocated, not what it needs)")
    p2.add_argument("--rerun-timeouts", action="store_true",
                    help="rerun a computation at every field even after it timed out at an earlier one")
    p2.add_argument("--node-heap", default="",
                    help="--max-old-space-size for the tda4j-js tools, in the JVM's notation (default: --jvm-heap)")
    p2.add_argument("--node-opts", default="", help="more options for node, e.g. --stack-size=4000")
    p2.add_argument("--javaplex-divisions", type=int, default=1000)
    p2.add_argument("--explicit-max-cells", type=float, default=1e8,
                    help="the largest complex (cells, from bench/cells-reference.csv) that is written out as a boundary "
                         "matrix for the phat rows")
    p2.add_argument("--python", default=sys.executable)
    p3 = sub.add_parser("summarize")
    p3.add_argument("out")
    p4 = sub.add_parser("merge", help="one results directory from several: the last source with a row wins")
    p4.add_argument("out", help="the new directory")
    p4.add_argument("sources", nargs="+", metavar="DIR[:tools]",
                    help="results directories, earliest first; DIR:tool,tool takes only those tools of it "
                         "(DIR:!tda4j* all but those)")
    p4.add_argument("--drop", default="", help="comma-separated tools or patterns to leave out of the result")
    p7 = sub.add_parser("check", help="rows of a summarized run that failed or disagree; exit status 1 if there are any")
    p7.add_argument("out", metavar="DIR")
    p7.add_argument("--tools", default="", help="only these tools (names, patterns; default: all)")
    p7.add_argument("--allow", default="unsupported,missing",
                    help="statuses that are not problems (add timeout,oom,limit for a run that expects them)")
    p6 = sub.add_parser("constraints", help="a pip constraints file (stdout) from a run's env.json")
    p6.add_argument("out", metavar="DIR")
    p5 = sub.add_parser("anchors", help="do the rows two runs share agree in time? exit status 1: they do not, 2: no "
                                         "row is common to both")
    p5.add_argument("new")
    p5.add_argument("old")
    p5.add_argument("--tools", default="", help="comma-separated tools (default: every row the two share)")
    p5.add_argument("--tolerance", type=float, default=0.2, help="the largest fraction two times may differ by")
    args = ap.parse_args()
    if args.cmd == "prepare":
        prepare(Path(args.data))
    elif args.cmd == "run":
        run(args)
        summarize(Path(args.out))
    elif args.cmd == "merge":
        for o in merge(args.out, args.sources, args.drop):
            print(f"{o['dir']}: {o['keys']} (case, p, tool) groups: {', '.join(o['tools'])}")
        summarize(Path(args.out))
    elif args.cmd == "check":
        if not (Path(args.out) / "summary.csv").exists():
            sys.exit(f"no summary.csv in {args.out}: the run wrote no rows, or did not finish")
        problems = check(args.out, args.tools, tuple(t for t in args.allow.split(",") if t))
        for case, p, tool, what in problems:
            print(f"{case} p={p} {tool}: {what}")
        print(f"{len(problems)} problem rows in {args.out}")
        sys.exit(1 if problems else 0)
    elif args.cmd == "constraints":
        print("\n".join(pip_constraints(read_env(args.out))))
    elif args.cmd == "anchors":
        rows, verdict = anchors(Path(args.new), Path(args.old), {t for t in args.tools.split(",") if t},
                                args.tolerance)
        text = "\n".join(anchors_text(rows, verdict, args.tolerance))
        print(text)
        (Path(args.new) / "anchors.md").write_text(text + "\n")
        sys.exit({"ok": 0, "drift": 1}.get(verdict, 2))
    else:
        summarize(Path(args.out))


if __name__ == "__main__":
    main()
