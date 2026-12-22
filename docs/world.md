# The course engine (package `world`)

Since 3.0.0 every course is data, and one engine makes the world from it. `app/src/main/java/com/weaveracer/game/world` is pure Kotlin: no Android, no OpenGL, and nothing from the game is
imported, so the folder can be copied into Woodland Weave Run as it is when the two are joined.

**The rule everything rests on: what is drawn is what is touched.** The ground is one baked grid of heights; the GPU draws its triangles and the physics rolls on the same triangles.
Everything that a grid of heights cannot be (a cave's vault, a bridge, a loop, a glass pipe, a boulder) is a triangle mesh, and the very same triangles go to the GPU and to the
collision. There is no other wall, push-out or corridor anywhere.

| Module | File | What it does |
|---|---|---|
| Course data | `CourseSpec.kt`, `CourseCatalog.kt` | What a course is: knots in space, and lists of caves, jumps, kickers, ravines, bridges, loops, a corkscrew, lakes, falls, forks, boost pads, the country round it (`CountrySpec`) and its look (`LookSpec`: soil texture, colours, sky, fog reach, leaves, crystals, snow line). The seven courses are here and nowhere else. |
| Track geometry | `Line.kt` | A B-spline through the knots, sampled every 2 m with a frame of its own (along, up with the bank, to the right). `Way` says what carries it there: GROUND, CAVE, DECK, AIR, RIBBON, PIPE. The forks are lines too. `Route.find` tells where on which line a point is. |
| Terrain | `Terrain.kt` | The height grid (2 m, chunks of 32): the country's noise and hills, the lines pressed into it, banks, cuttings, ravines, lake beds. Per node also: how far across the way (the violet edge is drawn from it), how dark, how worn, how damp. |
| Solids | `Solids.kt` | The meshes: cave vaults with halls, narrows and openings in the roof, the land over them, bridge decks, ribbons (loops, corkscrew), glass pipes, boulders. |
| Terrain collision | `Collision.kt` | A ball against the triangles of the grid and the solids (a uniform grid of cells): `nearest` and `sweep`. |
| Object placement | `Placement.kt` | Trees (rooted on the lowest ground under them, never on a wall, in a cave, on the racing lane or where a jump lands), boulders, crystals, waterfalls, boost pads and the marks on the way. |
| Falling water | `Falls.kt` | A fall is asked for by a place under open sky; it finds the rock edge ahead and comes over it, or there is none. |
| The lake's surface | `LakeMask.kt` | Where it is open: not inside a pipe. |
| The whole | `CourseWorld.kt` | One built course; `CourseWorlds` keeps the last two. Building takes about a second, off the game's thread (the course cards do it). |

What uses it, outside the package:
- **Surface traversal** `sim/OrbMotion.kt`: a rolling ball, 120 substeps a second. On the ground its speed is one number and only its direction bends with the ground, so nothing is lost on a crest or a kink; the slope pulls (gravity 22 m/s²): it
  gathers speed downhill and rolls back off a bank it cannot climb. The ground lets go of it when it falls away faster than the orb would: that is every jump. A face is floor or wall by its own steepness alone. Ribbons and glass hold it (loops).
- **Dynamic camera** `sim/CameraRig.kt`: an eye on a springy arm; longer and wider with the speed and the push, shorter under the brake, looking on along the course, swept against the same triangles. In a loop it goes round with the orb; on banked ground it leans half as far.
- **Audio** `audio/OrbVoices.kt` (docs/race.md). **Visual environment** `gl/CourseRenderer.kt`, `gl/CourseShaders.kt`: chunks in four levels of detail, one material for ground and rock (triplanar, strata, snow), sky, water, falls, far trees.

## To add a course
Write a `CourseSpec` in `CourseCatalog.kt` (and into its list), put a picture into `assets/courses/<id>.jpg` and a soil texture into the assets if it should have one of its own. The tests ride it at once: `CourseWorldTest` (from start to finish on three lanes, no
stop, no sinking, trees rooted, forks announced), `CameraRigTest`, `OrbMotionTest`.

## The seven courses

| Course | Laps | What it is |
|---|---|---|
| Forest Loop | 3 | rolling woods, through a hollow hill, or over it by the ridge |
| Wave Hopper | 3 | dunes with crest after crest, a canyon leap or the rock bridge beside it |
| Gorge Run | 3 | red walls, a cave, a bridge over the ravine, an upper ledge |
| Canyon Run | 2 | a cavern, a glass pipe through a lake, a big leap, a bridge |
| Mountains | 1 | from the summit's snow down 430 m: four leaps, two bridges, two caves, waterfalls |
| Underground Ascent | 1 | up 300 m through five caverns, with a gallery on a second level and leaps over chasms |
| Rollercoaster | 1 | two loops, a corkscrew, a launch out of a cave, three levels |
