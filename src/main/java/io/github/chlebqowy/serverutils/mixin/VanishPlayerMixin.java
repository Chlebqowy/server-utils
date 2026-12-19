package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Projectiles fly through vanished players, mobs ignore them and they leave items alone. */
@Mixin(Player.class)
abstract class VanishPlayerMixin {
	@ModifyReturnValue(method = {"isPickable", "canBeSeenAsEnemy"}, at = @At("RETURN"))
	private boolean serverutils$notThere(boolean original) {
		return original && !Vanish.isVanished((Player) (Object) this);
	}

	@Inject(method = "touch", at = @At("HEAD"), cancellable = true)
	private void serverutils$leaveItems(Entity entity, CallbackInfo ci) {
		if (Vanish.leavesItems((Player) (Object) this)) {
			ci.cancel();
		}
	}
}
