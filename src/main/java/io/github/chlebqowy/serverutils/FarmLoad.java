package io.github.chlebqowy.serverutils;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/**
 * What is in the loaded chunks of some chunkloads, to find heavy farms. Chunks that aren't loaded are skipped, never
 * loaded. A chunk shared by several of the chunkloads counts once.
 *
 * @param redstone blocks involved with redstone signals by type, most first: everything that gives a signal (dust,
 *                 torches, repeaters, comparators, observers, levers, buttons, plates, lecterns, sculk sensors...) and
 *                 everything that reacts to one (pistons, dispensers, droppers, crafters, hoppers, lamps, copper bulbs,
 *                 note blocks, doors, trapdoors, gates, powered and activator rails, bells, TNT, command blocks...)
 */
public record FarmLoad(int chunks, int loadedChunks, int mobs, int items, int blockEntities, Map<Block, Integer> redstone) {
	public static FarmLoad measure(MinecraftServer server, Collection<Chunkload> chunkloads) {
		Set<DimensionChunk> all = new HashSet<>();
		chunkloads.forEach(load -> load.chunks().forEach(pos -> all.add(new DimensionChunk(load.dimension(), pos))));
		int loaded = 0;
		int mobs = 0;
		int items = 0;
		int blockEntities = 0;
		Map<Block, Integer> redstone = new HashMap<>();
		for (DimensionChunk chunk : all) {
			ServerLevel level = server.getLevel(chunk.dimension());
			LevelChunk loadedChunk = level == null ? null : level.getChunkSource().getChunkNow(chunk.pos().x(), chunk.pos().z());
			if (loadedChunk == null) {
				continue;
			}
			loaded++;
			blockEntities += loadedChunk.getBlockEntities().size();
			for (LevelChunkSection section : loadedChunk.getSections()) {
				if (!section.hasOnlyAir() && section.maybeHas(FarmLoad::isRedstone)) {
					section.getStates().count((state, count) -> {
						if (isRedstone(state)) {
							redstone.merge(state.getBlock(), count, Integer::sum);
						}
					});
				}
			}
			ChunkPos pos = chunk.pos();
			AABB box = new AABB(pos.getMinBlockX(), level.getMinY(), pos.getMinBlockZ(), pos.getMaxBlockX() + 1, level.getMaxY() + 1, pos.getMaxBlockZ() + 1);
			mobs += level.getEntitiesOfClass(Mob.class, box).size();
			items += level.getEntitiesOfClass(ItemEntity.class, box).size();
		}
		Map<Block, Integer> sorted = new LinkedHashMap<>();
		redstone.entrySet().stream().sorted(Map.Entry.<Block, Integer>comparingByValue().reversed()).forEach(e -> sorted.put(e.getKey(), e.getValue()));
		return new FarmLoad(all.size(), loaded, mobs, items, blockEntities, sorted);
	}

	/** Gives a signal, or has a state that follows one: powered, triggered, power level, or a block that only reacts. */
	static boolean isRedstone(BlockState state) {
		Block block = state.getBlock();
		return state.isSignalSource()
			|| state.hasProperty(BlockStateProperties.POWERED) || state.hasProperty(BlockStateProperties.POWER)
			|| state.hasProperty(BlockStateProperties.TRIGGERED) || state.hasProperty(BlockStateProperties.ENABLED)
			|| block instanceof PistonBaseBlock || block instanceof PistonHeadBlock || block instanceof MovingPistonBlock
			|| block instanceof RedstoneLampBlock || block instanceof TntBlock || block instanceof CommandBlock;
	}

	public int redstoneTotal() {
		return redstone.values().stream().mapToInt(Integer::intValue).sum();
	}

	/** Like "40 Redstone Wire, 12 Redstone Repeater", most first. */
	public String redstoneByType() {
		return redstone.isEmpty() ? "none" : redstone.entrySet().stream()
			.map(e -> e.getValue() + " " + e.getKey().getName().getString()).collect(Collectors.joining(", "));
	}

	public String describe() {
		if (loadedChunks == 0) {
			return "not loaded right now, nothing to count";
		}
		return mobs + " mobs, " + items + " items, " + blockEntities + " block entities, " + redstoneTotal() + " redstone blocks"
			+ (loadedChunks < chunks ? " (in " + loadedChunks + " of " + chunks + " chunks, the rest aren't loaded)" : "");
	}

	private record DimensionChunk(ResourceKey<Level> dimension, ChunkPos pos) {
	}
}
