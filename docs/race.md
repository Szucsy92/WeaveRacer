# The race (Weave Racer)

## The course
`RaceTrack` (sim/Race.kt): a closed curve round the origin, r(t) = 255 m x (1 + 0.20 sin(2t + 0.6) + 0.09 sin(3t + 2.1) + 0.05 sin(5t + 4.0)),
sampled 1600 times (~1.1 m apart), about 1.7 km long, its tightest corner about 53 m in radius. No trunk stands within 8.5 m of the
middle line (`raceKeeps`, used by the engine's tree window and the renderer's shadow ring), so the corridor is 15 m wide, with the
forest right at its edges. The start line is at sample 0; the pod starts 12 m behind it. Four boost pads at 17, 43, 69 and 88 % of the
length, 12 m long and 5.2 m wide.

## The pod
- Thrust `RACE_ACCEL` 11 m/s2 from a standstill, falling off as (speed / top)^2 to nothing at the top speed `raceTop`:
  34 / 38 / 42 m/s on Easy / Normal / Hard. A boost pad: x1.32 top speed and thrust for 2.4 s.
- Steering turns the pod at up to 1.35 rad/s. Its velocity follows where it points with a grip of 2.6 /s: a hard turn at speed makes it
  drift, and 55 % of the sideways speed is lost (never more than the top speed is kept).
- Three bodies meet the trunks: the cockpit (0.85 m) and the two engines (0.6 m, 4.2 m ahead, 1.35 m to either side). A trunk pushes
  it out; the speed into it is reflected softly; a hit at over 6 m/s into it is a crash: a third of the speed is left, the camera kicks,
  the phone buzzes, the music is dazed (as in the runner). No hit ends the race.
- Substeps at 240 Hz (it is fast and the trunks are thin).

## The race
Countdown 3 s after the 1.15 s wake-up (nothing moves), then the clock runs. Lap 1 is timed from the go; a lap counts only if the far
side of the course was passed (no lap from reversing over the line). After 3 laps it coasts for 3 s, then the menu shows the time,
the record and the fastest lap (kept in the settings store: `race_best_ms`, `race_best_lap_ms`, `race_last_ms`).

## The look and the sound
- Camera (1.2.0, a chase camera): `CHASE_BACK` 6.5 m behind the orb and `CHASE_UP` 3.3 m over the ground it rides on (1.9 m in a glass tube), looking where the
  orb points and a little down, banking with the steering, a hum with the speed, a kick at a crash. It never enters a trunk (`keepEyeOutOfTrunks`) and stays under
  the crowns: for every tree whose crown reaches over it (`CROWN_REACH` 4.6 m x scale, blended in over `CROWN_FADE` 3 m) the height is capped at the crown's
  underside (`CROWN_UNDER` 6.0 m x scale, less `CROWN_MARGIN` .6 m); down at once, up eased; never lower than 1.5 m over the orb's ground or 1 m over the ground under it.
  (Before 1.2.0: 1.05 m over the ground under the pod, in the cockpit.)
- Orbs (1.2.0): the player's pod and the rivals are glass orbs with a comet tail; five colours to pick (`ui.OrbChoice`), sent to the others (docs/multiplayer.md).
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
  never touch the trunks. When the player's race is over, the ones still racing run on at once to their finish (`finishAiRivals`).
- Since 1.1.0 the rivals are drawn as orbs, not pods: the Follow orb's glass sphere (ripples, ink, halo) in the rival's own colour, `RIVAL_ORB_SIZE` .85 m, with a comet tail of light. Their motion is unchanged.
- Remote pods: see `docs/multiplayer.md`.
- Standings: finished pods by time, then by how far round (`RaceState.progress`), the ones out last. The pods pass through each other.

## Not yet
More courses, a pod model (they are drawn as light), damage, braking (the pod always thrusts), a minimap, pod-to-pod collisions.
