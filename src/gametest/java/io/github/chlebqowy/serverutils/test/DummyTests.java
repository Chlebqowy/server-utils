package io.github.chlebqowy.serverutils.test;

import io.github.chlebqowy.serverutils.Dummies;
import io.github.chlebqowy.serverutils.DummyRespawns;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Target dummies: owner-only visibility, exact damage through armor, pass-through projectiles, death and respawn. */
public class DummyTests {
	private static List<Mannequin> dummies(GameTestHelper h, ServerPlayer near) {
		return h.getLevel().getEntitiesOfClass(Mannequin.class, near.getBoundingBox().inflate(16),
			entity -> entity.isAlive() && entity.entityTags().contains("serverutils.dummy"));
	}

	private static String texture(Mannequin dummy) {
		var textures = dummy.getProfile().partialProfile().properties().get("textures");
		return textures.isEmpty() ? "" : new String(java.util.Base64.getDecoder().decode(textures.iterator().next().value()));
	}

	@GameTest(maxTicks = 300)
	public void dummyForOwnerOnly(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		ServerPlayer owner = AfkInvSeeTests.mockPlayer(h, "dummyOwner");
		ServerPlayer other = AfkInvSeeTests.mockPlayer(h, "dummyOther");
		Vec3 start = h.absoluteVec(new Vec3(1.5, 2, 1.5));
		owner.snapTo(start.x, start.y, start.z, -90, 0); // Facing +x: the dummy goes 2.5 blocks east.
		other.snapTo(start.x, start.y, start.z + 2, -90, 0);
		Mannequin[] dummy = new Mannequin[1];
		float[] health = new float[1];
		h.startSequence()
			.thenExecute(() -> {
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy");
				List<Mannequin> found = dummies(h, owner);
				h.assertTrue(found.size() == 1, "one dummy: " + found.size());
				dummy[0] = found.getFirst();
				h.assertTrue(dummy[0].getHealth() == 20 && dummy[0].getMaxHealth() == 20, "a player's health");
				h.assertTrue(dummy[0].broadcastToPlayer(owner) && !dummy[0].broadcastToPlayer(other), "only the owner is sent it");
				h.assertTrue(!dummy[0].blocksBuilding, "doesn't block other players' building");
				h.assertTrue(dummy[0].getX() > owner.getX() + 2, "in front of the owner");
				h.assertTrue(texture(dummy[0]).contains("820d757c122a53706ddcd39f7014f71fa1e59ad4fcccf99546b724f887c49d4c")
					&& !dummy[0].getProfile().partialProfile().properties().get("textures").iterator().next().signature().isEmpty(),
					"the generated dummy skin, signed");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy skin dummyOther");
				h.assertTrue(dummy[0].getProfile().partialProfile().id().equals(other.getUUID()), "another player's skin");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy skin NotOnlineName");
				h.assertTrue(dummy[0].getProfile().name().orElseThrow().equals("NotOnlineName"), "an offline name for the client to look up");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy skin mine");
				h.assertTrue(dummy[0].getProfile().partialProfile().id().equals(owner.getUUID()), "your own skin");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy skin dummy");
				h.assertTrue(texture(dummy[0]).contains("820d757c"), "back to the dummy skin");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy skin mine");

				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy armor diamond");
				h.assertTrue(dummy[0].getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "armor set");
			})
			// Armor attributes apply on the entity's next tick.
			.thenIdle(1)
			.thenExecute(() -> {
				// Full diamond: 20 armor, 8 toughness. 5 damage: armor counts as 20 - 5 / (2 + 8 / 4) = 18.75, keeping 1 - 18.75 / 25.
				dummy[0].hurtServer(level, level.damageSources().playerAttack(owner), 5);
				h.assertTrue(Math.abs(dummy[0].getHealth() - 18.75) < 0.001, "armor counts: " + dummy[0].getHealth());
				var numbers = level.getEntitiesOfClass(Display.TextDisplay.class, dummy[0].getBoundingBox().inflate(3),
					display -> display.entityTags().contains("serverutils.dummy_number"));
				h.assertTrue(numbers.size() == 1 && numbers.getFirst().broadcastToPlayer(owner) && !numbers.getFirst().broadcastToPlayer(other),
					"one damage number, for the owner only");
				h.assertTrue(Dummies.number(6.25F).equals("6.25") && Dummies.number(6.5F).equals("6.5") && Dummies.number(6).equals("6"), "numbers");

			})
			// Vanilla damage cooldown after a hit: smaller hits within 10 ticks are ignored.
			.thenIdle(11)
			.thenExecute(() -> {
				// Thorns VII always triggers.
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy armor chest diamond_chestplate[enchantments={thorns:7}]");
				owner.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				owner.setGameMode(GameType.SURVIVAL);
				float before = dummy[0].getHealth();
				owner.attack(dummy[0]);
				h.assertTrue(dummy[0].getHealth() < before && owner.getHealth() == owner.getMaxHealth(), "a dummy's Thorns does nothing: " + owner.getHealth());
				h.assertTrue(owner.hurtServer(level, level.damageSources().thorns(other), 1), "a player's Thorns still works");
				dummy[0].damageCooldownTime = 0;
				dummy[0].setHealth(before);
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy armor none");
				h.assertTrue(!dummy[0].hurtServer(level, level.damageSources().playerAttack(other), 5) && dummy[0].getHealth() > 18.7,
					"other players can't hit it");
				health[0] = dummy[0].getHealth();

				// An arrow from the other player flies through it, and still hits it. It starts between the owner and the dummy.
				Vec3 at = dummy[0].position().add(-1.8, 1, 0);
				Arrow arrow = new Arrow(level, at.x, at.y, at.z, new ItemStack(Items.ARROW), null);
				arrow.setOwner(other);
				arrow.setNoGravity(true);
				arrow.setDeltaMovement(1.5, 0, 0);
				level.addFreshEntity(arrow);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				var arrows = level.getEntitiesOfClass(Arrow.class, dummy[0].getBoundingBox().inflate(16));
				h.assertTrue(arrows.size() == 1 && arrows.getFirst().getX() > dummy[0].getX() + 0.6 && arrows.getFirst().getDeltaMovement().x > 1,
					"the arrow flew on: " + arrows);
				h.assertTrue(dummy[0].getHealth() < health[0] - 1, "and hit: " + dummy[0].getHealth() + " was " + health[0]);
				arrows.getFirst().discard();

				dummy[0].hurtServer(level, level.damageSources().playerAttack(owner), 1000);
				h.assertTrue(dummy[0].isDeadOrDying(), "dies");
				h.assertTrue(AfkInvSeeTests.fails(owner, PermissionLevel.ALL, "dummy armor diamond"), "no living dummy to dress");
			})
			.thenIdle(1)
			.thenExecute(() -> h.assertTrue(dummies(h, owner).isEmpty(), "gone"))
			.thenIdle(65)
			.thenExecute(() -> {
				List<Mannequin> back = dummies(h, owner);
				h.assertTrue(back.size() == 1 && back.getFirst().getHealth() == 20, "back after respawn-seconds: " + back);
				h.assertTrue(back.getFirst().getProfile().partialProfile().id().equals(owner.getUUID()), "with the same skin");
				AfkInvSeeTests.run(owner, PermissionLevel.ALL, "dummy remove");
				h.assertTrue(AfkInvSeeTests.fails(owner, PermissionLevel.ALL, "dummy remove"), "nothing left to remove");
				owner.level().getServer().getPlayerList().remove(owner);
				other.level().getServer().getPlayerList().remove(other);
			})
			.thenIdle(1)
			.thenExecute(() -> h.assertTrue(dummies(h, owner).isEmpty(), "removed"))
			.thenSucceed();
	}

	private static ServerPlayer owner(GameTestHelper h, String name) {
		ServerPlayer owner = AfkInvSeeTests.mockPlayer(h, name);
		Vec3 start = h.absoluteVec(new Vec3(1.5, 2, 1.5));
		owner.snapTo(start.x, start.y, start.z, -90, 0);
		return owner;
	}

	private static void run(ServerPlayer owner, String command) {
		AfkInvSeeTests.run(owner, PermissionLevel.ALL, command);
	}

	private static Mannequin dummy(GameTestHelper h, ServerPlayer owner) {
		List<Mannequin> found = dummies(h, owner).stream()
			.filter(dummy -> dummy.entityTags().contains("serverutils.dummy_owner:" + owner.getUUID())).toList();
		h.assertTrue(found.size() == 1, "one dummy: " + found.size());
		return found.getFirst();
	}

	private static void leave(ServerPlayer player) {
		player.level().getServer().getPlayerList().remove(player);
	}

	private static String modifier(String attribute, double amount) {
		return "[attribute_modifiers=[{type:\"" + attribute + "\",id:\"test:" + attribute + "\",amount:" + amount + ",operation:\"add_value\"}]]";
	}

	@GameTest(maxTicks = 300)
	public void armorPieces(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		ServerPlayer owner = owner(h, "dummyPieces");
		owner.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		owner.setGameMode(GameType.SURVIVAL);
		h.startSequence()
			.thenExecute(() -> {
				run(owner, "dummy");
				h.assertTrue(AfkInvSeeTests.fails(owner, PermissionLevel.ALL, "dummy armor head diamond_boots"), "boots aren't a helmet");
				h.assertTrue(AfkInvSeeTests.fails(owner, PermissionLevel.ALL, "dummy armor chest shield"), "a shield isn't worn");
				run(owner, "dummy armor head stone");
				h.assertTrue(dummy(h, owner).getItemBySlot(EquipmentSlot.HEAD).is(Items.STONE), "anything can be a hat");
				run(owner, "dummy armor head none");
				h.assertTrue(dummy(h, owner).getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "one piece off");
				run(owner, "dummy armor chest diamond_chestplate[damage=527,enchantments={thorns:7}]");
			})
			.thenIdle(15)
			.thenExecute(() -> {
				owner.attack(dummy(h, owner));
				ItemStack worn = dummy(h, owner).getItemBySlot(EquipmentSlot.CHEST);
				h.assertTrue(worn.is(Items.DIAMOND_CHESTPLATE) && worn.getDamageValue() == 0, "Thorns doesn't wear it out: " + worn);
				run(owner, "dummy armor none");
				run(owner, "dummy armor chest diamond_chestplate" + modifier("max_health", 20));
				run(owner, "dummy reset");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				Mannequin dummy = dummy(h, owner);
				h.assertTrue(dummy.getHealth() == 40 && dummy.getMaxHealth() == 40, "full at its new maximum: " + dummy.getHealth());
				run(owner, "dummy armor chest diamond_chestplate" + modifier("max_health", -100));
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(dummy(h, owner).getMaxHealth() == 1, "less health");
				run(owner, "dummy armor none");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(dummy(h, owner).getHealth() == 20, "and full again without it: " + dummy(h, owner).getHealth());
				run(owner, "dummy armor head diamond_helmet");
				dummy(h, owner).damageCooldownTime = 0;
				ViewPlayerTests.received(owner);
				dummy(h, owner).hurtServer(level, level.damageSources().anvil(owner), 10);
				h.assertTrue(ViewPlayerTests.received(owner).stream().anyMatch(packet -> packet instanceof ClientboundSystemChatPacket text
					&& text.overlay() && text.content().getString().contains("(10 before armor)")), "the damage before the helmet");
				run(owner, "dummy remove");
				leave(owner);
			})
			.thenSucceed();
	}

	/** Any player can give a dummy any item, so nothing about it may reach others. */
	@GameTest(maxTicks = 300)
	public void armorStaysUnnoticed(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		ServerPlayer owner = owner(h, "dummyUnnoticed");
		BlockPos[] at = new BlockPos[1];
		h.startSequence()
			.thenExecute(() -> {
				run(owner, "dummy");
				at[0] = dummy(h, owner).blockPosition();
				level.setBlockAndUpdate(at[0].below(), Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(at[0], Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
				level.setBlockAndUpdate(at[0].east(), Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.WEST));
				((DispenserBlockEntity) level.getBlockEntity(at[0].east())).setItem(0, new ItemStack(Items.NETHERITE_CHESTPLATE));
				run(owner, "dummy armor head stone" + modifier("waypoint_transmit_range", 1000));
				run(owner, "dummy armor legs stone" + modifier("scale", 15));
				run(owner, "dummy armor feet compass[lodestone_tracker={target:{pos:[I;9000,64,9000],dimension:\"overworld\"}},custom_data={a:1}]");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				Mannequin dummy = dummy(h, owner);
				h.assertTrue(!dummy.isTransmittingWaypoint(), "not on the locator bar");
				h.assertTrue(dummy.getScale() == 1 && !dummy.isPushable(), "normal size, pushes nobody");
				ItemStack compass = dummy.getItemBySlot(EquipmentSlot.FEET);
				h.assertTrue(compass.is(Items.COMPASS) && !compass.has(DataComponents.LODESTONE_TRACKER) && !compass.has(DataComponents.CUSTOM_DATA),
					"only what protects or shows stays: " + compass.getComponentsPatch());
				h.assertTrue(!level.getBlockState(at[0]).getValue(PressurePlateBlock.POWERED), "doesn't press plates");
				level.setBlockAndUpdate(at[0].east().above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
			})
			.thenIdle(10)
			.thenExecute(() -> {
				h.assertTrue(dummy(h, owner).getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "dispensers don't dress it");
				var dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(at[0]).inflate(4), item -> item.getItem().is(Items.NETHERITE_CHESTPLATE));
				h.assertTrue(dropped.size() == 1, "the armor comes out instead: " + dropped);
				dropped.getFirst().discard();
				for (BlockPos pos : List.of(at[0].east().above(), at[0].east(), at[0], at[0].below())) {
					level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
				}
				run(owner, "dummy remove");
				leave(owner);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 300)
	public void armorSurvivesDeath(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		ServerPlayer owner = owner(h, "dummyRevived");
		h.startSequence()
			.thenExecute(() -> {
				run(owner, "dummy");
				run(owner, "dummy skin mine");
				run(owner, "dummy armor chest diamond_chestplate[enchantments={protection:4}]");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				dummy(h, owner).hurtServer(level, level.damageSources().playerAttack(owner), 10000);
				run(owner, "dummy");
				Mannequin dummy = dummy(h, owner);
				h.assertTrue(dummy.getItemBySlot(EquipmentSlot.CHEST).isEnchanted(), "/dummy brings a dead one back with its armor");
				h.assertTrue(dummy.getProfile().partialProfile().id().equals(owner.getUUID()), "and its skin");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				dummy(h, owner).hurtServer(level, level.damageSources().playerAttack(owner), 10000);
				// Through the save file's format, as on a restart.
				var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
				var codec = DummyRespawns.TYPE.codec();
				var saved = codec.encodeStart(ops, DummyRespawns.get(level.getServer())).flatMap(tag -> codec.parse(ops, tag)).getOrThrow().of(owner.getUUID());
				h.assertTrue(saved != null && saved.armor().get(EquipmentSlot.CHEST).isEnchanted()
					&& saved.skin().partialProfile().id().equals(owner.getUUID()), "saved while it waits: " + saved);
			})
			.thenIdle(75)
			.thenExecute(() -> {
				h.assertTrue(dummy(h, owner).getItemBySlot(EquipmentSlot.CHEST).isEnchanted(), "back with its armor");
				dummy(h, owner).hurtServer(level, level.damageSources().playerAttack(owner), 10000);
				run(owner, "dummy remove");
			})
			.thenIdle(75)
			.thenExecute(() -> {
				h.assertTrue(dummies(h, owner).stream().noneMatch(dummy -> dummy.entityTags().contains("serverutils.dummy_owner:" + owner.getUUID())),
					"removed while dead: stays away");
				leave(owner);
			})
			.thenSucceed();
	}

	/** Its chunk unloads while it is dead: it waits until someone is there again. */
	@GameTest(maxTicks = 6000)
	public void respawnWaitsForChunk(GameTestHelper h) {
		ServerLevel level = h.getLevel();
		ServerPlayer owner = AfkInvSeeTests.mockPlayer(h, "dummyFar");
		BlockPos far = new BlockPos(5000, 200, 5000);
		ChunkPos chunk = ChunkPos.containing(far);
		Vec3 home = h.absoluteVec(new Vec3(1.5, 2, 1.5));
		long[] died = new long[1];
		Runnable ready = () -> h.assertTrue(level.isPositionEntityTicking(far) && level.areEntitiesLoaded(chunk.pack()), "chunk loads");
		h.startSequence()
			.thenExecute(() -> level.setChunkForced(chunk.x(), chunk.z(), true))
			.thenWaitUntil(ready)
			.thenExecute(() -> {
				owner.snapTo(far.getX(), far.getY(), far.getZ() + 0.5, -90, 0);
				run(owner, "dummy");
				run(owner, "dummy armor diamond");
				dummy(h, owner).hurtServer(level, level.damageSources().playerAttack(owner), 10000);
				died[0] = level.getGameTime();
				owner.snapTo(home.x, home.y, home.z, -90, 0);
				level.setChunkForced(chunk.x(), chunk.z(), false);
			})
			.thenWaitUntil(() -> h.assertTrue(!level.isLoaded(far) && level.getGameTime() > died[0] + 100, "unloaded when it is due"))
			.thenExecute(() -> level.setChunkForced(chunk.x(), chunk.z(), true))
			.thenWaitUntil(ready)
			.thenIdle(2)
			.thenExecute(() -> {
				owner.snapTo(far.getX(), far.getY(), far.getZ() + 0.5, -90, 0);
				h.assertTrue(dummy(h, owner).getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "back, dressed");
				run(owner, "dummy remove");
				level.setChunkForced(chunk.x(), chunk.z(), false);
				leave(owner);
			})
			.thenSucceed();
	}

	@GameTest
	public void longSkinName(GameTestHelper h) {
		ServerPlayer owner = owner(h, "dummySkinName");
		run(owner, "dummy");
		h.assertTrue(AfkInvSeeTests.fails(owner, PermissionLevel.ALL, "dummy skin " + "a".repeat(17)), "no such player name");
		run(owner, "dummy remove");
		leave(owner);
		h.succeed();
	}
}
