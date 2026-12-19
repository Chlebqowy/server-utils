package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * The installed version and {@code CHANGELOG.md}, which the build puts in the jar. Admins get the releases they haven't
 * seen when they join: since the version they last saw, or for admins who never saw one, since the version the server
 * ran before this start. Other players are only told about {@code /commands}, once per version. Server thread only.
 */
public final class Changelog {
	private static final String RESOURCE = "/serverutils/CHANGELOG.md";
	private static final Pattern HEADING = Pattern.compile("^## (\\d+(?:\\.\\d+)*)(?:\\s*-\\s*(.+))?$");
	private static final Pattern CODE = Pattern.compile("`([^`]+)`");
	private static List<Release> releases;
	/** The version the server ran before this start, read once at start. */
	private static Optional<String> previousServerVersion = Optional.empty();

	public record Release(String version, String date, List<String> lines) {
	}

	private Changelog() {
	}

	public static String version() {
		return FabricLoader.getInstance().getModContainer(ServerUtils.ID)
			.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
	}

	/** Every release in the changelog, newest first. */
	public static List<Release> releases() {
		if (releases == null) {
			releases = load();
		}
		return releases;
	}

	public static Optional<Release> release(String version) {
		return releases().stream().filter(release -> release.version().equals(version)).findFirst();
	}

	private static List<Release> load() {
		try (InputStream in = Changelog.class.getResourceAsStream(RESOURCE)) {
			if (in == null) {
				ServerUtils.LOGGER.warn("{} is missing from the jar", RESOURCE);
				return List.of();
			}
			return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (IOException e) {
			ServerUtils.LOGGER.warn("Could not read the changelog: {}", e.getMessage());
			return List.of();
		}
	}

	static List<Release> parse(String text) {
		List<Release> parsed = new ArrayList<>();
		String version = null;
		String date = "";
		List<String> lines = new ArrayList<>();
		for (String line : text.split("\\R")) {
			Matcher heading = HEADING.matcher(line.strip());
			if (heading.matches()) {
				if (version != null) {
					parsed.add(new Release(version, date, List.copyOf(lines)));
				}
				version = heading.group(1);
				date = heading.group(2) == null ? "" : heading.group(2).strip();
				lines.clear();
			} else if (version != null && line.startsWith("- ")) {
				lines.add(line.substring(2).strip());
			} else if (version != null && !lines.isEmpty() && line.startsWith(" ") && !line.isBlank()) {
				lines.set(lines.size() - 1, lines.getLast() + " " + line.strip());
			}
		}
		if (version != null) {
			parsed.add(new Release(version, date, List.copyOf(lines)));
		}
		parsed.sort(Comparator.comparing(Release::version, Changelog::compare).reversed());
		return List.copyOf(parsed);
	}

	/** Compares versions number by number: 1.10.0 is newer than 1.9.0. Anything after a number is ignored. */
	public static int compare(String a, String b) {
		String[] left = a.split("[.+-]");
		String[] right = b.split("[.+-]");
		for (int i = 0; i < Math.max(left.length, right.length); i++) {
			int difference = Integer.compare(number(left, i), number(right, i));
			if (difference != 0) {
				return difference;
			}
		}
		return 0;
	}

	private static int number(String[] parts, int index) {
		if (index >= parts.length) {
			return 0;
		}
		try {
			return Integer.parseInt(parts[index]);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** Releases newer than {@code since} up to the installed version, oldest first. Empty since means the installed one only. */
	public static List<Release> since(Optional<String> since) {
		String current = version();
		List<Release> list = new ArrayList<>();
		for (Release release : releases()) {
			boolean upToCurrent = compare(release.version(), current) <= 0;
			boolean unseen = since.map(seen -> compare(release.version(), seen) > 0).orElse(release.version().equals(current));
			if (upToCurrent && unseen) {
				list.addFirst(release);
			}
		}
		return list;
	}

	/** One release: its version and date in gold, its lines in gray with commands in aqua. */
	public static MutableComponent describe(Release release) {
		MutableComponent message = ModCommands.title(release.version())
			.append(Component.literal(release.date().isEmpty() ? "" : "  " + release.date()).withStyle(ChatFormatting.DARK_GRAY));
		for (String line : release.lines()) {
			message.append("\n").append(Component.literal(" • ").withStyle(ChatFormatting.GRAY)).append(line(line));
		}
		return message;
	}

	private static MutableComponent line(String text) {
		MutableComponent line = Component.empty();
		Matcher code = CODE.matcher(text);
		int at = 0;
		while (code.find()) {
			line.append(Component.literal(text.substring(at, code.start())).withStyle(ChatFormatting.GRAY));
			line.append(Component.literal(code.group(1)).withStyle(ChatFormatting.AQUA));
			at = code.end();
		}
		return line.append(Component.literal(text.substring(at)).withStyle(ChatFormatting.GRAY));
	}

	/** Remembers the version the server ran last time, then records this one. Call once at server start. */
	static void onServerStart(MinecraftServer server) {
		Seen seen = Seen.get(server);
		previousServerVersion = seen.serverVersion;
		seen.serverVersion = Optional.of(version());
		seen.setDirty();
	}

	/**
	 * What an admin hasn't seen yet, or for others that there is /commands, as one message, and marks it seen. Empty when
	 * there is nothing new and when {@code general changelog-on-join} is off.
	 *
	 * @param commands whether they may use /commands
	 */
	public static Optional<Component> forJoin(MinecraftServer server, UUID player, boolean admin, boolean commands) {
		if (!admin && !commands || !Config.CHANGELOG_ON_JOIN.get()) {
			return Optional.empty();
		}
		Seen seen = Seen.get(server);
		String current = version();
		Optional<String> last = Optional.ofNullable(seen.byPlayer.get(player));
		if (last.isPresent() && compare(last.get(), current) >= 0) {
			return Optional.empty();
		}
		seen.byPlayer.put(player, current);
		seen.setDirty();
		if (!admin) {
			return Optional.of(ModCommands.title(last.isPresent() ? "This server's extra commands were updated. " : "This server has extra commands. ")
				.append(CommandList.button())
				.append(Component.literal(" or type /" + CommandList.NAME).withStyle(ChatFormatting.GRAY)));
		}
		List<Release> unseen = since(last.or(() -> previousServerVersion));
		if (unseen.isEmpty()) {
			return Optional.empty();
		}
		String from = last.or(() -> previousServerVersion).orElse(null);
		MutableComponent message = ModCommands.title(from == null || compare(from, current) >= 0
			? ServerUtils.NAME + " " + current + " is installed."
			: ServerUtils.NAME + " was updated from " + from + " to " + current + ".");
		if (unseen.size() > 1) {
			message.append(Component.literal(" " + unseen.size() + " releases:").withStyle(ChatFormatting.GRAY));
		}
		for (Release release : unseen) {
			message.append("\n").append(describe(release));
		}
		message.append("\n").append(ModCommands.button("All releases", ConfigCommand.NAME + " version", true));
		return Optional.of(commands ? message.append(" ").append(CommandList.button()) : message);
	}

	static void onJoin(ServerPlayer player) {
		forJoin(player.level().getServer(), player.getUUID(), ModCommands.isAdmin(player.createCommandSourceStack()),
				ModCommands.allows(player.createCommandSourceStack(), Config.COMMANDS_COMMAND))
			.ifPresent(player::sendSystemMessage);
	}

	/** Saved in {@code data/serverutils/versions.dat}: the version the server last ran, and the last one each player saw or was told about. */
	public static final class Seen extends SavedData {
		private static final Codec<Seen> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.STRING.optionalFieldOf("server_version").forGetter(seen -> seen.serverVersion),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.STRING).optionalFieldOf("seen", Map.of()).forGetter(seen -> seen.byPlayer)
		).apply(i, Seen::new));
		public static final SavedDataType<Seen> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(ServerUtils.ID, "versions"), () -> new Seen(Optional.empty(), Map.of()), CODEC, null
		);

		private Optional<String> serverVersion;
		private final Map<UUID, String> byPlayer;

		private Seen(Optional<String> serverVersion, Map<UUID, String> byPlayer) {
			this.serverVersion = serverVersion;
			this.byPlayer = new HashMap<>(byPlayer);
		}

		public static Seen get(MinecraftServer server) {
			return server.getDataStorage().computeIfAbsent(TYPE);
		}

		/** For tests: as if the player had last seen this version. */
		public void setSeen(UUID player, String version) {
			byPlayer.put(player, version);
			setDirty();
		}
	}
}
