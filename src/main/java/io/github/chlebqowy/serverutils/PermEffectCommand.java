package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.effect.MobEffect;

/** {@code /perm-effect}: give, remove and list effects that last forever, through death, for players or everyone. */
public final class PermEffectCommand {
	private static final String NAME = "perm-effect";
	static final String EVERYONE = "@everyone";
	private static final int MAX_STRENGTH = 256;

	private PermEffectCommand() {
	}

	private interface EffectCommand {
		int run(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect) throws CommandSyntaxException;
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
		dispatcher.register(literal(NAME)
			.requires(source -> ModCommands.allows(source, Config.PERM_EFFECT_COMMAND))
			.executes(PermEffectCommand::help)
			.then(literal("give")
				.then(giveArguments(literal(EVERYONE), context, PermEffectCommand::giveEveryone))
				.then(giveArguments(argument("players", GameProfileArgument.gameProfile()), context, PermEffectCommand::give)))
			.then(literal("remove")
				.then(literal(EVERYONE)
					.then(literal("all").executes(PermEffectCommand::removeEveryoneAll))
					.then(argument("effect", ResourceArgument.resource(context, Registries.MOB_EFFECT))
						.suggests(PermEffectCommand::suggestGivenEffects)
						.executes(c -> removeEveryone(c, ResourceArgument.getMobEffect(c, "effect")))))
				.then(argument("players", GameProfileArgument.gameProfile()).suggests(PermEffectCommand::suggestPlayers)
					.then(literal("all").executes(PermEffectCommand::removeAll))
					.then(argument("effect", ResourceArgument.resource(context, Registries.MOB_EFFECT))
						.suggests(PermEffectCommand::suggestGivenEffects)
						.executes(c -> remove(c, ResourceArgument.getMobEffect(c, "effect"))))))
			.then(literal("list")
				.executes(c -> list(c.getSource(), null))
				.then(argument("players", GameProfileArgument.gameProfile()).suggests(PermEffectCommand::suggestPlayers)
					.executes(c -> list(c.getSource(), players(c))))));
	}

	private interface Giver {
		int run(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect, int strength) throws CommandSyntaxException;
	}

	private static <T extends ArgumentBuilder<CommandSourceStack, T>> T giveArguments(T target, CommandBuildContext context, Giver giver) {
		return target.then(argument("effect", ResourceArgument.resource(context, Registries.MOB_EFFECT))
			.executes(c -> giver.run(c, checkedEffect(c), 1))
			.then(argument("strength", IntegerArgumentType.integer(1, MAX_STRENGTH))
				.executes(c -> giver.run(c, checkedEffect(c), checkedStrength(IntegerArgumentType.getInteger(c, "strength"))))));
	}

	private static int help(CommandContext<CommandSourceStack> c) {
		MutableComponent message = ModCommands.title("Permanent effects")
			.append(Component.literal("\nThey last forever and come back after death, milk and totems.").withStyle(ChatFormatting.GRAY));
		ModCommands.helpLine(message, NAME + " give <players>|" + EVERYONE + " <effect> [strength]", "Strength 1 is the normal effect, 2 is level II");
		ModCommands.helpLine(message, NAME + " remove <players>|" + EVERYONE + " <effect>|all", "Removing from a player also leaves them out of everyone's");
		ModCommands.helpLine(message, NAME + " list [players]", "Everyone's list and each player's, with buttons to remove them");
		c.getSource().sendSuccess(() -> message, false);
		return 1;
	}

	private static Holder<MobEffect> checkedEffect(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Holder<MobEffect> effect = ResourceArgument.getMobEffect(c, "effect");
		if (effect.value().isInstantaneous()) {
			throw ModCommands.error("Instant effects like " + name(effect) + " can't be permanent.");
		}
		return effect;
	}

	private static int checkedStrength(int strength) throws CommandSyntaxException {
		if (strength > Config.PERM_MAX_STRENGTH.get()) {
			throw ModCommands.error("The highest strength on this server is " + Config.PERM_MAX_STRENGTH.get() + ".");
		}
		return strength;
	}

	private static int give(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect, int strength) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		PermEffects.Effect given = new PermEffects.Effect(effect, strength - 1);
		List<String> changed = new ArrayList<>();
		Collection<NameAndId> players = players(c);
		for (NameAndId player : players) {
			boolean excluded = storage.excluded(player.id()).contains(effect);
			PermEffects.Effect previous = storage.put(player.id(), player.name(), given);
			if (given.equals(previous) && !excluded) {
				continue;
			}
			applyIfOnline(c.getSource(), player);
			changed.add(previous == null || previous.equals(given) ? player.name() : player.name() + " (was " + describe(previous) + ")");
		}
		if (changed.isEmpty()) {
			throw ModCommands.error(players.size() == 1 ? "They already have that." : "They all already have that.");
		}
		return report(c.getSource(), "Gave permanent " + describe(given) + " to " + String.join(", ", changed) + ".", changed.size());
	}

	private static int giveEveryone(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect, int strength) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		PermEffects.Effect given = new PermEffects.Effect(effect, strength - 1);
		PermEffects.Effect previous = storage.putEveryone(given);
		if (given.equals(previous)) {
			throw ModCommands.error("Everyone already has that.");
		}
		PermEffects.applyAll(c.getSource().getServer());
		return report(c.getSource(), "Gave permanent " + describe(given) + " to everyone"
			+ (previous == null ? "" : " (was " + describe(previous) + ")") + ". New players get it too.", 1);
	}

	/** Takes the effect away completely: off the player's list, and out of everyone's for them. */
	private static int remove(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		boolean everyoneHasIt = storage.findEveryone(effect) != null;
		List<String> removed = new ArrayList<>();
		for (NameAndId player : players(c)) {
			boolean own = storage.remove(player.id(), effect) != null;
			boolean leftOut = everyoneHasIt && storage.exclude(player.id(), player.name(), effect);
			if (own || leftOut) {
				applyIfOnline(c.getSource(), player);
				removed.add(player.name());
			}
		}
		if (removed.isEmpty()) {
			throw ModCommands.error("None of them has permanent " + name(effect) + ".");
		}
		return report(c.getSource(), "Removed permanent " + name(effect) + " from " + String.join(", ", removed)
			+ (everyoneHasIt ? ", and left them out of everyone's " + name(effect) : "") + ".", removed.size());
	}

	private static int removeAll(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		int count = 0;
		for (NameAndId player : players(c)) {
			for (PermEffects.Effect effect : storage.of(player.id())) {
				storage.remove(player.id(), effect.effect());
				count++;
			}
			for (PermEffects.Effect effect : storage.everyone()) {
				if (storage.exclude(player.id(), player.name(), effect.effect())) {
					count++;
				}
			}
			applyIfOnline(c.getSource(), player);
		}
		if (count == 0) {
			throw ModCommands.error("They have no permanent effects.");
		}
		return report(c.getSource(), "Removed " + count + (count == 1 ? " permanent effect" : " permanent effects")
			+ " from " + String.join(", ", players(c).stream().map(NameAndId::name).toList()) + ".", count);
	}

	private static int removeEveryone(CommandContext<CommandSourceStack> c, Holder<MobEffect> effect) throws CommandSyntaxException {
		if (PermEffects.get(c.getSource().getServer()).removeEveryone(effect) == null) {
			throw ModCommands.error("Everyone's list has no " + name(effect) + ".");
		}
		PermEffects.applyAll(c.getSource().getServer());
		return report(c.getSource(), "Removed permanent " + name(effect) + " from everyone. Players' own effects stay.", 1);
	}

	private static int removeEveryoneAll(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		List<PermEffects.Effect> effects = storage.everyone();
		if (effects.isEmpty()) {
			throw ModCommands.error("Everyone's list is empty.");
		}
		effects.forEach(effect -> storage.removeEveryone(effect.effect()));
		PermEffects.applyAll(c.getSource().getServer());
		return report(c.getSource(), "Cleared everyone's permanent effects (" + effects.size() + "). Players' own effects stay.", effects.size());
	}

	private static void applyIfOnline(CommandSourceStack source, NameAndId player) {
		ServerPlayer online = source.getServer().getPlayerList().getPlayer(player.id());
		if (online != null) {
			PermEffects.apply(online);
		}
	}

	private static int report(CommandSourceStack source, String message, int result) {
		AdminLog.log(source, message);
		source.sendSuccess(() -> Component.literal(message), true);
		return result;
	}

	/** @param players null for everyone's list and every player with something of their own */
	private static int list(CommandSourceStack source, Collection<NameAndId> players) {
		PermEffects storage = PermEffects.get(source.getServer());
		MutableComponent message = ModCommands.title("Permanent effects");
		if (!Config.PERM_EFFECTS.get()) {
			message.append(Component.literal(" (turned off: perm-effect active is false)").withStyle(ChatFormatting.RED));
		}
		int count = 0;
		if (players == null) {
			message.append("\n").append(Component.literal(EVERYONE + ": ").withStyle(ChatFormatting.GRAY));
			count += appendEffects(message, storage.everyone(), EVERYONE);
			players = storage.listed().stream().map(entry -> new NameAndId(entry.id(), entry.name())).toList();
		}
		for (NameAndId player : players) {
			message.append("\n").append(Component.literal(player.name() + ": ").withStyle(ChatFormatting.GRAY));
			List<PermEffects.Effect> own = storage.of(player.id());
			count += appendEffects(message, own, player.name());
			List<PermEffects.Effect> fromEveryone = storage.effective(player.id()).stream().filter(effect -> !own.contains(effect)).toList();
			if (!fromEveryone.isEmpty()) {
				message.append(Component.literal(own.isEmpty() ? "" : " | ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal("from everyone: ").withStyle(ChatFormatting.GRAY));
				appendEffects(message, fromEveryone, player.name());
			}
			List<Holder<MobEffect>> excluded = storage.excluded(player.id());
			if (!excluded.isEmpty()) {
				message.append(Component.literal(" | left out of: " + String.join(", ", excluded.stream().map(PermEffectCommand::name).toList()))
					.withStyle(ChatFormatting.GRAY));
			}
		}
		if (count == 0 && storage.listed().isEmpty() && storage.everyone().isEmpty()) {
			message.append(Component.literal("\nNobody has one yet. /" + NAME + " give <players>|" + EVERYONE + " <effect> [strength]").withStyle(ChatFormatting.GRAY));
		}
		source.sendSuccess(() -> message, false);
		return count;
	}

	/** Each effect with an [x] that removes it from this target. */
	private static int appendEffects(MutableComponent message, List<PermEffects.Effect> effects, String target) {
		if (effects.isEmpty()) {
			message.append(Component.literal("none").withStyle(ChatFormatting.GRAY));
		}
		for (int i = 0; i < effects.size(); i++) {
			PermEffects.Effect effect = effects.get(i);
			message.append(i == 0 ? "" : ", ").append(describe(effect)).append(" ")
				.append(ModCommands.button("x", NAME + " remove " + target + " " + id(effect.effect()), true,
					ChatFormatting.RED, "Remove " + describe(effect) + " from " + target));
		}
		return effects.size();
	}

	/**
	 * Saved players by their saved name first, so the list works for players who are offline and unknown to the name
	 * cache. Selectors and other names go the vanilla way.
	 */
	private static Collection<NameAndId> players(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		String typed = typed(c, "players");
		if (typed != null && !typed.startsWith("@")) {
			ServerPlayer online = c.getSource().getServer().getPlayerList().getPlayerByName(typed);
			if (online != null) {
				return List.of(online.nameAndId());
			}
			for (PermEffects.Entry entry : PermEffects.get(c.getSource().getServer()).listed()) {
				if (entry.name().equalsIgnoreCase(typed)) {
					return List.of(new NameAndId(entry.id(), entry.name()));
				}
			}
		}
		return GameProfileArgument.getGameProfiles(c, "players");
	}

	private static String typed(CommandContext<?> c, String argument) {
		for (ParsedCommandNode<?> node : c.getNodes()) {
			if (node.getNode().getName().equals(argument)) {
				return node.getRange().get(c.getInput());
			}
		}
		return null;
	}

	private static CompletableFuture<Suggestions> suggestPlayers(CommandContext<CommandSourceStack> c, SuggestionsBuilder builder) {
		Set<String> names = new LinkedHashSet<>(c.getSource().getOnlinePlayerNames());
		PermEffects.get(c.getSource().getServer()).listed().forEach(entry -> names.add(entry.name()));
		return SharedSuggestionProvider.suggest(names, builder);
	}

	/** Only effects the typed target has: on their own list or from everyone's. */
	private static CompletableFuture<Suggestions> suggestGivenEffects(CommandContext<CommandSourceStack> c, SuggestionsBuilder builder) {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		Set<String> ids = new LinkedHashSet<>();
		if (typed(c, "players") == null) {
			storage.everyone().forEach(effect -> ids.add(id(effect.effect())));
		} else {
			try {
				for (NameAndId player : players(c)) {
					storage.effective(player.id()).forEach(effect -> ids.add(id(effect.effect())));
				}
			} catch (CommandSyntaxException e) {
				return builder.buildFuture();
			}
		}
		String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
		ids.stream().filter(id -> id.startsWith(typed) || id.startsWith("minecraft:" + typed)).forEach(builder::suggest);
		return builder.buildFuture();
	}

	private static String id(Holder<MobEffect> effect) {
		return effect.unwrapKey().map(key -> key.identifier().toString()).orElse("?");
	}

	private static String name(Holder<MobEffect> effect) {
		return effect.value().getDisplayName().getString();
	}

	/** Like the game shows it: Speed, Speed II, Speed 300. */
	static String describe(PermEffects.Effect effect) {
		int strength = effect.strength();
		return strength == 1 ? name(effect.effect())
			: name(effect.effect()) + " " + (strength <= 10 ? List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X").get(strength - 1) : strength);
	}
}
