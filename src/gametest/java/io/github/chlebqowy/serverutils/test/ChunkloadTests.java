package io.github.chlebqowy.serverutils.test;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import io.github.chlebqowy.serverutils.ChestState;
import io.github.chlebqowy.serverutils.Chunkload;
import io.github.chlebqowy.serverutils.ChunkloadManager;
import io.github.chlebqowy.serverutils.ChunkloadStorage;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.FarmLoad;
import io.github.chlebqowy.serverutils.PlayerData;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Tests that span several ticks each use their own far away chunks and an admin, so they can run side by side. */
public class ChunkloadTests {
	/** Runs commands the way a player or admin would and keeps the replies. */
	static final class User implements CommandSource {
		final ServerLevel level;
		final FakePlayer player;
		final PermissionLevel permission;
		final List<String> replies = new ArrayList<>();

		User(GameTestHelper h, String name, PermissionLevel permission) {
			cleanUpOnce();
			level = h.getLevel();
			player = FakePlayer.get(level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
			this.permission = permission;
		}

		CommandSourceStack source() {
			return level.getServer().createCommandSourceStack().withSource(this).withEntity(player).withLevel(level)
				.withPosition(player.position()).withPermission(LevelBasedPermissionSet.forLevel(permission));
		}

		int run(String command) {
			try {
				return level.getServer().getCommands().getDispatcher().execute(command, source());
			} catch (CommandSyntaxException e) {
				throw new AssertionError("/" + command + " failed: " + e.getMessage(), e);
			}
		}

		String fail(GameTestHelper h, String command, String expected) {
			try {
				level.getServer().getCommands().getDispatcher().execute(command, source());
			} catch (CommandSyntaxException e) {
				h.assertTrue(e.getMessage().contains(expected), "/" + command + " failed with: " + e.getMessage());
				return e.getMessage();
			}
			h.fail("/" + command + " should have failed");
			return "";
		}

		String lastReply() {
			return replies.getLast();
		}

		@Override
		public void sendSystemMessage(Component message) {
			replies.add(message.getString());
		}

		@Override
		public boolean acceptsSuccess() {
			return true;
		}

		@Override
		public boolean acceptsFailure() {
			return true;
		}

		@Override
		public boolean shouldInformAdmins() {
			return false;
		}
	}

	private static boolean cleanedUp;

	/** The test world and config are kept between runs, so a failed run can leave things behind. */
	static void cleanUpOnce() {
		if (!cleanedUp) {
			cleanedUp = true;
			List.copyOf(ChunkloadManager.get().all()).forEach(ChunkloadManager.get()::remove);
			Config.all().forEach(ChunkloadTests::reset);
		}
	}

	private static <T> void reset(Config.Option<T> option) {
		option.set(option.defaultValue);
	}

	static User admin(GameTestHelper h, String name) {
		return new User(h, name, PermissionLevel.ADMINS);
	}

	/** For conditions that depend on chunks: those load in real time, while the test server ticks as fast as it can. */
	private static void await(GameTestHelper h, boolean condition, String message) {
		if (!condition) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		h.assertTrue(condition, message);
	}

	private static boolean ticking(GameTestHelper h, int chunk) {
		return h.getLevel().isPositionEntityTicking(new BlockPos(chunk * 16 + 8, 0, 8));
	}

	private static boolean loaded(GameTestHelper h, int chunk) {
		return h.getLevel().getChunkSource().getChunkNow(chunk, 0) != null;
	}

	private static Chunkload find(String name) {
		return ChunkloadManager.get().find(name);
	}

	@GameTest
	public void limitsAndBypass(GameTestHelper h) {
		Config.MAX_CHUNKS_SERVER.set(ChunkloadManager.get().serverChunkCount() + 16);
		User a = new User(h, "limitA", PermissionLevel.ALL);
		User b = new User(h, "limitB", PermissionLevel.ALL);
		User c = new User(h, "limitC", PermissionLevel.ALL);
		User moderator = new User(h, "limitMod", PermissionLevel.GAMEMASTERS);
		User admin = admin(h, "limitAdmin");

		a.fail(h, "chunkload add la 100000 0 100143 0", "9 of at most 8");
		a.run("chunkload add la 100000 0 100127 0");
		a.fail(h, "chunkload add la2 200000 0", "9 of at most 8");
		b.run("chunkload add lb 110000 0 110127 0");
		c.fail(h, "chunkload add lc 120000 0", "of at most");
		moderator.fail(h, "chunkload add lm 120000 0", "of at most");
		c.run("chunkload add shared 100000 0"); // Already loaded by a, so it costs the server nothing.
		h.assertTrue(c.lastReply().contains("Warning: this overlaps la (1 chunk)"), c.lastReply());
		a.run("chunkload add again 100000 0"); // Own overlap: allowed, warned, and counted once.
		h.assertTrue(a.lastReply().contains("Warning: this overlaps la (1 chunk), shared (1 chunk)") && a.lastReply().contains("You use 8/8"), a.lastReply());
		a.run("chunkload remove again");
		Config.ALLOW_OVERLAP.set(false);
		a.fail(h, "chunkload add again 100000 0", "already covers");
		Config.ALLOW_OVERLAP.set(true);

		admin.run("chunkload add ladmin 130000 0 130159 0");
		h.assertTrue(admin.lastReply().contains("Over the limit"), admin.lastReply());
		admin.fail(h, "chunkload add huge 0 0 100000 100000", "at most 256");
		Config.ADMINS_BYPASS_LIMITS.set(false);
		admin.fail(h, "chunkload add ladmin2 140000 0", "of at most");
		Config.ADMINS_BYPASS_LIMITS.set(true);

		for (String name : List.of("la", "lb", "shared", "ladmin")) {
			admin.run("chunkload remove " + name);
		}
		Config.MAX_CHUNKS_SERVER.set(Config.MAX_CHUNKS_SERVER.defaultValue);
		h.succeed();
	}

	@GameTest
	public void snappedRangesAndMerge(GameTestHelper h) {
		User a = admin(h, "mergeA");
		User b = admin(h, "mergeB");
		h.assertTrue(a.run("chunkload usage") == 0, "empty usage");
		h.assertTrue(a.run("chunkload add east 31 15 16 1") == 1, "inclusive chunk edges");
		a.run("chunkload add west -1 -1 -17 -15");
		h.assertTrue(a.lastReply().contains("x -32 to -1, z -16 to -1"), a.lastReply());
		h.assertTrue(a.lastReply().contains("chunks: x -2 to -1, z -1 to -1"), a.lastReply());
		a.fail(h, "chunkload merge east EAST", "different");
		a.run("chunkload pause west");
		a.fail(h, "chunkload merge east west", "Pause or resume");
		h.assertTrue(b.run("chunkload usage mergeA") == 3 && b.lastReply().contains("2 chunkloads"), b.lastReply());
		a.run("chunkload resume west");
		a.run("chunkload merge east west");
		h.assertTrue(find("west") == null && find("east").chunks().size() == 3, "merge without filling gaps");
		h.assertTrue(a.lastReply().contains("(1, 0), (-2, -1), (-1, -1)"), a.lastReply());
		a.run("chunkload info east");
		h.assertTrue(a.lastReply().contains("x -32 to 31, z -16 to 15"), a.lastReply());
		h.assertTrue(a.run("chunkload usage") == 3 && a.lastReply().contains("1 chunkload."), a.lastReply());
		a.run("chunkload remove east");
		h.succeed();
	}

	@GameTest
	public void permissionsNamesAndLists(GameTestHelper h) {
		int server = Config.MAX_CHUNKS_SERVER.get();
		Config.MAX_CHUNKS_SERVER.set(1000);
		User a = new User(h, "permA", PermissionLevel.ALL);
		User b = new User(h, "permB", PermissionLevel.ALL);
		User admin = admin(h, "permAdmin");

		a.run("chunkload add \"Iron Farm\" 150000 0");
		b.fail(h, "chunkload add \"iron farm\" 151000 0", "already is a chunkload");
		b.fail(h, "chunkload add \" x\" 151000 0", "A name needs");
		b.fail(h, "chunkload remove \"Iron Farm\"", "belongs to someone else");
		b.fail(h, "chunkload pause \"Iron Farm\"", "belongs to someone else");
		b.fail(h, "server-utils", "");
		b.fail(h, "chunkload usage permA", "");
		a.run("chunkload rename \"iron farm\" \"IRON farm\"");
		a.run("chunkload rename \"iron farm\" iron");
		h.assertTrue(find("Iron Farm") == null && find("iron").owner().equals(a.player.getUUID()), "rename");

		h.assertTrue(a.run("chunkload list") == 1 && a.lastReply().contains("iron by permA") && a.lastReply().contains("1/8"), a.lastReply());
		h.assertTrue(b.run("chunkload list") == 0 && b.lastReply().contains("None yet"), b.lastReply());
		b.run("chunkload list server");
		h.assertTrue(b.lastReply().contains("iron by permA"), b.lastReply());
		b.run("chunkload info iron");

		a.player.setPosRaw(160000, 0, 0);
		a.run("chunkload add");
		h.assertTrue(find("permA-1") != null, "automatic name");
		a.run("chunkload remove permA-1");

		admin.run("chunkload pause iron");
		h.assertTrue(find("iron").paused(), "admin pause");
		a.run("chunkload resume iron");

		admin.run("server-utils chunkload public-server-list false");
		b.fail(h, "chunkload list server", "");
		b.fail(h, "chunkload info iron", "belongs to someone else");
		a.run("chunkload info iron");
		admin.run("server-utils commands chunkload admin");
		a.fail(h, "chunkload list", "");
		admin.run("chunkload list");
		admin.run("server-utils commands chunkload disabled");
		admin.fail(h, "chunkload list", "");
		admin.run("server-utils commands chunkload all");
		admin.run("server-utils chunkload public-server-list true");

		admin.run("chunkload remove iron");
		h.assertTrue(find("iron") == null, "admin remove");
		Config.MAX_CHUNKS_SERVER.set(server);
		h.succeed();
	}

	@GameTest
	public void adminsManageOtherPlayers(GameTestHelper h) {
		User owner = new User(h, "otherOwner", PermissionLevel.ALL);
		User player = new User(h, "otherPlayer", PermissionLevel.ALL);
		User admin = admin(h, "otherAdmin");

		owner.run("chunkload add mine 170000 0");
		admin.run("chunkload add given 171000 0 for otherOwner");
		h.assertTrue(find("given").owner().equals(owner.player.getUUID()) && find("given").ownerName().equals("otherOwner"), "owned by otherOwner");
		h.assertTrue(admin.lastReply().contains("for otherOwner") && admin.lastReply().contains("otherOwner uses 2/8"), admin.lastReply());
		admin.run("chunkload add ranged 172000 0 172016 0 for otherOwner");
		h.assertTrue(find("ranged").chunks().size() == 2 && find("ranged").owner().equals(owner.player.getUUID()), "range for someone else");
		player.fail(h, "chunkload add stolen 173000 0 for otherOwner", "");
		PlayerData notices = PlayerData.get(h.getLevel().getServer());
		h.assertTrue(notices.notices(owner.player.getUUID()).stream().anyMatch(n -> n.contains("otherAdmin: Added chunkload \"given\" for you")),
			"offline owner is told later: " + notices.notices(owner.player.getUUID()));

		admin.run("chunkload limit otherOwner 5");
		owner.fail(h, "chunkload add more 174000 0 174016 0", "would have 6 of at most 5");
		h.assertTrue(admin.run("chunkload limit otherOwner") == 5, "custom limit");
		admin.run("chunkload limit otherOwner reset");
		h.assertTrue(admin.run("chunkload limit otherOwner") == 8 && admin.lastReply().contains("the default"), admin.lastReply());

		player.run("chunkload list otherOwner");
		h.assertTrue(player.lastReply().contains("otherOwner's chunkloads (4/8 chunks)") && player.lastReply().contains("given by otherOwner"), player.lastReply());
		admin.run("chunkload usage server");
		h.assertTrue(admin.lastReply().contains("Server usage") && admin.lastReply().contains("otherOwner: 4/8 chunks, 3 chunkloads"), admin.lastReply());
		h.assertTrue(admin.run("chunkload usage otherOwner") == 4, "usage of someone else");

		player.fail(h, "chunkload removeall otherOwner", "");
		h.assertTrue(owner.run("chunkload removeall") == 0 && owner.lastReply().contains("Remove all 3 chunkloads of yours (mine, given, ranged)"), owner.lastReply());
		h.assertTrue(admin.run("chunkload removeall otherOwner") == 0 && find("mine") != null, "asks first");
		h.assertTrue(admin.run("chunkload removeall otherOwner confirm") == 3, "removes all");
		h.assertTrue(find("mine") == null && find("given") == null && find("ranged") == null, "all gone");
		owner.fail(h, "chunkload removeall confirm", "no chunkloads");
		h.assertTrue(notices.notices(owner.player.getUUID()).stream().anyMatch(n -> n.contains("Removed all your chunkloads")), "told about removeall");
		PlayerData.deliverNotices(owner.player);
		h.assertTrue(notices.notices(owner.player.getUUID()).isEmpty(), "delivered at join");
		h.succeed();
	}

	@GameTest(maxTicks = 600)
	public void loadCountsRedstoneByType(GameTestHelper h) {
		User admin = admin(h, "loadAdmin");
		ServerLevel level = h.getLevel();
		h.startSequence()
			.thenExecute(() -> admin.run("chunkload add load 43200 0")) // Chunk 2700
			.thenWaitUntil(() -> await(h, ticking(h, 2700), "should tick"))
			.thenExecute(() -> {
				List<BlockState> blocks = List.of(Blocks.REPEATER.defaultBlockState(), Blocks.REPEATER.defaultBlockState(),
					Blocks.REDSTONE_TORCH.defaultBlockState(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Blocks.PISTON.defaultBlockState(),
					Blocks.LECTERN.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState(), Blocks.STONE.defaultBlockState());
				// On stone, so nothing pops off when something nearby updates.
				for (int i = 0; i < blocks.size(); i++) {
					level.setBlock(new BlockPos(43202 + i * 2, 99, 8), Blocks.STONE.defaultBlockState(), 2 | 16);
					level.setBlock(new BlockPos(43202 + i * 2, 100, 8), blocks.get(i), 2 | 16);
				}
				FarmLoad load = FarmLoad.measure(level.getServer(), List.of(find("load")));
				var counts = load.redstone();
				h.assertTrue(counts.getOrDefault(Blocks.REPEATER, 0) == 2 && counts.getOrDefault(Blocks.REDSTONE_TORCH, 0) == 1
					&& counts.getOrDefault(Blocks.REDSTONE_BLOCK, 0) == 1 && counts.getOrDefault(Blocks.PISTON, 0) == 1
					&& counts.getOrDefault(Blocks.LECTERN, 0) == 1 && counts.getOrDefault(Blocks.OAK_DOOR, 0) == 1
					&& !counts.containsKey(Blocks.STONE), "by type: " + load.redstoneByType());
				admin.run("chunkload info load");
				h.assertTrue(admin.lastReply().contains("Redstone: 2 Redstone Repeater") && admin.lastReply().contains("1 Lectern"), admin.lastReply());
				for (int i = 0; i < blocks.size(); i++) {
					level.setBlock(new BlockPos(43202 + i * 2, 100, 8), Blocks.AIR.defaultBlockState(), 2 | 16);
					level.setBlock(new BlockPos(43202 + i * 2, 99, 8), Blocks.AIR.defaultBlockState(), 2 | 16);
				}
				admin.run("chunkload remove load");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 600)
	public void overlapsNeedOnlyOneActive(GameTestHelper h) {
		User admin = admin(h, "overlapAdmin");
		h.startSequence()
			.thenExecute(() -> {
				admin.run("chunkload add big 41600 0 41616 0"); // Chunks 2600 and 2601
				admin.run("chunkload add small 41616 0"); // Chunk 2601
				h.assertTrue(admin.lastReply().contains("Warning: this overlaps big (1 chunk)"), admin.lastReply());
				admin.run("chunkload pause big");
			})
			.thenWaitUntil(() -> await(h, !ticking(h, 2600), "only big covers this chunk, so it stops"))
			.thenWaitUntil(() -> await(h, ticking(h, 2601), "small is still active"))
			.thenExecute(() -> {
				admin.run("chunkload info big");
				h.assertTrue(admin.lastReply().contains("paused, but 1 shared chunk stays loaded") && admin.lastReply().contains("Overlaps: small (1)"), admin.lastReply());
				admin.run("chunkload pause small");
			})
			.thenWaitUntil(() -> await(h, !loaded(h, 2601), "nothing active covers it"))
			.thenExecute(() -> admin.run("chunkload resume big"))
			.thenWaitUntil(() -> await(h, ticking(h, 2601), "either one is enough"))
			.thenExecute(() -> {
				admin.run("chunkload remove big");
				admin.run("chunkload remove small");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 600)
	public void ticketsFollowPauseAndRemove(GameTestHelper h) {
		User admin = admin(h, "ticketAdmin");
		h.startSequence()
			.thenExecute(() -> admin.run("chunkload add tickets 32000 0")) // Chunk 2000
			.thenWaitUntil(() -> await(h, ticking(h, 2000), "should tick"))
			.thenExecute(() -> admin.run("chunkload pause tickets"))
			.thenWaitUntil(() -> await(h, !loaded(h, 2000), "should unload when paused"))
			.thenExecute(() -> admin.run("chunkload resume tickets"))
			.thenWaitUntil(() -> await(h, ticking(h, 2000), "should tick again"))
			.thenExecute(() -> admin.run("chunkload remove tickets"))
			.thenWaitUntil(() -> await(h, !loaded(h, 2000), "should unload when removed"))
			.thenSucceed();
	}

	private static void fill(GameTestHelper h, BlockPos pos, int count) {
		ChestBlockEntity chest = (ChestBlockEntity) h.getLevel().getBlockEntity(pos);
		for (int slot = 0; slot < chest.getContainerSize(); slot++) {
			chest.setItem(slot, new ItemStack(Items.IRON_INGOT, count));
		}
	}

	/** A double chest over a chunk border, filled while chunkloaded, then visited. */
	@GameTest(maxTicks = 1200)
	public void chestStopsAndRestarts(GameTestHelper h) {
		User admin = admin(h, "chestAdmin");
		ServerLevel level = h.getLevel();
		BlockPos right = new BlockPos(2100 * 16 + 15, 0, 8);
		BlockPos left = right.east();
		h.startSequence()
			.thenExecute(() -> admin.run("chunkload add chest 33600 0"))
			.thenWaitUntil(() -> await(h, ticking(h, 2100), "should tick"))
			.thenExecute(() -> {
				// A failed or earlier run may have left its chests here, maybe full.
				for (BlockPos pos : List.of(right.west(), right, left)) {
					if (level.getBlockEntity(pos) instanceof net.minecraft.world.Container container) {
						container.clearContent();
					}
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
				}
				admin.fail(h, "chunkload chest chest set 33615 0 8", "no chest");
				admin.fail(h, "chunkload chest chest set 33616 0 8", "inside the chunks");
				BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
				level.setBlock(right, chest, 2);
				level.setBlock(left, chest, 2);
				fill(h, right, 64);
				h.assertTrue(ChestState.look(level, right).orElseThrow() == ChestState.FULL, "adjacent singles stay separate");
				((ChestBlockEntity) level.getBlockEntity(right)).clearContent();
				level.setBlock(right.west(), Blocks.BARREL.defaultBlockState(), 2);
				admin.run("chunkload chest chest set 33614 0 8");
				admin.fail(h, "chunkload chest chest set 33616 0 8", "inside the chunks");
				h.assertTrue(find("chest").chest().orElseThrow().pos().equals(right.west()), "invalid replacement keeps chest");
				ChestType type = ChestBlock.getConnectedDirection(chest.setValue(ChestBlock.TYPE, ChestType.LEFT)) == Direction.EAST
					? ChestType.LEFT : ChestType.RIGHT;
				level.setBlock(right, chest.setValue(ChestBlock.TYPE, type), 2);
				level.setBlock(left, chest.setValue(ChestBlock.TYPE, type.getOpposite()), 2);
				admin.run("chunkload chest chest set 33615 0 8");
				h.assertTrue(admin.lastReply().contains("Replaced") && admin.lastReply().contains("33614"), admin.lastReply());
				h.assertTrue(find("chest").chest().orElseThrow().pos().equals(right), "new chest replaces old one");
				fill(h, right, 64);
			})
			.thenIdle(40)
			.thenExecute(() -> {
				h.assertTrue(find("chest").isActive(), "other half still has space");
				fill(h, left, 63);
			})
			.thenIdle(40)
			.thenExecute(() -> {
				h.assertTrue(find("chest").isActive(), "stacks can still grow");
				fill(h, left, 64);
			})
			.thenWaitUntil(() -> await(h, !loaded(h, 2100), "full chest should unload the chunk"))
			.thenExecute(() -> h.assertTrue(find("chest").chest().orElseThrow().state() == ChestState.FULL, "saved as full"))
			.thenIdle(60)
			.thenExecute(() -> {
				h.assertTrue(!loaded(h, 2100), "must not load the chunk to check the chest");
				level.setChunkForced(2100, 0, true); // Somebody comes by
			})
			.thenWaitUntil(() -> await(h, ticking(h, 2100), "visited"))
			.thenIdle(40)
			.thenExecute(() -> {
				h.assertTrue(!find("chest").isActive(), "still full");
				// With regular checks this rare, only the check at unload can notice.
				Config.CHEST_CHECK_TICKS.set(72_000);
				((ChestBlockEntity) level.getBlockEntity(right)).clearContent();
				level.setChunkForced(2100, 0, false);
			})
			.thenWaitUntil(() -> h.assertTrue(find("chest").isActive(), "emptied chest should be noticed at unload"))
			.thenWaitUntil(() -> await(h, ticking(h, 2100), "should load again by itself"))
			.thenExecute(() -> {
				Config.CHEST_CHECK_TICKS.set(1);
				level.setBlockAndUpdate(right, Blocks.AIR.defaultBlockState());
			})
			.thenWaitUntil(() -> h.assertTrue(find("chest").chest().orElseThrow().state() == ChestState.MISSING, "broken chest"))
			.thenExecute(() -> {
				Config.CHEST_CHECK_TICKS.set(Config.CHEST_CHECK_TICKS.defaultValue);
				admin.run("chunkload chest chest remove");
				h.assertTrue(find("chest").isActive(), "condition removed");
				admin.run("chunkload remove chest");
			})
			.thenSucceed();
	}

	/** Gives the chunk a dark room, the only place where monsters can spawn by day. */
	private static AABB buildDarkRoom(GameTestHelper h, int chunk) {
		for (BlockPos pos : BlockPos.betweenClosed(chunk * 16, 10, 0, chunk * 16 + 15, 14, 15)) {
			boolean wall = pos.getY() == 10 || pos.getY() == 14 || (pos.getX() & 15) % 15 == 0 || pos.getZ() % 15 == 0;
			h.getLevel().setBlock(pos, (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
		}
		AABB room = new AABB(chunk * 16, 10, 0, chunk * 16 + 16, 15, 16);
		// The test world is kept between runs, and so are monsters from earlier ones.
		h.getLevel().getEntitiesOfClass(Mob.class, room).forEach(Mob::discard);
		return room;
	}

	private static int monsters(GameTestHelper h, AABB room) {
		return h.getLevel().getEntitiesOfClass(Monster.class, room).size();
	}

	@GameTest(maxTicks = 6000)
	public void mobsSpawnAroundFakePlayer(GameTestHelper h) {
		User admin = admin(h, "spawnAdmin");
		boolean before = h.getLevel().getGameRules().get(GameRules.SPAWN_MOBS);
		AABB[] room = new AABB[1];
		h.startSequence()
			.thenExecute(() -> {
				h.getLevel().getGameRules().set(GameRules.SPAWN_MOBS, true, h.getLevel().getServer());
				admin.run("chunkload add spawn 35200 0"); // Chunk 2200
			})
			.thenWaitUntil(() -> await(h, ticking(h, 2200), "should tick"))
			.thenExecute(() -> room[0] = buildDarkRoom(h, 2200))
			.thenIdle(600)
			.thenExecute(() -> {
				h.assertTrue(monsters(h, room[0]) == 0, "nothing spawns without a fake player");
				admin.fail(h, "chunkload fakeplayer spawn set 35500 11 8", "within 128 blocks");
				admin.run("chunkload fakeplayer spawn set 35250 11 8");
			})
			.thenWaitUntil(() -> h.assertTrue(monsters(h, room[0]) >= 8, "monsters should spawn"))
			.thenExecute(() -> h.getLevel().getEntitiesOfClass(Monster.class, room[0]).forEach(mob -> mob.discard()))
			.thenExecute(() -> admin.run("chunkload fakeplayer spawn set 35208 11 8")) // Inside the room: too close
			.thenIdle(600)
			.thenExecute(() -> {
				h.assertTrue(monsters(h, room[0]) == 0, "nothing spawns within 24 blocks of the fake player");
				// Close enough that monsters don't despawn at random.
				admin.run("chunkload fakeplayer spawn set 35238 11 8");
				for (int i = 0; i < 80; i++) {
					EntityTypes.ZOMBIE.spawn(h.getLevel(), new BlockPos(35204 + i % 10, 11, 2 + i / 10), EntitySpawnReason.COMMAND);
				}
			})
			.thenIdle(400)
			.thenExecute(() -> {
				int count = monsters(h, room[0]);
				h.assertTrue(count >= 70 && count <= 80, "nothing spawns over one player's mob cap of 70, got " + count);
				admin.run("chunkload remove spawn");
				h.getLevel().getGameRules().set(GameRules.SPAWN_MOBS, before, h.getLevel().getServer());
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 1000)
	public void mobsStayActiveNearFakePlayer(GameTestHelper h) {
		User admin = admin(h, "moveAdmin");
		Mob[] cow = new Mob[1];
		h.startSequence()
			.thenExecute(() -> admin.run("chunkload add move 36800 0")) // Chunk 2300
			.thenWaitUntil(() -> await(h, ticking(h, 2300), "should tick"))
			.thenExecute(() -> {
				buildDarkRoom(h, 2300);
				cow[0] = EntityTypes.COW.spawn(h.getLevel(), new BlockPos(36808, 11, 8), EntitySpawnReason.COMMAND);
			})
			.thenIdle(150)
			.thenExecute(() -> {
				h.assertTrue(cow[0].getNoActionTime() >= 100, "idle without a fake player, got " + cow[0].getNoActionTime());
				admin.run("chunkload fakeplayer move set 36815 11 8");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				h.assertTrue(cow[0].getNoActionTime() <= 1, "active near the fake player, got " + cow[0].getNoActionTime());
				admin.run("server-utils chunkload fake-players false");
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(cow[0].getNoActionTime() >= 15, "fake players can be turned off live");
				admin.run("server-utils chunkload fake-players true");
				admin.run("chunkload pause move");
				admin.run("chunkload remove move");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 1000)
	public void spawnerBlockNearFakePlayer(GameTestHelper h) {
		User admin = admin(h, "spawnerAdmin");
		AABB[] room = new AABB[1];
		h.startSequence()
			.thenExecute(() -> admin.run("chunkload add spawner 38400 0")) // Chunk 2400
			.thenWaitUntil(() -> await(h, ticking(h, 2400), "should tick"))
			.thenExecute(() -> {
				room[0] = buildDarkRoom(h, 2400);
				BlockPos pos = new BlockPos(38408, 11, 8);
				h.getLevel().setBlockAndUpdate(pos, Blocks.SPAWNER.defaultBlockState());
				BlockEntity spawner = h.getLevel().getBlockEntity(pos);
				((SpawnerBlockEntity) spawner).setEntityId(EntityTypes.ZOMBIE, h.getLevel().getRandom());
			})
			.thenIdle(100)
			.thenExecute(() -> {
				h.assertTrue(monsters(h, room[0]) == 0, "spawner idles without a fake player");
				admin.run("chunkload fakeplayer spawner set 38400 11 8");
			})
			.thenWaitUntil(() -> h.assertTrue(monsters(h, room[0]) > 0, "spawner should run"))
			.thenExecute(() -> admin.run("chunkload remove spawner"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 1000)
	public void fakePlayerOnlyCountsForItsChunkload(GameTestHelper h) {
		User admin = admin(h, "scopeAdmin");
		Mob[] cows = new Mob[2];
		AABB[] room = new AABB[1];
		h.startSequence()
			.thenExecute(() -> {
				admin.run("chunkload add scope 44800 0"); // Chunk 2800
				admin.run("chunkload add scopeother 44832 0"); // Chunk 2802
			})
			.thenWaitUntil(() -> await(h, ticking(h, 2800) && ticking(h, 2802), "should tick"))
			.thenExecute(() -> {
				buildDarkRoom(h, 2800);
				room[0] = buildDarkRoom(h, 2802);
				cows[0] = EntityTypes.COW.spawn(h.getLevel(), new BlockPos(44808, 11, 8), EntitySpawnReason.COMMAND);
				cows[1] = EntityTypes.COW.spawn(h.getLevel(), new BlockPos(44836, 11, 8), EntitySpawnReason.COMMAND);
				BlockPos pos = new BlockPos(44840, 11, 8);
				h.getLevel().setBlockAndUpdate(pos, Blocks.SPAWNER.defaultBlockState());
				((SpawnerBlockEntity) h.getLevel().getBlockEntity(pos)).setEntityId(EntityTypes.ZOMBIE, h.getLevel().getRandom());
				// Between the two, and nearer to the other one.
				admin.run("chunkload fakeplayer scope set 44831 11 8");
			})
			.thenIdle(200)
			.thenExecute(() -> {
				h.assertTrue(h.getLevel().anyPlayerCloseEnoughForSpawning(new BlockPos(44808, 11, 8)), "portals run in its chunkload");
				h.assertTrue(!h.getLevel().anyPlayerCloseEnoughForSpawning(new BlockPos(44840, 11, 8)), "portals don't run outside");
				h.assertTrue(cows[0].getNoActionTime() <= 1, "active in its chunkload, got " + cows[0].getNoActionTime());
				h.assertTrue(cows[1].getNoActionTime() >= 150, "idle outside, got " + cows[1].getNoActionTime());
				h.assertTrue(monsters(h, room[0]) == 0, "spawner outside idles");
				admin.run("chunkload merge scope scopeother");
			})
			.thenWaitUntil(() -> h.assertTrue(monsters(h, room[0]) > 0, "merged chunks count at once"))
			.thenExecute(() -> {
				h.assertTrue(h.getLevel().anyPlayerCloseEnoughForSpawning(new BlockPos(44840, 11, 8)), "portals run in merged chunks");
				admin.run("chunkload remove scope");
			})
			.thenSucceed();
	}

	/**
	 * Left behind mobs count for the mob cap of the whole dimension, so enough of them would stop every farm.
	 * In the End, because any player online in the dimension, like those of other tests, makes them despawn too.
	 */
	@GameTest(maxTicks = 1000)
	public void strayMobsDespawn(GameTestHelper h) {
		ServerLevel end = h.getLevel().getServer().getLevel(Level.END);
		UUID owner = UUID.nameUUIDFromBytes("strayOwner".getBytes());
		Chunkload farm = new Chunkload("strayfarm", owner, "strayOwner", Level.END, List.of(new ChunkPos(0, 0)), false,
			Optional.of(new Vec3(8, 150, 8)), Optional.empty());
		Chunkload other = new Chunkload("strayother", owner, "strayOwner", Level.END, List.of(new ChunkPos(20, 0), new ChunkPos(1, 0)), false,
			Optional.empty(), Optional.empty());
		Mob[] mobs = new Mob[4];
		h.startSequence()
			.thenExecute(() -> {
				admin(h, "strayAdmin"); // Cleans up first
				ChunkloadManager.get().put(farm);
				ChunkloadManager.get().put(other);
			})
			.thenWaitUntil(() -> await(h, end.isPositionEntityTicking(new BlockPos(8, 0, 8)) && end.isPositionEntityTicking(new BlockPos(328, 0, 8))
				&& end.isPositionEntityTicking(new BlockPos(24, 0, 8)), "should tick"))
			.thenExecute(() -> {
				mobs[0] = EntityTypes.ZOMBIE.spawn(end, new BlockPos(10, 150, 8), EntitySpawnReason.NATURAL);
				mobs[1] = EntityTypes.ZOMBIE.spawn(end, new BlockPos(328, 150, 8), EntitySpawnReason.NATURAL);
				mobs[2] = EntityTypes.COW.spawn(end, new BlockPos(330, 150, 8), EntitySpawnReason.NATURAL);
				mobs[3] = EntityTypes.ZOMBIE.spawn(end, new BlockPos(24, 150, 8), EntitySpawnReason.NATURAL);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				h.assertTrue(end.players().isEmpty(), "nobody in the End");
				// Monsters in light get idle three times as fast.
				h.assertTrue(!mobs[0].isRemoved() && mobs[0].getNoActionTime() <= 3, "active in the fake player's chunkload");
				h.assertTrue(mobs[1].isRemoved(), "far away ones despawn in other chunkloads");
				h.assertTrue(!mobs[2].isRemoved(), "animals stay");
				h.assertTrue(!mobs[3].isRemoved() && mobs[3].getNoActionTime() > 3, "a near one in another chunkload stays, but idle");
				for (Mob mob : mobs) {
					mob.discard();
				}
				ChunkloadManager.get().removeAll(List.of(farm, other));
			})
			.thenSucceed();
	}

	/** There are no players, so without the mod the server would pause after a second and this test would hang. */
	@GameTest(maxTicks = 200)
	public void emptyServerStaysAwake(GameTestHelper h) {
		User admin = admin(h, "awakeAdmin");
		h.startSequence()
			.thenExecute(() -> {
				admin.run("chunkload add awake 40000 0");
				TestPause.seconds = 1;
			})
			.thenIdle(100)
			.thenExecute(() -> {
				TestPause.seconds = 0;
				admin.run("chunkload remove awake");
			})
			.thenSucceed();
	}

	@GameTest
	public void everythingIsSaved(GameTestHelper h) {
		Chunkload original = new Chunkload(
			"My farm", UUID.randomUUID(), "someone", h.getLevel().dimension(), List.of(new ChunkPos(-5, 7), new ChunkPos(-4, 7)), true,
			Optional.of(new Vec3(1.5, -60, 2.5)), Optional.of(new Chunkload.Chest(new BlockPos(-80, 4, 112), ChestState.FULL))
		);
		ChunkloadManager.get().put(original);
		var json = ChunkloadStorage.TYPE.codec().encodeStart(JsonOps.INSTANCE, h.getLevel().getServer().getDataStorage().get(ChunkloadStorage.TYPE)).getOrThrow();
		ChunkloadStorage copy = ChunkloadStorage.TYPE.codec().parse(JsonOps.INSTANCE, json).getOrThrow();
		ChunkloadManager.get().remove(original);
		h.assertTrue(original.equals(copy.get("my FARM")), "got " + copy.get("my farm"));
		h.succeed();
	}
}
