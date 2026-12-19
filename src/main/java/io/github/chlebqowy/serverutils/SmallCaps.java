package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.text.Normalizer;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/**
 * {@code /smallcaps <text>}: the text in ꜱᴍᴀʟʟ ᴄᴀᴘꜱ, to copy with a click. Minecraft has no small caps style, so these
 * are look-alike Unicode letters, all of them in the game's own font. There is none for x, and q is an o with a tail.
 */
public final class SmallCaps {
	private static final String LETTERS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
	private static final String FORMATTING_CODES = "0123456789abcdefklmnor";

	private SmallCaps() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("smallcaps").requires(source -> ModCommands.allows(source, Config.SMALLCAPS_COMMAND))
			.executes(c -> {
				var help = ModCommands.title("Small caps");
				ModCommands.helpLine(help, "smallcaps <text>", "Turns text into " + convert("small caps") + " to copy");
				c.getSource().sendSuccess(() -> help, false);
				return 1;
			})
			.then(argument("text", StringArgumentType.greedyString()).executes(c -> {
				Component message = describe(convert(StringArgumentType.getString(c, "text")));
				c.getSource().sendSuccess(() -> message, false);
				return 1;
			})));
	}

	public static Component describe(String converted) {
		return Component.empty().append(converted).append(" ")
			.append(Component.literal("[Copy]").withStyle(ChatFormatting.AQUA))
			.withStyle(style -> style
				.withClickEvent(new ClickEvent.CopyToClipboard(converted))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy"))));
	}

	/** Accents are dropped, since no small caps have them. Codes like &6 stay, so the result works in /prefix. */
	public static String convert(String text) {
		StringBuilder result = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char letter = text.charAt(i);
			if (letter == '&' && i + 1 < text.length() && FORMATTING_CODES.indexOf(text.charAt(i + 1)) >= 0) {
				result.append(letter).append(text.charAt(++i));
				continue;
			}
			char plain = Character.toLowerCase(Normalizer.normalize(String.valueOf(letter), Normalizer.Form.NFD).charAt(0));
			if (plain == 'ł') {
				plain = 'l'; // Not an accent to Unicode
			}
			result.append(plain >= 'a' && plain <= 'z' ? LETTERS.charAt(plain - 'a') : letter);
		}
		return result.toString();
	}
}
