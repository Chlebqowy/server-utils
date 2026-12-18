package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;

public enum ChestState implements StringRepresentable {
	HAS_SPACE("has_space"),
	FULL("full"),
	MISSING("missing");

	public static final Codec<ChestState> CODEC = StringRepresentable.fromEnum(ChestState::values);

	private final String name;

	ChestState(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}

	/** Looks at the chest without ever loading a chunk. Empty if that isn't possible right now. */
	public static Optional<ChestState> look(ServerLevel level, BlockPos pos) {
		LevelChunk chunk = loadedChunk(level, pos);
		return chunk == null ? Optional.empty() : look(level, chunk, pos);
	}

	/** Same, for a chest in a chunk that is at hand, such as one that is just being unloaded. */
	public static Optional<ChestState> look(ServerLevel level, LevelChunk chunk, BlockPos pos) {
		if (!(chunk.getBlockEntity(pos) instanceof Container container)) {
			return Optional.of(MISSING);
		}
		if (hasSpace(container)) {
			return Optional.of(HAS_SPACE);
		}

		BlockState state = chunk.getBlockState(pos);
		if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
			BlockPos otherPos = pos.relative(ChestBlock.getConnectedDirection(state));
			LevelChunk otherChunk = chunk.getPos().equals(ChunkPos.containing(otherPos))
				? chunk : loadedChunk(level, otherPos);
			if (otherChunk == null) {
				return Optional.empty();
			}
			BlockState partner = otherChunk.getBlockState(otherPos);
			if (partner.getBlock() == state.getBlock()
				&& partner.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING)
				&& partner.getValue(ChestBlock.TYPE) == state.getValue(ChestBlock.TYPE).getOpposite()
				&& otherPos.relative(ChestBlock.getConnectedDirection(partner)).equals(pos)
				&& otherChunk.getBlockEntity(otherPos) instanceof Container other && hasSpace(other)) {
				return Optional.of(HAS_SPACE);
			}
		}
		return Optional.of(FULL);
	}

	private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
	}

	private static boolean hasSpace(Container container) {
		// Reading the slots of an unopened loot chest would roll its loot.
		if (container instanceof RandomizableContainer loot && loot.getLootTable() != null) {
			return true;
		}

		boolean onlyEmptySlotsCount = Config.CHEST_FULL_WHEN_NO_EMPTY_SLOT.get();
		for (int slot = 0; slot < container.getContainerSize(); slot++) {
			ItemStack stack = container.getItem(slot);
			if (stack.isEmpty() || !onlyEmptySlotsCount && stack.getCount() < container.getMaxStackSize(stack)) {
				return true;
			}
		}
		return false;
	}
}
