# Conventions

- Read `ARCHITECTURE.md` first. Java 25, tabs, server-side Fabric APIs only; clients need nothing.
- Keep it one mod: one entry point (`ServerUtils`), one package, shared helpers in `ModCommands`.
  Don't add sub-mods, nested jars or per-feature configs.
- Every setting is a `Config` option in a section, changed with `/server-utils`, applied at once in
  `ServerUtils.applyConfig` or read live. No restart or reload. Every player command gets an `Access` option
  in the `commands` section.
- Chat style: gold titles, aqua clickable commands, gray details, yellow warnings, red errors.
- Run `./gradlew build` (includes the game tests) after changes; all must pass.
