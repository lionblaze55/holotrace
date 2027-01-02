# Architecture

Holotrace is plain Kotlin all the way down. There's no game engine. The game logic, the renderer and
the sound synthesiser are ordinary Kotlin with no Android code, so they build and test on any
computer. The menus, match loop and networking are written once in `shared/`, and the Android app and
the Linux version each wrap it all in a window, controls and sound of their own.

## Modules

| Module | What's in it |
|---|---|
| `:core` | The game: data (cycles, maps, campaign, story), the simulation, bots, match setup and results, the multiplayer protocol, the OpenGL ES 3 renderer and the synthesiser. JVM only, no Android. |
| `:app` | The Android app: the activity, touch and controller input, sound output and WebRTC. |
| `:pc` | The Linux version: the window, keyboard and mouse, sound output and updating itself. See [Linux](Linux.md). |
| `:desktop` | Draws game scenes with the real renderer to PNG files on a computer. See [Desktop preview](Desktop-preview.md). |
| `:shots` | Draws some of the menus to PNG files on a computer with Compose for Desktop. |

`shared/` isn't a module. It's a folder of code that `:app`, `:pc` and `:shots` each compile
themselves, because Android's Compose and the desktop one are different libraries with the same names
in them. It can't use anything that only Android or only a computer has. When it needs something from
the device (the clipboard, a delay, vibration), it asks through the interfaces in
`platform/Platform.kt`, which each side implements.

`shared/src/main/assets/` holds files both versions ship. For now that's one small font,
`emblems.ttf`, with the twelve rider emblems. Text in the menus uses the device's own fonts, and some
phones draw symbols like the spade as colour emoji, so emblems are drawn with `emblemText` (in
`ui/Theme.kt`), which uses this font. To add an emblem, add its symbol to `DesignSchema.EMBLEMS` and
to the font; `./gradlew :shots:run --args="emblems"` draws them all to check.

## Where things are

```
core/src/main/kotlin/io/github/lionblaze55/holotrace/core/
  data/      cycles, paints, designs, arenas, skyways, map sizes, campaign events, the story
  input/     Controls: sticks, keys, triggers and buttons in, what the game rides by out;
             Binds: which key does what, and changing it
  sim/       Game (rounds, the tick, movement, respawns, pickups), Walls (hits, glancing, rams),
             Bots (bot steering), Cycle, Motion (physics constants and one cycle's movement),
             Track (skyway geometry), Geometry (wake segments and the grid), Events, SceneState (what
             a match looks like from outside, and who is ahead)
  match/     Lobby and Setup (lobby → match config), Teams, Results and Rewards, Awards (the lines
             beside names in the results), Save, MapVote
  net/       Protocol (JSON messages), ClientWorld (a joined rider's copy of the match)
  gfx/       Renderer and everything it draws; gfx/world (decks, skyways, sky), gfx/model (cycles, riders)
  audio/     Synth (voices, motor, mixer), Sfx (every effect), Music and Songs (the soundtrack),
             Dsp (oscillators, filters, echo, reverb)
shared/src/main/kotlin/io/github/lionblaze55/holotrace/
  platform/  Platform: everything the shared code asks of the device
  game/      Engine (the game loop), Hud (the numbers the HUD shows), HudBuilder (works them out
             from the match: title, status, scores, minimap)
  session/   Session: one offline match, a hosted room or a joined room
  net/       Transport (what carries a room's messages), Online (room codes), Rtc (what Online needs
             from WebRTC), Lan (TCP and UDP discovery) and Updates (newer releases
             on GitHub)
  ui/        every screen, in Compose
  store/     SaveStore (the save file)
app/src/main/kotlin/io/github/lionblaze55/holotrace/
  MainActivity.kt   the three layers: game view, Compose UI, touch controls
  platform/  AndroidPlatform
  game/      ControlsView, Tilt, Shake, Haptics
  net/       AndroidRtc (WebRTC on Android)
  audio/     AudioOut (plays the synthesiser through AudioTrack)
pc/src/main/kotlin/io/github/lionblaze55/holotrace/pc/
  Main       the window and the loop
  Keyboard   which key does what
  UiLayer    draws the menus over the game, and sends them the mouse and keyboard
  GameTarget the picture the game draws into, which can be smaller than the window
  PcRtc      WebRTC on Linux
  JavaSound, PcPlatform
```

## How a frame runs

`Engine.frame` does everything below, once per display frame. On Android a `GLSurfaceView` calls it on
the GL thread; on Linux the main loop does:

1. Commands posted from the UI thread (start a match, pause, skip the intro) run first.
2. **Simulate.** The match advances in fixed steps of 1/60 s, however long the frame was, so the
   game plays the same on a 60 Hz and a 120 Hz screen. Bots think inside these steps.
3. **Interpolate.** Positions are blended between the last two steps for smooth motion.
4. **Draw.** `Renderer.frame` draws the scene (see below).
5. **Sound.** The motor sound follows your speed; events from the step (crashes, pickups) queue
   sounds on the synthesiser, which renders on its own audio thread.
6. **HUD.** A small `HudFrame` is published for Compose to draw over the game.
7. **Resolution.** `ResolutionGovernor` watches frame times and asks for a smaller picture to draw
   (`Engine.onScale`) if the device is falling behind.

Compose never touches the game directly. It reads `Engine.hud` once per frame and posts commands.

The menus can be worked without a mouse or a finger: `ui/Focus.kt` draws the highlight, says where it
starts on each screen and dialog, and keeps it inside a dialog. On Linux, `UiLayer` turns arrow keys
nothing else wanted into moves of the highlight, and `Gamepad` presses those keys for a controller.
On Android the system moves it for a D-pad by itself.

Changing keys (Linux only) goes through `PlayerControls.rebindable`: each device names its keys and hands
over the next press, `ui/Keys.kt` shows them, and `Settings.binds` keeps what was changed.

On Android, Compose draws in a view of its own above the game. On Linux both draw into one window with
one OpenGL context, one after the other, and each leaves OpenGL set up its own way. `UiLayer.draw` puts
that right both ways: it tells Skia (which Compose draws with) to forget what it knew before drawing,
and resets what the game's renderer relies on afterwards.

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
`core/.../net/Protocol.kt`. A snapshot describes each cycle as a plain list of numbers to stay small;
`CycleField`, in the same file, gives every place in the list its name, and both ends use only the names.
To send something new about a cycle, add a field there, fill it in `Snapshots.cycle` and read it in
`ClientWorld.readCycle`.

Snapshots and controls are sent in a way that lets them get lost. Waiting for a lost one to be sent again
would hold up every fresher one behind it, which on mobile data shows as stutter and cycles in the wrong
place. So nothing may depend on any single one arriving: a rider's controls say which snapshot they last
got, and `SnapshotFeed` puts everything since that one in the next. Lobbies, votes and results always
arrive, in order.

Everyone in a room must have the same version of the game, since each side works out maps and physics
from its own code. The rider sends its version in its hello and the host turns away any other
(`versionMismatch` in `session/Session.kt`), so rules and messages can change freely between versions.

Two transports carry the messages, both behind the same interfaces (`net/Transport.kt`):

- **Online** (`net/Online.kt`): PeerJS's public server introduces the players, then they talk over
  two WebRTC data channels (one for what must arrive, a fast one for snapshots and controls), through a
  TURN relay if needed. Losing the public server later doesn't matter to those already in. Android and Linux have different WebRTC
  libraries, so `Online` goes through the small `Rtc` interface, which each side implements.
- **LAN** (`net/Lan.kt`): TCP on port 47730, one JSON message per line, and UDP broadcast on port
  47731 so rooms can be found. Each connection writes on a thread of its own: Android refuses
  network work on the UI thread, where most of a lobby's messages come from.

## Hitting things

`sim/Walls.kt` holds everything a cycle can run into. Each tick, after every cycle has moved,
`Game.moveAll` checks each cycle's path for the first thing it crossed: the deck edge, a raised
deck's side, or a wake. A shallow enough hit glances (the limit depends on speed and armor, see
`Physics.glanceLimit`); anything steeper shatters the cycle, unless an Aegis shield takes it.

A glance is a bounce, not a corner: a cycle that sees a wall coming within its body's width starts
curving in along an arc, touches alongside it, bounces off (the speed into the wall comes back out
halved, friction scrubs speed along it) and curves out again. Wakes are laid only after every hit
is settled, so a bounced cycle's own wake never pokes through the wall it hit.

A wake is laid from the middle of the cycle but only counts from the back tyre: `Cycle.wakeStart` is
that point, worked out each tick from the cycle's length (`Chassis.half`), and both the hits
(`Game.solid`) and the drawing (`Trails`) stop there. A test keeps the lengths matching the models.
Walls are drawn 1.15 m tall (`TrailKit.WALL_H`), about the height of a back wheel, so they run level
into the tyre; behind a smaller tyre they slope down to it over 10 m. That's only the look: for hits a
wake is the same height all along, on every cycle. How high you must be to clear one is
`Physics.wakeBlocks`, which the host, riders who joined and the bots all use.

Ahead of that point is the cycle, and `contact` settles two of them touching. Each is a line down its
middle with half a cycle's width round it. In an arena a head-on ram is won by whoever hits harder,
weight times speed (`headOn`), and a nose driven into a side shatters it if it's hard enough
(`sideRam`, `Physics.SIDE_RAM`). Anything else is a shove: they're knocked apart by weight, drag each
other along a little, and curve onto their new line like a glance (`redirect`).

## Raised decks and jumping

Arenas are flat floors with raised decks on them: boxes, discs, rings, ramps, diamond jumps and
bridges (`data/Arenas.kt`). Floors are layered: `Arena.groundAt(x, z, y)` is the tallest surface
under a cycle that it can be on from its height, so a bridge (a deck with a `slab` thickness) and
anything sitting on one (`lift`) only count for cycles up at that level, and cycles below ride
underneath. `Arena.slabAt` finds a cycle inside a bridge's slab: coming from outside it's a hit on
its side (`ledgeHit`), from below it bumps its head (`Game.underBridge`). On a deck, a cycle keeps
the upward speed the ground gave it, so riding over a crest or off a ramp top at speed throws it
into the air. Launch pads throw it about 11 m up. A rise in the ground is a wall only if it's taller
than a cycle can step up (`Physics.STEP_UP`) and steeper than any slope (`Physics.CLIMB`), measured
over the distance the cycle covered that tick; the steep top of a jump taken fast is neither.
A ramp's sloping sides throw a cycle up (`Arena.bankSlope`, `bankLaunch`), and they carry on a little
past the top of the ramp, so riding up along a side lands you on the deck instead of in its edge.

## The map vote

`core/.../match/MapVote.kt` holds the rules. The host's `Session` puts every map in the pool to
the vote, counts votes, and ends the vote when everyone has voted or the clock runs out. On a tie the host picks
the winner, and every phone plays the same tie spin, worked out by `TieSpin` from the tied maps and
the winner. `ui/MapVote.kt` draws it; `ui/MapVoteScreen.kt` connects it to the session.

## Adding a map

**An arena** is one entry in `Arenas.build()` (`core/.../data/Arenas.kt`): an id, a name, a line
of description, the edge as a polygon (`circle`, `rect`, `capsule`, `hex`, `star`, `ellipse`), a
rough radius, a light colour, and any raised decks and launch pads. Lay it out at the compact size
the others use; `openOut` scales positions and deck sizes up for its size, but keeps ramps,
kickers and diamonds their real size so they're as steep everywhere. Then give it a size in
`Arenas.SIZES`.

- Raised decks: `deckBox`, `deckCircle`, `ring`, `bridge`, `diamond`, `kicker`, and `up` for a
  ramp onto a deck. `up` takes the middle of the ramp's top edge (where it meets the deck) and works
  out its length from the height; a ramp between two levels sets `base` to the lower one, and one
  on a bridge sets `lift` too.
- Anything taller than a jump (about 2.6 m) needs a ramp up to it, or a launch pad that clears it.
  Jumps under a bridge must throw nobody into its underside, and no jump should throw riders off
  the edge. `LevelsTest` checks all of this: it rides up every ramp, over every diamond from all
  four sides, and under every bridge.
- Check it with `./gradlew :desktop:run --args="view:<id>:50:34:0.95@high"` (from above) and
  `./gradlew :shots:run --args="cards:<id>"` (its vote card), then run the tests: `MatchTest`
  plays bot matches on every arena.

**A skyway** is a `TrackDef` in `Tracks.ALL`, laid out with a `Course` (`data/Course.kt`): you describe
the road piece by piece (`straight(220.0)`, `left(180.0, 14.0)` for a hairpin, `right(45.0, 26.0)`)
with climbs and drops, drop named marks along the way, and `close()` finds the turn, straight, turn
back to the start. Marks place the boost strips, gaps, tunnels, width changes and blockades
(`block`, `gate`, `chicane`, `tall = true` for ones you can't jump). Then run:

- `TrackLayoutTest`: the road never meets itself at the same height, no corner folds the road, and
  every blockade fits and leaves a way past. `-Pholotrace.trackdump=<folder>` writes the layouts
  out as JSON for plotting.
- `MatchTest`: bots finish every track without falling into gaps or hitting too many blockades.
- `RaceDiagTest` with `-Pholotrace.racediag=<id>` (or `all`): wins and places per bike, lead
  changes, crashes per lap and where they happen, slipstream use, and each bike's solo lap time.

## Sound

All sound is synthesised in `core/.../audio`; nothing is a recording.

- `Synth.kt` has the voices (a note is a few oscillators or noise, a filter and an envelope), the
  motor, and the stereo mixer: an echo in time with the music, a reverb, a compressor.
- `Sfx.kt` has every sound effect, each a few layers of `tone`, `noise` and `fm`. Pitched parts
  come from `note()`, which returns notes in the key of the music that's playing.
- `Songs.kt` is the soundtrack as data: chords, one-bar patterns for drums, bass, chord stabs and
  arpeggio, melodies, and a form (which layers play in which section, and how the sweep filter
  moves). The top of the file explains the notation. `Music.kt` is the sequencer that plays it
  and its instruments.
- The kick ducks the bass and chords (the "pump"), and a low-pass filter over them opens through
  a build-up. `Synth.drop()` jumps a piece to its first drop; the game calls it on GO.
- Match music is written to hold steady once it has dropped. Two layers do that: the undertow (`u`),
  a deep pulse on its own bus that the filter and the pump leave alone, and the tick (`t`), a light
  click on every sixteenth. A piece also has a loop point (`Song.loop`): after the first time
  through it goes round from there, so the opening written for the flyover isn't heard mid-match.
  `SynthTest.matchMusicHoldsSteady` fails if a piece goes quiet for a couple of seconds.
- Each effect asks for its own amount of echo and room; `Synth.SFX_SPACE` scales all of those at
  once, and is the one number to change if effects sound too wet or too dry. The motor is a low
  buzz over a deep hum (`Synth.Motor`).

To hear a change without a phone, run the tests with a folder to write to:

```sh
./gradlew :core:test --tests '*SynthTest*' -Pholotrace.audio=/tmp/audio
```

Every piece of music and every effect lands there as a WAV file.

## Cycle models

`gfx/model/Chassis.kt` builds each chassis from a list of hull sections (`Spec.b`), its wheels, a
pattern of colour on the flanks and one signature part; `Rider.kt` sits the rider on it. The
result is cached per design. Two-wheel cycles lean into turns (`CycleAnim` in `gfx/CycleRender.kt`).
The Bastion stays flat. Its front wheels sit out beside the nose, and the body reaches each one
with a pod that sweeps up over the back of the tyre the way a bike's shell does, joined to the
nose by a short arm of hull that stays behind the tyre (`pod`). Check a change with the `cycle:` preview scene.

## Saving

`SaveStore` keeps one JSON file in the app's private storage (on Linux, `~/.local/share/holotrace`), written atomically (to a temporary
file, then renamed) so a crash can't corrupt it. `core/.../match/Save.kt` defines what's in it.

## Who is ahead

`SceneState.standings()` is the only place that ranks riders. The HUD, the end of a match and
the results table all use it, so they can't disagree. Change the rule there.

## Training

`core/.../match/Training.kt` runs beside an ordinary offline match. It watches each tick for the move
the lesson is about, and uses a few hooks in `Game` ("props for training") to stand walls up, lay out
pickups and bring the other rider in. The words are in `shared/.../ui/TrainingViews.kt`, because they
name the player's own controls.

To add a lesson: add it to `Lesson`, say what counts as doing it in `Training.watch`, and write its
words. The compiler points out the last two if you forget them.

## Adding an award

Awards are the short lines beside names in the results, in `core/.../match/Awards.kt`:

1. If nothing counts it yet, add a number to `Tally` and raise it in `Awards.on`, which hears every
   event of the match.
2. Add one line to `STATS`, such as `Stat("Most", "jumps") { it.jumps }`. Ranking and wording follow
   from that. When a rider has several awards of equal rank, the one higher in the list is shown.

## Conventions

- Every file starts with a comment saying what it's for. Public classes and functions have KDoc.
- Distances are metres, angles radians, times seconds, unless a name says otherwise (`ms`, `deg`).
- Colours are `0xRRGGBB` ints in data and `#rrggbb` strings in designs.
- Nothing in `:core` or `shared/` may import Android. The build would fail anyway: `:core` is a plain
  JVM module, and `shared/` is compiled for Linux too.
