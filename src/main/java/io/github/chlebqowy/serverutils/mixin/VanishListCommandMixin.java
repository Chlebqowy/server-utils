package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.List;
import net.minecraft.server.commands.ListPlayersCommand;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** {@code /list} leaves out vanished players. */
@Mixin(ListPlayersCommand.class)
abstract class VanishListCommandMixin {
	@ModifyExpressionValue(
		method = "format",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;")
	)
	private static List<ServerPlayer> serverutils$hideViewers(List<ServerPlayer> players) {
		return Vanish.visible(players);
	}
}
