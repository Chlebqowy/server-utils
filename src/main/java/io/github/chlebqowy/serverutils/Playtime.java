package io.github.chlebqowy.serverutils;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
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
		ServerStatsCounter stats;
		if (online != null) {
			stats = online.getStats();
		} else {
			Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(player.id() + ".json");
			if (!Files.isRegularFile(file)) {
				throw ModCommands.error(player.name() + " has never played here.");
			}
			stats = new ServerStatsCounter(server, file);
		}
		return stats.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
	}

	// Command

	private interface View {
		int show(CommandSourceStack source, NameAndId player) throws CommandSyntaxException;
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(withPlayer(literal("playtime").requires(source -> ModCommands.allows(source, Config.PLAYTIME_COMMAND)),
				(source, player) -> showTotal(source, player, true))
			.then(withPlayer(literal("no-afk"), (source, player) -> showTotal(source, player, false)))
			.then(withPlayer(literal("days"), (source, player) -> showDays(source, player, true))
				.then(withPlayer(literal("no-afk"), (source, player) -> showDays(source, player, false)))));
	}

	/** Runs the view for yourself, or for the player named after it. */
	private static <T extends ArgumentBuilder<CommandSourceStack, T>> T withPlayer(T node, View view) {
		return node
			.executes(c -> view.show(c.getSource(), c.getSource().getPlayerOrException().nameAndId()))
			.then(argument("player", string())
				.suggests((c, builder) -> {
					Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
					names.addAll(c.getSource().getOnlinePlayerNames());
					get(c.getSource().getServer()).byId.values().forEach(entry -> names.add(entry.name));
					names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase()))
						.forEach(name -> builder.suggest(StringArgumentType.escapeIfRequired(name)));
					return builder.buildFuture();
				})
				.executes(c -> view.show(c.getSource(), resolve(c))));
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

	private static int showTotal(CommandSourceStack source, NameAndId player, boolean withAfk) throws CommandSyntaxException {
		Playtime data = get(source.getServer());
		long total = totalTicks(source.getServer(), player);
		long afk = Math.min(total, data.afkTicks(player.id()));

		MutableComponent message = ModCommands.title(player.name() + "'s playtime" + (withAfk ? "" : " without AFK") + ": ")
			.append(duration(withAfk ? total : total - afk));
		detail(message, withAfk ? duration(total - afk) + " without AFK, " + duration(afk) + " AFK"
			: duration(total) + " with " + duration(afk) + " AFK");
		// The statistic is older than the AFK count for everyone who played before this was installed.
		if (total - data.countedTicks(player.id()) > TICKS_PER_MINUTE) {
			LocalDate since = data.countedSince(player.id());
			detail(message, since == null ? "Their AFK time is only counted from their next visit."
				: "AFK time is only counted since " + DATE.format(since) + ".");
		}
		String name = StringArgumentType.escapeIfRequired(player.name());
		message.append("\n")
			.append(withAfk ? ModCommands.button("Without AFK", "playtime no-afk " + name, true)
				: ModCommands.button("With AFK", "playtime " + name, true))
			.append(" ").append(ModCommands.button("By day", "playtime days " + (withAfk ? "" : "no-afk ") + name, true));
		source.sendSuccess(() -> message, false);
		return 1;
	}

	private static int showDays(CommandSourceStack source, NameAndId player, boolean withAfk) throws CommandSyntaxException {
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
				.append(day.ticks(withAfk) == 0 ? "-" : duration(day.ticks(withAfk)));
			if (withAfk && day.afkTicks() > 0) {
				message.append(Component.literal(" (" + duration(day.afkTicks()) + " AFK)").withStyle(ChatFormatting.GRAY));
			}
		}
		detail(message, (all ? "Since " + DATE.format(first) : "Last " + shown + (shown == 1 ? " day" : " days")) + ": " + duration(sum));
		String name = StringArgumentType.escapeIfRequired(player.name());
		message.append("\n")
			.append(withAfk ? ModCommands.button("Without AFK", "playtime days no-afk " + name, true)
				: ModCommands.button("With AFK", "playtime days " + name, true))
			.append(" ").append(ModCommands.button("Total", "playtime " + (withAfk ? "" : "no-afk ") + name, true));
		source.sendSuccess(() -> message, false);
		return 1;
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
}
