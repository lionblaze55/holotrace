# Garage

The garage is where you change your cycle and rider. Your cycle turns slowly on a stand behind the
menus, so you see every change as you make it.

## Tabs

- **Cycle:** the chassis, with different Top speed, Acceleration, Handling and Armor. Every cycle is yours from the
  start.
- **Body:** fairings, wheels and the details on the frame. **Reset body to stock** puts it back.
- **Paint:** the main colour, the trim, and the wake and lights. The wake, the light lines and the
  wheel lights are always one colour, so you can always tell whose wake is whose. The cycle and the
  rider always share a theme, so the rider's suit follows the bike. **Shuffle colours** picks a random scheme and **Undo** takes
  it back.
- **Rider:** helmet, suit and emblem, and your rider name.
- **Tuning:** four free settings, each a tradeoff (below).
- **Designs:** keep a few designs to switch between, or share one.

## Cycles

| Cycle | Top speed | Acceleration | Handling | Armor | What it is |
|---|---|---|---|---|---|
| Dart | 5 | 5 | 5 | 5 | The all-rounder: even in everything, and tunes any way you like. |
| Razor | 3 | 7 | 7 | 3 | Small and light, with a tail that kicks up over the rear wheel. Quick off the line and turns inside anything, but slow flat out and loses rams. |
| Glaive | 7 | 3 | 5 | 5 | Long and low on big wheels, with a blade along each side. The fastest at the top end, but slow to get there. |
| Bastion | 5 | 5 | 3 | 7 | The trike. Two front wheels set wide, with the body sweeping out over each; heavy and hard to kill, but turns wide. It stays flat in turns instead of leaning. |

Every cycle has 20 points. Each stat is 7 on one cycle, 3 on another and 5 on the other two, so
none is simply better.

## Locked items

Only some paints, helmets and wake styles are locked; everything else is free. Tap a locked one
(marked 🔒) to try it on: your cycle wears it on the stand, and a bar shows what it costs or which
part of the campaign unlocks it. **Buy** keeps it; **Take it off** puts yours back.

## Stats

Each stat is a bar from 0 to 10.

- **Top speed** is how fast you go flat out, before boosting.
- **Acceleration** is how quickly you get there, after a turn, a jump or a respawn.
- **Handling** sets how tight you turn.
- **Armor** is weight. A heavier cycle hits harder in a ram, wins head-on rams against lighter
  ones at the same speed, and can glance off walls at steeper angles and higher speeds. Armor never
  absorbs a hit: ride straight into a wall and you shatter, however heavy you are.

Every cycle's boost bar is the same size.

## Tuning

Tuning moves points between the stats, for free. Each stat has **−** and **+** buttons and moves up
to three steps either way, staying between 0 and 10. Every stat is tied to exactly one other, and
they go round in a ring:

| Raise | and it costs | because |
|---|---|---|
| Top speed | Acceleration | taller gearing |
| Acceleration | Armor | you shed plating to get quicker |
| Armor | Handling | heavy plating steers slower |
| Handling | Top speed | quick steering is twitchy at speed |

Lowering a stat gives the step back to the same one. So a tuned cycle always has the same 20 points
as a stock one, just spent differently. With full tuning, the best cycle at a stat can take it to
10 (a Glaive to 10 top speed, say), and the worst can drop it to 0.

Green steps on a bar are ones you've gained; orange outlines are ones you've given up. The sheet
beside the bars shows your cycle's numbers as tuned. Tuning counts in the campaign, quick play and
any room that doesn't use stock cycles; online, a tune that doesn't add up arrives as stock.
Switching to a cycle your tune doesn't fit resets it.

## Credits

You earn credits for every match: a little for finishing, more for each rider you shatter and for
placing well. Campaign events pay more, the first time most of all. Credits buy locked paints,
helmets and wake styles.

## Sharing designs

A design is everything in the Cycle, Body, Paint and Rider tabs. On the Designs tab:

- **Copy** puts the design on the clipboard as a short piece of JSON.
- **Share** sends it with any app on your phone.
- **Paste and apply** loads a design someone sent you.
- **Save** keeps the current design in your list, where **Use** switches back to it.

A pasted design only uses things you own. For anything you haven't unlocked yet, you keep your
current one, and the garage tells you which ones it skipped.
