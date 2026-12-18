package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chlebqowy.serverutils.FakePlayers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Mob.class)
abstract class MobMixin {
	/**
	 * Distance to the nearest player decides here whether a mob despawns, and whether its idle timer resets.
	 * Mobs stop wandering around once that timer runs up, so this is also what keeps them moving.
	 */
	@ModifyExpressionValue(
		method = "checkDespawn",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getNearestPlayer(Lnet/minecraft/world/entity/Entity;D)Lnet/minecraft/world/entity/player/Player;"
		)
	)
	private @Nullable Player serverutils$orNearerFakePlayer(@Nullable Player player) {
		Mob mob = (Mob) (Object) this;
		return mob.level() instanceof ServerLevel level
			? FakePlayers.nearest(level, mob.getX(), mob.getY(), mob.getZ(), player)
			: player;
	}
}
