# Multiplayer

Up to eight riders per room, people and bots together. One phone hosts: it runs the match and
sends everyone else what's happening about 20 times a second.

Everyone needs the same version of Holotrace. If yours is different, you're told who has to update when
you try to join.

## Online, with a room code

1. One person taps **Multiplayer › Host a room**. A five-letter code appears at the top of the lobby.
2. Everyone else taps **Multiplayer**, types the code under **Online** and taps **Join**.

Phones find each other through a free public matchmaking server (PeerJS), then talk to each other
directly. If your networks won't allow a direct connection, the game falls back to a relay. If a
code won't connect, check the code, then try a different network or LAN.

## On the same Wi-Fi (LAN)

1. The host taps **Host on LAN**.
2. Everyone else taps **Find games** and picks the room, or types the host's address under
   **Connect**.

LAN doesn't need the internet and has the lowest lag. Some public and office Wi-Fi networks block
phones from seeing each other; use a room code there.

## The lobby

The left side lists everyone in the room. The right side has the match settings, which only the
host can change.

- **Room size** is the most riders the room holds, people and bots together.
- **+ Add bot** adds a bot, if there's room. Each bot has a **difficulty** (Easy, Normal, Hard,
  Brutal) you can change from the dropdown next to its name, and **✕** removes it.
- When someone joins a full room, they take a bot's seat. If there are no bots left, the room is full.
- The host can remove a person with **✕** next to their name.
- People who joined tap **Ready** when they're set. The host can start whenever they like;
  riders who aren't ready still play.
- **Advanced** holds the settings you won't change often: championship format, speed class, wake
  length, endless wakes and pickups.

Someone who joins in the middle of a match waits in the lobby and rides in the next one.

## After a match

- **Rematch** starts another match straight away: same map, same settings, no second vote. Whoever is in
  the room rides, including anyone who was waiting.
- **Back to lobby** goes back to change something first.

The host picks; everyone else follows.

Every rider also gets an award beside their name in the results: the stat they stood out for, like "Most jumps · 18" or "2nd longest life · 1:38".

## The map vote

Under **Maps** the host picks either one map (**Pick one**) or a pool to vote from: **All**,
**Small**, **Medium** or **Large** (see [Modes and maps](Modes-and-maps.md#maps)).

With a pool, pressing **Start match** opens the vote for everyone in the room:

- Every map in the pool appears as a card, with a drawing of the map from above, its name and its
  size, smallest first. The list opens at its end and sweeps back up to the top, so you get a
  glimpse of every map; scroll to look again.
- Tap a card to vote. You can change your mind until the vote closes. Bots don't vote.
- The vote closes when everyone has voted, or when the clock runs out: 15 seconds, plus a second
  for every map past four (at most 30).
- The map with the most votes wins. On a tie, a highlight bounces between the tied maps, slowing
  down until it lands on one. If nobody votes, every map is in the tie.
- Then the match loads.

Championships pick their own maps, so they skip the vote. Playing offline with a pool, you get the
vote to yourself, which is a quick way to choose a map.

## Teams

Turn on **Teams** in the lobby for Red against Blue. Everyone is split evenly; tap **⇄** next to a
rider (or bot) to move them to the other side. People who joined can switch their own side.

- **Deathmatch:** the team's shatters are added together.
- **Arena:** a round goes to the side with the last rider standing.
- **Race:** points by place (10, 8, 6, 5, 4, 3, 2, 1), added up for each team.

Your wake takes a shade of your team's colour so you can tell sides apart at a glance. A team win
counts as a win for everyone on the team.

## Lag

Your own cycle responds to your controls straight away. The host tells your phone when your latest
controls reached it, so your phone can compare your cycle with the host's at exactly that moment
and ease it into line over a few frames, rather than snapping it back.

Other riders are shown slightly in the past (about a tenth of a second, more on a jittery
connection) so they move smoothly; when one respawns they simply appear at their spawn point.

Mobile data loses a message now and then. Online, the game doesn't wait for a lost one to be sent again:
the next message makes up for it. If nothing comes from the host for a second, your cycle stops and the
screen says **Waiting for the host** until it does.

For the smoothest match, have whoever's on the best connection host. If you're all in the same place, one
phone can share a hotspot and everyone can use LAN.

Only the host decides crashes, kills, pickups and laps. If the connection drops, the game tells you
and returns to the menu.
