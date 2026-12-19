# The Follow orb: how it moves (final design)

Everything is in `sim/Simulation.kt` (`stepFollowOrb` and the functions around it); the tests are `FollowBehaviorTest.kt` and `SimulationTest.kt`. The
older notes and models are kept in `follow-orb-motion-model/` (history only). Run logs of real games (Hard level) tuned every number below.

## Current state (4.0.5)

What a run meets now, with the numbers that matter (all in `sim/Simulation.kt`, the Follow section between the `// ---- Follow orb: ...` banners):

- **Intro** (3.3 s): from behind him, past him at ~2.4 m (`FOLLOW_PASS`), ahead to ≥7 m (`INTRO_LEAD_FWD_MIN`), a lens kick as it passes.
- **Behaviours** by the gap: WIND (its cruise gap, winding), DRIFT, FLEE (near a catch, `FOLLOW_CATCH` 7.4 m and more at speed). Its pace follows the
  gap within `FOLLOW_RATIO_MIN..MAX` of his pace, never a jump; far ahead it eases off and may brake at `FOLLOW_FAR_DEC`.
- **Steering**: the look-ahead scores arcs (free way, away from him, the route plan, steadiness, comfort); turn episodes and big swings flown into the
  goal in the open (`epiK`), a light weave between them (`FOLLOW_WEAVE`); the winding is 10 % below 4.0.0 (4.0.1).
- **Open-way taste**: in 55 % of 5–10 s spells, and always near a catch, a way clear of the trunks is worth more (`FOLLOW_W_OPEN`).
- **Escapes**: a planned way out of a pocket (soft walls), the ghost dash between trunks (through the wood only when pinned or, with him a moment away,
  when its line is blocked); a cornered check every step (`FOLLOW_CORNER_TTC`); any dash with him that near turns to its line on the spot.
- **Never run past, never lost**: the guard, the regain (fading out when far), the far-wait grace, the run off after a catch capped at 22 m.
- **Catching** (Boost on): its pace at most his normal pace, caught from 3.5 m, no dash with him within 1.2 s; then the glitch, the kick, the run off.
- **Ghost power-up**: the orbs are seen through the wood, fading with the effect (`ghostXray`).
- **Run log**: build and date-time on every run, the orb's place on every line (replayable), kicks named apart.

The sections below are the history, oldest first: why each part is the way it is.

## Goal
A living light ahead of the runner: it winds and turns, plays, flees when he comes close, never comes at him or behind him on purpose, never wedges,
and does not go through a trunk unless it is the last resort. Its speed is never a jerk.

## Parts, in the order a run meets them
1. **Intro** (`introAhead`, `placeIntroOrb`, `nudgeIntroOrb`): scripted in the runner's frame, `FOLLOW_INTRO_TIME` = 3.3 s. The orb starts behind him, passes
   beside him (slowly, `FOLLOW_BESIDE_FROM..TO`), is invisible until it is 1 m ahead, and glides to `FOLLOW_START` (14 m) with a long easing tail (no brake). Its sideways path is a quintic ease with a sin-squared swing (no sideways speed at either end); a trunk in its way is looked for 22 m ahead, the give is smoothed (2/s) and limited to ~2.4 m/s.
   While it is scripted it looks 12 m ahead: a trunk in its way bends its path sideways from afar (`lead`, an even arc), and the nudge is smoothed (2.6/s).
   The hand-over gives the orb the runner's heading and turning rate and starts its route ease-in (`FOLLOW_INTRO_AGE`).
2. **Pace**: a ratio controller (`ratio = 1 + GAIN * (gapGoal - gap)`, clamped 0.95..1.22) with a gap rhythm. The gap goal glides between behaviours (no jump).
   It eases off by up to 12 % (+15 % in a bay) when a trunk is near ahead, smoothly by the free length.
3. **Behaviours** WIND (far, full route waves), DRIFT, FLEE (near, flees; no waves), chosen by distance with hysteresis (the FLEE exit is always above its entry).
4. **Route**: sums of waves (`FOLLOW_ROUTE_GAIN`), grown in over 12 s after the intro, scaled by how open the way is, switched every 5-11.5 s (the first one after ~14 s).
5. **Look-ahead** (`orbLookAhead`): 11 arcs scored by free length, away-from-runner, the route wish and steadiness. In the open it never turns sharper than
   `FOLLOW_OPEN_TURN` (1.1 rad/s, the runner's own 90th percentile).
6. **Turn episodes** (`followTurnEpisode`): in the open it turns off its heading by ~12-45 degrees (smaller near the runner, bigger far from him), holds it
   (long when far), and turns back by exactly as much (not to a "middle"). The wish is low-passed, so the way off and the way back are one curve, never an S.
   An episode ends at once in a bay (free < 10 m), a close flee, an escape.
7. **The runner's rhythm** (`foEnergy`, `foPulse`, `foLeadDir`): a slow measure of how lively he steers makes the episodes a little bigger / more frequent;
   a turn he has stuck to (0.6 s) chooses the side of the next episode (it looks as if it leads him); the same turning rate pulses the orb's light (+14 %).
   None of it steers the orb directly: he cannot drive it, and it never turns at him.
8. **Bay** (`foBayT`): when every way ahead ends within 8 m (0.75 x its speed above 10.7 m/s: 11 m at the top pace) for 0.3 s while it is going at speed, it plans its way out at once (`orbPlanEscape`, a grid search),
   not after it is pinned.
9. **Wedge and escape**: pinned between trunks -> a planned escape path (three tries, each roomier), followed by pure pursuit with the turn eased.
   Only when the third is blocked as well, or the runner is about to catch it in the pocket: the **ghost dash** (1.8 s, up to 3 s while still inside a trunk; not again within 3 s of one - a planned way out is tried first; the runner counts as "about to catch it" at 0.4 s of his pace, not 0.6).
   The ghost keeps one heading (never a point it can circle), at most ~70 degrees off the way it faces; of 25 headings the one that goes least deep into bark wins.
   During the dash it slips **between** trunks, not through one: its berth shrinks to `FOLLOW_GHOST_CLEAR` (6 cm outside the bark), it slides along the bark without swinging,
   and only when it is pinned between touching trunks (`foGhostThrough`, log tag `ghost-through`) does it go through the wood. Afterwards the berth grows back (`FOLLOW_CLEAR_RETURN`), no shove.
10. **Nearly caught**: `FOLLOW_CATCH` = 7.4 m (grows with the pace). The warning is a lens kick plus `foAlert`: the orb's light and halo grow from 1.6 x the catch
    distance to the catch reach (fast up, slow down), so the danger is seen before it is felt.

## Camera
The eye is the runner's position, swaying and leaning. `keepEyeOutOfTrunks` (GameEngine) keeps it at least 0.22 m from the bark, so beside a trunk the near
plane (0.1 m) never cuts it open.
Not while he has the Ghost orb: then the eye goes through the trunk with him (the push threw the view aside and read as a bounce); the push fades back
in with the effect (`ghostK`), so there is no jump when it runs out.

## Its colour (developer settings, 4.2.0)
Settings -> tap the version five times -> Developer settings -> **Follow orb / Colour**: one slider over the colour scale itself
(`ui/OrbColour.kt`): from the orb's own red (0xff1a10, the left end and the default) round the whole wheel (orange, yellow, green, cyan,
blue, purple, pink) back to red at 90 %, then on to pure white. Beside it a small lit orb shows the result live while dragging; the game
draws the orb (its glass, halo and light) with it from the next frame (`Palette.setFollowOrb`, read live). Its ripples (lemon) and black ink
stay. Kept as `dev2_followcolour` (0-100 %); "Reset to default" sets it back to red.
Survive follows it (4.2.1): the light the pursuer throws from behind (and its flood, the ground's tint, the rim it lights on the
trunks and the motes once it is there) takes the same colour (`Palette.setPursuer`); at the default they are their own reds, as before.

## Run log (developer settings)
Off by default. Settings -> tap the version five times -> Developer settings -> **Run log** On; then *Save .txt* / *Clear*. While it is off nothing is
sampled or written (`RunTrace.enabled`). The format is in `run-log.md`; it records the orb and the runner's own way (`me`, `w`, `tr`).

## Tuning notes (from the logs)
* The runner steers towards the orb with a lag of 0.5-1 s, weaves with a half period of ~1.9 s and ~45 degrees; most of his hits are on a straight run.
* A fast, dense Hard forest is the critical case: the escape plan must start before the pocket (the bay rule), the ghost is rare (~1 %).
* The constants are named `FOLLOW_*` at the top of `Simulation.kt`; change one at a time and read the next log (`TURN`/`turn-off`/`turn-back`, `esc`, `ghost` tags).

## Log of 08:25 (3rd of December), what it changed
* 7.4 s of ghost (two dashes, ~100 m through the trees): the dash is shorter (1.8 / 3 s), the "runner too near" test is 0.4 s of his pace, a second dash within 3 s tries a planned way first.
* The bay is found earlier at the top pace (the free way at 15 m/s is 1 s long at 15 m).
* A planned way whose target stays more than ~57 degrees off the heading for 0.9 s is given up (it had circled at 2.5 rad/s for 3 s); the escape pace drops only to 0.92 x his.
* The intro's sideways jerk (~7 m/s for half a second as a trunk came into range) is gone: longer look-ahead, rate limit, smooth ends.

## Log of 14:24 (3rd of December), what it changed
* Normal: a third of the run was straight (|turning rate| < 0.08 rad/s), up to 3.8 s in one go, also while the free way shrank 27 -> 6 m; the late bay led to 3 ghost dashes (one threw it 11 m sideways). Hard: no ghost, same straightness.
* Sway: a slow wave (`FOLLOW_SWAY`, periods ~6 s and ~3 s, ~20 deg) is added to the steering wish, also in a flee, fading near trunks. Straight is left to balancing.
* Early, gentle dodge: the look-ahead arcs pay `FOLLOW_W_GENTLE` x (turn/cap)^2, so of the free arcs the gentlest wins: the dodge starts ~30 m ahead as a curve, with no quick zigzag.
* Ghost: the dash heads at most `FOLLOW_GHOST_SWING` = 0.7 rad off the way it faces (was 1.2).
* Intro: 3.9 s (was 3.3), the visible pass 1.25 s (was 0.85); its pace is 0.92 x his at the start and picks up (~1.06 x) towards the hand-over.
* Tests: `followOrbIsRarelyStraightAndNeverForLong` (< 26 % straight, no stretch over 3 s since 4.0.3; it was 22 % and 2.5 s), `followIntroStartsSlowAndPicksUp`. The limits are estimates; nothing was compiled or run here, so read the first test run and adjust them.

## Log of 16:56 (3rd of December), the distance and his own style
* Hard, 188 s: the closest the orb let him come was 1.2 m (the run ended on the 5th hit). Four spells under 7 m (6.7, 5.3, 7.1 and 1.2 m); in the last one it ran at 0.85-0.96 x his pace (top pace 15 m/s) for 4 s: the braking for bends and trunks ahead (up to 27 %) and the escape pace (0.92 x) add up, with no free way ahead (free = 0). The gap went 15 m -> 7.6 m -> 1.2 m, the ghost came at 4 m, too late.
* Distance: `orbCloseness(gap)` is 0 from 15 m (`FOLLOW_SAFE_GAP`) and 1 at 10 m. It switches the brakes off (bend, trunk ahead, escape-path turn) and pushes the pace up to 1 + `FOLLOW_CLOSE_PUSH` (0.14) x his; so the closest he comes should stay around 10 m, and fewer escapes and ghost dashes are needed at all.
* His style (from the `h=` column of the log): his turning rate is |0.17| median, 0.47 at the 75th and 0.70 at the 90th percentile, a half-period of 2.4 s (1.5-4.1 s); the orb had 0.14 / 0.26 / 0.38. The sway is stronger and a little quicker (`FOLLOW_SWAY` 0.34 -> 0.46, `FOLLOW_SWAY_W` 1.05 -> 1.25: a period of ~5 s), so its turns are of the size he makes himself; it is still below `FOLLOW_OPEN_TURN` (1.1).
* Tests: `followOrbKeepsThePlayerFromComingClose` (< 8 m for at most 3 % of a run), and `Limits.minGap` (5 m, in every run). The limits are estimates; nothing was compiled or run here, so read the first test run and adjust them.
* Not changed: the ghost's own trigger and path (TTC 0.4 s, swing 0.7 rad). With the pace push it should fire rarely; if the next log still shows dashes under 10 m, the next step is to start a planned way out at 12 m instead of 8.

## The orb's voice: a sub-bass drone (4 Dec)
* A looping low drone (`audio/OrbDrone.kt`), imitating the supplied "Sub Rumbles" excerpt (25-29 s: energy at ~34, 36 and 52 Hz, the 34/36 Hz pair beating twice a second as a slow pulse). It is built in code from eight sines (34, 36, 52 Hz and stronger partials at 70-280 Hz) and soft-clipped (tanh), which adds the harmonics of the sub tones that a phone speaker can actually reproduce (in my check, with a ~120 Hz high-pass as a phone speaker, ~19 % rms of full scale remains, against ~6 % for the pure sines) into a 2 s table in which every frequency has a whole number of cycles, so it loops without a seam or a click. No sample file ships.
* It is mixed into the forest loop's own thread (`ForestAudio`), after the low-pass: one add and multiply per sample, no extra AudioTrack, no extra thread; ~176 KB of memory. It exists only while the Follow orb is on screen (`followOrbShown`, Follow mode); otherwise the level is 0 and the table is not even read.
* Loudness by the gap: `OrbDrone.level` is 1.08 at 3 m and falls to 0 at 16 m as u^2.8 (u = how far from 16 m), a long curved tail, not a cut: at the orb's cruise gap (8.5-13 m) it is hardly heard (~0.12 at 10 m), and it swells clearly as it comes near (~0.35 at 7 m, ~0.65 at 5 m); at a catch or near catch (3 m or nearer) it is 8 % louder than the loudest of the rest (level 1.08) (the distance at which the orb is lost); the level glides (0.3 s) so changes never click. It also pans to the side the orb is on (up to +-40 % between the channels). The in-app audio switch and the system volume govern it like everything else.
* Tests: `OrbDroneTest` (seamless loop, no clipping, the beat, monotone level, pan). The levels (`MAX_LEVEL` 0.9, the curve) are estimates; nothing was compiled or run.
* Survive (4 Dec): the same drone. In the intro, while the red orb rushes past, by its gap and side exactly as in Follow. Once the red light is on the orb is behind him, unseen: silence (`OrbDrone.CHASE_BASE` 0), and a drone from the middle only when he hits a tree: it swells to full level with the light when he hits a tree (`Simulation.threat` jumps to 1 and decays over 1 s, the same value that flares the red light) and falls back with it. Test: `chaseDroneSwellsWithTheRedLightAndFallsBack`. Not compiled or run here.
* Tail and catch (4 Dec): the level is a core (0 at 16 m, u^2.8: hardly heard at the cruise gap, swelling near) plus a very quiet tail that eases out to nothing at 26 m with zero slope (`OrbDrone.TAIL_M`, 8 % of the level; so the sound never ends in a cut and the orb is faintly heard from farther). 1.08 at 3 m or nearer. During a catch and the run-off after it (`foCaughtT`, then `foRunT` 6 s easing out) the range grows by 4 m (core) and 8 m (tail) and it is up to 20 % louder, capped at 1.3 (x `MAX_LEVEL` 0.9, that is near full scale together with the forest: if it clips, lower the cap). Estimates; nothing compiled or run here.
* Louder catch, longer tail (4 Dec, later): the tail now eases out to nothing at 36 m (`TAIL_M`, was 26: +10 m, flatter, no cut); during a catch and the run-off after it the drone is up to 50 % louder (`RUN_LOUDER`), heard 10 m farther (`RUN_RANGE`), cap 1.8. As that is above full scale, the drone has its own soft limiter in the mix (`ForestAudio.soft`, tanh, round peaks instead of clipping; per sample only while it sounds). Estimates; nothing compiled or run here.
* The catch surge (4 Dec): at the catch itself and again when it sets off (the lens kick), for `OrbDrone.BURST_S` (0.3 s: a 0.04 s rise, a curved fall) the drone surges: 35 % louder on top of the level plus 0.25, so it is heard from a few metres off too (`OrbDrone.burst`). The cap is 2.2 (with the soft limiter in the mix). Test: `theCatchSurgeRisesFastAndEndsInPointThreeSeconds`. The 35 % is a guess: because of the limiter a plain 10 % would hardly be heard. Not compiled or run here.
* Cheaper, the same sound (4 Dec): the drone's table is built by rotating phasors instead of a `sin()` per partial per sample (the same values to ~1e-12, ~10x cheaper, `rotatedTableMatchesTheDirectSines`) and kept (`sharedTable`), so the audio thread's start does not wait on it and a restarted thread does not rebuild it; the limiter's `tanh` is a lookup table with interpolation (`OrbDrone.fastTanh`, error < 1e-4, `lookupTanhIsTheRealTanh`): two per sample while the drone sounds. Nothing to save in the look: the orbs are shared meshes drawn with a model matrix (and LOD), there is no per-frame mesh building. Estimates; not compiled or run here.
* Stereo, placed in space (4 Dec): the drone sits where the orb is, left or right of the runner's heading (`OrbDrone.pan` from the right-hand component of the vector to the orb). Equal-power pan (`leftGain` / `rightGain`: straight ahead 1 and 1, at the side ~1.4 on its side and ~0.2 on the other, reaching 80 % of the way so it never goes fully one-sided), and the far ear hears it up to 20 samples (~0.45 ms) later (`lagLeft` / `lagRight`: both ears read the same table, one a few samples behind: free). Smoothed over 0.3 s as before. In the Survive intro it swings round as the orb rushes past; with the red light on it comes from the middle. Test: `theDroneSitsWhereTheOrbIsInStereo`. Front and back are not told apart (a 34-280 Hz drone has no cue for it that a phone speaker or earbuds could carry). Not compiled or run here.
* Stereo made cheaper again (4 Dec): whether the drone sounds, and the two ears' read positions, are decided once per 1024-sample chunk instead of per sample (the level is constant within a chunk; the read positions just step on, no modulo per sample); when it is silent the drone's position does not even advance; straight ahead (equal gain and no lag) the table is read once and the limiter runs once. The sound is the same. Not compiled or run here.

## Smoother intro, escapes and less sticking (4 Dec, from the Stuck log)
Read: 6 runs (4 Follow, 2 Survive), Hard. What the log showed, and what changed (all by reading and numbers, nothing compiled or run here):
* **The intro's quick dodges.** The sideways give that keeps the intro orb off the trunks (and the Survive intro orb, which passes at ~30 m/s) followed its target through a rate limit (2.4 / 3.5 m/s): where the limit bit, the speed had a kink, which read as a quick, robotic sidestep. Now a critically damped spring (`introNudgeSpring`: natural frequency 3.0 rad/s, speed cap 1.8 m/s, acceleration cap 5 m/s^2 in the Follow intro; 3.6 / 2.4 / 8 in Survive, which passes faster): the speed is continuous, there is no overshoot, and a trunk that comes into range suddenly is eased into. Test: `introDodgeIsASmoothSpringWithoutOvershoot`.
* **Sticking.** In the run of 08:52 the orb had the way ahead at 0 m (free = 0) for 0.4, 0.2, 1.6, 0.3 and 2.7 s, with hardly any turn (om ~ 0): it slid along a trunk. Two gates held the bay check (which plans a way out) back: the quiet time after an escape (`foEscapeT`) and the first 6 s of the orb's life (`foAge`). Now they do not apply when the way is blocked outright (`FOLLOW_BLOCKED`, free < 3.5 m: the bay check works in the quiet time and from 1.5 s of age, and may repeat after 1.0 s instead of 2.0 s). Everything else is as it was; the wedge, loop and ghost checks stay as the safety nets.
* **Robotic escapes.** The escape path steered at 2.5 x the heading error, clamped at ~2.1 rad/s, with the turning rate allowed to change by 5 rad/s^2: a small error was a full-rate turn at once (the log: om = 1.9-2.2 for a second, three times in 15 s). Now the gain is `FOLLOW_ESCAPE_GAIN` 1.9 and the change `FOLLOW_ESCAPE_ACCEL` 4.0: the same top rate, reached over a longer, rounder ramp, so the arcs are more like a runner's. The ghost dash and the other steering are unchanged.
* **Not found.** The orb itself was never at a standstill in this log (its speed stayed 8-20 m/s, `free` 0 stretches were slides and ghost dashes); the run of 08:09 and the one of 08:52 end without an END line (the log stops: the game was left). The three catches of the run of 09:26 (20.8, 68.5, 100.0 s) were counted and each followed by the near-catch rule as designed.

## Lost orb, intro zig-zag (4 Dec, from the log of 10:44; estimates, nothing compiled or run)

- **Lost at ~17 s with no hit (10:27, 10:28):** he turned 65 deg in 1.5 s, the orb kept going along its line, ended abeam and then behind, and was lost at 34 m.
  The aim bend towards his heading (`FOLLOW_LEAD_MAX` 0.6 rad) now grows by `FOLLOW_LEAD_WIDE` 0.8 rad between a 17 m and a 26 m gap, so far from him the orb
  turns back in front of him. A turn episode neither starts farther than `FOLLOW_EPI_GAP` 19 m nor continues beyond 22 m.
- **Intro zig-zag:** the intro's look-ahead decided the side round a trunk from the sign of its lateral offset, which flips while the pass moves the base
  sideways. The side is now chosen once per trunk (when it comes in sight; on the line it goes the way it already leans) and kept for the whole intro
  (`Simulation.foIntroSides`, cleared at every start), so the pass is one arc.
- Tests: `introOrbKeepsOneSideRoundATrunk`, `orbIsNotLostWhenTheRunnerTurnsAway` (FollowBehaviorTest).
- Not changed (still to watch): the ghost passes (`GHOST escape` in a pocket right after the intro, 10:37 t=37.9) and the three escapes at t=6.6-10 of that run.

## Intro: dodge from a forecast (4 Dec, from the intro log of 11:21; estimates, nothing compiled or run)

- Reported: about half of the dodges were right; sometimes it pressed to the left although a trunk stood there too and pulled in front of him; sometimes it
  dodged for no reason. Cause: each trunk pushed on its own, judged from where the orb IS (out on the pass, 4-6 m to the side), not from where it will be.
- Now `introForecastLead` (Follow intro only; the Survive intro keeps the old per-trunk lead): the orb's path of the next 4 s is known (the pass in his frame
  plus his pace). Every trunk is checked at the moment the orb reaches it, at the sideways place it will be then. Candidate shifts (-2.8..2.8 m, 0.4 m
  steps) are scored over all the trunks at once; a shift counts only as far as the dodge spring can reach by then (1.8 m/s after 0.3 s): the intro must end
  ahead of him, and a sidestep it cannot make is no way out. Small shifts and the shift it already has are preferred (with no trunk on its path the shift is 0).
- The ring push close round a trunk and the hard `keepOrbOutOfTrunks` rule are unchanged. Max shift 2.2 -> 2.8 m (`INTRO_LEAD_MAX`).
- Test: `introOrbDodgesOnlyTrunksOnItsPath`. The per-trunk side memory (`foIntroSides`) now only serves the Survive intro.

### Intro dodge: side changes and a shorter pass (4 Dec, 11:27)

- Reported: it need not end ahead of him at any price (that forced a too-fast sidestep); it may be shorter; it should just rush past him: from the left it may go off
  to the right, from the right to the left.
- `introForecastLead` now also picks a forward shift (-6..+3 m, 3 m steps) beside the sideways one (now up to +-4.5 m, 0.5 m steps, so the pass can switch
  to his other side): the intro may end up to 6 m nearer to him than the usual 14 m; the normal steering then opens the gap. A shorter pass costs a little
  (so with nothing in the way it is the usual pass); while it is level with him it keeps 1.5 m sideways (never through the runner).
- The dodge spring is a bit stronger (top speed 1.8 -> 2.4 m/s, acceleration 5 -> 7 m/s^2; still critically damped, no overshoot). The Survive intro keeps its old values.

### Intro forecast follows his turning; calmer settling after the rush (4 Dec, log of 11:54; estimates, nothing compiled or run)

- The log (v829) showed the intro itself much better, but the orb passed within 0.4 m of trunk centres twice: he turned ~50 deg during the intro, and the orb sits in
  HIS frame, so it swept sideways with him through trunks the straight forecast had cleared. `introForecastLead` now forecasts in world coordinates: his heading
  keeps turning at his low-passed rate (`foOmega`, ~1 s time constant), the orb's pass (+ the chosen shift) is laid out along that curve, and every trunk is scored by
  the closest the orb comes to it over the next 4 s (not only at one crossing time).
- Settling: for ~3 s after the hand-over its turning rate is limited to 55 % and comes back as a ramp (a flee has the full rate at once), so it rounds trunks slowly and
  in good time and speeds up again into the flee.
- Not found in the log: the "through a trunk body where it could go round / stuck where it fits" cases (no hits or ghost flags in that run). If it recurs, send the log of such a place.

- The element viewer (developer settings) shows the Follow orb weaving through a grove with its drone: see `docs/element-viewer.md`.

## Intro: kürzer, simább ív a robogás után

- Az intró most `FOLLOW_INTRO_END` = 10 m-nél ér véget (volt 14), 3,3 s alatt (volt 3,9): amint az orb elhaladt mellettünk, a saját irányítása veszi át.
- A fakerülésnél (`orbLookAhead`) új költség, `FOLLOW_W_REVERSE`: ellenkező irányba fordulni, mint amelyikben épp ível, drága; így egy fa kikerülése után nem lendül vissza a következő fáért (cikázás), hanem megtartja az ívét. A `FOLLOW_W_STEADY` 0,5 → 0,8.
- Simább fordulatszám-változás: `FOLLOW_TURN_ACCEL` 3,0 → 2,2 rad/s², `FOLLOW_OMEGA_TAU` 0,25 → 0,32 s (a menekülés külön, gyorsabb határral megy: `FOLLOW_ESCAPE_ACCEL`).
- Teszt: `orbKeepsItsArcAmongTreesAfterTheIntroInsteadOfWeavingBackAndForth` (váltakozó oldalú törzsek, az irányváltások száma korlátos).

## Zsákutca-sorozat: a harmadik terv már átlép

Futásnapló (Survive, HARD): 7,5 s alatt négy kitérő-útvonal ugyanazon fa-csoport körül (76,8 / 79,2 / 82,0 / 83,8 s), és csak az ötödik lépés volt a fákon átmenő roham. Minden új terv nullázta a próbálkozás-számlálót, így a "harmadik próba → átmegy" szabály sosem teljesült. Most `pocketAgain` számolja az egymás utáni zsákutca-terveket (öböl- és körözés-észlelés): ha `FOLLOW_POCKET_WINDOW` = 3,5 s-on belül a `FOLLOW_POCKET_N` = 3. terv jönne, akkor tervezés helyett a fákon átmenő roham indul (a meglévő pihenő, `FOLLOW_GHOST_REST`, ezt továbbra is védi a két roham egymás után ellen). Ebben a naplóban a roham ~2 s-sal korábban, 82,0 s-nál indult volna.

## Lost while following; ghost through the trunk (5 Dec, log "2x is lehagyott")

Log: 4 Follow runs on HARD (v2.0.0 build 857). Two ended "the orb was lost (34 m)" while he was right behind it.

- **Cause of the loss.** The pace floor was `max(ratio, 1 + FOLLOW_CLOSE_PUSH x closeness)`: with closeness 0 (gap > 15 m) that is still 1.0 x his pace, so `FOLLOW_RATIO_MIN`
  and the "quiet help" (`foAssist`) never acted. After the catch at 32 s (Boost orb) the orb ran off to 23 m, then went at exactly his top pace (15.0 / 15.0, `x1,00`) for 80 s:
  the gap never closed. Run 15:57: a 25 m gap and one turn of his at t=118 s -> 34 m at t=121. Run 16:36: after a ghost dash 21 m, after a dodge 33.8 m, then 20 s at 33-34 m dead
  ahead of him (bearing within 10 deg) and the end at 34.0.
- **Fix 1, pace.** Far ahead the floor drops: `ease` = `FOLLOW_FAR_EASE` (0.10) over `FOLLOW_SAFE_GAP`..+`FOLLOW_FAR_SPAN` (15-24 m), plus `FOLLOW_RETURN_EASE` (0.08) over
  26-32 m. At 24 m it goes 0.90 x his pace (he gains 1.5 m/s at the top speed), near 34 m 0.82 x. Below 15 m nothing changed (the floor is his pace, plus the push near him).
  It still runs off far after a catch (`FOLLOW_CATCH_FAR`), it just comes back now.
- **Fix 2, the end of the run.** `followOrbLost`: past `FOLLOW_FAIL` (34 m) the run ends only if he is not after it: while it is within `FOLLOW_LOST_CONE` (60 deg) of his heading
  he gets `FOLLOW_LOST_GRACE` (3 s, it slows hard meanwhile); turned away from it, `FOLLOW_LOST_TURN` (0.5 s); past `FOLLOW_FAIL_HARD` (44 m) at once. If he turns away and does
  not look for it, it is still lost (his doing). Log tag `far-wait` while past 34 m.
- **Fix 3, an escape through the runner.** In the whole-run tests a planned way out was replanned three times in 0.5 s (the ghost rest, `FOLLOW_GHOST_REST`) while he closed
  from 10 m to 0.4 m; it went past him and was lost behind him. The rest no longer applies when he is about to reach it (`runnerTooNear` at `FOLLOW_GHOST_SWITCH`): it dashes.
- **Ghost through a trunk.** The dash ignored the trunks altogether (no push) and picked its heading by counting samples near trunks: it could go straight through the middle
  of one. Now see point 9 above. Measured over 56 whole HARD/NORMAL runs (90 s, a player who steers after it): steps with the orb's centre inside the bark during a dash
  600 -> 0 outside the pinned case (98 steps pinned, between touching trunks); ghost time 7709 -> 6307 steps; lost 1 -> 0; widest gap 34 -> 18 m.
- **Tests.** New: `farOrbLetsTheRunnerCloseIn` (every level, 25 m ahead at the top pace: under 19 m after 12 s), `lostOnlyWhenNotFollowing`, `ghostDashGoesBetweenTrunksNotThroughThem`
  (16 runs, no step in the bark unless pinned). `orbIsNotLostWhenTheRunnerTurnsAway` became `...AndBack`: he turns 65 deg away and then steers after it -> not lost; he never
  looks for it -> may be lost, but only past 34 m. The whole-run suite (`FollowBehaviorTest`): widest gap 27.7 -> 21.4 m, time behind him 15.2 % -> 0 % (sum over the runs),
  no run lost. The remaining failures of the suite are the same ones as before this change (too close at times, straight stretches on Easy, the intro sideways speed, the
  special worlds test); none is new.

## Zig-zag round a trunk after the intro; the Ghost orb "bounces" (5 Dec, logs "whats_this" and "Whattttttt", build 858)

- **Log 17:45:44 (Hard).** The intro handed the orb over with a trunk 2 m ahead (`free=2,0`). Its turning rate stayed at 0.00 for 0.7 s (every arc of the look-ahead ended
  at the same metre, and the gentle ones won the sum), it ran up to the bark (`free=0`), he closed to 6 m, and the dash went 70 deg aside (10 m to his left; he
  turned after it and hit a trunk). Then two planned ways out turned at up to 2.15 rad/s for 1.5 s: the trunk slide had swung it to the other side of the trunk
  from the planned way, and the pursuit went round the trunk to reach it ("irreális cikázás").
- **Fixes.**
  - The look-ahead charges for how deep an arc that ends at a trunk would go into its berth (`FOLLOW_W_DEEP`), and when every arc ends within
    `FOLLOW_CORNER_FREE` (4 m, or half a second of its pace) it is cornered and takes the sharp arc that gets farthest and only grazes (never one that swings
    it back at him).
  - It brakes for such a trunk (`FOLLOW_WALL_PLAN` / `FOLLOW_WALL_DEC` / `FOLLOW_WALL_MIN_V`): to the pace at which it would stop just short of the bark,
    never below 1.5 m/s, so its arc is tight enough. Only in its ordinary steering; braking on a planned way out was tried and doubled the dashes.
  - At the handover it looks ahead at once; the gentle start after the intro (`settle`) does not apply with a trunk close ahead.
  - On a planned way out the trunk slide no longer swings its heading (only head-on, and then to the side the way goes on); a way it cannot turn into
    is given up after `FOLLOW_PATH_GIVE_UP` (0.4 s, was 0.9). The escape turns a little less sharply (`FOLLOW_ESCAPE_TURN` 0.6 -> 0.45).
  - The dash never heads wider than `FOLLOW_GHOST_SWING` off the way it faces (the bark-free heading search could pick up to 90 deg).
- **Ghost orb (the runner's).** The simulation never stopped him (`collide` returns at once with the Ghost orb), but the camera did: `keepEyeOutOfTrunks`
  pushed his eye out of every trunk he went through, sideways, which looked like a bounce. Now it is off while he has the orb. And the orb does not run out
  while he is inside a trunk (`runnerInsideTrunk`, at most `GHOST_EXIT_MAX` = 1 s longer): ending there shoved him out and counted a hit.
- **Run log.** A new tag `pu=GHOST` / `FREEZER` / `SHOCKWAVE` / `BOOST` while he has a power-up, so a log shows when an orb was in his hands.
- **Measured** (56 whole Hard/Normal runs of 90 s, a player who steers after it; before -> after): steps under 3 m/s 734 -> 385, steps turning sharper than
  1.8 rad/s 1897 -> 169, dashes 60 -> 49 (6307 -> 4563 steps), dash steps in the bark 0 -> 0 (only when pinned), lost 0, widest gap 18 m. `FollowBehaviorTest`
  suite: ghost time 94 -> 52 s in all, closest approaches under 5 m in 11 -> 9 runs, widest gap 21.4 -> 19.8 m.
- **Tests.** New: `handoverInFrontOfATrunkGoesRoundIt` (a trunk 2 m in front of the orb at the handover, three offsets: no dash, under 3 m/s for less than
  0.25 s, well ahead of him after 3 s), `GhostPowerUpTest` (straight through a trunk with no push and no hit; it lasts until he is out). The suite's other
  failures are the same ones as before (too close at times, straight stretches, the intro sideways speed, the special worlds).

## It stopped in front of a trunk and he ran past it (5 Dec, log "here", build 859)

- **Log 18:40:53 (Hard).** Right after the intro (t=4.5) the orb was inside a trunk's berth: every arc of the look-ahead was free for 0 m (`free=0,0`). The new
  braking for a trunk ahead (previous change) took it to 1.5 m/s and held it there for ~4 s (`ov=1,5(x0,17)`, `om` ~0). None of the checks saw it: the bay
  check needed it to go faster than 6 m/s, the wedge check compared it with its own (low) pace, so it moved "as meant". He ran past it at 1 m, it was
  behind him (`BEHIND`) and lost at 38.9 m.
- **Fixes.**
  - It brakes for a trunk only while its best arc has some room (`FOLLOW_WALL_ROOM` 0.5 m) and for `FOLLOW_WALL_TIME` (0.8 s) at most in a row.
  - The bay check counts it as "going at speed" by his pace as well as its own (`max(fov, runner) > 6`), so a braked orb in a bay plans its way out.
  - A safety net for any cause: slower than half his pace (`FOLLOW_CRAWL_RATIO`) for `FOLLOW_CRAWL_TIME` (0.6 s), outside a catch, and it plans a way out
    (or dashes when he is about to reach it).
- **Tests.** `FollowBehaviorTest` whole runs now also fail on a crawl: under half his pace for more than 1 s (`crawl=` in the printed line). Measured: no
  run crawls longer than 0 s now (56 whole Hard/Normal runs, with and without the runner's Ghost orb; also a replay of this run's steering from the log,
  41 intro variants). Suite: closest approaches under 5 m in 9 -> 5 runs, widest gap 19.7 m, none lost; the remaining failures are the old ones.

## Caught, run past, and lost out of sight (5 Dec, log "LastTimeLog", build 860)

- **Log 20:04:31 (Hard).** He caught the orb with the Boost orb at 65.2 s (gap 2.9 m). He was going 1.25 x his pace (~19 m/s, the log's `v` shows the pace without
  the Boost), the orb only 15.6 m/s: before the catch it is held at 1.04 x his normal pace (so he can catch it), and after it, it sped up at 3.5 m/s^2 at most
  and even braked for a trunk 11 m ahead (the braking of the previous change, `free=11`). He ran through it at 66.1 s (gap 0.3 m) and past it. Then two
  planned ways "straight away along the line from him" (from behind him that line points back or aside) and the run off after the catch sent it 33 m to his
  side, out of his sight; 34 m and the run was over at 72.7 s. The second run (20:05:50) had a normal catch and run off.
- **Fixes: it cannot be run past.**
  - At the catch it takes his real pace (Boost included) at once; the jump is hidden by the glitch of the catch.
  - The guard: in front of him and nearer than `FOLLOW_GUARD_GAP` (6 m), unless it is his to catch, it goes `FOLLOW_GUARD_RATIO` (1.12) x his real pace,
    speeding up at `FOLLOW_GUARD_ACC` (8 m/s^2, the test limit for a runner-like change of pace), with no braking for anything; on a planned way as well.
  - The braking for a trunk (`walled`) only when it is cornered, never with him near, never in or right after a catch.
- **After a catch: straight first, then winding.** While it slides apart and for `FOLLOW_RUNOFF_STRAIGHT` (1.8 s) of its run off its "away" is his heading,
  the route's turns are cut to `FOLLOW_RUNOFF_WISH` and the turn episodes wait: he sees where it went. Over `FOLLOW_RUNOFF_EASE` (0.8 s) its winding comes
  back for the rest of the run off (`runOff` 1 -> 0, no step). Its "away" heading is never more than `FOLLOW_AWAY_MAX_OFF` (60 deg) off his heading, in the
  steering, the planned ways out and the dash alike (`orbAwayHeading`): beside him "straight away along the line" pointed out sideways. (Tried and compared
  in the playtest: straight for the whole run off with 40 deg was clear but tame; the old winding right after the catch could lose him.)
- **Fixes: never turned back, never left beside or behind him.**
  - Beside or behind him (`orbRegaining`: less than 2 m ahead, or more than 75 deg off his heading) it aims at a point 14-30 m ahead of him on his way, on
    its own side, at 1.2 x his pace at least: it overtakes him on its side, never across his face.
  - A planned way out never leads farther back along his way than `FOLLOW_PATH_BACK` (1.5 m) and is given up once it has turned the orb more than
    `FOLLOW_PATH_MAX_OFF` (75 deg) off his heading (unless it already faced aside when it was planned). In the tests a way round a trunk turned it 170 deg in
    0.6 s, from 14 m in front of him to behind him.
  - The cornered sharp arc of the look-ahead pays for turning off his way.
  - Pinned outright (`FOLLOW_PIN_WINDOWS` wedge checks in a row, ~1 s, with no planned way younger than 1 s) it dashes at once, turned to its way first;
    and it counts as crawling when it really gets on at less than half his pace, whatever its pace says (`foSlowWin`): in the tests it was held fast
    against a trunk at "17.8 m/s" for 3 s while one planned way after another was given up.
- **Tests.** `followOrbCannotBeRunPast` (Hard, top pace, 12 seeds: just caught with the Boost orb, or 4 m in front of him with nothing in his hands, he
  steers straight at it for 4 s): it is never behind him (least ahead 0.7 m). `afterACatchOrOvertakeItComesBackInFront` (Hard, top pace, 10 seeds): never
  lost; running off straight after the catch never more than 70 deg off his heading (18 deg at most); beside or behind him it is in front again within
  5 s with a runner who steers after it (4.2 s at most). Whole runs: time behind him 0 %, no run lost, ghost time 52 -> 23 s, closest approaches under 5 m
  in 5 -> 4 runs. The suite's other failures are the old ones (too close at times, straight stretches, the intro sideways speed, the special worlds).

## A dash through a trunk where it could have slipped between two (6 Dec, log "Escape_Noreason" + video, build 863)

- **Log 07:49:46 (Hard), ~980-1010 m.** In a thicket (`free=0`) it planned a way out at 73.8 s, he closed to 7 m and it dashed at 74.0 s. The very first
  wedge check of the dash counted it as pinned (`ghost-through` from the first sample): that check's window still held the slow going *before* the dash,
  and the bar was 45 % of its pace. So it went through the wood, and stayed in that mode for the whole dash (1.8 s, to 75.8 s). The video shows it
  half inside a trunk at 985 m. All the other dashes of the run slipped between trunks (`ghost`).
- **Fixes.**
  - The wedge check starts afresh when a dash starts (`foStuckT`, `foPx/foPz`).
  - Pinned in a dash (`FOLLOW_GHOST_PINNED`, 30 % of its pace in a window): first it aims again from where it is (`ghostHeading`, the same choice of the
    line through the least bark); only pinned once more does it go through the wood (`foGhostPinN`).
  - Through the wood only while it is in the bark: out of it for `FOLLOW_GHOST_OUT` (0.1 s), it slips between the trunks again (`orbInBark`).
- **Measured** (56 whole Hard/Normal runs): dash steps with the orb's centre in the bark 63 -> 9 (all of them where the trunks touch), deepest 82 % -> 38 %
  of the bark radius. `ghostDashGoesBetweenTrunksNotThroughThem` now also counts the pinned steps: through the wood at most 1 % of the dash (it was 0 of
  1331). The other failures of the suite are the old ones.

## v11: v7 is the ordinary run; the finer model is for escapes only (6 Dec)

Base: v7 (the playtest: its ordinary running, "when it just calculates and goes", was already very good; it was more playful because it had less room that was
safe). v8's through-mode core is kept (a dash pinned twice never goes through the middle of a trunk). The v9/v10 refinements (the core as the only wall,
smaller berths, gentler turning, a wider no-overtaking guard) are no longer the orb's general running norm. They form an **escape (soft) mode**
(`foSoftT` / `foSoftK`, `orbWall`) that is on only:

- **after a catch, while the orb is still near the runner** (`FOLLOW_SOFT_GAP` 18 m; the catch slide and the run off, `foCaughtT` / `foRunT`);
- **when it is wedged**, in a bay, crawling, pinned or going round in circles: **the first thing it tries** (`softFirst`), before a planned way out and before
  the dash: the soft mode comes on at once (`FOLLOW_SOFT_TIME` 2.5 s at least) and it looks again; where a way ahead is free (`FOLLOW_SOFT_FREE`), that is all:
  a gap between two close trunks is a way through, no planned way, no dash. Only if it finds none does the old chain follow (planned way out, then the
  dash), now with the soft walls;
- on a planned way out and in a dash (they hold it on), plus `FOLLOW_SOFT_HOLD` 0.6 s after.

| | ordinary run (v7) | soft mode |
|---|---|---|
| wall of a trunk | collision edge (bark + 0.16 m) + berth | core, `FOLLOW_CORE` 0.80 of the bark radius, + berth |
| hard berth | `FOLLOW_CLEAR` 0.70 | `FOLLOW_SOFT_CLEAR` 0.45 |
| look-ahead berth | `FOLLOW_MARGIN` 0.80 | `FOLLOW_SOFT_MARGIN` 0.50, plus the comfort cost (`FOLLOW_COMFORT` 1.10, `FOLLOW_W_COMFORT`) |
| planner berths | 0.70 / 0.48 / 0.30 | 0.60 / 0.45 / 0.30 (outside the core) |
| dash berth | `FOLLOW_GHOST_CLEAR` (bark + 0.06) | `FOLLOW_SOFT_GHOST_CLEAR` 0.10 outside the core |
| arcs | 11 | 13 (two more gentle ones), `FOLLOW_SOFT_W_GENTLE` 1.2 |
| turning in the open | `FOLLOW_OPEN_TURN` | also `FOLLOW_LAT_ACC` / pace (12 m/s^2; 18 with room) |
| swing from a touched trunk | 1.2 rad, 1.8 rad/s | `FOLLOW_SOFT_SNAP_MAX` 0.6, `FOLLOW_SOFT_SNAP_RATE` 1.0 |
| cannot be run past inside | `FOLLOW_GUARD_GAP` 6 m | `FOLLOW_SOFT_GUARD_GAP` 8 m |

The mode comes in at once (so the orb is never shoved) and fades out over `FOLLOW_SOFT_OUT` (1/s): the walls and the berth widen gradually. With the soft
mode off, `orbWall` is exactly v7's `collisionRadii + berth`; the ordinary run is v7's. The intro never uses it.

- Tests: `followOrbOrdinaryRunKeepsV7Walls` (no soft mode, v7's berth in a plain run), `followOrbCatchRunUsesTheSoftModeOnlyWhileNear`, and the cusp test
  also checks that the soft mode is tried before any planned way. The through-core tests are v8's. The wall helpers of the tests (`orbHardE`, `orbTrunkE`,
  `hardE`) follow the wall in force.
- Written without a Kotlin compiler: run `./gradlew testDebugUnitTest`.

## 3.0.0 review (Base speed + Speed change)

A top-to-bottom pass over the orb on the faster 3.0.0 levels (Hard top pace 17.5 m/s, start speeds 8.8 / 9.4 / 10.2). The suite went from 13 failures to none.

- **Run past in a dash (Hard, top pace).** A dash pinned once first re-aimed and only a second pinned window let it through the wood; at his top pace he ran
  through and past it in that time. Now, with him about to reach it (`FOLLOW_GHOST_REAIM_TTC` 0.9 s), it goes through the wood at once, only out of that bark.
  So 1–3 % of the dash steps are "through the wood" (the test allows 4 %): the slip between two trunks the playtest asked for.
- **Intro handover too close.** `INTRO_LEAD_FWD_MIN` -6 → -3: the intro ends ≥7 m in front of him (it handed over at 5 m on the faster starts).
- **Long straights.** Big swings come sooner (`FOLLOW_BIG_PAUSE` / `_SPAN` 3 s, the first at `FOLLOW_BIG_AGE` 6 s, not 12 s); while a swing is on and the orb
  is in his sight, the pull straight away from him is cut (`awayCut` in `orbLookAhead`: big swing by `FOLLOW_BIG_PULL_CUT`, small one by half), so the route
  no longer cancels the swing. A turn-episode weight of 2× was tried and dropped: it led the orb into a pocket on Easy (he came to 2.3 m).
- **Turn episodes are flown.** An episode's (low-passed) turning rate `foEpiW` now goes straight into the steering goal in the open (`epiK`: fading out
  from 28 to 22 m of free way). Through the look-ahead alone it was mostly lost (its steadiness and gentleness costs kept the arc straight): the orb flew a
  dead straight line through 12 % of an Easy run while it was "turning off". Turning the same way as the plan (or the plan straight) the larger rate wins;
  against the plan (a trunk to round) the plan alone steers: added, it led the orb into the wood on Hard.
- **Open-stretch weave.** Between episodes and in an episode's hold on its new heading, in the open (`foFree` > 24 m, gap > 11 m, in his sight, no flee /
  escape / run-off / intro) its turning rate gets a light sine (`FOLLOW_WEAVE` 0.2 rad/s, `FOLLOW_WEAVE_PERIOD` 3.4 s: ±6°, ~0.5 m sideways). It fades in
  with the free way and the gap, so near trunks and near him only the plan steers. (A wider weave, from 20 m free, brought the Easy close-approach back.)
- Result: Easy straight ~20 % (limit 22 %), no straight stretch over 2.5 s; the whole suite green four times running, and the 72-run sweep (3 levels × 6
  seeds × start/top pace × lazy/lively runner) has no close approach, no loss and no trunk.
- **Tests brought up to 3.0.0:** the levels' start speeds, the golden secret of `specialWorlds`, `OrbDrone` far level, the intro's sideways speed (5 m/s at the
  faster start), the in-trunk count ignores the wall boundary (e = 0.99999).
- **Cost:** no new per-frame allocation; the dash heading search (`ghostHeading`) runs only at a dash start or re-aim. The renderer caches uniform locations;
  nothing to cheapen there.

## Ghost power-up: the orbs are seen through the wood

With the runner's Ghost on, the trees are see-through (two-pass ghost trunks), but the power-up orbs and the Follow orb behind them were hidden: the
trunks' depth pass still covered them. Now, **only while the Ghost is on**, `GameRenderer.drawFlowOrbs` draws the spheres once more with
`glDepthFunc(GL_GREATER)` (only the parts the wood hides) and `orbHaloXray` does the same for their halos (`bOrbHalo`), at the x-ray strength
`ghostXray(ghostK, powerUp, powerUpTime)` × `XRAY_ALPHA` 0.85:

- 1 when the Ghost is fresh, dimming to `GHOST_XRAY_END_DIM` 0.35 as the effect runs out, and multiplied by `ghostK`, the trees' own fade over the last
  1.6 s: the orbs fade away together with the see-through wood, never pop off;
- 0 without the Ghost: no orb is ever seen through a trunk otherwise. Not in the day gate's mirrored world (`mirrorPass`).
- Test: `GhostPowerUpTest.orbsAreSeenThroughTheWoodOnlyWithTheGhostAndFadeAway`. The GL part itself needs the APK to be checked.

## 4.0.0: cornered with the runner a second away (the "beragadt" log)

The log (Hard, 17.5 m/s, t = 119 s): a planned way out led the orb into a pocket between two trunks that touch (a 2 m and a 0.6 m trunk at 2.5 m
from each other). The way ahead was blocked (`free` 0 m) and the orb slid along the bark (~10 m/s sideways and back, so the wedge check, which counts
plain distance, saw it "moving"). The wedge check also needs a full window and tries a planned way first: for 0.5 s nothing happened, he closed from
11 m to 2 m, ran into the trunk and the run ended with the 5th hit. A replay of the log (the world is deterministic: the runner's logged places, the
orb started from its logged place) reproduced it.

- **Cornered check, every step** (before the wedge check): way ahead blocked (`foFree` < `FOLLOW_BLOCKED`), getting on **away from him** slower than
  half his pace (`FOLLOW_CRAWL_RATIO`) for 0.1 s+, and he reaches it within `FOLLOW_CORNER_TTC` 1.0 s → the dash at once (forced).
- The cornered dash **turns to its line on the spot** (in the dash's glow): flying round to it at its turning rate it went on along the bark and was
  pinned by the next trunk 1.4 m on (the replay).
- With him within `FOLLOW_GHOST_REAIM_TTC` 0.9 s **and** the dash's best line blocked by bark within `FOLLOW_CORNER_LINE` 2.5 m (`ghostLineBlocked`), it
  goes through the wood at once (only out of that bark, as any through-mode).
- Replay of the log: the closest approach from the stuck moment 2.0 m → 6.1 m; a synthetic test of the same pocket (24 approach angles and distances):
  never under 7.7 m. The 72-run sweep stays clean; the suite is green three times running.
- Tests: `ghostDashGoesBetweenTrunksNotThroughThem` allows at least 15 through-steps (a few dashes are a small sample); the intro pass test allows
  2.15 m (2.08–2.19 m in ~3 % of the random starts, where the drift to the end lane crosses his line; an attempt to widen it kinked the sideways
  acceleration and was dropped); the tree store test tolerates the store being emptied during the calls (it depends on the tests before it).
- The run log now carries the orb's own place and heading (`o=`, `oh=`) on every Follow line, so a stretch can be replayed exactly; and the build and the
  date-time are always recorded (see docs/run-log.md).

## 4.0.1: less winding, not always into the trees, never lost after a catch (the run log of 9 Dec, 05:13)

- **Lost after a catch (Hard, Boost orb).** The run off after the 2nd catch went at 1.3 x his boosted pace (30 m/s) with a floor of his boosted pace,
  whatever the gap; the catch's kick (`foBoost`) multiplied in; when his Boost ran out it went on at its boosted pace (it slows at 5 m/s2). Then, with him
  turned 40 deg off, it "regained" at 1.2 x his pace. 3 m → 34 m in 4 s: lost.
  - Run off aim at most `FOLLOW_CATCH_MAX_GAP` 22 m; its pace is set by the gap alone and brakes in time: at most `FOLLOW_RUNOFF_BRAKE` 2.5 m/s2 worth
    of closing speed above his pace (`sqrt(2·a·err)`), past its aim it eases below his pace; the end of his Boost within the next second is foreseen.
  - Farther than it wants to be (gap > aim + 2 m, not fleeing) it may brake at `FOLLOW_FAR_DEC` 10 m/s2.
  - The "regain" sprint fades out from `FOLLOW_SAFE_GAP` over 6 m to the far pace.
  - Test `theRunOffAfterACatchNeverLosesIt` (Boost ending mid-run-off, none, full): under 26 m. Replay of the log: 28 m at most, then back to 21 m.
- **Winding −10 %** (`FOLLOW_SWAY` 0.41, `FOLLOW_EPI_RATE` 0.36, `_MIN` 0.25, `_SPAN` 0.18, `FOLLOW_BIG_MIN` 0.45, `_SPAN` 0.27, `_RATE` 0.54,
  `FOLLOW_WEAVE` 0.18). The straightness test's limit goes with it: 26 % (was 22 %).
- **Not into the trees every time: the open-way taste.** In spells of 5–10 s (55 % of them) a way that keeps `FOLLOW_OPEN_BERTH` (1.6 x the margin
  wall) clear of every trunk is worth up to `FOLLOW_W_OPEN` 1.4 more in the look-ahead (a free way is worth 8): it takes the open when there is one; in
  the other spells it threads between the trunks as before. Off in a flee, an escape and the intro. The sequence is fixed per run (from its route phase).
- **The cornered check also covers a planned way out that does not get it on** (`foPathN > 0`): the sweep had it crawl along a 27-point way while he came
  from 10 m to 3.6 m.

## 4.0.2: Boost +30 %, a dash with him right behind

- `BOOST_FAST` 1.35 → 1.30 (the playtest). Tests read the constant now (`SimulationTest` Boost distance, `TouchSteerTest`).
- With the slower Boost the run-past test found a dash that started 3 m ahead of him (from an escape way) and turned to its line at its turning rate,
  standing at the trunk it was facing for 0.3 s: he went past. Now **any** dash with him within `FOLLOW_GHOST_REAIM_TTC` turns to its line on the spot
  and, if that line runs into bark within `FOLLOW_CORNER_LINE`, goes through the wood at once. `ghostHeading` also prices a heading that would not keep it
  ahead of him along his way (`FOLLOW_GHOST_PAST_W`, from 10 m ahead on).
- `theOrbSwingsBiggerAfterALongStraight`: 10 s (was 9 s), with the winding cut by 10 %.

## 4.0.3: the levels' pace

The top pace −5 % and a slower climb (`accel`: the metres per +1 m/s), the start paces kept:

| Level | Start | Top (was) | accel (was) |
|---|---|---|---|
| Easy | 8.8 | 13.2 (13.8) | 165 (155) |
| Normal | 9.4 | 14.8 (15.6) | 130 (120) |
| Hard | 10.2 | 16.6 (17.5) | 100 (90) |

Hard reaches its top at ~640 m (was ~660 m); with the Boost (+30 %) 21.6 m/s (was 22.75). Why: at 17.5 m/s the Hard runs in the logs ended on 5 hits, and
the orb, which must stay faster than him, had little room to find its way among the trunks. Tests: the levels' values; the straightness test's longest
straight stretch 3 s (was 2.5 s: at the lower pace the same stretch of way takes longer, and the winding is 10 % less).

## 4.0.4: a little more lenient near a catch (the run log of 9 Dec, 13:59)

The playtest: near a catch it wound between the trunks and fled beautifully - too well: the catches came only with a crash, and it dashed (ghost) and
bounced off the bark again and again. Loosened a little, the rest untouched:

- **With the Boost on it is a bit easier to catch:** its pace cap `FOLLOW_BOOST_RATIO` 1.04 → 1.00 of his normal pace, and he has it from
  `FOLLOW_CATCH_GRAB` 3.5 m (was 3.0).
- **No dash then:** with the Boost on, armed, and him within `FOLLOW_CATCH_LET` 1.2 s, `startGhostEscape` does nothing: it lets itself be caught.
- **Near a catch it likes the open** (in a flee too): the open-way taste (`FOLLOW_W_OPEN`) in full from `FOLLOW_CATCH` + 6 m inwards, and always with the
  Boost on. Threading between the trunks with him close behind made him swerve into the trees and pocketed the orb.
- A chase harness (40 starts per level, Boost on, 10 m behind, a bot steering straight at it): every one caught, 0.2–0.3 s sooner (Hard 1.5 → 1.3 s),
  dashes 16 → 3. Without the Boost nothing changes: it cannot be run past (`followOrbCannotBeRunPast`), the 72-run sweep stays clean.
