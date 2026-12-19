package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.op;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.run;
import static io.github.chlebqowy.serverutils.test.ViewPlayerTests.introduced;
import static io.github.chlebqowy.serverutils.test.ViewPlayerTests.online;
import static io.github.chlebqowy.serverutils.test.ViewPlayerTests.received;
import static io.github.chlebqowy.serverutils.test.ViewPlayerTests.rejoin;
import static io.github.chlebqowy.serverutils.test.ViewPlayerTests.told;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** /vanish: nothing others are sent or could notice gives a vanished player away, until they appear again. */
public class VanishTests {
	/** Any packet with news about the player, or a chat message with their name. */
	private static boolean mentions(List<Object> packets, ServerPlayer player) {
		return packets.stream().anyMatch(packet -> packet instanceof ClientboundPlayerInfoUpdatePacket info
				&& info.entries().stream().anyMatch(entry -> entry.profileId().equals(player.getUUID()))
			|| packet instanceof ClientboundSystemChatPacket chat && chat.content().getString().contains(player.getGameProfile().name()));
	}

	private static void touch(Player player, Entity entity) {
		try {
			var touch = Player.class.getDeclaredMethod("touch", Entity.class);
			touch.setAccessible(true);
			touch.invoke(player, entity);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private static int list(ServerPlayer player) {
		try {
			return player.level().getServer().getCommands().getDispatcher().execute("list", player.createCommandSourceStack());
		} catch (CommandSyntaxException e) {
			throw new AssertionError(e);
		}
	}

	private static void noticeable(GameTestHelper h, ServerPlayer admin, ServerPlayer other, boolean expected, String when) {
		MinecraftServer server = h.getLevel().getServer();
		h.assertTrue(online(server, admin) == expected && Vanish.isVanished(admin) != expected, when + ": online");
		h.assertTrue(admin.broadcastToPlayer(other) == expected, when + ": sent to others");
		h.assertTrue(admin.canBeSeenAsEnemy() == expected, when + ": mobs");
		h.assertTrue(admin.isPickable() == expected && admin.isPushable() == expected && admin.blocksBuilding == expected, when + ": in the way");
		h.assertTrue(admin.isSilent() != expected && admin.isIgnoringBlockTriggers() != expected && admin.dampensVibrations() != expected,
			when + ": sounds and triggers");
		h.assertTrue(admin.isTransmittingWaypoint() == expected, when + ": locator bar");
		h.assertTrue(fails(other, PermissionLevel.ALL, "msg vanishAdmin hi") != expected, when + ": found by commands");
		h.assertTrue(list(other) == server.getPlayerList().getPlayerCount() - Vanish.names().size(), when + ": /list");
	}

	@GameTest(maxTicks = 600)
	public void vanishes(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer[] admin = {mockPlayer(h, "vanishAdmin")};
		ServerPlayer other = mockPlayer(h, "vanishOther");
		Vec3 at = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 2, 2)));
		op(server, admin[0].nameAndId());
		h.startSequence()
			.thenExecute(() -> {
				for (ServerPlayer player : List.of(admin[0], other)) {
					player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
					player.setGameMode(GameType.SURVIVAL);
					player.setHealth(player.getMaxHealth());
					player.teleportTo(h.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, true);
				}
				h.assertTrue(fails(other, PermissionLevel.ALL, "vanish") && fails(admin[0], PermissionLevel.ADMINS, "vanish off"), "admins only");
				noticeable(h, admin[0], other, true, "before");
				received(other);

				run(admin[0], PermissionLevel.ADMINS, "vanish");
				h.assertTrue(fails(admin[0], PermissionLevel.ADMINS, "vanish on"), "already");
				noticeable(h, admin[0], other, false, "vanished");
				List<Object> packets = received(other);
				h.assertTrue(told(packets, "vanishAdmin left the game") && packets.stream().anyMatch(packet ->
					packet instanceof ClientboundPlayerInfoRemovePacket remove && remove.profileIds().contains(admin[0].getUUID())), "seems to leave");

				h.assertTrue(!admin[0].hurtServer(h.getLevel(), other.damageSources().playerAttack(other), 5), "immune");
				ItemEntity item = new ItemEntity(h.getLevel(), at.x, at.y, at.z, new ItemStack(Items.DIAMOND));
				item.setNoPickUpDelay();
				touch(admin[0], item);
				h.assertTrue(admin[0].getInventory().isEmpty(), "leaves items alone");
				Config.VANISH_PICK_UP_ITEMS.set(true);
				touch(admin[0], item);
				Config.VANISH_PICK_UP_ITEMS.set(false);
				h.assertTrue(admin[0].getInventory().contains(new ItemStack(Items.DIAMOND)), "unless pick-up-items is on");

				h.assertTrue(fails(admin[0], PermissionLevel.ADMINS, "duel vanishOther")
					&& fails(other, PermissionLevel.ADMINS, "viewplayer on vanishAdmin"), "no duels, and nobody can view them");
				received(admin[0]);
				admin[0].setGameMode(GameType.CREATIVE);
				h.assertTrue(!mentions(received(other), admin[0]) && mentions(received(admin[0]), admin[0]), "only they hear of their game mode");
				admin[0].setGameMode(GameType.SURVIVAL);

				run(admin[0], PermissionLevel.ADMINS, "viewplayer on vanishOther");
				run(admin[0], PermissionLevel.ADMINS, "viewplayer off");
				noticeable(h, admin[0], other, false, "after /viewplayer");

				admin[0].kill(h.getLevel());
				h.assertTrue(admin[0].isDeadOrDying(), "/kill works");
				admin[0].connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
				admin[0] = server.getPlayerList().getPlayer(admin[0].getUUID());
			})
			.thenIdle(2)
			.thenExecute(() -> {
				noticeable(h, admin[0], other, false, "respawned");
				admin[0].connection.onDisconnect(new DisconnectionDetails(Component.literal("test")));
				h.assertTrue(server.getPlayerList().getPlayer(admin[0].getUUID()) == null && !Vanish.isVanished(admin[0]), "really left");
				admin[0] = rejoin(server, admin[0]);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				noticeable(h, admin[0], other, false, "rejoined");
				h.assertTrue(!mentions(received(other), admin[0]), "nobody is told of the death, leaving or joining");

				run(admin[0], PermissionLevel.ADMINS, "vanish");
				noticeable(h, admin[0], other, true, "appeared");
				List<Object> packets = received(other);
				h.assertTrue(told(packets, "vanishAdmin joined the game") && introduced(packets, admin[0]), "seems to join");

				// No longer an admin when they come back.
				run(admin[0], PermissionLevel.ADMINS, "vanish on");
				server.getPlayerList().remove(admin[0]);
				server.getPlayerList().deop(admin[0].nameAndId());
				received(other);
				admin[0] = rejoin(server, admin[0]);
				h.assertTrue(!Vanish.isVanished(admin[0]) && told(received(other), "vanishAdmin joined the game"), "visible without permission");
				server.getPlayerList().remove(admin[0]);
				server.getPlayerList().remove(other);
			})
			.thenSucceed();
	}
}
