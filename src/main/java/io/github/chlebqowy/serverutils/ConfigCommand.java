package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/**
 * {@code /server-utils [section] [option] [value]}: the one admin command for every setting.
 * A change applies at once and is saved, so nothing needs a restart or reload.
 */
public final class ConfigCommand {
	static final String NAME = "server-utils";

	private ConfigCommand() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		LiteralArgumentBuilder<CommandSourceStack> root = literal(NAME).requires(ModCommands::isAdmin).executes(c -> overview(c.getSource()))
			.then(literal("version")
				.executes(c -> showVersion(c.getSource(), Changelog.version()))
				.then(argument("release", StringArgumentType.word())
					.suggests((c, builder) -> SharedSuggestionProvider.suggest(Changelog.releases().stream().map(Changelog.Release::version), builder))
					.executes(c -> showVersion(c.getSource(), StringArgumentType.getString(c, "release")))))
			.then(literal("log")
				.executes(c -> showLog(c.getSource(), 50))
				.then(argument("lines", IntegerArgumentType.integer(1, 1000)).executes(c -> showLog(c.getSource(), IntegerArgumentType.getInteger(c, "lines")))));
		for (Config.Section section : Config.Section.values()) {
			LiteralArgumentBuilder<CommandSourceStack> node = literal(section.key).executes(c -> showSection(c.getSource(), section));
			section.options().forEach(option -> node.then(optionCommand(option)));
			root.then(node);
		}
		dispatcher.register(root);
	}

	private static <T> LiteralArgumentBuilder<CommandSourceStack> optionCommand(Config.Option<T> option) {
		LiteralArgumentBuilder<CommandSourceStack> node = literal(option.key).executes(c -> showOption(c.getSource(), option));
		if (!option.choices.isEmpty()) {
			for (T choice : option.choices) {
				node.then(literal(choice.toString()).executes(c -> set(c.getSource(), option, choice)));
			}
		} else if (option.type == Boolean.class) {
			node.then(argument("value", BoolArgumentType.bool())
				.executes(c -> set(c.getSource(), option, option.type.cast(BoolArgumentType.getBool(c, "value")))));
		} else {
			node.then(argument("value", IntegerArgumentType.integer(option.min, option.max))
				.executes(c -> set(c.getSource(), option, option.type.cast(IntegerArgumentType.getInteger(c, "value")))));
		}
		return node;
	}

	private static int overview(CommandSourceStack source) {
		MutableComponent message = ModCommands.title(ServerUtils.NAME + " config");
		for (Config.Section section : Config.Section.values()) {
			message.append("\n").append(Component.literal(section.key).withStyle(style -> style
					.withColor(ChatFormatting.AQUA)
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to show")))
					.withClickEvent(new ClickEvent.RunCommand(NAME + " " + section.key))))
				.append(Component.literal(" - " + section.description).withStyle(ChatFormatting.GRAY));
		}
		message.append(Component.literal("\nChanges apply at once. /" + NAME + " <section> <option> <value>").withStyle(ChatFormatting.GRAY));
		message.append(Component.literal("\n/" + NAME + " log [lines] shows what admins did").withStyle(ChatFormatting.GRAY));
		source.sendSuccess(() -> message, false);
		return 1;
	}

	private static int showSection(CommandSourceStack source, Config.Section section) {
		MutableComponent message = ModCommands.title(ServerUtils.NAME + " config: " + section.key)
			.append(Component.literal("\n" + section.description).withStyle(ChatFormatting.GRAY));
		section.options().forEach(option -> message.append("\n").append(optionLine(option)));
		source.sendSuccess(() -> message, false);
		return section.options().size();
	}

	private static <T> int showOption(CommandSourceStack source, Config.Option<T> option) {
		MutableComponent message = optionLine(option).append(Component.literal("\n" + option.description).withStyle(ChatFormatting.GRAY));
		if (!option.choices.isEmpty() || option.type == Boolean.class) {
			message.append("\n");
			Iterable<?> values = option.choices.isEmpty() ? java.util.List.of(true, false) : option.choices;
			for (Object value : values) {
				message.append(ModCommands.button(value.toString(), NAME + " " + option.section.key + " " + option.key + " " + value, true,
					value.equals(option.get()) ? ChatFormatting.WHITE : ChatFormatting.AQUA, "Set to " + value)).append(" ");
			}
		}
		source.sendSuccess(() -> message, false);
		return 1;
	}

	/** The last lines of logs/server-utils-admin.log, oldest first. */
	/** The installed version, one release's changelog, and buttons for every other release. */
	private static int showVersion(CommandSourceStack source, String version) throws CommandSyntaxException {
		String installed = Changelog.version();
		Changelog.Release release = Changelog.release(version)
			.orElseThrow(() -> ModCommands.error(version.equals(installed) ? "The changelog has no entry for " + version + "." : "No release " + version + "."));
		MutableComponent message = ModCommands.title(ServerUtils.NAME + " " + installed)
			.append(Component.literal(" for Minecraft " + SharedConstants.getCurrentVersion().name()).withStyle(ChatFormatting.GRAY))
			.append("\n").append(Changelog.describe(release));
		MutableComponent others = Component.literal("\nReleases: ").withStyle(ChatFormatting.GRAY);
		for (Changelog.Release other : Changelog.releases()) {
			others.append(other.version().equals(version)
				? Component.literal("[" + other.version() + "]").withStyle(ChatFormatting.GOLD)
				: ModCommands.button(other.version(), NAME + " version " + other.version(), true)).append(" ");
		}
		source.sendSuccess(() -> message.append(others), false);
		return 1;
	}

	private static int showLog(CommandSourceStack source, int lines) throws CommandSyntaxException {
		java.util.List<String> tail;
		try {
			tail = AdminLog.tail(lines);
		} catch (IOException e) {
			throw ModCommands.error("Could not read the admin log: " + e.getMessage());
		}
		MutableComponent message = ModCommands.title("Admin log, last " + tail.size() + (tail.size() == 1 ? " line" : " lines"));
		if (tail.isEmpty()) {
			message.append(Component.literal("\nNothing yet." + (Config.ADMIN_LOG.get() ? "" : " general admin-log is off.")).withStyle(ChatFormatting.GRAY));
		}
		for (String line : tail) {
			int split = line.indexOf(' ', line.indexOf(' ') + 1);
			message.append("\n").append(Component.literal(split < 0 ? "" : line.substring(0, split + 1)).withStyle(ChatFormatting.GRAY))
				.append(Component.literal(split < 0 ? line : line.substring(split + 1)));
		}
		source.sendSuccess(() -> message, false);
		return tail.size();
	}

	private static MutableComponent optionLine(Config.Option<?> option) {
		MutableComponent key = Component.literal(option.key).withStyle(style -> style
			.withColor(ChatFormatting.AQUA)
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(option.description)))
			.withClickEvent(new ClickEvent.SuggestCommand("/" + NAME + " " + option.section.key + " " + option.key + " ")));
		Object value = option.get();
		MutableComponent shown = Component.literal(value.toString());
		if (value instanceof Access access) {
			shown.withStyle(access.color);
		}
		boolean isDefault = value.equals(option.defaultValue);
		return Component.empty().append(key).append(" = ").append(shown)
			.append(Component.literal(isDefault ? "" : " (default: " + option.defaultValue + ")").withStyle(ChatFormatting.GRAY));
	}

	private static <T> int set(CommandSourceStack source, Config.Option<T> option, T value) throws CommandSyntaxException {
		option.set(value);
		ServerUtils.applyConfig(source.getServer());
		try {
			Config.save();
		} catch (IOException e) {
			ServerUtils.LOGGER.error("Could not save the config", e);
			throw ModCommands.error(option.id() + " is now " + value + ", but only until the next restart: the config file could not be saved (see the log).");
		}
		AdminLog.log(source, "set " + option.id() + " to " + value);
		source.sendSuccess(() -> Component.literal(ServerUtils.NAME + ": " + option.id() + " is now " + value + "."), true);
		return 1;
	}
}
