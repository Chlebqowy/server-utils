package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.Dummies;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Projectiles never stop at a target dummy, so nobody can hide behind one; a copy of the projectile hits it instead
 * (see {@link Dummies#projectilePassing}).
 */
@Mixin(Projectile.class)
abstract class DummyProjectileMixin implements Dummies.ProjectileHit {
	@Shadow
	protected abstract void onHitEntity(EntityHitResult hit);

	@Override
	public void serverutils$onHitEntity(EntityHitResult hit) {
		onHitEntity(hit);
	}

	@Inject(method = "canHitEntity", at = @At("HEAD"), cancellable = true)
	private void serverutils$throughDummies(Entity target, CallbackInfoReturnable<Boolean> cir) {
		if (Dummies.isDummy(target)) {
			Dummies.projectilePassing((Projectile) (Object) this, target);
			cir.setReturnValue(false);
		}
	}
}
