# Multiplayer (Weave Racer 0.2.0)

## Who and whom
- `NetStore` (SharedPreferences "net"): device id (12 letters), name, friend code (20 letters, ~100 bits), friends (code + name).
- Your link: `weaveracer://friend#<code>~<name>`. `parseFriend` reads it back from any text (a pasted message) or a bare code.
- Rooms (each one's token gives the relay topic hash and the AES-256-GCM key, `RoomCrypto`, salts `weaveracer/v1/...`):
  - `inbox:<your code>` – friend requests come here. Adding a friend sends a request into their inbox a few times over 20 s (the relay
    events are ephemeral: it has to arrive while their game is open); at every start the game knocks on each friend's inbox again, so
    a missed request is made up for. A request adds the sender on the other side.
  - `pair:<both codes, sorted>` – one per friend, joined while the game is in front: the friend is online when they are in it; invites,
    answers and take-backs go here, on the link and as relay broadcasts (so they reach a phone with no link yet).
  - `race:<id>` – one per race (the id is the invite's secret).

## A race
1. The host invites (`inv`: id, laps, difficulty, course, its name and device) a few times over 20 s until answered.
2. Each friend answers (`ans` yes / no). Saying yes joins the race room and starts pinging the host (every 400 ms): `ClockSync` keeps the
   offset of the quickest three round trips.
3. When everyone has answered (or the host presses Start now) with at least one yes: `start` (the go in the host's clock, 7 s ahead, the
   grid: the host in slot 0, then the others in the order they said yes), sent three times. Each phone turns the go into its own clock
   and begins the race 4.15 s before it (the 1.15 s wake-up and the 3 s countdown), shortened if it is late.
4. In the race: `sampleOf` → `encodeState` (48 bytes, version 2: time, x, z, height, heading, velocity, lap, course sample, flags, finish time, sequence)
   30 times a second on the `st` channel (unordered, no retransmits); after the finish twice a second. Incoming states go through
   `decodeState` (size, version, finite and sane values) into a `RemoteTrack` per device; every frame `applyRemote` places the pod at
   our race time - 0.1 s (blended; up to 0.35 s carried on along its speed when states are late) and takes its laps and finish.
5. A pod that leaves (`bye`) or is not heard of for 15 s is "out". Leaving sends `bye`.

## Links and fallbacks
- Direct: WebRTC data channel, STUN (Cloudflare, Google, Nextcloud), optional TURN from the build (secrets TURN_URLS, TURN_USERNAME,
  TURN_CREDENTIAL). Two channels per link: `pp` (ordered, reliable: everything but the states) and `st` (the states).
- No direct link within 8 s: the room's messages go over the relays (encrypted), the states thinned to one per 400 ms; a direct link is
  tried again every 45 s.
- Relays: `NOSTR_RELAYS` (build property / environment), by default relay.damus.io, nos.lol, relay.primal.net; the game's own event
  kind 29373 (OurPlace uses 29333).

## Not yet
A challenge on a given course at any time (racing a friend's recorded run, not live) - to be designed; pod-to-pod collisions (the
pods pass through each other); voice / chat.

## The orb's colour (1.2.0)
My colour (0..4, the setting) goes out as `col` in the invite and in the answer. The host builds the start list (`dev:slot:name:colour`) with `uniqueColours` (each orb its own colour as far as the five go: the host's choice first, then the answers in order, a taken colour becomes the first free one) and every phone draws every orb in the colour of that list, its own too. Messages without `col` (a phone before 1.2.0) read as colour 0, and a start list of three fields gives each racer its slot's colour. The 48-byte pod state is unchanged.
