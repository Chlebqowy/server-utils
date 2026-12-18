package io.github.chlebqowy.serverutils;

import net.minecraft.ChatFormatting;

/** Who may use a command. Set per command in the {@code commands} config section. */
public enum Access {
	DISABLED("disabled", ChatFormatting.RED),
	ADMIN("admin", ChatFormatting.YELLOW),
	ALL("all", ChatFormatting.GREEN);

	public final String key;
	public final ChatFormatting color;

	Access(String key, ChatFormatting color) {
		this.key = key;
		this.color = color;
	}

	@Override
	public String toString() {
		return key;
	}
}
