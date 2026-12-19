# The open world (Free ride)

`sim/World.kt` is pure and tested (`WorldTest`); the renderer only draws what it says.

- **Cells.** The world is cut into 220 m cells, each made from its coordinates (deterministic, so every phone sees the same world). Each cell holds at most one feature – a lake, a ridge with a tunnel, a canyon, or nothing – kept inside its own cell, plus 2–4 ramps. The cells around the start are open.
- **Height.** `World.height` = the woods' small bumps + broad hills + ramps + lake basins. The ground shader computes the same thing from uniforms (`uRamp[16]`, `uLake[4]`), so what you see is what you ride.
- **Ridges and tunnels.** A rock hump drawn as a mesh over the ground with an arched tunnel through it; the walls push the pod out, a hard hit crashes it. Inside the light dims.
- **Canyons.** Two winding rock walls; some hold waterfalls (curtain sprites, spray, a splash blur when ridden through).
- **Lakes.** A basin under a water surface the pod skims over. Some have a glass tube on the bottom with rings: the pod enters at one shore, rides under water (blue fog, dim light) and comes up at the other.
- **Pod height.** `RaceState.y/vy`: on the ground it follows the surface, off a crest or a ramp it flies (gravity 20 m/s², less steering, thrust and grip in the air), landings are recorded for the camera dip and a buzz.
- **Race mode.** The course race places the course in the same world and keeps features off the track (`World.useCourse`).
- **Trees.** `RIDE_TREES` (0.30) of the woods' density, none on rock, water or ramps.

Not yet: a race through the open world (checkpoints), challenges on a given track at any time.
