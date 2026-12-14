# Velocech: how many uncrowded simplices are there (#377, 2026-12-13)

Question (Mikael, after the degree-2 option was put to him): would a degree-2 Veločech have a small matrix to reduce? The
Veločech paper (arXiv:2612.07128) expects the number of uncrowded simplices to be linear in n in fixed ambient dimension
(its Corollary B.2, for edges and triangles) and says crowded simplices get rare in high INTRINSIC dimension. This is the
count, not a timing.

## What was counted

A k-simplex is uncrowded when every vertex lies on its minimal enclosing ball (within 1e-9 relative) and no other point of
the cloud lies in the closed ball (1e-9 relative): the ball is the simplex's alone. Brute force over all vertex subsets with
`MinimumEnclosingBall`, a throwaway spec (not committed; about 40 lines, one `parallel()` stream over the first vertex).
Checks of the counter: in R^2 the uncrowded edges are the Gabriel graph (129 of 3,160 at n = 80, 300 of 12,720 at
n = 160, about 2 n as expected) and there is no uncrowded tetrahedron (four coplanar points always share a ball with a
smaller subset).

Generic clouds, one seed each (so a single sample of each cell): Gaussian in R^d, a torus in R^4 with noise 0.02, the
sphere S^4 in R^5 with noise 0.02.

| cloud | n | uncrowded edges / all | triangles / all | tetrahedra / all |
|---|---|---|---|---|
| Gaussian R^2 | 80 | 129 / 3,160 | 50 / 82,160 | 0 / 1.58M |
| Gaussian R^2 | 160 | 300 / 12,720 | 141 / 669,920 | 0 / 26.3M |
| Gaussian R^3 | 80 | 251 | 251 | 79 |
| Gaussian R^3 | 160 | 501 | 517 | 175 |
| Gaussian R^3 | 240 | 831 / 28,680 | 869 / 2.28M | 277 / 134.8M |
| Gaussian R^4 | 80 | 338 | 491 | 301 |
| Gaussian R^4 | 160 | 804 | 1,242 | 755 |
| Gaussian R^6 | 80 | 612 | 1,565 | 1,918 |
| Gaussian R^6 | 160 | 1,400 | 3,403 | 3,775 |
| Gaussian R^6 | 240 | 2,619 / 28,680 | 7,642 / 2.28M | 10,112 / 134.8M |
| noisy torus R^4 | 80 | 184 | 167 | 65 |
| noisy torus R^4 | 160 | 348 | 262 | 77 |
| noisy torus R^4 | 240 | 486 | 343 | 104 |
| noisy S^4 in R^5 | 80 | 444 | 860 | 688 |
| noisy S^4 in R^5 | 160 | 1,049 | 2,195 | 1,893 |

## Reading

- In R^2 to R^4 and on the torus the counts grow about linearly in n (R^3: 3.1, 3.2 and 1.0-1.15 per point for edges,
  triangles, tetrahedra, at n = 80..240). The torus, whose intrinsic dimension is 2, has the fewest.
- In R^6 they grow faster than linearly (triangles 19.6, 21, 31.8 per point; tetrahedra 24, 23.6, 42 per point at
  n = 80, 160, 240) and the tetrahedra outnumber the triangles and the edges. Uncrowded counts in high intrinsic dimension tend
  to a fraction of all simplices as n grows (9% of edges at n = 240 in R^6), so "linear" is a statement about n large against
  the dimension.
- The degree-2 matrix (uncrowded triangles x uncrowded tetrahedra) is at most 7.6k x 10k at n = 240 in R^6, against 2.3M x
  135M for the full Cech boundary matrix (0.3% and 0.0075%). Counts are not the obstacle for degree 2 at these sizes.

## What this does not say

- Columns that the reduction actually stores are fewer than the uncrowded ones (the bound skips some); not measured.
- Nothing about the cost of FINDING the uncrowded simplices without looking at every triple or quadruple. In degree 1 the
  witness scan over two sorted neighbour lists and the `Probe = 6` test do that; for tetrahedra the same needs three lists
  intersected up to a per-column bound, and no analogue of the spanning-tree bound for degree 2 is known to me. That is the
  experiment to run before building degree 2 (a prototype that lists uncrowded triangles and tetrahedra from neighbour lists,
  checked against this brute-force count at n = 80..240).
- A triangle can be uncrowded while one of its edges is crowded (a point in the edge's diametral ball but outside the
  triangle's ball, on the far side of the edge), so the uncrowded triangles cannot be found from the uncrowded edges alone;
  their crowded edges are expanded by the matching, as in degree 1.
- Seeds: one cloud per row; no seed-to-seed variation was measured, and no row is a mean.
- The remark about a crowded edge under an uncrowded triangle is geometry (the sagitta of the circumcircle's minor arc,
  R(1 - cos g), is smaller than the half-disc height R sin g for an acute angle g), not something the counts show.
