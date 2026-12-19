package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;

/**
 * Vanished players seem to be offline: others don't see them in the world, the tab list, {@code /list}, name suggestions or
 * the server list, and are told they left. {@code /vanish} keeps you vanished through death and leaving, until you use it
 * again; {@link ViewPlayer} does it while viewing. The mixins named {@code Vanish*} ask here.
 * Server thread only, except for {@link #names}.
 */
public final class Vanish {
	private static final int REMINDER_TICKS = 40;

	/** Vanished with the command. In the player file, so nobody shows up by rejoining. */
	private static final AttachmentType<Boolean> BY_COMMAND = AttachmentRegistry.create(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "vanished"), builder -> builder.persistent(Codec.BOOL).copyOnDeath());

	/** Everyone online who is vanished now, for either reason, with their names. The query protocol reads it on its own thread. */
	private static final Map<UUID, String> VANISHED = new ConcurrentHashMap<>();

	private Vanish() {
	}

	/** Registers the saved data before any player file is read. */
	static void init() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("vanish").requires(source -> ModCommands.allows(source, Config.VANISH_COMMAND))
			.executes(c -> {
				ServerPlayer player = c.getSource().getPlayerOrException();
				return set(player, !player.hasAttached(BY_COMMAND));
			})
			.then(literal("on").executes(c -> set(c.getSource().getPlayerOrException(), true)))
			.then(literal("off").executes(c -> set(c.getSource().getPlayerOrException(), false)))
			.then(literal("list").executes(c -> {
				List<String> names = names();
				MutableComponent message = ModCommands.title(names.isEmpty() ? "Nobody is vanished." : "Vanished: ")
					.append(Component.literal(String.join(", ", names)).withStyle(ChatFormatting.GRAY));
				c.getSource().sendSuccess(() -> message, false);
				return names.size();
			})));
	}

	private static int set(ServerPlayer player, boolean vanish) throws CommandSyntaxException {
		if (vanish == player.hasAttached(BY_COMMAND)) {
			throw ModCommands.error(vanish ? "You are already vanished." : "You aren't vanished.");
		}
		if (vanish && Duel.isDueling(player.getUUID())) {
			throw ModCommands.error("You can't vanish in a duel.");
		}
		if (vanish) {
			player.setAttached(BY_COMMAND, true);
		} else {
			player.removeAttached(BY_COMMAND);
		}
		update(player);
		AdminLog.log(player.getGameProfile().name(), vanish ? "vanished" : "is no longer vanished");
		player.sendSystemMessage(vanish
			? Component.literal("You are vanished. To everyone else you seem offline. ").withStyle(ChatFormatting.GRAY)
				.append(ModCommands.button("Appear", "vanish off", true))
			: Component.literal(isVanished(player) ? "You will be visible once you stop viewing." : "Everyone can see you again.").withStyle(ChatFormatting.GRAY));
		return 1;
	}

	public static boolean isVanished(UUID player) {
		return VANISHED.containsKey(player);
	}

	public static boolean isVanished(Entity entity) {
		return !VANISHED.isEmpty() && entity instanceof ServerPlayer && isVanished(entity.getUUID());
	}

	public static List<String> names() {
		return List.copyOf(VANISHED.values());
	}

	public static List<ServerPlayer> visible(List<ServerPlayer> players) {
		return VANISHED.isEmpty() ? players : players.stream().filter(player -> !isVanished(player.getUUID())).toList();
	}

	/** What a command finds. Only players who can't vanish themselves are kept from finding others, not the server or data packs. */
	public static <T extends Entity> List<T> visibleTo(CommandSourceStack source, List<T> found) {
		ServerPlayer player = source.getPlayer();
		if (player == null || found.stream().noneMatch(entity -> entity != player && isVanished(entity))
			|| ModCommands.allows(source, Config.VANISH_COMMAND) || ModCommands.allows(source, Config.VIEWPLAYER_COMMAND)) {
			return found;
		}
		return found.stream().filter(entity -> entity == player || !isVanished(entity)).toList();
	}

	/** Others can't see what they would hit. Only /kill and the void still work. */
	public static boolean isImmuneTo(ServerPlayer player, DamageSource source) {
		return isVanished(player) && Config.VANISH_IMMUNE.get() && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY);
	}

	/** Items, arrows and experience that disappear would give them away. */
	public static boolean leavesItems(Entity entity) {
		return isVanished(entity) && !Config.VANISH_PICK_UP_ITEMS.get();
	}

	/** Makes the player vanish or appear for everyone else, if that changed. */
	static void update(ServerPlayer player) {
		boolean vanish = player.hasAttached(BY_COMMAND) || ViewPlayer.isViewing(player.getUUID());
		if (vanish == isVanished(player)) {
			return;
		}
		ServerLevel level = player.level();
		if (vanish) {
			VANISHED.put(player.getUUID(), player.getGameProfile().name());
			level.getChunkSource().move(player); // Takes them out of the others' world
			level.getWaypointManager().untrackWaypoint(player);
			sendToOthers(player, "multiplayer.player.left", new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
		} else {
			VANISHED.remove(player.getUUID());
			// First, since clients ignore a player in the world they don't know.
			sendToOthers(player, "multiplayer.player.joined", ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
			level.getChunkSource().move(player);
			if (player.isTransmittingWaypoint()) {
				level.getWaypointManager().trackWaypoint(player);
			}
		}
		player.blocksBuilding = !vanish;
		level.updateSleepingPlayerList();
		level.getServer().invalidateStatus();
	}

	private static void sendToOthers(ServerPlayer player, String message, Packet<?> info) {
		Packet<?> chat = new ClientboundSystemChatPacket(
			Component.translatable(message, player.getDisplayName()).withStyle(ChatFormatting.YELLOW), false);
		for (ServerPlayer other : player.level().getServer().getPlayerList().getPlayers()) {
			if (other != player) {
				if (Config.VANISH_FAKE_MESSAGES.get()) {
					other.connection.send(chat);
				}
				other.connection.send(info);
			}
		}
	}

	/** News about vanished players alone, like a new game mode, only goes to themselves. True if this was such news. */
	public static boolean keepSecret(PlayerList players, Packet<?> packet) {
		if (VANISHED.isEmpty() || !(packet instanceof ClientboundPlayerInfoUpdatePacket info) || info.entries().isEmpty()
			|| !info.entries().stream().allMatch(entry -> isVanished(entry.profileId()))) {
			return false;
		}
		info.entries().forEach(entry -> {
			ServerPlayer player = players.getPlayer(entry.profileId());
			if (player != null) {
				player.connection.send(packet);
			}
		});
		return true;
	}

	/** Before anyone is told that they join. */
	public static void joining(ServerPlayer player) {
		if (player.hasAttached(BY_COMMAND)) {
			if (ModCommands.allows(player.createCommandSourceStack(), Config.VANISH_COMMAND)) {
				VANISHED.put(player.getUUID(), player.getGameProfile().name());
			} else {
				player.removeAttached(BY_COMMAND);
			}
		}
	}

	static void join(ServerPlayer player) {
		if (isVanished(player)) {
			player.sendSystemMessage(Component.literal("You are still vanished. Nobody was told that you joined. ").withStyle(ChatFormatting.GRAY)
				.append(ModCommands.button("Appear", "vanish off", true)));
		}
	}

	static void tick(MinecraftServer server) {
		for (UUID id : VANISHED.keySet()) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null) {
				continue;
			}
			player.blocksBuilding = false; // Respawning makes a new player object
			if (server.getTickCount() % REMINDER_TICKS != 0 || !player.hasAttached(BY_COMMAND)) {
				continue;
			}
			if (!ModCommands.allows(player.createCommandSourceStack(), Config.VANISH_COMMAND)) {
				player.removeAttached(BY_COMMAND);
				update(player);
				player.sendSystemMessage(Component.literal("You can't use /vanish any more, so you are visible again.").withStyle(ChatFormatting.YELLOW));
			} else if (Config.VANISH_REMINDER.get()) {
				player.sendOverlayMessage(Component.literal("You are vanished").withStyle(ChatFormatting.GRAY));
			}
		}
	}

	static void leave(ServerPlayer player) {
		VANISHED.remove(player.getUUID());
	}

	static void clear() {
		VANISHED.clear();
	}
}
