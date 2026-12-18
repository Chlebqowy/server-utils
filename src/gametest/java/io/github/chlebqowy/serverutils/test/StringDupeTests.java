package io.github.chlebqowy.serverutils.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;

/**
 * The farm from the README, built in every direction. Rows run along {@code line}, starting at the
 * sheared string; columns run from the string towards the water side:
 * <pre>
 *   B
 *  BW
 * BTS   sheared; the lever is directly above this trapdoor
 * BTS   the block holding the lever is directly above this trapdoor
 *  BW
 *   B
 * </pre>
 */
public class StringDupeTests {
	private static final int RUN_AT = 60;

	private static final class Farm {
		final GameTestHelper h;
		final Direction line;
		final Direction water;
		final BlockPos sheared;
		final BlockPos other;

		Farm(GameTestHelper h, Direction line, Direction water) {
			this.h = h;
			this.line = line;
			this.water = water;
			int step = line.getAxisDirection().getStep();
			int side = water.getAxisDirection().getStep() > 0 ? 2 : 5;
			int start = step > 0 ? 2 : 5;
			sheared = line.getAxis() == Direction.Axis.X ? new BlockPos(start, 1, side) : new BlockPos(side, 1, start);
			other = sheared.relative(line);
		}

		BlockPos at(int row, int column) {
			return sheared.relative(line, row).relative(water, column);
		}

		BlockPos lever() {
			return at(0, 1).above();
		}

		void set(int row, int column, BlockState state) {
			h.setBlock(at(row, column), state);
		}

		void build() {
			for (int row = -3; row <= 5; row++) {
				for (int column = -2; column <= 6; column++) {
					h.setBlock(at(row, column).below(), Blocks.STONE);
				}
			}
			BlockState stone = Blocks.STONE.defaultBlockState();
			set(-2, 0, stone);
			set(-1, 1, stone);
			set(0, 2, stone);
			set(1, 2, stone);
			set(2, 1, stone);
			set(3, 0, stone);

			// Paused first: the lever keeps the trapdoors open, which holds the water back.
			h.setBlock(at(1, 1).above(), stone);
			h.setBlock(lever(), Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.WALL)
				.setValue(LeverBlock.FACING, line.getOpposite()).setValue(LeverBlock.POWERED, true));
			for (int row = 0; row < 2; row++) {
				set(row, 1, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, water)
					.setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.POWERED, true));
			}

			set(-1, 0, Blocks.TRIPWIRE_HOOK.defaultBlockState().setValue(TripWireHookBlock.FACING, line));
			set(2, 0, Blocks.TRIPWIRE_HOOK.defaultBlockState().setValue(TripWireHookBlock.FACING, line.getOpposite()));
			string(sheared);
			string(other);
		}

		void string(BlockPos pos) {
			connected(pos, Blocks.TRIPWIRE);
		}

		void connected(BlockPos pos, Block block) {
			h.setBlock(pos, Block.updateFromNeighbourShapes(block.defaultBlockState(), h.getLevel(), h.absolutePos(pos)));
		}

		@SuppressWarnings("removal")
		void shear(BlockPos string) {
			ServerPlayer player = h.makeMockServerPlayerInLevel();
			player.setGameMode(GameType.SURVIVAL);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
			player.gameMode.destroyBlock(h.absolutePos(string));
			h.getLevel().getServer().getPlayerList().remove(player);
		}

		void fillTrapdoors() {
			for (int row = 0; row < 2; row++) {
				BlockState trapdoor = h.getBlockState(at(row, 1));
				h.assertTrue(trapdoor.getValue(TrapDoorBlock.OPEN), "paused trapdoors must be open");
				set(row, 1, trapdoor.setValue(TrapDoorBlock.WATERLOGGED, true));
			}
		}

		/** String lying around plus string collected by hoppers under the farm. */
		int dropped() {
			int collected = 0;
			for (BlockPos pos : new BlockPos[] {sheared.below(), other.below()}) {
				if (h.getBlockState(pos).is(Blocks.HOPPER)) {
					collected += h.getBlockEntity(pos, HopperBlockEntity.class).countItem(Items.STRING);
				}
			}
			return collected + h.getEntities(EntityTypes.ITEM).stream().filter(e -> e.getItem().is(Items.STRING))
				.mapToInt(e -> e.getItem().getCount()).sum();
		}

		void toggleLever() {
			h.pullLever(lever());
		}

		void assertIntact() {
			h.assertBlockPresent(Blocks.TRIPWIRE, sheared);
			h.assertBlockPresent(Blocks.TRIPWIRE, other);
		}
	}

	private void shearedStringStays(GameTestHelper h, Direction line) {
		Farm farm = new Farm(h, line, line.getClockWise());
		farm.build();
		h.runAfterDelay(20, () -> {
			farm.shear(farm.sheared);
			farm.assertIntact();
			h.assertBlockProperty(farm.sheared, TripWireBlock.DISARMED, true);
		});
		h.runAfterDelay(40, () -> {
			farm.assertIntact();
			h.assertBlockProperty(farm.sheared, TripWireBlock.ATTACHED, true);
			h.succeed();
		});
	}

	/**
	 * Runs, pauses at {@code pauseAt} and resumes. The farm repeats every 5 ticks; all phases are used.
	 */
	private void farmRuns(GameTestHelper h, Direction line, Direction water, int pauseAt, boolean hoppers) {
		Farm farm = new Farm(h, line, water);
		farm.build();
		if (hoppers) {
			h.setBlock(farm.sheared.below(), Blocks.HOPPER);
			h.setBlock(farm.other.below(), Blocks.HOPPER);
		}
		h.runAfterDelay(20, () -> farm.shear(farm.sheared));
		h.runAfterDelay(40, farm::fillTrapdoors);
		h.runAfterDelay(RUN_AT, () -> {
			h.assertValueEqual(farm.dropped(), 0, "string before starting");
			farm.assertIntact();
			farm.toggleLever();
		});
		int pause = RUN_AT + pauseAt;
		int[] atPause = new int[1];
		h.runAfterDelay(pause, farm::toggleLever);
		h.runAfterDelay(pause + 40, () -> {
			farm.assertIntact();
			atPause[0] = farm.dropped();
			h.assertTrue(atPause[0] >= pauseAt / 3, "farm too slow: " + atPause[0]);
		});
		h.runAfterDelay(pause + 140, () -> {
			h.assertValueEqual(farm.dropped(), atPause[0], "string while paused");
			farm.assertIntact();
			farm.toggleLever();
		});
		h.runAfterDelay(pause + 5140, () -> {
			farm.assertIntact();
			int made = farm.dropped() - atPause[0];
			System.out.println("RATE " + line + "/" + water + " pauseAt=" + pauseAt + " hoppers=" + hoppers + ": " + made + " string in 5000 ticks");
			h.assertTrue(made >= 1900, "farm too slow after resuming: " + made);
			h.succeed();
		});
	}

	@GameTest(maxTicks = 60)
	public void shearedStringStaysNorthSouth(GameTestHelper h) {
		shearedStringStays(h, Direction.NORTH);
	}

	@GameTest(maxTicks = 60)
	public void shearedStringStaysEastWest(GameTestHelper h) {
		shearedStringStays(h, Direction.EAST);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterWest1(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.WEST, 400, false);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterWest2(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.WEST, 401, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterWest3(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.WEST, 402, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterEast1(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.EAST, 403, false);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterEast2(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.EAST, 404, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineNorthWaterEast3(GameTestHelper h) {
		farmRuns(h, Direction.NORTH, Direction.EAST, 405, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterNorth1(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.NORTH, 406, false);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterNorth2(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.NORTH, 407, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterNorth3(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.NORTH, 408, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterSouth1(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.SOUTH, 409, false);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterSouth2(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.SOUTH, 410, true);
	}

	@GameTest(maxTicks = 6000, padding = 8)
	public void farmLineEastWaterSouth3(GameTestHelper h) {
		farmRuns(h, Direction.EAST, Direction.SOUTH, 411, true);
	}
}
