package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.scores.PlayerTeam;
import org.jspecify.annotations.Nullable;

/**
 * Marks players AFK after the configured time without activity, as vanilla counts it for its idle kick: moving (any
 * key), chatting, commands, using or hitting things, and inventory clicks. Only turning the camera doesn't count. AFK players get a dark gray [AFK] after
 * their name in the tab list. {@code /afk} marks yourself until your next action. Server thread only.
 */
public final class Afk {
	private static final ChatFormatting COLOR = ChatFormatting.DARK_GRAY;
	private static final int CHECK_TICKS = 20;
	/** When each AFK player went AFK. Anything they do after that brings them back. */
	private static final Map<UUID, Long> SINCE = new HashMap<>();
	private static int ticks;

	private Afk() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("afk").requires(source -> ModCommands.allows(source, Config.AFK_COMMAND))
			.executes(c -> {
				ServerPlayer player = c.getSource().getPlayerOrException();
				if (!Config.AFK.get()) {
					throw ModCommands.error("AFK is turned off on this server.");
				}
				if (!isAfk(player)) {
					set(player, true);
				}
				return 1;
			}));
	}

	public static boolean isAfk(ServerPlayer player) {
		return SINCE.containsKey(player.getUUID());
	}

	/** The tab list name of an AFK player: the name as their team shows it, then [AFK]. Null for everyone else. */
	public static @Nullable Component tabListName(ServerPlayer player) {
		if (!isAfk(player)) {
			return null;
		}
		return PlayerTeam.formatNameForTeam(player.getTeam(), Component.literal(player.getGameProfile().name()))
			.append(Component.literal(" [AFK]").withStyle(COLOR));
	}

	static void tick(MinecraftServer server) {
		if (++ticks < CHECK_TICKS) {
			return;
		}
		ticks = 0;
		long now = Util.getMillis();
		for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
			long idle = now - player.getLastActionTime();
			Long since = SINCE.get(player.getUUID());
			if (since != null && (player.getLastActionTime() > since || !Config.AFK.get())) {
				set(player, false);
			} else if (since == null && Config.AFK.get() && idle >= Config.AFK_MINUTES.get() * 60_000L) {
				set(player, true);
			}
			int kickMinutes = Config.AFK_KICK_MINUTES.get();
			if (kickMinutes > 0 && idle >= kickMinutes * 60_000L
				&& (Config.AFK_KICK_ADMINS.get() || !ModCommands.isAdmin(player.createCommandSourceStack()))) {
				player.connection.disconnect(Component.literal("You were AFK for " + kickMinutes + (kickMinutes == 1 ? " minute." : " minutes.")));
			}
		}
	}

	static void set(ServerPlayer player, boolean afk) {
		if (afk) {
			SINCE.put(player.getUUID(), Util.getMillis());
		} else {
			SINCE.remove(player.getUUID());
		}
		refreshTabName(player);
		MutableComponent message = Component.literal(player.getGameProfile().name() + (afk ? " is now AFK." : " is no longer AFK.")).withStyle(COLOR);
		if (Config.AFK_ANNOUNCE.get()) {
			player.level().getServer().getPlayerList().broadcastSystemMessage(message, false);
		} else {
			player.sendSystemMessage(Component.literal(afk ? "You are now AFK." : "You are no longer AFK.").withStyle(COLOR));
		}
	}

	/** Sends the tab list name again, for AFK changes and new team colors. */
	public static void refreshTabName(ServerPlayer player) {
		player.level().getServer().getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(
			EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), List.of(player)));
	}

	static void leave(ServerPlayer player) {
		SINCE.remove(player.getUUID());
	}

	static void clear() {
		SINCE.clear();
	}
}
