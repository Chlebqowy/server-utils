package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.run;

import io.github.chlebqowy.serverutils.Boatmobile;
import io.github.chlebqowy.serverutils.Boatmobile.StackedBoat;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

/** /boatmobile: only for its owner, and the server drives it by their keys. */
public class BoatmobileTests {
	private static final int LENGTH = 60;
	private static final int HEIGHT = 200;

	private static List<? extends StackedBoat> boats(ServerLevel level) {
		return level.getEntities(EntityTypeTest.forClass(StackedBoat.class), boat -> !boat.isRemoved());
	}

	private static Input keys(boolean forward, boolean jump, boolean sprint) {
		return new Input(forward, false, false, false, jump, false, sprint);
	}

	/** A road along +z high above the other tests, one block higher from half way on. */
	private static void road(ServerLevel level, BlockPos start, BlockState block) {
		for (int x = -2; x <= 2; x++) {
			for (int z = -3; z < LENGTH; z++) {
				level.setBlockAndUpdate(start.offset(x, z < LENGTH / 2 ? -1 : 0, z), block);
			}
		}
	}

	/** The mock player's chunks may load too late, and boats stop at chunks that don't tick. */
	private static void keepLoaded(ServerLevel level, BlockPos start, boolean loaded) {
		for (int x = -16; x <= 16; x += 16) {
			for (int z = -16; z <= LENGTH + 16; z += 16) {
				ChunkPos chunk = ChunkPos.containing(start.offset(x, 0, z));
				level.setChunkForced(chunk.x(), chunk.z(), loaded);
			}
		}
	}

	@GameTest(maxTicks = 600)
	public void boatmobile(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		BlockPos start = h.absolutePos(BlockPos.ZERO).atY(HEIGHT);
		ServerPlayer owner = mockPlayer(h, Boatmobile.OWNER);
		ServerPlayer other = mockPlayer(h, "boatOther");
		for (ServerPlayer player : List.of(owner, other)) {
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			player.teleportTo(level, start.getX() + 0.5, HEIGHT, start.getZ() + 0.5, Set.of(), 0, 0, true);
		}
		keepLoaded(level, start, true);
		road(level, start, Blocks.STONE.defaultBlockState());
		StackedBoat[] bottom = new StackedBoat[1];
		StackedBoat[] top = new StackedBoat[1];
		Entity[] seat = new Entity[1];
		Vec3[] before = new Vec3[1];
		double[] fastest = new double[1];
		h.startSequence()
			.thenWaitUntil(() -> {
				for (int z = -3; z < LENGTH; z++) {
					h.assertTrue(level.isPositionEntityTicking(start.offset(0, 0, z)), "the road is loaded");
				}
			})
			.thenExecute(() -> {
				h.assertTrue(fails(other, PermissionLevel.OWNERS, "boatmobile"), "not even for operators");
				run(owner, PermissionLevel.ALL, "boatmobile");
				run(owner, PermissionLevel.ALL, "boatmobile");
				h.assertTrue(boats(level).size() == Boatmobile.DEFAULT_BOATS, "ten boats, the old ones replaced: " + boats(level).size());
				bottom[0] = (StackedBoat) boats(level).getFirst().getRootVehicle();
				int height = 1;
				top[0] = bottom[0];
				while (top[0].getFirstPassenger() instanceof StackedBoat above) {
					h.assertTrue(top[0].getPassengers().size() == 1, "one on each");
					top[0] = above;
					height++;
				}
				seat[0] = top[0].getFirstPassenger();
				h.assertTrue(height == Boatmobile.DEFAULT_BOATS, "all in one stack: " + height);

				StackedBoat second = (StackedBoat) bottom[0].getFirstPassenger();
				bottom[0].interact(other, InteractionHand.MAIN_HAND, Vec3.ZERO);
				h.assertTrue(!other.isPassenger() && !other.startRiding(top[0]), "nobody else gets in");
				h.assertTrue(!bottom[0].hurtServer(level, other.damageSources().playerAttack(other), 100) && !bottom[0].isRemoved(), "or breaks it");
				h.assertTrue(!owner.startRiding(second) && !owner.startRiding(top[0]) && !other.startRiding(seat[0]), "only the owner, on the seat");
				second.interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO);
				h.assertTrue(owner.getVehicle() == seat[0] && seat[0].getVehicle() == top[0], "in the top one");
				h.assertTrue(top[0].getControllingPassenger() == null && bottom[0].getControllingPassenger() == null, "the client doesn't take over");
				h.assertTrue(!bottom[0].shouldBeSaved() && !bottom[0].hasExactlyOnePlayerPassenger(), "never saved");
				owner.setLastClientInput(keys(true, false, false));
				before[0] = bottom[0].position();
			})
			.thenExecuteFor(35, () -> {
				fastest[0] = Math.max(fastest[0], bottom[0].getZ() - before[0].z);
				before[0] = bottom[0].position();
				if (before[0].z > start.getZ() + LENGTH - 8) {
					owner.setLastClientInput(Input.EMPTY);
				}
			})
			.thenExecute(() -> {
				h.assertTrue(fastest[0] > 1.35 && fastest[0] < 1.55, "about 30 blocks per second: " + fastest[0] * 20);
				h.assertTrue(bottom[0].getZ() > start.getZ() + LENGTH / 2.0, "over the step: " + bottom[0].position());
				h.assertTrue(owner.getVehicle() == seat[0] && owner.distanceTo(top[0]) < 2 && top[0].getY() > bottom[0].getY() + 1.5, "with its driver");
				bottom[0].setPos(start.getX() + 0.5, HEIGHT, start.getZ() + 5);
				owner.setLastClientInput(keys(false, true, false));
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(bottom[0].getY() > HEIGHT + 7, "flies up: " + bottom[0].getY());
				owner.setLastClientInput(Input.EMPTY);
			})
			.thenIdle(30)
			.thenExecute(() -> before[0] = bottom[0].position())
			.thenIdle(10)
			.thenExecute(() -> {
				h.assertTrue(bottom[0].position().distanceTo(before[0]) < 0.05, "stays in the air: " + bottom[0].position() + " from " + before[0]);
				owner.setLastClientInput(keys(false, false, true));
			})
			.thenIdle(40)
			.thenExecute(() -> {
				h.assertTrue(Math.abs(bottom[0].getY() - HEIGHT) < 0.1, "lands: " + bottom[0].getY());
				h.assertTrue(fails(other, PermissionLevel.OWNERS, "boatmobile land"), "nobody else switches it");
				run(owner, PermissionLevel.ALL, "boatmobile land");
				owner.setLastClientInput(keys(false, true, false));
			})
			.thenIdle(12)
			.thenExecute(() -> {
				h.assertTrue(bottom[0].getY() > HEIGHT + 2 && bottom[0].getY() < HEIGHT + 4, "jumps: " + bottom[0].getY());
			})
			.thenIdle(8)
			.thenExecute(() -> {
				h.assertTrue(bottom[0].getY() < HEIGHT + 2.5, "comes down with jump still held: " + bottom[0].getY());
				owner.setLastClientInput(Input.EMPTY);
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(Math.abs(bottom[0].getY() - HEIGHT) < 0.1, "back on the ground: " + bottom[0].getY());
				run(owner, PermissionLevel.ALL, "boatmobile fly");
				owner.setLastClientInput(keys(false, true, false));
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(bottom[0].getY() > HEIGHT + 7, "flies again: " + bottom[0].getY());
				// Switching in the air drops it.
				run(owner, PermissionLevel.ALL, "boatmobile land");
				owner.setLastClientInput(Input.EMPTY);
			})
			.thenIdle(60)
			.thenExecute(() -> {
				h.assertTrue(Math.abs(bottom[0].getY() - HEIGHT) < 0.1, "falls in land mode: " + bottom[0].getY());
				run(owner, PermissionLevel.ALL, "boatmobile fly");
				owner.stopRiding();
				bottom[0].hurtServer(level, owner.damageSources().playerAttack(owner), 1);
				h.assertTrue(boats(level).isEmpty() && seat[0].isRemoved(), "one hit of the owner removes all of it");

				h.assertTrue(fails(owner, PermissionLevel.ALL, "boatmobile 0")
					&& fails(owner, PermissionLevel.ALL, "boatmobile " + (Boatmobile.MAX_BOATS + 1)), "not that many");
				for (int count : new int[] {Boatmobile.MAX_BOATS, 1}) {
					run(owner, PermissionLevel.ALL, "boatmobile " + count);
					h.assertTrue(boats(level).size() == count, "as many as asked for: " + boats(level).size());
					boats(level).getFirst().interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO);
					h.assertTrue(owner.getVehicle() instanceof Boatmobile.Seat, "with a seat");
				}
				owner.setLastClientInput(keys(false, true, false));
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(owner.isPassenger() && owner.getVehicle().getY() > HEIGHT + 7, "a single one flies too: " + owner.position());
				owner.setLastClientInput(Input.EMPTY);
				owner.stopRiding();

				run(owner, PermissionLevel.ALL, "boatmobile");
				boats(level).getFirst().interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO);
				level.getServer().getPlayerList().remove(owner);
				h.assertTrue(boats(level).isEmpty(), "gone when the owner leaves");
				level.getServer().getPlayerList().remove(other);
				road(level, start, Blocks.AIR.defaultBlockState());
				keepLoaded(level, start, false);
			})
			.thenSucceed();
	}
}
