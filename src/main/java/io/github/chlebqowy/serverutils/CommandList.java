package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** {@code /commands}: this mod's commands that whoever asks may use. Changelog messages on join point to it. */
public final class CommandList {
	public static final String NAME = "commands";
	/** Every option of the {@code commands} config section, with what its command does. */
	public static final Map<Config.Option<Access>, String> SUMMARIES = new LinkedHashMap<>();

	static {
		SUMMARIES.put(Config.COMMANDS_COMMAND, "This list");
		SUMMARIES.put(Config.CHUNKLOAD_COMMAND, "Keep chunks loaded while nobody is there");
		SUMMARIES.put(Config.NAMECOLOR_COMMAND, "Change the color of your name");
		SUMMARIES.put(Config.PREFIX_COMMAND, "Text before your name");
		SUMMARIES.put(Config.SUFFIX_COMMAND, "Text after your name");
		SUMMARIES.put(Config.SMALLCAPS_COMMAND, "Turn text into small caps to copy");
		SUMMARIES.put(Config.AFK_COMMAND, "Mark yourself AFK until you do something");
		SUMMARIES.put(Config.PLAYTIME_COMMAND, "How long you and others have played");
		SUMMARIES.put(Config.DUMMY_COMMAND, "A target dummy that shows your damage");
		SUMMARIES.put(Config.DUEL_COMMAND, "Fight someone without losing your items");
		SUMMARIES.put(Config.BOATMOBILE_COMMAND, "Ten stacked boats that drive fast and fly");
		SUMMARIES.put(Config.PLAYERVOTE_COMMAND, "Start a vote among all players");
		SUMMARIES.put(Config.ADMINVOTE_COMMAND, "Start a vote among admins");
		SUMMARIES.put(Config.PERM_EFFECT_COMMAND, "Give effects that last forever");
		SUMMARIES.put(Config.INVSEE_COMMAND, "Open a player's inventory");
		SUMMARIES.put(Config.ENDERSEE_COMMAND, "Open a player's ender chest");
		SUMMARIES.put(Config.VANISH_COMMAND, "Seem offline while you walk around unseen");
		SUMMARIES.put(Config.VIEWPLAYER_COMMAND, "Vanish and see what a player sees");
	}

	private CommandList() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal(NAME).requires(source -> ModCommands.allows(source, Config.COMMANDS_COMMAND))
			.executes(c -> {
				Component list = describe(c.getSource());
				c.getSource().sendSuccess(() -> list, false);
				return 1;
			}));
	}

	public static Component describe(CommandSourceStack source) {
		MutableComponent list = ModCommands.title("Commands you can use");
		SUMMARIES.forEach((option, summary) -> {
			if (ModCommands.allows(source, option)) {
				ModCommands.helpLine(list, option.key, summary);
			}
		});
		if (ModCommands.isAdmin(source)) {
			ModCommands.helpLine(list, ConfigCommand.NAME, "Every setting, the admin log and the changelog");
		}
		return list.append(Component.literal("\nClick one to fill it in.").withStyle(ChatFormatting.GRAY));
	}

	static Component button() {
		return ModCommands.button("Your commands", NAME, true);
	}
}
