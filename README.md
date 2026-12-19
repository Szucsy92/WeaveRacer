# Weave Racer

Glass orbs (once twin-engine hover pods), a metre over the floor of a misty forest, three laps through the trees: against the computer, or against your
friends, phone to phone.

## Playing
- **Your orb:** a chase camera rides behind and above it (never into the crowns); pick its colour in the settings (5 colours): the other players see it, and so does the launcher icon (Woodland's trees with an orb of your colour between them; it changes when you leave the game).
- **Free ride (default):** an endless open world – hills, ramps to jump, canyons, tunnels through rock, waterfalls, lakes to skim
  and glass tubes under them, sparse trees. No laps, no rivals: just ride. Details: `docs/world.md`.
- **Race:** the course race below (pick it in the menu).
- **Single player (Race):** tap beside the menu card. Three computer pods start behind you (their pace and lines follow the difficulty:
  Easy / Normal / Hard). Steer by tilting the phone (or by touch, in the settings). Stay in the lit corridor, hit the yellow boost pads
  (+32 % for 2.4 s), keep off the trunks: a crash bounces you off and takes two thirds of your speed. After the finish line the result
  shows every pod's time.
- **Multiplayer:** in the menu, Multiplayer. Set your name; **Share my link** sends your link to a friend (any app). They open it, or
  paste the whole message in **Add friend**: you are friends on both phones. A green dot means the friend's game is open now. Tick one or
  more friends and **Challenge** (in Race) or **Ride together** (in Free ride): they get an invite (Accept / Decline). When everyone has answered (or you press **Start now**), the race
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
key the installed game cannot be updated. Nothing has to be set up for the first build. Version: the `VERSION` file (now 0.2.0).
Only 64-bit ARM phones (arm64-v8a).

## Code
Kotlin, OpenGL ES 3, Jetpack Compose; the engine is Woodland Weave Run's (`docs/woodland-base.md`).
- `sim/Race.kt` – the course, the pods' physics, the computer pods, laps, standings; `sim/Remote.kt` – a remote pod's buffer and blend.
- `net/Protocol.kt` – codes, links, rooms, messages, the 44-byte state, the clock (pure, tested); `net/RaceNet.kt` – friends, invites,
  the start, the race room; `net/Transport.kt` – the WebRTC link with its two channels and the relay fallback; `net/NostrSignaling.kt`,
  `net/RoomCrypto.kt`, `net/Schnorr.kt` – the signalling (from OurPlace).
- `GameEngine.kt` – the race camera, events, the multiplayer start and the states in and out; `gl/GameRenderer.kt` `buildRace` – the
  course and the pods drawn in light; `audio/PodEngine.kt` – the engines' sound; `ui/ForestUi.kt` – the menu, the multiplayer card,
  the invite, the race HUD and the result.

Tests (pure JVM, `./gradlew testDebugUnitTest`): `RaceTest`, `RivalsTest`, `ProtocolTest`, `PodEngineTest`, plus the engine's own.
