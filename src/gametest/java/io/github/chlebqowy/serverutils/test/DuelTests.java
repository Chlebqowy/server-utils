package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;

import io.github.chlebqowy.serverutils.Afk;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.Duel;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** /duel: nobody really dies, whoever lost is back at the start, and AFK protects nobody. */
public class DuelTests {
	private static ServerPlayer fighter(GameTestHelper h, String name, Vec3 at) {
		ServerPlayer player = mockPlayer(h, name);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.setGameMode(GameType.SURVIVAL);
		player.removeAllEffects();
		player.setHealth(player.getMaxHealth());
		player.teleportTo(h.getLevel(), at.x, at.y, at.z, Set.of(), 45, 10, true);
		return player;
	}

	private static void run(ServerPlayer player, String command) {
		AfkInvSeeTests.run(player, PermissionLevel.ALL, command);
	}

	private static boolean refused(ServerPlayer player, String command) {
		return fails(player, PermissionLevel.ALL, command);
	}

	/** A hit by the attacker, ignoring the damage cooldown. */
	private static boolean hit(ServerPlayer attacker, ServerPlayer target, float damage) {
		target.damageCooldownTime = 0;
		return target.hurtServer(target.level(), target.damageSources().playerAttack(attacker), damage);
	}

	private static boolean dueling(ServerPlayer player) {
		return Duel.isDueling(player.getUUID());
	}

	private static void move(ServerPlayer player, Vec3 to) {
		player.teleportTo(player.level(), to.x, to.y, to.z, Set.of(), 0, 0, true);
	}

	@GameTest(maxTicks = 600)
	public void duels(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		Vec3 startA = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
		Vec3 startB = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(5, 2, 5)));
		Vec3 away = startB.add(10, 5, 0);
		ServerPlayer a = fighter(h, "duelA", startA);
		ServerPlayer b = fighter(h, "duelB", startB);
		ServerPlayer c = fighter(h, "duelC", startB);
		h.startSequence()
			.thenExecute(() -> {
				Config.DUEL_COUNTDOWN_SECONDS.set(1);
				h.assertTrue(refused(a, "duel duelA") && refused(a, "duel accept") && refused(a, "duel forfeit"), "nothing to do yet");
				b.setGameMode(GameType.CREATIVE);
				h.assertTrue(refused(a, "duel duelB"), "not in creative mode");
				b.setGameMode(GameType.SURVIVAL);
				move(b, startB.add(200, 0, 0));
				h.assertTrue(refused(a, "duel duelB"), "too far away");
				b.teleportTo(h.getLevel(), startB.x, startB.y, startB.z, Set.of(), 45, 10, true);

				run(a, "duel duelB");
				h.assertTrue(refused(a, "duel duelB") && !dueling(a), "asked once, not started");
				run(b, "duel deny");
				h.assertTrue(refused(b, "duel accept"), "denied");
				run(a, "duel duelB");
				run(c, "duel duelB");
				h.assertTrue(refused(b, "duel accept"), "has to say whose");

				// B has just gone AFK with protection.
				Config.AFK_PROTECTION_SECONDS.set(0);
				run(b, "afk");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(Afk.isAfk(b) && !hit(a, b, 1), "AFK protection works before the duel");
				Config.AFK_PROTECTION_SECONDS.set(Config.AFK_PROTECTION_SECONDS.defaultValue);
				b.setHealth(15);
				b.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 5));
				b.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
				b.giveExperienceLevels(7 - b.experienceLevel);
				run(b, "duel accept duelA");
				h.assertTrue(dueling(a) && dueling(b) && !dueling(c), "started");
				h.assertTrue(!hit(a, b, 1) && !hit(b, a, 1) && hit(c, b, 0.5F), "only the two have to wait for the countdown");
				h.assertTrue(refused(c, "duel duelB") && refused(b, "duel accept duelC"), "one duel at a time");
			})
			.thenIdle(22)
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(b) && refused(b, "afk"), "no AFK in a duel");
				h.getLevel().getGameRules().set(GameRules.PVP, false, server);
				boolean fighting = hit(a, b, 1) && hit(b, a, 1);
				boolean other = hit(c, b, 1);
				h.getLevel().getGameRules().set(GameRules.PVP, true, server);
				h.assertTrue(fighting && !other, "PvP off doesn't stop the two, only others");
				h.assertTrue(hit(c, b, 1), "others can hit them");

				move(a, away);
				move(b, away.add(2, 0, 0));
				b.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				hit(a, b, 100);
				h.assertTrue(b.isAlive() && b.getOffhandItem().isEmpty() && b.hasEffect(MobEffects.REGENERATION), "a totem is used");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(dueling(b), "and the duel goes on");
				a.setHealth(3);
				a.addEffect(new MobEffectInstance(MobEffects.POISON, 1000));
				hit(a, b, 100);
				h.assertTrue(b.isAlive() && !hit(c, b, 100), "not dead, and safe until they are back");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(!dueling(a) && !dueling(b), "over");
				h.assertTrue(b.position().distanceTo(startB) < 0.01 && Math.abs(b.getYRot() - 45) < 0.01, "back at the start: " + b.position());
				h.assertTrue(b.getHealth() == 15 && b.getActiveEffects().isEmpty(), "with the health from the start: " + b.getHealth());
				h.assertTrue(b.getInventory().getItem(0).getCount() == 5 && b.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)
					&& b.experienceLevel == 7, "items and levels kept: " + b.getInventory().getItem(0) + ", " + b.getItemBySlot(EquipmentSlot.HEAD) + ", level " + b.experienceLevel);
				h.assertTrue(a.position().distanceTo(away) < 0.01 && a.getHealth() == a.getMaxHealth() && !a.hasEffect(MobEffects.POISON),
					"the winner stays, healthy: " + a.position() + " " + a.getHealth());

				// Asking back accepts. Both dying in the same tick is a draw.
				move(a, startA);
				run(a, "duel duelB");
				run(b, "duel duelA");
				h.assertTrue(dueling(a) && dueling(b), "both asked");
				move(a, away);
				move(b, away);
				a.kill(a.level());
				b.kill(b.level());
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(!dueling(a) && a.isAlive() && b.isAlive() && a.position().distanceTo(startA) < 0.01
					&& b.position().distanceTo(startB) < 0.01, "both back");

				run(a, "duel duelB");
				run(b, "duel accept");
				move(b, startB.add(200, 0, 0));
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(!dueling(a) && b.position().distanceTo(startB) > 190, "too far apart is a draw, and nobody is moved");
				move(b, startB);

				Config.DUEL_RETURN_WINNER.set(true);
				run(a, "duel duelB");
				run(b, "duel accept");
				move(a, away);
				move(b, away);
				run(a, "duel forfeit");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				Config.DUEL_RETURN_WINNER.set(Config.DUEL_RETURN_WINNER.defaultValue);
				h.assertTrue(!dueling(a) && a.position().distanceTo(startA) < 0.01 && b.position().distanceTo(startB) < 0.01,
					"forfeit, and the winner back too with return-winner");

				// Leaving loses, and they are saved at the start.
				run(a, "duel duelB");
				run(b, "duel accept");
				move(b, away);
				server.getPlayerList().remove(b);
				h.assertTrue(!dueling(a), "leaving ends it");
				var saved = server.playerDataStorage.load(b.nameAndId()).orElseThrow().read("Pos", Vec3.CODEC).orElseThrow();
				h.assertTrue(saved.distanceTo(startB) < 0.01, "saved at the start: " + saved);

				a.kill(a.level());
				h.assertTrue(a.isDeadOrDying(), "after a duel, death is death");
				Config.DUEL_COUNTDOWN_SECONDS.set(Config.DUEL_COUNTDOWN_SECONDS.defaultValue);
				server.getPlayerList().remove(a);
				server.getPlayerList().remove(c);
			})
			.thenSucceed();
	}
}
