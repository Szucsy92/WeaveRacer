# Trees: canopy and trunk geometry

## Placement
* Each species (oak, pine, ancient) has `SHAPES` (4) trunk bodies (`Geo.treeBody`) and one canopy (`Geo.treeCanopy`, near and far LOD), drawn as instances: one canopy instance per tree, placed at a fixed height scaled by the tree's own crown scale. The lobes are placed by `lobeMatrices(species)`, the single source of the canopy's shape.
* The look and sizes are as they were before 3 December.

## Forks inside the foliage are not built
* `treeBody(pruneForks = true)`: a fork whose four centre points are all deeper than 35 % of a lobe's surface radius (`FORK_HIDE_DEPTH`) inside some lobe is skipped. The crown is opaque, so it was never seen. The stem, the limbs and the shadow body are untouched.
* Safety margin: the canopy and the trunk are scaled differently per tree (up to ~20 % in height), hence 35 %. If a twig ever looks missing at the foliage's edge, raise `FORK_HIDE_DEPTH`; `pruneForks = false` gives the old body.
* The saving is small (forks are small) and was not measured here.

## Tried on 3 December and taken back
* Lifting/lowering the canopy onto its shape's stem top, and dropping stem rows and limbs inside the foliage: crowns sank into the neighbouring trunks, trunk tops looked cut flat, limbs had notches. If tried again: change one thing at a time, never lower a crown (only lift it), keep the crown's scale, judge by studio screenshots ("Lombozat", "Torzsek, agak, gyokerek").

## Tests (`MeshesTest`)
`forksInsideTheFoliageAreLeftOutAndTheRestStays`, `shadowBodyIsNotPruned` (written without compiling or running anything here).

## Ideas not done
* Lifting a floating crown by at most 1.5 m, only on the trees where it floats.
* Dropping the canopy's lower hemisphere; a coarser far LOD for the canopy shadow.
