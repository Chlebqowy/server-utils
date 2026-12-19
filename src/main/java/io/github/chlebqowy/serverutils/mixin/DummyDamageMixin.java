package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chlebqowy.serverutils.Dummies;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.CombatTracker;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The exact damage a target dummy takes: before armor at the start, after armor, enchantments and effects where the
 * combat tracker records it. Unlike Fabric's after-damage event this also sees the killing hit.
 */
@Mixin(LivingEntity.class)
abstract class DummyDamageMixin {
	@Inject(method = "actuallyHurt", at = @At("HEAD"))
	private void serverutils$dummyHitStart(ServerLevel level, DamageSource source, float damage, CallbackInfo ci) {
		Dummies.hurtStart((LivingEntity) (Object) this, source, damage);
	}

	@WrapOperation(method = "actuallyHurt",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/damagesource/CombatTracker;recordDamage(Lnet/minecraft/world/damagesource/DamageSource;F)V"))
	private void serverutils$dummyHitDamage(CombatTracker tracker, DamageSource source, float damage, Operation<Void> original) {
		Dummies.hurtRecorded((LivingEntity) (Object) this, damage);
		original.call(tracker, source, damage);
	}

	@Inject(method = "actuallyHurt", at = @At("TAIL"))
	private void serverutils$dummyHitEnd(ServerLevel level, DamageSource source, float damage, CallbackInfo ci) {
		Dummies.hurtEnd((LivingEntity) (Object) this);
	}
}
