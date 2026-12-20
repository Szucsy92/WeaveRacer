# The race (Weave Racer)

## The course
`RaceTrack` (sim/Race.kt): a closed curve round the origin, r(t) = 255 m x (1 + 0.20 sin(2t + 0.6) + 0.09 sin(3t + 2.1) + 0.05 sin(5t + 4.0)),
sampled 1600 times (~1.1 m apart), about 1.7 km long, its tightest corner about 53 m in radius. No trunk stands within 8.5 m of the
middle line (`raceKeeps`, used by the engine's tree window and the renderer's shadow ring), so the corridor is 15 m wide, with the
forest right at its edges. The start line is at sample 0; the pod starts 12 m behind it. Four boost pads at 17, 43, 69 and 88 % of the
length, 12 m long and 5.2 m wide.

## The pod
- The orb runs on by itself (1.3.4): with no finger down it goes forward at Woodland's own pace (`raceCruise`: the difficulty's start speed, 8.8 / 9.4 / 10.2 m/s,
  rising with the distance to its top pace 13.2 / 14.8 / 16.6 m/s, exactly `levelOf`), from a standstill at `RACE_CRUISE_ACCEL` 6 m/s2.
  The accelerator (the right side of the screen) is only a plus on top of that, to race in earnest: thrust `RACE_ACCEL` 11 m/s2, gentle at first and growing while held,
  falling off as (speed / top)^2 to nothing at the top speed `raceTop`: 37.4 / 41.8 / 46.2 m/s on Easy / Normal / Hard (1.9.1: 10 % over the old). Let go, the speed reached is kept (1.9.1); only the brake lowers it. The brake (the left side) is gentle: `RACE_BRAKE_SOFT` 14 m/s2, never under `RACE_BRAKE_FLOOR` 0.5 of the Woodland pace (it does not stop);
  let go, the orb keeps the speed the brake left, and below the Woodland pace it picks up by itself. A boost pad: x1.32 top speed and thrust for 2.4 s. The computer pods are unchanged (they have no cruise pace).
- Steering turns the pod at up to 1.5 rad/s (the runner's own rate). On the ground its velocity is its heading at once (1.6.0: no grip, no drift, nothing lost in a turn); in the air it flies on the way it was going (`RACE_GRIP`).
- One body meets the trunks and the rock (1.3.1): the orb, a sphere of `POD_RADIUS` 0.9 m (the drawn orb is 0.85 m, plus its glass). Nothing sticks out of it.
  (Before 1.3.1 the pod still had the old three-body shape: the cockpit and two engines 4.2 m ahead and 1.35 m aside, so trunks were hit
  well before the orb touched them, and the orb was shoved about by things nobody could see.) Since 1.7.0 a trunk does not stop it or throw it back (`podCrash`, `slideAlong`): the speed into the bark is taken out, all the speed along it is kept, and the nose swings along the bark (`WALL_GUIDE`), so the pod runs on round the trunk. From `TREE_GLITCH_MIN` 8 m/s into the trunk on, the touch is felt as in Woodland: the orb slides
  apart in glitch (`foCaughtT`) and the lens kicks after it (`foKick`); over `TREE_CRASH` 14 m/s it also counts as a crash (camera kick, buzz; no speed is lost).
  The rock and the tube's glass keep its middle `POD_RADIUS + POD_ROCK_MARGIN` away. No hit ends the race. Since 1.7.3 the course race has no ridge, canyon wall or lake on or beside its course (`World.blocksCourse`, 1.7.4: clear of the relief too). Since 1.7.4 the course has its own ground relief instead (`CourseRelief`): six features round the loop, hill, gorge, hill, gorge, hill, gorge (the start stretch is flat). A hill is ground that rises over the course (up to 10 m, long flanks: the pod rides over it, and may leave the ground at a crest at speed, as at a ramp); in a gorge the floor is the course's plain ground and a bank rises on each side of it. The formula is the course's polar form (across = (rho - r(t)) r / sqrt(r^2 + r'^2)), the same on the CPU and in the ground shader.
- Substeps at 240 Hz (it is fast and the trunks are thin).

## The race
Countdown 3 s after the 1.15 s wake-up (nothing moves), then the clock runs. Lap 1 is timed from the go; a lap counts only if the far
side of the course was passed (no lap from reversing over the line). After 3 laps it coasts for 3 s, then the menu shows the time,
the record and the fastest lap (kept in the settings store: `race_best_ms`, `race_best_lap_ms`, `race_last_ms`).

## The look and the sound
- Camera (1.2.0, a chase camera): `CHASE_BACK` 6.5 m behind the orb and `CHASE_UP` 3.3 m over the ground it rides on (1.9 m in a glass tube), looking where the
  orb points and a little down, banking with the steering, a hum with the speed, a kick at a crash. It cannot be caught in anything (1.3.1, a spring arm: `GameEngine.chaseReach`): a sweep from the orb back along the view, every `CHASE_STEP` 0.4 m, ends at
  the first trunk (bark + `CAM_CLEAR` 0.6 m), rock wall, tube glass or rising ground (`CAM_GROUND` 0.6 m under the line of the arm) it meets, so the arm gets shorter
  (never under `CHASE_MIN_BACK` 1.8 m) instead of the eye being pushed sideways into the next trunk; it comes in at once and goes out again over about half a second.
  It stays under the crowns: for every tree whose crown reaches over it (`CROWN_REACH` 4.6 m x scale, blended in over `CROWN_FADE` 3 m) the height is capped at the crown's
  underside (`CROWN_UNDER` 6.0 m x scale, less `CROWN_MARGIN` .6 m); down at once, up eased; never lower than 1.5 m over the orb's ground or 1 m over the ground under it.
  (Before 1.2.0: 1.05 m over the ground under the pod, in the cockpit.)
- Orbs (1.2.0): the player's pod and the rivals are glass orbs with a comet tail, all of them bobbing like the Follow orb (1.4.0: `orbBob`, 0.36 m, each orb on its own phase and pace, so none bobs in step with another); five colours to pick (`ui.OrbChoice`), sent to the others (docs/multiplayer.md).
- The tree window is rebuilt every third cell (18 m) instead of every cell: about as often per second as on foot.
- `GameRenderer.buildRace`: edge lights every 9 m (30 m behind to 120 m ahead), a wave of brightness running along them; the start line
  and the pads as glowing patches on the ground; the pod as light (engine bodies, intakes, exhaust - orange while boosting -, the beam
  between the engines, the cables to the cockpit).
- `PodEngine`: two detuned engines from a wave table (46 Hz idle to 132 Hz at the top speed), the air as filtered noise; pitch and level
  glide, so a crash or a boost bends the sound without a click. Off in the menu, when paused, or with the sound off.

## Rivals (0.2.0)
- The grid: slot 0 and 1 side by side 12 m behind the line (2.8 m left and right of the middle), every further pair 12 m back.
- Computer pods (`aiField`): 3 in single player, skill round the difficulty (0.62 / 0.74 / 0.86, spread +-); top speed x (0.90 + 0.12 skill)
  of the player's; they follow a line that wanders across the course (`lane`) and steer at a point ahead of it (`autoSteer`); they
  never touch the trunks (`aiPlan` tries seven ways round the heading and takes the one that is clear the farthest).
- Since 1.4.0 they move like the Woodland Follow orb (`AiLife`, with the orb's own constants and `followCurve`): a route of three characters (winding, weaving,
  wide slow arcs) crossfaded into another every 5-11 s; a sway and a small weave on top; turn episodes (off the line a little and back by exactly as much, a big
  swing after a long straight); a pace that breathes (+-6 %, `AiLife.pace`); a steering that changes only so fast (`AI_SLEW_OPEN`, quick only when a trunk
  is close ahead). All of it is a bias on the heading the pod aims at, fading out at the verge of the course, so they stay on it and clear of the trunks. Every pod has
  its own seed (from its id): its own phases, its own liveliness (0.8-1.2), so no two move alike. When the player's race is over, the ones still racing run on at once to their finish (`finishAiRivals`).
- Since 1.1.0 the rivals are drawn as orbs, not pods: the Follow orb's glass sphere (ripples, ink, halo) in the rival's own colour, `RIVAL_ORB_SIZE` .85 m, with a comet tail of light. Their motion is unchanged.
- Remote pods: see `docs/multiplayer.md`.
- Standings: finished pods by time, then by how far round (`RaceState.progress`), the ones out last. The pods pass through each other.

## Not yet
More courses, a pod model (they are drawn as light), damage, braking (the pod always thrusts), a minimap, pod-to-pod collisions.

- Since 1.6.0 the pod moves like the Woodland runner: on the ground its way is its heading, at once (no drift, no sideways speed; `podPhysics`), turning at the runner's rate (`RACE_TURN` = `FREEROAM_TURN`). Only in the air does it fly on the way it was going. The fog is pushed out by the chase camera's distance and a little more (`GameRenderer.racePush`), so the view ahead of the orb is as long as the runner's, and a bit longer.
- Rock (a hill's flank, a canyon wall) and the tube's glass guide the pod the same way (1.7.0): it slides along them. The developer settings have a Trees slider (100 % as built .. 0 %).

## The courses (1.8.0)

Eight routes, chosen at random for each game (never the same twice in a row; with friends the host picks and the number goes out as `RaceRules.track`). Each is a closed line of straights and arcs (`sim/Courses.kt`, `CourseSpec`); positions along it are arc lengths from the start line. The elements stand on its straights, so the way through each is clear:

| Course | Length | Character |
|---|---|---|
| Jump Park | 2.19 km | a big rounded rectangle: ramp trios across the course, a double jump, a slalom of single ramps, a hill to ride over, a gorge |
| Canyon Run | 2.17 km | a kidney: a winding canyon with waterfalls (the line follows its S), a gorge, a hill, jumps |
| Tunnel Ridge | 2.36 km | a hexagon: two tunnels through ridges (a waterfall over one mouth), two hills, a jump out into the open |
| Lake Dive | 2.01 km | a pentagon: the glass tube across a lake (the line dives under the water), a hill, a gorge, jumps |
| Forest Loop | 1.72 km | a curved round (1.9.0): hills and gorges alternating, one roomy tunnel, jump rows between them |
| Gorge Run | 1.65 km | three lobes: three long gorges with a roomy tunnel between each, kickers at the exits |
| Wave Hopper | 1.72 km | a wavy round: short steep hills to fly off, seven jump rows, pads that feed the jumps, one gorge |
| Tunnel Drive | 1.63 km | an egg with a long straight: two tunnels in a row on it, one more before it, hills, gorges, jumps |

The start stretch (90 m before the line, 60 m after) is straight, flat and bare on all of them. Boost pads stand on straights. The edge glow narrows where the way does (`RaceTrack.edge`), and the computer pods keep to the middle of a narrow way. To add a course: write its `CourseSpec` (corners with their arc radii, or a `PolarShape`; the elements by arc length), run `CoursesTest` (it checks the closed line, the straight start, that each element lies on a straight and clear of the rest of the course, and that the line is free of rock).
