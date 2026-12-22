# Redesign plan (from the 2.7.0 brief)

The brief asks for a rebuild of the game's world, not a feature. It is cut here into steps that each leave a game that builds and plays.
Nothing below Step 1 is done yet. Nothing in this repository has been compiled or run by the one who wrote 2.7.0 (no toolchain there): build first.

## Step 1 - done in 2.7.0
- Course cards on the race start card (`ui/CourseCards.kt`, `CoursePick`): swipe or tap the arrows, the card on show is raced. The picture is drawn from the built course.
- The course's edge lights are electric violet (`Palette.raceLeft/Right`); the ways that fork off carry their own colour by where they go (`forkHigh` over, `forkLow` below, `forkCover` through), are drawn 320 m ahead (was 120) and have a column of light where they leave and where they rejoin.
- Fog: the race pushes it out further (`FOG_PUSH_NEAR/FAR` 16/48, were 6/10). Decision taken: push it out and keep it (not remove it), because it hides the world's edge; the colour is for Step 4. Check the frame rate: the trees thin out at the same distance.

## Step 2 - one ground (the first thing to do next, everything rests on it)
The ground is one function (`groundHeight`, also in GLSL). The "walls you cannot see" are the other rules laid over it: `hillPush`, the canyon walls, `Cave.push`, `Arches.push`, the bridges' decks, the tube's pad. Each decides "wall or ground" by its own numbers, not by the slope the player sees.
- Replace the pushes by one rule: a slope steeper than `WALL_SLOPE` (one number) is a wall, anything gentler is ridden, from the same height field the mesh is drawn from. Then what looks rideable is.
- Every built element (hill, ridge, canyon, ramp, lake pad, cave mouth, arch feet, bridge piers) is written into the height field as a blended piece (`ReliefPiece` already does it for hills and gorges), never a separate mesh standing on it. One mesh, one height function.
- Seating (trees already sit on the lowest ground under their roots, `GameRenderer` ~l.511): do the same for arch feet, bridge piers, ramp feet, tube mouths and rocks, and tilt rocks to the slope normal.
- Test: sample the ground along every course and assert that the slope the physics calls a wall is the slope the mesh shows (`LayeredGroundTest`, `OffsetHillTest` are the places).

## Step 3 - caves twice the size, natural
`Cave.kt`: scale the tunnel's section so the camera fits (the chase camera needs about 9 m clear height and 14 m width), and make the section a noise-shaped cross-section (no circle), with a wandering floor, side chambers, stalactites and a ceiling that closes over a long throat. The cave is also a route (`Routes`: "through the rock").

## Step 4 - a look for every course
Per course: a palette (sky, ground, fog colour and reach), a ground pattern set (`GROUND_FN` texture mix) and the edge colour. `CardLook` in `ui/CourseCards.kt` is the first draft of the palettes: move it into `Courses.kt` and let the renderer read it. Fog: per course, long on open courses, short and coloured in caves.

## Step 5 - new courses
The course is a flat line with a ground height under it; the three new ones need the line to have its own height (and to cross itself):
- **Summit Descent**: from a huge summit straight down: gorges to jump, bridges only along the line, drops. Needs a height profile along the course (`Course.rise(s)`), steep and long, and the ground generated from it.
- **Deep Ascent** (its reverse): from the bottom up through cave systems, jumps up the mountainside, a sudden gorge, caves again.
- **Roller Coaster**: both, plus loops. `Tube.kt` already rolls a pod all the way round a pipe; generalise it from the lake's pipe to any "ride surface" (a loop, a half pipe, a wall), with upper and lower levels (`Routes` has HIGH / LOW / COVERED).
Each is a new `CourseSpec` kind (a 3D spline) and its tests (length, a way through at every s, no jump that cannot be made at the speed the course gives).

## Step 6 - previews
The card's picture is the course seen from above. Next: a rendered picture (render each course once, at its look, from a fixed camera, to a bitmap in the cache) for the card.
