package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Util;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import org.jspecify.annotations.Nullable;

/**
 * Marks players AFK after the configured time without activity, as vanilla counts it for its idle kick: moving (any
 * key), chatting, commands, using or hitting things, and inventory clicks. Only turning the camera doesn't count.
 * AFK players get a dark gray [AFK] after their name in the tab list. {@code /afk} marks yourself until your next action.
 * They are also protected: immune, hidden from mobs and weightless, each with its own option. After {@code /afk} that
 * starts once {@code protection-seconds} are over, after idling at once.
 * Server thread only.
 */
public final class Afk {
	private static final ChatFormatting COLOR = ChatFormatting.DARK_GRAY;
	/** Never saved with the player, so a crash can't leave anyone weightless. */
	private static final AttributeModifier NO_GRAVITY = new AttributeModifier(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "afk_no_gravity"), -1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
	/** When an AFK player went AFK, and whether by idling instead of /afk. Anything they do after that brings them back. */
	private record Away(long since, boolean idled) {
		long protectedFrom() {
			return idled && Config.AFK_IDLE_SKIPS_WAIT.get() ? since : since + Config.AFK_PROTECTION_SECONDS.get() * 1000L;
		}
	}

	private static final Map<UUID, Away> AWAY = new HashMap<>();
	/** AFK players whose protection has started. Ask {@link #isProtected}, which also ends it on their next action. */
	private static final Set<UUID> PROTECTED = new HashSet<>();

	private Afk() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("afk").requires(source -> ModCommands.allows(source, Config.AFK_COMMAND))
			.executes(c -> {
				ServerPlayer player = c.getSource().getPlayerOrException();
				if (!Config.AFK.get()) {
					throw ModCommands.error("AFK is turned off on this server.");
				}
				if (Duel.isDueling(player.getUUID())) {
					throw ModCommands.error("You can't go AFK in a duel.");
				}
				if (!isAfk(player)) {
					goAfk(player, false);
				}
				return 1;
			}));
	}

	public static boolean isAfk(ServerPlayer player) {
		return AWAY.containsKey(player.getUUID());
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
		long now = Util.getMillis();
		for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
			long idle = now - player.getLastActionTime();
			Away away = AWAY.get(player.getUUID());
			if (away != null && (player.getLastActionTime() > away.since || !Config.AFK.get())) {
				comeBack(player);
			} else if (away == null && Config.AFK.get() && idle >= Config.AFK_MINUTES.get() * 60_000L) {
				goAfk(player, true);
			}
			int kickMinutes = Config.AFK_KICK_MINUTES.get();
			if (kickMinutes > 0 && idle >= kickMinutes * 60_000L
				&& (Config.AFK_KICK_ADMINS.get() || !ModCommands.isAdmin(player.createCommandSourceStack()))) {
				player.connection.disconnect(Component.literal("You were AFK for " + kickMinutes + (kickMinutes == 1 ? " minute." : " minutes.")));
				continue;
			}
			updateProtection(player, now);
		}
	}

	private static void updateProtection(ServerPlayer player, long now) {
		boolean protect = canBeProtected(player) && now >= AWAY.get(player.getUUID()).protectedFrom();
		if (!protect) {
			PROTECTED.remove(player.getUUID());
		} else if (PROTECTED.add(player.getUUID()) && anyProtection()) {
			player.sendSystemMessage(Component.literal("You are protected until you do something.").withStyle(COLOR));
		}

		AttributeInstance gravity = player.getAttribute(Attributes.GRAVITY);
		boolean weightless = protect && Config.AFK_NO_GRAVITY.get();
		if (gravity == null || weightless == gravity.hasModifier(NO_GRAVITY.id())) {
			return;
		}
		if (weightless) {
			gravity.addTransientModifier(NO_GRAVITY);
			// Someone already falling would otherwise drift on for a long way.
			player.resetFallDistance();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		} else {
			gravity.removeModifier(NO_GRAVITY.id());
			// Vanilla counted the time in the air and would kick for flying as soon as there is gravity again.
			player.connection.resetFlyingTicks();
		}
	}

	/** Gliding is steered with the camera alone, which doesn't count as activity, so it is never protected. */
	private static boolean canBeProtected(ServerPlayer player) {
		Away away = AWAY.get(player.getUUID());
		return away != null && player.getLastActionTime() <= away.since && player.isAlive() && !player.isFallFlying();
	}

	private static boolean anyProtection() {
		return Config.AFK_IMMUNE.get() || Config.AFK_HIDDEN_FROM_MOBS.get() || Config.AFK_NO_GRAVITY.get();
	}

	private static boolean isProtected(Entity entity) {
		return entity instanceof ServerPlayer player && PROTECTED.contains(player.getUUID()) && canBeProtected(player);
	}

	/** Everything but /kill, and explosions if they are set to hurt. */
	public static boolean isImmuneTo(ServerPlayer player, DamageSource source) {
		return Config.AFK_IMMUNE.get() && isProtected(player) && !source.is(DamageTypes.GENERIC_KILL)
			&& !(Config.AFK_EXPLOSIONS_HURT.get() && source.is(DamageTypeTags.IS_EXPLOSION));
	}

	/** Harmful effects don't reach protected players, except infinite ones: those are permanent effects from admins. */
	public static boolean isImmuneTo(Entity entity, MobEffectInstance effect) {
		return Config.AFK_IMMUNE.get() && effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL
			&& !effect.isInfiniteDuration() && isProtected(entity);
	}

	/** Explosions push even those they can't hurt, so immune players are left out of them altogether. */
	public static boolean ignoresExplosions(Entity entity) {
		return Config.AFK_IMMUNE.get() && !Config.AFK_EXPLOSIONS_HURT.get() && isProtected(entity);
	}

	public static boolean isHiddenFromMobs(Entity entity) {
		return Config.AFK_HIDDEN_FROM_MOBS.get() && isProtected(entity);
	}

	private static void goAfk(ServerPlayer player, boolean idled) {
		Away away = new Away(Util.getMillis(), idled);
		AWAY.put(player.getUUID(), away);
		announce(player, true);
		if (anyProtection() && away.protectedFrom() > away.since) {
			int wait = Config.AFK_PROTECTION_SECONDS.get();
			player.sendSystemMessage(Component.literal("Protection starts in " + wait + (wait == 1 ? " second" : " seconds")
				+ " if you don't do anything.").withStyle(COLOR));
		}
	}

	private static void comeBack(ServerPlayer player) {
		AWAY.remove(player.getUUID());
		announce(player, false);
	}

	private static void announce(ServerPlayer player, boolean afk) {
		refreshTabName(player);
		MutableComponent message = Component.literal(player.getGameProfile().name() + (afk ? " is now AFK." : " is no longer AFK.")).withStyle(COLOR);
		if (Config.AFK_ANNOUNCE.get() && !Vanish.isVanished(player)) {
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
		AWAY.remove(player.getUUID());
		PROTECTED.remove(player.getUUID());
	}

	static void clear() {
		AWAY.clear();
		PROTECTED.clear();
	}
}
