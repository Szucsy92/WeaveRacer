# The open world (Free ride)

`sim/World.kt` is pure and tested (`WorldTest`); the renderer only draws what it says.

- **Cells.** The world is cut into 220 m cells, each made from its coordinates (deterministic, so every phone sees the same world). Each cell holds at most one feature – a lake, a ridge with a tunnel, a canyon, or nothing – kept inside its own cell, plus 2–4 ramps. The cells around the start are open.
- **Height.** `World.height` = the woods' small bumps + broad hills + ramps + lake basins. The ground shader computes the same thing from uniforms (`uRamp[16]`, `uLake[4]`), so what you see is what you ride.
- **Ridges and tunnels.** A hill (`Hill`: 80 m wide, 13 m high, a gentle foot) drawn as a mesh over the ground, with a cutting leading to each portal and an arched tunnel through it. The pod rides up the foot to 1 m (`HILL_RIDE`); above that the flank is rock that stops it (a hard hit crashes it), and in the cutting and tunnel the walls keep it inside. Trees keep off the hill and its lanes. The waterfall runs down one flank (`Ridge.fallSide`, `fallU`) and ends in spray at the foot. Inside the tunnel the light dims.
- **Canyons.** Two winding rock walls; some hold waterfalls (curtain sprites, spray, a splash blur when ridden through).
- **Lakes.** A basin under a water surface the pod skims over. The bed is 33 m under the water (`LAKE_DEPTH`; the bank falls over the whole radius, `LAKE_BANK`). Some have a glass tube (14.4 m radius, `TUBE_R`) on the bottom with rings, half buried in the floor and starting and ending in a small hill each (`Lake.hills`): the pod enters at one shore, rides under water (blue fog, dim light) and comes up at the other.
- **Pod height.** `RaceState.y/vy`: on the ground it follows the surface, off a crest or a ramp it flies (gravity 20 m/s², less steering, thrust and grip in the air), landings are recorded for the camera dip and a buzz.
- **Race mode.** The course race places the course in the same world and keeps features off the track (`World.useCourse`).
- **Trees.** `RIDE_TREES` (0.20) of the woods' density in a grove, thinned to `GLADE_MIN` of that in glades by `World.forestShare` (free ride only); none on hills, water or ramps. A trunk guides the pod along itself (`slideAlong`, Race.kt); the developer settings' Trees slider scales the density from 100 % down to 0.

Not yet: a race through the open world (checkpoints), challenges on a given track at any time.
