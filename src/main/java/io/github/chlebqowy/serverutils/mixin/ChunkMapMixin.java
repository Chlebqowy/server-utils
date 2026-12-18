package io.github.chlebqowy.serverutils.mixin;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.FakePlayers;
import java.util.List;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@Shadow
	private boolean playerIsCloseEnoughForSpawning(ServerPlayer player, ChunkPos pos) {
		throw new AssertionError();
	}

	/** Chunks within 128 blocks of a fake player take part in natural spawning. */
	@ModifyReturnValue(method = "anyPlayerCloseEnoughForSpawningInternal", at = @At("RETURN"))
	private boolean serverutils$orFakePlayerClose(boolean playerClose, ChunkPos pos) {
		return playerClose || FakePlayers.in(level).stream().anyMatch(marker -> playerIsCloseEnoughForSpawning(marker, pos));
	}

	/** This list is only used for the per-player mob caps, so fake players get their own cap like real ones. */
	@ModifyReturnValue(method = "getPlayersCloseForSpawning", at = @At("RETURN"))
	private List<ServerPlayer> serverutils$addFakePlayers(List<ServerPlayer> players, ChunkPos pos) {
		if (FakePlayers.in(level).isEmpty()) {
			return players;
		}
		ImmutableList.Builder<ServerPlayer> all = ImmutableList.<ServerPlayer>builder().addAll(players);
		FakePlayers.in(level).stream().filter(marker -> playerIsCloseEnoughForSpawning(marker, pos)).forEach(all::add);
		return all.build();
	}
}
