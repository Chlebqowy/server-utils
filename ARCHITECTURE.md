# Architecture

Server-only Fabric mod (`"environment": "server"`), Minecraft 26.3, unobfuscated Loom setup, Java 25.
One entry point, one package, one config. Made from three of the user's mods, all MIT:
`~/Projects/chunkload` 1.1.0, `~/Projects/classic-string-dupe` 1.0.0, `~/Projects/namecolors` 1.0.0,
plus the mixin from `~/Projects/sr-login-fix`. `fabric.mod.json` `breaks` all of them.

## Shared parts

- `ServerUtils`: entry point. Registers commands, ticks, chunk and player events. `applyConfig` runs after
  every config change: chunkload refresh, permanent effects, and resending command trees.
- `Config`: options in `Section`s, each a bool, an int range or a choice (`Access`). Changed only by
  `ConfigCommand` (`/server-utils <section> <option> <value>`), which sets, applies and saves
  `config/server-utils.json`. The file is read once at startup. Invalid values fall back to the default and
  the file is left alone. A missing file is built from an old `config/chunkload.json`.
- `Access` + `ModCommands.allows`: `disabled | admin | all` per command, in section `commands`, with
  permission nodes `serverutils:command.<name>` and `serverutils:admin`. `ModCommands` also holds the shared
  chat style (gold titles, aqua commands, gray details) and `error`.
- `AdminLog`: `logs/server-utils-admin.log`, appended on every admin action, rotated at 5 MB, read by
  `/server-utils log [lines]` (`ConfigCommand.showLog`).
- `Changelog`: parses `CHANGELOG.md` (copied into the jar as `serverutils/CHANGELOG.md` by `processResources`) for
  `/server-utils version [release]`. SavedData `data/serverutils/versions.dat` keeps the version the server last ran
  and the last one each admin saw; on join admins get every release after that (or after the server's previous
  version). Each release needs a `## x.y.z - date` entry: a test checks the current version has one.
- `CommandList`: `/commands`, what the player may use of `SUMMARIES`. Every option in section `commands` needs an entry
  there: a test checks. `Changelog.forJoin` tells non-admins about it once per version.
- `PlayerData`: SavedData `data/serverutils/players.dat` with per-player chunk limit and notices, delivered on join.
- `MixinPlugin`: leaves out every `SkinsRestorer*` mixin unless the `skinsrestorer` mod is loaded or
  `-Dserverutils.skinsrestorer-patch=true` (set for `runGameTest`).

## Features

- Chunkload: `Chunkload` (record + codec), `ChunkloadStorage` (SavedData, still `data/chunkload/chunkloads.dat`
  so existing worlds keep theirs), `ChunkloadManager` (tickets and fake players, server thread),
  `ChestState`, `FakePlayers`, `ChunkloadCommand`, mixins `BaseSpawner/ChunkMap/DistanceManager/
  FixedPlayerDistanceChunkTracker/MinecraftServer/Mob/NaturalSpawner`. `refresh` loads the union of all
  active chunkloads, so overlapping ones need only one active. `overlapping` and `chunksKeptByOthers` feed the
  warning on add and the info/status text. Player chunk counts are distinct chunks. `Owner` + `resolveOwner`
  (online, saved owner, name cache) back the admin commands `add ... for <player>`, `list <player>`,
  `usage <player>|server`, `removeall [player] [confirm]` and `limit <player> [n|reset]`; `tellOwner` logs and notifies.
  A fake player only counts for its own chunkload's chunks: ask `FakePlayers.covering`/`nearest`, not `in`. The
  spawn tracker in `DistanceManager` knows it by distance only (it feeds the mob cap), so `ChunkMapMixin` rechecks.
  Exception: `nearestForDespawn` falls back to any fake player, since strays elsewhere fill the dimension's mob cap.
  `FarmLoad` counts mobs, items, block entities and redstone blocks per `Block` (section palettes, loaded chunks only).
- String dupe: `mixin/TripWireHookBlockMixin` wraps the 4th `BlockState.is` in
  `TripWireHookBlock.calculateState`; `StringDupeLog` is the rate-limited console log. Recheck `ordinal`
  after Minecraft updates.
- Name colors: `NameColors`. Personal team `nc_<UUID>` on the vanilla scoreboard. `<command> for <players>`
  (admins, `GameProfileArgument`) uses `ADMIN_RULES` and may always leave teams after confirming. `Rules` carries the
  name-colors section; `parseText`, `check` and `apply` are pure and tested directly.
- Small caps: `SmallCaps`. `convert` is pure; its letters are all in vanilla's `nonlatin_european` and `accented` fonts.
- Permanent effects: `PermEffects` (SavedData `data/serverutils/perm_effects.dat`: `everyone` list, and per UUID own
  effects, `excluded` effects of everyone's, and `given`, what was last applied). `apply` (join, respawn, every
  `check-ticks`, after commands) takes away `given` effects no longer wanted, then gives missing, weaker or differently
  styled infinite ones; `takeAway` only removes an infinite effect of the given strength. `PermEffectCommand`.
- AFK: `Afk` checks `ServerPlayer.getLastActionTime` (vanilla's idle timer) every tick; `/afk` remembers when,
  and any later action clears it. `mixin/ServerPlayerMixin` returns the team-formatted name plus dark gray `[AFK]`
  from `getTabListDisplayName`; `Afk.refreshTabName` sends `UPDATE_DISPLAY_NAME` (also after name color changes).
  Protection starts `protection-seconds` after `/afk`, or at once after idling (`idle-skips-wait`), and
  ends with the next action, checked live on every hit:
  `ServerPlayerMixin` (`isInvulnerableTo`), `AfkEffectMixin` (`canBeAffected`), `AfkExplosionMixin` (`ignoreExplosion`, also
  stops the push), `AfkHiddenMixin` (`canBeSeenAsEnemy`). No gravity is a transient attribute modifier, not the saved
  `NoGravity` flag; vanilla's flying kick allows zero gravity, and its counter is reset when gravity returns.
- Playtime: `Playtime` (command + SavedData `data/serverutils/playtime.dat`: per UUID the name and, per server-local day,
  ticks and the AFK ticks among them, added every tick after `Afk.tick`). The total is vanilla's `PLAY_TIME` statistic
  (offline: `ServerStatsCounter` on the stats file), so it can be larger than the days together.
  `list` reads every stats file once and again only when its modification time changes (`fileTotals`, not saved).
  `format` writes durations like `date +FORMAT`. The optional format is a greedy string beside and after the player
  argument; the player argument must be registered first, since Brigadier gives text that fits both to the first.
- Target dummies: `Dummies` (command, state of loaded dummies by entity UUID, damage numbers, respawns). Dummies are
  mannequins tagged `serverutils.dummy` + `serverutils.dummy_owner:<uuid>`, so ownership survives restarts.
  `mixin/DummyVisibilityMixin` (`Entity.broadcastToPlayer`: only the owner is sent the dummy and its numbers),
  `mixin/DummyDamageMixin` (`actuallyHurt` head, `CombatTracker.recordDamage`, tail: exact damage including the
  killing hit), `mixin/DummyProjectileMixin` (`Projectile.canHitEntity` false; a copy of the projectile hits the
  dummy at the end of the tick, since `canHitEntity` runs inside the level's entity iteration). Fabric
  `ALLOW_DAMAGE` blocks other players' melee and the dummy's Thorns, `AFTER_DEATH` broadcasts the death message and times the kill.
  `mixin/DummyUnnoticedMixin` (no dispensers, locator bar or pushing; pressure plates are in `DummyVisibilityMixin`).
  Any player can pass any item components, so everything worn goes through `Dummies.wearable`, an allowlist of components
  and attributes; never call `getString` on a player-made item name, nested ones can hang the server.
  Dead dummies wait in `DummyRespawns` (SavedData `data/serverutils/dummy_respawns.dat`, one per owner) until their chunk is loaded.
  Skin: the mannequin's `ResolvableProfile` (access widener on `setProfile`). The default is a signed MineSkin texture
  from `serverutils/dummy-skin.json`; `tools/dummy-skin/make_skin.py` rebuilds the image from the Z-Image materials.
- Votes: `Votes`, one instance each for `/adminvote` and `/playervote` with its own options, one vote each in memory, not
  saved. Commands only record votes; `tick` decides (passing early, failing only when time is up) and runs the
  command as its owner. Buttons carry the vote's id, so old messages can't vote on a new one.
- View player: `ViewPlayer`. The way back is a persistent Fabric attachment in the viewer's player file, so it is always
  saved together with their position; `join` uses it after a leave or crash. `tick` puts the camera on only once the target
  is tracked by the viewer, since clients ignore it before, and sends it again after `START_TRACKING`. Viewers are vanished.
- Vanish: `Vanish`. `VANISHED` holds everyone hidden now, because of `/vanish` (persistent attachment, so it lasts through
  rejoining and death) or `ViewPlayer`; `update` compares the two and tells the other clients. They get a player info
  *removal*, so every later packet about the player must stay away from them: `VanishPlayerListMixin` filters joins, pings
  and `broadcastAll` (`keepSecret`), and `ServerPlayerMixin` sends their chat unsigned, since a signed message from an unknown
  player disconnects clients. When appearing, the info goes out before the entity. The other `Vanish*Mixin`s hide them
  from `/list`, the server list, selectors, mobs, projectiles, triggers, sleeping and the locator bar.
- Duel: `Duel`, requests and fights in memory, not saved. `allowDeath` (Fabric `ALLOW_DEATH`, before totems) cancels the
  death and only marks the loser; `tick` ends the duel and teleports, so never in the middle of a hit or explosion.
  Until then `allowDamage` keeps them from being hurt. `leave` ends it at once, before vanilla saves the player file.
  Both fighters' action time is reset every tick, which keeps AFK and its protection off. `ServerPlayerMixin`
  (`canHarmPlayer`) lets them hurt each other without PvP.
- Boatmobile: `Boatmobile`, only for the player named `OWNER` (checked in `ModCommands.allows`). `StackedBoat` is a server-side
  `Boat` subclass with the vanilla type. The owner sits in the top boat. Clients steer a boat with a player in it, and keep the player's
  view within 105 degrees of the boat's, so the owner rides a `Seat` (empty item display) in the top boat instead and the server
  drives the bottom one from `getLastClientInput`. Never saved: vanilla would load normal
  boats, so it also stays out of player files, portals and unloaded chunks.
- Inventory views: `InvSee` + `ViewMenu` (chest menu, locked filler slots, quick-move never into filler). Online
  players are edited live; offline players' `Inventory`, `equipment` and `EnderItems` are read with
  `server.playerDataStorage` (access widener) and written back after every click, one shared `OfflineData` per player.
  Every click goes through `ViewMenu.Clicks`: `OfflineData.click` saves their file, then the viewer's, or undoes the
  click if theirs can't be saved. Unreadable entries are written back as they were. An online view is only valid for
  the player object in the player list: respawning makes a new one that shares its stacks.
- SkinsRestorer: `mixin/SkinsRestorerLoginMixin` sets `authenticatedProfile` at the head of
  `finishLoginAndWaitForClient`, inside SkinsRestorer's `@WrapMethod`. Warning switches (section `skinsrestorer`),
  `@Pseudo` string-target mixins with `require = 0`, checked against the 15.12.6 jar:
  `SkinsRestorerLauncherWarningMixin` (cancels `OfflineModeWarningService.handleConnect`),
  `SkinsRestorerOutdatedWarningMixin` (`isOutdated()` false in `AdminInfoListenerAdapter.lambda$handleConnect$0`),
  `SkinsRestorerUpdateBannerMixin` (cancels `UpdateCheckerGitHub.printUpdateAvailable`).

## Tests

`./gradlew build` runs `runGameTest` (`src/gametest`): `ChunkloadTests`, `StringDupeTests` (the README farm
in four directions), `ServerUtilsTests` (config command, access, name color rules, permanent effects through
milk and respawn), `AfkInvSeeTests` (AFK tag, kicks and protection by backdating `lastActionTime`; online and offline
inventory edits; random clicks keep item counts), `PlaytimeTests` (a new player name each run, since counts persist), `DummyTests` (visibility, armor math, arrow through and hit, death and respawn, custom items, a respawn in an unloaded chunk),
`VoteTests`, `DuelTests`, `BoatmobileTests`, `VanishTests` (reads the packets others were sent), `ViewPlayerTests` (mock clients must confirm chunks to track anyone), `SkinsRestorerTests` (stand-in `@WrapMethod` mixin, checks the profile identity, stops
before the packet; warning switches against stand-in classes in `src/gametest/java/net/skinsrestorer`, same names
and signatures as 15.12.6). The test world persists between runs, so tests clear their own blocks and mobs first.
Config changes in tests are global while tests run side by side: change only options other tests don't read.
The game's mock players are all named test-mock-player: use `AfkInvSeeTests.mockPlayer(h, name)`. Ops on the
test server get level 0 unless the level is given.

## Decisions

- No reload command: settings change only through `/server-utils`, which applies them at once.
- SkinsRestorer itself is not bundled: it is GPL-3.0 and would be a nested mod. Only the fix is included.
- The tripwire *hook* dupe fix in the same vanilla method is left alone.
