package io.github.chlebqowy.serverutils;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

/**
 * {@code /playtime}: how long players have played, with or without their AFK time, in total or per day.
 * The total is vanilla's own play time statistic, so it includes the time before this mod. Vanilla knows neither AFK
 * time nor days, so those are counted here, in ticks like the statistic, and saved in
 * {@code data/serverutils/playtime.dat}. Days are the server's local ones. Server thread only.
 */
public final class Playtime extends SavedData {
	private static final int TICKS_PER_MINUTE = 20 * 60;
	private static final int LIST_PAGE = 10;
	private static final Pattern FORMAT_CODE = Pattern.compile("%(-?)(.?)");
	private static final List<String> FORMAT_EXAMPLES = List.of("+%-dd %-Hh %-Mm", "+%-H hours", "+%H:%M:%S", "+%T", "+%s");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	/** What was counted on one day. The AFK ticks are part of the ticks. */
	private record Day(LocalDate date, long ticks, long afkTicks) {
		static final Codec<Day> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG.xmap(LocalDate::ofEpochDay, LocalDate::toEpochDay).fieldOf("epoch_day").forGetter(Day::date),
			Codec.LONG.fieldOf("ticks").forGetter(Day::ticks),
			Codec.LONG.optionalFieldOf("afk_ticks", 0L).forGetter(Day::afkTicks)
		).apply(i, Day::new));

		long ticks(boolean withAfk) {
			return withAfk ? ticks : ticks - afkTicks;
		}
	}

	private static final class Entry {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(entry -> entry.id),
			Codec.STRING.fieldOf("name").forGetter(entry -> entry.name),
			Day.CODEC.listOf().fieldOf("days").forGetter(entry -> List.copyOf(entry.days.values()))
		).apply(i, Entry::new));

		final UUID id;
		String name;
		final TreeMap<LocalDate, Day> days = new TreeMap<>();

		Entry(UUID id, String name, List<Day> days) {
			this.id = id;
			this.name = name;
			days.forEach(day -> this.days.put(day.date(), day));
		}
	}

	private static final Codec<Playtime> CODEC = Entry.CODEC.listOf().fieldOf("players").codec()
		.xmap(Playtime::new, data -> List.copyOf(data.byId.values()));
	public static final SavedDataType<Playtime> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "playtime"), () -> new Playtime(List.of()), CODEC, null
	);

	private final Map<UUID, Entry> byId = new LinkedHashMap<>();

	private record FileTotal(FileTime modified, long ticks) {
	}

	/** Totals read from statistics files, so listing everyone only reads the files that changed. Not saved. */
	private final Map<UUID, FileTotal> fileTotals = new HashMap<>();

	private Playtime(List<Entry> entries) {
		entries.forEach(entry -> byId.put(entry.id, entry));
	}

	public static Playtime get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	// Counting

	/** Runs after {@link Afk#tick}, so the tick someone goes AFK already counts as AFK. */
	static void tick(MinecraftServer server) {
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) {
			return;
		}
		Playtime data = get(server);
		LocalDate today = LocalDate.now();
		for (ServerPlayer player : players) {
			data.add(player.nameAndId(), today, 1, Afk.isAfk(player) ? 1 : 0);
		}
	}

	/** Adds played ticks to a day. {@code afkTicks} of them were AFK. */
	public void add(NameAndId player, LocalDate date, long ticks, long afkTicks) {
		Entry entry = byId.computeIfAbsent(player.id(), id -> new Entry(id, player.name(), List.of()));
		entry.name = player.name();
		entry.days.merge(date, new Day(date, ticks, afkTicks),
			(a, b) -> new Day(date, a.ticks + b.ticks, a.afkTicks + b.afkTicks));
		setDirty();
	}

	/** AFK ticks of all days together. */
	public long afkTicks(UUID player) {
		Entry entry = byId.get(player);
		return entry == null ? 0 : entry.days.values().stream().mapToLong(Day::afkTicks).sum();
	}

	private long countedTicks(UUID player) {
		Entry entry = byId.get(player);
		return entry == null ? 0 : entry.days.values().stream().mapToLong(Day::ticks).sum();
	}

	private @Nullable LocalDate countedSince(UUID player) {
		Entry entry = byId.get(player);
		return entry == null || entry.days.isEmpty() ? null : entry.days.firstKey();
	}

	/** Vanilla's statistic: live for online players, else from their statistics file. */
	private static long totalTicks(MinecraftServer server, NameAndId player) throws CommandSyntaxException {
		ServerPlayer online = server.getPlayerList().getPlayer(player.id());
		if (online != null) {
			return playTime(online.getStats());
		}
		Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(player.id() + ".json");
		if (!Files.isRegularFile(file)) {
			throw ModCommands.error(player.name() + " has never played here.");
		}
		return playTime(new ServerStatsCounter(server, file));
	}

	private static long playTime(ServerStatsCounter stats) {
		return stats.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
	}

	/** The totals of everyone who has ever played here, by UUID. */
	private Map<UUID, Long> allTotals(MinecraftServer server) throws CommandSyntaxException {
		Map<UUID, Long> totals = new HashMap<>();
		Path directory = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
		if (Files.isDirectory(directory)) {
			try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
				for (Path file : files) {
					String name = file.getFileName().toString();
					UUID id;
					try {
						id = UUID.fromString(name.substring(0, name.length() - ".json".length()));
					} catch (IllegalArgumentException e) {
						continue;
					}
					if (server.getPlayerList().getPlayer(id) != null) {
						continue;
					}
					FileTime modified = Files.getLastModifiedTime(file);
					FileTotal known = fileTotals.get(id);
					if (known == null || !known.modified.equals(modified)) {
						known = new FileTotal(modified, playTime(new ServerStatsCounter(server, file)));
						fileTotals.put(id, known);
					}
					totals.put(id, known.ticks);
				}
			} catch (IOException e) {
				ServerUtils.LOGGER.error("Could not read the player statistics", e);
				throw ModCommands.error("The player statistics can't be read. See the server log.");
			}
		}
		server.getPlayerList().getPlayers().forEach(player -> totals.put(player.getUUID(), playTime(player.getStats())));
		return totals;
	}

	// Command

	private interface View {
		/** Durations are written in the format, or the usual way if it is null. */
		int show(CommandSourceStack source, NameAndId player, @Nullable String format) throws CommandSyntaxException;
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(withPlayer(literal("playtime").requires(source -> ModCommands.allows(source, Config.PLAYTIME_COMMAND)),
				(source, player, format) -> showTotal(source, player, true, format))
			.then(withPlayer(literal("no-afk"), (source, player, format) -> showTotal(source, player, false, format)))
			.then(withPlayer(literal("days"), (source, player, format) -> showDays(source, player, true, format))
				.then(withPlayer(literal("no-afk"), (source, player, format) -> showDays(source, player, false, format))))
			.then(withPage(literal("list"), true)
				.then(withPage(literal("no-afk"), false))));
	}

	private static <T extends ArgumentBuilder<CommandSourceStack, T>> T withPage(T node, boolean withAfk) {
		return node
			.executes(c -> showList(c.getSource(), 1, withAfk, null))
			.then(argument("page", IntegerArgumentType.integer(1))
				.executes(c -> showList(c.getSource(), IntegerArgumentType.getInteger(c, "page"), withAfk, null))
				.then(format(true).executes(c ->
					showList(c.getSource(), IntegerArgumentType.getInteger(c, "page"), withAfk, getString(c, "format")))))
			.then(format(true).executes(c -> showList(c.getSource(), 1, withAfk, getString(c, "format"))));
	}

	/**
	 * Runs the view for yourself, or for the player named after it, with an optional format last. The player argument
	 * has to come before the format one: text that fits both goes to the first.
	 */
	private static <T extends ArgumentBuilder<CommandSourceStack, T>> T withPlayer(T node, View view) {
		return node
			.executes(c -> showOwn(c, view, null))
			.then(argument("player", string())
				.suggests((c, builder) -> {
					Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
					names.addAll(c.getSource().getOnlinePlayerNames());
					get(c.getSource().getServer()).byId.values().forEach(entry -> names.add(entry.name));
					names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase()))
						.forEach(name -> builder.suggest(StringArgumentType.escapeIfRequired(name)));
					return builder.buildFuture();
				})
				// A format that starts with plain text, like +played %H hours, reads as a name first.
				.executes(c -> getString(c, "player").startsWith("+") ? showOwn(c, view, getString(c, "player"))
					: view.show(c.getSource(), resolve(c), null))
				.then(format(true).executes(c -> getString(c, "player").startsWith("+")
					? showOwn(c, view, getString(c, "player") + " " + getString(c, "format"))
					: view.show(c.getSource(), resolve(c), getString(c, "format")))))
			.then(format(false).executes(c -> showOwn(c, view, getString(c, "format"))));
	}

	private static int showOwn(CommandContext<CommandSourceStack> c, View view, @Nullable String format) throws CommandSyntaxException {
		return view.show(c.getSource(), c.getSource().getPlayerOrException().nameAndId(), format);
	}

	/** Where a name could go too, formats are only suggested after a +, so they don't hide the names. */
	private static RequiredArgumentBuilder<CommandSourceStack, String> format(boolean alwaysSuggest) {
		return argument("format", greedyString()).suggests((c, builder) -> {
			if (alwaysSuggest || !builder.getRemaining().isEmpty()) {
				FORMAT_EXAMPLES.stream().filter(example -> example.startsWith(builder.getRemaining())).forEach(builder::suggest);
			}
			return builder.buildFuture();
		});
	}

	/** An online player, else one whose time was counted, else a player the server has seen before. */
	private static NameAndId resolve(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		MinecraftServer server = c.getSource().getServer();
		String name = getString(c, "player");
		ServerPlayer online = server.getPlayerList().getPlayerByName(name);
		if (online != null) {
			return online.nameAndId();
		}
		for (Entry entry : get(server).byId.values()) {
			if (entry.name.equalsIgnoreCase(name)) {
				return new NameAndId(entry.id, entry.name);
			}
		}
		return server.services().nameToIdCache().get(name)
			.orElseThrow(() -> ModCommands.error("No player named " + name + " is known here."));
	}

	private static int showTotal(CommandSourceStack source, NameAndId player, boolean withAfk, @Nullable String format) throws CommandSyntaxException {
		Playtime data = get(source.getServer());
		long total = totalTicks(source.getServer(), player);
		long afk = Math.min(total, data.afkTicks(player.id()));

		MutableComponent message = ModCommands.title(player.name() + "'s playtime" + (withAfk ? "" : " without AFK") + ": ")
			.append(duration(withAfk ? total : total - afk, format));
		// With a format, only what was asked for.
		if (format == null) {
			detail(message, withAfk ? duration(total - afk) + " without AFK, " + duration(afk) + " AFK"
				: duration(total) + " with " + duration(afk) + " AFK");
		}
		// The statistic is older than the AFK count for everyone who played before this was installed.
		if ((format == null || !withAfk) && total - data.countedTicks(player.id()) > TICKS_PER_MINUTE) {
			LocalDate since = data.countedSince(player.id());
			detail(message, since == null ? "Their AFK time is only counted from their next visit."
				: "AFK time is only counted since " + DATE.format(since) + ".");
		}
		String end = StringArgumentType.escapeIfRequired(player.name()) + (format == null ? "" : " " + format);
		message.append("\n")
			.append(withAfk ? ModCommands.button("Without AFK", "playtime no-afk " + end, true)
				: ModCommands.button("With AFK", "playtime " + end, true))
			.append(" ").append(ModCommands.button("By day", "playtime days " + (withAfk ? "" : "no-afk ") + end, true));
		source.sendSuccess(() -> message, false);
		return 1;
	}

	private static int showDays(CommandSourceStack source, NameAndId player, boolean withAfk, @Nullable String format) throws CommandSyntaxException {
		Entry entry = get(source.getServer()).byId.get(player.id());
		if (entry == null || entry.days.isEmpty()) {
			totalTicks(source.getServer(), player); // Says so if they have never played here
			throw ModCommands.error(player.name() + " hasn't played since days started being counted.");
		}
		LocalDate today = LocalDate.now();
		int shown = Config.PLAYTIME_DAYS_SHOWN.get();
		LocalDate first = entry.days.firstKey();
		LocalDate oldest = today.minusDays(shown - 1L);
		boolean all = !first.isBefore(oldest);

		MutableComponent message = ModCommands.title(player.name() + "'s playtime by day" + (withAfk ? "" : ", without AFK") + ":");
		long sum = 0;
		for (LocalDate date = today; !date.isBefore(all ? first : oldest); date = date.minusDays(1)) {
			Day day = entry.days.getOrDefault(date, new Day(date, 0, 0));
			sum += day.ticks(withAfk);
			String label = date.equals(today) ? "Today" : date.equals(today.minusDays(1)) ? "Yesterday" : DAY.format(date);
			message.append("\n").append(Component.literal(label + ": ").withStyle(ChatFormatting.GRAY))
				.append(day.ticks(withAfk) == 0 ? "-" : duration(day.ticks(withAfk), format));
			if (withAfk && day.afkTicks() > 0) {
				message.append(Component.literal(" (" + duration(day.afkTicks(), format) + " AFK)").withStyle(ChatFormatting.GRAY));
			}
		}
		detail(message, (all ? "Since " + DATE.format(first) : "Last " + shown + (shown == 1 ? " day" : " days")) + ": " + duration(sum, format));
		String end = StringArgumentType.escapeIfRequired(player.name()) + (format == null ? "" : " " + format);
		message.append("\n")
			.append(withAfk ? ModCommands.button("Without AFK", "playtime days no-afk " + end, true)
				: ModCommands.button("With AFK", "playtime days " + end, true))
			.append(" ").append(ModCommands.button("Total", "playtime " + (withAfk ? "" : "no-afk ") + end, true));
		source.sendSuccess(() -> message, false);
		return 1;
	}

	private record Listed(String name, long ticks, long afkTicks) {
	}

	/** Everyone who has ever played here, most played first. Click a name for that player. */
	private static int showList(CommandSourceStack source, int page, boolean withAfk, @Nullable String format) throws CommandSyntaxException {
		MinecraftServer server = source.getServer();
		Playtime data = get(server);
		List<Listed> players = new ArrayList<>();
		long sum = 0;
		int nameless = 0;
		boolean uncounted = false;
		for (Map.Entry<UUID, Long> entry : data.allTotals(server).entrySet()) {
			UUID id = entry.getKey();
			long total = entry.getValue();
			long afk = Math.min(total, data.afkTicks(id));
			if (total == 0) {
				continue;
			}
			sum += withAfk ? total : total - afk;
			uncounted |= total - data.countedTicks(id) > TICKS_PER_MINUTE;
			String name = data.nameOf(server, id);
			if (name == null) {
				nameless++;
			} else {
				players.add(new Listed(name, withAfk ? total : total - afk, afk));
			}
		}
		if (players.isEmpty()) {
			throw ModCommands.error("Nobody has played here yet.");
		}
		players.sort(Comparator.comparingLong(Listed::ticks).reversed().thenComparing(Listed::name, String.CASE_INSENSITIVE_ORDER));
		int pages = (players.size() + LIST_PAGE - 1) / LIST_PAGE;
		if (page > pages) {
			throw ModCommands.error(pages == 1 ? "There is only 1 page." : "There are only " + pages + " pages.");
		}

		String end = format == null ? "" : " " + format;
		MutableComponent message = ModCommands.title("Everyone's playtime" + (withAfk ? "" : " without AFK")
			+ (pages == 1 ? ":" : " (page " + page + " of " + pages + "):"));
		int first = (page - 1) * LIST_PAGE;
		for (int i = first; i < Math.min(first + LIST_PAGE, players.size()); i++) {
			Listed player = players.get(i);
			String command = "playtime " + (withAfk ? "" : "no-afk ") + StringArgumentType.escapeIfRequired(player.name) + end;
			message.append("\n").append(Component.literal(i + 1 + ". ").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(player.name).withStyle(style -> style
					.withColor(ChatFormatting.AQUA)
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click for their playtime")))
					.withClickEvent(new ClickEvent.RunCommand(command))))
				.append(": " + duration(player.ticks, format));
			if (withAfk && player.afkTicks > 0) {
				message.append(Component.literal(" (" + duration(player.afkTicks, format) + " AFK)").withStyle(ChatFormatting.GRAY));
			}
		}
		int count = players.size() + nameless;
		detail(message, count + (count == 1 ? " player" : " players") + " together: " + duration(sum, format));
		if (nameless > 0) {
			detail(message, nameless + (nameless == 1 ? " of them isn't" : " of them aren't") + " listed: the server no longer knows their name.");
		}
		if (!withAfk && uncounted) {
			detail(message, "AFK time from before it was counted is still included.");
		}

		String list = "playtime list " + (withAfk ? "" : "no-afk ");
		message.append("\n");
		if (page > 1) {
			message.append(ModCommands.button("Previous", list + (page - 1) + end, true)).append(" ");
		}
		if (page < pages) {
			message.append(ModCommands.button("Next", list + (page + 1) + end, true)).append(" ");
		}
		message.append(withAfk ? ModCommands.button("Without AFK", "playtime list no-afk" + end, true)
			: ModCommands.button("With AFK", "playtime list" + end, true));
		source.sendSuccess(() -> message, false);
		return players.size();
	}

	/** Null if neither the counts nor the server's name cache, which forgets after a month, know the player. */
	private @Nullable String nameOf(MinecraftServer server, UUID id) {
		ServerPlayer online = server.getPlayerList().getPlayer(id);
		if (online != null) {
			return online.getGameProfile().name();
		}
		Entry entry = byId.get(id);
		return entry != null ? entry.name : server.services().nameToIdCache().get(id).map(NameAndId::name).orElse(null);
	}

	private static void detail(MutableComponent message, String text) {
		message.append("\n").append(Component.literal(text).withStyle(ChatFormatting.GRAY));
	}

	/** Like 2d 5h 3m, with days of 24 hours. Seconds only show below a minute. */
	public static String duration(long ticks) {
		long minutes = ticks / TICKS_PER_MINUTE;
		if (minutes == 0) {
			return ticks / 20 + "s";
		}
		long hours = minutes / 60;
		long days = hours / 24;
		return (days > 0 ? days + "d " : "") + (hours > 0 ? hours % 24 + "h " : "") + minutes % 60 + "m";
	}

	private static String duration(long ticks, @Nullable String format) throws CommandSyntaxException {
		return format == null ? duration(ticks) : format(ticks, format);
	}

	/**
	 * Writes a duration the way {@code date +FORMAT} writes a time: {@code %d %H %M %S} with two digits, or without
	 * the padding as {@code %-H}, {@code %R} and {@code %T} for H:M and H:M:S, {@code %s} for all of it in seconds and
	 * {@code %%}. Unlike a time, a duration has no next larger unit to rely on, so the largest unit in the format takes
	 * everything above it: 53 hours are {@code 53} as {@code %H}, and {@code 02 05} as {@code %d %H}.
	 */
	public static String format(long ticks, String format) throws CommandSyntaxException {
		if (!format.startsWith("+")) {
			throw ModCommands.error("A format starts with +, like " + FORMAT_EXAMPLES.getFirst());
		}
		String text = FORMAT_CODE.matcher(format.substring(1)).replaceAll(code -> Matcher.quoteReplacement(switch (code.group(2)) {
			case "R" -> "%H:%M";
			case "T" -> "%H:%M:%S";
			default -> code.group();
		}));
		Set<String> used = FORMAT_CODE.matcher(text).results().map(code -> code.group(2)).collect(Collectors.toSet());
		long seconds = ticks / 20;
		long days = used.contains("d") ? seconds / 86_400 : 0;
		long hours = used.contains("H") ? (seconds - days * 86_400) / 3600 : 0;
		long minutes = used.contains("M") ? (seconds - days * 86_400 - hours * 3600) / 60 : 0;
		long rest = seconds - days * 86_400 - hours * 3600 - minutes * 60;

		StringBuilder result = new StringBuilder();
		Matcher code = FORMAT_CODE.matcher(text);
		while (code.find()) {
			String digits = code.group(1).isEmpty() ? "%02d" : "%d";
			code.appendReplacement(result, Matcher.quoteReplacement(switch (code.group(2)) {
				case "d" -> digits.formatted(days);
				case "H" -> digits.formatted(hours);
				case "M" -> digits.formatted(minutes);
				case "S" -> digits.formatted(rest);
				case "s" -> Long.toString(seconds);
				case "%" -> "%";
				default -> throw ModCommands.error("Unknown " + code.group() + " in the format. Use %d days, %H hours, %M minutes, "
					+ "%S seconds, %R for %H:%M, %T for %H:%M:%S, %s for all in seconds or %%. %-H leaves out the leading zero.");
			}));
		}
		return code.appendTail(result).toString();
	}
}
