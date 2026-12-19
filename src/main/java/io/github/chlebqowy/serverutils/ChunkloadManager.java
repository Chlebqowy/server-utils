package io.github.chlebqowy.serverutils;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/** Keeps the chunk tickets and fake players of the running server in line with the saved chunkloads. Server thread only. */
public final class ChunkloadManager {
	// Not FLAG_PERSIST: the tickets are put back from our own data on startup.
	private static final TicketType TICKET_TYPE = new TicketType(
		TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE
	);

	// Gives the same level as /forceload: the chunk itself runs fully, its neighbours are only loaded around it.
	private static final int TICKET_RADIUS = ChunkLevel.byStatus(FullChunkStatus.FULL) - ChunkMap.FORCED_TICKET_LEVEL;

	private static @Nullable ChunkloadManager instance;

	private final MinecraftServer server;
	private final ChunkloadStorage storage;
	private final Map<ResourceKey<Level>, LongSet> ticketed = new HashMap<>();
	private boolean needsRefresh;
	private int ticksSinceChestCheck;

	private ChunkloadManager(MinecraftServer server) {
		this.server = server;
		this.storage = server.getDataStorage().computeIfAbsent(ChunkloadStorage.TYPE);
	}

	static void registerTicketType() {
		Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath(ServerUtils.ID, "chunkload"), TICKET_TYPE);
	}

	static void start(MinecraftServer server) {
		instance = new ChunkloadManager(server);
		instance.refresh();
		ServerUtils.LOGGER.info("{} chunkload(s), {} chunk(s) kept loaded", instance.all().size(), instance.ticketedChunkCount());
	}

	static void stop() {
		instance = null;
		FakePlayers.clear();
	}

	public static ChunkloadManager get() {
		if (instance == null) {
			throw new IllegalStateException("The server is not running");
		}
		return instance;
	}

	public static void ifRunning(Consumer<ChunkloadManager> action) {
		if (instance != null) {
			action.accept(instance);
		}
	}

	public static boolean keepsServerAwake() {
		return instance != null && Config.KEEP_SERVER_AWAKE.get() && instance.ticketedChunkCount() > 0;
	}

	public Collection<Chunkload> all() {
		return storage.all();
	}

	public List<Chunkload> ownedBy(UUID owner) {
		return all().stream().filter(chunkload -> chunkload.owner().equals(owner)).toList();
	}

	public @Nullable Chunkload find(String name) {
		return storage.get(name);
	}

	public void put(Chunkload chunkload) {
		storage.put(chunkload);
		refresh();
	}

	public void rename(Chunkload chunkload, String newName) {
		storage.remove(chunkload.name());
		storage.put(chunkload.withName(newName));
	}

	void merge(Chunkload merged, Chunkload source) {
		storage.put(merged);
		storage.remove(source.name());
		refresh();
	}

	public void remove(Chunkload chunkload) {
		storage.remove(chunkload.name());
		refresh();
	}

	public void removeAll(Collection<Chunkload> chunkloads) {
		chunkloads.forEach(chunkload -> storage.remove(chunkload.name()));
		refresh();
	}

	/** Chunks that have a ticket right now, so paused and stopped chunkloads don't count. */
	public int loadedChunkCount() {
		return ticketedChunkCount();
	}

	/** Chunks in the player's chunkloads. One that two of them share counts once. */
	public int chunkCount(UUID owner) {
		return chunkCountWith(owner, null, List.of());
	}

	/** The player's own limit from /chunkload limit, else max-chunks-player. */
	public int playerLimit(UUID owner) {
		return PlayerData.get(server).chunkLimit(owner).orElse(Config.MAX_CHUNKS_PLAYER.get());
	}

	public int chunkCountWith(UUID owner, @Nullable ResourceKey<Level> dimension, List<ChunkPos> extra) {
		Set<DimensionChunk> chunks = new HashSet<>();
		for (Chunkload chunkload : ownedBy(owner)) {
			chunkload.chunks().forEach(pos -> chunks.add(new DimensionChunk(chunkload.dimension(), pos)));
		}
		extra.forEach(pos -> chunks.add(new DimensionChunk(dimension, pos)));
		return chunks.size();
	}

	/** Chunkloads that share at least one chunk with these, and how many. */
	public Map<Chunkload, Integer> overlapping(ResourceKey<Level> dimension, Collection<ChunkPos> chunks, @Nullable Chunkload except) {
		Set<ChunkPos> wanted = new HashSet<>(chunks);
		Map<Chunkload, Integer> overlaps = new java.util.LinkedHashMap<>();
		for (Chunkload other : all()) {
			if (other.dimension() == dimension && (except == null || !other.name().equalsIgnoreCase(except.name()))) {
				int shared = (int) other.chunks().stream().filter(wanted::contains).count();
				if (shared > 0) {
					overlaps.put(other, shared);
				}
			}
		}
		return overlaps;
	}

	/** Chunks of this chunkload that stay loaded anyway, because another active chunkload shares them. */
	public int chunksKeptByOthers(Chunkload chunkload) {
		Set<ChunkPos> kept = new HashSet<>();
		overlapping(chunkload.dimension(), chunkload.chunks(), chunkload).keySet().stream().filter(Chunkload::isActive)
			.forEach(other -> other.chunks().stream().filter(chunkload.chunks()::contains).forEach(kept::add));
		return kept.size();
	}

	/** Chunks in all chunkloads. One that several players load counts once, since it only costs the server once. */
	public int serverChunkCount() {
		return serverChunks().size();
	}

	public int serverChunkCountWith(ResourceKey<Level> dimension, List<ChunkPos> extra) {
		Set<DimensionChunk> chunks = serverChunks();
		extra.forEach(pos -> chunks.add(new DimensionChunk(dimension, pos)));
		return chunks.size();
	}

	private Set<DimensionChunk> serverChunks() {
		Set<DimensionChunk> chunks = new HashSet<>();
		for (Chunkload chunkload : all()) {
			chunkload.chunks().forEach(pos -> chunks.add(new DimensionChunk(chunkload.dimension(), pos)));
		}
		return chunks;
	}

	private int ticketedChunkCount() {
		return ticketed.values().stream().mapToInt(LongSet::size).sum();
	}

	void tick() {
		if (++ticksSinceChestCheck >= Config.CHEST_CHECK_TICKS.get()) {
			ticksSinceChestCheck = 0;
			checkChests();
		}
		if (needsRefresh) {
			refresh();
		}
	}

	/** Looks at every chest whose chunk is loaded, whoever loaded it. The others keep their saved state. */
	public void checkChests() {
		for (Chunkload chunkload : List.copyOf(all())) {
			ServerLevel level = server.getLevel(chunkload.dimension());
			if (level != null) {
				chunkload.chest().ifPresent(chest -> saveChestState(chunkload, ChestState.look(level, chest.pos())));
			}
		}
	}

	/** Catches changes made after the last regular check, like a player emptying the chest and leaving at once. */
	void onChunkUnload(ServerLevel level, LevelChunk chunk) {
		for (Chunkload chunkload : List.copyOf(all())) {
			if (chunkload.dimension() == level.dimension()) {
				chunkload.chest()
					.filter(chest -> ChunkPos.containing(chest.pos()).equals(chunk.getPos()))
					.ifPresent(chest -> saveChestState(chunkload, ChestState.look(level, chunk, chest.pos())));
			}
		}
	}

	private void saveChestState(Chunkload chunkload, Optional<ChestState> seen) {
		Chunkload.Chest chest = chunkload.chest().orElseThrow();
		if (seen.isPresent() && seen.get() != chest.state()) {
			storage.put(chunkload.withChest(Optional.of(new Chunkload.Chest(chest.pos(), seen.get()))));
			// Tickets must not change in the middle of a chunk unload, so this waits for the end of the tick.
			needsRefresh = true;
		}
	}

	/**
	 * Works out which chunks and fake players should be active and applies the difference. A chunk is loaded while any
	 * active chunkload covers it, so overlapping chunkloads need only one of them active.
	 */
	public void refresh() {
		needsRefresh = false;
		for (ServerLevel level : server.getAllLevels()) {
			LongSet wanted = new LongOpenHashSet();
			List<FakePlayers.Spot> fakePlayers = new ArrayList<>();
			for (Chunkload chunkload : all()) {
				if (chunkload.dimension() == level.dimension() && chunkload.isActive()) {
					LongSet chunks = new LongOpenHashSet();
					chunkload.chunks().forEach(pos -> chunks.add(pos.pack()));
					wanted.addAll(chunks);
					if (Config.FAKE_PLAYERS.get()) {
						chunkload.fakePlayer().ifPresent(position -> fakePlayers.add(new FakePlayers.Spot(position, chunks)));
					}
				}
			}

			LongSet current = ticketed.computeIfAbsent(level.dimension(), key -> new LongOpenHashSet());
			for (long chunk : wanted) {
				if (!current.contains(chunk)) {
					level.getChunkSource().addTicketWithRadius(TICKET_TYPE, ChunkPos.unpack(chunk), TICKET_RADIUS);
				}
			}
			for (long chunk : current) {
				if (!wanted.contains(chunk)) {
					level.getChunkSource().removeTicketWithRadius(TICKET_TYPE, ChunkPos.unpack(chunk), TICKET_RADIUS);
				}
			}
			ticketed.put(level.dimension(), wanted);
			FakePlayers.set(level, fakePlayers);
		}
	}

	private record DimensionChunk(ResourceKey<Level> dimension, ChunkPos pos) {
	}
}
