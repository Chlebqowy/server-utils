package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.Dummies;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Target dummies and their damage numbers are only sent to their owner: other clients never know they exist. */
@Mixin(Entity.class)
abstract class DummyVisibilityMixin {
	@Inject(method = "broadcastToPlayer", at = @At("HEAD"), cancellable = true)
	private void serverutils$onlyOwnerSeesDummy(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
		UUID owner = Dummies.ownerOf((Entity) (Object) this);
		if (owner != null && !owner.equals(player.getUUID())) {
			cir.setReturnValue(false);
		}
	}
}
