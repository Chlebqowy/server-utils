package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Nights are skipped without vanished players, and the count of sleeping players leaves them out. */
@Mixin(SleepStatus.class)
abstract class VanishSleepMixin {
	@ModifyExpressionValue(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
	private boolean serverutils$dontCount(boolean spectator, @Local ServerPlayer player) {
		return spectator || Vanish.isVanished(player);
	}
}
