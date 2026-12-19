package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanished players aren't on the locator bar, and nothing is pushed by bumping into them. */
@Mixin(LivingEntity.class)
abstract class VanishLivingMixin {
	@ModifyReturnValue(method = {"isPushable", "isTransmittingWaypoint"}, at = @At("RETURN"))
	private boolean serverutils$notThere(boolean original) {
		return original && !Vanish.isVanished((LivingEntity) (Object) this);
	}
}
