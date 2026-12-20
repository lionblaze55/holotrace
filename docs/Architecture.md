# Architecture

Holotrace is plain Kotlin all the way down. There's no game engine. The game logic, the renderer and
the sound synthesiser are ordinary Kotlin with no Android code, so they build and test on any
computer. The Android app wraps them in a view, touch controls, menus and networking.

## Modules

| Module | What's in it |
|---|---|
| `:core` | The game: data (cycles, maps, campaign, story), the simulation, bots, match setup and results, the multiplayer protocol, the OpenGL ES 3 renderer and the synthesiser. JVM only, no Android. |
| `:app` | The Android app: the activity, the game loop, touch and controller input, the HUD and menus in Jetpack Compose, multiplayer transports, saving and the updater. |
| `:desktop` | Draws game scenes with the real renderer to PNG files on a computer. See [Desktop preview](Desktop-preview.md). |
| `:shots` | Draws some of the app's menus to PNG files on a computer with Compose for Desktop. |

## Where things are

```
core/src/main/kotlin/io/github/lionblaze55/holotrace/core/
  data/      cycles, paints, designs, arenas, skyways, map sizes, campaign events, the story
  sim/       Game (rounds, the tick, movement, respawns, pickups), Walls (hits, glancing, rams),
             Bots (bot steering), Cycle, Motion (physics constants and one cycle's movement),
             Track (skyway geometry), Geometry (wake segments and the grid), events
  match/     Lobby and Setup (lobby → match config), Teams, Results and Rewards, Save, MapVote
  net/       Protocol (JSON messages), ClientWorld (a joined rider's copy of the match)
  gfx/       Renderer and everything it draws; gfx/world (decks, skyways, sky), gfx/model (cycles, riders)
  audio/     Dsp (oscillators, filters, reverb) and Synth (every sound and the music)
app/src/main/kotlin/io/github/lionblaze55/holotrace/
  MainActivity.kt   the three layers: game view, Compose UI, touch controls
  game/      Engine (the game loop on the GL thread), ControlsView, Hud, Tilt, Haptics
  session/   Session: one offline match, a hosted room or a joined room
  net/       Online (room codes over WebRTC) and Lan (TCP and UDP discovery)
  ui/        every screen, in Compose
  audio/     AudioOut (plays the synthesiser through AudioTrack)
  store/     SaveStore (the save file)
  update/    AppUpdater (checks GitHub releases)
```

## How a frame runs

The game view is a `GLSurfaceView`, and `Engine` is its renderer, so everything below runs on the GL
thread, once per display frame:

1. Commands posted from the UI thread (start a match, pause, skip the intro) run first.
2. **Simulate.** The match advances in fixed steps of 1/60 s, however long the frame was, so the
   game plays the same on a 60 Hz and a 120 Hz screen. Bots think inside these steps.
3. **Interpolate.** Positions are blended between the last two steps for smooth motion.
4. **Draw.** `Renderer.frame` draws the scene (see below).
5. **Sound.** The motor sound follows your speed; events from the step (crashes, pickups) queue
   sounds on the synthesiser, which renders on its own audio thread.
6. **HUD.** A small `HudFrame` is published for Compose to draw over the game.
7. **Resolution.** `ResolutionGovernor` watches frame times and asks the activity to resize the
   drawing surface if the phone is falling behind.

Compose never touches the game directly. It reads `Engine.hud` once per frame and posts commands.

## The renderer

The renderer draws with OpenGL ES 3.0 through a small `Gl` interface, so the same code runs on a
phone (`AndroidGl`) and a computer (`LwjglGl`). To be fast on budget phones it:

- **bakes** each deck or skyway into a handful of big meshes grouped by look, so a venue is a few
  draw calls rather than hundreds;
- **bakes the sky** into a cube map once per venue;
- draws glows, sparks, voxels and stars **instanced**: one draw call for all of each kind;
- keeps every wake in a **ring buffer** of slots on the GPU and only uploads the slots that changed;
- caches shader uniforms and GL state so nothing is set twice.

Draw order is: reflections (High only), solid things, clouds and sky, then see-through things.

## Multiplayer

The host runs the real match. Riders who joined run `ClientWorld`, which shows the host's snapshots
slightly in the past (110 ms) so other riders move smoothly, and predicts their own cycle so it
responds instantly. Messages are small JSON objects; every type is listed at the top of
`core/.../net/Protocol.kt`.

Two transports carry the messages, both behind the same interfaces (`net/Transport.kt`):

- **Online** (`net/Online.kt`): PeerJS's public server introduces the phones, then they talk over a
  WebRTC data channel, through a TURN relay if needed.
- **LAN** (`net/Lan.kt`): TCP on port 47730, one JSON message per line, and UDP broadcast on port
  47731 so rooms can be found.

## Hitting things

`sim/Walls.kt` holds everything a cycle can run into. Each tick, after every cycle has moved,
`Game.moveAll` checks each cycle's path for the first thing it crossed: the deck edge, a raised
deck's side, or a wake. A shallow enough hit glances (the limit depends on speed and armor, see
`Physics.glanceLimit`); anything steeper shatters the cycle, unless an Aegis shield takes it.

A glance is a bounce, not a corner: a cycle that sees a wall coming within its body's width starts
curving in along an arc, touches alongside it, bounces off (the speed into the wall comes back out
halved, friction scrubs speed along it) and curves out again. Wakes are laid only after every hit
is settled, so a bounced cycle's own wake never pokes through the wall it hit.

Cycles meeting each other are shoved apart by weight; a head-on ram is won by whoever hits harder,
weight times speed (`headOn`).

## Raised decks and jumping

Arenas are flat floors with raised decks on them: boxes, discs, ramps and diamond mounds
(`data/Arenas.kt`). The floor height anywhere is the tallest deck there. On a deck, a cycle keeps
the upward speed the ground gave it, so riding over a crest or off a ramp top at speed throws it
into the air. Launch pads throw it about 11 m up.

## The map vote

`core/.../match/MapVote.kt` holds the rules. The host's `Session` puts every map in the pool to
the vote, counts votes, and ends the vote when everyone has voted or the clock runs out. On a tie the host picks
the winner, and every phone plays the same tie spin, worked out by `TieSpin` from the tied maps and
the winner. `ui/MapVote.kt` draws it; `ui/MapVoteScreen.kt` connects it to the session.

## Adding a map

**An arena** is one entry in `Arenas.build()` (`core/.../data/Arenas.kt`): an id, a name, a line
of description, the edge as a polygon (`circle`, `rect`, `capsule`, `hex`, `star`, `ellipse`), a
rough radius, a light colour, and any raised decks and launch pads. Lay it out at the compact size
the others use; `openOut` scales it up for its size. Then give it a size in `Arenas.SIZES`.

- Raised decks: `deckBox`, `deckCircle`, `diamond`, and `ramp` to get onto them. A ramp's top edge
  should meet the deck it climbs to; a ramp between two raised decks sets `base` to the lower one.
- Anything taller than a jump (about 2.6 m) needs a ramp up to it, or a launch pad that clears it.
  `LevelsTest` checks this, and that no arena has a solid obstacle.
- Check it with `./gradlew :desktop:run --args="intro:<id>:1@high"` (from above) and
  `./gradlew :shots:run --args="cards:<id>"` (its vote card), then run the tests: `MatchTest`
  plays bot matches on every arena.

**A skyway** is a `TrackDef` in `Tracks.ALL`: control points the road runs through, a width, a lap
count, and optional boost strips, gaps and tunnels. Its size comes from its lap length.

## Cycle models

`gfx/model/Chassis.kt` builds each chassis from a list of hull sections (`Spec.b`), its wheels, a
pattern of colour on the flanks and one signature part; `Rider.kt` sits the rider on it. The
result is cached per design. Two-wheel cycles lean into turns (`CycleAnim` in `gfx/CycleRender.kt`).
The Bastion doesn't: its front wheels are separate meshes (`CycleModel.wheels`) that `CyclePose`
turns about their pivots each frame, with the feet of the suspension arms built onto them so they
stay flush on the tyre while it steers. Check a change with the `cycle:` preview scene.

## Saving

`SaveStore` keeps one JSON file in the app's private storage, written atomically (to a temporary
file, then renamed) so a crash can't corrupt it. `core/.../match/Save.kt` defines what's in it.

## Conventions

- Every file starts with a comment saying what it's for. Public classes and functions have KDoc.
- Distances are metres, angles radians, times seconds, unless a name says otherwise (`ms`, `deg`).
- Colours are `0xRRGGBB` ints in data and `#rrggbb` strings in designs.
- Nothing in `:core` may import Android. The build would fail anyway, since `:core` is a plain JVM module.
