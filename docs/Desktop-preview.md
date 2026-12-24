# Desktop preview

Two small tools draw parts of the game to PNG files on a computer, so you can check how something
looks without building the APK and installing it on a phone.

## Game scenes (`:desktop`)

This uses the game's real renderer through OpenGL ES (LWJGL), with no window. On Linux it works with
Mesa's software renderer, so it even runs on a server without a graphics card, just slowly.

```
./gradlew :desktop:run --args="arena:basin:8 race:sunfall:10@high"
```

Each argument is one picture, written to `desktop/out/`:

| Shot | Draws |
|---|---|
| `smoke` | One triangle. Checks OpenGL works at all. |
| `showroom` | The garage stand with the default cycle. |
| `cycle:<id>:<heading>:<steer>[:<wheels>]` | One cycle held still on the garage stand: heading in degrees (0 is side-on, 90 head-on), steer from -1 to 1 (positive turns right), and optionally a wheel style. |
| `arena:<map>:<seconds>` | Six bots in a deathmatch on that deck, after that many seconds. |
| `race:<skyway>:<seconds>` | Six bots racing on that skyway. |
| `road:<skyway>:<block>:<metres back>:<height>` | Looks down the road at one of its blockades (numbered from 0), or at the start line if the block is `start`. |
| `intro:<map>:<seconds>` | The opening flyover at that moment (the rez-in starts at 8.2 s). |
| `glance:<degrees>:<speed>` | A rider glancing off a wake at that angle, at that fraction of top speed, just after the hit. |
| `cine:<angle>:<map>:<seconds>[:<rider>[:<length>]]` | A bot match from a film camera. Angles: `front`, `side`, `tail`, `wheel`, `crane`, `chase`, `wide`. Rider 0 is the first. With a length in seconds it films an `.mp4` at 60 frames a second instead of taking a picture (needs ffmpeg). |

Add `@high` or `@low` to a shot for that graphics quality, like `arena:halo:6@high`. Map ids are
in [Modes and maps](Modes-and-maps.md).

Set `PREVIEW_W` and `PREVIEW_H` to change the picture size (960 × 540 by default).

The website's game screenshots come from here, all from `cine` shots. Bots play out differently whenever the
game's rules change, so look for new moments then. The film on the website was edited separately.

## Menus (`:shots`)

This draws some of the app's Compose screens with Compose for Desktop, using the app's own UI files
(only ones with no Android code in them).

```
./gradlew :shots:run                 # every shot
./gradlew :shots:run --args=vote-tie # just one
```

Pictures land in `shots/out/`. The shots are listed in
`shots/src/main/kotlin/.../shots/Shots.kt`; add your own there. `cards:<id>,<id>,...` draws any
arenas as vote cards, which is handy for checking a new map's drawing. Set `SHOTS_W` and `SHOTS_H` (in dp)
to try another screen size, such as `SHOTS_W=640 SHOTS_H=300` for a small phone.

The computer's fonts stand in for Android's, so text is a little different from the phone.
