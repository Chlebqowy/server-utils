package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Protected AFK players get no harmful effects. */
@Mixin(LivingEntity.class)
abstract class AfkEffectMixin {
	@ModifyReturnValue(method = "canBeAffected", at = @At("RETURN"))
	private boolean serverutils$noHarmfulEffectsWhenAfk(boolean affected, MobEffectInstance effect) {
		return affected && !Afk.isImmuneTo((LivingEntity) (Object) this, effect);
	}
}
