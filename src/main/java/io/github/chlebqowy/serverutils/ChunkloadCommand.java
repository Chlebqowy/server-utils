package io.github.chlebqowy.serverutils;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ColumnPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.StringUtil;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class ChunkloadCommand {
	private static final int MAX_NAME_LENGTH = 32;
	private static final int MAX_CHUNKS_PER_CHUNKLOAD = 256;
	/** Nothing further away than this spawns around a player. */
	private static final int SPAWN_DISTANCE = 128;
	private static final double REACH = 6;

	private ChunkloadCommand() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("chunkload")
			.requires(ChunkloadCommand::canUse)
			.executes(ChunkloadCommand::help)
			.then(literal("help").executes(ChunkloadCommand::help))
			.then(literal("add")
				.executes(c -> add(c, unusedName(c.getSource()), here(c), here(c), owner(c.getSource())))
				.then(forOwner(argument("name", string()), (c, owner) -> add(c, getString(c, "name"), here(c), here(c), owner))
					.then(forOwner(argument("from", ColumnPosArgument.columnPos()),
							(c, owner) -> add(c, getString(c, "name"), column(c, "from"), column(c, "from"), owner))
						.then(forOwner(argument("to", ColumnPosArgument.columnPos()),
							(c, owner) -> add(c, getString(c, "name"), column(c, "from"), column(c, "to"), owner))))))
			.then(literal("limit").requires(ChunkloadCommand::isAdmin).then(ownerArgument()
				.executes(c -> limit(c.getSource(), resolveOwner(c), Optional.empty(), false))
				.then(literal("reset").executes(c -> limit(c.getSource(), resolveOwner(c), Optional.empty(), true)))
				.then(argument("chunks", IntegerArgumentType.integer(0, 1_000_000))
					.executes(c -> limit(c.getSource(), resolveOwner(c), Optional.of(IntegerArgumentType.getInteger(c, "chunks")), true)))))
			.then(literal("removeall")
				.executes(c -> removeAll(c.getSource(), owner(c.getSource()), false))
				.then(literal("confirm").executes(c -> removeAll(c.getSource(), owner(c.getSource()), true)))
				.then(ownerArgument().requires(ChunkloadCommand::isAdmin)
					.executes(c -> removeAll(c.getSource(), resolveOwner(c), false))
					.then(literal("confirm").executes(c -> removeAll(c.getSource(), resolveOwner(c), true)))))
			.then(literal("merge").then(managedName().then(argument("source", string())
				.suggests((c, builder) -> suggestNames(c.getSource(), builder, (sender, load) ->
					canManage(sender, load) && !load.name().equalsIgnoreCase(getString(c, "name"))))
				.executes(ChunkloadCommand::merge))))
			.then(literal("usage").executes(c -> usage(c.getSource(), owner(c.getSource())))
				.then(literal("server").requires(ChunkloadCommand::canSeeAll).executes(c -> serverUsage(c.getSource())))
				.then(ownerArgument().requires(ChunkloadCommand::isAdmin).executes(c -> usage(c.getSource(), resolveOwner(c)))))
			.then(literal("remove").then(managedName().executes(ChunkloadCommand::remove)))
			.then(literal("rename").then(managedName()
				.then(argument("new_name", string()).executes(ChunkloadCommand::rename))))
			.then(literal("pause").then(managedName().executes(c -> setPaused(c, true))))
			.then(literal("resume").then(managedName().executes(c -> setPaused(c, false))))
			.then(literal("list")
				.executes(ChunkloadCommand::listOwn)
				.then(literal("server").requires(ChunkloadCommand::canSeeAll).executes(ChunkloadCommand::listServer))
				.then(ownerArgument().requires(ChunkloadCommand::canSeeAll).executes(c -> listPlayer(c.getSource(), resolveOwner(c)))))
			.then(literal("info").then(name(ChunkloadCommand::canSee).executes(ChunkloadCommand::info)))
			.then(literal("fakeplayer").then(managedName()
				.then(literal("set")
					.executes(c -> setFakePlayer(c, c.getSource().getPosition()))
					.then(argument("position", Vec3Argument.vec3())
						.executes(c -> setFakePlayer(c, Vec3Argument.getVec3(c, "position")))))
				.then(literal("clear").executes(ChunkloadCommand::clearFakePlayer))))
			.then(literal("chest").then(managedName()
				.then(literal("set")
					.executes(c -> setChest(c, blockLookedAt(c.getSource())))
					.then(argument("position", BlockPosArgument.blockPos())
						.executes(c -> setChest(c, BlockPosArgument.getBlockPos(c, "position")))))
				.then(literal("remove").executes(ChunkloadCommand::removeChest)))));
	}

	// Who may do what

	private static boolean isAdmin(CommandSourceStack source) {
		return ModCommands.isAdmin(source);
	}

	/** The console has no chunkloads of its own unless it counts as admin. */
	private static boolean canUse(CommandSourceStack source) {
		return ModCommands.allows(source, Config.CHUNKLOAD_COMMAND) && (source.isPlayer() || isAdmin(source));
	}

	private static boolean canSeeAll(CommandSourceStack source) {
		return isAdmin(source) || Config.PUBLIC_SERVER_LIST.get();
	}

	private static boolean canManage(CommandSourceStack source, Chunkload chunkload) {
		return chunkload.owner().equals(ownerId(source)) || isAdmin(source);
	}

	private static boolean canSee(CommandSourceStack source, Chunkload chunkload) {
		return canManage(source, chunkload) || canSeeAll(source);
	}

	/** Who a chunkload belongs to. Names are kept so lists work while the owner is offline. */
	private record Owner(UUID id, String name) {
	}

	private interface OwnerCommand {
		int run(CommandContext<CommandSourceStack> c, Owner owner) throws CommandSyntaxException;
	}

	/** Runs for the sender, or with {@code ... for <player>} for someone else, which only admins can. */
	private static <T> RequiredArgumentBuilder<CommandSourceStack, T> forOwner(RequiredArgumentBuilder<CommandSourceStack, T> node, OwnerCommand command) {
		return node.executes(c -> command.run(c, owner(c.getSource())))
			.then(literal("for").requires(ChunkloadCommand::isAdmin)
				.then(ownerArgument().executes(c -> command.run(c, resolveOwner(c)))));
	}

	private static Owner owner(CommandSourceStack source) {
		return new Owner(ownerId(source), ownerName(source));
	}

	private static RequiredArgumentBuilder<CommandSourceStack, String> ownerArgument() {
		return argument("player", string()).suggests((c, builder) -> {
			Set<String> names = new LinkedHashSet<>(c.getSource().getOnlinePlayerNames());
			ChunkloadManager.get().all().forEach(chunkload -> names.add(chunkload.ownerName()));
			names.stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase()))
				.forEach(n -> builder.suggest(StringArgumentType.escapeIfRequired(n)));
			return builder.buildFuture();
		});
	}

	/** An online player, else a saved owner, else a player the server has seen before. */
	private static Owner resolveOwner(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		String name = getString(c, "player");
		ServerPlayer online = c.getSource().getServer().getPlayerList().getPlayerByName(name);
		if (online != null) {
			return owner(online.createCommandSourceStack());
		}
		List<Owner> saved = ChunkloadManager.get().all().stream().filter(load -> load.ownerName().equalsIgnoreCase(name))
			.map(load -> new Owner(load.owner(), load.ownerName())).distinct().toList();
		if (saved.size() > 1) {
			throw error("Multiple saved owners match " + name + ". Try again when the player is online.");
		}
		if (saved.size() == 1) {
			return saved.getFirst();
		}
		return c.getSource().getServer().services().nameToIdCache().get(name)
			.map(known -> new Owner(known.id(), known.name()))
			.orElseThrow(() -> error("No online player, chunkload owner or known player named " + name + "."));
	}

	/** The console and command blocks share one owner, shown as "Server". */
	private static UUID ownerId(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		return player == null ? Util.NIL_UUID : player.getUUID();
	}

	private static String ownerName(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		return player == null ? "Server" : player.getGameProfile().name();
	}

	// Managing chunkloads

	private static int add(CommandContext<CommandSourceStack> c, String name, ColumnPos from, ColumnPos to, Owner newOwner) throws CommandSyntaxException {
		CommandSourceStack source = c.getSource();
		ChunkloadManager manager = ChunkloadManager.get();
		checkNewName(name);

		ChunkPos a = from.toChunkPos();
		ChunkPos b = to.toChunkPos();
		ChunkPos min = new ChunkPos(Math.min(a.x(), b.x()), Math.min(a.z(), b.z()));
		ChunkPos max = new ChunkPos(Math.max(a.x(), b.x()), Math.max(a.z(), b.z()));
		long count = (max.x() - min.x() + 1L) * (max.z() - min.z() + 1L);
		if (count > MAX_CHUNKS_PER_CHUNKLOAD) {
			throw error("That is " + count + " chunks. One chunkload can cover at most " + MAX_CHUNKS_PER_CHUNKLOAD + ".");
		}

		ServerLevel level = source.getLevel();
		List<ChunkPos> chunks = new ArrayList<>();
		for (int x = min.x(); x <= max.x(); x++) {
			for (int z = min.z(); z <= max.z(); z++) {
				ChunkPos chunk = new ChunkPos(x, z);
				if (!chunk.isValid() || !level.getWorldBorder().isWithinBounds(chunk)) {
					throw error("Chunk " + x + " " + z + " is outside the world border.");
				}
				chunks.add(chunk);
			}
		}

		UUID owner = newOwner.id();
		boolean own = owner.equals(ownerId(source));
		Map<Chunkload, Integer> overlaps = manager.overlapping(level.dimension(), chunks, null);
		if (!Config.ALLOW_OVERLAP.get()) {
			for (Chunkload other : overlaps.keySet()) {
				if (other.owner().equals(owner)) {
					throw error("The chunkload \"" + other.name() + "\" of " + newOwner.name() + " already covers " + (count == 1 ? "this chunk." : "some of these chunks."));
				}
			}
		}

		int playerTotal = manager.chunkCountWith(owner, level.dimension(), chunks);
		int serverTotal = manager.serverChunkCountWith(level.dimension(), chunks);
		int playerLimit = manager.playerLimit(owner);
		int serverLimit = Config.MAX_CHUNKS_SERVER.get();
		boolean overPlayerLimit = playerTotal > playerLimit;
		boolean overServerLimit = serverTotal > serverLimit && serverTotal > manager.serverChunkCount();
		if ((overPlayerLimit || overServerLimit) && !(isAdmin(source) && Config.ADMINS_BYPASS_LIMITS.get())) {
			throw error(overPlayerLimit
				? "Too many chunks: " + (own ? "you" : newOwner.name()) + " would have " + playerTotal + " of at most " + playerLimit + "."
				: "Too many chunks: the server would have " + serverTotal + " of at most " + serverLimit + ".");
		}

		Chunkload chunkload = new Chunkload(
			name, owner, newOwner.name(), level.dimension(), chunks, false, Optional.empty(), Optional.empty()
		);
		manager.put(chunkload);
		source.sendSuccess(() -> {
			MutableComponent message = Component.literal("Added chunkload ").append(nameLink(chunkload))
				.append((own ? "" : " for " + newOwner.name()) + ": " + area(chunkload) + ". " + (own ? "You use " : newOwner.name() + " uses ") + playerTotal + "/" + playerLimit
					+ " chunks, the server " + serverTotal + "/" + serverLimit + ".");
			if (overPlayerLimit || overServerLimit) {
				message.append(Component.literal(" Over the limit, allowed because you are an admin.").withStyle(ChatFormatting.YELLOW));
			}
			return overlaps.isEmpty() ? message : message.append("\n").append(overlapWarning(source, overlaps));
		}, !own);
		if (!own) {
			tellOwner(source, owner, newOwner.name(), "Added chunkload \"" + name + "\" for you: " + area(chunkload) + ".");
		}
		return chunks.size();
	}

	/** Shared chunks follow whichever chunkload is active, which can surprise someone pausing one of them. */
	private static Component overlapWarning(CommandSourceStack source, Map<Chunkload, Integer> overlaps) {
		MutableComponent warning = Component.literal("Warning: this overlaps ");
		int i = 0;
		for (Map.Entry<Chunkload, Integer> overlap : overlaps.entrySet()) {
			warning.append(i++ == 0 ? "" : ", ")
				.append(canSee(source, overlap.getKey()) ? nameLink(overlap.getKey()) : Component.literal("a chunkload of another player"))
				.append(" (" + overlap.getValue() + (overlap.getValue() == 1 ? " chunk)" : " chunks)"));
		}
		return warning.append(". Shared chunks stay loaded while any of these chunkloads is active, so pausing one"
			+ " or a full chest only stops the chunks it doesn't share.").withStyle(ChatFormatting.YELLOW);
	}

	private static int merge(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload target = managed(c);
		Chunkload source = existing(getString(c, "source"));
		if (target.name().equalsIgnoreCase(source.name())) {
			throw error("Choose two different chunkloads.");
		}
		if (!target.owner().equals(source.owner()) || target.dimension() != source.dimension()) {
			throw error("Both chunkloads must have the same owner and dimension.");
		}
		if (target.paused() != source.paused()) {
			throw error("Pause or resume both chunkloads before merging.");
		}
		if (target.chest().isPresent() && source.chest().isPresent() && !target.chest().equals(source.chest())) {
			throw error("Only one chest is allowed. Use /chunkload chest <name> remove on one entry before merging.");
		}
		if (target.fakePlayer().isPresent() && source.fakePlayer().isPresent() && !target.fakePlayer().equals(source.fakePlayer())) {
			throw error("Clear one fake player before merging.");
		}
		var chunks = new LinkedHashSet<>(target.chunks());
		chunks.addAll(source.chunks());
		if (chunks.size() > MAX_CHUNKS_PER_CHUNKLOAD) {
			throw error("One chunkload can cover at most " + MAX_CHUNKS_PER_CHUNKLOAD + " chunks.");
		}
		Chunkload merged = new Chunkload(target.name(), target.owner(), target.ownerName(), target.dimension(),
			List.copyOf(chunks), target.paused(), target.fakePlayer().or(source::fakePlayer), target.chest().or(source::chest));
		ChunkloadManager.get().merge(merged, source);
		return done(c, merged, "Merged " + source.name() + " into " + target.name() + ". " + area(merged) + ".");
	}

	private static int remove(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		ChunkloadManager.get().remove(chunkload);
		return done(c, chunkload, "Removed chunkload \"" + chunkload.name() + "\".");
	}

	/** Asks first, with the list of what would go, since this can't be undone. */
	private static int removeAll(CommandSourceStack source, Owner owner, boolean confirmed) throws CommandSyntaxException {
		ChunkloadManager manager = ChunkloadManager.get();
		List<Chunkload> chunkloads = List.copyOf(manager.ownedBy(owner.id()));
		boolean own = owner.id().equals(ownerId(source));
		String whose = own ? "You have" : owner.name() + " has";
		if (chunkloads.isEmpty()) {
			throw error(whose + " no chunkloads.");
		}
		String names = chunkloads.stream().map(Chunkload::name).collect(Collectors.joining(", "));
		if (!confirmed) {
			String command = "chunkload removeall " + (own ? "" : StringArgumentType.escapeIfRequired(owner.name()) + " ") + "confirm";
			source.sendSuccess(() -> Component.literal("Remove all " + chunkloads.size() + (chunkloads.size() == 1 ? " chunkload" : " chunkloads")
					+ (own ? " of yours" : " of " + owner.name()) + " (" + names + ")? This can't be undone. ")
				.append(ModCommands.button("Confirm", command, true, ChatFormatting.RED, "Remove them all")), false);
			return 0;
		}
		manager.removeAll(chunkloads);
		source.sendSuccess(() -> Component.literal("Removed " + chunkloads.size() + (chunkloads.size() == 1 ? " chunkload" : " chunkloads")
			+ (own ? "" : " of " + owner.name()) + ": " + names + "."), !own);
		if (!own) {
			tellOwner(source, owner.id(), owner.name(), "Removed all your chunkloads: " + names + ".");
		}
		return chunkloads.size();
	}

	private static int rename(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		String newName = getString(c, "new_name");
		if (!newName.equalsIgnoreCase(chunkload.name())) {
			checkNewName(newName);
		}
		ChunkloadManager.get().rename(chunkload, newName);
		return done(c, chunkload, "Renamed chunkload \"" + chunkload.name() + "\" to \"" + newName + "\".");
	}

	private static int setPaused(CommandContext<CommandSourceStack> c, boolean paused) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		if (chunkload.paused() == paused) {
			throw error("\"" + chunkload.name() + "\" is " + (paused ? "already" : "not") + " paused.");
		}
		Chunkload changed = chunkload.withPaused(paused);
		ChunkloadManager.get().put(changed);
		return done(c, chunkload, (paused ? "Paused" : "Resumed") + " \"" + chunkload.name() + "\". Status: " + status(changed).text + ".");
	}

	private static int setFakePlayer(CommandContext<CommandSourceStack> c, Vec3 position) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		if (!Config.FAKE_PLAYERS.get()) {
			throw error("Fake players are turned off on this server.");
		}
		checkSameDimension(c.getSource(), chunkload);
		if (chunkload.chunks().stream().noneMatch(chunk -> horizontalDistance(chunk, position) < SPAWN_DISTANCE)) {
			throw error("The fake player must be within " + SPAWN_DISTANCE + " blocks of the chunkload, or nothing would spawn there.");
		}
		ChunkloadManager.get().put(chunkload.withFakePlayer(Optional.of(position)));
		return done(c, chunkload, "Mobs at \"" + chunkload.name() + "\" now act as if a player stands at " + format(position)
			+ ". As usual, they only spawn more than 24 blocks away from there.");
	}

	private static int clearFakePlayer(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		if (chunkload.fakePlayer().isEmpty()) {
			throw error("\"" + chunkload.name() + "\" has no fake player.");
		}
		ChunkloadManager.get().put(chunkload.withFakePlayer(Optional.empty()));
		return done(c, chunkload, "Removed the fake player from \"" + chunkload.name() + "\".");
	}

	private static int setChest(CommandContext<CommandSourceStack> c, BlockPos pos) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		checkSameDimension(c.getSource(), chunkload);
		if (!chunkload.chunks().contains(ChunkPos.containing(pos))) {
			throw error("The chest must be inside the chunks of \"" + chunkload.name() + "\".");
		}
		ChestState state = ChestState.look(c.getSource().getLevel(), pos)
			.orElseThrow(() -> error("The chest is not loaded right now. Go near it and try again."));
		if (state == ChestState.MISSING) {
			throw error("There is no chest or other container at " + format(pos) + ".");
		}
		ChunkloadManager.get().put(chunkload.withChest(Optional.of(new Chunkload.Chest(pos, state))));
		String action = chunkload.chest().filter(previous -> !previous.pos().equals(pos))
			.map(previous -> "Replaced the chest at " + format(previous.pos()) + " with the one at " + format(pos))
			.orElse("Set the chest at " + format(pos));
		return done(c, chunkload, action + " for " + chunkload.name() + ". Only one chest is allowed per chunkload. "
			+ (state == ChestState.FULL ? "It is full." : "It has space."));
	}

	private static int removeChest(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload chunkload = managed(c);
		if (chunkload.chest().isEmpty()) {
			throw error("\"" + chunkload.name() + "\" does not need a chest.");
		}
		ChunkloadManager.get().put(chunkload.withChest(Optional.empty()));
		return done(c, chunkload, "\"" + chunkload.name() + "\" no longer needs a chest.");
	}

	/** Other admins, the server log and the owner are told when somebody changes a chunkload that isn't theirs. */
	private static int done(CommandContext<CommandSourceStack> c, Chunkload chunkload, String message) {
		boolean own = chunkload.owner().equals(ownerId(c.getSource()));
		String suffix = own ? "" : " (owner: " + chunkload.ownerName() + ")";
		c.getSource().sendSuccess(() -> Component.literal(message + suffix), !own);
		if (!own) {
			tellOwner(c.getSource(), chunkload.owner(), chunkload.ownerName(), message);
		}
		return 1;
	}

	/** Writes the admin action to the admin log and, unless notify-owners is off, tells the owner now or at their next join. */
	private static void tellOwner(CommandSourceStack source, UUID owner, String ownerName, String message) {
		AdminLog.log(source, "chunkload of " + ownerName + ": " + message);
		if (Config.NOTIFY_OWNERS.get() && !owner.equals(Util.NIL_UUID)) {
			PlayerData.tell(source.getServer(), owner, ownerName, "[Chunkload] " + source.getTextName() + ": " + message);
		}
	}

	/** Shows or changes the player's own limit, which replaces max-chunks-player for them. */
	private static int limit(CommandSourceStack source, Owner owner, Optional<Integer> newLimit, boolean change) {
		ChunkloadManager manager = ChunkloadManager.get();
		if (change) {
			PlayerData.get(source.getServer()).setChunkLimit(owner.id(), owner.name(), newLimit);
		}
		int limit = manager.playerLimit(owner.id());
		int used = manager.chunkCount(owner.id());
		boolean custom = PlayerData.get(source.getServer()).chunkLimit(owner.id()).isPresent();
		String text = owner.name() + "'s chunk limit " + (change ? "is now " : "is ") + limit
			+ (custom ? "" : " (the default, max-chunks-player)") + ". They use " + used + "."
			+ (used > limit ? " Their chunkloads stay, but they can't add more." : "");
		source.sendSuccess(() -> Component.literal(text), change);
		if (change) {
			tellOwner(source, owner.id(), owner.name(), "Your chunk limit is now " + limit + (custom ? "." : ", the server default."));
		}
		return limit;
	}

	// Showing chunkloads

	private static int help(CommandContext<CommandSourceStack> c) {
		MutableComponent message = title("Chunkload commands");
		helpLine(message, "add [name] [from] [to]", "Keep the chunk you are in loaded, or all chunks between two x z positions");
		helpLine(message, "list", "Your chunkloads and their owners");
		helpLine(message, isAdmin(c.getSource()) ? "usage [player|server]" : canSeeAll(c.getSource()) ? "usage [server]" : "usage", "Show chunk usage and limit");
		helpLine(message, "merge <target> <source>", "Move all source chunks into the target and remove the source");
		if (canSeeAll(c.getSource())) {
			helpLine(message, "list server|<player>", "Everyone's chunkloads, or one player's");
		}
		helpLine(message, "info <name>", "Details and buttons");
		helpLine(message, "rename <name> <new name>", "Names with spaces need \"quotes\"");
		helpLine(message, "pause|resume|remove <name>", "Stop, continue or delete");
		helpLine(message, isAdmin(c.getSource()) ? "removeall [player]" : "removeall", "Delete all chunkloads of a player, after confirming");
		helpLine(message, "fakeplayer <name> set [x y z]", "Let mobs in this chunkload spawn and move as if a player stood there, or where you are now");
		helpLine(message, "chest <name> set [x y z]", "One chest per chunkload. Replaces the previous chest");
		helpLine(message, "chest <name> remove", "Remove the chest condition without breaking the chest");
		if (isAdmin(c.getSource())) {
			helpLine(message, "add <name> [from] [to] for <player>", "Add a chunkload that belongs to someone else");
			helpLine(message, "limit <player> [chunks|reset]", "Show or set one player's chunk limit");
			message.append("\n").append(Component.literal("Settings: /" + ConfigCommand.NAME + " " + Config.Section.CHUNKLOAD.key).withStyle(ChatFormatting.GRAY));
		}
		c.getSource().sendSuccess(() -> message, false);
		return 1;
	}

	private static void helpLine(MutableComponent message, String usage, String description) {
		ModCommands.helpLine(message, "chunkload " + usage, description);
	}

	private static int usage(CommandSourceStack source, Owner owner) {
		ChunkloadManager manager = ChunkloadManager.get();
		int used = manager.chunkCount(owner.id());
		int count = manager.ownedBy(owner.id()).size();
		source.sendSuccess(() -> Component.literal(owner.name() + " uses " + used + "/" + manager.playerLimit(owner.id())
			+ " chunks across " + count + (count == 1 ? " chunkload." : " chunkloads.")), false);
		return used;
	}

	/** Totals for the server, then each owner with the most chunks first. Click a name for their list. */
	private static int serverUsage(CommandSourceStack source) {
		ChunkloadManager manager = ChunkloadManager.get();
		Map<UUID, List<Chunkload>> byOwner = manager.all().stream()
			.collect(Collectors.groupingBy(Chunkload::owner, java.util.LinkedHashMap::new, Collectors.toList()));
		int used = manager.serverChunkCount();
		MutableComponent message = title("Server usage: " + used + "/" + Config.MAX_CHUNKS_SERVER.get() + " chunks");
		message.append(Component.literal("\n" + manager.all().size() + " chunkloads of " + byOwner.size()
			+ (byOwner.size() == 1 ? " player, " : " players, ") + manager.loadedChunkCount() + " chunks loaded now").withStyle(ChatFormatting.GRAY));
		byOwner.entrySet().stream()
			.sorted(java.util.Comparator.comparingInt((Map.Entry<UUID, List<Chunkload>> e) -> manager.chunkCount(e.getKey())).reversed())
			.forEach(entry -> {
				String name = entry.getValue().getFirst().ownerName();
				int chunks = manager.chunkCount(entry.getKey());
				int limit = manager.playerLimit(entry.getKey());
				long paused = entry.getValue().stream().filter(load -> !load.isActive()).count();
				FarmLoad load = FarmLoad.measure(source.getServer(), entry.getValue());
				message.append("\n").append(Component.literal(name).withStyle(style -> style
						.withColor(ChatFormatting.AQUA)
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click for their chunkloads")))
						.withClickEvent(new ClickEvent.RunCommand("chunkload list " + StringArgumentType.escapeIfRequired(name)))))
					.append(Component.literal(": " + chunks + "/" + limit + " chunks, " + entry.getValue().size()
						+ (entry.getValue().size() == 1 ? " chunkload" : " chunkloads") + (paused == 0 ? "" : ", " + paused + " not running"))
						.withStyle(chunks > limit ? ChatFormatting.YELLOW : ChatFormatting.GRAY))
					.append(Component.literal(" | " + (load.loadedChunks() == 0 ? "not loaded" : load.mobs() + " mobs, " + load.items() + " items, "
							+ load.blockEntities() + " block entities, " + load.redstoneTotal() + " redstone"))
						.withStyle(style -> style.withColor(ChatFormatting.DARK_GRAY)
							.withHoverEvent(new HoverEvent.ShowText(Component.literal("Redstone: " + load.redstoneByType())))));
			});
		source.sendSuccess(() -> message, false);
		return used;
	}

	private static int listPlayer(CommandSourceStack source, Owner owner) {
		ChunkloadManager manager = ChunkloadManager.get();
		return list(source, owner.name() + "'s chunkloads", manager.ownedBy(owner.id()), manager.chunkCount(owner.id()), manager.playerLimit(owner.id()));
	}

	private static int listOwn(CommandContext<CommandSourceStack> c) {
		UUID owner = ownerId(c.getSource());
		ChunkloadManager manager = ChunkloadManager.get();
		return list(c.getSource(), "Your chunkloads", manager.ownedBy(owner), manager.chunkCount(owner), manager.playerLimit(owner));
	}

	private static int listServer(CommandContext<CommandSourceStack> c) {
		ChunkloadManager manager = ChunkloadManager.get();
		return list(c.getSource(), "All chunkloads", manager.all(), manager.serverChunkCount(), Config.MAX_CHUNKS_SERVER.get());
	}

	private static int list(CommandSourceStack source, String title, Collection<Chunkload> chunkloads, int used, int limit) {
		MutableComponent message = title(title + " (" + used + "/" + limit + " chunks)");
		if (chunkloads.isEmpty()) {
			message.append("\nNone yet.");
		}
		for (Chunkload chunkload : chunkloads) {
			Status status = status(chunkload);
			message.append("\n").append(Component.literal("■ ").withStyle(status.color)).append(nameLink(chunkload))
				.append(Component.literal(" by " + chunkload.ownerName() + ": " + area(chunkload) + ", " + status.text)
					.withStyle(ChatFormatting.GRAY));
		}
		source.sendSuccess(() -> message, false);
		return chunkloads.size();
	}

	private static int info(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		CommandSourceStack source = c.getSource();
		Chunkload chunkload = existing(c);
		if (!canSee(source, chunkload)) {
			throw error("\"" + chunkload.name() + "\" belongs to someone else.");
		}

		Status status = status(chunkload);
		MutableComponent message = title(chunkload.name());
		infoLine(message, "Owner", Component.literal(chunkload.ownerName()));
		infoLine(message, "Area", Component.literal(area(chunkload)));
		infoLine(message, "Status", Component.literal(status.text).withStyle(status.color));
		Map<Chunkload, Integer> overlaps = ChunkloadManager.get().overlapping(chunkload.dimension(), chunkload.chunks(), chunkload);
		if (!overlaps.isEmpty()) {
			MutableComponent shared = Component.empty();
			int i = 0;
			for (Map.Entry<Chunkload, Integer> overlap : overlaps.entrySet()) {
				shared.append(i++ == 0 ? "" : ", ")
					.append(canSee(source, overlap.getKey()) ? nameLink(overlap.getKey()) : Component.literal("another player's"))
					.append(" (" + overlap.getValue() + ")");
			}
			infoLine(message, "Overlaps", shared);
		}
		FarmLoad load = FarmLoad.measure(source.getServer(), List.of(chunkload));
		infoLine(message, "Load", Component.literal(load.describe()));
		if (load.loadedChunks() > 0) {
			infoLine(message, "Redstone", Component.literal(load.redstoneByType()));
		}
		infoLine(message, "Fake player", Component.literal(chunkload.fakePlayer()
			.map(position -> format(position) + (Config.FAKE_PLAYERS.get() ? "" : " (turned off on this server)")).orElse("none")));
		infoLine(message, "Chest", Component.literal(chunkload.chest().map(chest -> format(chest.pos()) + switch (chest.state()) {
			case HAS_SPACE -> ", has space";
			case FULL -> ", full when last seen";
			case MISSING -> ", gone when last seen";
		}).orElse("not needed")));

		if (canManage(source, chunkload)) {
			String name = StringArgumentType.escapeIfRequired(chunkload.name());
			message.append("\n")
				.append(chunkload.paused() ? button("Resume", "resume " + name, true) : button("Pause", "pause " + name, true)).append(" ")
				.append(button("Rename", "rename " + name + " ", false)).append(" ")
				.append(button("Remove", "remove " + name, false));
		}
		source.sendSuccess(() -> message, false);
		return 1;
	}

	private static void infoLine(MutableComponent message, String label, Component value) {
		message.append("\n").append(Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)).append(value);
	}

	// Arguments

	private interface Filter {
		boolean test(CommandSourceStack source, Chunkload chunkload);
	}

	private static RequiredArgumentBuilder<CommandSourceStack, String> managedName() {
		return name(ChunkloadCommand::canManage);
	}

	private static RequiredArgumentBuilder<CommandSourceStack, String> name(Filter filter) {
		return argument("name", string()).suggests((c, builder) -> suggestNames(c.getSource(), builder, filter));
	}

	private static CompletableFuture<Suggestions> suggestNames(CommandSourceStack source, SuggestionsBuilder builder, Filter filter) {
		String typed = builder.getRemainingLowerCase().replace("\"", "");
		for (Chunkload chunkload : ChunkloadManager.get().all()) {
			if (chunkload.name().toLowerCase(Locale.ROOT).startsWith(typed) && filter.test(source, chunkload)) {
				builder.suggest(StringArgumentType.escapeIfRequired(chunkload.name()));
			}
		}
		return builder.buildFuture();
	}

	private static Chunkload existing(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		return existing(getString(c, "name"));
	}

	private static Chunkload existing(String name) throws CommandSyntaxException {
		Chunkload chunkload = ChunkloadManager.get().find(name);
		if (chunkload == null) {
			throw error("There is no chunkload called \"" + name + "\".");
		}
		return chunkload;
	}

	private static Chunkload managed(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Chunkload chunkload = existing(c);
		if (!canManage(c.getSource(), chunkload)) {
			throw error("\"" + chunkload.name() + "\" belongs to someone else. Only admins can change it.");
		}
		return chunkload;
	}

	private static void checkNewName(String name) throws CommandSyntaxException {
		if (name.isBlank() || !name.equals(name.strip()) || name.length() > MAX_NAME_LENGTH || !name.equals(StringUtil.filterText(name))) {
			throw error("A name needs 1 to " + MAX_NAME_LENGTH + " normal characters, without spaces at the start or end.");
		}
		if (ChunkloadManager.get().find(name) != null) {
			throw error("There already is a chunkload called \"" + name + "\".");
		}
	}

	private static String unusedName(CommandSourceStack source) {
		int number = 1;
		while (ChunkloadManager.get().find(ownerName(source) + "-" + number) != null) {
			number++;
		}
		return ownerName(source) + "-" + number;
	}

	private static void checkSameDimension(CommandSourceStack source, Chunkload chunkload) throws CommandSyntaxException {
		if (source.getLevel().dimension() != chunkload.dimension()) {
			throw error("\"" + chunkload.name() + "\" is in " + dimensionName(chunkload) + ". Go there first.");
		}
	}

	private static ColumnPos here(CommandContext<CommandSourceStack> c) {
		BlockPos pos = BlockPos.containing(c.getSource().getPosition());
		return new ColumnPos(pos.getX(), pos.getZ());
	}

	private static ColumnPos column(CommandContext<CommandSourceStack> c, String argument) {
		return ColumnPosArgument.getColumnPos(c, argument);
	}

	private static BlockPos blockLookedAt(CommandSourceStack source) throws CommandSyntaxException {
		if (source.getPlayerOrException().pick(REACH, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
			return hit.getBlockPos();
		}
		throw error("Look at the chest, or add its position to the command.");
	}

	// Formatting

	private record Status(String text, ChatFormatting color) {
	}

	private static Status status(Chunkload chunkload) {
		Status status;
		if (chunkload.paused()) {
			status = new Status("paused", ChatFormatting.YELLOW);
		} else {
			status = switch (chunkload.chest().map(Chunkload.Chest::state).orElse(ChestState.HAS_SPACE)) {
				case HAS_SPACE -> new Status("loaded", ChatFormatting.GREEN);
				case FULL -> new Status("stopped, chest is full", ChatFormatting.RED);
				case MISSING -> new Status("stopped, chest is gone", ChatFormatting.RED);
			};
		}
		int kept = chunkload.isActive() ? 0 : ChunkloadManager.get().chunksKeptByOthers(chunkload);
		return kept == 0 ? status : new Status(status.text + ", but " + kept + (kept == 1 ? " shared chunk stays" : " shared chunks stay")
			+ " loaded by another chunkload", status.color);
	}

	private static MutableComponent title(String text) {
		return ModCommands.title(text);
	}

	private static MutableComponent nameLink(Chunkload chunkload) {
		return Component.literal(chunkload.name()).withStyle(style -> style
			.withColor(ChatFormatting.AQUA)
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click for details")))
			.withClickEvent(new ClickEvent.RunCommand("chunkload info " + StringArgumentType.escapeIfRequired(chunkload.name()))));
	}

	private static Component button(String label, String arguments, boolean runNow) {
		return ModCommands.button(label, "chunkload " + arguments, runNow);
	}

	private static String area(Chunkload chunkload) {
		var x = chunkload.chunks().stream().mapToInt(ChunkPos::x).summaryStatistics();
		var z = chunkload.chunks().stream().mapToInt(ChunkPos::z).summaryStatistics();
		ChunkPos min = new ChunkPos(x.getMin(), z.getMin());
		ChunkPos max = new ChunkPos(x.getMax(), z.getMax());
		int count = chunkload.chunks().size();
		boolean gaps = (max.x() - min.x() + 1L) * (max.z() - min.z() + 1L) != count;
		String coordinates = gaps
			? chunkload.chunks().stream().map(pos -> "(" + pos.x() + ", " + pos.z() + ")").collect(Collectors.joining(", "))
			: "x " + min.x() + " to " + max.x() + ", z " + min.z() + " to " + max.z();
		return count + (count == 1 ? " chunk" : " chunks") + " in " + dimensionName(chunkload)
			+ ", chunks: " + coordinates + (gaps ? ", block bounds (with gaps): " : ", blocks: ")
			+ "x " + min.getMinBlockX() + " to " + max.getMaxBlockX()
			+ ", z " + min.getMinBlockZ() + " to " + max.getMaxBlockZ();
	}

	private static String dimensionName(Chunkload chunkload) {
		Identifier id = chunkload.dimension().identifier();
		return id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString();
	}

	private static String format(Vec3 position) {
		return List.of(position.x, position.y, position.z).stream().map(d -> String.format(Locale.ROOT, "%.1f", d)).collect(Collectors.joining(" "));
	}

	private static String format(BlockPos pos) {
		return pos.getX() + " " + pos.getY() + " " + pos.getZ();
	}

	/** Distance as natural spawning measures it: to the middle of the chunk, ignoring height. */
	private static double horizontalDistance(ChunkPos chunk, Vec3 position) {
		return Mth.length(chunk.getMiddleBlockX() - position.x, chunk.getMiddleBlockZ() - position.z);
	}

	private static CommandSyntaxException error(String message) {
		return ModCommands.error(message);
	}
}
