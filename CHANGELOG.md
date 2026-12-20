# Changelog

## 2.2.1

- **Glancing is more forgiving.** You can glance off hits up to 60° when slow (was 45°), and the
  angle shrinks more gently with speed: about 22° at top speed (was 7°) and 12° boosting (was 3°).

## 2.2.0

- **Glancing feels real.** You bounce off a wall the way a bike would: the angle you hit at sets the
  angle you leave at, and a harder hit throws you further out and costs more speed. The bounce is a
  smooth curve in and out instead of a sharp corner.
- Anything over 45° always shatters you, however slow you're going.
- The phone gives a thump on contact, sized to how hard you hit (with Vibration on).

## 2.1.0

- **Glancing.** Clip a wall of light, a deck edge or a pillar at a shallow enough angle and you
  glance off in a spray of sparks instead of shattering: you slide along it and get knocked back.
  The faster you're going, the shallower the angle has to be; at top speed you have to be skimming
  it. Steeper hits still shatter you.

## 2.0.0

Holotrace is the new name for Ionwake, rebuilt from the ground up as a native Android game.

- **Faster on every phone.** The game no longer runs in a web view. A new OpenGL ES renderer, a
  fixed-step simulation and automatic resolution scaling keep the frame rate steady on budget
  phones.
- **Multiplayer fixed.** Joining a room no longer makes both phones glitch and stop responding.
- **Opening flyover.** Before each match the camera sweeps over the map, then swings down to your
  spawn, and every rider materialises out of light before the countdown starts. Tap to skip it
  offline.
- **Map sizes and voting.** Every deck and skyway is small, medium or large. The room leader picks
  one map or a pool, and everyone votes from four cards before the match. Ties are settled by a
  spinner.
- **Teams.** Red against Blue in any mode.
- **Bots your way.** Set a room size, add bots one at a time, pick each one's difficulty, and
  remove them like players.
- **A campaign story.** Ride for Tilly Brand's bay in the Sump, with allies who ride beside you and
  rivals to take out on the way to the champion, Halide.
- **Wake ends** now sizzle and fade, so you can see exactly where a wall of light stops.
- **Simpler lobby.** Settings you rarely change are folded under Advanced.
- **Updates itself** from GitHub releases (Settings › Updates).
- Your Ionwake save doesn't carry over; Holotrace starts fresh.
