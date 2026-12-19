package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The server list, and the count for old clients and the query protocol, leave out vanished players. */
@Mixin(MinecraftServer.class)
abstract class VanishServerStatusMixin {
	@ModifyExpressionValue(
		method = "buildPlayerStatus",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;")
	)
	private List<ServerPlayer> serverutils$hideFromStatus(List<ServerPlayer> players) {
		return Vanish.visible(players);
	}

	@ModifyReturnValue(method = "getPlayerCount", at = @At("RETURN"))
	private int serverutils$hideFromCount(int count) {
		return Math.max(0, count - Vanish.names().size());
	}
}
