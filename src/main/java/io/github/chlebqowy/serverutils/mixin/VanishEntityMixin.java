package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanished players make no sounds or vibrations and don't set off pressure plates, tripwires or explosions' knockback. */
@Mixin(Entity.class)
abstract class VanishEntityMixin {
	@ModifyReturnValue(method = {"isSilent", "isIgnoringBlockTriggers", "dampensVibrations"}, at = @At("RETURN"))
	private boolean serverutils$unnoticed(boolean original) {
		return original || Vanish.isVanished((Entity) (Object) this);
	}

	@ModifyReturnValue(method = "ignoreExplosion", at = @At("RETURN"))
	private boolean serverutils$noExplosions(boolean original) {
		return original || Config.VANISH_IMMUNE.get() && Vanish.isVanished((Entity) (Object) this);
	}
}
