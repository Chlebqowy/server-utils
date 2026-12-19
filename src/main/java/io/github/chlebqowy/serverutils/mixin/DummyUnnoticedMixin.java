package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Dummies;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Nobody else notices a target dummy: dispensers don't put their armor on it, it is never on the locator bar, and it
 * neither pushes nor is pushed.
 */
@Mixin(LivingEntity.class)
abstract class DummyUnnoticedMixin {
	@ModifyReturnValue(method = {"canEquipWithDispenser", "isTransmittingWaypoint", "isPushable"}, at = @At("RETURN"))
	private boolean serverutils$notADummy(boolean original) {
		return original && !Dummies.isDummy((LivingEntity) (Object) this);
	}

	@Inject(method = "pushEntities", at = @At("HEAD"), cancellable = true)
	private void serverutils$dummyPushesNobody(CallbackInfo ci) {
		if (Dummies.isDummy((LivingEntity) (Object) this)) {
			ci.cancel();
		}
	}
}
