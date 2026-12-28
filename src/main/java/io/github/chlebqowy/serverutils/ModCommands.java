package io.github.chlebqowy.serverutils;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;

/** Who may use what, and the chat styling every command shares: gold titles, aqua commands, gray details. */
public final class ModCommands {
	private static final Identifier ADMIN_PERMISSION = Identifier.fromNamespaceAndPath(ServerUtils.ID, "admin");

	private ModCommands() {
	}

	/** Operators of the configured level, or whoever a permission mod gives {@code serverutils:admin}. */
	public static boolean isAdmin(CommandSourceStack source) {
		return source.checkPermission(ADMIN_PERMISSION, PermissionLevel.byId(Config.ADMIN_LEVEL.get()));
	}

	/**
	 * Whether the source may use the command that this {@code commands} option is for. Permission mods can grant
	 * {@code serverutils:command.<name>} to more players, or take it away, unless the command is disabled.
	 */
	public static boolean allows(CommandSourceStack source, Config.Option<Access> command) {
		if (command == Config.BOATMOBILE_COMMAND && !Boatmobile.isOwner(source.getEntity())) {
			return false;
		}
		Identifier node = Identifier.fromNamespaceAndPath(ServerUtils.ID, "command." + command.key);
		return switch (command.get()) {
			case DISABLED -> false;
			case ADMIN -> isAdmin(source) || source.checkPermission(node, false);
			case ALL -> source.checkPermission(node, true);
		};
	}

	/** Clients only know the commands they were allowed to use when they last got this list. */
	public static void resendCommands(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			server.getCommands().sendCommands(player);
		}
	}

	public static CommandSyntaxException error(String message) {
		return new SimpleCommandExceptionType(Component.literal(message)).create();
	}

	public static MutableComponent title(String text) {
		return Component.empty().append(Component.literal(text).withStyle(ChatFormatting.GOLD));
	}

	public static void helpLine(MutableComponent message, String command, String description) {
		message.append("\n").append(Component.literal("/" + command).withStyle(style -> style
				.withColor(ChatFormatting.AQUA)
				.withClickEvent(new ClickEvent.SuggestCommand("/" + command.replaceAll(" [<\\[].*", " ")))))
			.append(Component.literal(" - " + description).withStyle(ChatFormatting.GRAY));
	}

	/** Buttons that can't be undone or need more input only fill in the chat box. */
	public static Component button(String label, String command, boolean runNow, ChatFormatting color, String hover) {
		ClickEvent click = runNow ? new ClickEvent.RunCommand(command) : new ClickEvent.SuggestCommand("/" + command);
		return Component.literal("[" + label + "]").withStyle(style -> style
			.withColor(color)
			.withClickEvent(click)
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
	}

	public static Component button(String label, String command, boolean runNow) {
		return button(label, command, runNow, ChatFormatting.AQUA, runNow ? "Click to run" : "Click to fill in the chat box");
	}
}
