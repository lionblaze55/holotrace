# Linux

An early version of Holotrace for Linux. It's the same game as on Android: the same bikes, maps,
bots, campaign and rooms.

## Running it

Get `Holotrace-<version>-linux-x64.tar.gz` from the
[download page](https://lionblaze55.github.io/holotrace/download.html), unpack it and run
`holotrace/bin/holotrace`. Java comes with it, so there's nothing to install.

When a new version comes out, the game shows what changed and offers to update. Press **Update** and it
downloads it, closes, and starts again as the new version. Your save isn't touched. The game has to be in
a folder you can write to, such as one in your home folder. Versions before 2.9.4 can't do this: unpack the
new one over the old one.

It needs a 64-bit Intel or AMD computer whose graphics can do OpenGL ES 3.0, which covers Intel
graphics from about 2012 on. On a Wayland desktop it runs through XWayland, which nearly every
desktop includes.

## Keys

| Key | Does |
|---|---|
| A / D | Steer left and right |
| J / L | Instant 90° turn left or right |
| W or I | Boost |
| S | Slow down; hold it to brake |
| Space | Jump |
| K | Use the item you're holding |
| Esc | Pause, or go back in the menus; on the main menu, quit |
| F11 | Full screen |

You ride at top speed by yourself, as on the phone. The arrow keys also steer, boost and slow down.

## Playing with others

[Room codes and LAN rooms](Multiplayer.md) work as they do on the phone, and phones and computers can
play in the same room. If others can't find your LAN room, your firewall may be blocking TCP port
47730 or UDP port 47731.

## How fast it runs

The game runs at your screen's refresh rate. If the computer can't keep up, it lowers the resolution
of the game a little at a time; menus and text stay sharp. On an older laptop, set Graphics to Low.
**Show frame rate** in Settings also shows the slowest frame of the last second, which is what to
look at if the game feels jumpy.

**Menu and text size** in Settings makes the menus and everything on screen in a match bigger or
smaller.

## Not there yet

- Changing the keys
- Controllers

## Your save

It's one file, `~/.local/share/holotrace/save.json`.
