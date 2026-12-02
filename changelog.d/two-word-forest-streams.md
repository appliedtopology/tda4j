### Breaking

- `ParallelPackedCohomology.Owner` takes one more constructor parameter, `vBlocks` (default `null`), and the machinery
  class `CofacetStream` takes the block of the key it starts after. Both matter only to code that builds them by hand;
  the options and the barcodes are unchanged (#373).

### Changed

- `Engine.ParallelRipser` finds its columns by the maximal-facet forest and keeps its working columns as cofacet streams
  also when a simplex key needs two words: where the block of an edge and the combinatorial index do not fit one `Long`
  together, which is every run on 4,096 points from degree 3 up (the index still fits a `Long`; the block is carried
  beside it). Those runs used to list every simplex of a degree and to keep working columns as heaps of every entry. The
  bars, the cocycles and the reduction are the same. On a 64 x 64 lattice to degree 4, on one thread, a threshold of 3.1
  takes 0.45 s instead of 10.6 s and a threshold of 4.1 takes 1.1 s instead of 79 s (#373).
