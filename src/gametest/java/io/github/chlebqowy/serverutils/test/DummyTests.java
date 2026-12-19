package io.github.chlebqowy.serverutils.test;

import io.github.chlebqowy.serverutils.Dummies;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.GameType;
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
}
