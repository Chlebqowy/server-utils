# Changelog

Shown in game by `/server-utils version`, and to admins on their first join after an update.
Each release is a `## <version> - <date>` heading with `- ` lines; a line may continue indented.

## 2.0.1 - 2026-12-20

- `/dummy armor` with a custom item (`item[...]`) keeps only what protects the dummy and its look. Before, it could put
  the dummy on everyone's locator bar, or make it big enough to push mobs and press plates some blocks away
- Dispensers no longer put armor on a dummy nobody else can see, where it was lost. Dummies don't press
  pressure plates or tripwires and don't push anything
- A dead dummy keeps its armor and skin if you use `/dummy` before it is back, and it comes back even if
  nobody was near or the server restarted in the meantime
- Dummy armor never wears out; Thorns used to break it
- The damage before armor is right for anvils on a dummy with a helmet, and armor that changes the maximum
  health leaves the dummy at full health
- `/dummy armor <head|chest|legs|feet> none` takes off one piece. Armor for another slot is refused; it did nothing
- `/dummy skin` refuses names too long to be a player's, which disconnected you

## 2.0.0 - 2026-12-19

- `/vanish`: you seem offline while you walk around unseen. Everyone is told that you left, and you are gone from the
  world, the tab list, `/list`, name suggestions and the server list. Mobs, arrows, pressure plates and sleeping
  players don't notice you. It lasts through death and rejoining until you use `/vanish` again
- `/viewplayer` vanishes you the same way. Before, you still showed up in `/list`, the server list and name suggestions
- `/commands`: everyone can list the commands of this mod that they may use. Players are told about it on their first
  join after an update, admins get a button for it with these notes
- `/smallcaps <text>` turns text into ꜱᴍᴀʟʟ ᴄᴀᴘꜱ that you copy with a click, like for `/prefix` or a sign
- New config section `vanish` with `fake-messages`, `pick-up-items`, `immune` and `reminder`, and options
  `commands vanish` (admins only by default), `commands commands` and `commands smallcaps`

## 1.10.0 - 2026-12-19

- `/playervote run <command>` and `/playervote ask <text>`: votes among all players, like `/adminvote`. They pass
  with 80% yes if at least 8 players vote. New config section `player-vote` and option `commands playervote`
- Both: a vote no longer fails before its time is up, so admins can still change their vote or join.
  It still passes early once enough said yes

## 1.9.0 - 2026-12-19

- `/duel <player>` asks someone nearby to a duel, right where you both stand. Whoever dies keeps their items and
  levels and goes back to where they started
- AFK and its protection are off during a duel, and the two can hurt each other even with PvP off. Other players can
  still hurt them too
- New config section `duel` and option `commands duel`, for everyone by default
- Target dummies' Thorns armor no longer hurts you

## 1.8.1 - 2026-12-19

- Fixed farms with a fake player slowing down or stopping while nobody is online. Since 1.6.3 hostile mobs that players
  left behind in other loaded chunks never despawned, and filled the mob cap. A fake player lets them
  despawn again, anywhere in its dimension

## 1.8.0 - 2026-12-19

- `/viewplayer on <player>`: hides you from the tab list, makes you a spectator and shows what they see. It follows
  them through teleports, deaths and dimensions. Sneak to look around on your own
- `/viewplayer off` puts you back where you were, in your old game mode. So does leaving, or them leaving
- New option `commands viewplayer`, admins only by default

## 1.7.0 - 2026-12-19

- `/adminvote run <command>`: admins vote, and the command runs if it passes, as the admin who asked
- `/adminvote ask <text>`: a vote on anything else, for somebody to do by hand
- It passes with 80% yes if at least 3 admins vote, within 2 minutes. New config section `admin-vote`
  with `percent-for`, `min-admins` and `seconds`, and `commands adminvote`

## 1.6.4 - 2026-12-19

- `/invsee` and `/endersee` no longer duplicate or lose items when the player respawns or leaves the End while
  the view is open, and a dead player's inventory can't be opened, since items put there would be gone
- Offline players: your own items are saved together with theirs, so a crash can't duplicate or lose what you
  moved. A change that can't be saved is undone, with a message
- Offline players: items the game can't read (from a removed mod) and stacks over the usual limit are kept

## 1.6.3 - 2026-12-19

- A chunkload's fake player now only counts for the chunks of that chunkload. Before, mobs, spawner blocks and
  Nether portals in any loaded chunk up to 128 blocks away noticed it too. A farm that spans several
  chunkloads needs them merged, or a fake player for each

## 1.6.2 - 2026-12-19

- `/playtime list [page]`: everyone's playtime, most first, offline players included. `/playtime list no-afk`
  leaves AFK time out, and a format can go last

## 1.6.1 - 2026-12-19

- `/playtime` commands take a format last, like the Linux `date` command: `/playtime Alex +%H:%M`.
  `%d %H %M %S` are days, hours, minutes and seconds, `%-H` has no leading zero, `%s` is all in seconds

## 1.6.0 - 2026-12-19

- `/playtime [player]`: how long you or anyone else has played, online or offline, with the AFK part
- `/playtime no-afk [player]` leaves AFK time out
- `/playtime days [player]` splits it into days, `/playtime days no-afk [player]` without AFK time
- The total includes everything from before this update; AFK time and days are counted from now on
- New options `commands playtime` and `playtime days-shown`

## 1.5.1 - 2026-12-19

- AFK players are safe: no damage or harmful effects, mobs ignore them and they don't fall
- With `/afk` it starts after 5 seconds (`afk protection-seconds`), so it is no way out of a fight. Players
  who went AFK by standing around are protected at once (`afk idle-skips-wait`). Any action ends it
- New options `afk immune`, `explosions-hurt` (off by default), `hidden-from-mobs` and `no-gravity`

## 1.5.0 - 2026-12-18

- `/dummy`: a target dummy with a player's health that only you can see, with `/dummy armor`
- Exact damage of every hit for its owner, floating and on the action bar
- Projectiles fly through it and still hit it; other players can't see, touch or hit it
- Its death message goes to everyone, and its owner gets the time from first hit to death
- New config section `dummy` and `commands dummy`
- The dummy wears its own skin, a burlap target dummy; `/dummy skin <dummy|mine|player>` changes it

## 1.4.1 - 2026-12-18

- Renamed to Chlebqowy Server Utils. The mod id, `/server-utils` and the config file stay the same
- With SkinsRestorer: `skinsrestorer hide-launcher-warning` hides its third-party launcher warning
  for offline-mode players
- With SkinsRestorer: `skinsrestorer hide-update-warning` hides its "outdated" message to admins and
  the update banner in the console. Both are on by default

## 1.4.0 - 2026-12-18

- `/server-utils version` shows the installed version and the changelog of any release
- Admins get the changelog on their first join after an update, every skipped release included
- New option `general changelog-on-join`

## 1.3.0 - 2026-12-18

- AFK: idle players get a dark gray `[AFK]` in the tab list; `/afk` marks yourself
- Optional AFK kick (`afk kick-minutes`), admins exempt unless `afk kick-admins`
- `/invsee` and `/endersee` open a player's inventory or ender chest, also for offline players
- Opening and using those views goes into the admin log

## 1.2.0 - 2026-12-18

- Admin log in `logs/server-utils-admin.log`, read with `/server-utils log [lines]`
- Players are told when an admin changes their chunkloads or limit, on join if they were offline
- `/chunkload limit <player> [chunks|reset]` sets one player's chunk limit
- `/chunkload info` and `/chunkload usage server` show mobs, items, block entities and redstone blocks
  per kind of block
- `/perm-effect give|remove @everyone`, with players left out when their effect is removed
- Permanent effects removed while a player was offline are taken off when they join

## 1.1.0 - 2026-12-18

- Admins: `/chunkload usage server`, `/chunkload list <player>`, `/chunkload add ... for <player>`,
  `/chunkload remove` and `removeall` for other players
- Admins: `/namecolor`, `/prefix` and `/suffix ... for <players>`

## 1.0.0 - 2026-12-18

- Chunkload, Classic String Dupe and NameColors in one mod, with the SkinsRestorer login fix
- Overlapping chunkloads: shared chunks stay loaded while one of them is active, with a warning
- `/perm-effect`: effects that last forever, even through death
- One config command, `/server-utils <section> <option> <value>`, applied at once
- Every command can be set to `disabled`, `admin` or `all`
