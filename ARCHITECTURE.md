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
- `MixinPlugin`: leaves out `SkinsRestorerLoginMixin` unless the `skinsrestorer` mod is loaded or
  `-Dserverutils.skinsrestorer-patch=true` (set for `runGameTest`).

## Features

- Chunkload: `Chunkload` (record + codec), `ChunkloadStorage` (SavedData, still `data/chunkload/chunkloads.dat`
  so existing worlds keep theirs), `ChunkloadManager` (tickets and fake players, server thread),
  `ChestState`, `FakePlayers`, `ChunkloadCommand`, mixins `BaseSpawner/ChunkMap/DistanceManager/
  FixedPlayerDistanceChunkTracker/MinecraftServer/Mob/NaturalSpawner`. `refresh` loads the union of all
  active chunkloads, so overlapping ones need only one active. `overlapping` and `chunksKeptByOthers` feed the
  warning on add and the info/status text. Player chunk counts are distinct chunks. `Owner` + `resolveOwner`
  (online, saved owner, name cache) back the admin commands `add ... for <player>`, `list <player>`,
  `usage <player>|server` and `removeall [player] [confirm]`.
- String dupe: `mixin/TripWireHookBlockMixin` wraps the 4th `BlockState.is` in
  `TripWireHookBlock.calculateState`; `StringDupeLog` is the rate-limited console log. Recheck `ordinal`
  after Minecraft updates.
- Name colors: `NameColors`. Personal team `nc_<UUID>` on the vanilla scoreboard. `<command> for <players>`
  (admins, `GameProfileArgument`) uses `ADMIN_RULES` and may always leave teams after confirming. `Rules` carries the
  name-colors section; `parseText`, `check` and `apply` are pure and tested directly.
- Permanent effects: `PermEffects` (SavedData `data/serverutils/perm_effects.dat`, by UUID with last name;
  `apply` gives missing, weaker or differently styled infinite effects on join, respawn and every
  `check-ticks`; `takeAway` only removes an infinite effect of the stored strength), `PermEffectCommand`.
- SkinsRestorer: `mixin/SkinsRestorerLoginMixin` sets `authenticatedProfile` at the head of
  `finishLoginAndWaitForClient`, inside SkinsRestorer's `@WrapMethod`.

## Tests

`./gradlew build` runs `runGameTest` (`src/gametest`): `ChunkloadTests`, `StringDupeTests` (the README farm
in four directions), `ServerUtilsTests` (config command, access, name color rules, permanent effects through
milk and respawn), `SkinsRestorerTests` (stand-in `@WrapMethod` mixin, checks the profile identity, stops
before the packet). The test world persists between runs, so tests clear their own blocks and mobs first.
Config changes in tests are global while tests run side by side: change only options other tests don't read.

## Decisions

- No reload command: settings change only through `/server-utils`, which applies them at once.
- SkinsRestorer itself is not bundled: it is GPL-3.0 and would be a nested mod. Only the fix is included.
- The tripwire *hook* dupe fix in the same vanilla method is left alone.
