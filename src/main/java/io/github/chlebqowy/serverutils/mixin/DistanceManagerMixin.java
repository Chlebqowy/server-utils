package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.FakePlayers;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the tracker for natural spawning learns about fake players; the one that loads chunks around players does not. */
@Mixin(DistanceManager.class)
abstract class DistanceManagerMixin implements FakePlayers.SpawnSources {
	@Shadow
	@Final
	private Long2ObjectMap<ObjectSet<ServerPlayer>> playersPerChunk;

	@Shadow
	@Final
	private DistanceManager.FixedPlayerDistanceChunkTracker naturalSpawnChunkCounter;

	@Unique
	private LongSet serverutils$fakePlayerChunks = LongSets.EMPTY_SET;

	@Override
	public void serverutils$setFakePlayerChunks(LongSet chunks) {
		LongSet before = serverutils$fakePlayerChunks;
		serverutils$fakePlayerChunks = chunks;
		((FakePlayers.SpawnSources) naturalSpawnChunkCounter).serverutils$setFakePlayerChunks(chunks);

		for (long chunk : before) {
			if (!chunks.contains(chunk) && !playersPerChunk.containsKey(chunk)) {
				naturalSpawnChunkCounter.update(chunk, Integer.MAX_VALUE, false);
			}
		}
		for (long chunk : chunks) {
			naturalSpawnChunkCounter.update(chunk, 0, true);
		}
	}

	/** Vanilla just told the tracker that the chunk is empty, which is wrong if a fake player is still there. */
	@Inject(method = "removePlayer", at = @At("TAIL"))
	private void serverutils$keepFakePlayer(SectionPos pos, ServerPlayer player, CallbackInfo ci) {
		long chunk = pos.chunk().pack();
		if (serverutils$fakePlayerChunks.contains(chunk)) {
			naturalSpawnChunkCounter.update(chunk, 0, true);
		}
	}
}
