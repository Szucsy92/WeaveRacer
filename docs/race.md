# The race (Weave Racer)

## The course
See `docs/world.md`. `RaceTrack` (sim/Race.kt) holds the one in play. A closed course has laps (`CourseSpec.laps`), an open one is a single run from the start line to the finish (`RaceTrack.start`, `goal`); the HUD shows laps or per cent. Records are kept per course.
The course is picked on the start card (`ui/CourseCards.kt`, `CoursePick`); with friends the host's card decides, and the number goes out as `RaceRules.track`: **every phone needs 3.x**, an older one has other courses under the same numbers.

The way's edges are electric violet lines in the ground. A white-violet bar with light running outwards is a jump's lip. Before a fork, arrows lie on the side it leaves to for 100 m, coloured by where it goes (`Palette.forkHigh` over, `forkLow` below, `forkCover` through), with a column of light at both ends of it. Arrows on the outside announce a sharp corner.
The boost pads work but are not drawn (by request, 2.7.3).

## The orb
- It runs on by itself at Woodland's pace (`raceCruise`); the accelerator (right side) is a plus on top, up to `raceTop` 37.4 / 41.8 / 46.2 m/s on Easy / Normal / Hard, and downhill more. Let go, it keeps its speed but for what the hills give and take. The brake (left side) is gentle and never stops it.
- On the ground it goes where it points, turning at up to 1.5 rad/s; in the air it is steered too.
- A trunk takes no speed and throws nothing back: the orb rolls off the bark. A hard touch makes the orb glitch; the picture hardly bends (`RACE_HIT_LENS` 0.12 of the runner's lens kick), and the music dips half as far as it did.
- If it is ever lost (off the way for long, or standing still), it is put back where it last was well on it (`backOnCourse`).

## The race
Countdown 3 s after the 1.15 s wake-up, then the clock runs. A lap counts only if the far side was passed. After the finish it coasts for 3 s, then the menu shows the result.

## The sound
Every orb hums with the Follow orb's vibrating hum of Woodland Weave Run (`audio/OrbVoices.kt`): five makes, one for each orb colour (the original, a deep one, a bright one, a hollow one, a purr). The pitch climbs and falls with the speed. The own hum is full at rest and steps back as the orb gets faster; the others are heard from where they are: from their side, louder near, duller behind, higher closing in and lower going away (`OrbEar`). The old twin engines are gone, and so is the hum that swelled up at a tree hit.

## Rivals (0.2.0)
- The grid: slot 0 and 1 side by side 12 m behind the line (2.8 m left and right of the middle), every further pair 12 m back.
- Computer pods (`aiField`): 3 in single player, skill round the difficulty (0.62 / 0.74 / 0.86, spread +-); top speed x (0.90 + 0.12 skill)
  of the player's; they follow a line that wanders across the course (`lane`), take the forks now and then, and steer at a point ahead (`lineSteer`); they
  never touch the trunks (`aiPlan` tries seven ways round the heading and takes the one that is clear the farthest).
- Since 1.4.0 they move like the Woodland Follow orb (`AiLife`, with the orb's own constants and `followCurve`): a route of three characters (winding, weaving,
  wide slow arcs) crossfaded into another every 5-11 s; a sway and a small weave on top; turn episodes (off the line a little and back by exactly as much, a big
  swing after a long straight); a pace that breathes (+-6 %, `AiLife.pace`); a steering that changes only so fast (`AI_SLEW_OPEN`, quick only when a trunk
  is close ahead). All of it is a bias on the heading the pod aims at, fading out at the verge of the course, so they stay on it and clear of the trunks. Every pod has
  its own seed (from its id): its own phases, its own liveliness (0.8-1.2), so no two move alike. When the player's race is over, the ones still racing run on at once to their finish (`finishAiRivals`).
- Since 1.1.0 the rivals are drawn as orbs, not pods: the Follow orb's glass sphere (ripples, ink, halo) in the rival's own colour, `RIVAL_ORB_SIZE` .85 m, with a comet tail of light. Their motion is unchanged.
- Remote pods: see `docs/multiplayer.md`.
- Standings: finished pods by time, then by how far round (`RaceState.progress`), the ones out last. The pods are solid (`podBumps`): a hard touch costs speed, the rammed one more.
