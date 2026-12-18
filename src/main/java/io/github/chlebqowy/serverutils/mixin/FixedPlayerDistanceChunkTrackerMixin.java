package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.FakePlayers;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.server.level.DistanceManager$FixedPlayerDistanceChunkTracker")
abstract class FixedPlayerDistanceChunkTrackerMixin implements FakePlayers.SpawnSources {
	@Unique
	private LongSet serverutils$fakePlayerChunks = LongSets.EMPTY_SET;

	@Override
	public void serverutils$setFakePlayerChunks(LongSet chunks) {
		serverutils$fakePlayerChunks = chunks;
	}

	@ModifyReturnValue(method = "havePlayer", at = @At("RETURN"))
	private boolean serverutils$orFakePlayer(boolean havePlayer, long chunk) {
		return havePlayer || serverutils$fakePlayerChunks.contains(chunk);
	}
}
