package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	/** Vanilla sends no tab list name, so the client shows the team-formatted name. AFK players get a name with [AFK]. */
	@ModifyReturnValue(method = "getTabListDisplayName", at = @At("RETURN"))
	private @Nullable Component serverutils$afkTag(@Nullable Component name) {
		Component afk = Afk.tabListName((ServerPlayer) (Object) this);
		return afk != null ? afk : name;
	}
}
