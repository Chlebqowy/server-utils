package io.github.chlebqowy.serverutils;

import com.mojang.authlib.GameProfile;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The fake players of active chunkloads. They are never added to a world or player list: the mixins only show
 * them to natural spawning, mob caps, despawning and spawner blocks. Server thread only.
 */
public final class FakePlayers {
	private static final Map<ServerLevel, List<Marker>> BY_LEVEL = new IdentityHashMap<>();

	private FakePlayers() {
	}

	public static List<Marker> in(ServerLevel level) {
		return BY_LEVEL.getOrDefault(level, List.of());
	}

	static void set(ServerLevel level, List<Vec3> positions) {
		if (in(level).stream().map(Marker::position).toList().equals(positions)) {
			return;
		}

		BY_LEVEL.put(level, positions.stream().map(position -> new Marker(level, position)).toList());
		LongSet chunks = new LongOpenHashSet();
		for (Vec3 position : positions) {
			chunks.add(ChunkPos.pack(SectionPos.blockToSectionCoord(position.x), SectionPos.blockToSectionCoord(position.z)));
		}
		((SpawnSources) level.getChunkSource().chunkMap.getDistanceManager()).serverutils$setFakePlayerChunks(chunks);
	}

	static void clear() {
		BY_LEVEL.clear();
	}

	/** The fake player nearest to the position if it is nearer than {@code realPlayer}, else {@code realPlayer}. */
	public static @Nullable Player nearest(ServerLevel level, double x, double y, double z, @Nullable Player realPlayer) {
		Player nearest = realPlayer;
		double best = realPlayer == null ? Double.MAX_VALUE : realPlayer.distanceToSqr(x, y, z);
		for (Marker marker : in(level)) {
			double distance = marker.distanceToSqr(x, y, z);
			if (distance < best) {
				best = distance;
				nearest = marker;
			}
		}
		return nearest;
	}

	/** Implemented by {@code DistanceManager}: chunks that count as having a player in them for natural spawning only. */
	public interface SpawnSources {
		void serverutils$setFakePlayerChunks(LongSet chunks);
	}

	/** A player object that only serves as a position, because the spawning code works with players. */
	public static final class Marker extends FakePlayer {
		// Shared by all markers, so the server caches at most one set of (empty) stats and advancements for them.
		private static final GameProfile PROFILE = new GameProfile(UUID.fromString("5b0f5c1e-3c0b-4d43-9d5c-6c1f2f0a7e11"), "[Chunkload]");

		private Marker(ServerLevel level, Vec3 position) {
			super(level, PROFILE);
			setPosRaw(position.x, position.y, position.z);
		}

		@Override
		public boolean isSpectator() {
			return false;
		}
	}
}
