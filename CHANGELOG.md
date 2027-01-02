# Changelog

## 2.12.0

- **Much smoother online matches on mobile data.** A message lost on the way used to hold up every one
  behind it, which showed as stutter and cycles in the wrong place. Now the next one makes up for it.
- **Wi-Fi stays awake while you're in a room.** Phones nap between messages to save power, which added
  lag, mostly on hotspots.
- **Rooms stay open if the host loses the room server.** It's only needed for people to join, and the host
  reconnects to it by itself.
- If the host goes quiet, your cycle stops and the screen says "Waiting for the host", instead of riding on
  by itself.
- Everyone in a room needs the same version, so update together.

## 2.11.1

- **No more bits of old trails.** After a new round started, pieces of the last round's trails could show
  up again as broken, pixelated strips.
- **The list of who shattered whom** moves out from under the on-screen buttons, and each line goes away
  after five seconds.
- Everyone in a room needs the same version, so update together.

## 2.11.0

- **Training.** Nine short lessons on an open deck, about two minutes in all, and you finish each one by
  doing it: steer, slow down, turn sharply, boost, jump a wall, glance off another, pick something up, use
  it, and shatter a slow rider. On a phone the control you need is pointed out on screen. It's offered the
  first time you open the game, and it's on the main menu after that.
- **How to play is short now.** Four tabs (Basics, Controls, Pickups and Modes) with one line for each
  thing. Controls shows the ones you use, including any keys you've changed.
- Everyone in a room needs the same version, so update together.

## 2.10.11

- **Shorter awards.** Each one is now a plain stat and its number, such as "Most jumps · 18" or
  "2nd longest life · 48s".
- **Your place on screen matches the results.** In a deathmatch with level scores, the rider with fewer
  deaths is shown ahead, as in the results. In a race, riders who have finished stay in the order they
  crossed the line.
- Tidier code: one rule for who is ahead, the HUD's text and minimap in a file of their own, and every
  test runs before a release is built.
- Everyone in a room needs the same version, so update together.

## 2.10.10

- **Rematch.** A button on the results screen starts another match straight away: same map, same settings,
  no second vote. In a room the host presses it and everyone rides, including anyone who was waiting.
- **Awards.** Everyone gets one beside their name after a match, for whatever they did most, or never did.
  They aren't all flattering.
- The buttons on the results screen stay in reach on a phone however many riders there were.
- Everyone in a room needs the same version, so update together.

## 2.10.9

- **Steady lines on the stadium stands.** From across a big arena the stands' tier lines are thinner than a
  pixel, so they broke into dashes that crawled as the camera moved. They're now drawn as continuous lines,
  fainter the further away they are. Up close the stands look as they did.

## 2.10.8

- **The glow along the arena's edge follows the wall.** It used to be a circle, so round arenas got an even
  ring but rectangular and six-sided ones only glowed in the corners, and near the wall on big arenas it
  tinted most of the screen. It's now a narrow band along the real wall on every arena, and it closes in
  with the wall.
- **New players are asked for a rider name** the first time the game starts, with a suggestion filled in.
  If you already have a name, nothing changes.

## 2.10.7

- **Emblems look the same on every device.** Some phones drew the spade (and could draw the lightning bolt)
  as a colour emoji that didn't match the rest. The game now draws all twelve emblems itself.

## 2.10.6

- **Steadier edge lines on phones.** The glowing bands along deck edges and the outlines on ramps and
  jumps could break into dashes in the distance on some phones. Android now draws with the same depth
  precision as the Linux version.
- Nothing changes on Linux. Everyone in a room still needs the same version, so update together.

## 2.10.5

- **Wakes no longer show through the wakes in front of them.** A wake further away was sometimes drawn over
  a nearer one. Sparks and glows behind someone else's wake are hidden by it too.

## 2.10.4

- Nothing new to play in this one. The code has been tidied so it's easier to look after, and matches, maps,
  music and sounds come out exactly as they did in 2.10.3.
- Everyone in a room still needs the same version, so update together.

## 2.10.3

- **No more slow motion** when you shatter someone or crash. It only happened against bots, and it felt like
  losing speed. Matches now run at the same speed against bots and people.

## 2.10.2

- **Your wake no longer flashes through your back wheel.** It could show inside the wheel for a frame or two
  each time a new piece of it was laid.
- **The thick outlines on decks and bridges show properly.** On square ones they were mostly hidden inside
  the walls.
- Kerbs on sloping hairpins no longer look saw-toothed.

## 2.10.1

- **B boosts on a controller on Android too**, as well as the right trigger, so the buttons are the same as
  on Linux. A jumps.

## 2.10.0

- **Change your keys and controller buttons on Linux**, in Settings under Keys and buttons. Pick one and
  press what you want instead. If that's already in use, the two swap.
- **B boosts on a controller** on Linux, as well as the right trigger. It used to jump, the same as A.

## 2.9.9

- **The start line is on level road on every skyway.** On Serpentine the road arrived 15 m below the line
  and jumped up to it, which looked like riding into a wall. Trefoil had a smaller step, Lattice Eight was
  still dropping at the line and Meridian was climbing up to it. All four now level out well before it.
- **Serpentine** goes down for three rows and climbs back up along the last one.
- Very old designs that used "slim" or "broad" instead of the bulk slider now load at normal bulk.

## 2.9.8

- **Controllers work on Linux.** Plug in an Xbox, PlayStation or Switch Pro controller (or one of
  several hundred others) and ride with the same buttons as on Android. Start pauses.
- **Menus work without a mouse on Linux.** The arrow keys, or a controller's D-pad or left stick, move
  a highlight from button to button; Enter or A presses it, and B goes back.
- **A master volume slider** in Settings turns everything up or down together. Music, Effects and Motor
  keep their own levels under it.
- **Glass Basin and Halo each come at one size now.** Their second-size versions are gone from the map
  vote, so every arena is simply itself.
- **The custom TURN relay setting is gone**, to keep Settings short. Room codes still connect directly
  and fall back to the built-in public relays, as before.
- Bridges follow one rule for the host and for everyone else in a room, instead of two copies of it.

## 2.9.7

- **Jumps no longer crash you near the top.** Boosting straight up the face of a tall jump counted as
  riding into a ledge just before the top. A rise now has to be steeper than any slope to be a wall.
- **Ramps take you up right across their width.** Riding up a ramp's sloping side used to end in the edge
  of the deck at the top, on every map with ramps. The side now throws you up onto the deck.
- **The ring round the boost button** fills smoothly on phones. It used to move in visible steps while
  it refilled.

## 2.9.6

- **Music.** The same five pieces, reworked for matches: a deep pulse now runs under everything, a light tick
  keeps the pace, the sound is wider, and the quiet opening no longer comes back round in the middle of a
  match. The first arena and race pieces now run at 128 beats a minute.
- **Sound effects** have less echo and reverb on them, so they sit closer and don't wash over the music.
- **Motor.** A low electric buzz over the deep hum, where before it was the hum alone.

## 2.9.5

- **Jumping over a wake in someone else's room** no longer looks for a moment like you hit it when you only
  just cleared it.
- **Rooms check versions.** Joining a room that's on a different version says who needs to update, where
  before you could join and see things that didn't match.

## 2.9.4

- In a jump, your wake stays on the back tyre as the cycle tilts.
- **Linux: the game updates itself.** When there's a new version it shows what changed. Press **Update**
  and it downloads it, closes, and starts again as the new one. (If you have 2.9.3 or older, unpack this one
  over it by hand.)
- Downloads are checked against their published checksum before they're installed.

## 2.9.3

- **Wakes start at the back tyre.** They used to start in the middle of the cycle, so riding into
  someone's back wheel counted as hitting their wake. They're also a bit lower, the height of
  a back wheel, so they run level into the tyre. They're as easy or hard to jump as before.
- **Bumping into a cycle bounces you both apart** and turns you onto a new line, the lighter one more
  than the heavier.
- **Side rams.** Drive your nose hard into someone's side in an arena and they shatter. Speed, angle
  and weight all count, and an Aegis takes the hit.
- **Turn your cycle round on the main menu** by dragging it with a finger or the mouse.

## 2.9.2

- **LAN rooms work from phones again.** A phone joining (or hosting) a LAN room was disconnected the
  moment it sent anything.
- **Quit button** in the top right corner of the main menu.
- Buttons, map cards and colour swatches have straight edges, without the cut corners.
- The light under a cycle is a soft pool on the deck. It was a round glow that the deck cut off in a
  straight line.
- **Show frame rate** also shows the slowest frame of the last second.
- **Linux:** an early version for computers. Phones and computers can share room codes and LAN rooms.
  The wiki's [Linux page](https://lionblaze55.github.io/holotrace/wiki/Linux.html) has the keys and
  what's missing.

## 2.9.1

- **The bikes ride more differently.** Turning now costs speed, and how much depends on Handling:
  least for the Razor, most for the Bastion. Acceleration matters after every corner. The Bastion
  can lean on a race track's rails and hardly slow down.
- **Simpler controls.** The joystick is the default for new players, and you always ride flat out
  unless you slow down. Pulling the stick back now eases you off in proportion before it brakes,
  where it used to be all or nothing.
- **Slowing down by feel on keyboards and controllers too.** Tap S to ease off and hold it to brake.
  Controllers use the left stick or how far you squeeze the left trigger.
- **Removed** the Buttons steering option and the Manual and Throttle speed modes, with their slider.
  If you used Buttons you'll be on the joystick after updating; change it in Settings.
- In-game help and the wiki match how the game works now.

## 2.9.0

- **Every race track rebuilt.** Twistier and harder: tight 14 m hairpins where the road narrows,
  switchback stacks, S-bends, a figure of eight that bridges over itself and a helix on Updraft.
- **Blockades instead of brick walls.** The faint walls across the road are gone. Blockades grow
  out of the rails part way across the road, drawn as dark solids with glowing edges and a kerb.
  Low ones can be jumped; new tall ones can't, so you have to ride round them.
- **Races ride like the arena.** Same speed, boost and acceleration as the arena, and the Bastion
  no longer smashes through wakes and blocks. The rails work like arena walls: scrape along at a
  shallow angle, crash if you hit them too steeply. Armor lets you take steeper hits, so heavy
  cycles survive more bumps.
- **Shorter race wakes, real slipstreaming.** Race wakes are 6 m long by default (were 18 m), and
  the slipstream is strongest just past the end of one, so you can sit on someone's tail.
- **High refresh rate.** On screens that go above 60 Hz the game now runs at the screen's top rate
  (90, 120, 144 Hz...). Turn it off in Settings to save battery.
- **Fix:** after a round or match ended, riders kept going and rode out through the arena edge.
  They now roll to a stop, and halt against walls instead of passing through them.
- Known: the Glaive is still the race favourite; balance is next.

## 2.8.3

- **Tilt steering the right way round.** Tilt was backwards on most phones, so you had to turn on
  Invert tilt. It's fixed, and Invert tilt starts off again for everyone; turn it on only if your
  phone still steers backwards.
- **Drawn turn arrows.** The arrow that flashes when you swipe for a sharp turn, and the arrows on
  the left and right steering buttons, were font characters that some phones don't have, so they
  showed as crossed-out boxes. They're drawn arrows now: the swipe flash is a faint see-through
  cyan arrow that fades out quickly, and the buttons have holo arrows.

## 2.8.2

- **Everything is free and open.** No more credits: every paint, helmet and wake style is there
  from the start, and every campaign event can be played in any order (ticks still show what you've
  cleared). Old saves keep their progress, designs and stats.
- **Shake to jump.** Turn it on in Settings and a quick shake of the phone jumps, whatever steering
  or speed controls you use. It's off by default, needs a firm shake (more than a bump in the hand),
  and one shake is one jump.

## 2.8.1

- **Ramp sides throw you up.** Ride into the steep sloping side of a ramp and it launches you
  upward at its angle, like a quarter-pipe, instead of crashing you. Hit a tall bank square-on and
  most of your speed goes up (about 8 m high at most); a low bank or a glancing hit keeps more of
  it going forward. Come down onto a bank from the air and you just land on it.
- **Cleaner horizon.** The floor's grid lines fade out as they crowd together in the distance,
  instead of stacking into a bright band that looked like a wake. Up close the floor is unchanged.

## 2.8.0

- **Every arena redesigned** to be faster and more fun to ride:
  - **Real levels.** Low decks are about 4.5 m up, then 8 m, then 12 to 15 m, instead of 2 to 4 m.
  - **Steep, straight ramps** (about 21°) that you can fly off the top of. Their sides slope down,
    so cutting across the foot of one no longer kills you.
  - **Diamond jumps everywhere:** four-sided, so they throw you from any side, and you can bank off
    their faces.
  - **Bridges you can ride under.** Overpass and Causeway now have proper bridges with riders
    above and below, and wakes on different levels don't touch.
  - **Bigger large maps** (2.3 times the base plan instead of 1.8), with more open space.
  - **Thick outlines** along every edge you can crash into: deck tops, bridge edges, ramp sides,
    jumps.
- **New large arena: Undercroft.** A high square rim round a sunken bowl, crossed by a great
  bridge. Diamonds and ramps down in the bowl and under the bridge, kickers on the rim that throw
  you out over it, and launch pads on its corners.
- Glass Basin stays a wide open disc with launch pads.
- `LevelsTest` rides up every ramp, over every diamond from all four sides and under every bridge.
  The desktop preview has a `view` shot for seeing a whole arena.

## 2.7.4

- **Tuning is gone.** Each cycle rides as it is, so every rider on the same cycle is equal. The
  Stock/Tuned room option is gone with it.
- **Six stats**, each a bar from 0 to 10: top speed, acceleration, handling, armor, boost and
  recharge. Each is 7 on one cycle, 3 on another and 5 on the other two. The Dart is even at 5;
  the Razor is quick and nimble but light and slowest flat out; the Glaive is the fastest flat out
  with the biggest boost, but slow to get going and slow to recharge; the Bastion is the heaviest
  and recharges fastest but turns wide and has a small boost bar. The garage shows what each
  cycle's stats mean on the track.
- **Races are a toss-up.** The fastest cycle has to brake and pick its way through, so the others
  can keep up or pass. In a test of 32 bot races with two of each cycle, every cycle won some.
  - Races steer exactly like the arena.
  - Acceleration tails off as you near top speed, so quick cycles pull away out of corners and
    the Glaive takes longest to reach its top speed.
  - **Road blocks:** slaloms, gates and tight chicanes on some tracks (lots on Breaker, Ember,
    Glasswater and Meridian). Crash into one and you respawn.
  - **Jump walls:** barriers right across the road on some tracks. Jump them or crash.
  - Landing a jump costs a little speed.
  - The Bastion's armor smashes through wakes, walls and blocks in races, at the cost of most of
    its speed.
  - Slipstream: riding close behind another rider pulls you along, up to 12% faster. A halo in
    your colour, with air streaming back over it, shows when you're in someone's tow.
  - A Surge lasts longer the further back you are, from 2 seconds for the leader to 4.5 for last.
  - Four rows of pickups per lap instead of two.
  - Bots brake for corners and blocks, jump the walls, and never lift on the run-up to a gap.
- **Wake, light lines and wheel lights always match.** They're now one colour, "Wake and lights"
  in the garage, so you can always tell whose wake is whose. Saved designs with separate light
  colours switch to their wake colour.
- **New motor sound:** a deep, smooth electric hum (the old one was almost silent on a phone
  speaker). The bottom end swells in a slow wave and a soft singing tone rides above it; both
  speed up and rise with your speed and boost, and sink as you brake.
- **Smoother online play**, tested with a simulated match on every arena and several tracks over
  LAN, Wi-Fi, mobile and bad connections:
  - The host now tells your phone exactly when your controls reached it, so your own cycle is
    checked against the right moment and corrected gently over a few frames. On a mobile
    connection it no longer snaps back; on a bad one it snaps about twice a minute instead of
    30 times.
  - Other riders appear at their spawn point when they respawn, instead of sweeping across
    the arena from where they crashed (in deathmatch this happened 30 to 60 times a minute).
  - Other riders are placed using the host's own clock, so a jittery connection no longer shakes
    them, and the delay grows only as much as the connection needs.
  - After a respawn on Lattice Eight your phone could put you on the road under the bridge; it now
    looks at height too.
- **Faster:** the sound takes about a third less CPU (the mixer alone four times less): its
  delays, filters and oscillators no longer divide or work out logarithms and exponentials every
  sample. The HUD's minimap keeps its outline instead of rebuilding it 12 times a second, and the
  renderer makes less garbage each frame. `PerfTest` times all of this.

## 2.7.3

- **New icon** to match the new wheels: looking into a holo wheel, with a dark tyre, the bright
  near rim, the far rim inside it and the glow lining the tyre between them. The website's icon
  and favicon match. `tools/icon.py` draws them all.

## 2.7.2

- **New wheel glow.** The two flat discs inside each holo wheel are gone. The inside of the tyre
  now glows evenly between the two bright rim rings, and the middle of the wheel stays open.
  The Hubless style is still hollow, and Spokes, Solid and Rotor are unchanged.

## 2.7.1

- **Fixed the Bastion's body poking into its front wheels.** The piece joining the body to each
  wheel cover had a corner inside the wheel, visible through the rim. It now stays behind the tyre.

## 2.7.0

- **A new soundtrack.** Five original pieces in a French-house and electro style: one for the
  menus, two for the arena and two for races. Filtered intros open into pumping drops, with
  robot-voice and wide saw leads. In a match the music builds under the countdown and drops on GO.
- **Every sound effect redone**, and tuned to the key of the music so nothing clashes. Menu clicks
  and other constant sounds are softer; shatters, wins and GO are bigger. New sounds for boosting,
  buying, going back and locked items.
- **Stereo sound**, with an echo in time with the music.
- **The main menu fits the screen** without scrolling.

- **The Bastion is one piece.** Its front wheels sit wide beside the nose, and the body sweeps out
  and up over the back of each tyre the way the bikes' shells wrap their wheels. It stays flat in
  turns and its wheels no longer steer on their own, so the suspension arms are gone.

## 2.6.0

- **Four cycles, each with its own look.** The Razor is smaller, with a tail that kicks up over the
  rear wheel. The Glaive is longer and lower on bigger wheels, with a blade along each side. The
  Drift and Comet are gone; a saved design that used one becomes a Dart, and the rivals who rode
  them have new rides.
- **The Bastion steers instead of leaning.** Its front wheels sit wide on curved suspension arms
  and turn into corners while the trike stays flat. The rider leans in to hold it down.

## 2.5.0

- **The map vote shows every map in the pool**, in a grid of smaller cards that scrolls. When it
  opens, the list sweeps up from the end so you see every map and know it scrolls. With more maps
  to look through, the vote runs a little longer (up to 30 seconds).
- **Code tidy-up.** The match code is split into the match itself, what you can hit, and the bots;
  leftovers from the old armor plates and cycle prices are gone; every file is commented.

## 2.4.0

- **Every cycle is free.** The Razor, Drift, Glaive and Comet no longer cost credits or need the
  campaign. Only some paints, helmets and wake styles are locked now; the Apex tiers give a wake
  colour and 1000 credits instead of a cycle.
- **Try before you buy.** Tap a locked paint, helmet or wake style to see it on your cycle, with a
  bar showing its price or how to unlock it.
- **Tuning is free, and every setting is a tradeoff.** Gearing (acceleration or top speed), Steering
  (top speed or tight turns), Plating (light and quick, or heavy) and Capacitor (fast refill or a
  big boost), each from −2 to +2, with a sheet showing what they do to your numbers.
- **Armor no longer soaks up hits.** Instead it makes glancing more forgiving: a heavy cycle can
  glance off walls at steeper angles and higher speeds, a light one has to be gentler.
- **Head-on rams have a winner.** Whoever hits harder, weight times speed, rides through and
  shatters the other; even hits still shatter both.

## 2.3.0

- **Five new arenas.** **The Oval**, a plain flat oval with a low diamond in the middle to jump off;
  and four with levels to climb and drop from: **Overpass** (two bridges and a higher crossing),
  **Citadel** (a walkway round a sunken yard, and a keep), **Steps** (a ridge of terraces) and
  **Spire** (a wide tier with a tall top you reach from the pads).
- **No more view-blocking pillars.** Fourfold's monoliths are now raised blocks with ramps up,
  Halo's core is a plateau you launch onto, Twin Lens and Hive have low platforms to hop onto, and
  the Narrows' glass walls are low rails you can jump.
- **Launch pads throw you far higher**, about 11 m, high enough for the tallest decks.
- **Crests throw you into the air.** Riding up a ramp or over a rise at speed carries you off the
  top instead of sticking to the ground.
- **Ziggurat's top tier can be reached**: its inner ramps now actually lead up onto it.
- Round starts no longer put anyone on or right beside a raised deck.

## 2.2.2

- **No more invisible walls round pillars.** The crystal pillars on Halo, Hive and Twin Lens were
  drawn as six-sided columns but solid as circles, so you hit thin air beside their flat faces
  (over five metres of it round Halo's core). They're now drawn to match exactly what you hit.
- **Glancing no longer swerves you away from walls that aren't there.** The look-ahead that starts
  the bounce curve treated pillars as squares; it now sees their real shape.
- **The very end of a wall isn't solid any more.** The last piece is already sizzling away on
  screen, so it no longer stops you.
- **No more glitching through a wall while bouncing.** A bounce could put a rider back across a
  nearby wall, or leave their wake poking through the one they hit. Riders who joined a room also
  saw themselves ride through a wall for a moment before the host's bounce arrived; their phone now
  stops them at the wall and follows the host's bounce straight away.
- **The closing deck edge is deadly again.** Once an arena round's deck starts closing in, its edge
  shatters you instead of bouncing you, so rounds always end.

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
