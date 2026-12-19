# Element viewer (developer settings, bottom tab) — 4 Dec

Developer settings -> **Elements** (the last row) opens a full screen with nothing but the picture and the elements to pick at the bottom (Back or the corner cross closes it).
Tested by `GalleryTest` (the elements, the camera, the layers); the picture itself is checked on the device.

- **How it draws:** the game's own renderer and shaders, as the GameStudio repo's game view does. The renderer asks `Gallery.shows(layer)` at every layer (ground is always drawn;
  trees, tree shadows, orbs, gates, relics, day gates, black holes, lights, atmosphere); outside the viewer it is always true, so the game is unchanged.
- **How it is placed:** the engine puts the (never stepped) simulation at the element (`Gallery.locate`: the nearest gate, day gate, relic of the type, black hole by walking the
  lattice round the origin; a lone tree of the species asked; the power-up orbs on cleared ground), shows only that element in the lists, and clears every trunk within 18 m, so
  the camera can turn all round it. The camera orbits the element: one finger turns, two fingers zoom (limits per element).
- **Elements:** Forest (everything), Oak / Pine / Ancient, the four power-up orbs, the Follow orb, Gate, Day gate, Spore spiral, Fairy ring, Black hole. The buttons use the settings' own
  chip look with a small picture drawn from the game's colours and shapes (the orb's glass sphere, the gate's ring, ...).
- **Tap:** a tap on the screen touches the element as in the game: a power-up orb stays where it hovers and its pickup runs as in a run (its sound, the frame,
  its screen effects, the Shockwave's rings with their sound, for `POWERUP_DURATION`, then its fading and sound), and on the trees round it as in a run: the
  Shockwave shoves the trunks ahead of it (away from the camera) into the depth (`sweepShockwave`; they come back once it is over), the Ghost turns the
  forest see-through (`ghostK`); the relics chime, the gates ring.
- **Looks as the GameStudio game view:** no depth of field and no motion blur; the fog (and the reach of the trees) is pushed back by the camera's distance
  less 8 m (`Gallery.fogPush`); no Christmas snow; the lamp stands where a runner would look at the element from (6 m off, head height), not on the
  camera; the forest stays round every element, the power-up orbs included: only a small clearing round it (an orb 4 m, the Follow orb 6.5 m, a relic
  7 m, a gate 8 m, a black hole 12 m, a tree 18 m), and, as the camera turns, whatever would hang into the picture is left out every few frames
  (`galleryView`: a trunk by the camera or between it and the element, to the edges of the picture; with the camera up among the crowns, every
  crown in the way), so no view, the Forest included, starts from behind a tree; and each element is framed as the
  game view frames it (gate 15 m, day gate 15 m from above, black hole 24 m, relics 12 m, the trees whole from 32 m, a power-up orb 3.6 m).
- **Follow orb:** it hovers in place, in the open spot of the densest grove near the origin (the trunks round it stay; none within 6.5 m, the camera turns round it at
  4.2 m, as near as for the other orbs), as the GameStudio game view shows it. A tap: it slides apart and together as on a catch (`FOLLOW_CATCH_FX`), then the lens kick, its sound and the drone's
  surge, and it runs ONE loop that ends where it hovered: out to a trunk (4..14 m off; ahead, away from the camera, first, then to the side), once round it close
  to the bark (0.85..2 m) and back, fast (up to 15 m/s in the middle, from and back to rest). It always rounds a trunk: only with no trunk within reach that
  it could pass does it round an open point ~7 m ahead (`Gallery.fleePath`; `Gallery.Flee` runs it, `Flee.round` is the trunk, kept on show while it runs). The camera is as near as for
  the other orbs (4.2 m). Its drone is on all the while (by the
  distance and the side, the camera being the ear; the distance is scaled by 0.6 because the viewer's camera is farther than a runner).
- Tests: `GalleryTest` (layers, a place for every element, the tree species, the run-off's clearance and its way back).
