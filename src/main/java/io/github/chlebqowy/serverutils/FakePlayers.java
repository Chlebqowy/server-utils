package io.github.chlebqowy.serverutils;

import com.mojang.authlib.GameProfile;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The fake players of active chunkloads. They are never added to a world or player list: the mixins only show
 * them to natural spawning, mob caps, despawning and spawner blocks, and only for the chunks of their own
 * chunkload, except that mobs anywhere can despawn because of them. Server thread only.
 */
public final class FakePlayers {
	private static final Map<ServerLevel, List<Marker>> BY_LEVEL = new IdentityHashMap<>();

	private FakePlayers() {
	}

	public static List<Marker> in(ServerLevel level) {
		return BY_LEVEL.getOrDefault(level, List.of());
	}

	/** The fake players whose chunkload has this chunk. */
	public static Stream<Marker> covering(ServerLevel level, ChunkPos chunk) {
		return covering(level, chunk.pack());
	}

	private static Stream<Marker> covering(ServerLevel level, long chunk) {
		return in(level).stream().filter(marker -> marker.spot.chunks().contains(chunk));
	}

	static void set(ServerLevel level, List<Spot> spots) {
		if (in(level).stream().map(marker -> marker.spot).toList().equals(spots)) {
			return;
		}

		BY_LEVEL.put(level, spots.stream().map(spot -> new Marker(level, spot)).toList());
		LongSet chunks = new LongOpenHashSet();
		for (Spot spot : spots) {
			chunks.add(chunkAt(spot.position().x, spot.position().z));
		}
		((SpawnSources) level.getChunkSource().chunkMap.getDistanceManager()).serverutils$setFakePlayerChunks(chunks);
	}

	static void clear() {
		BY_LEVEL.clear();
	}

	private static long chunkAt(double x, double z) {
		return ChunkPos.pack(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
	}

	/**
	 * The nearest fake player that covers the position's chunk if it is nearer than {@code realPlayer}, else
	 * {@code realPlayer}.
	 */
	public static @Nullable Player nearest(ServerLevel level, double x, double y, double z, @Nullable Player realPlayer) {
		if (in(level).isEmpty()) {
			return realPlayer;
		}
		Player nearest = realPlayer;
		double best = realPlayer == null ? Double.MAX_VALUE : realPlayer.distanceToSqr(x, y, z);
		for (Marker marker : covering(level, chunkAt(x, z)).toList()) {
			double distance = marker.distanceToSqr(x, y, z);
			if (distance < best) {
				best = distance;
				nearest = marker;
			}
		}
		return nearest;
	}

	/**
	 * The player that decides whether a mob despawns. With nobody online, mobs outside the fake players' chunkloads would
	 * never go away, yet they count for the mob cap of the whole dimension and would end all spawning. So any fake
	 * player lets them despawn, as any real one would, but it doesn't keep them active.
	 */
	public static @Nullable Player nearestForDespawn(ServerLevel level, Mob mob, @Nullable Player realPlayer) {
		Player nearest = nearest(level, mob.getX(), mob.getY(), mob.getZ(), realPlayer);
		if (nearest != null) {
			return nearest;
		}
		int keepDistance = mob.getType().getCategory().getNoDespawnDistance();
		return in(level).stream().min(Comparator.comparingDouble(marker -> marker.distanceToSqr(mob)))
			.filter(marker -> marker.distanceToSqr(mob) >= keepDistance * keepDistance).orElse(null);
	}

	/** Implemented by {@code DistanceManager}: chunks that count as having a player in them for natural spawning only. */
	public interface SpawnSources {
		void serverutils$setFakePlayerChunks(LongSet chunks);
	}

	/** Where a fake player stands, and the chunks of its chunkload, the only ones it counts for. */
	record Spot(Vec3 position, LongSet chunks) {
	}

	/** A player object that only serves as a position, because the spawning code works with players. */
	public static final class Marker extends FakePlayer {
		// Shared by all markers, so the server caches at most one set of (empty) stats and advancements for them.
		private static final GameProfile PROFILE = new GameProfile(UUID.fromString("5b0f5c1e-3c0b-4d43-9d5c-6c1f2f0a7e11"), "[Chunkload]");

		private final Spot spot;

		private Marker(ServerLevel level, Spot spot) {
			super(level, PROFILE);
			this.spot = spot;
			setPosRaw(spot.position().x, spot.position().y, spot.position().z);
		}

		@Override
		public boolean isSpectator() {
			return false;
		}
	}
}
