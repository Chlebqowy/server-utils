package io.github.chlebqowy.serverutils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;

/**
 * Every setting, in sections. Saved in {@code config/server-utils.json} but changed with {@code /server-utils},
 * which applies a change at once and saves it. The file is only read at startup.
 */
public final class Config {
	private static final List<Option<?>> ALL = new ArrayList<>();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public enum Section {
		GENERAL("general", "Settings for the whole mod"),
		COMMANDS("commands", "Who can use each command: disabled, admin or all"),
		CHUNKLOAD("chunkload", "Named chunkloads with limits, fake players and chests"),
		STRING_DUPE("string-dupe", "The tripwire string dupe from before 1.21.2"),
		NAME_COLORS("name-colors", "What players may put in /namecolor, /prefix and /suffix"),
		PERM_EFFECT("perm-effect", "Effects that admins give with /perm-effect and that last through death"),
		AFK("afk", "Players who don't move or do anything for a while"),
		PLAYTIME("playtime", "How long players have played, from /playtime"),
		DUMMY("dummy", "Target dummies from /dummy, only seen by their owner"),
		ADMIN_VOTE("admin-vote", "Votes among admins with /adminvote"),
		PLAYER_VOTE("player-vote", "Votes among all players with /playervote"),
		VANISH("vanish", "Players who seem offline, with /vanish or while using /viewplayer"),
		DUEL("duel", "Duels between two players with /duel"),
		SKINSRESTORER("skinsrestorer", "Only used when the SkinsRestorer mod is installed");

		public final String key;
		public final String description;

		Section(String key, String description) {
			this.key = key;
			this.description = description;
		}

		public List<Option<?>> options() {
			return ALL.stream().filter(option -> option.section == this).toList();
		}
	}

	public static final Option<Integer> ADMIN_LEVEL = integer(Section.GENERAL, "admin-permission-level", 3, 1, 4,
		"Operator level that counts as admin. Admins can use /server-utils and manage everyone's chunkloads.");
	public static final Option<Boolean> CHANGELOG_ON_JOIN = bool(Section.GENERAL, "changelog-on-join", true,
		"When someone first joins after an update, show admins what changed, every skipped release included, and tell players about /commands.");
	public static final Option<Boolean> ADMIN_LOG = bool(Section.GENERAL, "admin-log", true,
		"Write admin actions to logs/server-utils-admin.log: config, permanent effects, other players' chunkloads and name colors.");

	public static final Option<Access> COMMANDS_COMMAND = access("commands", Access.ALL);
	public static final Option<Access> CHUNKLOAD_COMMAND = access("chunkload", Access.ALL);
	public static final Option<Access> NAMECOLOR_COMMAND = access("namecolor", Access.ALL);
	public static final Option<Access> PREFIX_COMMAND = access("prefix", Access.ALL);
	public static final Option<Access> SUFFIX_COMMAND = access("suffix", Access.ALL);
	public static final Option<Access> SMALLCAPS_COMMAND = access("smallcaps", Access.ALL);
	public static final Option<Access> PERM_EFFECT_COMMAND = access("perm-effect", Access.ADMIN);
	public static final Option<Access> AFK_COMMAND = access("afk", Access.ALL);
	public static final Option<Access> PLAYTIME_COMMAND = access("playtime", Access.ALL);
	public static final Option<Access> INVSEE_COMMAND = access("invsee", Access.ADMIN);
	public static final Option<Access> ENDERSEE_COMMAND = access("endersee", Access.ADMIN);
	public static final Option<Access> DUMMY_COMMAND = access("dummy", Access.ALL);
	public static final Option<Access> ADMINVOTE_COMMAND = access("adminvote", Access.ADMIN);
	public static final Option<Access> PLAYERVOTE_COMMAND = access("playervote", Access.ALL);
	public static final Option<Access> VIEWPLAYER_COMMAND = access("viewplayer", Access.ADMIN);
	public static final Option<Access> VANISH_COMMAND = access("vanish", Access.ADMIN);
	public static final Option<Access> DUEL_COMMAND = access("duel", Access.ALL);
	/** Only for {@link Boatmobile#OWNER}, whatever this says. */
	public static final Option<Access> BOATMOBILE_COMMAND = access("boatmobile", Access.ALL);

	public static final Option<Boolean> PUBLIC_SERVER_LIST = bool(Section.CHUNKLOAD, "public-server-list", true,
		"Everyone can see all chunkloads, with coordinates. When false, only admins can.");
	public static final Option<Integer> MAX_CHUNKS_SERVER = integer(Section.CHUNKLOAD, "max-chunks-server", 16, 0, 1_000_000,
		"Most chunks all chunkloads together may cover.");
	public static final Option<Integer> MAX_CHUNKS_PLAYER = integer(Section.CHUNKLOAD, "max-chunks-player", 8, 0, 1_000_000,
		"Most chunks one player's chunkloads may cover. A chunk in two of them counts once. /chunkload limit sets it per player.");
	public static final Option<Boolean> ADMINS_BYPASS_LIMITS = bool(Section.CHUNKLOAD, "admins-bypass-limits", true,
		"Admins can go over both chunk limits.");
	public static final Option<Boolean> ALLOW_OVERLAP = bool(Section.CHUNKLOAD, "allow-overlap", true,
		"A player's chunkloads may share chunks. A shared chunk stays loaded while any of them is active.");
	public static final Option<Boolean> NOTIFY_OWNERS = bool(Section.CHUNKLOAD, "notify-owners", true,
		"Tell players when an admin adds, changes or removes their chunkloads or limit. Offline players are told when they join.");
	public static final Option<Boolean> FAKE_PLAYERS = bool(Section.CHUNKLOAD, "fake-players", true,
		"Fake player positions work. When false, they are kept but ignored.");
	public static final Option<Boolean> KEEP_SERVER_AWAKE = bool(Section.CHUNKLOAD, "keep-server-awake", true,
		"Keep an empty server ticking while something is chunkloaded, ignoring pause-when-empty-seconds.");
	public static final Option<Integer> CHEST_CHECK_TICKS = integer(Section.CHUNKLOAD, "chest-check-ticks", 20, 1, 72_000,
		"How often loaded chests are checked, in ticks.");
	public static final Option<Boolean> CHEST_FULL_WHEN_NO_EMPTY_SLOT = bool(Section.CHUNKLOAD, "chest-full-when-no-empty-slot", false,
		"A chest already counts as full when every slot is in use, even if some stacks could still grow.");

	public static final Option<Boolean> STRING_DUPE = bool(Section.STRING_DUPE, "enabled", true,
		"Tripwire hooks put back string that is already gone, so the old string dupe works.");
	public static final Option<Boolean> STRING_DUPE_LOG = bool(Section.STRING_DUPE, "log", true,
		"Write to the console when a farm first dupes, then at most once a minute.");

	public static final Option<Boolean> NAME_FORMATTING_CODES = bool(Section.NAME_COLORS, "formatting-codes", true,
		"Plain prefix and suffix text may use & codes, like &6 for gold. When false, & is shown as it is.");
	public static final Option<Boolean> NAME_RICH_TEXT = bool(Section.NAME_COLORS, "rich-text", true,
		"Prefix and suffix may be text components, like {text:\"VIP\",color:\"gold\"}.");
	public static final Option<Boolean> NAME_OBFUSCATED = bool(Section.NAME_COLORS, "obfuscated", false,
		"Prefix and suffix may use obfuscated (scrambling) text.");
	public static final Option<Integer> NAME_MAX_LENGTH = integer(Section.NAME_COLORS, "max-length", 32, 1, 256,
		"Most visible characters in a prefix or suffix.");
	public static final Option<Boolean> NAME_LEAVE_TEAMS = bool(Section.NAME_COLORS, "leave-teams", true,
		"Players in another team may leave it for their own name color team, after confirming. When false, they can't.");

	public static final Option<Boolean> PERM_EFFECTS = bool(Section.PERM_EFFECT, "active", true,
		"Permanent effects are given to players. When false, the list is kept but the effects are taken away.");
	public static final Option<Boolean> PERM_PARTICLES = bool(Section.PERM_EFFECT, "particles", false,
		"Permanent effects show particles around the player.");
	public static final Option<Boolean> PERM_ICON = bool(Section.PERM_EFFECT, "icon", true,
		"Permanent effects show an icon in the corner of the screen.");
	public static final Option<Integer> PERM_MAX_STRENGTH = integer(Section.PERM_EFFECT, "max-strength", 256, 1, 256,
		"Highest strength /perm-effect give accepts. Strength 1 is the normal effect, 2 is level II.");
	public static final Option<Integer> PERM_CHECK_TICKS = integer(Section.PERM_EFFECT, "check-ticks", 20, 1, 1200,
		"How soon an effect taken away by milk, a totem or another command comes back, in ticks.");

	public static final Option<Boolean> AFK = bool(Section.AFK, "enabled", true,
		"Mark players AFK after the set minutes without moving, chatting, commands or using things. They get [AFK] in the tab list.");
	public static final Option<Integer> AFK_MINUTES = integer(Section.AFK, "minutes", 5, 1, 1440,
		"Minutes without activity before a player is AFK.");
	public static final Option<Integer> AFK_KICK_MINUTES = integer(Section.AFK, "kick-minutes", 0, 0, 1440,
		"Kick players after this many minutes without activity. 0 never kicks.");
	public static final Option<Boolean> AFK_KICK_ADMINS = bool(Section.AFK, "kick-admins", false,
		"Admins are kicked for being AFK too.");
	public static final Option<Boolean> AFK_ANNOUNCE = bool(Section.AFK, "announce", false,
		"Tell everyone in chat when someone goes AFK or comes back. When false, only the player is told.");
	public static final Option<Integer> AFK_PROTECTION_SECONDS = integer(Section.AFK, "protection-seconds", 5, 0, 3600,
		"Seconds after going AFK until the protections below start, so /afk is no way out of a fight.");
	public static final Option<Boolean> AFK_IDLE_SKIPS_WAIT = bool(Section.AFK, "idle-skips-wait", true,
		"Players who went AFK by standing around are protected at once. Only /afk has to wait protection-seconds.");
	public static final Option<Boolean> AFK_IMMUNE = bool(Section.AFK, "immune", true,
		"AFK players take no damage and get no harmful effects. /kill still works.");
	public static final Option<Boolean> AFK_EXPLOSIONS_HURT = bool(Section.AFK, "explosions-hurt", false,
		"Explosions still hurt and push AFK players who are otherwise immune.");
	public static final Option<Boolean> AFK_HIDDEN_FROM_MOBS = bool(Section.AFK, "hidden-from-mobs", true,
		"Mobs don't notice AFK players, and stop chasing them. Turn it off for farms where mobs must chase an AFK player.");
	public static final Option<Boolean> AFK_NO_GRAVITY = bool(Section.AFK, "no-gravity", true,
		"AFK players don't fall, even when the block under them goes away.");

	public static final Option<Integer> PLAYTIME_DAYS_SHOWN = integer(Section.PLAYTIME, "days-shown", 7, 1, 60,
		"How many days /playtime days lists, today included. Older days are kept.");

	public static final Option<Boolean> SR_HIDE_LAUNCHER_WARNING = bool(Section.SKINSRESTORER, "hide-launcher-warning", true,
		"Don't show offline-mode players SkinsRestorer's warning about third-party launchers (TLauncher, SKLauncher).");
	public static final Option<Boolean> SR_HIDE_UPDATE_WARNING = bool(Section.SKINSRESTORER, "hide-update-warning", true,
		"Don't tell admins on join, or the console, that a newer SkinsRestorer exists. Newer releases are often for newer Minecraft versions.");

	public static final Option<Integer> DUMMY_RESET_SECONDS = integer(Section.DUMMY, "reset-seconds", 5, 0, 600,
		"A dummy not hit for this many seconds is back to full health. 0 never resets.");
	public static final Option<Integer> DUMMY_RESPAWN_SECONDS = integer(Section.DUMMY, "respawn-seconds", 3, 0, 600,
		"A dummy that died comes back after this many seconds, with the same armor. 0 never comes back.");
	public static final Option<Boolean> DUMMY_DEATH_MESSAGE = bool(Section.DUMMY, "death-message", true,
		"Everyone sees a dummy's death message, like a player's. The showDeathMessages game rule still applies.");
	public static final Option<Boolean> DUMMY_DAMAGE_NUMBERS = bool(Section.DUMMY, "damage-numbers", true,
		"Show the damage of each hit floating above the dummy, besides the action bar. Only its owner sees them.");

	public static final Option<Integer> VOTE_PERCENT_FOR = integer(Section.ADMIN_VOTE, "percent-for", 80, 1, 100,
		"Percent of the votes given that must be yes.");
	public static final Option<Integer> VOTE_MIN_ADMINS = integer(Section.ADMIN_VOTE, "min-admins", 3, 1, 100,
		"How many admins must vote, whoever started it included. A vote can't start with fewer online.");
	public static final Option<Integer> VOTE_SECONDS = integer(Section.ADMIN_VOTE, "seconds", 120, 10, 3600,
		"How long a vote lasts. It passes earlier once the missing votes can't change that, but only fails when time is up.");

	public static final Option<Integer> PLAYER_VOTE_PERCENT_FOR = integer(Section.PLAYER_VOTE, "percent-for", 80, 1, 100,
		"Percent of the votes given that must be yes.");
	public static final Option<Integer> PLAYER_VOTE_MIN_PLAYERS = integer(Section.PLAYER_VOTE, "min-players", 8, 1, 1000,
		"How many players must vote, whoever started it included. A vote can't start with fewer online.");
	public static final Option<Integer> PLAYER_VOTE_SECONDS = integer(Section.PLAYER_VOTE, "seconds", 120, 10, 3600,
		"How long a vote lasts. It passes earlier once the missing votes can't change that, but only fails when time is up.");

	public static final Option<Boolean> VANISH_FAKE_MESSAGES = bool(Section.VANISH, "fake-messages", true,
		"Tell everyone that a player left when they vanish, and that they joined when they appear.");
	public static final Option<Boolean> VANISH_PICK_UP_ITEMS = bool(Section.VANISH, "pick-up-items", false,
		"Vanished players pick up items and experience, which others see disappear.");
	public static final Option<Boolean> VANISH_IMMUNE = bool(Section.VANISH, "immune", true,
		"Vanished players take no damage. /kill and the void still work.");
	public static final Option<Boolean> VANISH_REMINDER = bool(Section.VANISH, "reminder", true,
		"Keep showing you above the hotbar that you are vanished.");

	public static final Option<Integer> DUEL_REQUEST_SECONDS = integer(Section.DUEL, "request-seconds", 60, 5, 600,
		"How long a duel request can be accepted.");
	public static final Option<Integer> DUEL_COUNTDOWN_SECONDS = integer(Section.DUEL, "countdown-seconds", 3, 0, 30,
		"Seconds after accepting until the two can hurt each other.");
	public static final Option<Integer> DUEL_MAX_MINUTES = integer(Section.DUEL, "max-minutes", 10, 1, 120,
		"A duel that takes longer is a draw.");
	public static final Option<Integer> DUEL_MAX_DISTANCE = integer(Section.DUEL, "max-distance", 100, 5, 10_000,
		"Most blocks between the two. Farther apart, a duel can't start, and a running one is a draw.");
	public static final Option<Boolean> DUEL_RETURN_WINNER = bool(Section.DUEL, "return-winner", false,
		"The winner goes back to where they started too. When false, only the one who lost does.");
	public static final Option<Boolean> DUEL_ANNOUNCE = bool(Section.DUEL, "announce", true,
		"Tell everyone in chat who won. When false, only the two are told.");

	private Config() {
	}

	public static List<Option<?>> all() {
		return ALL;
	}

	public static @Nullable Option<?> find(Section section, String key) {
		return ALL.stream().filter(option -> option.section == section && option.key.equals(key)).findFirst().orElse(null);
	}

	/** Reads the file at startup. Invalid values fall back to their default and leave the file alone until a command changes it. */
	static void load() {
		JsonObject json = null;
		try {
			if (Files.exists(path())) {
				json = GSON.fromJson(Files.readString(path()), JsonObject.class);
			} else if (Files.exists(oldChunkloadPath())) {
				json = fromOldChunkloadConfig(GSON.fromJson(Files.readString(oldChunkloadPath()), JsonObject.class));
				ServerUtils.LOGGER.info("Took the settings from {}", oldChunkloadPath());
			}
		} catch (IOException | JsonParseException e) {
			ServerUtils.LOGGER.error("Could not read the config, using the defaults: {}", e.getMessage());
			return;
		}

		boolean valid = true;
		for (Option<?> option : ALL) {
			JsonElement element = json != null && json.get(option.section.key) instanceof JsonObject section ? section.get(option.key) : null;
			if (element != null && !option.load(element)) {
				valid = false;
				ServerUtils.LOGGER.error("\"{}\" in {} must be {}. Using {} until it is changed with /server-utils.",
					option.id(), path(), option.expected(), option.defaultValue);
			}
		}
		if (valid) {
			try {
				save();
			} catch (IOException e) {
				ServerUtils.LOGGER.error("Could not save {}: {}", path(), e.getMessage());
			}
		}
	}

	public static void save() throws IOException {
		JsonObject json = new JsonObject();
		for (Section section : Section.values()) {
			JsonObject values = new JsonObject();
			section.options().forEach(option -> values.add(option.key, option.toJson()));
			json.add(section.key, values);
		}
		Files.createDirectories(path().getParent());
		Path temporary = path().resolveSibling("server-utils.json.tmp");
		Files.writeString(temporary, GSON.toJson(json) + "\n");
		Files.move(temporary, path(), StandardCopyOption.REPLACE_EXISTING);
	}

	public static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("server-utils.json");
	}

	private static Path oldChunkloadPath() {
		return FabricLoader.getInstance().getConfigDir().resolve("chunkload.json");
	}

	/** The Chunkload mod's flat file, moved into sections. */
	private static JsonObject fromOldChunkloadConfig(@Nullable JsonObject old) {
		JsonObject general = new JsonObject();
		JsonObject commands = new JsonObject();
		JsonObject chunkload = new JsonObject();
		if (old != null) {
			for (String key : old.keySet()) {
				switch (key) {
					case "admin-permission-level" -> general.add(key, old.get(key));
					case "public-access" -> commands.addProperty("chunkload",
						old.get(key) instanceof JsonPrimitive p && p.isBoolean() && !p.getAsBoolean() ? "admin" : "all");
					default -> chunkload.add(key, old.get(key));
				}
			}
		}
		JsonObject json = new JsonObject();
		json.add(Section.GENERAL.key, general);
		json.add(Section.COMMANDS.key, commands);
		json.add(Section.CHUNKLOAD.key, chunkload);
		return json;
	}

	private static Option<Boolean> bool(Section section, String key, boolean defaultValue, String description) {
		return add(new Option<>(section, key, description, defaultValue, Boolean.class, 0, 0, List.of()));
	}

	private static Option<Integer> integer(Section section, String key, int defaultValue, int min, int max, String description) {
		return add(new Option<>(section, key, description, defaultValue, Integer.class, min, max, List.of()));
	}

	private static Option<Access> access(String command, Access defaultValue) {
		return add(new Option<>(Section.COMMANDS, command, "Who can use /" + command + ": disabled, admin or all.",
			defaultValue, Access.class, 0, 0, List.of(Access.values())));
	}

	private static <T> Option<T> add(Option<T> option) {
		ALL.add(option);
		return option;
	}

	/** A true/false, a whole number from min to max, or one of a few choices. */
	public static final class Option<T> {
		public final Section section;
		public final String key;
		public final String description;
		public final T defaultValue;
		public final Class<T> type;
		public final int min;
		public final int max;
		public final List<T> choices;
		// Volatile because permission checks may read it off the server thread.
		private volatile T value;

		private Option(Section section, String key, String description, T defaultValue, Class<T> type, int min, int max, List<T> choices) {
			this.section = section;
			this.key = key;
			this.description = description;
			this.defaultValue = defaultValue;
			this.type = type;
			this.min = min;
			this.max = max;
			this.choices = choices;
			this.value = defaultValue;
		}

		public T get() {
			return value;
		}

		/** Changes the value in memory only. Commands go through {@link ConfigCommand}, which also saves and applies it. */
		public void set(T newValue) {
			value = newValue;
		}

		public String id() {
			return section.key + "." + key;
		}

		public String expected() {
			if (!choices.isEmpty()) {
				return String.join(", ", choices.stream().map(Object::toString).toList());
			}
			return type == Boolean.class ? "true or false" : "a whole number from " + min + " to " + max;
		}

		private JsonElement toJson() {
			return value instanceof Boolean b ? new JsonPrimitive(b)
				: value instanceof Integer i ? new JsonPrimitive(i) : new JsonPrimitive(value.toString());
		}

		private boolean load(JsonElement element) {
			if (!(element instanceof JsonPrimitive primitive)) {
				return false;
			}
			if (type == Boolean.class && primitive.isBoolean()) {
				value = type.cast(primitive.getAsBoolean());
				return true;
			}
			if (type == Integer.class && primitive.isNumber()) {
				double number = primitive.getAsDouble();
				if (number == Math.rint(number) && number >= min && number <= max) {
					value = type.cast((int) number);
					return true;
				}
				return false;
			}
			for (T choice : choices) {
				if (primitive.isString() && choice.toString().equals(primitive.getAsString())) {
					value = choice;
					return true;
				}
			}
			return false;
		}
	}
}
