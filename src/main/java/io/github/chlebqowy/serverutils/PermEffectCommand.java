package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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

/** {@code /perm-effect}: give, remove and list effects that last forever, through death. */
public final class PermEffectCommand {
	private static final String NAME = "perm-effect";
	private static final int MAX_STRENGTH = 256;

	private PermEffectCommand() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
		dispatcher.register(literal(NAME)
			.requires(source -> ModCommands.allows(source, Config.PERM_EFFECT_COMMAND))
			.executes(PermEffectCommand::help)
			.then(literal("give").then(argument("players", GameProfileArgument.gameProfile())
				.then(argument("effect", ResourceArgument.resource(context, Registries.MOB_EFFECT))
					.executes(c -> give(c, 1))
					.then(argument("strength", IntegerArgumentType.integer(1, MAX_STRENGTH))
						.executes(c -> give(c, IntegerArgumentType.getInteger(c, "strength")))))))
			.then(literal("remove").then(argument("players", GameProfileArgument.gameProfile()).suggests(PermEffectCommand::suggestPlayers)
				.then(literal("all").executes(PermEffectCommand::removeAll))
				.then(argument("effect", ResourceArgument.resource(context, Registries.MOB_EFFECT))
					.suggests(PermEffectCommand::suggestGivenEffects)
					.executes(PermEffectCommand::remove))))
			.then(literal("list")
				.executes(c -> list(c.getSource(), PermEffects.get(c.getSource().getServer()).all().stream()
					.map(entry -> new NameAndId(entry.id(), entry.name())).toList()))
				.then(argument("players", GameProfileArgument.gameProfile()).suggests(PermEffectCommand::suggestPlayers)
					.executes(c -> list(c.getSource(), players(c))))));
	}

	private static int help(CommandContext<CommandSourceStack> c) {
		MutableComponent message = ModCommands.title("Permanent effects")
			.append(Component.literal("\nThey last forever and come back after death, milk and totems.").withStyle(ChatFormatting.GRAY));
		ModCommands.helpLine(message, NAME + " give <players> <effect> [strength]", "Strength 1 is the normal effect, 2 is level II");
		ModCommands.helpLine(message, NAME + " remove <players> <effect>|all", "Take an effect off the list");
		ModCommands.helpLine(message, NAME + " list [players]", "Everyone's permanent effects, with buttons to remove them");
		c.getSource().sendSuccess(() -> message, false);
		return 1;
	}

	private static int give(CommandContext<CommandSourceStack> c, int strength) throws CommandSyntaxException {
		Holder<MobEffect> effect = ResourceArgument.getMobEffect(c, "effect");
		if (effect.value().isInstantaneous()) {
			throw ModCommands.error("Instant effects like " + effect.value().getDisplayName().getString() + " can't be permanent.");
		}
		if (strength > Config.PERM_MAX_STRENGTH.get()) {
			throw ModCommands.error("The highest strength on this server is " + Config.PERM_MAX_STRENGTH.get() + ".");
		}

		PermEffects storage = PermEffects.get(c.getSource().getServer());
		PermEffects.Effect given = new PermEffects.Effect(effect, strength - 1);
		List<String> changed = new ArrayList<>();
		for (NameAndId player : players(c)) {
			PermEffects.Effect previous = storage.put(player.id(), player.name(), given);
			if (given.equals(previous)) {
				continue;
			}
			ServerPlayer online = c.getSource().getServer().getPlayerList().getPlayer(player.id());
			if (online != null) {
				if (previous != null) {
					PermEffects.takeAway(online, previous);
				}
				PermEffects.apply(online);
			}
			changed.add(previous == null ? player.name() : player.name() + " (was " + describe(previous) + ")");
		}
		if (changed.isEmpty()) {
			throw ModCommands.error(players(c).size() == 1 ? "They already have that." : "They all already have that.");
		}
		c.getSource().sendSuccess(() -> Component.literal("Gave permanent " + describe(given) + " to " + String.join(", ", changed) + "."), true);
		return changed.size();
	}

	private static int remove(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Holder<MobEffect> effect = ResourceArgument.getMobEffect(c, "effect");
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		List<String> removed = new ArrayList<>();
		for (NameAndId player : players(c)) {
			PermEffects.Effect previous = storage.remove(player.id(), effect);
			if (previous != null) {
				takeAway(c.getSource(), player, previous);
				removed.add(player.name());
			}
		}
		if (removed.isEmpty()) {
			throw ModCommands.error("Nobody of them has permanent " + effect.value().getDisplayName().getString() + ".");
		}
		c.getSource().sendSuccess(() -> Component.literal("Removed permanent " + effect.value().getDisplayName().getString()
			+ " from " + String.join(", ", removed) + "."), true);
		return removed.size();
	}

	private static int removeAll(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		int count = 0;
		for (NameAndId player : players(c)) {
			for (PermEffects.Effect effect : List.copyOf(storage.of(player.id()))) {
				storage.remove(player.id(), effect.effect());
				takeAway(c.getSource(), player, effect);
				count++;
			}
		}
		if (count == 0) {
			throw ModCommands.error("They have no permanent effects.");
		}
		int total = count;
		c.getSource().sendSuccess(() -> Component.literal("Removed " + total + (total == 1 ? " permanent effect." : " permanent effects.")), true);
		return count;
	}

	private static void takeAway(CommandSourceStack source, NameAndId player, PermEffects.Effect effect) {
		ServerPlayer online = source.getServer().getPlayerList().getPlayer(player.id());
		if (online != null) {
			PermEffects.takeAway(online, effect);
		}
	}

	private static int list(CommandSourceStack source, Collection<NameAndId> players) {
		PermEffects storage = PermEffects.get(source.getServer());
		MutableComponent message = ModCommands.title("Permanent effects");
		if (!Config.PERM_EFFECTS.get()) {
			message.append(Component.literal(" (turned off: perm-effect active is false)").withStyle(ChatFormatting.RED));
		}
		int count = 0;
		for (NameAndId player : players) {
			List<PermEffects.Effect> effects = storage.of(player.id());
			message.append("\n").append(Component.literal(player.name() + ": ").withStyle(ChatFormatting.GRAY));
			if (effects.isEmpty()) {
				message.append(Component.literal("none").withStyle(ChatFormatting.GRAY));
			}
			for (int i = 0; i < effects.size(); i++) {
				PermEffects.Effect effect = effects.get(i);
				message.append(i == 0 ? "" : ", ").append(describe(effect)).append(" ")
					.append(ModCommands.button("x", NAME + " remove " + player.name() + " " + id(effect.effect()), true,
						ChatFormatting.RED, "Remove " + describe(effect) + " from " + player.name()));
				count++;
			}
		}
		if (players.isEmpty()) {
			message.append(Component.literal("\nNobody has one yet. /" + NAME + " give <players> <effect> [strength]").withStyle(ChatFormatting.GRAY));
		}
		source.sendSuccess(() -> message, false);
		return count;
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
			for (PermEffects.Entry entry : PermEffects.get(c.getSource().getServer()).all()) {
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
		PermEffects.get(c.getSource().getServer()).all().forEach(entry -> names.add(entry.name()));
		return SharedSuggestionProvider.suggest(names, builder);
	}

	/** Only effects the typed players have on their list. */
	private static CompletableFuture<Suggestions> suggestGivenEffects(CommandContext<CommandSourceStack> c, SuggestionsBuilder builder) {
		PermEffects storage = PermEffects.get(c.getSource().getServer());
		Set<String> ids = new LinkedHashSet<>();
		try {
			for (NameAndId player : players(c)) {
				storage.of(player.id()).forEach(effect -> ids.add(id(effect.effect())));
			}
		} catch (CommandSyntaxException e) {
			return builder.buildFuture();
		}
		String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
		ids.stream().filter(id -> id.startsWith(typed) || id.startsWith("minecraft:" + typed)).forEach(builder::suggest);
		return builder.buildFuture();
	}

	private static String id(Holder<MobEffect> effect) {
		return effect.unwrapKey().map(key -> key.identifier().toString()).orElse("?");
	}

	/** Like the game shows it: Speed, Speed II, Speed 300. */
	static String describe(PermEffects.Effect effect) {
		String name = effect.effect().value().getDisplayName().getString();
		int strength = effect.strength();
		return strength == 1 ? name : name + " " + (strength <= 10 ? List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X").get(strength - 1) : strength);
	}
}
