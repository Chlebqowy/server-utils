package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Every mob asks this before and while it targets someone. */
@Mixin(Player.class)
abstract class AfkHiddenMixin {
	@ModifyReturnValue(method = "canBeSeenAsEnemy", at = @At("RETURN"))
	private boolean serverutils$hideAfk(boolean visible) {
		return visible && !Afk.isHiddenFromMobs((Player) (Object) this);
	}
}
