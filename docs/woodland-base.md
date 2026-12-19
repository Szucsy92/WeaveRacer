> Weave Racer grew out of Woodland Weave Run (the forest runner): first a prototype, then Foggy Race, now Weave Racer 1.0. This is their README, kept for the
> engine underneath: the renderer, the forest, the sound, the settings. The game itself is described in the README at the top.

# Weave Racer

A twin-engine hover pod, a metre over the forest floor, three laps through the trees. A prototype (0.1.0) built on the whole of
**Woodland Weave Run** (4.2.1): its renderer, forest, fog, light, sound, tilt and touch steering, updater and tools are all here, and
its four running modes still are too. The race is the new **Race** mode, the default one.

**The race:** a closed course of about 1.7 km through the forest, a 15 m wide corridor cleared of trunks, its edges lined with lights
(blue left, amber right) that a wave of brightness sweeps along. After a 3-2-1 countdown the pod's thrust takes it to about 120 / 137 /
151 km/h (Easy / Normal / Hard); you steer it by tilting or touching, as in the runner. It has grip but drifts when it is thrown into a
hard corner, and a drift costs speed. Four yellow boost pads give +32 % for 2.4 s (with the Boost screen effect). A trunk is a crash:
the pod bounces off and keeps about a third of its speed, and the race goes on. Lap times, the race time, the record and the fastest lap
are kept. The pod itself is drawn as light: its two engines ahead of the cockpit (their exhaust glowing, orange while boosting), the
crackling beam between them and the cables back to you. Its sound is synthesised: two engines a little out of tune whose pitch
climbs with the speed, and the rush of the air.

Code: `sim/Race.kt` (the course, the pod's physics, laps; pure Kotlin, tested by `RaceTest` with a bot that drives three laps on every
level), `audio/PodEngine.kt` (the engines' sound, `PodEngineTest`), and the Race parts of `GameEngine` (the camera, the events, the
HUD numbers), `GameRenderer.buildRace` (the lights, pads, start line and the pod), `ui/ForestUi.kt` (`RaceHudView`, the times in the menu).
More in `docs/race.md`. Updates come from the releases of `Szucsy92/weave-racer`; the app id is `com.weaveracer.game`, so it
installs beside Woodland Weave Run.

---

# Woodland Weave Run

> **Fugue state:** you arrived running, and no one can tell you from where.

You come to in a mystic forest, already running. Faster with every step. You don't know who you are, or what is waiting
ahead, only that stopping is not an option and the trunks are coming at you out of the fog.

> **Déjà vu:** you swear you have stood on this very spot, yet the memory will not come, however hard you reach for it.

At first it is only beautiful: light falling through the crowns, drifting motes, the soft hum of the woods. Then the
forest starts to get strange. Something small and bright slips past you between the trees, close enough to touch, and is gone.
It is back a moment later, always a little ahead. You follow it. Or does it lead you?

> **Will-o'-the-wisp:** a small light that leads travellers on, and never once says where.

Further in the light dies, and in the dark something red is breathing behind you.

> **Nyctophobia:** the dark is only the absence of light, so why does it feel like it is breathing?

And after that, everything gets stranger still.

**What it is:** a first-person forest runner you steer by tilting your phone (or touching the screen), where the forest is
the main character. Trees, fog, shadows, shafts of light and a score of sounds are all built for one atmosphere, and the
bright orb you chase has a mind of its own: it weaves round the trunks, flees when you get near, and has a voice.

**Ways to play:**
- **Classic:** run, dodge the trunks, see how far you get. *(Claustrophobia: the sky is still up there somewhere, but the walls lean closer.)*
- **Follow:** a living light runs ahead of you through the trees. Keep it in sight, and see what it does when you get close. *(Ouroboros: follow it far enough and you find it was following you.)*
- **Survive:** the lights die, and something comes for you in the dark. Keep running. *(Doppelgänger: something behind you keeps your pace, and perhaps your face.)*
- **Free roam:** no rules; wander, and find the secrets, gates and black holes the forest keeps. Run into a black hole (a lens kick and a flash) and for 10 s it tosses you left and right at your own pace while you steer, through the trees without a hit, your view too; as it lets go you see where you will come out, and you come out right there (a lens kick and a flash again), in the same forest, in the next universe: the world's colours change, the power-ups keep theirs. *(Paradox: you can see it standing right there, and it could not possibly be.)*

It runs fully native and offline, and adapts its effects to your phone, so it stays smooth on a modest one.

## What the forest whispers

Under the menu, in the bottom left corner, a faint line waits before every run: the exact name of something real (in bold), a colon,
and a puzzle that never says its own name. Each time the menu appears it brings exactly one, a quarter of a second after the panel has: it fades in
slowly (2.8 seconds) and is turned in from the left like a page at the same time: a sharp edge sweeping to the right, with only a narrow band of
blurred text just ahead of it; the rest is not seen until the edge reaches it. When it has been turned in it
glitches once, like the title "tap and run!". It stays for 31 seconds; only if you hesitate that long does it fade into blur where it stands and the next
one turn in. When you tap, it fades out in a blur through the whole awakening, gone just before the run begins. It never reaches onto the panel
(beside it in landscape, under it in portrait). They are not hints. They are there to make you wonder.

- **Déjà vu:** You swear you have stood on this very spot, yet the memory will not come, however hard you reach for it.
- **Ouroboros:** Follow it far enough and you find it was following you.
- **Nyctophobia:** The dark is only the absence of light, so why does it feel like it is breathing?
- **Fugue state:** You arrived running, and no one can tell you from where.
- **Zeno's paradox:** Half the way to the light, then half of what is left: by every count you never arrive. And yet.
- **Sorites paradox:** One tree is not a forest, nor is one more. So at which tree, exactly, did you get lost?
- **Apophenia:** A message in the fog, a pattern in the bark, and not one of them meant for you.
- **Chesterton's fence:** A gate across the path in the middle of nowhere. Before you leap it, ask who built it, and why.
- **Lethologica:** Your own name is right there, one step ahead, like the light that will not be caught.
- **Liminal space:** A place made for passing through, that has quietly forgotten where it was going.
- **Pareidolia:** The trunks have eyes tonight, and the forest looks back.
- **Myth of Sisyphus:** The run never ends. The question is whether you would stop if it did.
- **Mandela effect:** Everyone remembers the path bending left. The path insists it never did.
- **Mirage:** It shines brightest exactly where nothing is.
- **Hedonic treadmill:** Faster with every step, and the place you are running to moves away exactly as fast.
- **Hypnagogia:** Between waking and sleep, the trunks lean in and whisper in your own voice.
- **Ship of Theseus:** A little of you is left behind with every stride. At which step did the runner stop being you?
- **Schrödinger's cat:** Until you turn round, the thing behind you is both there and not; so, will you turn?
- **Jamais vu:** Every tree is familiar, every word is known, and still none of it is yours.
- **Mise en abyme:** Inside the forest a smaller forest, and in it a runner who has just begun to wonder.
- **Chronostasis:** One heartbeat lasts too long, in a world that has not noticed.
- **Uncanny valley:** Almost right is the worst kind of wrong.
- **Umwelt:** The fox, the owl and you run through the same wood, and not one of you lives in the same world.
- **Doppelgänger:** Something behind you keeps your pace, and perhaps your face.
- **Simulation hypothesis:** The trees are only drawn where you can see them. Then who is drawing you?
- **Occam's razor:** The simplest answer is that nothing is chasing you. Why is that the hardest one to believe?
- **Paradox:** You can see it standing right there, and it could not possibly be.
- **Hiraeth:** A longing for home, for a home that you cannot return to, and that perhaps never was.
- **Red Queen hypothesis:** Here it takes all the running you can do just to stay in the same place.
- **Vertigo:** The ground is exactly where it always was; only you have forgotten how to trust it.
- **Butterfly effect:** A leaf you brushed a mile back is the reason this trunk stands in your way now.
- **Anemoia:** You miss a forest you have never walked.
- **Will-o'-the-wisp:** A small light that leads travellers on, and never once says where.
- **Claustrophobia:** The sky is still up there somewhere, but the walls lean closer and every way out is the same wall.
- **Boltzmann brain:** What if the forest, and every memory of running through it, flickered into being a moment ago?
- **Solipsism:** If the forest is only there where you look, who keeps the trees standing behind your back?

*(In the code: `ui/Riddles.kt`, shown by `MenuRiddle` in `ui/ForestUi.kt`. The list above and the list in the code are the same; keep them in step.)*

---

## Levels
| Level | Start pace | Top pace | Climb (m per +1 m/s) | Tree density |
|---|---|---|---|---|
| Easy | 8.8 m/s | 13.2 m/s | 165 | 0.57 |
| Normal | 9.4 m/s | 14.8 m/s | 130 | 0.63 |
| Hard | 10.2 m/s | 16.6 m/s | 100 | 0.69 |

Power-ups (a quarter each): **Ghost** (through the trunks; the orbs are seen through the wood meanwhile), **Freezer** (slows him), **Shockwave**,
**Boost** (+30 % pace; with it the Follow orb can be caught). In `sim/Simulation.kt`: `levelOf`, `BOOST_FAST`, `POWERUP_DURATION`.

## Technical notes
Native Android, written in Kotlin. The version name is in `VERSION` (now 0.1.0); `docs/changelog.md` lists what each version changed.

Pure Kotlin. No WebView, no Capacitor, no JavaScript. The only network use is the in-app
update check and download from this game's own GitHub releases.

## Build locally
Open this folder in Android Studio (JDK 17+) and press Run, or `./gradlew assembleDebug`.
Tests: `./gradlew testDebugUnitTest`.

## Build in GitHub (the "Run workflow" button)
`.github/workflows/android.yml` builds a signed release APK on every push to `main` and on the
Actions tab's **Run workflow** button, then publishes a GitHub Release
`v<VERSION>-<timestamp>-build<run number>` with the APK attached.

Needed repository secrets:
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

`versionCode` is the Actions run number and `applicationId` is `com.weaveracer.game`; signing always
uses the same permanent key, so every build installs over the previous one as a normal update.
Change the version name in the `VERSION` file.

The workflow does not run the unit tests (they stay in `app/src/test`; run them locally with `./gradlew testDebugUnitTest`).

## In-app update
On launch and when the app returns to the foreground (at most every ten minutes) it asks GitHub for the
latest release. A newer build number in the tag shows "New update available!" in the menu with **Update** / **Later**.
**Update** downloads it (only https URLs under `github.com/Szucsy92/woodland-weave-run/releases/download/`, the byte
count checked, the file checked to be this app's APK of that build), keeps it in the app's own files and starts the
install at once through a FileProvider (via the "install unknown apps" screen the first time). If the install is
cancelled the file stays: back in the app, every time the menu comes back and at every start it offers
"Update downloaded. Install it now?" with **Install** / **Later**, without downloading it anew. Only a newer release
than the kept one is downloaded; once installed (or older than the installed build) the kept file is deleted.

## Layout
| Package | What it is |
|---|---|
| `sim` | Pure game logic: levels, world generation, collisions, power-ups, gates, black holes, the Follow orb (intro, behaviours, pace, look-ahead, escapes, catches), the Survive orb, tilt calibration. No Android imports; sections are marked with `// ---- name ----` banners. |
| `GameEngine` | Frame loop, power-ups, survive sequence, camera, UI state. |
| `gl` | OpenGL ES 3.0 renderer: displaced terrain, wet normal-mapped bark and ground, instanced forest with crown LOD, fog, headlamp, glow sprites, black holes and wormhole relics; `PostFx` is the MSAA full-screen effect pass (blur, glitch, lens, frost, shockwave rings, wormhole, hue). |
| `audio` | AudioTrack loop with live low-pass, stings, synthesized cues, haptics. A hit on a trunk dazes the music (`Daze`): it goes dull along a curve and comes back along one in about 1.7 s, with a little reverb on it, every value glided sample by sample so nothing clicks. Two switches in Settings > Audio: **FX** (stings, cues, the orb's drone) and **Music** (the forest loops); with Music off the effects go on, so other music can play beside the game. The forest loops and the stings are Ogg Vorbis, decoded once with MediaCodec into 44.1 kHz stereo PCM. Loudness belongs to the system volume keys; the in-app Audio switch and the foreground decide whether a stream exists (the AudioTrack is released, not paused, when it must be silent). |
| `data` | DataStore settings and best scores. |
| `update` | The in-app updater. |
| `input` | Gravity-sensor tilt steering (no gimbal flip). |
| `ui` | Jetpack Compose menu, HUD, pause, settings in the original glass style; the riddles under the menu (`Riddles.kt`); the element viewer's screen. |
| `diag` | The run diary (developer settings): `RunLog` (the text, build + date-time on every run, the saved file) and `RunTrace` (what is written each frame). |
| `gallery` | The element viewer (developer settings, bottom tab). |

Every source file opens with a short header saying what it is and what it is for.

## Rendering notes
- The game always asks for the full effect set (`Quality.HIGH`: filmic tone mapping, key-light shadows, light shafts, depth of
  field, motion blur, bloom). `Quality.LOW` / `MEDIUM` exist only as a fallback when a device cannot compile the shaders or
  allocate the float / depth targets (`PostFx.configure`, `GameRenderer.applyQuality`).
- Resolution is dynamic: the effect target starts at 1.5x the device density (capped at the device's own) and steps down to 1.0x
  when 60 fps is lost; only on a device that still cannot hold it are the mildest effects dropped (`GameRenderer.Scaler`).
- The surface asks for 60 fps on high-refresh screens (`GameView`). A still menu or pause screen (glass panels unmoved for 0.35 s) is
  paced to 30 fps, the display is asked for the same, and the scaler is not fed those frames; every other frame there reuses the beam
  march (only while the camera has not moved) and the glass mip chain. A run is never held back.

## Tests
Pure JVM unit tests in `app/src/test` (`./gradlew testDebugUnitTest`; the workflow does not run them):

| Test | What it pins |
|---|---|
| `SimulationTest` | The deterministic world (hash, terrain, forest, secrets, gates, holes) and the run rules (hits, pause / exit, day-gate dive, power-up rate, levels, Boost, catches, the Follow intro). |
| `FollowBehaviorTest` | The Follow orb in play on all levels with a steering bot: never lost, never run past, never in a trunk, keeps its distance, winds, escapes, dashes between trunks, the run off after a catch. |
| `GhostPowerUpTest` | The Ghost power-up and the orbs' x-ray through the wood. |
| `RaceTest`, `PodEngineTest` | The Race mode: the course, a bot's three laps on every level, crashes, pads, the clock; the pod's sound. |
| `OrbDrawTest`, `OrbDroneTest`, `OrbColourTest` | The drawn orb's smoothing; the orb's drone; its colour scale (developer settings). |
| `DazeTest` | The dazed sound of a hit: the curves, the reverb, no click. |
| `RunLogTest` | The run diary (lines, events, cap, build and date-time). |
| `BoostFxTest`, `FxSliderTest` | The Boost screen effect; the developer effect sliders. |
| `MeshesTest`, `GalleryTest` | The trees' geometry; the element viewer. |
| `RiddlesTest`, `RiddleLayoutTest`, `StartTapTest`, `TouchSteerTest` | The riddles and their place, the start tap, touch steering. |
| `UpdaterTest` | Tag parsing, update selection, the trusted-URL rule and the kept download (offered again, never downloaded twice, stale ones deleted). |

## Docs
- `docs/follow-orb.md`: the Follow orb, how it moves (current state first, then the history by version and log).
- `docs/modes-and-powerups.md`: the modes and power-ups, catching the orb with the Boost.
- `docs/run-log.md`: how to read a run log. `docs/changelog.md`: the versions.
- `docs/survive.md`, `docs/trees.md`, `docs/performance.md`, `docs/element-viewer.md`.
- `docs/follow-orb-motion-model/`, `docs/follow-orb-stuck-fix/`: older research models and notes (history only; the game no longer uses them).
