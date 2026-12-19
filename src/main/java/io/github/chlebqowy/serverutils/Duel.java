package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * {@code /duel <player>}: a fight in the world as it is, right where the two stand. Whoever would die doesn't: they keep
 * everything and are put back where they were when the duel started. AFK and its protection are off for both, and they can
 * hurt each other even with PvP off. Others can still hurt them, and dying to anything loses the duel.
 * The outcome is decided in {@link #tick}, never in the middle of a hit, except when somebody leaves. Server thread only.
 */
public final class Duel {
	private static final int TICKS_PER_SECOND = 20;

	private record Request(UUID from, String fromName, UUID to, String toName, int endTick) {
		boolean involves(UUID player) {
			return from.equals(player) || to.equals(player);
		}
	}

	/** One of the two, and how they were when the duel started. */
	private static final class Fighter {
		private final UUID id;
		private final String name;
		private final ResourceKey<Level> dimension;
		private final Vec3 position;
		private final float yRot;
		private final float xRot;
		private final float health;
		/** Died or left. Nothing hurts them any more until the duel is ended. */
		private boolean lost;

		private Fighter(ServerPlayer player) {
			id = player.getUUID();
			name = player.getGameProfile().name();
			dimension = player.level().dimension();
			position = player.position();
			yRot = player.getYRot();
			xRot = player.getXRot();
			health = player.getHealth();
		}
	}

	private record Fight(Fighter a, Fighter b, int acceptTick, int startTick, int endTick) {
		@Nullable Fighter fighter(UUID player) {
			return a.id.equals(player) ? a : b.id.equals(player) ? b : null;
		}

		Fighter opponent(Fighter fighter) {
			return fighter == a ? b : a;
		}
	}

	private static final List<Request> REQUESTS = new ArrayList<>();
	private static final List<Fight> FIGHTS = new ArrayList<>();

	private Duel() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("duel").requires(source -> ModCommands.allows(source, Config.DUEL_COMMAND))
			.executes(c -> {
				MutableComponent help = ModCommands.title("Duel");
				ModCommands.helpLine(help, "duel <player>", "Ask someone nearby to a duel, right where you both are");
				ModCommands.helpLine(help, "duel accept [player]", "Accept and start");
				ModCommands.helpLine(help, "duel deny [player]", "Say no");
				ModCommands.helpLine(help, "duel forfeit", "Give up your duel");
				help.append(Component.literal("\nWhoever dies keeps everything and goes back to where they started.").withStyle(ChatFormatting.GRAY));
				c.getSource().sendSuccess(() -> help, false);
				return 1;
			})
			.then(literal("accept").executes(c -> accept(c.getSource().getPlayerOrException(), null))
				.then(argument("player", EntityArgument.player())
					.executes(c -> accept(c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player")))))
			.then(literal("deny").executes(c -> deny(c.getSource().getPlayerOrException(), null))
				.then(argument("player", EntityArgument.player())
					.executes(c -> deny(c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player")))))
			.then(literal("forfeit").executes(c -> forfeit(c.getSource().getPlayerOrException())))
			.then(argument("player", EntityArgument.player())
				.executes(c -> request(c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player")))));
	}

	public static boolean isDueling(UUID player) {
		return find(player) != null;
	}

	/** Duelists can hurt each other even if PvP or their team wouldn't let them. */
	public static boolean areDueling(Player a, Player b) {
		Fight fight = find(a.getUUID());
		return fight != null && a != b && fight.fighter(b.getUUID()) != null;
	}

	private static @Nullable Fight find(UUID player) {
		for (Fight fight : FIGHTS) {
			if (fight.fighter(player) != null) {
				return fight;
			}
		}
		return null;
	}

	private static int request(ServerPlayer player, ServerPlayer target) throws CommandSyntaxException {
		if (player == target) {
			throw ModCommands.error("You can't duel yourself.");
		}
		Request answered = REQUESTS.stream()
			.filter(r -> r.from().equals(target.getUUID()) && r.to().equals(player.getUUID())).findFirst().orElse(null);
		if (answered != null) {
			return accept(player, target); // Both asked each other
		}
		checkCanStart(player, target);
		String name = player.getGameProfile().name();
		String targetName = target.getGameProfile().name();
		if (!ModCommands.allows(target.createCommandSourceStack(), Config.DUEL_COMMAND)) {
			throw ModCommands.error(targetName + " can't use /duel.");
		}
		if (REQUESTS.stream().anyMatch(r -> r.from().equals(player.getUUID()) && r.to().equals(target.getUUID()))) {
			throw ModCommands.error("You already asked " + targetName + ".");
		}
		int seconds = Config.DUEL_REQUEST_SECONDS.get();
		REQUESTS.removeIf(r -> r.from().equals(player.getUUID())); // One open request each
		REQUESTS.add(new Request(player.getUUID(), name, target.getUUID(), targetName,
			player.level().getServer().getTickCount() + seconds * TICKS_PER_SECOND));
		tell(player, "You asked " + targetName + " to a duel. They have " + seconds + " s to accept.");
		target.sendSystemMessage(ModCommands.title(name + " asks you to a duel! ")
			.append(ModCommands.button("Accept", "duel accept " + name, true, ChatFormatting.GREEN, "Start the duel"))
			.append(" ").append(ModCommands.button("Deny", "duel deny " + name, true, ChatFormatting.RED, "Say no"))
			.append(Component.literal("\nYou fight right here. Whoever dies keeps everything and goes back to where they started.")
				.withStyle(ChatFormatting.GRAY)));
		return 1;
	}

	private static void checkCanStart(ServerPlayer player, ServerPlayer target) throws CommandSyntaxException {
		String targetName = target.getGameProfile().name();
		if (isDueling(player.getUUID())) {
			throw ModCommands.error("You are already in a duel.");
		}
		if (isDueling(target.getUUID())) {
			throw ModCommands.error(targetName + " is already in a duel.");
		}
		if (!canFight(player)) {
			throw ModCommands.error("You have to be alive, visible and in survival mode.");
		}
		if (!canFight(target)) {
			throw ModCommands.error(targetName + " can't duel right now.");
		}
		if (tooFar(player, target)) {
			throw ModCommands.error(targetName + " is too far away. You have to be within " + Config.DUEL_MAX_DISTANCE.get() + " blocks.");
		}
	}

	private static boolean canFight(ServerPlayer player) {
		return player.isAlive() && player.gameMode().isSurvival() && !player.getAbilities().invulnerable && !ViewPlayer.isAway(player) && !Vanish.isVanished(player);
	}

	private static boolean tooFar(ServerPlayer a, ServerPlayer b) {
		double max = Config.DUEL_MAX_DISTANCE.get();
		return a.level() != b.level() || a.distanceToSqr(b) > max * max;
	}

	/** The request from this player, or the only one there is. */
	private static Request requestTo(ServerPlayer player, @Nullable ServerPlayer from) throws CommandSyntaxException {
		List<Request> found = REQUESTS.stream()
			.filter(r -> r.to().equals(player.getUUID()) && (from == null || r.from().equals(from.getUUID()))).toList();
		if (found.isEmpty()) {
			throw ModCommands.error(from == null ? "Nobody is asking you to a duel." : from.getGameProfile().name() + " isn't asking you to a duel.");
		}
		if (found.size() > 1) {
			throw ModCommands.error("Say whose: " + String.join(", ", found.stream().map(Request::fromName).toList()) + ".");
		}
		return found.getFirst();
	}

	private static int accept(ServerPlayer player, @Nullable ServerPlayer from) throws CommandSyntaxException {
		Request request = requestTo(player, from);
		MinecraftServer server = player.level().getServer();
		ServerPlayer opponent = server.getPlayerList().getPlayer(request.from());
		if (opponent == null) {
			throw ModCommands.error(request.fromName() + " left.");
		}
		checkCanStart(player, opponent);
		REQUESTS.removeIf(r -> r.involves(player.getUUID()) || r.involves(opponent.getUUID()));

		int now = server.getTickCount();
		int start = now + Config.DUEL_COUNTDOWN_SECONDS.get() * TICKS_PER_SECOND;
		Fight fight = new Fight(new Fighter(opponent), new Fighter(player), now, start,
			start + Config.DUEL_MAX_MINUTES.get() * 60 * TICKS_PER_SECOND);
		FIGHTS.add(fight);
		for (ServerPlayer fighter : List.of(opponent, player)) {
			fighter.resetLastActionTime(); // Ends AFK protection at once
			fighter.connection.send(new ClientboundSetTitlesAnimationPacket(0, 25, 5));
			fighter.sendSystemMessage(ModCommands.title("Duel with " + (fighter == player ? request.fromName() : request.toName()) + ". ")
				.append(ModCommands.button("Forfeit", "duel forfeit", false, ChatFormatting.RED, "Give up")));
		}
		countDown(start - now, opponent, player);
		return 1;
	}

	private static int deny(ServerPlayer player, @Nullable ServerPlayer from) throws CommandSyntaxException {
		Request request = requestTo(player, from);
		REQUESTS.remove(request);
		tell(player, "You said no to " + request.fromName() + ".");
		ServerPlayer asked = player.level().getServer().getPlayerList().getPlayer(request.from());
		if (asked != null) {
			tell(asked, request.toName() + " doesn't want to duel.");
		}
		return 1;
	}

	private static int forfeit(ServerPlayer player) throws CommandSyntaxException {
		Fight fight = find(player.getUUID());
		if (fight == null) {
			throw ModCommands.error("You aren't in a duel.");
		}
		fight.fighter(player.getUUID()).lost = true;
		return 1;
	}

	private static void countDown(int ticksLeft, ServerPlayer... players) {
		if (ticksLeft < 0 || ticksLeft % TICKS_PER_SECOND != 0) {
			return;
		}
		for (ServerPlayer player : players) {
			title(player, ticksLeft == 0 ? "Fight!" : String.valueOf(ticksLeft / TICKS_PER_SECOND), ticksLeft == 0 ? ChatFormatting.RED : ChatFormatting.GOLD);
		}
	}

	/** During the countdown the two can't hurt each other, and whoever lost can't be hurt until they are back. */
	static boolean allowDamage(LivingEntity entity, DamageSource source) {
		Fight fight = entity instanceof ServerPlayer ? find(entity.getUUID()) : null;
		if (fight == null) {
			return true;
		}
		Fighter fighter = fight.fighter(entity.getUUID());
		return !fighter.lost && !(source.getEntity() != null && source.getEntity().getUUID().equals(fight.opponent(fighter).id)
			&& ((ServerPlayer) entity).level().getServer().getTickCount() < fight.startTick());
	}

	/** Dying in a duel only loses it, so nothing is dropped. This runs before totems, which still save their holder. */
	static boolean allowDeath(LivingEntity entity, DamageSource source) {
		Fight fight = entity instanceof ServerPlayer ? find(entity.getUUID()) : null;
		if (fight == null || !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
			&& (entity.getMainHandItem().has(DataComponents.DEATH_PROTECTION) || entity.getOffhandItem().has(DataComponents.DEATH_PROTECTION))) {
			return true;
		}
		fight.fighter(entity.getUUID()).lost = true;
		entity.setHealth(1);
		return false;
	}

	static void tick(MinecraftServer server) {
		int now = server.getTickCount();
		for (Request request : List.copyOf(REQUESTS)) {
			if (now >= request.endTick()) {
				REQUESTS.remove(request);
				ServerPlayer asked = server.getPlayerList().getPlayer(request.from());
				if (asked != null) {
					tell(asked, request.toName() + " didn't answer your duel request.");
				}
			}
		}
		for (Fight fight : List.copyOf(FIGHTS)) {
			tick(server, fight, now);
		}
	}

	private static void tick(MinecraftServer server, Fight fight, int now) {
		ServerPlayer a = server.getPlayerList().getPlayer(fight.a().id);
		ServerPlayer b = server.getPlayerList().getPlayer(fight.b().id);
		// A death this couldn't stop, like one from another mod.
		fight.a().lost |= a == null || a.isDeadOrDying();
		fight.b().lost |= b == null || b.isDeadOrDying();
		if (fight.a().lost || fight.b().lost) {
			end(server, fight, "you both died");
		} else if (!canFight(a) || !canFight(b)) {
			end(server, fight, "one of you isn't in survival mode any more");
		} else if (tooFar(a, b)) {
			end(server, fight, "you got too far apart");
		} else if (now >= fight.endTick()) {
			end(server, fight, "time is up");
		} else {
			// Standing still in a duel isn't being AFK: no protection, [AFK] or kick.
			a.resetLastActionTime();
			b.resetLastActionTime();
			if (now > fight.acceptTick()) {
				countDown(fight.startTick() - now, a, b);
			}
		}
	}

	/** The one who lost goes back. If both or neither did, nobody wins, for this reason. */
	private static void end(MinecraftServer server, Fight fight, String drawReason) {
		FIGHTS.remove(fight);
		boolean draw = fight.a().lost == fight.b().lost;
		for (Fighter fighter : List.of(fight.a(), fight.b())) {
			ServerPlayer player = server.getPlayerList().getPlayer(fighter.id);
			if (player == null || player.isDeadOrDying()) {
				continue;
			}
			if (fighter.lost) {
				afterLoss(player, fighter);
			} else if (!draw) {
				afterWin(player, fighter);
			}
			if (draw) {
				player.sendSystemMessage(ModCommands.title("The duel is a draw: " + drawReason + "."));
			} else {
				title(player, fighter.lost ? "You lost" : "You won", fighter.lost ? ChatFormatting.RED : ChatFormatting.GOLD);
			}
		}
		if (draw) {
			return;
		}
		Fighter winner = fight.a().lost ? fight.b() : fight.a();
		Component result = ModCommands.title(winner.name).append(Component.literal(" won a duel against ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(fight.opponent(winner).name).withStyle(ChatFormatting.GOLD)).append(Component.literal(".").withStyle(ChatFormatting.GRAY));
		if (Config.DUEL_ANNOUNCE.get()) {
			server.getPlayerList().broadcastSystemMessage(result, false);
			return;
		}
		for (Fighter fighter : List.of(fight.a(), fight.b())) {
			ServerPlayer player = server.getPlayerList().getPlayer(fighter.id);
			if (player != null) {
				player.sendSystemMessage(result);
			}
		}
	}

	/** Like a respawn, but with their items, levels and the health they came with. */
	private static void afterLoss(ServerPlayer player, Fighter fighter) {
		player.stopUsingItem();
		player.stopFallFlying();
		// One still in the air would take them away again.
		List.copyOf(player.getEnderPearls()).forEach(pearl -> pearl.discard());
		player.removeAllEffects();
		PermEffects.apply(player);
		goBack(player, fighter);
		player.setHealth(Math.max(1, fighter.health));
	}

	/** Burning or poisoned by someone who is gone, the winner could still die for real. */
	private static void afterWin(ServerPlayer player, Fighter fighter) {
		for (MobEffectInstance effect : List.copyOf(player.getActiveEffects())) {
			if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL && !effect.isInfiniteDuration()) {
				player.removeEffect(effect.getEffect());
			}
		}
		player.clearFire();
		player.setHealth(Math.max(player.getHealth(), fighter.health));
		if (Config.DUEL_RETURN_WINNER.get()) {
			goBack(player, fighter);
		}
	}

	private static void goBack(ServerPlayer player, Fighter fighter) {
		player.clearFire();
		player.setTicksFrozen(0);
		player.setAirSupply(player.getMaxAirSupply());
		var level = player.level().getServer().getLevel(fighter.dimension);
		if (level != null) {
			player.teleportTo(level, fighter.position.x, fighter.position.y, fighter.position.z, Set.of(), fighter.yRot, fighter.xRot, true);
		}
		player.setDeltaMovement(Vec3.ZERO);
		player.resetFallDistance();
	}

	private static void title(ServerPlayer player, String text, ChatFormatting color) {
		player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(text).withStyle(color)));
	}

	private static void tell(ServerPlayer player, String message) {
		player.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GRAY));
	}

	/** Leaving a duel loses it. They are put back before their player file is saved. */
	static void leave(ServerPlayer player) {
		REQUESTS.removeIf(request -> request.involves(player.getUUID()));
		Fight fight = find(player.getUUID());
		if (fight != null) {
			fight.fighter(player.getUUID()).lost = true;
			end(player.level().getServer(), fight, "you both died");
		}
	}

	static void clear() {
		REQUESTS.clear();
		FIGHTS.clear();
	}
}
