# Building and testing

## What you need

- JDK 17 or newer (the build uses 21 if you have it, and targets 17).
- The Android SDK with platform 35 and build-tools 35. Android Studio installs these, or use the
  command-line tools. Point Gradle at the SDK with `ANDROID_HOME` or a `local.properties` file
  containing `sdk.dir=/path/to/sdk`.

Gradle itself comes with the project (`./gradlew`).

## Building

| Command | Builds |
|---|---|
| `./gradlew assembleDebug` | A debug APK in `app/build/outputs/apk/debug/` |
| `./gradlew assembleRelease` | A minified release APK in `app/build/outputs/apk/release/` (signing below) |
| `./gradlew installDebug` | Builds and installs on a phone connected over USB |
| `./gradlew :pc:run` | Builds and runs the Linux version |
| `./gradlew :pc:createDistributable` | The Linux version with Java inside it, in `pc/build/compose/binaries/main/app/` |
| `./gradlew :pc:packageUberJarForCurrentOS` | The Linux version as one jar that needs Java 17 or newer, in `pc/build/compose/jars/` |

`createDistributable` packs the Java it was built with, and that decides which systems the result runs
on. Use [Temurin](https://adoptium.net), which runs on old distributions; a distribution's own Java
only runs on that release or newer.

Release builds are signed with the key named by these environment variables. Without them they're
signed with the debug key, which is fine for testing but can't update a release install.

| Variable | What it is |
|---|---|
| `HOLOTRACE_KEYSTORE` | Path to the keystore file |
| `HOLOTRACE_KEYSTORE_PASSWORD` | Keystore password |
| `HOLOTRACE_KEY_ALIAS` | Key alias |
| `HOLOTRACE_KEY_PASSWORD` | Key password |

## Testing

```
./gradlew test
```

runs every test. They need no phone and take about two minutes. Run this before a release: a change
in shared code can break the Linux version while the Android one still builds. (`tools/drop-release.sh`
runs it too, and stops if anything fails.)

`./gradlew :core:test` runs only the tests in `core/src/test/`:

- **MatchTest** plays bot matches on every arena and skyway at two skill levels and checks they
  finish properly: no one stuck, no one falling through the world, rounds and laps counted.
- **GlanceTest** rides a cycle into a wake at different angles, speeds and weights and checks it
  glances or shatters as it should, stays on its own side, and leaves at an angle (and speed) that
  follows from how it hit; throws riders into a corner from every angle to check nobody gets
  through a wall; and checks head-on rams go to the harder hitter.
- **BumpTest** checks that wakes start at the back tyre, and what a shove, a side ram and riding into
  a wake each do.
- **LevelsTest** checks the Oval's diamond throws you into the air, launch pads reach the tallest
  decks, and every raised deck has a way up.
- **TrainingTest** rides every training lesson on every cycle with a simple pilot, and checks nobody
  falls off the edge while they're reading.
- **TrailsTest** checks that nothing of an old wake is ever drawn again.
- **AwardsTest** checks everyone gets an award after a match, that it's short, and prints what real matches give.
- **ProtocolTest** sends a lobby and a match across the protocol and checks a rider who joined sees
  what the host sees.
- **WakeJumpTest** jumps a wake in someone else's room from many distances and checks a jump that clears
  for the host clears on your screen too.
- **MapVoteTest** checks map sizes, pools, vote counting, ties, and that the tie spin lands on the
  winner.
- **SynthTest** renders every sound and piece of music and checks it's audible, doesn't clip, that
  each piece's patterns are whole bars, and that it renders faster than
  real time.
- **DesignTest** checks designs survive being shared as JSON.
- **DocsTest** checks the README and wiki still say the right number of maps, their sizes and every
  cycle's stats.
- **WheelClearTest** builds every cycle at several lengths, widths and wheel sizes and checks no
  part of the body sits inside the open middle of a wheel, where it would show through.

`./gradlew :pc:test` runs the tests of the Linux version and of the networking it shares with the
Android app:

- **HudTest** checks the title, place and scores shown over a match.
- **KeyboardTest** checks what each key does.
- **UpdateTest** finds a newer release, turns down a damaged download, and swaps a new version in.
- **LanTest** opens a LAN room and joins it over real sockets.
- **RoomTest** joins a room with a whole session on each side, and checks a different version is turned away
  with the reason.
- **OnlineTest** hosts and joins with a room code over real WebRTC, with a stand-in for the public
  room server.

The GitHub **Build** workflow runs `assembleDebug` and every test on each push and keeps the debug
APK as a download.

## Checking how things look without a phone

- `./gradlew :desktop:run --args="arena:basin:8"` draws a game scene to a PNG. See
  [Desktop preview](Desktop-preview.md).
- `./gradlew :shots:run` draws the main menu, the cycle stats and the map vote to PNGs in `shots/out/`.

## Code style

Kotlin, four spaces, lines up to about 160 characters (the menus' help text runs longer). One statement per
line, except for short ones that belong together, like `c.x = x; c.z = z`. A function that
needs comments to mark its stages is better split into one function per stage; most fit on a screen. Every file starts with a comment saying what
it's for, and public classes and functions have KDoc. Keep `:core` and `shared/` free of Android imports.

## Tidying the code without changing the game

`SameGameTest` tells you whether a change made any difference. It plays bot matches on many maps, both as
the host and as a rider who joined, builds every map and every cycle, and takes a fingerprint of each.
Record them before you start, then check after each step:

    ./gradlew :core:test --tests '*SameGame*' -Pholotrace.same=record
    ./gradlew :core:test --tests '*SameGame*' -Pholotrace.same=check

It takes under a minute, and lists whatever changed. If you meant to change something, look for anything on
the list that you didn't expect, then record again. It doesn't cover sound, the menus or how the renderer
draws: for those, listen and look.

## Balance check

`BalanceTest` puts two bots on each cycle, all at the same skill, and plays many races and arena
matches, then prints how each cycle did. It only runs when asked for:

    ./gradlew :core:test --tests '*BalanceTest*' -Pholotrace.balance=40

Add `-Pholotrace.balance.races=1` to skip the arena matches. The aim isn't
even wins everywhere: each cycle should have maps it's the best pick on and none should be hopeless.
Run it after changing any stat, the driving model or a track.

`ArenaDiagTest` does the same for the arena in more detail: wins, shatters and average speed per
cycle, in deathmatch and arena rounds, on every deck. Bots flatter the Bastion in arena rounds,
because a cycle that turns wide doesn't box itself in; people don't have that trouble.

    ./gradlew :core:test --tests '*ArenaDiagTest*' -Pholotrace.arenadiag=8

## Network check

`NetSimTest` plays whole matches as they'd go online: a host, two riders on other phones each
running their own copy of the match from the snapshots they receive, and bots. Every message goes
through a simulated connection (LAN, Wi-Fi, mobile with lag spikes and lost messages, a hotspot, or bad). For each match it
prints how far riders' own cycles and other riders were drawn from the truth, how often anything
jumped, how far behind other riders were shown, crashes per minute for riders against the host,
deaths from a wake not yet on the rider's screen, bandwidth, and whether every event and the
results arrived. A quick mobile check always runs with the other tests; the full set is opt-in:

    ./gradlew :core:test --tests '*NetSimTest*every*' -Pholotrace.net=arena -i

Use `=1` for everything, `=race` for races, `=dm` for deathmatch on each connection, or a map name
for that map on LAN. `-Pholotrace.netdebug=1` prints each crash, jump and snap as it happens.
Run it after changing the protocol, prediction, smoothing or anything that moves cycles.

## Timings

`PerfTest` times the work done each frame on the CPU: a simulation tick with eight bots, encoding
and reading a snapshot, the rider's prediction and one second of sound:

    ./gradlew :core:test --tests '*PerfTest*' -Pholotrace.perf=1 -i
