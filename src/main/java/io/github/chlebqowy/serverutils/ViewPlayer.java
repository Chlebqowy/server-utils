package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * {@code /viewplayer on <player>} hides you, makes you a spectator and shows what they see, through deaths, teleports and
 * dimensions. {@code off} puts you back where you were, in your old game mode. The way back is saved in your own player
 * file, so it can't get out of step with your position: whoever leaves while viewing is put back when they join.
 * Server thread only.
 */
public final class ViewPlayer {
	private static final double MAX_DISTANCE = 32;

	/** Where to put a viewer back. */
	private record Way(ResourceKey<Level> dimension, Vec3 position, float yRot, float xRot, GameType mode, boolean flying) {
		static final Codec<Way> CODEC = RecordCodecBuilder.create(i -> i.group(
			Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Way::dimension),
			Vec3.CODEC.fieldOf("position").forGetter(Way::position),
			Codec.FLOAT.fieldOf("y_rot").forGetter(Way::yRot),
			Codec.FLOAT.fieldOf("x_rot").forGetter(Way::xRot),
			GameType.CODEC.fieldOf("mode").forGetter(Way::mode),
			Codec.BOOL.fieldOf("flying").forGetter(Way::flying)
		).apply(i, Way::new));
	}

	private static final AttachmentType<Way> WAY_BACK = AttachmentRegistry.create(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "viewplayer_way_back"), builder -> builder.persistent(Way.CODEC).copyOnDeath());

	private static final class Session {
		private final UUID target;
		private final String targetName;
		/** False once the viewer left the camera by sneaking, to look around on their own. */
		private boolean following = true;
		/** The player object the camera was put on. Dying or changing dimension clears it. */
		private @Nullable ServerPlayer attached;
		/** The client got the target anew and forgot the camera. */
		private boolean resend;

		private Session(ServerPlayer target) {
			this.target = target.getUUID();
			this.targetName = target.getGameProfile().name();
		}
	}

	private static final Map<UUID, Session> VIEWERS = new HashMap<>();

	private ViewPlayer() {
	}

	/** Registers the saved data before any player file is read. */
	static void init() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("viewplayer").requires(source -> ModCommands.allows(source, Config.VIEWPLAYER_COMMAND))
			.executes(c -> {
				MutableComponent help = ModCommands.title("View player");
				ModCommands.helpLine(help, "viewplayer on <player>", "Hide, and see what they see");
				ModCommands.helpLine(help, "viewplayer off", "Back to where you were");
				c.getSource().sendSuccess(() -> help, false);
				return 1;
			})
			.then(literal("on").then(argument("player", EntityArgument.player())
				.executes(c -> start(c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player")))))
			.then(literal("off").executes(c -> {
				ServerPlayer viewer = c.getSource().getPlayerOrException();
				if (!isViewing(viewer.getUUID())) {
					throw ModCommands.error("You aren't viewing anyone.");
				}
				stop(viewer, "You are back.");
				return 1;
			})));
	}

	/** Viewers are left out of the tab list, and other spectators can't see them either. */
	public static boolean isViewing(UUID player) {
		return VIEWERS.containsKey(player);
	}

	/** Viewing, or on the way back. */
	public static boolean isAway(ServerPlayer player) {
		return player.hasAttached(WAY_BACK);
	}

	private static int start(ServerPlayer viewer, ServerPlayer target) throws CommandSyntaxException {
		if (viewer == target) {
			throw ModCommands.error("You can't view yourself.");
		}
		// Two viewers following each other would go nowhere.
		if (isViewing(target.getUUID())) {
			throw ModCommands.error(target.getGameProfile().name() + " can't be viewed right now.");
		}
		if (viewer.isDeadOrDying()) {
			throw ModCommands.error("Respawn first.");
		}
		viewer.setCamera(viewer);
		if (!isViewing(viewer.getUUID())) {
			viewer.setAttached(WAY_BACK, new Way(viewer.level().dimension(), viewer.position(), viewer.getYRot(), viewer.getXRot(),
				viewer.gameMode(), viewer.getAbilities().flying));
		}
		Session session = new Session(target);
		VIEWERS.put(viewer.getUUID(), session);
		updateTabList(viewer);
		viewer.setGameMode(GameType.SPECTATOR);
		refreshVisibility(viewer);
		AdminLog.log(viewer.getGameProfile().name(), "started viewing " + session.targetName);
		viewer.sendSystemMessage(Component.literal("Viewing " + session.targetName + ". ").withStyle(ChatFormatting.GRAY)
			.append(ModCommands.button("Stop", "viewplayer off", true)));
		return 1;
	}

	private static void stop(ServerPlayer viewer, String message) {
		Session session = VIEWERS.remove(viewer.getUUID());
		goBack(viewer);
		updateTabList(viewer);
		refreshVisibility(viewer);
		if (session != null) {
			AdminLog.log(viewer.getGameProfile().name(), "stopped viewing " + session.targetName);
		}
		viewer.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GRAY));
	}

	private static void goBack(ServerPlayer viewer) {
		Way way = viewer.getAttached(WAY_BACK);
		if (way == null) {
			return;
		}
		viewer.setCamera(viewer);
		MinecraftServer server = viewer.level().getServer();
		ServerLevel level = server.getLevel(way.dimension());
		if (level != null) {
			viewer.teleportTo(level, way.position().x, way.position().y, way.position().z, Set.of(), way.yRot(), way.xRot(), true);
		} else {
			// The dimension is gone, like one from a removed data pack.
			Vec3 spawn = Vec3.atBottomCenterOf(server.overworld().getRespawnData().pos());
			viewer.teleportTo(server.overworld(), spawn.x, spawn.y, spawn.z, Set.of(), 0, 0, true);
		}
		// Only after the teleport, so nobody stands in lava or falls for a moment.
		viewer.setGameMode(way.mode());
		if (viewer.getAbilities().mayfly) {
			viewer.getAbilities().flying = way.flying();
			viewer.onUpdateAbilities();
		}
		viewer.resetFallDistance();
		viewer.removeAttached(WAY_BACK);
	}

	/** Others keep knowing the player, only not in the list: a chat message from an unknown player disconnects clients. */
	private static void updateTabList(ServerPlayer viewer) {
		var packet = new ClientboundPlayerInfoUpdatePacket(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED), List.of(viewer));
		for (ServerPlayer player : viewer.level().getServer().getPlayerList().getPlayers()) {
			if (player != viewer) {
				player.connection.send(packet);
			}
		}
	}

	private static void refreshVisibility(ServerPlayer viewer) {
		viewer.level().getChunkSource().move(viewer);
	}

	static void startTracking(Entity entity, ServerPlayer player) {
		Session session = VIEWERS.get(player.getUUID());
		if (session != null && entity.getUUID().equals(session.target)) {
			session.resend = true;
		}
	}

	static void tick(MinecraftServer server) {
		for (UUID id : List.copyOf(VIEWERS.keySet())) {
			ServerPlayer viewer = server.getPlayerList().getPlayer(id);
			if (viewer != null && !viewer.isDeadOrDying()) {
				follow(server, viewer, VIEWERS.get(id));
			}
		}
	}

	private static void follow(MinecraftServer server, ServerPlayer viewer, Session session) {
		ServerPlayer target = server.getPlayerList().getPlayer(session.target);
		if (target == null) {
			stop(viewer, session.targetName + " left, so you are back.");
			return;
		}
		if (!viewer.isSpectator() || !ModCommands.allows(viewer.createCommandSourceStack(), Config.VIEWPLAYER_COMMAND)) {
			stop(viewer, "You stopped viewing " + session.targetName + ", so you are back.");
			return;
		}
		// Watching isn't being AFK: no [AFK] message or kick.
		viewer.resetLastActionTime();

		boolean onCamera = viewer.getCamera() == target;
		if (!session.following) {
			if (!onCamera) {
				return;
			}
			session.following = true; // Clicked them
			session.attached = target;
		}
		if (target.isDeadOrDying()) {
			session.attached = null;
			return;
		}
		if (onCamera && viewer.level() == target.level()) {
			if (session.resend) {
				session.resend = false;
				viewer.connection.send(new ClientboundSetCameraPacket(target));
			}
			return;
		}
		// The game also drops the camera by itself, like when they change dimension.
		if (!onCamera && session.attached == target && viewer.isShiftKeyDown()) {
			session.following = false;
			viewer.sendSystemMessage(Component.literal("Looking around. Click " + session.targetName + " to follow again. ").withStyle(ChatFormatting.GRAY)
				.append(ModCommands.button("Follow", "viewplayer on " + session.targetName, true)).append(" ")
				.append(ModCommands.button("Stop", "viewplayer off", true)));
			return;
		}

		session.attached = null;
		viewer.setCamera(viewer);
		if (viewer.level() != target.level() || viewer.distanceToSqr(target) > MAX_DISTANCE * MAX_DISTANCE) {
			viewer.teleportTo(target.level(), target.getX(), target.getY(), target.getZ(), Set.of(), target.getYRot(), target.getXRot(), true);
		}
		// The client ignores a camera on someone it doesn't know yet, which takes a moment after a long teleport.
		if (PlayerLookup.tracking(target).contains(viewer)) {
			viewer.setCamera(target);
			session.attached = target;
			session.resend = false;
		}
	}

	/** Whoever left or was cut off while viewing. */
	static void join(ServerPlayer player) {
		if (isAway(player)) {
			goBack(player);
			player.sendSystemMessage(Component.literal("You left while viewing someone, so you are back where you started.").withStyle(ChatFormatting.GRAY));
		}
	}

	static void leave(ServerPlayer player) {
		VIEWERS.remove(player.getUUID());
	}

	static void clear() {
		VIEWERS.clear();
	}
}
