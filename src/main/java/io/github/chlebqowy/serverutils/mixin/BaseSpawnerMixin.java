package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.FakePlayers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BaseSpawner.class)
abstract class BaseSpawnerMixin {
	@Shadow
	private int requiredPlayerRange;

	/** Spawner blocks run while the fake player of their own chunkload is in range. */
	@ModifyReturnValue(method = "isNearPlayer", at = @At("RETURN"))
	private boolean serverutils$orNearFakePlayer(boolean nearPlayer, Level level, BlockPos pos) {
		if (nearPlayer || !(level instanceof ServerLevel serverLevel)) {
			return nearPlayer;
		}
		Vec3 center = Vec3.atCenterOf(pos);
		return FakePlayers.covering(serverLevel, ChunkPos.containing(pos))
			.anyMatch(marker -> marker.distanceToSqr(center) < requiredPlayerRange * requiredPlayerRange);
	}
}
