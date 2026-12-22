# Weave Racer

Glass orbs racing over seven courses: through woods, dunes, gorges and canyons, down a mountain, up through caverns and round loops. Against the computer, or against your friends, phone to phone.
The terrain itself is the track: slopes, crests and drops are real, and what you see is what you roll on.

## Playing
- **Pick a course:** swipe the cards on the start card; the one on show is raced. Forest Loop, Wave Hopper, Gorge Run, Canyon Run, Mountains, Underground Ascent, Rollercoaster (`docs/world.md`).
- **Your orb:** pick its colour in the settings (5 colours, each with a hum of its own): the other players see and hear it, and the launcher icon takes it too.
- **Race:** tap beside the card. Three computer orbs start with you (Easy / Normal / Hard). Steer by tilting the phone (or by touch, in the settings); the right side of the screen speeds up, the left side brakes. Violet lines are the edges of the way, arrows show a fork before it comes, a bright bar is the lip of a jump.
- **Camera** (settings): Far (the default), Close, or Woodland (the eye in the orb).
- **Multiplayer:** in the menu, Multiplayer. Set your name; **Share my link** sends your link to a friend (any app). They open it, or
  paste the whole message in **Add friend**: you are friends on both phones. A green dot means the friend's game is open now. Tick one or
  more friends and **Challenge**: they get an invite (Accept / Decline). When everyone has answered (or you press **Start now**), the race
  starts on all phones at the same moment, with the countdown. Everyone sees everyone else's pod live on the same course; the board on
  the right shows the order. A race with friends cannot be paused; **leave** (or Back) quits it.

## How the multiplayer works
No account and no server of our own, the same way as OurPlace: the phones talk directly over a WebRTC data channel; they find each
other through encrypted signalling on public Nostr relays (wss://relay.damus.io, nos.lol, relay.primal.net). Your link carries your
friend code (a 20-letter secret); rooms are derived from codes (your inbox, one room per pair of friends, one per race), and the relays
see only ciphertext and a hash. In a race each phone sends its pod's state 30 times a second as 48 bytes on an unreliable, unordered
channel (a late state is worthless: nothing waits for a lost one); the other pods are drawn 0.1 s in the past, blended between two
states, and carried on along their speed when a state is late. The start is set by the host in its own clock; the others measure their
clock against it (ping / pong, the quickest round trips) and start together. When two phones cannot reach each other directly (e.g.
both behind a carrier's NAT), the messages go over the relays instead, states 2.5 times a second: playable, less smooth. A TURN server
(TURN_URLS / TURN_USERNAME / TURN_CREDENTIAL repository secrets) fixes that. Details: `docs/multiplayer.md`.

## Building
The APK is built by GitHub Actions (`.github/workflows/app-build.yml`) after every commit to `main`, and published as a release; the
game updates itself from the releases of the repository it was built in. Signing as in OurPlace: on the first run the workflow makes
the game's own key once and keeps it, encrypted, on the `signing` branch (with its password in `keystore.pass` there, unless an
`ANDROID_KEYSTORE_PASSWORD` secret is set); every later build is signed with it. **Do not delete the `signing` branch**: with a new
key the installed game cannot be updated. Nothing has to be set up for the first build. Version: the `VERSION` file.
Only 64-bit ARM phones (arm64-v8a).

## Code
Kotlin, OpenGL ES 3, Jetpack Compose; the engine under it is Woodland Weave Run's (`docs/woodland-base.md`).
- `world/` – the course engine: courses as data, terrain, solids, collision, placement (`docs/world.md`). Pure Kotlin, portable.
- `sim/OrbMotion.kt` – how an orb rolls, flies and holds on; `sim/CameraRig.kt` – the camera; `sim/Race.kt` – the race, the computer orbs, laps, standings (`docs/race.md`); `sim/Remote.kt` – a friend's orb.
- `gl/CourseRenderer.kt`, `gl/CourseShaders.kt` – the course on the GPU; `gl/GameRenderer.kt` – the frame, trees, orbs, light, effects.
- `audio/OrbVoices.kt` – the hum of every orb, in space.
- `net/` – friends, invites, the start, the states (`docs/multiplayer.md`).
- `GameEngine.kt` – ties them together; `ui/ForestUi.kt`, `ui/CourseCards.kt` – the screens.

Tests (pure JVM, `./gradlew testDebugUnitTest`): `CourseWorldTest` rides every course, `CameraRigTest` flies the camera over them, and the rest.
