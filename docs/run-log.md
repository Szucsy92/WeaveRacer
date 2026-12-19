# Run log (diary of every run)

Settings -> tap the version number five times -> Developer settings -> **Run log** (off by default; while it is off nothing is recorded) -> *Save .txt* (the system's "save as" asks where) / *Clear*. The diary is kept in the app's own file (`run-log.txt`, it survives
closing the app) and holds the latest runs (the oldest are dropped past ~400 KB, about 20 Follow runs). Nothing leaves the phone by itself.

Every start of a game opens a block:

    # Woodland Weave Run - run log, saved 2026-12-08 22:10:05 v4.0.0(935), 3 runs, 120 KB
    === RUN 2026-12-08 22:06:30 v4.0.0(935) mode=FOLLOW level=HARD treeGap=0.69 accel=90.0 startSpeed=10.2 maxSpeed=17.5 plan=1 side=-3.6
    t=12.25 d=103 v=9.8 h=+12 | gap=17.5 ahead=17.2 side=-3.1 brg=-10 ov=10.4(x1.06) beh=DRIFT om=+0.12 free=24.0 hits=0 o=(-3.4,-120.0) oh=+20 me=(-1.0,-103.0) w=+4 tr=-
      t=14.0 [22:06:45] BEHAVIOUR DRIFT -> FLEE gap=11.0
      t=31.2 [22:07:02] HIT #1 at (123.0, -456.0) orb gap=9.8
      END t=47.0 [2026-12-08 22:07:18 v4.0.0(935)] distance=563 m hits=5 reason: too many hits (5) closest sampled orb gap=7.1 m

**Build and date-time (4.0.0):** the build (`vVERSION(build number)`, the GitHub Actions run number) and the wall-clock date-time are always recorded: on the
`=== RUN` header, on the `END` line, the time of day on every event line (`[22:06:45]`), and on the first line of the saved file. The saved file's suggested
name carries them too (`woodland-run-log_v4.0.0-935_2026-12-08_22-10.txt`).

A Follow line (4 a second; other modes 1 a second, `t d v h hits`):
- `t` seconds of the run, `d` metres, `v` runner pace (m/s), `h` his heading in degrees (+ = to the left).
- `gap` distance to the orb, `ahead` how far in front of him along his heading (negative = behind), `side` + = to his right,
  `brg` bearing of the orb from his heading (+ = left, the same as the edge glow).
- `ov` orb pace (and its ratio to his), `beh` WIND / DRIFT / FLEE, `om` its turning rate (rad/s), `free` how far its look-ahead found the way free (m).
- `o=(x,z)` the orb's own place and `oh` its heading (degrees; since 4.0.0: a stretch of the log can be replayed from them).
- `me=(x,z)` his place, `w` his turning rate (deg/s, + = left) and `tr=edge/bearing` the nearest trunk within 5 m in front of him (edge distance in m, bearing in degrees,
  + = to his left; `-` = none). While a trunk is that near the lines come every 0.1 s, so that his whole dodge is on record.
- Tags at the end: `TOWARD` (the orb is heading back at him, within 30 m), `BEHIND` (more than 3 m behind him), `intro`, `esc` (escape path), `ghost` (slipping between trunks),
  `ghost-through` (pinned between touching trunks: through the wood), `far-wait` (past 34 m, the grace before the run ends; see docs/follow-orb.md). `pu=GHOST` (or `FREEZER`, `SHOCKWAVE`, `BOOST`): the power-up he has.
- Events between the lines (each with the time of day): behaviour changes, escape / ghost escape, the lens kicks (`INTRO kick` as it passes him at the start,
  `NEARLY CAUGHT`, `CATCH kick` as it runs off after a catch; since 4.0.5 named apart), catches, hits, the end of the intro, the end of the run and why.

To read a video against it: the `t=` of the moment (the distance counter `d` is on the screen), then the lines just before: `brg`, `ahead`, `beh`, `om`.
