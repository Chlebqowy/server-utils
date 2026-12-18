package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * One named chunkload.
 *
 * @param fakePlayer where mobs think a player is standing while this is loaded
 * @param chest if present, only load while this chest had space the last time it was seen
 */
public record Chunkload(
	String name, UUID owner, String ownerName, ResourceKey<Level> dimension, List<ChunkPos> chunks,
	boolean paused, Optional<Vec3> fakePlayer, Optional<Chest> chest
) {
	public static final Codec<Chunkload> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.STRING.fieldOf("name").forGetter(Chunkload::name),
		UUIDUtil.CODEC.fieldOf("owner").forGetter(Chunkload::owner),
		Codec.STRING.fieldOf("owner_name").forGetter(Chunkload::ownerName),
		Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Chunkload::dimension),
		ChunkPos.CODEC.listOf(1, Integer.MAX_VALUE).fieldOf("chunks").forGetter(Chunkload::chunks),
		Codec.BOOL.optionalFieldOf("paused", false).forGetter(Chunkload::paused),
		Vec3.CODEC.optionalFieldOf("fake_player").forGetter(Chunkload::fakePlayer),
		Chest.CODEC.optionalFieldOf("chest").forGetter(Chunkload::chest)
	).apply(i, Chunkload::new));

	public Chunkload {
		chunks = List.copyOf(chunks);
	}

	public boolean isActive() {
		return !paused && chest.map(c -> c.state() == ChestState.HAS_SPACE).orElse(true);
	}

	public Chunkload withName(String newName) {
		return new Chunkload(newName, owner, ownerName, dimension, chunks, paused, fakePlayer, chest);
	}

	public Chunkload withPaused(boolean newPaused) {
		return new Chunkload(name, owner, ownerName, dimension, chunks, newPaused, fakePlayer, chest);
	}

	public Chunkload withFakePlayer(Optional<Vec3> newFakePlayer) {
		return new Chunkload(name, owner, ownerName, dimension, chunks, paused, newFakePlayer, chest);
	}

	public Chunkload withChest(Optional<Chest> newChest) {
		return new Chunkload(name, owner, ownerName, dimension, chunks, paused, fakePlayer, newChest);
	}

	/** @param state what the chest looked like the last time its chunk was loaded */
	public record Chest(BlockPos pos, ChestState state) {
		public static final Codec<Chest> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("pos").forGetter(Chest::pos),
			ChestState.CODEC.fieldOf("state").forGetter(Chest::state)
		).apply(i, Chest::new));
	}
}
