# Holotrace

A light-cycle game for Android and Linux. Every cycle leaves a solid wall of light behind it, and anyone who
rides into one shatters, including you. Box people in, cut across their path, jump their wakes,
and be the last one riding.

**[Website](https://lionblaze55.github.io/holotrace/)** ·
**[Download](https://lionblaze55.github.io/holotrace/download.html)** ·
**[Wiki](https://lionblaze55.github.io/holotrace/wiki/)**

![A deathmatch on Glass Basin](site/assets/shots/wakes.webp)

## Features

- **Three modes:** deathmatch, arena rounds where the deck closes in, and laps around skyways high
  over the city.
- **Two campaigns** with a story: a nobody from the flooded bottom of the city takes on the league
  that was never meant for them, with allies, rivals and a champion at the top.
- **Multiplayer** for up to eight: room codes over the internet, or the same Wi-Fi with no internet
  at all. Phones and computers can play together. Fill the room with bots and set each one's difficulty. Play free-for-all or Red against Blue.
- **Sixteen arenas and ten skyways**, small to large: bridges to ride over and under, steep ramps, diamond jumps and levels to drop from.
- **Map vote:** pick small, medium or large maps (or all of them) and everyone votes before the match.
- **Training:** a two-minute ride that teaches every move by having you do it.
- **Garage:** four cycles, bodies, paint and rider gear, all available from the start. Share designs as text.
- **Made for budget phones:** a native OpenGL ES renderer that keeps a steady frame rate on phones
  like the Moto G and Galaxy XCover.
- **Touch, tilt, keyboard and controllers.**
- **Updates itself** from GitHub releases, if you want it to.
- Free and open source, no ads, no accounts, no tracking.

## Install

Both versions are on the [download page](https://lionblaze55.github.io/holotrace/download.html) and in
the [releases](https://github.com/lionblaze55/holotrace/releases/latest).

- **Android** (8.0 or newer): download the APK on your phone and open it.
- **Linux** (64-bit Intel or AMD): unpack the `linux-x64.tar.gz` and run `holotrace/bin/holotrace`.
  It's an early version; see [Linux](docs/Linux.md) for the keys and what's missing.

## Building

```
./gradlew assembleDebug     # the APK
./gradlew :pc:run           # the Linux version
./gradlew test              # the tests
```

See [Building and testing](docs/Building-and-testing.md) and [Architecture](docs/Architecture.md).
The whole wiki is in [docs/](docs/Home.md).

## Support

If you enjoy Holotrace, you can support its development on [Ko-fi](https://ko-fi.com/lionblaze55).

## License

GPL-3.0. See [LICENSE](LICENSE). The rider emblems are twelve symbols from DejaVu Sans Bold, which has its own free
licence: see [emblems-license.txt](shared/src/main/assets/emblems-license.txt).
