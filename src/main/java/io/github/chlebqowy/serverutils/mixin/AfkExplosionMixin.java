package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Explosions neither hurt nor push protected AFK players. */
@Mixin(Entity.class)
abstract class AfkExplosionMixin {
	@ModifyReturnValue(method = "ignoreExplosion", at = @At("RETURN"))
	private boolean serverutils$ignoreWhenAfk(boolean ignored) {
		return ignored || Afk.ignoresExplosions((Entity) (Object) this);
	}
}
