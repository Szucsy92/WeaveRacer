# The redesign, as it was done (3.0.0)

The brief ("teljes játékújratervezés") asked for a rebuild on one common, modular base, not for more features on the old one. What came of its phases:

1. **Common base** - package `world` + `sim/OrbMotion.kt`, `sim/CameraRig.kt`, `audio/OrbVoices.kt`, `gl/CourseRenderer.kt` (docs/world.md). The old layers (`World`, `LayeredGround`, `Courses`, `Bridges`, `Arches`, `Routes`, `Cave`, `Tube`, with their own push-outs, which were the invisible walls) are deleted.
2. **Four courses rebuilt, three new ones** on it, all as data.
3. **Look**: each course its own soil, rock, leaves, sky, fog and crystals; caves of 24 to 58 m width with halls, narrows and holes in the roof; violet edges, marked forks.
4. **Camera, sound, effects** as asked; **course cards** with real pictures.

## How it was checked
There was no phone and no Android SDK where this was written. What was run instead:
- `CourseWorldTest`, `OrbMotionTest`, `CameraRigTest`, `OrbVoicesTest`, `RaceTest`, `RivalsTest`, `PodBumpTest` on the JVM: every course ridden from start to finish on three lanes, on every level, with and without the accelerator: finished, never put back, never under the ground; the camera never in a wall.
- The game's own renderer and engine, compiled against a stand-in for OpenGL that writes the calls down, and those calls replayed in a browser's WebGL 2 (the same shading language): that is where the pictures on the cards come from. 80 to 230 draw calls and 70 to 320 thousand triangles a frame at full quality.

Not checked: the frame rate and heat on a real phone, the feel in the hand, the sound by ear, the Compose screens on a device.

## Open
- A race through a free world; Woodland and Weave Racer as one app (the package is ready to be moved).
