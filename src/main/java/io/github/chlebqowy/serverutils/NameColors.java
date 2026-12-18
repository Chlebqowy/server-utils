package io.github.chlebqowy.serverutils;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ComponentArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.ResolutionContext;
import net.minecraft.network.chat.Style;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;

/**
 * {@code /namecolor}, {@code /prefix} and {@code /suffix}: each player edits a personal vanilla team {@code nc_<UUID>},
 * which the world scoreboard saves.
 */
public final class NameColors {
	public static final String CONFIRM = " confirm-team-switch";
	private static final String DECLINE = "namecolors-no";

	private NameColors() {
	}

	/** What the name-colors config section allows in prefix and suffix text. */
	public record Rules(boolean formattingCodes, boolean richText, boolean obfuscated, int maxLength) {
		public static Rules current() {
			return new Rules(Config.NAME_FORMATTING_CODES.get(), Config.NAME_RICH_TEXT.get(), Config.NAME_OBFUSCATED.get(),
				Config.NAME_MAX_LENGTH.get());
		}
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
		var parser = ComponentArgument.textComponent(context);
		dispatcher.register(Commands.literal(DECLINE).executes(c -> 0));
		register(dispatcher, parser, "namecolor", Config.NAMECOLOR_COMMAND);
		register(dispatcher, parser, "prefix", Config.PREFIX_COMMAND);
		register(dispatcher, parser, "suffix", Config.SUFFIX_COMMAND);
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher, ComponentArgument parser, String key, Config.Option<Access> access) {
		var value = Commands.argument("value", StringArgumentType.greedyString());
		value.suggests((c, b) -> {
			if (key.equals("namecolor")) {
				for (var color : TeamColor.VALUES) {
					if (color.getSerializedName().startsWith(b.getRemaining())) {
						b.suggest(color.getSerializedName());
					}
				}
			} else if (b.getRemaining().isEmpty()) {
				b.suggest("'");
			}
			if ("reset".startsWith(b.getRemaining())) {
				b.suggest("reset");
			}
			if (b.getRemaining().endsWith(" ")) {
				b.suggest(b.getRemaining() + CONFIRM.trim());
			}
			return b.buildFuture();
		});
		dispatcher.register(Commands.literal(key).requires(source -> ModCommands.allows(source, access)).then(value.executes(c -> {
			var source = c.getSource();
			var player = source.getPlayerOrException();
			var input = StringArgumentType.getString(c, "value").stripTrailing();
			boolean confirmed = input.endsWith(CONFIRM);
			String raw = confirmed ? input.substring(0, input.length() - CONFIRM.length()).stripTrailing() : input;
			Consumer<PlayerTeam> edit;
			if (key.equals("namecolor")) {
				var color = TeamColor.byName(raw);
				if (color == null && !raw.equals("reset")) {
					throw ModCommands.error("Expected a team color or reset.");
				}
				edit = team -> team.setColor(Optional.ofNullable(color));
			} else {
				Rules rules = Rules.current();
				Component text = parseText(parser, raw, rules);
				if (dispatcher.getRoot().getChild("team").canUse(source)) {
					text = ComponentUtils.resolve(ResolutionContext.create(source), text);
				}
				check(text, rules);
				Component result = text;
				edit = key.equals("prefix") ? team -> team.setPlayerPrefix(result) : team -> team.setPlayerSuffix(result);
			}
			return apply(source.getServer().getScoreboard(), player.getScoreboardName(), "nc_" + player.getUUID(),
				key + " " + raw, confirmed, Config.NAME_LEAVE_TEAMS.get(), edit, source::sendSystemMessage);
		})));
	}

	public static Component parseText(ComponentArgument parser, String raw, Rules rules) throws CommandSyntaxException {
		if (raw.equals("reset")) {
			return Component.empty();
		}
		if (raw.length() < 2 || !raw.startsWith("'") || !raw.endsWith("'")) {
			throw ModCommands.error("Wrap text in single quotes, e.g. '[VIP] ', or use reset.");
		}
		String inner = raw.substring(1, raw.length() - 1);
		String trimmed = inner.strip();
		// Treat [VIP] as a literal tag, even though SNBT accepts it as a one-item list.
		boolean tag = trimmed.matches("\\[[^\\[\\]{}\\\"',]+\\]");
		if (!tag && (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"") || trimmed.startsWith("'"))) {
			if (!rules.richText()) {
				throw ModCommands.error("Text components are turned off on this server. Use plain text"
					+ (rules.formattingCodes() ? " with & codes." : "."));
			}
			var reader = new StringReader(trimmed);
			var parsed = parser.parse(reader);
			if (reader.canRead()) {
				throw ModCommands.error("Unexpected text after component.");
			}
			return parsed;
		}
		var result = Component.empty();
		Style style = Style.EMPTY;
		int start = 0;
		for (int i = 0; rules.formattingCodes() && i + 1 < inner.length(); i++) {
			if (inner.charAt(i) != '&') {
				continue;
			}
			var code = ChatFormatting.getByCode(inner.charAt(i + 1));
			if (code == null) {
				continue;
			}
			result.append(Component.literal(inner.substring(start, i)).setStyle(style));
			style = style.applyLegacyFormat(code);
			start = ++i + 1;
		}
		return result.append(Component.literal(inner.substring(start)).setStyle(style));
	}

	/** Applies the rules that only the finished text can show, after selectors and scores are filled in. */
	public static void check(Component text, Rules rules) throws CommandSyntaxException {
		if (!rules.obfuscated() && text.visit((style, part) -> style.isObfuscated() && !part.isEmpty() ? Optional.of(true) : Optional.empty(), Style.EMPTY).isPresent()) {
			throw ModCommands.error("Obfuscated text is turned off on this server.");
		}
		int length = text.getString().length();
		if (length > rules.maxLength()) {
			throw ModCommands.error("That is " + length + " characters. At most " + rules.maxLength() + " are allowed.");
		}
	}

	public static int apply(Scoreboard board, String name, String id, String command, boolean confirmed, boolean mayLeaveTeams,
					 Consumer<PlayerTeam> edit, Consumer<Component> reply) throws CommandSyntaxException {
		var current = board.getPlayersTeam(name);
		var target = board.getPlayerTeam(id);
		if (target != null && target.getPlayers().stream().anyMatch(member -> !name.equals(member))) {
			throw ModCommands.error("Your personal team contains another player. Contact an operator.");
		}
		if (current != null && current != target) {
			if (!mayLeaveTeams) {
				throw ModCommands.error("You are in team " + current.getName() + ". On this server, name colors can't take you out of it.");
			}
			if (!confirmed) {
				reply.accept(Component.literal("Leave team " + current.getName() + " and run /" + command + "? ")
					.append(button("[YES]", command + CONFIRM)).append(" ").append(button("[NO]", DECLINE)));
				return 0;
			}
		}
		if (target == null) {
			target = board.addPlayerTeam(id);
		}
		if (current != target) {
			board.addPlayerToTeam(name, target);
		}
		edit.accept(target);
		reply.accept(Component.literal("Updated ").append(target.getFormattedName(Component.literal(name))));
		return 1;
	}

	static Component button(String label, String command) {
		return Component.literal(label).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
			.withStyle(s -> s.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(command)));
	}
}
