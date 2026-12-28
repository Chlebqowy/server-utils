# Chlebqowy Server Utils

> **Opinionated, and made for my own server.** This is the set of server tweaks I want, built the way I
> like them. It isn't meant to be a general-purpose mod: defaults, features and changes follow what my
> server needs, and things can change or go away without notice. You're welcome to use it, read it or
> fork it (MIT), but I don't take feature requests or promise support.

Fabric mod for **dedicated servers**, Minecraft 26.3. Players need nothing installed.

One mod with one config command. It combines Chunkload, Classic String Dupe and NameColors,
adds permanent effects, and includes SkinsRestorer fixes. Remove those mods and
`sr-login-fix` when you install it: the game refuses to start with both.

Needs Fabric Loader 0.19.5+, Fabric API and Java 25.

| Command | Who (default) | |
| --- | --- | --- |
| `/commands` | all | The commands of this mod that you may use |
| `/chunkload ...` | all | Named chunkloads with limits, fake players and chests |
| `/namecolor`, `/prefix`, `/suffix` | all | Your name color and the text before and after your name |
| `/smallcaps <text>` | all | Turns text into ꜱᴍᴀʟʟ ᴄᴀᴘꜱ to copy |
| `/perm-effect ...` | admin | Effects that last forever, even through death |
| `/afk` | all | Mark yourself AFK until you do something |
| `/playtime ...` | all | How long you or others have played, in total or per day, with or without AFK time |
| `/invsee <player>`, `/endersee <player>` | admin | Open a player's inventory or ender chest, online or offline |
| `/dummy ...` | all | A target dummy only you can see, with exact damage numbers |
| `/duel <player>` | all | A fight on the spot where whoever dies keeps everything and goes back to where they started |
| `/boatmobile [boats\|land\|fly]` | only me | Stacked boats that drive fast and fly |
| `/vanish` | admin | Seem offline while you walk around unseen |
| `/viewplayer on <player>`, `/viewplayer off` | admin | Watch a player unseen, then return to where you were |
| `/adminvote ...` | admin | A vote among admins, to run a command or about anything else |
| `/playervote ...` | all | The same among all players |
| `/server-utils [section] [option] [value]` | admin | Every setting. Changes apply at once |
| `/server-utils version [release]` | admin | The installed version and a release's changelog |

The string dupe and the SkinsRestorer fixes have no command of their own.

## Config

Everything is set with `/server-utils`. A change applies at once and is saved in
`config/server-utils.json`. Nothing needs a restart or reload. The file is only read at startup.

```
/server-utils                                   sections
/server-utils chunkload                         options of a section, click one to change it
/server-utils chunkload max-chunks-player 12
/server-utils commands prefix admin
```

The first start takes the settings from an old `config/chunkload.json`.

### Version and changelog

`/server-utils version` shows the installed version and its changelog, with buttons for every other
release. Admins get the changelog once, on their first join after an update, with every release they
skipped. Other players get one line about `/commands` instead. Turn both off with `general changelog-on-join`. The full list is in [CHANGELOG.md](CHANGELOG.md).

### Admin log

Config changes, permanent effects, name colors set for others and every change to someone else's
chunkload are written to `logs/server-utils-admin.log` with the time and who did it. Read it in game:

```
/server-utils log          last 50 lines
/server-utils log 200      last 200 lines (up to 1000)
```

Over 5 MB the file moves to `server-utils-admin.1.log`.

### `general`

| Option | Default | |
| --- | --- | --- |
| `admin-permission-level` | `3` | Operator level that counts as admin |
| `admin-log` | `true` | Write admin actions to `logs/server-utils-admin.log` |
| `changelog-on-join` | `true` | On the first join after an update, show admins what changed and tell players about `/commands` |

### `commands`

Each command is `disabled`, `admin` or `all`. Disabled commands disappear for everyone.

| Option | Default |
| --- | --- |
| `commands` | `all` |
| `chunkload` | `all` |
| `namecolor` | `all` |
| `prefix` | `all` |
| `suffix` | `all` |
| `smallcaps` | `all` |
| `perm-effect` | `admin` |
| `afk` | `all` |
| `playtime` | `all` |
| `invsee` | `admin` |
| `endersee` | `admin` |
| `dummy` | `all` |
| `adminvote` | `admin` |
| `playervote` | `all` |
| `viewplayer` | `admin` |
| `vanish` | `admin` |
| `duel` | `all` |
| `boatmobile` | `all`, but only ever for me |

Permission mods that support the Fabric permission API can use `serverutils:admin`, and
`serverutils:command.<name>` to give a command to more players or take it from some.

### `chunkload`

| Option | Default | |
| --- | --- | --- |
| `public-server-list` | `true` | Everyone can see all chunkloads, with coordinates. When false, only admins |
| `max-chunks-server` | `16` | Most chunks of all chunkloads together |
| `max-chunks-player` | `8` | Most chunks of one player, unless `/chunkload limit` sets their own. A chunk in two of their chunkloads counts once |
| `admins-bypass-limits` | `true` | Admins can go over both limits. Their chunks still count |
| `allow-overlap` | `true` | A player's chunkloads may share chunks |
| `notify-owners` | `true` | Tell players when an admin adds, changes or removes their chunkloads or limit. Offline players are told when they join |
| `fake-players` | `true` | When false, fake player positions are kept but ignored |
| `keep-server-awake` | `true` | Keep an empty server ticking while something is loaded, ignoring `pause-when-empty-seconds` |
| `chest-check-ticks` | `20` | How often loaded chests are checked |
| `chest-full-when-no-empty-slot` | `false` | Count a chest as full once every slot is in use, even if stacks could still grow |

### `string-dupe`

| Option | Default | |
| --- | --- | --- |
| `enabled` | `true` | When false, tripwire hooks behave as in vanilla 26.3 |
| `log` | `true` | Console line the first time a farm dupes, then at most one summary per minute |

### `name-colors`

| Option | Default | |
| --- | --- | --- |
| `formatting-codes` | `true` | Plain text may use `&` codes. When false, `&` is shown as it is |
| `rich-text` | `true` | Prefix and suffix may be text components |
| `obfuscated` | `false` | Prefix and suffix may use scrambling text (`&k`) |
| `max-length` | `32` | Most visible characters in a prefix or suffix |
| `leave-teams` | `true` | Players in another team may leave it for their name color, after confirming |

### `perm-effect`

| Option | Default | |
| --- | --- | --- |
| `active` | `true` | When false, the list is kept but the effects are taken away |
| `particles` | `false` | Permanent effects show particles |
| `icon` | `true` | Permanent effects show an icon on screen |
| `max-strength` | `256` | Highest strength `/perm-effect give` accepts |
| `check-ticks` | `20` | How soon an effect removed by milk, a totem or `/effect clear` comes back |

### `afk`

| Option | Default | |
| --- | --- | --- |
| `enabled` | `true` | Mark idle players AFK |
| `minutes` | `5` | Minutes without activity before a player is AFK |
| `kick-minutes` | `0` | Kick players idle this long. `0` never kicks |
| `kick-admins` | `false` | Admins are kicked too |
| `announce` | `false` | Tell everyone in chat when someone goes AFK or comes back; otherwise only the player is told |
| `protection-seconds` | `5` | Seconds after going AFK until the player is protected. `0` protects at once |
| `idle-skips-wait` | `true` | Players who went AFK by standing around are protected at once; only `/afk` has to wait |
| `immune` | `true` | Protected players take no damage and get no harmful effects. `/kill` still works |
| `explosions-hurt` | `false` | Explosions still hurt and push them |
| `hidden-from-mobs` | `true` | Mobs ignore them. Turn it off for farms where mobs must chase an AFK player |
| `no-gravity` | `true` | They don't fall, even when the block under them goes away |

### `playtime`

| Option | Default | |
| --- | --- | --- |
| `days-shown` | `7` | How many days `/playtime days` lists, today included. Older days are kept |

### `dummy`

| Option | Default | |
| --- | --- | --- |
| `reset-seconds` | `5` | A dummy not hit for this long is back to full health. `0` never resets |
| `respawn-seconds` | `3` | A dummy that died comes back after this long, with the same armor. `0` never |
| `death-message` | `true` | Everyone sees a dummy's death message, like a player's (the `showDeathMessages` game rule still applies) |
| `damage-numbers` | `true` | Each hit's damage floats above the dummy, besides the action bar |

### `admin-vote`

| Option | Default | |
| --- | --- | --- |
| `percent-for` | `80` | Percent of the votes given that must be yes |
| `min-admins` | `3` | How many admins must vote, whoever started it included. A vote can't start with fewer online |
| `seconds` | `120` | How long a vote lasts. It can pass earlier, but not fail earlier |

### `player-vote`

| Option | Default | |
| --- | --- | --- |
| `percent-for` | `80` | Percent of the votes given that must be yes |
| `min-players` | `8` | How many players must vote, whoever started it included. A vote can't start with fewer online |
| `seconds` | `120` | How long a vote lasts. It can pass earlier, but not fail earlier |

### `vanish`

| Option | Default | |
| --- | --- | --- |
| `fake-messages` | `true` | Tell everyone that a player left when they vanish, and joined when they appear |
| `pick-up-items` | `false` | Vanished players pick up items and experience, which others see disappear |
| `immune` | `true` | Vanished players take no damage. `/kill` and the void still work |
| `reminder` | `true` | Keep showing you above the hotbar that you are vanished |

### `duel`

| Option | Default | |
| --- | --- | --- |
| `request-seconds` | `60` | How long a request can be accepted |
| `countdown-seconds` | `3` | Seconds after accepting until the two can hurt each other |
| `max-minutes` | `10` | A longer duel is a draw |
| `max-distance` | `100` | Most blocks between the two. Farther apart, a duel can't start, and a running one is a draw |
| `return-winner` | `false` | The winner goes back to where they started too |
| `announce` | `true` | Tell everyone in chat who won; otherwise only the two are told |

## Permanent effects

```
/perm-effect give <players>|@everyone <effect> [strength]    strength 1 is the normal effect, 2 is level II
/perm-effect remove <players>|@everyone <effect>|all
/perm-effect list [players]                                  with [x] buttons to remove one
```

`@everyone` effects go to every player, new ones included. A player's own effect of the same kind
replaces everyone's. Removing an effect from a player also leaves them out of everyone's; giving it to
them again brings it back.

Players can be offline. Their effects start when they join, and effects removed while they were away
are taken off then. After death they are back at
once, and after milk or a totem within `check-ticks`. Giving an effect again changes its
strength. A stronger potion or beacon effect is left alone and the permanent one comes back
when it runs out. Instant effects like Instant Health can't be permanent.

## AFK

Players who don't move (any key), chat, use commands, use or hit things or click in their inventory for
`minutes` are AFK: their tab list name gets a dark gray `[AFK]` after it, keeping their name color,
prefix and suffix. Only turning the camera doesn't count, the same as the game's own idle kick. `/afk`
marks you at once. Anything you do brings you back.

AFK players are also safe: nothing hurts them, mobs ignore them and they don't fall. After `/afk` that takes
`protection-seconds` to start, so it is no way out of a fight; after standing around it starts at once.
It ends the moment they do something, so whoever is in the air then falls. Nobody is protected while
gliding. Water, pistons and other players can still push them.

## Playtime

```
/playtime [player]                total, and how much of it was AFK
/playtime no-afk [player]         without AFK time
/playtime days [player]           today, yesterday and the days before
/playtime days no-afk [player]    the same without AFK time
/playtime list [page]             everyone, most played first
/playtime list no-afk [page]      the same without AFK time
```

Without a name it is your own. Others can be online or offline. The total is the game's own play time
statistic, so it includes everything from before the mod. The game doesn't record AFK time or days, so both
are counted from 1.6.0 on. Time is AFK while a player has the `[AFK]` tag; the idle minutes before
the tag appears count as played. Days start at midnight in the server's time zone.

The list has everyone with a statistics file in the world, 10 per page. Click a name for that player. Players who
haven't joined since 1.6.0 was installed, nor in the last month, only count in the sum: the server has forgotten
their names.

Every form takes a format as its last argument, written like the one of the Linux `date` command:

```
/playtime +%-d days, %-H hours    2 days, 5 hours
/playtime Alex +%H:%M             53:03
/playtime days no-afk Alex +%T    01:30:00 for each day
```

| Code | |
| --- | --- |
| `%d` `%H` `%M` `%S` | Days, hours, minutes, seconds, with at least two digits |
| `%-d` `%-H` `%-M` `%-S` | The same without a leading zero |
| `%R`, `%T` | `%H:%M` and `%H:%M:%S` |
| `%s` | All of it in seconds |
| `%%` | A `%` |

The largest unit in the format takes everything above it, so no time goes missing: without `%d`,
2 days and 5 hours are 53 hours.

## Target dummy

```
/dummy                                      a dummy 2.5 blocks in front of you, replacing your old one
/dummy armor <leather|chainmail|copper|iron|golden|diamond|netherite>
/dummy armor mine                           a copy of the armor you wear, enchantments included
/dummy armor none
/dummy armor <head|chest|legs|feet> <item>  one piece, e.g. diamond_chestplate[enchantments={protection:4}]
/dummy armor <head|chest|legs|feet> none    takes off one piece
/dummy skin <dummy|mine|player>             the dummy skin, your skin or another player's
/dummy reset                                back to full health
/dummy remove
```

![The dummy skin: a burlap sack with stitched eyes, a target on the chest and wooden legs](tools/dummy-skin/preview.png)

A player-shaped dummy (a vanilla mannequin) with a player's 20 health, wearing its own skin: a burlap
sack with stitched eyes, a target on its chest, straw hands and wooden post legs. Armor, enchantments and effects
reduce damage exactly as they would for a player wearing them; the game's damage cooldown applies too.

- **Only you see it.** Other players' clients are never told it exists: it doesn't render for them,
  has no hitbox for them, doesn't stop them placing blocks, and their melee can't reach it. It doesn't
  push anything or press pressure plates, and dispensers don't put armor on it.
- **Every hit** shows its exact damage to you, floating above it and on your action bar, with the
  damage before armor and the health left: `-6.25 (8 before armor)  13.75 / 20 HP`. Its health is
  also under its name.
- **Projectiles fly through it and still hit it.** Arrows, tridents and the like damage it but
  keep flying, so it can't be used as a shield. Wind charges and fireworks just pass through.
- **When it dies** everyone gets its death message, like a player's (`Chlebqowy's Dummy was slain by
  Chlebqowy`). You get the time from the first hit to the death, in seconds and ticks, with the hits,
  total damage and damage per second. Then it comes back after `respawn-seconds`.
- `/dummy skin mine` uses the skin players see on you, a SkinsRestorer skin included; `/dummy skin <player>`
  uses an online player's skin, or for other names whatever the game finds for that name.
- Thorns on a dummy's armor does nothing to whoever hits it, and its armor never wears out.
- Of a custom item (`item[...]`) the dummy keeps enchantments, its look, and the attributes `armor`,
  `armor_toughness`, `max_health` and `burning_time`.
- Dummies keep their armor and skin through restarts and respawns; nothing drops from them. One that died while
  nobody is near comes back once its chunk is loaded again.

The dummy skin's materials were made with Z-Image and put together by `tools/dummy-skin/make_skin.py`.
Game clients only load skins from Mojang's texture server, so it was uploaded once through
[MineSkin](https://mineskin.org) (unlisted); the signed texture is in
`src/main/resources/serverutils/dummy-skin.json`. Nothing contacts MineSkin while the server runs.

## Inventory and ender chest

`/invsee <player>` opens their inventory as a chest: the main inventory on top, the hotbar in the
4th row, then helmet, chestplate, leggings, boots and offhand. `/endersee <player>` opens their ender
chest. Both are live and editable, and need nothing on the client.

Offline players work too: their items are read from their player file and every change is written back
at once, together with your own, so a crash can't duplicate or lose what you moved. If their file can't be
written, the change is undone. Nothing else in the file changes, and items the game can't read stay in it.

The view closes when they join, leave, die or respawn. A dead player's inventory can't be opened. Opening
and using a view goes into the admin log.

## Admin vote

```
/adminvote run <command>    runs the command if the vote passes
/adminvote ask <text>       only a question; somebody then does it by hand
/adminvote yes|no           or click the buttons in chat
/adminvote cancel           stops your own vote
/adminvote                  the current vote, or help
```

Everyone who may use `/adminvote` sees the vote in chat and can change their mind until it ends. Whoever starts it
votes yes. It passes if `percent-for` of the votes given are yes and at least `min-admins` voted, so with 3 or 4
votes everyone has to agree, and with 5 one can be against. It passes early once the missing votes can't
change that, but only fails when time is up, since anyone can still change their vote. There is one vote at a time.

A command runs as the admin who started the vote, with their own permissions, so a vote can't do what they couldn't do
alone. Typos are refused before the vote starts. If they left, the others get a button to fill the command in.
Votes and who voted what go into the admin log.

## Player vote

`/playervote` works the same as `/adminvote`, with the same subcommands, for everyone who may use it: all players by
default. It needs 8 votes and 80% yes. One player vote and one admin vote can run at the same time.

A passed command still runs with the permissions of whoever started the vote. For commands only admins can run, an
admin has to start it. Only votes on commands go into the admin log, not questions.

## Duel

```
/duel <player>              asks someone nearby; they get buttons to accept or deny
/duel accept|deny [player]  the name is only needed if several players ask
/duel forfeit               gives up
```

The duel is in the world as it is, right where you both stand: no arena, and broken blocks stay broken. Whoever dies
doesn't really: they keep their items and levels, lose their potion effects and are put back where they were when the duel
started, with the health they had then. The winner stays, gets at least their starting health back and stops burning.
A totem still saves its holder. Dying to anything else, forfeiting or leaving also loses the duel.

Neither of you can be AFK during a duel, so nobody is protected or kicked, and you can hurt each other even with PvP off
or in the same team. Other players and mobs can hurt you as usual. It is a draw, with nobody put back, when time is up,
you get too far apart or one of you isn't in survival mode any more. If you both die at once, you both go back.
Permanent effects stay on.

## Boatmobile

`/boatmobile [boats]` puts 10 oak boats, or 1 to 100, riding each other in front of you, replacing your last ones. Only the player named
`Chlebqowy` can use it or get in, and only into the top boat; clicking any of them does that.

It goes where you look with the movement keys, at 30 blocks per second, and climbs full blocks. Jump takes off, then it
stays at its height: hold jump to go up and sprint to go down, and landing makes it drive again. Sneak gets out.

`/boatmobile land` makes jump a normal jump, about 3 blocks high, instead of taking off. `/boatmobile fly` switches
back. Both work while driving, and the mode stays until a restart.

Nobody else can break it; one hit of yours removes it. It is also gone when you leave or its chunk unloads.

## Vanish

```
/vanish             on or off
/vanish on|off
/vanish list        who is vanished
```

To everyone else, other admins included, you seem to have left: a leave message, and you are gone from the world, the tab
list, the locator bar, `/list`, name suggestions and the server list. For players who can't vanish themselves, commands
like `/msg` don't find you. It lasts through death, leaving and restarts: you then join, die and leave without a message.

Mobs ignore you, projectiles fly through you, you make no footsteps or vibrations, don't set off pressure plates or
tripwires, don't stop anyone from placing a block and don't count for sleeping. You earn no advancements and can't duel.

What you do can still be noticed: broken and placed blocks, opened doors and chests, attacks, and a vehicle you ride.
Chat and votes show your name. Admins with command feedback see your commands.

## View player

`/viewplayer on <player>` makes you a spectator, hides you and puts you in their view. It follows them through
teleports, deaths and other dimensions. Sneak to look around on your own; click them, or the button in chat, to
follow again. `/viewplayer on` with another name switches to that player.

`/viewplayer off` puts you back exactly where you were, in your old game mode. The same happens when they leave,
when you change your game mode, or on your next join if you left or the server stopped. A vehicle you sat in
stays where it was.

While viewing you are [vanished](#vanish), so you seem offline, and you don't go AFK. Someone who is vanished can't be
viewed. Starting and stopping go into the admin log.

## Chunkload

| Command | |
| --- | --- |
| `/chunkload add [name] [from] [to]` | Keep the chunk you are in loaded, or every chunk between two `x z` block positions |
| `/chunkload list` | Your chunkloads with owners |
| `/chunkload usage [player]` | Your chunk count, limit and number of chunkloads. Admins can name a player |
| `/chunkload usage server` | Server total, chunks loaded now, and every player's usage. Click a name for their list |
| `/chunkload merge <target> <source>` | Keep the target name and combine both sets of chunks. Removes the source |
| `/chunkload list server` | Everyone's chunkloads |
| `/chunkload list <player>` | One player's chunkloads, online or not |
| `/chunkload info <name>` | Details, overlaps, farm load, and buttons to pause, rename and remove |
| `/chunkload limit <player> [chunks\|reset]` | Admins: show or set one player's chunk limit, replacing `max-chunks-player` for them |
| `/chunkload rename <name> <new name>` | |
| `/chunkload pause\|resume\|remove <name>` | |
| `/chunkload removeall [player]` | Remove all your chunkloads, or (admins) a player's. Shows what goes and asks to confirm |
| `/chunkload fakeplayer <name> set [x y z]` | Fake player at a position, or where you stand. `clear` removes it |
| `/chunkload chest <name> set [x y z]` | Set the chest at a position or the one you look at |
| `/chunkload chest <name> remove` | Remove the condition without breaking the chest |

Ranges include the entire chunk containing each corner, in either order. For example,
`/chunkload add Farm -1 5 16 9` covers x -16 through 31 and z 0 through 15.
Admins can add a chunkload for someone else by ending `add` with `for <player>`:
`/chunkload add Farm 0 0 32 32 for Alex`. It counts towards that player's limit, and the admin bypass applies.
`list server|<player>` and `usage server` follow `public-server-list`. `usage <player>` and `removeall <player>`
are for admins. The player can be online, an existing chunkload owner, or anyone the server has seen.

### Farm load

`/chunkload info` shows what is in the chunkload's loaded chunks: mobs, dropped items, block entities
(hoppers, furnaces, chests...) and redstone blocks, counted per kind of block, most first:
`40 Redstone Wire, 12 Redstone Repeater, 6 Piston, 1 Lectern`. Redstone blocks are everything that gives
or follows a signal: dust, torches, repeaters, comparators, observers, levers, buttons, plates, lecterns,
sculk sensors, pistons, dispensers, droppers, crafters, hoppers, lamps, copper bulbs, note blocks, doors,
trapdoors, gates, powered rails, bells, TNT and command blocks. `/chunkload usage server` shows the same
totals per player; hover over them for the redstone per kind. Unloaded chunks are skipped, never loaded.

Names are unique on the server and ignore case. Names with spaces need quotes: `"Iron Farm"`.
Admins can use every command on everyone's chunkloads.

A loaded chunk runs fully, like with `/forceload`. Paused and stopped chunkloads still count towards
the limits.

### Overlapping chunkloads

Chunkloads may share chunks. A shared chunk stays loaded while **any** chunkload covering it is
active, so pausing one, or its chest filling up, only stops the chunks it doesn't share. Adding an
overlapping chunkload shows a warning that names the others, and `/chunkload info` lists them.
A shared chunk counts once towards your own limit and once for the server.
Set `chunkload allow-overlap false` to forbid overlaps between a player's own chunkloads.

Merging requires the same owner, dimension and pause state, with at most 256 chunks in total.

### Fake player

Without one, redstone, crops and hoppers run, but mobs don't spawn and soon stop wandering, as in
vanilla when nobody is near. With one, the game treats the position as if a player were AFK there, but
**only for the chunks of that chunkload**. Chunks around it, and other chunkloads, don't notice it:

- Mobs spawn more than 24 and up to 128 blocks away. In the Overworld, lit Nether portals spawn zombified piglins.
- Mobs within 32 blocks keep moving and don't despawn. Beyond 128 blocks they despawn.
- It gets its own mob cap, like a real player. Spawner blocks within 16 blocks run.

The one exception: while nobody is online, hostile mobs in the other chunks of the dimension despawn because of it, as
they would with a player far away. Otherwise they would stay forever and fill the mob cap.

It is only a position: not in the player list, invisible, and mobs can't target it. Things that need
a real player, like phantoms, patrols, raids and trial spawners, don't work with it.

### Chest

Each chunkload can have **one chest**, which must be inside it. With a chest set, the chunkload only
runs while that chest has space. Barrels, shulker boxes and other containers work too, and double
chests count as one, even across a chunk border.

The chest is checked whenever its chunk is loaded, no matter by whom. The mod never loads a chunk
just to look, so a full chunkload stays stopped until somebody goes there and makes space.

## Name colors

```
/namecolor dark_aqua
/prefix '&6[VIP] &r'
/suffix ' Builder'
/prefix '{text:"[VIP] ",color:"gold",bold:true}'
/namecolor reset
```

Admins set them for other players with `for <players>`, which takes names and selectors, and
ignores the `name-colors` limits:

```
/namecolor for Alex gold
/prefix for @a[team=] '&c[New] '
/suffix for Alex reset
```

Wrap prefix and suffix text in single quotes. Spaces inside the quotes are kept. Each player gets
a personal vanilla team, saved in the world scoreboard. Leaving another team asks first: click
[YES] or [NO], or add ` confirm-team-switch` after the value.

## Small caps

`/smallcaps <text>` answers with the text in ꜱᴍᴀʟʟ ᴄᴀᴘꜱ. Click it to copy, then paste it into chat, `/prefix`, a sign or
an anvil. They are look-alike Unicode letters from the game's own font, so nobody needs a resource pack. Accents are
dropped, since no small caps have them, and `&` codes like `&6` stay as they are.

## String dupe

Removes the check Mojang added to tripwire hooks in 1.21.2, so the original string dupe (including
the shears step) works again. Seen from above, north up. `*` is the string to shear.

```
Ground     One block higher

. . B      . . .
. B W      . . .
B T S      . C .    B  block    T  waterlogged trapdoor    S  string    W  tripwire hook
B T S*     . L .    C  block    L  lever on the side of C, directly above the T next to S*
. B W      . . .
. . B      . . .
```

- Shear the string next to the **south** hook. If the line runs east-west, shear the one next to
  the **west** hook. The lever goes above that row's trapdoor. Mirroring is fine.
- Lever on: paused. Lever off: running, about 8 string per second.

## SkinsRestorer

With SkinsRestorer 15.12.6 on 26.3, players lost their chosen skin at login
([issue 2162](https://github.com/SkinsRestorer/SkinsRestorer/issues/2162)). The fix is applied only
when SkinsRestorer is installed. Install SkinsRestorer itself as usual.

Two of its messages can be hidden, and are by default:

| Option | Default | |
| --- | --- | --- |
| `hide-launcher-warning` | `true` | The warning to every offline-mode player that third-party launchers (TLauncher, SKLauncher) override skins. SkinsRestorer can't tell which launcher a player uses, so everyone gets it |
| `hide-update-warning` | `true` | "Your server uses an outdated version of SkinsRestorer" to admins on join, and the update banner in the console. Newer releases are often for a newer Minecraft version |

`/server-utils skinsrestorer hide-update-warning false` shows them again, at once. If a later
SkinsRestorer changes its internals, its messages simply show again; nothing breaks.

## Build

`./gradlew build` with Java 25 builds the jar into `build/libs` and runs the game tests.
