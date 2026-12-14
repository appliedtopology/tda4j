package org.appliedtopology.tda4j

import org.specs2.main.Arguments
import org.specs2.mutable

/** Times `Engine.Velocech` against the Cech stream under the cohomology engine and against `AlphaShapes` (the same
  * barcode for points) on Gaussian clouds, spheres or flat tori (`-Dfamily=gauss|sphere|torus`), one engine per call,
  * the best of `trials`. The engine `auto` is the verb's own choice for the request. A timing table, not a check: only
  * an exception or a different number of bars longer than `1e-9` from the Cech stream is a failure (AlphaShapes is
  * timed, not compared, since it can report extra bars a few `1e-9` long and more on near-cospherical clouds).
  *
  * {{{
  * sbt -DrunBenchmarks=true -Dsizes=300,1000 -Ddims=3,8 -Dtrials=3 "tda4j/testOnly *VelocechBenchmarkSpec"
  * }}}
  *
  * The Cech stream lists every triangle, so it runs only up to `-DcechLimit` points (default 400), and `AlphaShapes`
  * builds the whole triangulation, so it runs only up to `-DalphaDim` dimensions (default 5). One engine per JVM is
  * what the numbers in `WORKLOG-velocech.md` used; here the engines share one, so run a single engine per `sbt` call
  * (`-Dengines=velocech`) for a figure to quote.
  */
class VelocechBenchmarkSpec(args: Arguments) extends mutable.Specification:
  if !args.commandLine.boolOr("runBenchmarks", false) then skipAll

  private def list(name: String, default: String): Seq[Int] =
    sys.props.getOrElse(name, default).split(',').toSeq.map(_.trim.toInt)

  "Velocech benchmark" >> {
    val sizes = list("sizes", "200,400")
    val dims = list("dims", "3,8")
    val trials = sys.props.getOrElse("trials", "3").toInt
    val cechLimit = sys.props.getOrElse("cechLimit", "400").toInt
    val alphaDim = sys.props.getOrElse("alphaDim", "5").toInt
    val engines = sys.props.getOrElse("engines", "velocech,cech,alpha").split(',').toSeq.map(_.trim)
    val family = sys.props.getOrElse("family", "gauss")
    // The top degree computed: 1, or 2 (`-DmaxDimension=2`).
    val degree = sys.props.getOrElse("maxDimension", "1").toInt

    // `n` points in R^dim: Gaussian, on the unit sphere, or on a flat torus (dim / 2 circles of radius 1, which need an
    // even dim) with noise of 0.02 so that no four of them are on a sphere.
    def cloud(n: Int, dim: Int): Array[Array[Double]] =
      val rng = new scala.util.Random(n * 31L + dim)
      family match
        case "sphere" =>
          Array.fill(n) {
            val v = Array.fill(dim)(rng.nextGaussian())
            val norm = math.sqrt(v.map(x => x * x).sum)
            v.map(_ / norm)
          }
        case "torus" =>
          require(dim % 2 == 0, "family=torus needs an even dimension")
          Array.fill(n) {
            val angles = Array.fill(dim / 2)(rng.nextDouble() * 2 * math.Pi)
            Array.tabulate(dim)(k =>
              (if k % 2 == 0 then math.cos(angles(k / 2)) else math.sin(angles(k / 2))) +
                0.02 * rng.nextGaussian()
            )
          }
        case _ => Array.fill(n)(Array.fill(dim)(rng.nextGaussian()))

    def run(engine: String, points: Array[Array[Double]]): PersistenceDiagram[?] = engine match
      case "velocech" =>
        Persistence(
          points,
          maxDimension = degree,
          complex = Cech,
          characteristic = 2,
          engine = Persistence.Engine.Velocech
        )
      case "auto" => Persistence(points, maxDimension = degree, complex = Cech, characteristic = 2)
      case "cech" =>
        Persistence(
          points,
          maxDimension = degree,
          complex = Cech,
          characteristic = 2,
          engine = Persistence.Engine.Cohomology
        )
      case "alpha" =>
        Persistence(
          points,
          maxDimension = degree,
          complex = AlphaShapes,
          characteristic = 2,
          maxFiltrationValue = Double.PositiveInfinity
        )

    def longBars(d: PersistenceDiagram[?]) = d.bars.count(b => b.death - b.birth > 1e-9)

    println(f"${"engine"}%-9s $family%-7s ${"n"}%6s ${"dim"}%4s ${"seconds"}%9s ${"bars"}%8s")
    for
      dim <- dims
      n <- sizes
      engine <- engines
      if (engine != "cech" || n <= cechLimit) && (engine != "alpha" || dim <= alphaDim)
    do
      val points = cloud(n, dim)
      val times = (1 to trials).map { _ =>
        val start = System.nanoTime()
        run(engine, points)
        (System.nanoTime() - start) / 1e9
      }
      println(f"$engine%-9s $family%-7s $n%6d $dim%4d ${times.min}%9.2f ${longBars(run(engine, points))}%8d")
    for dim <- dims; n <- sizes if n <= cechLimit && engines.contains("velocech") && engines.contains("cech") do
      val points = cloud(n, dim)
      longBars(run("velocech", points)) must beEqualTo(longBars(run("cech", points)))
    ok
  }
