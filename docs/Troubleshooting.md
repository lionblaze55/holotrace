# Troubleshooting

## The game stutters

Try **Low** graphics in Settings and turn on **Show frame rate** to see what changes. See
[Settings and performance](Settings-and-performance.md#getting-the-most-out-of-a-slower-phone).

## "Room not found"

The code is wrong, or the host closed the room. Codes never use 0, O, 1 or I, so there's no mix-up
between those. Ask the host to read it out again.

## "Couldn't connect to the room"

The two phones couldn't reach each other, even through the relay. This happens on some mobile
networks and strict Wi-Fi.

- Try again on a different network (mobile data instead of Wi-Fi, or the other way round).
- If you're in the same place, use **LAN** instead.
- If you run your own TURN server, add it under **Custom TURN relay** in Settings.

## "Update yours to play together"

You and the host have different versions. Update from the prompt on the main menu, or with **Check for
updates now** in Settings, and join again. If the message says the host is behind, they need to do that instead.

## LAN: "Looking for games" finds nothing

Some Wi-Fi networks (hotels, schools, offices, guest networks) stop phones from seeing each other.
Type the host's address under **Connect** instead; the host's lobby shows it. If that doesn't
connect either, the network is blocking phones from talking at all, so use a room code.

## Tilt steers the wrong way or drifts

Hold the phone the way you'll play and tap **Calibrate tilt** in Settings. If left is right, turn on
**Invert tilt**.

## The update won't install

Android may have asked whether Holotrace can install apps; allow it and tap **Update** again. If you
installed Holotrace from somewhere other than the GitHub releases, it may be signed with a different
key, and Android won't update it. Uninstall that copy first (your progress will be lost) and install
from the [download page](https://lionblaze55.github.io/holotrace/download.html).

## Something else

Open an issue on [GitHub](https://github.com/lionblaze55/holotrace/issues) with your phone's model,
your Android version, and what happened.
