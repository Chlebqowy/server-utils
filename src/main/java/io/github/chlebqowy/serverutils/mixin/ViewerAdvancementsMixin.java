package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.ViewPlayer;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Following someone into the Nether must not earn the advancement, which would also announce the viewer in chat. */
@Mixin(PlayerAdvancements.class)
abstract class ViewerAdvancementsMixin {
	@Shadow
	private ServerPlayer player;

	@Inject(method = "award", at = @At("HEAD"), cancellable = true)
	private void serverutils$notWhileViewing(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
		if (ViewPlayer.isAway(player)) {
			cir.setReturnValue(false);
		}
	}
}
