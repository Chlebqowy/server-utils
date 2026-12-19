package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.Vanish;
import io.github.chlebqowy.serverutils.ViewPlayer;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** An advancement would announce a vanished player in chat, and following someone into the Nether must not earn one. */
@Mixin(PlayerAdvancements.class)
abstract class VanishAdvancementsMixin {
	@Shadow
	private ServerPlayer player;

	@Inject(method = "award", at = @At("HEAD"), cancellable = true)
	private void serverutils$notWhileViewing(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
		if (ViewPlayer.isAway(player) || Vanish.isVanished(player)) {
			cir.setReturnValue(false);
		}
	}
}
